import SwiftUI
import AVFoundation
import CoreImage
import PhotosUI
import SharedCore

/// 「我的组织 → 导入成员」扫码页（iOS）。
///
/// 相机用 AVFoundation 的 `AVCaptureMetadataOutput`（`.qr`），**不引第三方库**；
/// 没有相机权限 / 没有可用相机时给可读提示，并提供「从相册选择」——
/// 从相册解二维码用 CoreImage 的 CIDetector，模拟器上也能走通。
/// 解出来的成员写进 `:core` 的 OrgStore（同班同名会更新而不是新增一行）。
struct OrgScanView: View {
    let orgId: String
    let onDone: () -> Void

    var body: some View {
        // 按班级保存后回到组织页，新成员直接出现在列表里。
        MemberImportView(onDone: onDone, saveLabel: "添加到组织", onSaved: { outcome in
            onDone()
            ToastCenter.shared.show(outcome.noticeText)
        }, onImported: { member in
            let imported = sharedOrgStore.addMember(orgId: orgId, member: member, epochMs: orgNowMs())
            StoreWatcher.shared.revision += 1
            let className = member.className.isEmpty ? "未填班级" : member.className
            let pending = member.timeUnconfirmed.isEmpty ? "" : "，另有 \(member.timeUnconfirmed.count) 项时间待确认（未计入可用性）"
            let pendingShort = member.timeUnconfirmed.isEmpty ? "" : " · \(member.timeUnconfirmed.count) 项待确认"
            if let added = imported as? OrgMemberImportAdded {
                return MemberScanOutcome(
                    success: true,
                    title: "已添加成员",
                    message: "\(added.member.name)（\(className)）已加入，他的 \(added.member.courses.count) 门课已经进了「一周可用性」。" + pending,
                    notice: "已添加成员 \(member.name) · \(member.courses.count) 门课" + pendingShort
                )
            } else if let updated = imported as? OrgMemberImportUpdated {
                return MemberScanOutcome(
                    success: true,
                    title: "已更新成员",
                    message: "\(updated.member.name)（\(className)）之前就在组织里，课表已换成本次导入的（\(updated.member.courses.count) 门课）" + pending + "。",
                    notice: "已更新成员 \(member.name) 的课表 · \(member.courses.count) 门课" + pendingShort
                )
            }
            return MemberScanOutcome(success: false, title: "没能加入组织", message: "组织可能已经被删除，返回上一级再试。")
        })
    }
}

/// 扫码的结果卡片内容。组织「导入成员」和课表「添加好友」各自决定怎么说。
struct MemberScanOutcome {
    let success: Bool
    let title: String
    let message: String
    /// 按班级保存后已经离开导入页，只在底部提示条里显示这一句（没给就用 title）。
    var notice: String? = nil

    var noticeText: String { notice ?? title }
}

/// 扫成员二维码（相机 + 相册兜底）。解码 / 权限 / 相册都在这里，
/// 扫到之后怎么落地由 [onScanned] 决定（组织成员 / 好友）。
struct MemberScanView: View {
    let onDone: () -> Void
    let onScanned: (OrgMember) -> MemberScanOutcome

    @Environment(\.colorScheme) private var scheme
    @State private var permission: CameraPermission = .checking
    @State private var cameraUnavailable = false
    @State private var outcome: MemberScanOutcome?
    @State private var pickerItem: PhotosPickerItem?

    private enum CameraPermission {
        case checking
        case granted
        case denied
    }

    var body: some View {
        VStack(spacing: 10) {
            ZStack {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(Color.black)

                if let outcome {
                    resultCard(outcome)
                        .padding(16)
                } else if permission == .checking {
                    ProgressView().tint(.white)
                } else if permission == .denied {
                    permissionCard(
                        title: "相机权限被拒绝",
                        message: "扫码需要相机权限。可以在系统设置里允许「相机」后回来再扫；" +
                            "也可以直接从相册选一张二维码截图。",
                        identifier: "org-scan-denied"
                    )
                } else if cameraUnavailable {
                    permissionCard(
                        title: "没有可用的相机",
                        message: "这台设备没有可用相机。可以从相册选一张二维码截图来导入。",
                        identifier: "org-scan-unavailable"
                    )
                } else {
                    QRScannerView { code in handle(code) }
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.92), lineWidth: 2)
                        .frame(width: 230, height: 230)
                    VStack {
                        Text("把同学的二维码放进取景框")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Color.black.opacity(0.45), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        Spacer()
                    }
                    .padding(.top, 14)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))

            if outcome == nil {
                PhotosPicker(selection: $pickerItem, matching: .images, photoLibrary: .shared()) {
                    Text("从相册选择二维码截图")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(orgAccentText(scheme))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                }
                .accessibilityIdentifier("org-scan-gallery")
                .onChange(of: pickerItem) { _, item in
                    guard let item else { return }
                    Task { await importFromPhoto(item) }
                }

                Text("只认「徐小助」生成的成员二维码；扫到别的码会给出提示，不会导入。" +
                     "相机权限被拒绝时，可以在系统设置里重新允许。")
                    .font(.caption2)
                    .foregroundStyle(Color.ctSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 12)
        .task { await checkPermission() }
    }

    // MARK: - 权限与解码

    private func checkPermission() async {
        // UI 测试钩子：模拟器没有相机硬件、simctl 也没有 camera 这个 TCC 服务
        // （只有 grant/revoke/reset，服务列表里没有 camera），没法真的把权限置为被拒。
        // 这里只改「初始状态」，不绕过相机的任何真实使用；且只在 DEBUG 生效。
        #if DEBUG
        if ProcessInfo.processInfo.environment["COURSETABLE_UI_TEST_DENY_CAMERA"] == "1" {
            permission = .denied
            return
        }
        #endif
        // 先看 TCC：被拒绝 / 受限就直接走「去设置」分支，不弹系统框。
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        if status == .denied || status == .restricted {
            permission = .denied
            return
        }
        // 没有相机硬件（模拟器就是这种）时不要 requestAccess——
        // 那个回调在某些模拟器组合下不回来，页面会永远停在转圈。
        guard AVCaptureDevice.default(for: .video) != nil else {
            cameraUnavailable = true
            permission = .granted
            return
        }
        switch status {
        case .authorized:
            permission = .granted
        case .notDetermined:
            let granted = await requestCamera()
            permission = granted ? .granted : .denied
        default:
            permission = .denied
        }
    }

    private func requestCamera() async -> Bool {
        await withCheckedContinuation { continuation in
            AVCaptureDevice.requestAccess(for: .video) { granted in
                continuation.resume(returning: granted)
            }
        }
    }

    private func importFromPhoto(_ item: PhotosPickerItem) async {
        guard let data = try? await item.loadTransferable(type: Data.self),
              let image = UIImage(data: data),
              let code = decodeQRImage(image) else {
            outcome = MemberScanOutcome(
                success: false,
                title: "这张图片里没有二维码",
                message: "换一张更清晰、二维码完整的截图试试。"
            )
            return
        }
        handle(code)
    }

    private func handle(_ code: String) {
        let decoded = MemberQrCode.shared.decode(raw: code)
        if let failure = decoded as? MemberQrDecodeFailure {
            outcome = MemberScanOutcome(success: false, title: "没认出这张二维码", message: failure.message)
            return
        }
        guard let success = decoded as? MemberQrDecodeSuccess else { return }
        outcome = onScanned(success.member)
    }

    // MARK: - 卡片

    private func resultCard(_ outcome: MemberScanOutcome) -> some View {
        VStack(spacing: 8) {
            Text(outcome.success ? "✓" : "!")
                .font(.title2.weight(.bold))
                .foregroundStyle(outcome.success ? orgAccentText(scheme) : CT.danger)
            Text(outcome.title).font(.headline)
            Text(outcome.message)
                .font(.caption)
                .foregroundStyle(Color.ctSecondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)

            if outcome.success {
                Button("完成") { onDone() }
                    .buttonStyle(.borderedProminent)
                    .frame(maxWidth: .infinity)
                    .accessibilityIdentifier("org-scan-done")
                Button("继续扫下一位") { self.outcome = nil }
                    .font(.footnote)
                    .accessibilityIdentifier("org-scan-retry")
            } else {
                Button("继续扫描") { self.outcome = nil }
                    .buttonStyle(.borderedProminent)
                    .frame(maxWidth: .infinity)
                    .accessibilityIdentifier("org-scan-retry")
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity)
        .contentCard()
    }

    private func permissionCard(title: String, message: String, identifier: String) -> some View {
        VStack(spacing: 10) {
            // 标识挂在标题文本上，**不要**挂整张卡：给容器挂 identifier 会把子树并成
            // 一个元素，里面的「去设置」在 XCUITest 里就找不到了（AGENTS/HANDOFF 第 45 节踩过）。
            Text(title).font(.headline).accessibilityIdentifier(identifier)
            Text(message)
                .font(.caption)
                .foregroundStyle(Color.ctSecondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            Button("去设置") { openAppSettings() }
                .buttonStyle(.borderedProminent)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("org-scan-settings")
        }
        .padding(18)
        .frame(maxWidth: 320)
        .contentCard()
    }

    private func openAppSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }
}

/// 相机预览 + 只识别二维码的 metadata 输出。
private struct QRScannerView: UIViewControllerRepresentable {
    let onCode: (String) -> Void

    func makeUIViewController(context: Context) -> QRScannerController {
        let controller = QRScannerController()
        controller.onCode = onCode
        return controller
    }

    func updateUIViewController(_ uiViewController: QRScannerController, context: Context) {}
}

private final class QRScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: ((String) -> Void)?

    private let session = AVCaptureSession()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var configured = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        configureIfNeeded()
        guard session.inputs.isEmpty == false else { return }
        if !session.isRunning {
            DispatchQueue.global(qos: .userInitiated).async { [session] in
                session.startRunning()
            }
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        if session.isRunning { session.stopRunning() }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    private func configureIfNeeded() {
        guard !configured else { return }
        configured = true
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device) else { return }

        session.beginConfiguration()
        session.sessionPreset = .vga640x480
        if session.canAddInput(input) { session.addInput(input) }

        let output = AVCaptureMetadataOutput()
        if session.canAddOutput(output) {
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            if output.availableMetadataObjectTypes.contains(.qr) {
                output.metadataObjectTypes = [.qr]
            }
        }
        session.commitConfiguration()

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard let object = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              let text = object.stringValue else { return }
        if session.isRunning { session.stopRunning() }
        onCode?(text)
    }
}

/// 从图片里解二维码（CoreImage）。模拟器没有相机时，这条路也能验。
func decodeQRImage(_ image: UIImage) -> String? {
    guard let ciImage = CIImage(image: image) else { return nil }
    let detector = CIDetector(
        ofType: CIDetectorTypeQRCode,
        context: nil,
        options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]
    )
    let features = detector?.features(in: ciImage) as? [CIQRCodeFeature]
    return features?.first?.messageString
}

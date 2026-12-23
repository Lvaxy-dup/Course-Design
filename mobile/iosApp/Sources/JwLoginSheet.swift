import SwiftUI
import UIKit
import SharedCore

/// 「我的」页的登录入口：原生表单 + 协议登录，不再打开学校登录网页。
///
/// 登录成功后会跑 :core 的 JwDataSync.afterLogin（自动导入课表 + 读取个人信息/成绩/考试），
/// 和安卓 JwImportActivity 的行为一致。失败只提示一次，不自动重试。
struct JwLoginSheet: View {
    var onDone: () -> Void = {}

    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dismiss) private var dismiss

    @State private var baseUrl: String = JwEndpoints.initialBaseUrl
    @State private var username: String = ""
    @State private var password: String = ""
    @State private var remember: Bool = false
    @State private var privacyAgreed = false
    @State private var busy = false
    @State private var status = ""
    @State private var showDiagnostics = false
    @State private var diagnosticText = ""
    /// 登录/失败时收起键盘，诊断按钮不会被挡住。
    @FocusState private var focusedField: Field?

    private enum Field { case username, password }
    @State private var loadedBase = ""

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button("取消") { dismiss() }
                    .accessibilityIdentifier("jwLoginCancel")
                Spacer(minLength: 0)
                Text("登录教务系统").font(.headline)
                    .accessibilityIdentifier("jwLoginTitle")
                Spacer(minLength: 0)
                Button(busy ? "登录中…" : "登录") { signIn() }
                    .font(.subheadline.weight(.semibold))
                    .disabled(busy || !privacyAgreed)
                    .accessibilityIdentifier("jwLoginSubmitTop")
            }
            .font(.subheadline)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)

            Divider()

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("登录后会直接导入课表，并读取个人信息、成绩和考试。")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)

                    VStack(alignment: .leading, spacing: 6) {
                        Text("教务系统地址")
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                        TextField("教务系统地址", text: $baseUrl)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                            .font(.footnote)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 9)
                            .background(CT.face(scheme), in: RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous)
                                    .strokeBorder(CT.contentCardStroke(scheme), lineWidth: 1)
                            )
                            .accessibilityIdentifier("jwLoginUrl")
                            .onChange(of: baseUrl) { _, value in
                                guard !loadedBase.isEmpty else { return }
                                if JwEndpoints.normalize(value) != loadedBase {
                                    username = ""
                                    password = ""
                                    loadedBase = ""
                                    status = "地址变了，请重新填这所学校的账号密码"
                                }
                            }
                    }

                    field(TextField("账号 / 学号", text: $username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($focusedField, equals: .username)
                        .accessibilityIdentifier("jwLoginUser"))
                    field(SecureField("密码", text: $password)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($focusedField, equals: .password)
                        .accessibilityIdentifier("jwLoginPassword"))

                    PrivacyLoginConsent(agreed: $privacyAgreed).disabled(busy)
                    Toggle("记住账号密码，自动登录", isOn: $remember)
                        .font(.footnote)
                        .accessibilityIdentifier("jwLoginRemember")
                        .onChange(of: remember) { _, on in
                            sharedStore.setJwAutoLogin(on: on)
                            if on { saveIfPossible() }
                        }

                    Button {
                        signIn()
                    } label: {
                        Text(busy ? "正在登录…" : "登录并同步")
                            .font(.body.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(
                                (scheme == .dark ? CT.accent : CT.accentSolid),
                                in: RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous)
                            )
                            .foregroundStyle(scheme == .dark ? CT.ink900 : Color.white)
                    }
                    .buttonStyle(.plain)
                    .disabled(busy || !privacyAgreed)
                    .accessibilityIdentifier("jwLoginSubmit")

                    if busy {
                        ProgressView().progressViewStyle(.linear)
                    }

                    Text(status)
                        .font(.footnote)
                        .foregroundStyle(busy ? Color.ctSecondary : accent.ctAsTextAccent)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityIdentifier("jwLoginStatus")

                    diagnostics
                }
                .padding(16)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(CT.base(scheme).ignoresSafeArea())
        .modifier(LoginSheetPresentation())
        .onAppear(perform: start)
    }

    private func field<Content: View>(_ content: Content) -> some View {
        content
            .font(.footnote)
            .padding(.horizontal, 10)
            .padding(.vertical, 9)
            .background(CT.face(scheme), in: RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous)
                    .strokeBorder(CT.contentCardStroke(scheme), lineWidth: 1)
            )
    }

    private var diagnostics: some View {
        JwDiagnosticsView(
            text: diagnosticText,
            isExpanded: $showDiagnostics,
            onStatus: { status = $0 },
            bundleText: { JwDiagnosticsExport.bundleText() }
        )
    }

    private func start() {
        remember = sharedStore.current.settings.jwAutoLogin
        baseUrl = JwEndpoints.initialBaseUrl
        let saved = JwKeychain.load()
        if let saved, remember, JwEndpoints.normalize(saved.baseUrl) == JwEndpoints.normalize(baseUrl) {
            username = saved.username
            password = saved.password
            loadedBase = JwEndpoints.normalize(baseUrl)
            status = "已记住账号密码，正在自动登录…"
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { signIn(automatic: true) }
        } else {
            status = "填入学号和教务密码"
        }
    }

    private func signIn(automatic: Bool = false) {
        guard !busy else { return }
        guard automatic || privacyAgreed else { status = "请先阅读并同意隐私政策"; return }
        let rawBase = JwUrl.shared.normalizeBase(baseUrl: baseUrl)
        guard !rawBase.isEmpty else {
            status = "先填教务系统地址"
            return
        }
        let user = username.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !user.isEmpty, !password.isEmpty else {
            status = "先填学号和教务密码"
            return
        }
        // 离线演示账号：只写入随包的示例课表/成绩，绝不发起网络请求。
        if DemoAccount.matches(user, password) {
            busy = true
            status = "正在载入离线演示数据…"
            DemoAccount.install()
            busy = false
            status = "演示账号登录成功"
            onDone()
            dismiss()
            return
        }
        baseUrl = rawBase
        busy = true
        status = "正在通过协议登录…"
        focusedField = nil
        diagnosticText = ""
        showDiagnostics = false
        // 换号 / 重登前清掉排名的内存 Token 和缓存，别把上一位同学的排名留在成绩页。
        RankingCenter.shared.clear()
        JwProtocolSession.shared.client.login(baseUrl: rawBase, username: user, password: password) { error in
            if let error {
                DispatchQueue.main.async { finishFailure(error, base: rawBase) }
                return
            }
            DispatchQueue.main.async { status = "登录成功，正在同步课表与个人信息…" }
            JwProtocolSession.shared.data.afterLogin(base: rawBase, saved: nil, progress: { label in
                DispatchQueue.main.async { self.status = label }
            }) { result, error in
                DispatchQueue.main.async {
                    if let error {
                        finishFailure(error, base: rawBase)
                        return
                    }
                    if remember {
                        JwKeychain.save(JwCredentials(username: user, password: password, baseUrl: rawBase))
                        sharedStore.setJwAutoLogin(on: true)
                    }
                    if !JwEndpoints.hasBaseUrlOverride {
                        sharedStore.setJwBaseUrl(url: rawBase)
                    }
                    busy = false
                    status = result?.summary ?? "登录成功"
                    StoreWatcher.shared.revision += 1
                    // 总评排名与学业预警（ranking.example.invalid）：后台维护时不发账号；读不到时成绩页里能重试。
                    if AppManagementCenter.shared.maintenance("ranking") == nil {
                        let password = self.password
                        Task { await RankingCenter.shared.afterSchoolLogin(base: rawBase, user: user, password: password) }
                    }
                    AcademicWatchCenter.shared.reschedule()
                    onDone()
                    dismiss()
                }
            }
        }
    }

    private func finishFailure(_ error: Error, base: String) {
        busy = false
        focusedField = nil
        let text = jwErrorText(error)
        status = text.isEmpty ? "登录失败，稍后再试" : text
        var lines = ["基础地址：" + base, "登录地址：" + JwUrl.shared.loginUrl(baseUrl: base)]
        lines.append(JwProtocolSession.shared.client.diagnosticsText())
        diagnosticText = lines.joined(separator: "\n")
        showDiagnostics = true
    }

    private func saveIfPossible() {
        let user = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let base = JwEndpoints.normalize(baseUrl)
        guard privacyAgreed, remember, !user.isEmpty, !password.isEmpty, !base.isEmpty else { return }
        JwKeychain.save(JwCredentials(username: user, password: password, baseUrl: base))
        loadedBase = base
    }
}


/// iPad 的 form sheet 需要明确的 presentation sizing；否则登录页在转场中可能得到异常尺寸。
private struct LoginSheetPresentation: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content.presentationSizing(.form)
        } else {
            content
        }
    }
}

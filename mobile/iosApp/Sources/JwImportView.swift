import SwiftUI
import UIKit
import SharedCore

/// 教务系统导入（原生表单，协议登录；不再用 WebView 做登录）。
///
/// 登录顺序和安卓 JwProtocolClient 完全一致：CSRF + RSA 公钥 + PKCS#1 v1.5 表单提交；
/// 登录成功以「能读到受保护首页」判定，不做固定 sleep。
///
/// 数据接口：POST /jwglxt/kbcx/xskbcx_cxXsgrkb.html，解析走 :core 的
/// JwTimetableParser（和安卓共用同一份实现与同一批测试）。
///
/// 账号密码存 Keychain（见 JwCredentialStore.swift），绝不明文、绝不写日志、绝不上报。
/// 失败**不自动重试**（正方输错多次会锁账号）；诊断区只显示 URL/状态/正文，不显示密码。
struct JwImportView: View {
    /// 读取成功：课表及校历，以及这次是否由自动登录触发。
    var onFetched: (JwParseResult, Bool) -> Void

    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dismiss) private var dismiss

    @State private var baseUrl: String = JwEndpoints.initialBaseUrl
    @State private var username: String = ""
    @State private var password: String = ""
    @State private var remember: Bool = false
    @State private var privacyAgreed = false
    @State private var status: String = ""
    @State private var busy = false
    @State private var autoRan = false
    /// 当前字段里的账号密码是为哪个地址存的；地址一换就清掉，免得发错学校
    @State private var loadedBase = ""
    @State private var showDiagnostics = false
    @State private var diagnosticText = ""
    /// 点「读取课表」/失败时收起键盘，否则诊断面板的按钮会被键盘挡住。
    @FocusState private var focusedField: Field?

    private enum Field { case username, password }

    var body: some View {
        VStack(spacing: 0) {
            topBar
            Divider()
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    header
                    addressSection
                    credentialsSection
                    actionSection
                    statusSection
                    diagnosticsSection
                }
                .padding(16)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .background(CT.base(scheme).ignoresSafeArea())
        .onAppear(perform: start)
    }

    // MARK: - 片段

    private var topBar: some View {
        HStack(spacing: 8) {
            Button("取消") { dismiss() }
                .accessibilityIdentifier("jwCancel")
            Spacer(minLength: 0)
            Text("教务系统导入").font(.headline)
            Spacer(minLength: 0)
            Button(busy ? "读取中…" : "读取课表") { readTimetable(auto: false) }
                .disabled(busy || !privacyAgreed)
                .font(.subheadline.weight(.semibold))
                .accessibilityIdentifier("jwRead")
        }
        .font(.subheadline)
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("直接连接教务系统")
                .font(.system(.title, design: .serif))
            Text("登录后由 App 读取课表；不打开网页，也不会自动重试密码。")
                .font(.caption)
                .foregroundStyle(Color.ctSecondary)
        }
    }

    private var addressSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("教务系统地址")
                .font(.caption)
                .foregroundStyle(Color.ctSecondary)
            TextField("比如 http://jw.example.invalid", text: $baseUrl)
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
                .accessibilityIdentifier("jwUrlField")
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
    }

    private var credentialsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            field(
                TextField("账号 / 学号", text: $username)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .focused($focusedField, equals: .username)
                    .accessibilityIdentifier("jwUserField")
            )
            field(
                SecureField("密码", text: $password)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .focused($focusedField, equals: .password)
                    .accessibilityIdentifier("jwPasswordField")
            )

            PrivacyLoginConsent(agreed: $privacyAgreed).disabled(busy)
            Toggle("记住账号密码，自动登录", isOn: $remember)
                .font(.footnote)
                .accessibilityIdentifier("jwRemember")
                .onChange(of: remember) { _, on in
                    sharedStore.setJwAutoLogin(on: on)
                    guard on else { return }
                    status = saveIfRemembered()
                        ? "已记住账号密码，下次打开自动登录"
                        : "填好账号密码，点「读取课表」时会一起记住"
                }

            HStack(spacing: 8) {
                Text("账号密码只加密存在这台设备上，只用于直连学校教务系统。")
                    .font(.caption2)
                    .foregroundStyle(Color.ctSecondary)
                Spacer(minLength: 0)
                Button("清除已保存的账号") { clearSaved() }
                    .font(.footnote)
                    .buttonStyle(.plain)
                    .foregroundStyle(accent.ctAsTextAccent)
                    .accessibilityIdentifier("jwClearSaved")
            }
        }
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

    private var actionSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button {
                readTimetable(auto: false)
            } label: {
                Text(busy ? "正在读取…" : "读取课表")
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
            .accessibilityIdentifier("jwReadPrimary")

            if busy {
                ProgressView()
                    .progressViewStyle(.linear)
                    .accessibilityIdentifier("jwProgress")
            }
        }
    }

    private var statusSection: some View {
        HStack(alignment: .top, spacing: 8) {
            if busy {
                ProgressView().controlSize(.small)
            }
            Text(status)
                .font(.footnote)
                .foregroundStyle(busy ? Color.ctSecondary : accent.ctAsTextAccent)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("jwStatus")
        }
    }

    private var diagnosticsSection: some View {
        JwDiagnosticsView(
            text: diagnosticText,
            isExpanded: $showDiagnostics,
            onStatus: { status = $0 },
            bundleText: { JwDiagnosticsExport.bundleText() }
        )
    }

    // MARK: - 动作

    /// 首次出现：已保存的账号按原规则自动登录；新账号需勾选隐私政策后手动提交。
    private func start() {
        remember = sharedStore.current.settings.jwAutoLogin
        baseUrl = JwEndpoints.initialBaseUrl
        let saved = JwKeychain.load()
        if let saved, remember, JwEndpoints.normalize(saved.baseUrl) == JwEndpoints.normalize(baseUrl) {
            username = saved.username
            password = saved.password
            loadedBase = JwEndpoints.normalize(baseUrl)
            autoRan = true
            status = "已记住账号密码，正在自动登录…"
            // 沿用已保存凭据的原有自动登录；首次手动登录仍须勾选。
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                readTimetable(auto: true)
            }
        } else {
            status = "填入学号和教务密码，点「读取课表」"
        }
    }

    /// 协议登录 → 读课表。失败只报一次，不自动重试。
    private func readTimetable(auto: Bool) {
        guard !busy else { return }
        guard auto || privacyAgreed else { status = "请先阅读并同意隐私政策"; return }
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
        baseUrl = rawBase
        autoRan = auto
        focusedField = nil
        busy = true
        status = auto ? "已记住账号密码，正在自动登录…" : "正在通过协议登录…"
        diagnosticText = ""
        showDiagnostics = false

        let client = JwProtocolSession.shared.client
        client.login(baseUrl: rawBase, username: user, password: password) { error in
            if let error {
                DispatchQueue.main.async { finishFailure(error, base: rawBase) }
                return
            }
            DispatchQueue.main.async { self.status = "登录成功，正在读取课表…" }
            client.personalTimetable(
                baseUrl: rawBase,
                saved: nil,
                recovery: nil,
                readCalendar: !sharedStore.current.semester.startDateManuallySet
            ) { parsed, error in
                DispatchQueue.main.async {
                    if let error {
                        finishFailure(error, base: rawBase)
                        return
                    }
                    guard let parsed else {
                        finishFailure(message: "课表接口没有返回内容", base: rawBase)
                        return
                    }
                    guard !parsed.courses.isEmpty else {
                        busy = false
                        autoRan = false
                        status = "没读到课程。确认学年学期选对了没有"
                        return
                    }
                    // 课表接口的 xsxx 里也带姓名/学号/班级：个人信息页坏了时先垫上，
                    // 「我的」页不要因为个人信息接口报错就显示「未获取」。
                    if let student = parsed.student {
                        sharedJwCache.mergeBasicProfile(basic: student)
                    }
                    if remember {
                        JwKeychain.save(JwCredentials(username: user, password: password, baseUrl: rawBase))
                        sharedStore.setJwAutoLogin(on: true)
                    }
                    // 读取成功才把地址存回设置（和安卓把 EXTRA_BASE_URL 回传父界面一样）。
                    // UI 测试用的假地址不落盘，免得污染真实默认地址。
                    if !JwEndpoints.hasBaseUrlOverride {
                        sharedStore.setJwBaseUrl(url: rawBase)
                    }
                    busy = false
                    status = "已识别 " + String(parsed.courses.count) + " 节课"
                    // 导入页只负责课表；顺手把「我的」页的数据也拉一次，这样登录后
                    // 去「我的」直接能刷新，不用再登录一遍（失败静默，不影响导入）。
                    refreshProfileInBackground(base: rawBase)
                    onFetched(parsed, autoRan)
                    dismiss()
                }
            }
        }
    }

    private func refreshProfileInBackground(base: String) {
        JwProtocolSession.shared.data.refreshProfile(base: base, saved: nil, progress: { _ in }) { _, _ in
            DispatchQueue.main.async { StoreWatcher.shared.revision += 1 }
        }
    }

    private func finishFailure(_ error: Error, base: String) {
        finishFailure(message: error.localizedDescription, base: base)
    }

    private func finishFailure(message: String, base: String) {
        busy = false
        autoRan = false
        focusedField = nil
        status = message.isEmpty ? "读取失败，稍后再试" : message
        diagnosticText = diagnostics(base: base)
        showDiagnostics = true
    }

    /// 诊断正文 = 这次登录的地址信息 + :core 的完整请求记录（最终 URL / 状态 / 重定向链 /
    /// 参数 / CSRF / 响应体前 2000 字）。不含密码、账号、Cookie 值。
    private func diagnostics(base: String) -> String {
        var lines = ["基础地址：" + base, "登录地址：" + JwUrl.shared.loginUrl(baseUrl: base)]
        lines.append(JwProtocolSession.shared.client.diagnosticsText())
        return lines.joined(separator: "\n")
    }

    /// 勾了「记住」且账号密码都填了才落盘。返回是否真的存了。
    @discardableResult
    private func saveIfRemembered() -> Bool {
        let user = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let base = JwEndpoints.normalize(baseUrl)
        guard privacyAgreed, remember, !user.isEmpty, !password.isEmpty, !base.isEmpty else { return false }
        let ok = JwKeychain.save(JwCredentials(username: user, password: password, baseUrl: base))
        sharedStore.setJwAutoLogin(on: true)
        loadedBase = base
        return ok
    }

    private func clearSaved() {
        JwKeychain.clear()
        sharedStore.setJwAutoLogin(on: false)
        remember = false
        username = ""
        password = ""
        loadedBase = ""
        autoRan = false
        status = "已清除保存的账号密码"
    }
}

// MARK: - 教务系统的固定路径与默认地址

/// 正方教务系统的固定路径（和安卓 JwProtocolClient 的常量一一对应）。
enum JwEndpoints {
    static let defaultBaseUrl = "http://jw.example.invalid"
    static let loginPage = "/jwglxt/xtgl/login_slogin.html"
    static let timetablePage = "/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151"
    static let timetableApi = "/jwglxt/kbcx/xskbcx_cxXsgrkb.html"

    /// 地址比较用的规范化：统一走 :core 的 normalizeBase（会去掉末尾斜杠和误填的 /jwglxt），
    /// 再忽略大小写。这样 base 里残留 /jwglxt 或尾斜杠时不会拼出双前缀/双斜杠。
    static func normalize(_ url: String) -> String {
        JwUrl.shared.normalizeBase(baseUrl: url).lowercased()
    }

    /// 设置里存过就用存的；空/空白时回落到默认地址。
    ///
    /// UI 测试可以通过环境变量 COURSETABLE_JW_BASE_URL 把它指向**本地假教务系统**，
    /// 这样跑自动化时绝不会碰到真实站点（真机上没人设这个变量）。
    static var hasBaseUrlOverride: Bool {
        !(ProcessInfo.processInfo.environment["COURSETABLE_JW_BASE_URL"] ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .isEmpty
    }

    static var initialBaseUrl: String {
        let override = ProcessInfo.processInfo.environment["COURSETABLE_JW_BASE_URL"] ?? ""
        if !override.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return JwUrl.shared.normalizeBase(baseUrl: override)
        }
        let stored = sharedStore.current.settings.jwBaseUrl
        let value = stored.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? defaultBaseUrl : stored
        return JwUrl.shared.normalizeBase(baseUrl: value)
    }
}

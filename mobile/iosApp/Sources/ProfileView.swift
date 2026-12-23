import SwiftUI
import WebKit
import PhotosUI
import SharedCore

/// 「我的」页：把教务系统当**数据源**，用 App 现有的设计语言（低饱和灰调 + 磨砂玻璃 + 圆角）
/// 画成原生界面，**不嵌网页**。和安卓 ProfileScreen.kt 一一对应。
///
/// 结构（二级菜单）：
/// - 顶部名片（头像 / 姓名 / 学号 / 学院·专业·班级），头像走教务照片接口；
/// - 个人信息 / 学业 / 教务服务 三个一级入口，点进去是二级（教务服务再下一级是 5 组 41 项）；
/// - 能读到数据的是**原生详情**；只能操作、拿不到数据的是**在教务页打开**；
/// - 底部：退出登录 / 清除本机缓存。
struct ProfileView: View {
    @ObservedObject private var management = AppManagementCenter.shared
    var onNavigationChanged: (Bool) -> Void = { _ in }
    /// 「我的成绩」「考试信息」和四格里的「考试」都直接去底栏成绩页（和安卓一致），不再开旧的横向表格。
    var onOpenGrades: () -> Void = {}
    var onNotice: (String) -> Void = { _ in }
    @ObservedObject private var fetcher = JwProfileFetcher.shared
    @ObservedObject private var watcher = StoreWatcher.shared
    @Environment(\.colorScheme) private var scheme
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    /// 系统「减少动态效果」开着时，二级菜单直接切换，不播推进/返回动画。
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var stack: [Route] = [.home]
    @State private var webTarget: WebTarget?
    @State private var showLogin = false
    @State private var confirmLogout = false
    @State private var confirmClear = false
    /// 「我的」页的失败现场默认收起：个人信息照常显示，需要时再展开 / 导出。
    @State private var showDiagnostics = false
    /// 这一步是「进入下一级」还是「返回上一级」——决定动画从哪边进、往哪边出。
    @State private var forward = true
    /// 用户自定义头像（覆盖教务照片，只存本机）。
    @State private var customAvatar: UIImage?
    @State private var avatarRevision = 0
    @State private var schoolPhoto: UIImage?
    @State private var photoSource = ""
    @State private var showAvatarPicker = false
    @State private var pickedAvatar: PhotosPickerItem?

    private let margin: CGFloat = CT.pagePadding

    private enum Route {
        case home
        case items(title: String, items: [JwNavItem])
        case native(title: String, target: JwNativeTarget)
        /// 设置也是「我的」栈里的一页（二级页），不再是顶层 Tab。
        case settings
        case appServices
        /// 「我的组织」：列表 → 详情 → 二维码 / 扫码，都在「我的」自己的栈里。
        case orgList
        case orgDetail(id: String, title: String)
        case orgQr
        case orgScan(orgId: String)

        var title: String {
            switch self {
            case .home: return "我的"
            case .items(let title, _): return title
            case .native(let title, _): return title
            case .settings: return "设置"
            case .appServices: return "消息中心"
            case .orgList: return "我的组织"
            case .orgDetail(_, let title): return title
            case .orgQr: return "我的课表二维码"
            case .orgScan: return "导入成员"
            }
        }
    }

    private struct WebTarget: Identifiable {
        let id = UUID()
        let title: String
        let url: String
    }

    var body: some View {
        let cache = sharedJwCache.current
        ZStack {
            // 二级/三级菜单的进入、退出：水平推进 + 淡入淡出（见 routeTransition）
            routeView(cache: cache)
                .id(routeKey)
                .transition(routeTransition)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(SecondaryRoute.animation(reduceMotion: reduceMotion), value: routeKey)
        .onAppear { onNavigationChanged(!isHome) }
        .task {
            let url = customAvatarURL
            let revision = avatarRevision
            let image = await Task.detached(priority: .userInitiated) {
                UIImage(contentsOfFile: url.path)?.preparingForDisplay()
            }.value
            guard !Task.isCancelled, revision == avatarRevision else { return }
            customAvatar = image
        }
        .task(id: cache.photoBase64) {
            let source = cache.photoBase64
            let image = await Task.detached(priority: .userInitiated) { () -> UIImage? in
                guard !source.isEmpty, let data = Data(base64Encoded: source) else { return nil }
                return UIImage(data: data)?.preparingForDisplay()
            }.value
            guard !Task.isCancelled, sharedJwCache.current.photoBase64 == source else { return }
            photoSource = source
            schoolPhoto = image
        }
        .onChange(of: routeKey) { _, _ in onNavigationChanged(!isHome) }
        .sheet(item: $webTarget) { target in
            JwWebSheet(title: target.title, url: target.url)
        }
        .sheet(isPresented: $showLogin) {
            JwLoginSheet(onDone: { watcher.revision += 1 })
        }
        .alert("退出教务登录", isPresented: $confirmLogout) {
            Button("取消", role: .cancel) { }
            Button("退出登录", role: .destructive) { logout() }
        } message: {
            Text("会清除教务系统的登录状态和本机缓存的个人信息，并清掉已保存的账号密码"
                + "（下次要用时重新输入）。课表数据不受影响。")
        }
        .alert("清除本机缓存", isPresented: $confirmClear) {
            Button("取消", role: .cancel) { }
            Button("清除", role: .destructive) {
                sharedJwCache.clear()
                watcher.revision += 1
            }
        } message: {
            Text("只清掉「我的」页缓存的个人信息 / 成绩 / 考试 / 头像，课表不动。")
        }
    }

    private var isHome: Bool {
        if case .home = stack.last { return true }
        return false
    }

    private var isAppServices: Bool {
        if case .appServices? = stack.last { return true }
        return false
    }

    private var isSettings: Bool {
        if case .settings = stack.last { return true }
        return false
    }

    private var currentTitle: String { stack.last?.title ?? "我的" }

    /// 视图身份：push/pop 时它一定变，SwiftUI 据此触发 transition。
    /// 组织详情用 id 而不是标题：两个同名组织之间切换也要触发过渡。
    private var routeKey: String {
        guard let route = stack.last else { return "empty" }
        switch route {
        case .orgDetail(let id, _): return "org-detail-" + id
        case .orgList: return "org-list"
        case .orgQr: return "org-qr"
        case .orgScan(let id): return "org-scan-" + id
        default: return "\(stack.count)-\(currentTitle)"
        }
    }

    /// 进入：从右边推进来；返回：从左边回来。动画本体在 SecondaryRoute（和课表子页共用）。
    private var routeTransition: AnyTransition {
        SecondaryRoute.transition(forward: forward)
    }

    @ViewBuilder
    private func routeView(cache: JwCache) -> some View {
        if case .orgScan(let orgId)? = stack.last {
            // 扫码页要独占整块高度放相机预览，和设置页一样不套 ScrollView。
            VStack(spacing: 0) {
                header(title: currentTitle)
                OrgScanView(orgId: orgId, onDone: { pop() })
                    .padding(.bottom, tabClearance)
            }
        } else {
            VStack(spacing: 0) {
                if !isHome {
                    // 设置页、消息中心页自带大标题，这里只放返回箭头、不叠标题。
                    header(title: isSettings || isAppServices ? "" : currentTitle)
                }
                if isSettings {
                    SettingsView(onAppServices: { push(.appServices) })
                } else if isAppServices {
                    AppServicesView(navigate: onNotice)
                } else {
                    ScrollView {
                        PullableScrollMark()
                        LazyVStack(alignment: .leading, spacing: 12) {
                            content(cache: cache)
                        }
                        .padding(.horizontal, margin)
                        .padding(.top, 12)
                        .padding(.bottom, 24 + tabClearance)
                    }
                    // 二维码页有两个输入框：往下滑就能收键盘，别让键盘把二维码挡死
                    .scrollDismissesKeyboard(.interactively)
                }
            }
        }
    }

    private func push(_ route: Route) {
        forward = true
        stack.append(route)
    }

    private func pop() {
        forward = false
        if !stack.isEmpty { stack.removeLast() }
    }

    // MARK: - 内容

    @ViewBuilder
    private func content(cache: JwCache) -> some View {
        if let route = stack.last {
            switch route {
            case .home:
                homeHeader()
                profileCard(cache: cache)
                // 刷新失败（含成绩 / 考试接口回错误页）时把现场摊开；
                // 和安卓「我的」页的 JwDiagnosticsPanel 是同一份内容。
                if showsDiagnostics(cache) {
                    JwDiagnosticsView(
                        text: JwProtocolSession.shared.client.diagnosticsText(),
                        isExpanded: $showDiagnostics,
                        bundleText: { JwDiagnosticsExport.bundleText() }
                    )
                }
                // 最常用的四个直达：考试、校历原本藏在「学业」下一级，组织和课表二维码原本占一整组。
                shortcutsCard(cache: cache)
                labeledSection("教务系统") {
                    entryGroup {
                        let sections = JwMenuCatalog.shared.sections
                        ForEach(Array(sections.enumerated()), id: \.offset) { index, section in
                            if index > 0 { divider(inset: true) }
                            entryRow(
                                title: section.title,
                                subtitle: section.profileSummary,
                                icon: section.profileIconPath,
                                tone: section.profileTone,
                                identifier: "profile-section-" + section.id
                            ) {
                                push(.items(title: section.title, items: section.items))
                            }
                        }
                    }
                }
                // 没配更新服务地址的包不显示：点进去也只有空页面（和安卓一致）
                if management.configured {
                    labeledSection("徐小助") {
                        entryGroup {
                            entryRow(
                                title: "消息中心",
                                subtitle: management.unreadCount > 0 ? "\(management.unreadCount) 条新消息" : "开发团队的消息",
                                icon: ProfileIconGeometry.shared.BELL,
                                tone: .clay,
                                badge: management.unreadCount > 0 ? String(min(management.unreadCount, 99)) : nil,
                                identifier: "profile-app-services"
                            ) { push(.appServices) }
                        }
                    }
                }
                labeledSection("账号") { footerGroup() }

            case .appServices:
                EmptyView()
            case .items(_, let items):
                entryGroup {
                    ForEach(Array(items.enumerated()), id: \.offset) { index, item in
                        if index > 0 { divider(inset: true) }
                        menuRow(item: item, cache: cache)
                    }
                }
                if items.contains(where: { $0.opensWeb }) {
                    webFootnote()
                }

            case .native(_, let target):
                nativeContent(cache: cache, target: target)

            case .orgList:
                OrgListView { org in
                    push(.orgDetail(id: org.id, title: org.name))
                }

            case .orgDetail(let id, _):
                OrgDetailView(
                    orgId: id,
                    onOpenQr: { push(.orgQr) },
                    onOpenScan: { push(.orgScan(orgId: id)) },
                    onDeleted: { pop() }
                )

            case .orgQr:
                OrgQrView()

            // 扫码 / 设置走上面的独立分支（不套 ScrollView），这里只是让 switch 完整。
            case .orgScan, .settings:
                EmptyView()
            }
        }
    }

    @ViewBuilder
    private func nativeContent(cache: JwCache, target: JwNativeTarget) -> some View {
        if let group = target as? JwNativeTarget.ProfileGroup {
            let fields = cache.profile?.groups.first { $0.title == group.title }?.fields ?? []
            profileFieldsCard(fields)
        } else if target is JwNativeTarget.Grades {
            tablesCard(cache.grades, emptyText: "还没有成绩数据")
        } else if target is JwNativeTarget.Exams {
            tablesCard(cache.exams, emptyText: "还没有考试安排")
        } else {
            emptyHint("课表在底部「课表」页")
        }
    }

    // MARK: - 名片

    /// 眉标 + 衬线标题，右边圆形设置按钮；去掉了原来那句口号，首屏多留给内容（和安卓 HomeHeader 一致）。
    private func homeHeader() -> some View {
        HStack(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 4) {
                Kicker(text: "MY CAMPUS", color: accent.ctAsTextAccent)
                Text("我的校园").font(.system(.largeTitle, design: .serif))
            }
            Spacer(minLength: 0)
            // 设置入口：从名片中间挪到页头右上角，点进去是「我的」的二级页
            Button {
                push(.settings)
            } label: {
                ProfileGlyph(path: ProfileIconGeometry.shared.SETTINGS, size: 21)
                    .foregroundStyle(Color.primary)
                    .frame(width: 44, height: 44)
                    .background(CT.contentSolid(scheme), in: Circle())
                    .overlay(Circle().strokeBorder(CT.contentCardStroke(scheme), lineWidth: 1))
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("设置")
            .accessibilityIdentifier("profile-settings")
        }
        .padding(.top, 10)
        .padding(.bottom, 4)
    }

    private func profileCard(cache: JwCache) -> some View {
        let profile = cache.profile
        let name = (profile?.name.isEmpty == false) ? profile!.name : "欢迎，同学"
        let identity = identityParts(profile)
        let photo = customAvatar ?? (photoSource == cache.photoBase64 ? schoolPhoto : nil)
        let studentId = profile?.studentId ?? ""

        return VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .center, spacing: 16) {
                avatar(photo: photo, name: profile?.name ?? "")
                VStack(alignment: .leading, spacing: 2) {
                    Text(name)
                        .font(.system(.title2, design: .serif))
                        .foregroundStyle(Color.primary)
                        .lineLimit(1)
                    Text(studentId.isEmpty ? "登录后查看成绩、考试和个人信息" : studentId)
                        .font(.subheadline)
                        .foregroundStyle(Color.ctSecondary)
                }
                Spacer(minLength: 0)
            }

            // 学院 / 专业 / 班级拆成小胶囊：长名字自动换行，不再挤成一行省略号。
            if !identity.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(Array(identity.enumerated()), id: \.offset) { _, tag in
                        Text(tag)
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(
                                Color(argb: scheme == .dark ? DesignTokens.shared.DARK_SOFT : DesignTokens.shared.SOFT),
                                in: Capsule()
                            )
                    }
                }
                .padding(.top, 14)
            }

            Divider()
                .overlay(CT.contentCardStroke(scheme))
                .padding(.vertical, 12)

            // 未登录 / 会话过期：卡片里**直接**给登录入口（复用 :core 的 showsLoginEntry 判定，
            // 不再等用户点「刷新」才发现要登录）；已登录只保留「刷新」。
            let showLogin = cache.showsLoginEntry
            HStack(alignment: .center, spacing: 8) {
                Circle()
                    .fill(statusDotColor(cache: cache))
                    .frame(width: 7, height: 7)
                Text(statusLabel(cache: cache))
                    .font(.caption)
                    .foregroundStyle(statusColor(cache: cache))
                    .lineLimit(2)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("profile-status")
                if !showLogin {
                    refreshPill()
                }
            }

            if showLogin {
                // 和安卓一样是一整条实心入口（borderedProminent 的底色只包住文字，
                // 视觉上不够「明确」，这里自己画底）。
                Button { openLogin() } label: {
                    Text(cache.loginEntryLabel)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(scheme == .dark ? CT.ink900 : Color.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(
                            (scheme == .dark ? CT.accent : CT.accentSolid),
                            in: Capsule()
                        )
                }
                .buttonStyle(.plain)
                .padding(.top, 12)
                .accessibilityIdentifier("profile-login")
            }

            // 进度条内联在名片里：读完了原地变成结果，不再另开页面
            if fetcher.busy {
                ProgressView()
                    .progressViewStyle(.linear)
                    .padding(.top, 10)
                    .accessibilityIdentifier("profile-progress")
            }
        }
        .padding(.horizontal, 18)
        .padding(.top, 18)
        .padding(.bottom, 14)
        .heroCard()
        // 注意：这里**不要**再给整张卡加 accessibilityIdentifier——
        // 实测它会把卡片子树并成一个元素，里面的 profile-refresh / profile-status
        // 在 XCUITest 里就找不到了（UI 测试会红）。
    }

    private func refreshPill() -> some View {
        let label = fetcher.busy ? "读取中…" : "刷新"
        return Button { fetcher.refresh() } label: {
            HStack(spacing: 5) {
                ProfileGlyph(path: ProfileIconGeometry.shared.REFRESH, size: 15)
                Text(label).font(.footnote.weight(.semibold))
            }
            .foregroundStyle(accent.ctAsTextAccent)
            .padding(.leading, 10)
            .padding(.trailing, 13)
            .padding(.vertical, 7)
            .background(accent.opacity(scheme == .dark ? 0.24 : 0.14), in: Capsule())
            .opacity(fetcher.busy ? 0.6 : 1)
        }
        .buttonStyle(.plain)
        .disabled(fetcher.busy)
        // UI 测试按 label 判断「读取中」是否结束，图标不能混进 label
        .accessibilityLabel(label)
        .accessibilityIdentifier("profile-refresh")
    }

    private func identityParts(_ profile: JwProfile?) -> [String] {
        guard let profile else { return [] }
        return [profile.college, profile.major, profile.className].filter { !$0.isEmpty }
    }

    /// 「我的」页刷新失败（包括成绩 / 考试接口回错误页）时显示诊断面板。
    private func showsDiagnostics(_ cache: JwCache) -> Bool {
        !cache.lastError.isEmpty || !(fetcher.message ?? "").isEmpty
    }

    private func statusLabel(cache: JwCache) -> String {
        if fetcher.busy { return fetcher.status }
        if let message = fetcher.message, !message.isEmpty { return message }
        if !cache.lastError.isEmpty { return cache.lastError }
        let synced = ProfileHomeKt.syncedAtLabel(
            epochMs: cache.updatedAtEpochMs,
            nowEpochMs: Int64(Date().timeIntervalSince1970 * 1000)
        )
        return synced.isEmpty ? "还没有读取到教务数据" : "已同步 · " + synced
    }

    /// 状态点：读取中 = 强调色，出错 = 红，正常 = 灰绿，还没数据 = 灰。
    private func statusDotColor(cache: JwCache) -> Color {
        if fetcher.busy { return accent }
        if !(fetcher.message ?? "").isEmpty || !cache.lastError.isEmpty { return CT.danger }
        if cache.updatedAtEpochMs > 0 {
            return Color(argb: scheme == .dark ? DesignTokens.shared.DARK_TONE_SAGE : DesignTokens.shared.TONE_SAGE)
        }
        return Color.ctTertiary
    }

    private func statusColor(cache: JwCache) -> Color {
        if fetcher.busy { return Color.ctSecondary }
        if (fetcher.message ?? "").isEmpty && cache.lastError.isEmpty { return Color.ctSecondary }
        return CT.danger
    }

    private func avatar(photo: UIImage?, name: String) -> some View {
        Menu {
            Button {
                showAvatarPicker = true
            } label: {
                Label("从相册选择", systemImage: "photo.on.rectangle")
            }
            if customAvatar != nil {
                Button(role: .destructive) {
                    clearCustomAvatar()
                } label: {
                    Label("恢复教务头像", systemImage: "arrow.uturn.backward")
                }
            }
        } label: {
            ZStack {
                Circle().fill(accent.opacity(0.18))
                if let photo {
                    Image(uiImage: photo)
                        .resizable()
                        .scaledToFill()
                        .clipShape(Circle())
                } else {
                    Text(name.isEmpty ? "我" : String(name.prefix(1)))
                        .font(.system(.title2, design: .serif))
                        .foregroundStyle(accent)
                }
                // 右下角小相机：提示头像可以点
                Circle()
                    .fill(accent)
                    .frame(width: 20, height: 20)
                    .overlay {
                        Image(systemName: "camera.fill")
                            .font(.system(size: 8, weight: .bold))
                            .foregroundStyle(Color.white)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            }
            .frame(width: 64, height: 64)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("头像，点按更换")
        .accessibilityIdentifier("profile-avatar")
        .photosPicker(isPresented: $showAvatarPicker, selection: $pickedAvatar, matching: .images)
        .onChange(of: pickedAvatar) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let image = UIImage(data: data) {
                    await MainActor.run {
                        saveCustomAvatar(image)
                        pickedAvatar = nil
                    }
                }
            }
        }
    }

    private var customAvatarURL: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("profile_avatar.jpg")
    }

    private func saveCustomAvatar(_ image: UIImage) {
        let maxSide: CGFloat = 512
        let scale = min(1, maxSide / max(image.size.width, image.size.height))
        let size = CGSize(
            width: max(1, image.size.width * scale),
            height: max(1, image.size.height * scale)
        )
        let resized = UIGraphicsImageRenderer(size: size).image { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
        }
        guard let data = resized.jpegData(compressionQuality: 0.9) else { return }
        try? data.write(to: customAvatarURL)
        avatarRevision += 1
        customAvatar = resized
    }

    private func clearCustomAvatar() {
        try? FileManager.default.removeItem(at: customAvatarURL)
        avatarRevision += 1
        customAvatar = nil
    }

    // MARK: - 列表

    private func entryGroup<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 0) { content() }
            .frame(maxWidth: .infinity)
            .contentCard()
    }

    /// [inset] = 带图标的行之间，分割线从文字左缘起（让出图标那一列）。
    private func divider(inset: Bool = false) -> some View {
        Divider()
            .overlay(CT.contentCardStroke(scheme))
            .padding(.leading, inset ? 16 + Self.rowIconSize + 14 : 0)
    }

    private static let rowIconSize: CGFloat = 36

    /// 行尾：进下一页画箭头；在教务网页里打开画外链标记（代替原来的「在教务页打开」副标题）；
    /// 打开确认框的操作（清缓存 / 退出）不是「进下一页」，什么都不画。
    private enum RowTrailing { case chevron, external, hidden }

    private func entryRow(
        title: String,
        subtitle: String,
        icon: String? = nil,
        tone: IconTone = .neutral,
        titleColor: Color = .primary,
        trailing: RowTrailing = .chevron,
        /// 行尾箭头前的小胶囊文字（未读数）。
        badge: String? = nil,
        identifier: String? = nil,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                if let icon {
                    IconChip(path: icon, tone: tone, size: Self.rowIconSize)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.body)
                        .foregroundStyle(titleColor)
                    if !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                    }
                }
                Spacer(minLength: 0)
                if let badge {
                    Text(badge)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 1)
                        .background(accent, in: Capsule())
                }
                switch trailing {
                case .chevron:
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Color.ctTertiary)
                case .external:
                    ProfileGlyph(path: ProfileIconGeometry.shared.EXTERNAL, size: 16)
                        .foregroundStyle(Color.ctTertiary)
                case .hidden:
                    EmptyView()
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, icon == nil ? 14 : 11)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(identifier ?? title)
        .accessibilityHint(trailing == .external ? "在教务页打开" : "")
    }

    /// 二级条目：图标按标题关键词挑（:core `jwMenuGlyph`），学校改名 / 加新项也能配上。
    private func menuRow(item: JwNavItem, cache: JwCache) -> some View {
        let title = item.displayTitle(menuTitles: cache.menuTitles)
        let glyph = JwMenuGlyphKt.jwMenuGlyph(title: title)
        return entryRow(
            title: title,
            subtitle: item.children.isEmpty ? "" : String(item.children.count) + " 项",
            icon: ProfileIconGeometry.shared.pathFor(glyph: glyph),
            tone: ProfileIconGeometry.shared.toneFor(glyph: glyph),
            trailing: item.opensWeb ? .external : .chevron,
            identifier: "profile-item-" + item.id
        ) {
            open(item: item, cache: cache)
        }
    }

    /// 列表里有要跳教务网页的项时，在底下说明一次外链标记的意思，不再每行写一遍。
    private func webFootnote() -> some View {
        HStack(spacing: 6) {
            ProfileGlyph(path: ProfileIconGeometry.shared.EXTERNAL, size: 13)
            Text("带这个标记的会在教务网页里打开，其余在 App 里直接看")
                .font(.caption2)
        }
        .foregroundStyle(Color.ctSecondary)
        .padding(.leading, 6)
    }

    private func footerGroup() -> some View {
        entryGroup {
            entryRow(title: "清除本机缓存", subtitle: "清掉本页缓存的数据，课表不动",
                     icon: ProfileIconGeometry.shared.TRASH, tone: .neutral, trailing: .hidden,
                     identifier: "profile-clear") { confirmClear = true }
            divider(inset: true)
            entryRow(title: "退出登录", subtitle: "清除教务登录状态与已保存的账号",
                     icon: ProfileIconGeometry.shared.LOGOUT, tone: .danger,
                     titleColor: scheme == .dark ? Color(argb: DesignTokens.shared.DARK_TONE_DANGER) : CT.danger,
                     trailing: .hidden,
                     identifier: "profile-logout") { confirmLogout = true }
        }
    }

    /// 小节标签 + 分组卡（和安卓 SectionLabel 一样：灰色、带字距、紧贴它的那张卡）。
    private func labeledSection<Content: View>(_ label: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label)
                .font(.caption.weight(.medium))
                .tracking(1.2)
                .foregroundStyle(Color.ctSecondary)
                .padding(.leading, 4)
                .padding(.top, 8)
            content()
        }
    }

    /// 四格快捷入口；内容和顺序在 :core `ProfileShortcut`，和安卓一致。
    /// 组织 / 二维码沿用原来的 profile-org / profile-qr 标识（UI 测试按它找）。
    private func shortcutsCard(cache: JwCache) -> some View {
        HStack(spacing: 0) {
            ForEach(ProfileShortcut.entries, id: \.self) { shortcut in
                Button {
                    openShortcut(shortcut, cache: cache)
                } label: {
                    VStack(spacing: 8) {
                        IconChip(path: shortcut.iconPath, tone: shortcut.tone, size: 48, iconSize: 26)
                        Text(shortcut.label)
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(Color.primary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier(shortcutIdentifier(shortcut))
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity)
        .contentCard()
    }

    private func shortcutIdentifier(_ shortcut: ProfileShortcut) -> String {
        switch shortcut {
        case .timetableqr: return "profile-qr"
        case .organizations: return "profile-org"
        case .exams: return "profile-shortcut-exams"
        default: return "profile-shortcut-calendar"
        }
    }

    /// 考试 / 校历走目录里的同一项（和从「学业」点进去是同一页）；二维码、组织是 App 自己的页。
    private func openShortcut(_ shortcut: ProfileShortcut, cache: JwCache) {
        if let item = shortcut.catalogItem {
            open(item: item, cache: cache)
        } else if shortcut == .timetableqr {
            // 我的课表二维码：不依赖组织，没创建组织也能直接给对方扫。
            push(.orgQr)
        } else {
            push(.orgList)
        }
    }

    private func open(item: JwNavItem, cache: JwCache) {
        let title = item.displayTitle(menuTitles: cache.menuTitles)
        if !item.children.isEmpty {
            push(.items(title: title, items: item.children))
            return
        }
        if let target = item.native {
            if target is JwNativeTarget.Timetable { return }
            if target is JwNativeTarget.Grades || target is JwNativeTarget.Exams {
                onOpenGrades()
                return
            }
            push(.native(title: title, target: target))
            return
        }
        if !item.path.isEmpty {
            // 路径一律交给 JwUrl.resolve 补 /jwglxt（实测不带前缀会 404 "Sorry, Page Not Found"）
            openWeb(title: title, path: item.path)
        }
    }

    private func openWeb(title: String, path: String) {
        let base = JwUrl.shared.normalizeBase(baseUrl: JwEndpoints.initialBaseUrl)
        webTarget = WebTarget(title: title, url: JwUrl.shared.resolve(baseUrl: base, path: path))
    }

    /// 会话过期又没能自动重登时的出口：打开原生协议登录（不再用 WebView 做登录）。
    private func openLogin() {
        showLogin = true
    }

    private func logout() {
        RankingCenter.shared.clear()
        AcademicWatchCenter.shared.clearNotifications()
        JwKeychain.clear()
        sharedStore.setJwAutoLogin(on: false)
        sharedJwCache.clear()
        // 协议会话的 Cookie + 内存身份一起清（这是真正的登录态）
        JwProtocolSession.shared.clear()
        // 只读网页（「在教务页打开」）的 WebView Cookie 也清掉，下次要重新登录
        let store = WKWebsiteDataStore.default()
        store.httpCookieStore.getAllCookies { cookies in
            cookies.forEach { store.httpCookieStore.delete($0) }
        }
        watcher.revision += 1
    }

    // MARK: - 详情

    private func header(title: String) -> some View {
        HStack(spacing: 4) {
            Button {
                pop()
            } label: {
                Image(systemName: "chevron.left")
                    .font(.body.weight(.semibold))
                    .frame(width: 40, height: 34)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("profile-back")

            // 设置页那一栏只放返回箭头（它自己有个大标题「设置」），其余下钻页显示标题。
            if !title.isEmpty {
                Text(title)
                    .font(.headline)
                    .lineLimit(1)
            }

            Spacer(minLength: 0)
        }
        .padding(.horizontal, 8)
        .padding(.top, 2)
        .padding(.bottom, 4)
    }

    @ViewBuilder
    private func profileFieldsCard(_ fields: [JwField]) -> some View {
        if fields.isEmpty {
            emptyHint("这一项暂时没有数据。先在「导入」页登录教务系统，再回「我的」刷新。")
        } else {
            entryGroup {
                ForEach(Array(fields.enumerated()), id: \.offset) { index, field in
                    if index > 0 { divider() }
                    HStack(alignment: .top, spacing: 12) {
                        Text(field.label)
                            .font(.subheadline)
                            .foregroundStyle(Color.ctSecondary)
                            .frame(width: 96, alignment: .leading)
                        Text(field.value)
                            .font(.subheadline)
                            .foregroundStyle(Color.primary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
            }
        }
    }

    @ViewBuilder
    private func tablesCard(_ tables: [JwTable], emptyText: String) -> some View {
        let nonEmpty = tables.filter { !$0.rows.isEmpty }
        if nonEmpty.isEmpty {
            emptyHint(emptyText + "。先在「导入」页登录教务系统，再回「我的」刷新。")
        } else {
            ForEach(Array(nonEmpty.enumerated()), id: \.offset) { _, table in
                tableCard(table)
            }
        }
    }

    private func tableCard(_ table: JwTable) -> some View {
        let columnCount = max(table.headers.count, table.rows.map { $0.count }.max() ?? 0)
        // 列宽按该列最长文本估：中文一个字约 13pt，夹在 64..200
        let widths: [CGFloat] = (0..<columnCount).map { column in
            let longest = ([table.headers.indices.contains(column) ? table.headers[column] : ""]
                + table.rows.map { $0.indices.contains(column) ? $0[column] : "" })
                .map { $0.count }
                .max() ?? 1
            return CGFloat(min(max(longest * 13, 64), 200))
        }
        return VStack(alignment: .leading, spacing: 8) {
            if !table.title.isEmpty {
                Text(table.title)
                    .font(.subheadline.weight(.semibold))
            }
            ScrollView(.horizontal, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 6) {
                    tableRow(
                        cells: (0..<columnCount).map { table.headers.indices.contains($0) ? table.headers[$0] : "" },
                        widths: widths,
                        header: true
                    )
                    Divider().overlay(CT.contentCardStroke(scheme))
                    ForEach(Array(table.rows.enumerated()), id: \.offset) { _, row in
                        tableRow(
                            cells: (0..<columnCount).map { row.indices.contains($0) ? row[$0] : "" },
                            widths: widths,
                            header: false
                        )
                    }
                }
                .padding(.horizontal, 16)
            }
        }
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentCard()
    }

    private func tableRow(cells: [String], widths: [CGFloat], header: Bool) -> some View {
        HStack(spacing: 0) {
            ForEach(Array(cells.enumerated()), id: \.offset) { index, cell in
                Text(cell)
                    .font(header ? .caption.weight(.semibold) : .caption)
                    .foregroundStyle(header ? Color.ctSecondary : Color.primary)
                    .frame(width: widths.indices.contains(index) ? widths[index] : 80, alignment: .leading)
                    .padding(.trailing, 8)
            }
        }
    }

    private func emptyHint(_ text: String) -> some View {
        Text(text)
            .font(.subheadline)
            .foregroundStyle(Color.ctSecondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .contentCard()
    }
}

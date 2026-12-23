import SwiftUI
import UIKit
import QuartzCore
import SharedCore

/// 页面。
///
/// `isPrimary` 的五个进**底部标签栏**（课表 / 助手 / 成绩 / 小工具 / 我的），顺序即枚举顺序；
/// 顶栏是「课程 / 导入」两个图标，**设置已挪进「我的」页**（名片右上角齿轮）。
///
/// 主页使用悬浮胶囊；顶部下拉窗帘仍复用 :core 的 MenuPullPhysics。
enum HomeTab: String, CaseIterable, Identifiable {
    case timetable
    case assistant
    case grades
    case tools
    case profile
    case courses
    case importPdf

    var id: String { rawValue }

    /// 进底部标签栏的主页面。
    var isPrimary: Bool {
        switch self {
        case .timetable, .assistant, .grades, .tools, .profile: return true
        case .courses, .importPdf: return false
        }
    }

    /// 顶栏那一行图标：课程 / 导入。设置已挪进「我的」页，不再占顶栏位置。
    var inTopBar: Bool {
        switch self {
        case .courses, .importPdf: return true
        case .timetable, .assistant, .grades, .tools, .profile: return false
        }
    }

    var label: String {
        switch self {
        case .timetable: return "课表"
        case .assistant: return "助手"
        case .grades: return "成绩"
        case .tools: return "小工具"
        case .profile: return "我的"
        case .courses: return "课程"
        case .importPdf: return "导入"
        }
    }

    /// 顶部操作与其他系统入口使用的 SF Symbols；主底栏使用两端一致的线稿。
    var systemImage: String {
        switch self {
        case .timetable: return "calendar"
        case .assistant: return "bubble.left"
        case .grades: return "chart.bar"
        case .tools: return "wrench.and.screwdriver"
        case .profile: return "person"
        case .courses: return "list.bullet"
        case .importPdf: return "square.and.arrow.down"
        }
    }
}

/// 页面铺满底部，胶囊独立覆盖在页面上方；主页面保持身份和滚动状态。
@MainActor
struct HomeShellView: View {
    @ObservedObject private var management = AppManagementCenter.shared
    @ObservedObject private var timetableChanges = StoreWatcher.shared.timetable
    /// 自动同步课表：成功时它给一句轻提示，这里借现有的 toast 弹出来。
    @ObservedObject private var autoSync = JwAutoSyncCenter.shared
    @ObservedObject private var toastCenter = ToastCenter.shared
    /// 前台查到新成绩 / 考试时弹「查看」；点了成绩通知时切到成绩页。
    @ObservedObject private var academicWatch = AcademicWatchCenter.shared
    @State private var academicPrompt: String?
    @State private var importantAnnouncement: AppAnnouncement?
    @State private var noticeBanner: AppAnnouncement?
    @State private var tab: HomeTab = ProcessInfo.processInfo.arguments.contains("-uiTesting") ? .timetable : .assistant
    @State private var assistantTool: ToolsView.Tool?
    /// 键盘是否打开：在助手页打字时隐藏底部胶囊，输入框直接贴着键盘（和安卓一致）。
    @State private var keyboardShown = false
    /// 课表标签自己的子页（课程 / 导入）：返回先回课表，底栏仍高亮「课表」。
    /// 和「我的 → 设置」同一套语义（见 HANDOFF 第 48 节），不是顶层页。
    @State private var timetableRoute: HomeTab?
    /// 子页推进方向（true = 进入，false = 返回），给 SecondaryRoute 用。
    @State private var timetableForward = true
    @Environment(\.colorScheme) private var envScheme
    @Environment(\.scenePhase) private var scenePhase
    /// 下拉窗帘的驱动：跟手弹簧 / 速度预测 / 橡皮筋 / 松手吸附全在 :core 的 MenuPullPhysics，
    /// 和安卓、以及旧版下拉菜单用的是同一份实现。
    @State private var pull = MenuPullModel(fullHeight: CurtainLayout.fullHeight)
    /// 系统「减少动态效果」：程序性开合直接跳过去，不跑弹簧。
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// 导入完成之类的一次性提示（安卓那边是 snackbar）。
    @State private var toast: String?

    @State private var navigationMotion = PrimaryTabMotion()
    private var pagePosition: CGFloat { navigationMotion.position }
    @State private var pageDragOrigin: CGFloat?
    @GestureState private var pageTouchActive = false
    @GestureState private var curtainTouchActive = false
    @State private var profileCanGoBack = false
    @Environment(\.layoutDirection) private var layoutDirection
    @Environment(\.duoSideBarActive) private var duoSideBarActive
    private let tabBridge = PrimaryTabBridge.shared
    @ScaledMetric(relativeTo: .caption) private var tabLabelHeight: CGFloat = 15

    private var tabs: [HomeTab] { HomeTab.allCases.filter { $0.isPrimary } }
    private var tabClearance: CGFloat { max(48, 31 + tabLabelHeight) + 24 }

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .top) {
                CurtainPanelView(
                    greeting: greeting,
                    selected: timetableRoute ?? tab,
                    pull: pull,
                    onSelect: { select($0) }
                )
                let contentWidth = duoSideBarActive ? max(0, geo.size.width - 72) : geo.size.width
                card(width: contentWidth)
                    .frame(width: contentWidth, alignment: .leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .ignoresSafeArea(.container, edges: .bottom)
            }
            .overlay(alignment: .bottom) {
                if !duoSideBarActive && !(tab == .assistant && keyboardShown) {
                    TabBarMotionHost(
                        motion: navigationMotion,
                        selected: tab,
                        reduceMotion: reduceMotion,
                        onSelect: select,
                        onDragStart: {
                            navigationMotion.beginDrag()
                            pageDragOrigin = pagePosition
                            dismissKeyboard()
                            pull.setOpen(false)
                        },
                        onDragEnd: { index in
                            select(tabs[index])
                            pageDragOrigin = nil
                        }
                    )
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
                }
            }
            .environment(\.primaryTabClearance, tabClearance + geo.safeAreaInsets.bottom)
        }
        .background { DesignCanvas() }
        .overlay(alignment: .bottom) {
            if let toast {
                Text(toast)
                    .font(.subheadline)
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Color.black.opacity(0.82), in: Capsule())
                    // 抬到底部标签栏上面，别把标签盖住
                    .padding(.bottom, tabClearance + 8)
                    .accessibilityIdentifier("toast")
            }
        }
        .animation(.easeInOut(duration: 0.2), value: toast)
        // 和安卓带「查看」的 snackbar 一样：停 10 秒，点了直达成绩页（切到有新内容的学期）。
        .overlay(alignment: .bottom) {
            if let academicPrompt {
                HStack(spacing: 12) {
                    Text(academicPrompt)
                        .font(.subheadline)
                        .foregroundStyle(.white)
                        .lineLimit(2)
                    Button("查看") {
                        self.academicPrompt = nil
                        academicWatch.openGrades()
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(CT.accent)
                    .accessibilityIdentifier("academic-prompt-view")
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(Color.black.opacity(0.82), in: Capsule())
                .padding(.horizontal, 16)
                .padding(.bottom, tabClearance + (toast == nil ? 8 : 56))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: academicPrompt)
        // 调课后的「撤销」（安卓带 action 的 snackbar）
        .overlay(alignment: .bottom) {
            if let item = toastCenter.actionToast {
                HStack(spacing: 12) {
                    Text(item.text)
                        .font(.subheadline)
                        .foregroundStyle(.white)
                        .lineLimit(2)
                    Button(item.actionLabel) {
                        toastCenter.actionToast = nil
                        item.action()
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(CT.accent)
                    .accessibilityIdentifier("toast-action")
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(Color.black.opacity(0.82), in: Capsule())
                .padding(.horizontal, 16)
                .padding(.bottom, tabClearance + 8)
                .task(id: item.id) {
                    try? await Task.sleep(nanoseconds: 10_000_000_000)
                    if toastCenter.actionToast?.id == item.id { toastCenter.actionToast = nil }
                }
            }
        }
        .animation(.easeInOut(duration: 0.2), value: toastCenter.actionToast?.id)
        .onChange(of: toastCenter.actionToast?.id) { _, id in
            if id != nil { toast = nil }
        }
        .overlay(alignment: .top) {
            if let item = noticeBanner, tab == .timetable && timetableRoute == nil {
                HStack(spacing: 6) {
                    Button {
                        management.markRead(item.id)
                        noticeBanner = nil
                        importantAnnouncement = item
                    } label: {
                        NoticeRow(item: item, unread: false, compact: true)
                    }.buttonStyle(.plain)
                    Button { noticeBanner = nil } label: {
                        Image(systemName: "xmark").foregroundStyle(Color.ctSecondary).font(.caption).frame(width: 32, height: 44)
                    }.accessibilityLabel("收起")
                }.padding(.leading, 14).padding(.trailing, 6)
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 21))
                    .shadow(color: .black.opacity(0.13), radius: 14, y: 5)
                    .padding(.horizontal, 14).padding(.top, 6)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .task(id: item.id) {
                        do { try await Task.sleep(nanoseconds: 4_500_000_000) } catch { return }
                        if noticeBanner?.id == item.id { noticeBanner = nil }
                    }
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.24), value: noticeBanner?.id)
        .sheet(isPresented: Binding(get: { importantAnnouncement != nil }, set: { if !$0 { importantAnnouncement = nil } })) {
            if let item = importantAnnouncement { NoticeSheet(item: item, navigate: openNotice) }
        }
        // 深浅色跟着设置走（null = 跟随系统）
        .preferredColorScheme(colorScheme)
        // 打开 App 试一次自动同步（资格 + 节流在 JwAutoSync 里）
        .onAppear {
            tabBridge.selected = tab
            tabBridge.onSelect = { select($0) }
            navigationMotion.select(CGFloat(tabs.firstIndex(of: tab) ?? 0), animated: false, spring: false)
            autoSync.maybeRun()
            pull.reduceMotion = reduceMotion
            // 冷启动是点成绩通知进来的：外壳出来之前请求就已经在了
            consumeOpenGrades()
            maybeShowImportantAnnouncement()
        }
        .onDisappear { navigationMotion.stop() }
        .onReceive(NotificationCenter.default.publisher(for: .init("open-own-timetable"))) { _ in
            select(.timetable)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.12)) { keyboardShown = true }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { keyboardShown = false }
        }
        .onChange(of: reduceMotion) { _, enabled in
            pull.reduceMotion = enabled
            if enabled { navigationMotion.select(CGFloat(tabs.firstIndex(of: tab) ?? 0), animated: false, spring: false) }
        }
        // 进「我的」也试一次
        .onChange(of: tab) { _, newTab in
            if newTab == .profile { autoSync.maybeRun() }
            if newTab != .timetable { noticeBanner = nil } else { maybeShowImportantAnnouncement() }
        }
        // 自动同步成功 → 用现有的 toast 轻提示一句
        .onChange(of: autoSync.toast) { _, message in
            guard let message else { return }
            autoSync.toast = nil
            showToast(message)
        }
        .onChange(of: toastCenter.message) { _, message in
            guard let message else { return }
            toastCenter.message = nil
            showToast(message)
        }
        .onChange(of: academicWatch.announcement.count) { _, count in
            guard count > 0 else { return }
            let title = JwAcademicWatch.shared.title(changes: academicWatch.announcement)
            academicWatch.announcement = []
            showAcademicPrompt(title)
        }
        .onChange(of: academicWatch.pendingOpenGrades) { _, pending in
            if pending { consumeOpenGrades() }
        }
        .onChange(of: management.busy) { _, busy in
            if !busy { maybeShowImportantAnnouncement() }
        }
        .onChange(of: timetableChanges.revision) { _, _ in maybeShowImportantAnnouncement() }
        .onChange(of: management.announcements.map(\.id)) { _, ids in
            if let current = noticeBanner, !ids.contains(current.id) { noticeBanner = nil }
            if let current = importantAnnouncement, !ids.contains(current.id) { importantAnnouncement = nil }
            maybeShowImportantAnnouncement()
        }
        // RootView 切回前台时先重置本轮提醒，再由这里读取，避免子视图抢先消费旧状态。
        .onChange(of: management.updatePrompt) { _, update in
            if update != nil {
                noticeBanner = nil
                importantAnnouncement = nil
            } else {
                maybeShowImportantAnnouncement()
            }
        }
        .onChange(of: management.noticeSession) { _, _ in maybeShowImportantAnnouncement() }
        .onChange(of: timetableRoute) { _, route in
            if route == nil { maybeShowImportantAnnouncement() } else { noticeBanner = nil }
        }
    }

    private func consumeOpenGrades() {
        guard academicWatch.pendingOpenGrades else { return }
        academicWatch.pendingOpenGrades = false
        academicPrompt = nil
        select(.grades)
    }

    private func showAcademicPrompt(_ text: String) {
        academicPrompt = text
        Task {
            try? await Task.sleep(nanoseconds: 10_000_000_000)
            if academicPrompt == text { academicPrompt = nil }
        }
    }

    private func maybeShowImportantAnnouncement() {
        guard tab == .timetable, timetableRoute == nil, scenePhase == .active,
              sharedStore.current.settings.onboardingDone, !ReminderScheduler.shared.waitingForLogin,
              importantAnnouncement == nil, noticeBanner == nil, let item = management.nextPrompt() else { return }
        if item.priority > 0 { importantAnnouncement = item } else { noticeBanner = item }
    }

    private func openNotice(_ target: String) {
        switch target {
        case "assistant": select(.assistant)
        case "timetable": openAssistantShortcut(.timetable)
        case "grades": openAssistantShortcut(.grades)
        case "rooms": openAssistantShortcut(.rooms)
        case "charging": openAssistantShortcut(.charging)
        case "evaluation": openAssistantShortcut(.evaluation)
        case "selection": openAssistantShortcut(.selection)
        default: break
        }
    }

    /// 设置里的「深浅色」。Kotlin 侧是 Boolean?（null = 跟随系统）→ 装箱的 KotlinBoolean?
    private var colorScheme: ColorScheme? {
        guard let dark = sharedStore.current.settings.darkMode else { return nil }
        return dark.boolValue ? .dark : .light
    }

    // MARK: - 手势

    /// 卡片上的下拉：内容已经到顶的那部分位移才归窗帘（判断在 MenuPullModel 里）。
    ///
    /// 和旧版下拉菜单完全一致：往下拉、内容在顶部 → 喂给物理层；往上收时只有
    /// `rawPx > 0` 才抢（收完剩下的才轮到列表自己滚）。手感不在这里，在 :core。
    private var contentDrag: some Gesture {
        DragGesture(minimumDistance: 4)
            .updating($curtainTouchActive) { _, active, _ in active = true }
            .onChanged { value in
                guard !CourseDragFlag.shared.active,
                      abs(value.translation.height) > abs(value.translation.width) else { return }
                pull.track(translation: value.translation.height, atTop: ScrollPosition.shared.isAtTop(page: tab.rawValue))
            }
            .onEnded { _ in pull.endTracking() }
    }

    private var greeting: String {
        let text = sharedStore.current.settings.greeting
        return text.isEmpty ? "你好" : text
    }

    // MARK: - 卡片

    /// 卡片形状：上面两个圆角，下面跟着屏幕（和安卓的 RoundedCornerShape(topStart, topEnd) 一致）。
    private var cardShape: UnevenRoundedRectangle {
        UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28)
    }

    private func card(width: CGFloat) -> some View {
        ZStack {
            // 外层保留偏移容器，内容只在实际进入可见范围时创建。
            ForEach(Array(tabs.enumerated()), id: \.element.id) { index, entry in
                PageOffsetView(
                    motion: navigationMotion,
                    index: CGFloat(index),
                    width: width,
                    rightToLeft: layoutDirection == .rightToLeft,
                    active: entry == tab
                ) {
                    DeferredPrimaryPage {
                        screen(for: entry)
                            .environment(\.primaryTabPageID, entry.rawValue)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(CT.base(envScheme))
        .clipShape(cardShape)
        .overlay(alignment: .top) {
            if tab == .timetable && timetableRoute == nil {
                PullHint(pull: pull).padding(.top, 1)
            }
        }
        .modifier(CurtainOffset(pull: pull))
        .simultaneousGesture(contentDrag)
        .onChange(of: curtainTouchActive) { _, touching in
            if !touching { pull.endTracking() }
        }
        .simultaneousGesture(pageDrag(width: width))
        .onChange(of: pageTouchActive) { _, active in
            // 系统取消手势（旋转、切后台等）也必须收回半页，不能停在两页之间。
            if !active, pageDragOrigin != nil {
                pageDragOrigin = nil
                navigationMotion.select(CGFloat(tabs.firstIndex(of: tab) ?? 0), animated: !reduceMotion, spring: true)
            }
        }
        .clipped()
    }

    private func pageDrag(width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 12)
            .updating($pageTouchActive) { _, active, _ in active = true }
            .onChanged { value in
                // 课表横滑继续翻周；我的二级页保留自己的返回交互。
                guard !reduceMotion, width > 0, !pull.isOpen, tab != .timetable,
                      !(tab == .profile && profileCanGoBack),
                      abs(value.translation.width) > abs(value.translation.height) else { return }
                if pageDragOrigin == nil {
                    navigationMotion.beginDrag()
                    pageDragOrigin = pagePosition
                    dismissKeyboard()
                }
                let direction: CGFloat = layoutDirection == .rightToLeft ? -1 : 1
                navigationMotion.drag(to: min(max((pageDragOrigin ?? pagePosition) - direction * value.translation.width / width, 0), CGFloat(tabs.count - 1)))
            }
            .onEnded { value in
                guard let origin = pageDragOrigin, width > 0 else { return }
                let direction: CGFloat = layoutDirection == .rightToLeft ? -1 : 1
                let projected = origin - direction * value.predictedEndTranslation.width / width
                let index = min(max(Int(projected.rounded()), 0), tabs.count - 1)
                select(tabs[index])
                pageDragOrigin = nil
            }
    }

    @ViewBuilder
    private func screen(for entry: HomeTab) -> some View {
        switch entry {
        case .timetable:
            ZStack {
                timetablePage
                    .id(timetableRouteKey)
                    .transition(SecondaryRoute.transition(forward: timetableForward))
            }
            .animation(SecondaryRoute.animation(reduceMotion: reduceMotion), value: timetableRouteKey)
        case .courses, .importPdf:
            timetableSubPage(entry)
        case .assistant:
            if let message = management.maintenance("assistant") {
                ManagedMaintenanceView(kicker: "ASSISTANT", title: "助手", message: message,
                                       icon: ProfileIconGeometry.shared.CHAT)
            } else {
                AssistantView(active: tab == .assistant, onShortcut: openAssistantShortcut)
            }
        case .grades:
            GradesView(active: tab == .grades)
        case .tools:
            ToolsView(active: tab == .tools, requested: $assistantTool)
        case .profile:
            ProfileView(onNavigationChanged: { profileCanGoBack = $0 }, onOpenGrades: { select(.grades) }, onNotice: openNotice)
        }
    }

    /// 课表标签当前显示哪一页。
    @ViewBuilder
    private var timetablePage: some View {
        if timetableRoute == .courses {
            timetableSubPage(.courses)
        } else if timetableRoute == .importPdf {
            timetableSubPage(.importPdf)
        } else {
            TimetableView()
        }
    }

    /// 课表的子页 = 返回箭头 + 原页面（页面内容一行没改）。
    @ViewBuilder
    private func timetableSubPage(_ route: HomeTab) -> some View {
        VStack(spacing: 0) {
            subPageHeader
            if route == .courses {
                CourseListView()
            } else if route == .importPdf {
                ImportView { message in
                    // 导入完：清掉子页、切回课表，再弹提示（和安卓一致）
                    timetableForward = false
                    timetableRoute = nil
                    select(.timetable)
                    showToast(message)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    /// 子页顶部的返回箭头：回课表（不是退出 App）。
    private var subPageHeader: some View {
        HStack {
            Button {
                timetableForward = false
                timetableRoute = nil
            } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(Color.primary)
                    .frame(width: 34, height: 34)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回课表")
            .accessibilityIdentifier("subpage-back")
            Spacer()
        }
        .padding(.horizontal, 12)
        .padding(.top, 4)
    }

    /// 视图身份：课表 / 课程 / 导入之间切换时它一定变，SwiftUI 据此触发 transition。
    private var timetableRouteKey: String {
        timetableRoute?.rawValue ?? "timetable"
    }

    // MARK: - 标签选择

    private func openAssistantShortcut(_ shortcut: AssistantShortcut) {
        switch shortcut {
        case .timetable:
            FriendViewing.shared.friendId = nil
            select(.timetable)
            return
        case .grades:
            select(.grades)
            return
        case .rooms: assistantTool = .rooms
        case .evaluation: assistantTool = .evaluation
        case .selection: assistantTool = .selection
        case .charging: assistantTool = .charging
        default: return
        }
        select(.tools)
    }

    private func select(_ entry: HomeTab) {
        dismissKeyboard()
        if entry == .courses || entry == .importPdf {
            timetableForward = true
            timetableRoute = entry
        } else if entry == .timetable {
            timetableForward = false
            timetableRoute = nil
        }
        let destination: HomeTab = entry.isPrimary ? entry : .timetable
        tab = destination
        if tabBridge.selected != destination { tabBridge.selected = destination }
        navigationMotion.select(CGFloat(tabs.firstIndex(of: destination) ?? 0), animated: !reduceMotion, spring: pageDragOrigin != nil)
        pull.setOpen(false)
    }

    private func dismissKeyboard() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }

    private func showToast(_ message: String) {
        toast = message
        Task {
            try? await Task.sleep(nanoseconds: 2_400_000_000)
            if toast == message { toast = nil }
        }
    }
}

/// 只有位移层和窗帘本身订阅帧进度，避免把每个下拉事件传给整个主页。
private struct CurtainOffset: ViewModifier {
    @ObservedObject var pull: MenuPullModel

    func body(content: Content) -> some View {
        content
            .overlay {
                if pull.isOpen {
                    Color.clear.contentShape(Rectangle()).onTapGesture { pull.setOpen(false) }
                }
            }
            .scrollDisabled(pull.rawPx > 0)
            .offset(y: pull.pullPx)
    }
}

/// 页面构造单独一层：首次呈现再初始化页面的状态、数据源和缓存。
/// 保持为 PageOffsetView 的固定 content，不在帧回调里反复执行 build。
private struct DeferredPrimaryPage<Content: View>: View {
    @ViewBuilder let build: () -> Content

    var body: some View { build() }
}

/// 只让一页跟随帧进度移动；外层 HomeShell 不再订阅 position，避免每帧重算五页。
private struct PageOffsetView<Content: View>: View {
    @ObservedObject var motion: PrimaryTabMotion
    let index: CGFloat
    let width: CGFloat
    let rightToLeft: Bool
    let active: Bool
    @ViewBuilder let content: Content

    private var shouldRender: Bool {
        // 不预挂屏幕另一侧的页。交互拖动保留手势起点，连续跨页也不丢手势。
        guard motion.moving else { return active }
        return motion.isVisible(index: index, active: active)
    }

    var body: some View {
        Group {
            if shouldRender {
                content
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                Color.clear
            }
        }
        .geometryGroup()
        .offset(x: (rightToLeft ? -1 : 1) * (index - motion.position) * width)
        .allowsHitTesting(active)
        .accessibilityHidden(!active)
    }
}

/// 底栏单独订阅帧进度，避免 HomeShell 因底栏拖动重算整页。
private struct TabBarMotionHost: View {
    @ObservedObject var motion: PrimaryTabMotion
    let selected: HomeTab
    let reduceMotion: Bool
    let onSelect: (HomeTab) -> Void
    let onDragStart: () -> Void
    let onDragEnd: (Int) -> Void

    var body: some View {
        FloatingPrimaryTabBar(
            selected: selected,
            position: Binding(get: { motion.position }, set: { motion.drag(to: $0) }),
            reduceMotion: reduceMotion,
            onSelect: onSelect,
            onDragStart: onDragStart,
            onDragEnd: onDragEnd
        )
    }
}

/// 深处页面（班级导入保存后等）借外壳的底部提示条说一句话，对应安卓 App 级的 snackbar。
@MainActor
final class ToastCenter: ObservableObject {
    static let shared = ToastCenter()
    @Published var message: String?
    /// 带按钮的提示（调课后的「撤销」）：停 10 秒，和安卓 SnackbarDuration.Long 一样。
    @Published var actionToast: ActionToast?

    func show(_ text: String) {
        actionToast = nil
        message = text
    }

    func show(_ text: String, actionLabel: String, action: @escaping () -> Void) {
        actionToast = ActionToast(text: text, actionLabel: actionLabel, action: action)
    }
}

struct ActionToast: Identifiable {
    let id = UUID()
    let text: String
    let actionLabel: String
    let action: () -> Void
}

/// 课表上正在长按拖课：外壳的下拉窗帘别跟着手指往下走。
@MainActor
final class CourseDragFlag {
    static let shared = CourseDragFlag()
    var active = false
}

/// 窗帘的尺寸：满开高度一行（问候语 + 两个图标），和安卓的 `CURTAIN_HEIGHT`（64dp）对齐。
enum CurtainLayout {
    static let fullHeight: CGFloat = 64
    static let horizontalPadding: CGFloat = 20
}

/// 下拉「窗帘」：藏在卡片**后面**，卡片下移多少就露出多少。
///
/// 高度 = `pull.pullPx`，内容按满开高度（64pt）测量后裁掉——文字和图标不会被压扁
/// （和安卓的 `menuReveal` 一个意思）。默认高度 0，完全被卡片盖住，看不到任何顶栏。
/// 手感全在 :core 的 `MenuPullPhysics`，这里只负责画和接点击。
private struct CurtainPanelView: View {
    let greeting: String
    let selected: HomeTab
    @ObservedObject var pull: MenuPullModel
    let onSelect: (HomeTab) -> Void

    private var appName: String {
        (Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String) ?? "徐小助"
    }

    var body: some View {
        Group {
            // 收起时**根本不渲染**面板内容：默认态连无障碍节点都不存在，
            // 读屏和 UI 测试都读不到「课程 / 导入」；拉出来之后才出现。
            // （试过只加 .accessibilityHidden，XCUITest 还是能查到按钮，所以改成条件渲染。）
            if pull.pullPx > 0.5 {
                HStack(alignment: .center, spacing: 4) {
            VStack(alignment: .leading, spacing: 2) {
                // 「徐小助」字号/样式保持原样
                Text(appName)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Color.ctSecondary)
                // 只放大问候语（title3 = 20pt → 26pt）；面板高度仍是一行 64pt
                Text(greeting)
                    .font(.system(size: 26, weight: .bold))
                    .lineLimit(1)
                    .foregroundStyle(Color.primary)
                    // UI 测试用：窗帘拉出来后看这个元素在不在
                    .accessibilityIdentifier("greeting")
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            // 点面板空白处（问候语这一块）收起
            .onTapGesture { pull.setOpen(false) }
            ForEach(HomeTab.allCases.filter { $0.inTopBar }) { entry in
                HeaderActionButton(entry: entry, selected: entry == selected) {
                    onSelect(entry)
                }
            }
                }
                .padding(.horizontal, CurtainLayout.horizontalPadding)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity)
                .frame(height: CurtainLayout.fullHeight, alignment: .top)
                // ⚠️ **不要铺底色**：露出来的必须是 DesignCanvas 的渐变。
                // 第 27 节记过「顶栏和菜单区不再铺纯色底，直接露出渐变」（用户要求「和背景一样」），
                // 这次做窗帘时又给它铺了 CT.base，用户截图里就是一张白纸 —— 复发坑。
            }
        }
        // 露出多少画多少；收起时高度 0，完全藏在卡片后面
        .frame(height: max(pull.pullPx, 0), alignment: .top)
        .clipped()
        // 面板上往上滑也能收起
        .gesture(
            DragGesture(minimumDistance: 12)
                .onEnded { value in
                    if value.translation.height < -20 { pull.setOpen(false) }
                }
        )
    }
}

/// 课表顶部的小提示：告诉第一次用的人可以下拉。
private struct PullHint: View {
    @ObservedObject var pull: MenuPullModel

    var body: some View {
        HStack(spacing: 1) {
            Text("下拉更多课表功能")
            Image(systemName: "chevron.down")
        }
        .font(.system(size: 9, weight: .medium))
        .foregroundStyle(Color.ctSecondary.opacity(0.72))
        .opacity(max(0.0, 1.0 - pull.pullPx / 24.0))
        .allowsHitTesting(false)
        .accessibilityIdentifier("pullHint")
    }
}

/// 顶栏里的一个图标按钮。颜色全部走主题令牌，深浅色都不会出现看不见的情况。
///
/// 「导入」不再用 SF Symbol，改为和安卓**同一个形状**的自绘下载图标
/// （path data 来自 :core 的 AppIconGeometry，见下面的 AppIconShape）。
private struct HeaderActionButton: View {
    @Environment(\.themeAccent) private var accent
    let entry: HomeTab
    let selected: Bool
    let action: () -> Void

    private var tint: Color { selected ? accent.ctAsTextAccent : Color.ctSecondary }

    var body: some View {
        Button(action: action) {
            Group {
                if entry == .importPdf {
                    AppIconShape(pathData: AppIconGeometry.shared.DOWNLOAD_PATH)
                        .stroke(
                            style: StrokeStyle(
                                lineWidth: 19 * CGFloat(AppIconGeometry.shared.DOWNLOAD_STROKE)
                                    / CGFloat(AppIconGeometry.shared.VIEWPORT),
                                lineCap: .round,
                                lineJoin: .round
                            )
                        )
                        .foregroundStyle(tint)
                        .frame(width: 19, height: 19)
                } else {
                    Image(systemName: entry.systemImage)
                        .font(.system(size: 19, weight: .regular))
                        .foregroundStyle(tint)
                }
            }
            .frame(width: 34, height: 34)
            .contentShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(entry.label)
        .accessibilityIdentifier("header-\(entry.rawValue)")
    }
}

/// 和安卓共用的自绘图标几何。
///
/// 只实现两端约定的 `M` / `L` / `C` / `Z` 四个**绝对**命令（线稿风的最小子集）：
/// 路径数据只有一份（:core `AppIconGeometry` / `ProfileIconGeometry`），所以两端的图标**形状完全一致**，
/// 不会出现「安卓换了图纸、iOS 还是另一张」。弧线在 :core 里已经换成三次贝塞尔，这里不用画弧。
struct AppIconShape: Shape {
    var pathData: String
    private static let paths: NSCache<NSString, CGPath> = {
        let cache = NSCache<NSString, CGPath>()
        cache.countLimit = 160
        return cache
    }()

    func path(in rect: CGRect) -> Path {
        let viewport = CGFloat(AppIconGeometry.shared.VIEWPORT)
        let transform = CGAffineTransform(translationX: rect.minX, y: rect.minY)
            .scaledBy(x: rect.width / viewport, y: rect.height / viewport)
        let key = pathData as NSString
        if let cached = Self.paths.object(forKey: key) {
            return Path(cached).applying(transform)
        }
        var path = Path()
        let tokens = pathData.split(whereSeparator: { $0 == " " || $0 == "," || $0 == "\n" })
        var index = 0

        func number() -> CGFloat {
            guard index < tokens.count, let value = Double(tokens[index]) else { return 0 }
            index += 1
            return CGFloat(value)
        }
        func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: x, y: y)
        }

        while index < tokens.count {
            let command = String(tokens[index])
            index += 1
            switch command {
            case "M":
                path.move(to: point(number(), number()))
            case "L":
                path.addLine(to: point(number(), number()))
            case "C":
                let control1 = point(number(), number())
                let control2 = point(number(), number())
                path.addCurve(to: point(number(), number()), control1: control1, control2: control2)
            case "Z", "z":
                path.closeSubpath()
            default:
                break
            }
        }
        Self.paths.setObject(path.cgPath, forKey: key)
        return path.applying(transform)
    }
}

// 同一份真实帧进度驱动页面、色块与强调色，避免 SwiftUI 目标值先跳、呈现值后追。
@MainActor
private final class PrimaryTabMotion: NSObject, ObservableObject {
    @Published private(set) var position: CGFloat = 0
    @Published private(set) var moving = false
    private var interactive = false
    private var springNeighbors = Set<Int>()

    func isVisible(index: CGFloat, active: Bool) -> Bool {
        (active && interactive) || abs(index - position) < 1 || springNeighbors.contains(Int(index))
    }
    private var displayLink: CADisplayLink?
    private lazy var ticker = PrimaryTabMotionTicker(owner: self)
    private var from: CGFloat = 0
    private var destination: CGFloat = 0
    private var started: CFTimeInterval?
    private var usesSpring = false

    func stop() {
        displayLink?.invalidate()
        displayLink = nil
        started = nil
        springNeighbors.removeAll(keepingCapacity: true)
    }

    func beginDrag() {
        stop()
        interactive = true
        if !moving { moving = true }
    }

    func drag(to value: CGFloat) {
        stop()
        interactive = true
        if !moving { moving = true }
        publish(value)
    }

    func select(_ target: CGFloat, animated: Bool, spring: Bool) {
        stop()
        interactive = false
        destination = target
        from = position
        usesSpring = spring
        guard animated, abs(target - position) > 0.0001 else {
            moving = false
            publish(target)
            return
        }
        moving = true
        let link = CADisplayLink(target: ticker, selector: #selector(PrimaryTabMotionTicker.tick(_:)))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 80, maximum: 120, preferred: 120)
        displayLink = link
        link.add(to: .main, forMode: .common)
    }

    fileprivate func tick(_ link: CADisplayLink) {
        if started == nil { started = link.timestamp }
        let elapsed = link.timestamp - (started ?? link.timestamp)
        let progress: Double
        let settled: Bool
        if usesSpring {
            let damping = 0.72
            let frequency = sqrt(200.0)
            let damped = frequency * sqrt(1 - damping * damping)
            let decay = exp(-damping * frequency * elapsed)
            let envelope = decay * Double(abs(destination - from)) / sqrt(1 - damping * damping)
            settled = envelope < 0.001 || elapsed >= 1.2
            progress = 1 - decay *
                (cos(damped * elapsed) + damping / sqrt(1 - damping * damping) * sin(damped * elapsed))
        } else {
            // 380ms、与安卓相同的三次贝塞尔缓出；解 x 再求 y。
            settled = elapsed >= 0.38
            let x = min(elapsed / 0.38, 1)
            var low = 0.0
            var high = 1.0
            for _ in 0..<16 {
                let t = (low + high) / 2
                let curveX = 3 * (1-t) * (1-t) * t * 0.23 + 3 * (1-t) * t * t * 0.32 + t*t*t
                if curveX < x { low = t } else { high = t }
            }
            let t = (low + high) / 2
            progress = 1 - pow(1-t, 3)
        }
        let next = from + (destination - from) * CGFloat(progress)
        // 回弹在终点两边往复时，保留已经露出的相邻页直到落定，避免重复进入/离开。
        if usesSpring && abs(next - destination) < 1 {
            springNeighbors.insert(Int(next.rounded(.down)))
            springNeighbors.insert(Int(next.rounded(.up)))
        }
        publish(next)
        if settled {
            stop()
            moving = false
            publish(destination)
        }
    }

    private func publish(_ value: CGFloat) {
        let last = CGFloat(HomeTab.allCases.filter { $0.isPrimary }.count - 1)
        var transaction = Transaction(animation: nil)
        transaction.disablesAnimations = true
        let next = min(max(value, 0), last)
        guard next != position else { return }
        withTransaction(transaction) { position = next }
    }
}

@MainActor
private final class PrimaryTabMotionTicker: NSObject {
    weak var owner: PrimaryTabMotion?
    init(owner: PrimaryTabMotion) { self.owner = owner }
    @objc func tick(_ link: CADisplayLink) { owner?.tick(link) }
}

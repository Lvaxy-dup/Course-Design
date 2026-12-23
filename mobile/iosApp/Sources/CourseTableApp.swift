import SwiftUI
import SharedCore
import Foundation
import ImageIO

@main
struct CourseTableApp: App {
    /// 点「教务有更新」通知回到 App 时要知道是哪条通知（冷启动也要接得住）。
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup { RootView() }
            // 清晨检查成绩 / 考试：系统在 6:30 以后择机唤醒（不保证准点），打开 App 时还会补查。
            .backgroundTask(.appRefresh(academicRefreshTaskId)) {
                await AcademicWatchCenter.shared.runScheduledInBackground()
            }
    }
}

// MARK: - iOS side of the TextFileStore seam

final class DocumentsFileStore: NSObject, IosTimetableStorage {
    private(set) var lastWriteSucceeded = false
    private let url: URL
    init(url: URL) { self.url = url }
    var exists: Bool { FileManager.default.fileExists(atPath: url.path) }
    func readText() -> String { (try? String(contentsOf: url, encoding: .utf8)) ?? "" }
    func writeText(text: String) {
        do {
            try text.write(to: url, atomically: true, encoding: .utf8)
            lastWriteSucceeded = true
        } catch {
            lastWriteSucceeded = false
        }
    }
}

// settings 里显式写 onboardingDone=false：没有这个字段的文件会被 TimetableStore 当成
// 引导上线前的老用户数据（直接记成看过），新装就看不到新手引导了。
private let seedJSON = """
{"settings":{"onboardingDone":false},"courses":[]}
"""

#if DEBUG
// 只给 UI 测试显式启用的合成样本；正式包中不包含此入口。
private let uiTestSeedJSON = """
{"settings":{"onboardingDone":false},"semester":{"name":"2026 秋","startDate":"2026-08-31","totalWeeks":20,"periods":[
{"period":1,"start":"08:00","end":"08:45"},{"period":2,"start":"08:55","end":"09:40"},
{"period":3,"start":"10:00","end":"10:45"},{"period":4,"start":"10:55","end":"11:40"},
{"period":5,"start":"14:00","end":"14:45"},{"period":6,"start":"14:55","end":"15:40"},
{"period":7,"start":"16:00","end":"16:45"},{"period":8,"start":"16:55","end":"17:40"}],
"showWeekend":true,"showEvening":false},"courses":[
{"id":"c1","name":"高等数学","teacher":"张伟","location":"教三-201","weekday":1,"startPeriod":1,"endPeriod":2,"weeks":[],"weeksText":"","colorIndex":0,"note":""},
{"id":"c2","name":"大学英语","teacher":"王芳","location":"外语楼-305","weekday":1,"startPeriod":5,"endPeriod":5,"weeks":[],"weeksText":"","colorIndex":1,"note":""},
{"id":"c3","name":"数据结构","teacher":"李文","location":"信息楼-402","weekday":2,"startPeriod":3,"endPeriod":4,"weeks":[1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16],"weeksText":"1-16周","colorIndex":2,"note":""},
{"id":"c4","name":"大学物理","teacher":"李娜","location":"理科楼-108","weekday":3,"startPeriod":1,"endPeriod":2,"weeks":[],"weeksText":"","colorIndex":3,"note":""},
{"id":"c5","name":"操作系统","teacher":"教师22","location":"信息楼-301","weekday":3,"startPeriod":5,"endPeriod":6,"weeks":[],"weeksText":"","colorIndex":4,"note":""},
{"id":"c6","name":"线性代数","teacher":"赵强","location":"教三-105","weekday":4,"startPeriod":3,"endPeriod":3,"weeks":[2,4,6,8,10,12,14,16],"weeksText":"1-16周(双)","colorIndex":5,"note":""},
{"id":"c7","name":"计算机网络","teacher":"陈静","location":"信息楼-205","weekday":5,"startPeriod":1,"endPeriod":2,"weeks":[],"weeksText":"","colorIndex":1,"note":""},
{"id":"c8","name":"体育","teacher":"刘伟","location":"体育馆","weekday":5,"startPeriod":7,"endPeriod":7,"weeks":[],"weeksText":"","colorIndex":2,"note":""}
]}
"""

#endif

let sharedStore: TimetableStore = {
    let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    let url = docs.appendingPathComponent("timetable.json")
    let fileStore = DocumentsFileStore(url: url)
    if !fileStore.exists {
        var initial = seedJSON
        #if DEBUG
        if ProcessInfo.processInfo.environment["COURSETABLE_DEMO_DATA"] == "1" { initial = uiTestSeedJSON }
        #endif
        fileStore.writeText(text: initial)
    }
    let store = TimetableStore(file: IosTimetableFile(storage: fileStore))
    // UI 测试都从课表开始（UITestHelpers 的 XCUIApplication.courseTable() 带这个环境变量）
    if ProcessInfo.processInfo.environment["COURSETABLE_SKIP_ONBOARDING"] == "1",
       !store.current.settings.onboardingDone {
        store.setOnboardingDone(done: true)
    }
    return store
}()

/// 「我的」页的离线缓存（个人信息 / 成绩 / 考试 / 头像）。
///
/// 单独一个文件，和 timetable.json 分开：清「我的」页缓存不动课表。
/// 里面是用户真实个人信息 —— 不进日志、不上报、不入库。
let sharedJwCache: JwCacheStore = {
    let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    return JwCacheStore(file: DocumentsFileStore(url: docs.appendingPathComponent("jw_cache.json")))
}()

/// 「我的组织」：组织 + 扫进来的成员课表。和 jw_cache 同级放 Documents（需求指定），
/// 完全离线；删除组织 / 成员时整份重写，不留第二份副本。
let sharedOrgStore: OrgStore = {
    let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    return OrgStore(file: DocumentsFileStore(url: docs.appendingPathComponent("orgs.json")))
}()

// MARK: - Dates, kept as ISO strings so they never cross the Kotlin boundary

private func isoDate(_ date: Date = Date()) -> String {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.calendar = Calendar(identifier: .gregorian)
    f.dateFormat = "yyyy-MM-dd"
    return f.string(from: date)
}

/// 当前时刻的 "HH:mm"，用来算实时时间线的位置（core 那边按这个串算，不用桥 LocalTime）
private func isoTime(_ date: Date = Date()) -> String {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.calendar = Calendar(identifier: .gregorian)
    f.dateFormat = "HH:mm"
    return f.string(from: date)
}

private func isoWeekday(_ date: Date = Date()) -> Int {
    let raw = Calendar(identifier: .gregorian).component(.weekday, from: date)
    return (raw + 5) % 7 + 1
}

/// 课表的「现在」（对应安卓 rememberToday / rememberTimeline）：前台每分钟对一次，回到前台立刻对一次。
/// 以前只在重绘时取一次时间，App 放过夜回来，今天那列和时间线还留在前一天（HANDOFF 第 98 节）。
/// 两个值都只在真的变了才发布：`date` 跨天才变，整张课表才重算；`time` 只驱动时间线和节次高亮。
@MainActor
final class TimetableClock: ObservableObject {
    static let shared = TimetableClock()
    @Published private(set) var date = isoDate()
    @Published private(set) var time = isoTime()

    private init() {
        // 15 秒看一次，换分钟时最多晚 15 秒；.common 让滚动时也照常走。
        let timer = Timer(timeInterval: 15, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        RunLoop.main.add(timer, forMode: .common)
    }

    func tick() {
        let now = Date()
        let newDate = isoDate(now)
        let newTime = isoTime(now)
        if newDate != date { date = newDate }
        if newTime != time { time = newTime }
    }
}

// MARK: - Shared bits

private let screenMargin: CGFloat = 12
private let periodColumnWidth: CGFloat = 44
/// 行高的下限 / 上限（和安卓一致）。实际值 = 设置里的「每格高度」，0 表示自动。
private let minRowHeight: CGFloat = 44
private let maxRowHeight: CGFloat = 200

/// 量一个尺寸（只在尺寸变化时回调）。
///
/// 注意：**只用来量尺寸**（布局变化才会变），不要拿它跟滚动走——
/// 0 高度的 GeometryReader 不随滚动重新布局，那样上报会一直停在初值（踩过，见 HANDOFF 第 24 节）。
private struct SizeReader: View {
    let onChange: (CGSize) -> Void

    var body: some View {
        GeometryReader { geo in
            Color.clear
                .onAppear { onChange(geo.size) }
                .onChange(of: geo.size) { _, size in onChange(size) }
        }
    }
}
let weekdayLabels = ["周一", "周二", "周三", "周四", "周五", "周六", "周日"]
private func periodRangeText(_ course: Course) -> String {
    Int(course.startPeriod) == Int(course.endPeriod)
        ? "第 \(course.startPeriod) 节"
        : "第 \(course.startPeriod)-\(course.endPeriod) 节"
}

// MARK: - Root

struct RootView: View {
    @ObservedObject private var timetableChanges = StoreWatcher.shared.timetable
    /// 「主题色跟着背景图走」——设置一变就重算（见 ThemeAccent.swift）
    @StateObject private var tint = DynamicTintModel()
    /// 上课提醒。排期在 core，这里只负责在启动和设置变化时让它重排
    private let reminders = ReminderScheduler.shared
    /// 回到前台时试一次课表自动同步
    @Environment(\.scenePhase) private var scenePhase
    /// 新手引导最后一页点了「登录教务」：弹和「我的」同一个登录页（登录后自动导入课表）
    @State private var showOnboardingLogin = false
    // 包括登录 sheet 出现前的等待和关闭动画，期间不叠加更新卡。
    @State private var onboardingLoginInFlight = false

    /// 新装第一次打开：新手引导盖在整个 App 上，看完（或跳过）淡出露出课表。
    private var showOnboarding: Bool { !sharedStore.current.settings.onboardingDone }

    var body: some View {
        // 顶部下拉菜单的外壳（和安卓一样的交互），不再是底部 TabView
        DuoSideBarRoot { HomeShellView() }
            .accessibilityHidden(showOnboarding)
            .overlay {
                if showOnboarding {
                    OnboardingView(
                        onLogin: { finishOnboarding(login: true) },
                        onFinish: { finishOnboarding(login: false) }
                    )
                    .transition(.opacity)
                }
            }
            .animation(.easeInOut(duration: 0.28), value: showOnboarding)
            .sheet(isPresented: $showOnboardingLogin, onDismiss: {
                // 登录页关了（登没登成都算）才问通知权限。
                // iPad 上如果系统通知权限框和 sheet 收起同时转场，会留下透明遮罩，整个界面点不动。
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.65) {
                    reminders.waitingForLogin = false
                    onboardingLoginInFlight = false
                    reminders.refresh(force: true)
                }
            }) {
                JwLoginSheet(onDone: { StoreWatcher.shared.revision += 1 })
            }
            .modifier(StoreUpdateHost(enabled: !showOnboarding && !onboardingLoginInFlight))
            // 强调色走自己的环境值：Color.accentColor 不会跟 .tint() 变
            .environment(\.themeAccent, tint.accent)
            .tint(tint.accent)
            .onAppear {
                WidgetSnapshotWriter.refresh()
                AppManagementCenter.shared.onForeground()
                tint.refresh()
                reminders.refresh(force: true)
                // 打开 App 试一次课表自动同步（没勾记住密码 / 没导入过时不会跑）
                JwAutoSyncCenter.shared.maybeRun()
                // 清晨没查成就补查一次成绩 / 考试（资格 + 节流在 :core JwAcademicWatch），并排好下一次清晨检查
                AcademicWatchCenter.shared.reschedule()
                Task { await AcademicWatchCenter.shared.run(.appOpen) }
            }
            .onChange(of: timetableChanges.revision) { _, _ in
                WidgetSnapshotWriter.refresh()
                tint.refresh()
                reminders.refresh()
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active {
                    TimetableClock.shared.tick()
                    reminders.refresh(force: true)
                    WidgetSnapshotWriter.refresh(force: true)
                    JwAutoSyncCenter.shared.maybeRun()
                    AppManagementCenter.shared.onForeground()
                    Task { await AcademicWatchCenter.shared.run(.appOpen) }
                } else if phase == .background {
                    AcademicWatchCenter.shared.reschedule()
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
                TimetableClock.shared.tick()
                reminders.refresh(force: true)
                AcademicWatchCenter.shared.reschedule()
            }
            .onOpenURL { url in
                guard url.scheme == "xhagentcourse", url.host == "timetable" else { return }
                FriendViewing.shared.friendId = nil
                NotificationCenter.default.post(name: .init("open-own-timetable"), object: nil)
            }
    }

    private func finishOnboarding(login: Bool) {
        onboardingLoginInFlight = login
        reminders.waitingForLogin = login
        sharedStore.setOnboardingDone(done: true)
        StoreWatcher.shared.revision += 1
        if login {
            // 等新手引导的 0.28s 淡出结束再弹登录 sheet。
            // iPad 上如果引导层和 form sheet 同时转场，UIKit 可能卡在中间状态。
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                showOnboardingLogin = true
            }
        }
    }
}

// MARK: - 长按拖课（只改这一周）

/// 长按拿起的那节课 + 手指挪了多少（安卓 TimetableDrag.kt；规则和存储在 :core CourseAdjustment.kt）。
private struct CourseDragPress {
    let entry: WeekCourse
    let week: Int
    var translation: CGSize = .zero
}

/// 拖到哪一格（吸附整格，节数不变）。blocker 不为空 = 这周那里已经有课。
private struct DropSlot {
    let weekday: Int
    let startPeriod: Int
    let endPeriod: Int
    let blocker: Course?
}

/// 一页网格的尺寸，算落点用。
private struct GridMetrics {
    let columnWidth: CGFloat
    let rowHeight: CGFloat
    let days: Int
    let maxPeriod: Int
}

// MARK: - Timetable tab

/// 连续位移只通知三页外面的容器。跨过半屏阈值才更新周标题。
private final class WeekMotion: ObservableObject {
    @Published var offset: CGFloat = 0
}

private struct WeekOffset: ViewModifier {
    @ObservedObject var motion: WeekMotion
    let width: CGFloat

    func body(content: Content) -> some View {
        content.offset(x: -width + motion.offset)
    }
}

/// 数据模型是不可变快照。换学期、调课、切换好友时按内容失效，不按课程数量猜测。
private final class WeekLayoutCache {
    struct Page {
        let dates: [String]
        let labels: [String]
        let entries: [Int: [WeekCourse]]
        let vacated: [Int: [WeekCourse]]
    }

    private var source: TimetableData?
    private var filtering = false
    private var pages: [Int: Page] = [:]
    private var lastDrop: (source: String, week: Int, slot: DropSlot)?

    func page(_ week: Int, filter: Bool, data: TimetableData) -> Page {
        if source != data || filtering != filter {
            source = data
            filtering = filter
            pages.removeAll(keepingCapacity: true)
            lastDrop = nil
        }
        if let cached = pages[week] { return cached }
        let number = Int32(week)
        let layout = filter ? data.weekLayout(week: number) : nil
        let courses = layout?.courses ?? data.courses.map { WeekCourse(course: $0, source: $0, adjustment: nil) }
        let page = Page(dates: data.semester.weekDatesIso(week: number),
                        labels: data.semester.weekDayLabels(week: number),
                        entries: Dictionary(grouping: courses) { Int($0.course.weekday) },
                        vacated: Dictionary(grouping: layout?.vacated ?? []) { Int($0.course.weekday) })
        if pages.count >= 3, let farthest = pages.keys.max(by: { abs($0 - week) < abs($1 - week) }) {
            pages.removeValue(forKey: farthest)
        }
        pages[week] = page
        return page
    }

    func preview(source: String, week: Int, day: Int, start: Int, calculate: () -> DropSlot) -> DropSlot {
        if let lastDrop, lastDrop.source == source, lastDrop.week == week,
           lastDrop.slot.weekday == day, lastDrop.slot.startPeriod == start { return lastDrop.slot }
        let slot = calculate()
        lastDrop = (source, week, slot)
        return slot
    }
}

/// 只缓存最近的课表背景，按文件名失效。限制大图解码尺寸，避免原图进入主线程。
private final class TimetableBackdrop: @unchecked Sendable {
    private static let cache = NSCache<NSString, TimetableBackdrop>()
    let image: UIImage
    let luminance: Double?

    private init(_ image: UIImage) {
        self.image = image
        luminance = image.ctMeanLuminance
    }

    static func load(_ name: String) async -> TimetableBackdrop? {
        guard !name.isEmpty else { return nil }
        if let cached = cache.object(forKey: name as NSString) { return cached }
        return await Task.detached(priority: .userInitiated) { () -> TimetableBackdrop? in
            let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
                .appendingPathComponent(name)
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 3000,
                kCGImageSourceShouldCacheImmediately: true
            ]
            guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
                  let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
            let value = TimetableBackdrop(UIImage(cgImage: cg))
            cache.countLimit = 1
            cache.setObject(value, forKey: name as NSString)
            return value
        }.value
    }
}

struct TimetableView: View {
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    private let store = sharedStore
    @ObservedObject private var timetableChanges = StoreWatcher.shared.timetable
    @Environment(\.colorScheme) private var colorScheme

    /// 正在看第几周。nil = 跟着「本周」走（默认状态）。
    @State private var pinnedWeek: Int?
    /// 点课程方块 / 点空格 都会打开编辑弹窗
    @State private var editing: EditingCourse?
    /// 背景图（设了才有）。文件名换了会重新读一次，见下面的 .task(id:)
    @State private var backgroundImage: UIImage?
    /// 背景图的平均明度（0..1），决定压层厚度，保证图上的文字始终有对比度
    @State private var backgroundLuminance: Double?
    @Environment(\.colorScheme) private var systemScheme
    /// 课表可视区高度（量出来的）。「每格高度 = 自动」时按它把一屏排满。
    @State private var viewportHeight: CGFloat = 0
    /// 翻周的跟手位移（负 = 手指往左滑，露出下一周）。
    @State private var weekMotion = WeekMotion()
    @State private var previewDelta = 0
    @State private var weekCache = WeekLayoutCache()
    @GestureState private var weekTouchActive = false
    @State private var weekDragging = false
    @State private var weekSettling = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// 正在看谁的课表（好友课表，HANDOFF 第 73 节）。看好友时整页只读。
    @ObservedObject private var viewing = FriendViewing.shared
    @State private var showViewerPicker = false
    /// 从切换弹层进的子页：等弹层收起后再弹（两个 sheet 同一帧切换会丢一个）
    @State private var pendingFriendRoute: FriendRoute?
    @State private var friendRoute: FriendRoute?
    @State private var friendCourse: FriendCourseItem?
    /// 「今天」。跟着 TimetableClock 跨天才变；pinnedWeek 为 nil 时周次也就跟着翻到新的本周。
    @State private var todayIso = isoDate()
    /// 长按拿起正在拖的课（只改这一周）。手势结束或被系统取消都会自动清空。
    @GestureState private var dragPress: CourseDragPress?
    /// 拿起过的那一下松手不算「点按」：原地松手时点按手势照样会触发，不拦的话放下就弹出详情。
    @State private var suppressTapFor: String?

    /// 正在看的好友；被删了就当作看自己的。
    private var viewingFriend: OrgMember? {
        guard let id = viewing.friendId else { return nil }
        return sharedFriendStore.friend(id: id)
    }

    /// 画在课表上的数据：自己的，或者「好友的课 + 好友的学期 + 我的显示设置」。
    private var shownData: TimetableData {
        if let friend = viewingFriend {
            return FriendTimetable.shared.view(friend: friend, mine: store.current)
        }
        return store.current
    }

    /// 换人：按同一个周一对齐周次（我的第 8 周 = 早一周开学的同学的第 9 周）。
    private func switchViewer(to id: String?) {
        let from = shownData.semester
        let fromTotal = max(Int(from.totalWeeks), 1)
        let fromWeek = min(max(pinnedWeek ?? from.weekOfIso(isoDate: isoDate())?.intValue ?? 1, 1), fromTotal)
        viewing.friendId = id
        let to = shownData.semester
        let aligned = Int(FriendTimetable.shared.alignedWeek(from: from, week: Int32(fromWeek), to: to))
        pinnedWeek = aligned == to.weekOfIso(isoDate: isoDate())?.intValue ? nil : aligned
    }

    var body: some View {
        let data = shownData
        let friend = viewingFriend
        let semester = data.semester
        // 用 gridPeriods：作息表之外、但被课程占到的节次也要排出来（见 Semester.gridPeriods）
        let periods = Array(semester.gridPeriods(courses: data.courses))
        let currentWeek = semester.weekOfIso(isoDate: todayIso)?.intValue
        let totalWeeks = max(Int(semester.totalWeeks), 1)
        let week = min(max(pinnedWeek ?? currentWeek ?? 1, 1), totalWeeks)

        // 行高/列宽：0 = 自动。自动行高 = 按当前显示的节数把一屏排满（和安卓一致），
        // 自动列宽 = 7 天平分剩余宽度。
        let settings = data.settings
        let rowHeight: CGFloat = settings.gridRowHeight > 0
            ? CGFloat(settings.gridRowHeight)
            : min(max(viewportHeight / CGFloat(max(periods.count, 1)), minRowHeight), maxRowHeight)
        let manualColumnWidth: CGFloat? = settings.gridColumnWidth > 0
            ? CGFloat(settings.gridColumnWidth)
            : nil

        return ZStack(alignment: .topLeading) {
            // 背景图铺在最底下；网格格子是透明的，所以能透出来（和安卓一致）。
            //
            // ⚠️ 必须套 GeometryReader + 显式 frame + clipped：直接放 resizable().scaledToFill()
            // 的话，大图会让 ZStack 按图片原始尺寸撑开，**整个 App 比屏幕还宽**（课表只露出中间几列、
            // 底部标签只剩中间两个），这是 2026-10-16 回归排查时在模拟器上用一张 4MB 大图复现的
            // 老问题（基线 b064288 同样能复现）。GeometryReader 只吃父级给的大小，不会反过来撑大布局。
            if let backgroundImage {
                GeometryReader { geo in
                    Image(uiImage: backgroundImage)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                        .blur(radius: CGFloat(data.settings.backgroundBlur))
                    // 压一层底色：纯模糊不够——照片里鲜艳的色块会让节次栏的时间、网格线糊在一起；
                    // 而且浅色照片会把浅色主题字冲掉。浓度按图的明度自适应（规则同安卓 imageScrim）。
                    Color(.systemBackground)
                        .opacity(CT.scrimOpacity(imageLuminance: backgroundLuminance, scheme: systemScheme))
                }
            }
            GeometryReader { geo in
                let width = max(geo.size.width, 1)
                let headerWeek = min(max(week + previewDelta, 1), totalWeeks)
                VStack(spacing: 0) {
                    weekHeader(
                        semesterName: semester.name,
                        week: headerWeek,
                        currentWeek: currentWeek,
                        totalWeeks: totalWeeks,
                        range: semester.weekRangeLabel(week: Int32(headerWeek)),
                        friendName: friend?.name
                    )
                    // 顶部留一行给 HomeShell 的「下拉更多课表功能」提示，避免压住周次。
                    .padding(.top, 14)
                    if let friend {
                        FriendBanner(
                            name: friend.name,
                            detail: friendDetail(friend, withCourseCount: false),
                            timeUnconfirmed: friend.timeUnconfirmed,
                            onBackToMine: { switchViewer(to: nil) }
                        )
                    } else if !data.timeUnconfirmed.isEmpty {
                        UnconfirmedBanner(items: data.timeUnconfirmed)
                    }
                    weekPager(
                        width: width,
                        centralWeek: week,
                        todayWeek: currentWeek,
                        totalWeeks: totalWeeks,
                        todayIso: todayIso,
                        periods: periods,
                        rowHeight: rowHeight,
                        manualColumnWidth: manualColumnWidth,
                        data: data,
                        semester: semester
                    )
                    // 只挂在网格区域：周次栏那一条留给下拉窗帘，避免纵向拖动被翻周手势抢走。
                    .simultaneousGesture(weekPagerGesture(width: width, week: week, totalWeeks: totalWeeks))
                    .onChange(of: weekTouchActive) { _, active in
                        // 来电、旋转等系统中断可能没有 onEnded，避免半页悬停并锁住纵向滚动。
                        if !active && weekDragging {
                            weekDragging = false
                            previewDelta = 0
                            weekMotion.offset = 0
                        }
                    }
                }
            }
        }
        .onReceive(TimetableClock.shared.$date) { date in
            if date != todayIso { todayIso = date }
        }
        // 拿起时震一下；拖动期间外壳的下拉窗帘不跟手
        .onChange(of: dragPress != nil) { _, active in
            CourseDragFlag.shared.active = active
            if active {
                suppressTapFor = dragPress?.entry.source.id
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            } else {
                // 抬手时的点按（如果有）已经在这之前派发过了，下一拍再清
                DispatchQueue.main.async { suppressTapFor = nil }
            }
        }
        // 背景图文件名换了（选了新图 / 清除了）就重新读一次
        .task(id: data.settings.backgroundImage) {
            let backdrop = await TimetableBackdrop.load(data.settings.backgroundImage)
            guard !Task.isCancelled else { return }
            backgroundImage = backdrop?.image
            backgroundLuminance = backdrop?.luminance
        }
        .sheet(item: $editing) { item in
            CourseEditSheet(
                initial: item.course,
                semester: store.current.semester,
                onDelete: item.isNew ? nil : { course in
                    store.deleteCourse(id: course.id)
                    StoreWatcher.shared.revision += 1
                },
                onSave: { course, applyReminderToAll in
                    store.upsertCourseWithReminderScope(
                        course: course,
                        applyReminderToSameName: applyReminderToAll
                    )
                    StoreWatcher.shared.revision += 1
                },
                week: item.week,
                adjustment: weekAdjustment(item),
                onCancelWeek: cancelWeekAction(item),
                onRestoreWeek: restoreWeekAction(item)
            )
        }
        .sheet(isPresented: $showViewerPicker, onDismiss: {
            friendRoute = pendingFriendRoute
            pendingFriendRoute = nil
        }) {
            FriendSwitcherSheet(
                selectedId: viewingFriend?.id,
                onSelect: { id in
                    switchViewer(to: id)
                    showViewerPicker = false
                },
                onAddFriend: {
                    pendingFriendRoute = .scan
                    showViewerPicker = false
                },
                onShowMyQr: {
                    pendingFriendRoute = .myQr
                    showViewerPicker = false
                }
            )
        }
        .sheet(item: $friendRoute) { route in
            // 扫完直接切到这位好友的课表，「完成」收起后就能看到
            FriendRouteSheet(route: route, onFriendAdded: { id in switchViewer(to: id) })
        }
        .sheet(item: $friendCourse) { item in
            FriendCourseSheet(item: item)
        }
    }

    // MARK: - 翻周 pager（跟手 + 松手吸附，左右各预载一周）

    private func weekPager(
        width: CGFloat,
        centralWeek: Int,
        todayWeek: Int?,
        totalWeeks: Int,
        todayIso: String,
        periods: [PeriodTime],
        rowHeight: CGFloat,
        manualColumnWidth: CGFloat?,
        data: TimetableData,
        semester: Semester
    ) -> some View {
        let weeks = [centralWeek - 1, centralWeek, centralWeek + 1]
        return HStack(spacing: 0) {
            ForEach(weeks, id: \.self) { week in
                if week >= 1 && week <= totalWeeks {
                    weekPage(
                        week: week,
                        isActive: week == centralWeek,
                        todayWeek: todayWeek,
                        todayIso: todayIso,
                        periods: periods,
                        rowHeight: rowHeight,
                        manualColumnWidth: manualColumnWidth,
                        pageWidth: width,
                        data: data,
                        semester: semester
                    )
                    .frame(width: width)
                    .frame(maxHeight: .infinity, alignment: .top)
                    // 当前页在整个拖动过程中必须保持可命中，否则手指下的视图消失会取消手势。
                    .allowsHitTesting(week == centralWeek)
                    .accessibilityHidden(week != centralWeek)
                } else {
                    Color.clear.frame(width: width)
                }
            }
        }
        .frame(width: width * 3, alignment: .leading)
        .modifier(WeekOffset(motion: weekMotion, width: width))
        .frame(width: width, alignment: .leading)
        .frame(maxHeight: .infinity)
        .clipped()
    }

    /// 一周的内容（星期栏 + 网格）。左右各预载一周时，三份各自独立组合，
    /// 只有当前那一周允许上报告滚动位置、接收点击。
    private func weekPage(
        week: Int,
        isActive: Bool,
        todayWeek: Int?,
        todayIso: String,
        periods: [PeriodTime],
        rowHeight: CGFloat,
        manualColumnWidth: CGFloat?,
        pageWidth: CGFloat,
        data: TimetableData,
        semester: Semester
    ) -> some View {
        let page = weekCache.page(week, filter: todayWeek != nil, data: data)
        let dates = page.dates
        let labels = page.labels
        let filterWeek: Int? = todayWeek == nil ? nil : week
        let days = semester.showWeekend ? 7 : 5
        // 不显示周末时，周六周日就没有「今天」这一列（安卓同样不把它夹到周五）。
        let todayColumn = dates.firstIndex(of: todayIso).flatMap { $0 < days ? $0 : nil }
        // 这一周的课：学校课表 + 只改这一周的调课 / 停课（:core CourseAdjustment.kt）。
        // 算不出第几周时照旧全显示，也不能拖。
        let entries = page.entries
        let vacated = page.vacated
        let metrics = GridMetrics(
            columnWidth: manualColumnWidth ?? max((pageWidth - screenMargin * 2 - periodColumnWidth) / CGFloat(days), 1),
            rowHeight: rowHeight,
            days: days,
            maxPeriod: Int(periods.last?.period ?? 1)
        )
        let press = dragPress.flatMap { $0.week == week ? $0 : nil }
        let slot = press.flatMap { dropSlot($0, data: data, metrics: metrics, preview: true) }

        return VStack(spacing: 0) {
            weekdayHeader(labels: labels, todayColumn: todayColumn, days: days)
            Divider()
            ScrollView {
                // 只有当前周的 ScrollView 上报偏移，预载页不要把 0 盖到当前页上。
                PullableScrollMark(active: isActive)
                HStack(alignment: .top, spacing: 0) {
                    PeriodAxis(
                        periods: periods,
                        rowHeight: rowHeight,
                        highlightSemester: todayColumn == nil ? nil : semester
                    )
                    // 手动列宽放不下时横向滚动；自动列宽不挂横向滚动，
                    // 免得和翻周手势抢（和安卓一致）。
                    if let manualColumnWidth {
                        ScrollView(.horizontal, showsIndicators: false) {
                            dayColumns(
                                days: days,
                                rowHeight: rowHeight,
                                columnWidth: manualColumnWidth,
                                periods: periods,
                                todayColumn: todayColumn,
                                week: filterWeek,
                                entries: entries,
                                vacated: vacated,
                                metrics: metrics,
                                data: data,
                                press: press,
                                slot: slot,
                                semester: semester
                            )
                        }
                        .scrollDisabled(press != nil)
                    } else {
                        dayColumns(
                            days: days,
                            rowHeight: rowHeight,
                            columnWidth: nil,
                            periods: periods,
                            todayColumn: todayColumn,
                            week: filterWeek,
                            entries: entries,
                            vacated: vacated,
                            metrics: metrics,
                            data: data,
                            press: press,
                            slot: slot,
                            semester: semester
                        )
                    }
                }
                .padding(.horizontal, screenMargin)
                .padding(.bottom, 24 + tabClearance)
            }
            .scrollDisabled(weekDragging || weekSettling || press != nil)
            .background(SizeReader { size in
                if abs(size.height - viewportHeight) > 1 { viewportHeight = size.height }
            })
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        // 拖动在固定的周页面中计量，不能使用跟着手指移动、缩放的课程块坐标。
        .coordinateSpace(name: "timetableCourseDrag")
        .overlay(alignment: .top) {
            if let press {
                dropHint(press, slot: slot).padding(.top, 44)
            }
        }
    }

    private func weekPagerGesture(width: CGFloat, week: Int, totalWeeks: Int) -> some Gesture {
        DragGesture(minimumDistance: 12)
            .updating($weekTouchActive) { _, active, _ in active = true }
            .onChanged { value in
                // 长按拿起课在拖：手指左右挪是在换星期，不是翻周
                guard !weekSettling, dragPress == nil else { return }
                if !weekDragging {
                    let dx = abs(value.translation.width)
                    let dy = abs(value.translation.height)
                    guard dx > dy + 2, dx > 12 else { return }
                    weekDragging = true
                }
                var x = value.translation.width
                // 第一/最后一周再往外拉时加阻尼（和 Android Pager 的边缘手感一致）。
                if (x > 0 && week <= 1) || (x < 0 && week >= totalWeeks) { x *= 0.15 }
                let delta = x < -width / 2 ? 1 : (x > width / 2 ? -1 : 0)
                if delta != previewDelta { previewDelta = delta }
                weekMotion.offset = x
            }
            .onEnded { value in
                guard weekDragging else { return }
                weekDragging = false
                let projected = value.predictedEndTranslation.width
                let threshold = max(width * 0.18, 50)
                var target = week
                if projected < -threshold || value.translation.width < -width * 0.5 {
                    target = week + 1
                } else if projected > threshold || value.translation.width > width * 0.5 {
                    target = week - 1
                }
                target = min(max(target, 1), totalWeeks)
                settleWeek(to: target, from: week, width: width)
            }
    }

    /// 松手：过阈值就滑完一整页再换周（换周后把位移无动画归零，视觉上正好落位）；
    /// 没过阈值就弹回本周。减少动态效果时直接换周/归零。
    private func settleWeek(to target: Int, from: Int, width: CGFloat) {
        let offset: CGFloat = target == from ? 0 : (target > from ? -width : width)
        guard !reduceMotion else {
            previewDelta = 0
            if target != from { setWeek(target) }
            weekMotion.offset = 0
            return
        }
        weekSettling = true
        previewDelta = target - from
        let viewer = viewing.friendId
        withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.26), completionCriteria: .removed) {
            weekMotion.offset = offset
        } completion: {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                if target != from && viewer == viewing.friendId { setWeek(target) }
                previewDelta = 0
                weekMotion.offset = 0
                weekSettling = false
            }
        }
    }

    // MARK: - 周次栏

    private func weekHeader(
        semesterName: String,
        week: Int,
        currentWeek: Int?,
        totalWeeks: Int,
        range: String,
        friendName: String?
    ) -> some View {
        HStack(spacing: 2) {
            Button {
                setWeek(week - 1)
            } label: {
                Image(systemName: "chevron.left")
                    .font(.body.weight(.semibold))
                    .frame(width: 40, height: 34)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(week <= 1)
            .accessibilityIdentifier("prevWeek")

            VStack(spacing: 1) {
                HStack(spacing: 8) {
                    Text("第 \(week) 周").font(.system(.title, design: .serif)).lineLimit(1)
                    ViewerChip(friendName: friendName) { showViewerPicker = true }
                }
                Text(range.isEmpty ? semesterName : "\(semesterName)  \(range)")
                    .font(.caption2)
                    .foregroundStyle(Color.ctSecondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)

            if let currentWeek, currentWeek != week {
                Button("本周") { pinnedWeek = nil }
                    .font(.footnote)
                    .buttonStyle(.plain)
                    .foregroundStyle(accent.ctAsTextAccent)
                    .accessibilityIdentifier("backToToday")
            }

            Button {
                setWeek(week + 1)
            } label: {
                Image(systemName: "chevron.right")
                    .font(.body.weight(.semibold))
                    .frame(width: 40, height: 34)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(week >= totalWeeks)
            .accessibilityIdentifier("nextWeek")
        }
        .padding(.horizontal, 4)
        .padding(.top, 2)
    }

    private func setWeek(_ target: Int) {
        // 看好友时周数按好友的学期算
        let data = shownData
        let semester = data.semester
        let totalWeeks = max(Int(semester.totalWeeks), 1)
        let currentWeek = semester.weekOfIso(isoDate: isoDate())?.intValue
        let clamped = min(max(target, 1), totalWeeks)
        // 回到本周就把「钉住」清掉，之后继续跟着日期走
        pinnedWeek = clamped == currentWeek ? nil : clamped
    }

    // MARK: - 星期栏

    private func weekdayHeader(labels: [String], todayColumn: Int?, days: Int) -> some View {
        HStack(spacing: 0) {
            Text("").frame(width: periodColumnWidth)
            ForEach(0..<days, id: \.self) { index in
                let isToday = index == todayColumn
                VStack(spacing: 1) {
                    Text(weekdayLabels[index])
                        .font(.caption.weight(isToday ? .bold : .regular))
                        // 「今天」也用提亮后的强调色——本色压在深色表头上只有 ~1.5:1
                        .foregroundStyle(isToday ? accent.ctAsTextAccent : Color.ctSecondary)
                    // 具体日期（mm/dd）。没设开学日期时算不出来，就不显示
                    if index < labels.count {
                        Text(labels[index])
                            .font(.system(size: 10, weight: isToday ? .bold : .regular))
                            .foregroundStyle(
                                isToday ? accent.ctAsTextAccent : Color.ctSecondary.opacity(0.75)
                            )
                    }
                }
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.horizontal, screenMargin)
        .padding(.top, 6)
        .padding(.bottom, 8)
    }

    // MARK: - 节次栏

    /// 周一到周五 / 周日（看「显示周末」）。列宽 nil = 自动平分，有值 = 手动（外层套了横向滚动）。
    @ViewBuilder
    private func dayColumns(
        days: Int,
        rowHeight: CGFloat,
        columnWidth: CGFloat?,
        periods: [PeriodTime],
        todayColumn: Int?,
        week: Int?,
        entries: [Int: [WeekCourse]],
        vacated: [Int: [WeekCourse]],
        metrics: GridMetrics,
        data: TimetableData,
        press: CourseDragPress?,
        slot: DropSlot?,
        semester: Semester
    ) -> some View {
        HStack(alignment: .top, spacing: 0) {
            ForEach(0..<days, id: \.self) { index in
                dayColumn(
                    weekday: index + 1,
                    isToday: index == todayColumn,
                    week: week,
                    rowHeight: rowHeight,
                    columnWidth: columnWidth,
                    periods: periods,
                    entries: entries[index + 1] ?? [],
                    vacated: vacated[index + 1] ?? [],
                    metrics: metrics,
                    data: data,
                    press: press,
                    slot: slot,
                    timelineSemester: index == todayColumn ? semester : nil
                )
                // 被拿起的课所在那一列压在别的列上面，拖到隔壁列时不会被盖住
                .zIndex(press.map { Int($0.entry.course.weekday) == index + 1 } == true ? 1 : 0)
            }
        }
    }

    // MARK: - 每列

    private func dayColumn(weekday: Int, isToday: Bool, week: Int?,
                           rowHeight: CGFloat, columnWidth: CGFloat?,
                           periods: [PeriodTime],
                           entries: [WeekCourse], vacated: [WeekCourse],
                           metrics: GridMetrics, data: TimetableData,
                           press: CourseDragPress?, slot: DropSlot?,
                           timelineSemester: Semester? = nil) -> some View {
        ZStack(alignment: .top) {
            VStack(spacing: 0) {
                ForEach(periods, id: \.period) { period in
                    Rectangle()
                        // 格子本身透明：设了背景图才透得出来。
                        // 今天那一列压一层淡色，一眼能找到（和安卓一致）
                        .fill(isToday ? accent.opacity(0.08) : Color.clear)
                        .frame(height: rowHeight)
                        .overlay(alignment: .top) {
                            // 行与行之间的细线；第一行上面不画（对齐安卓的 GridBackground）
                            if period.period != periods.first?.period {
                                Rectangle()
                                    .fill(Color(.separator).opacity(0.5))
                                    .frame(height: 0.5)
                            }
                        }
                        // 点空格：按这一格的位置新建一节课（和安卓一致）
                        .contentShape(Rectangle())
                        .onTapGesture {
                            // 好友的课表只读：点空格不新建
                            guard viewingFriend == nil else { return }
                            editing = EditingCourse(
                                course: CourseEditingKt.blankCourse(
                                    weekday: Int32(weekday),
                                    startPeriod: period.period
                                ),
                                isNew: true
                            )
                        }
                }
            }
            // 调走 / 停课留下的虚线框，画在课下面（被别的课占了就被盖住）
            ForEach(vacated, id: \.source.id) { entry in
                vacatedBlock(entry, rowHeight: rowHeight, week: week)
            }
            if let slot, slot.weekday == weekday {
                dropHighlight(slot, rowHeight: rowHeight)
            }
            ForEach(entries, id: \.source.id) { entry in
                courseBlock(entry, rowHeight: rowHeight, week: week, metrics: metrics, data: data, press: press, slot: slot)
            }
            // 实时时间线：只在今天那一列画，自己跟着分钟钟重画，整列不动
            if let timelineSemester {
                NowLine(semester: timelineSemester, periodCount: periods.count, rowHeight: rowHeight)
            }
        }
        // 列宽：手动就固定宽度（外层横向滚动），自动就平分剩余宽度。
        // 注意 frame 没有 (width:maxWidth:) 这个组合，得拆成两次。
        .frame(maxWidth: columnWidth == nil ? .infinity : nil)
        .frame(width: columnWidth)
        .overlay(alignment: .leading) {
            if weekday > 1 {
                Rectangle()
                    .fill(Color(.separator).opacity(0.5))
                    .frame(width: 0.5)
            }
        }
    }

    private func courseBlock(_ entry: WeekCourse, rowHeight: CGFloat, week: Int?,
                             metrics: GridMetrics, data: TimetableData,
                             press: CourseDragPress?, slot: DropSlot?) -> some View {
        let course = entry.course
        let colors = palette(for: course)
        let startIndex = CGFloat(max(0, Int(course.startPeriod) - 1))
        let span = CGFloat(max(1, Int(course.endPeriod) - Int(course.startPeriod) + 1))
        let lifted = press?.entry.source.id == entry.source.id
        let blocked = slot?.blocker != nil || slot == nil
        // 好友的课只读；算不出第几周时也不能拖
        let draggable = viewingFriend == nil && week != nil

        let nameLines = span >= 3 ? 4 : (span >= 2 ? 3 : 2)
        // 宽列只有 ~50pt，「主楼-513」本身也会折成两行，所以高块给到 5 行。
        let locationLines = span >= 3 ? 5 : (span >= 2 ? 4 : 2)
        return VStack(alignment: .leading, spacing: 3) {
            // 长名字 / 长地点在窄列里要允许换行，不能一行截断；单节也保留地点一行。
            Text(course.name).font(.system(size: 11, weight: .semibold)).lineLimit(nameLines)
            if !course.location.isEmpty {
                // 「文昌校区 主楼-513」在窄列里按空格换行，别从词中间断。
                Text(course.location.replacingOccurrences(of: " ", with: "\n"))
                    .font(.system(size: 8))
                    .lineLimit(locationLines)
            }
            Spacer(minLength: 0)
        }
        .padding(5)
        .frame(maxWidth: .infinity, alignment: .leading)
        .frame(height: rowHeight * span - 2, alignment: .top)
        // 配色来自 :core，和安卓是同一套（外加「按课程名自动分配」的规则）
        .background(
            Color(argb: colors.container),
            in: RoundedRectangle(cornerRadius: 7)
        )
        // 调过课：右下角小「调」字（课名从左上角排起，右上角会压住名字）
        .overlay(alignment: .bottomTrailing) {
            if entry.moved { movedBadge(colors) }
        }
        // 落点格被拿起的方块挡住，所以能不能放直接描在方块上：能放绿边，撞课红边加淡红底
        .overlay {
            if lifted {
                RoundedRectangle(cornerRadius: 7)
                    .fill(blocked ? CT.danger.opacity(0.16) : Color.clear)
                    .overlay(RoundedRectangle(cornerRadius: 7).strokeBorder(blocked ? CT.danger : dropOkColor, lineWidth: 2))
            }
        }
        .foregroundStyle(Color(argb: colors.content))
        .padding(.horizontal, 1)
        // 先定义整张卡片的命中范围和手势，再做视觉位移；offset 不改变布局框，
        // 把 contentShape 放在 offset 外面会让触摸范围和课程显示位置错开。
        .contentShape(Rectangle())
        .onTapGesture {
            if suppressTapFor == entry.source.id {
                suppressTapFor = nil
                return
            }
            // 好友的课只看详情，不进编辑
            if let friend = viewingFriend {
                friendCourse = FriendCourseItem(id: course.id, course: course, owner: friend.name)
            } else {
                editing = EditingCourse(course: entry.source, isNew: false, week: week)
            }
        }
        // 长按拿起再拖（轻划不触发，不和翻周、上下滚动、下拉窗帘抢）；只改这一周
        .simultaneousGesture(
            courseDragGesture(entry, week: week ?? 0, metrics: metrics, data: data),
            including: draggable ? .all : .subviews
        )
        .scaleEffect(lifted ? 1.06 : 1)
        .shadow(color: .black.opacity(lifted ? 0.22 : 0), radius: lifted ? 10 : 0, y: lifted ? 4 : 0)
        .opacity(lifted ? 0.94 : 1)
        .offset(lifted ? (press?.translation ?? .zero) : .zero)
        .offset(y: startIndex * rowHeight)
        .zIndex(lifted ? 1 : 0)
        .accessibilityHint(entry.moved && week != nil ? "本周临时调课，点按查看或恢复" : "")
    }

    /// 调走 / 停课后原来的位置：淡淡的虚线框（安卓 VacatedBlock）。点它和点课一样打开详情（可恢复）。
    private func vacatedBlock(_ entry: WeekCourse, rowHeight: CGFloat, week: Int?) -> some View {
        let source = entry.source
        let colors = palette(for: source)
        let startIndex = CGFloat(max(0, Int(source.startPeriod) - 1))
        let span = CGFloat(max(1, Int(source.span)))
        let note = entry.cancelled
            ? "本周停课"
            : entry.adjustment.map {
                "调到" + CourseAdjustmentText.shared.target(source: source, adjustment: $0).replacingOccurrences(of: " ", with: "\n")
            } ?? ""
        return VStack(spacing: 2) {
            Text(source.name)
                .font(.system(size: 9))
                .strikethrough(entry.cancelled)
                .lineLimit(span >= 2 ? 3 : 1)
            Text(note)
                .font(.system(size: 9, weight: .semibold))
                .lineLimit(3)
        }
        .multilineTextAlignment(.center)
        .foregroundStyle(Color(argb: colors.content).opacity(0.6))
        .padding(4)
        .frame(maxWidth: .infinity)
        .frame(height: rowHeight * span - 2, alignment: .top)
        .background(Color(argb: colors.container).opacity(0.22), in: RoundedRectangle(cornerRadius: 7))
        .overlay(
            RoundedRectangle(cornerRadius: 7)
                .strokeBorder(Color(argb: colors.content).opacity(0.38), style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
        )
        .padding(.horizontal, 1)
        .contentShape(Rectangle())
        .onTapGesture { editing = EditingCourse(course: source, isNew: false, week: week) }
        .offset(y: startIndex * rowHeight)
        .accessibilityElement(children: .combine)
    }

    /// 拖动时放下去的那一格。
    private func dropHighlight(_ slot: DropSlot, rowHeight: CGFloat) -> some View {
        let color = slot.blocker == nil ? dropOkColor : CT.danger
        return RoundedRectangle(cornerRadius: 7)
            .fill(color.opacity(0.14))
            .overlay(RoundedRectangle(cornerRadius: 7).strokeBorder(color, lineWidth: 1.5))
            .frame(height: rowHeight * CGFloat(slot.endPeriod - slot.startPeriod + 1) - 2)
            .padding(.horizontal, 1)
            .offset(y: CGFloat(slot.startPeriod - 1) * rowHeight)
            .allowsHitTesting(false)
    }

    private func movedBadge(_ colors: CourseColors) -> some View {
        Text("调")
            .font(.system(size: 8, weight: .bold))
            .foregroundStyle(Color(argb: colors.container))
            .frame(width: 14, height: 14)
            .background(Color(argb: colors.content).opacity(0.85), in: Circle())
            .padding(3)
            .accessibilityLabel("本周临时调课")
    }

    /// 能放的颜色：主题里的鼠尾草绿（陶土主色和错误红太接近，一眼分不出），和安卓 colorScheme.secondary 同色。
    private var dropOkColor: Color {
        Color(argb: colorScheme == .dark ? 0xFFAFBF96 : 0xFF596F49)
    }

    /// 拖动中顶部的一句话：「放到 周五 3–4节 · 只改第 5 周」/「和《大学物理》撞了」。
    private func dropHint(_ press: CourseDragPress, slot: DropSlot?) -> some View {
        let source = press.entry.source
        let text: String
        if let slot {
            if let blocker = slot.blocker {
                text = "和《" + (blocker.name.isEmpty ? "未命名课程" : blocker.name) + "》撞了"
            } else if slot.weekday == Int(source.weekday) && slot.startPeriod == Int(source.startPeriod) {
                text = "放回原来的时间"
            } else {
                text = "放到 " + CourseAdjustmentText.shared.slot(
                    weekday: Int32(slot.weekday), startPeriod: Int32(slot.startPeriod), endPeriod: Int32(slot.endPeriod)
                ) + " · 只改第 \(press.week) 周"
            }
        } else {
            text = "这里放不下"
        }
        let blocked = slot?.blocker != nil || slot == nil
        return Text(text)
            .font(.footnote.weight(.medium))
            .lineLimit(1)
            .foregroundStyle(.white)
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(blocked ? CT.danger : Color.black.opacity(0.82), in: Capsule())
            .shadow(color: .black.opacity(0.15), radius: 4, y: 2)
            .allowsHitTesting(false)
    }

    // MARK: - 长按拖课（只改这一周，规则和存储在 :core CourseAdjustment.kt）

    private func courseDragGesture(_ entry: WeekCourse, week: Int, metrics: GridMetrics, data: TimetableData) -> some Gesture {
        LongPressGesture(minimumDuration: 0.4)
            .sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .named("timetableCourseDrag")))
            .updating($dragPress) { value, state, _ in
                guard case .second(true, let drag) = value else { return }
                if state == nil { state = CourseDragPress(entry: entry, week: week) }
                state?.translation = drag?.translation ?? .zero
            }
            .onEnded { value in
                guard case .second(true, let drag?) = value else { return }
                finishCourseDrag(CourseDragPress(entry: entry, week: week, translation: drag.translation), data: data, metrics: metrics)
            }
    }

    /// 手指挪到哪就吸附到哪一格；节数不变，超出网格就夹在边上。
    private func dropSlot(_ press: CourseDragPress, data: TimetableData, metrics: GridMetrics, preview: Bool = false) -> DropSlot? {
        let course = press.entry.course
        let span = Int(course.span)
        guard metrics.columnWidth > 0, metrics.rowHeight > 0, metrics.maxPeriod >= span else { return nil }
        let day = min(max(Int(course.weekday) - 1 + Int((press.translation.width / metrics.columnWidth).rounded()), 0), metrics.days - 1) + 1
        let start = min(max(Int(course.startPeriod) + Int((press.translation.height / metrics.rowHeight).rounded()), 1),
                        metrics.maxPeriod - span + 1)
        func calculate() -> DropSlot {
            let blocker = data.moveBlocker(source: press.entry.source, week: Int32(press.week),
                                           toWeekday: Int32(day), toStartPeriod: Int32(start),
                                           toWeek: Int32(press.week))
            return DropSlot(weekday: day, startPeriod: start, endPeriod: start + span - 1, blocker: blocker)
        }
        // 只复用同一格的悬停预览；松手时按最新课表再次校验。
        if !preview { return calculate() }
        return weekCache.preview(source: press.entry.source.id, week: press.week, day: day, start: start, calculate: calculate)
    }

    private func finishCourseDrag(_ press: CourseDragPress, data: TimetableData, metrics: GridMetrics) {
        guard data == sharedStore.current, viewingFriend == nil,
              let slot = dropSlot(press, data: data, metrics: metrics) else { return }
        if let blocker = slot.blocker {
            ToastCenter.shared.show("这个时间已经有《" + (blocker.name.isEmpty ? "未命名课程" : blocker.name) + "》了")
            return
        }
        let entry = press.entry
        guard slot.weekday != Int(entry.course.weekday) || slot.startPeriod != Int(entry.course.startPeriod) else { return }
        let source = entry.source
        let back = slot.weekday == Int(source.weekday) && slot.startPeriod == Int(source.startPeriod)
        let message = back
            ? "《" + CourseDisplay.shared.title(course: source) + "》第 \(press.week) 周恢复原时间"
            : "已调到" + CourseAdjustmentText.shared.slot(
                weekday: Int32(slot.weekday), startPeriod: Int32(slot.startPeriod), endPeriod: Int32(slot.endPeriod)
            ) + "，只改第 \(press.week) 周"
        changeWeek(source, week: press.week, message: message) {
            store.moveCourseInWeek(source: source, week: Int32(press.week),
                                   toWeekday: Int32(slot.weekday), toStartPeriod: Int32(slot.startPeriod),
                                   toWeek: Int32(press.week))
        }
    }

    private func weekAdjustment(_ item: EditingCourse) -> CourseAdjustment? {
        guard let week = item.week else { return nil }
        return store.current.adjustmentFor(source: item.course, week: Int32(week))
    }

    private func cancelWeekAction(_ item: EditingCourse) -> (() -> Void)? {
        guard let week = item.week else { return nil }
        let course = item.course
        let message = "《" + CourseDisplay.shared.title(course: course) + "》第 \(week) 周停课"
        return {
            changeWeek(course, week: week, message: message) {
                store.cancelCourseInWeek(source: course, week: Int32(week))
            }
        }
    }

    private func restoreWeekAction(_ item: EditingCourse) -> (() -> Void)? {
        guard let week = item.week else { return nil }
        let course = item.course
        let action = weekAdjustment(item)?.cancelled == true ? "恢复上课" : "恢复原时间"
        let message = "《" + CourseDisplay.shared.title(course: course) + "》第 \(week) 周" + action
        return {
            changeWeek(course, week: week, message: message) {
                store.restoreCourseInWeek(source: course, week: Int32(week))
            }
        }
    }

    /// 调课 / 停课 / 恢复都只改这一周；底部给「撤销」，点了改回原来那条记录。
    private func changeWeek(_ source: Course, week: Int, message: String, apply: () -> Void) {
        let store = self.store
        let previous = store.current.adjustmentFor(source: source, week: Int32(week))
        apply()
        StoreWatcher.shared.revision += 1
        ToastCenter.shared.show(message, actionLabel: "撤销") {
            store.setWeekAdjustment(source: source, week: Int32(week), adjustment: previous)
            StoreWatcher.shared.revision += 1
        }
    }

    /// 课程配色（深色模式用另一套）。颜色表在 `:core` 的 `ui/theme/CourseColors.kt`。
    private func palette(for course: Course) -> CourseColors {
        CoursePalettesKt.courseColorsFor(
            courseName: course.name,
            colorIndex: course.colorIndex,
            dark: colorScheme == .dark,
            saturationBoost: sharedStore.current.settings.courseSaturation
        )
    }
}

/// 左侧节次栏。今天那一页（highlightSemester 不为空）里，正在上的那一节序号和时间线同色加粗（安卓 PeriodGutter）。
private struct PeriodAxis: View {
    let periods: [PeriodTime]
    let rowHeight: CGFloat
    let highlightSemester: Semester?
    @ObservedObject private var clock = TimetableClock.shared

    var body: some View {
        let active = highlightSemester?.timelinePositionOfIso(time: clock.time)?.period.map { Int(truncating: $0) }
        VStack(spacing: 1) {
            ForEach(periods, id: \.period) { period in
                let isActive = Int(period.period) == active
                VStack(spacing: 0) {
                    Text("\(period.period)")
                        .font(.caption.weight(isActive ? .bold : .semibold))
                        .foregroundStyle(isActive ? Color(.systemRed) : Color.primary)
                    // 上下课时间都显示（和安卓一致）；补出来的节次没有时间，只有序号
                    if !period.start.isEmpty {
                        Text(period.start)
                            .font(.system(size: 9.5))
                            .foregroundStyle(Color.ctSecondary)
                    }
                    if !period.end.isEmpty {
                        Text(period.end)
                            .font(.system(size: 9.5))
                            .foregroundStyle(Color.ctSecondary)
                    }
                }
                .frame(width: periodColumnWidth, height: rowHeight - 1)
            }
        }
    }
}

/// 实时时间线（安卓 CurrentTimeLine）：上课时实线；课间（含午休）停在下一节上沿、换成稍淡的虚线。
/// 第一节之前、最后一节之后不画；位置和「第几节」都由 :core 的 timelinePositionOfIso 算。
private struct NowLine: View {
    let semester: Semester
    let periodCount: Int
    let rowHeight: CGFloat
    @ObservedObject private var clock = TimetableClock.shared

    var body: some View {
        if let at = semester.timelinePositionOfIso(time: clock.time),
           at.position >= 0, CGFloat(at.position) < CGFloat(periodCount) {
            HorizontalLine()
                .stroke(
                    Color(.systemRed).opacity(at.inClass ? 1 : 0.75),
                    style: StrokeStyle(lineWidth: at.inClass ? 2 : 1.5, dash: at.inClass ? [] : [4, 3])
                )
                .frame(height: 2)
                .offset(y: rowHeight * CGFloat(at.position) - 1)
                .allowsHitTesting(false)
        }
    }
}

private struct HorizontalLine: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.midY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.midY))
        return path
    }
}

// MARK: - Course list tab

struct CourseListView: View {
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    private let store = sharedStore
    @ObservedObject private var timetableChanges = StoreWatcher.shared.timetable
    @Environment(\.colorScheme) private var colorScheme
    @State private var editing: EditingCourse?

    var body: some View {
        let courses = store.current.courses
        let grouped = Dictionary(grouping: courses) { Int($0.weekday) }

        // 用 ScrollView 而不是 List：外壳要在「已经滚到顶」时接手下拉手势，
        // 需要自己盯着滚动位置（List 里那套 Section 样式照旧手写出来）。
        return ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 16) {
                PageHeading(title: "我的课程", subtitle: "\(courses.count) 条课程安排，点按查看或编辑。", kicker: "COURSES")
                    .padding(.horizontal, CT.pagePadding)

                ForEach(1...7, id: \.self) { day in
                    let dayCourses = (grouped[day] ?? []).sorted { $0.startPeriod < $1.startPeriod }
                    if !dayCourses.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(weekdayLabels[day - 1])
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(Color.ctSecondary)
                                .padding(.horizontal, CT.pagePadding + 12)
                            VStack(spacing: 0) {
                                ForEach(dayCourses, id: \.id) { course in
                                    CourseRow(course: course) {
                                        editing = EditingCourse(course: course, isNew: false)
                                    }
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 8)
                                    if course.id != dayCourses.last?.id {
                                        Divider().padding(.leading, 16)
                                    }
                                }
                            }
                            .background(CT.face(colorScheme), in: RoundedRectangle(cornerRadius: 12))
                            .padding(.horizontal, CT.pagePadding)
                        }
                    }
                }
            }
            .padding(.bottom, 24 + tabClearance)
        }
        // 右下角「新增」，和安卓的浮动按钮一个位置
        .overlay(alignment: .bottomTrailing) {
            Button {
                editing = EditingCourse(
                    course: CourseEditingKt.blankCourse(weekday: 1, startPeriod: 1),
                    isNew: true
                )
            } label: {
                Image(systemName: "plus")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(width: 56, height: 56)
                    .background(accent, in: Circle())
                    .shadow(radius: 6, y: 3)
            }
            .buttonStyle(.plain)
            .padding(.trailing, 20)
            .padding(.bottom, 24 + tabClearance)
            .accessibilityIdentifier("addCourse")
        }
        .sheet(item: $editing) { item in
            CourseEditSheet(
                initial: item.course,
                semester: store.current.semester,
                onDelete: item.isNew ? nil : { course in
                    store.deleteCourse(id: course.id)
                    StoreWatcher.shared.revision += 1
                },
                onSave: { course, applyReminderToAll in
                    store.upsertCourseWithReminderScope(
                        course: course,
                        applyReminderToSameName: applyReminderToAll
                    )
                    StoreWatcher.shared.revision += 1
                }
            )
        }
    }
}

private struct CourseRow: View {
    let course: Course
    @Environment(\.colorScheme) private var colorScheme
    var onTap: () -> Void = {}

    var body: some View {
        HStack(spacing: 12) {
            RoundedRectangle(cornerRadius: 3)
                .fill(Color(argb: paletteFor(course).container))
                .frame(width: 4, height: 38)

            VStack(alignment: .leading, spacing: 3) {
                Text(course.name).font(.body.weight(.medium))
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
            }

            Spacer(minLength: 0)

            Text(periodRangeText(course))
                .font(.caption2)
                .foregroundStyle(Color.ctSecondary)
        }
        .padding(.vertical, 2)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }

    private func paletteFor(_ course: Course) -> CourseColors {
        CoursePalettesKt.courseColorsFor(
            courseName: course.name,
            colorIndex: course.colorIndex,
            dark: colorScheme == .dark,
            saturationBoost: sharedStore.current.settings.courseSaturation
        )
    }

    private var subtitle: String {
        var parts: [String] = []
        if !course.teacher.isEmpty { parts.append(course.teacher) }
        if !course.location.isEmpty { parts.append(course.location) }
        parts.append(course.weeksText.isEmpty ? "每周" : course.weeksText)
        return parts.joined(separator: " · ")
    }
}

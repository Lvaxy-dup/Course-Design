import Foundation
import UIKit
import BackgroundTasks
import UserNotifications
import SharedCore

/// 清晨后台检查的任务 id；Info.plist 的 BGTaskSchedulerPermittedIdentifiers 里登记了同一个。
let academicRefreshTaskId = "me.lovexh.xhagent.course.academic-check"
let academicNotificationCategory = "academic"
private let academicNotificationId = "academic-update"

/// 成绩 / 考试更新检查（iOS，对应安卓 `academic/AcademicWatcher.kt`、`AcademicWatchScheduler.kt`、`AcademicNotifier.kt`）。
///
/// 资格、节流、新旧对比、通知文案都在 :core 的 JwAcademicWatch / JwDataSync.checkAcademicUpdates。
/// iOS 不能像安卓闹钟那样准点：只能申请「6:30 以后」的 BGAppRefreshTask，由系统择机运行；
/// 所以打开 App / 回到前台时一定补查（安卓同样有这一步）。
/// App 在前台时查到新内容只弹应用内「查看」提示，不发系统通知。
@MainActor
final class AcademicWatchCenter: ObservableObject {
    static let shared = AcademicWatchCenter()

    enum Trigger { case scheduled, appOpen }

    @Published private(set) var running = false
    /// App 在前台时查到的新内容：外壳弹「查看」提示，点了或超时后清空。
    @Published var announcement: [JwAcademicChange] = []
    /// 点了通知 / 「查看」：外壳据此切到成绩页（冷启动时外壳还没出来，所以用标记而不是一次性事件）。
    @Published var pendingOpenGrades = false

    private init() {
        // 锁屏隐藏预览时只显示这句，不露出课程名和分数（安卓通知的 public 版本同一句）。
        UNUserNotificationCenter.current().setNotificationCategories([
            UNNotificationCategory(
                identifier: academicNotificationCategory,
                actions: [],
                intentIdentifiers: [],
                hiddenPreviewsBodyPlaceholder: JwAcademicWatch.shared.PUBLIC_TEXT,
                options: []
            )
        ])
    }

    private var othersBusy: Bool {
        AcademicCenter.shared.busy || JwProfileFetcher.shared.busy || JwAutoSyncCenter.shared.running
    }

    /// 同一时刻只跑一次；手动刷新 / 课表自动同步正在跑就等它（最多一分钟），不抢同一个教务会话。
    func run(_ trigger: Trigger) async {
        guard !running, !Task.isCancelled else { return }
        running = true
        defer { running = false }
        for _ in 0..<60 where othersBusy {
            do { try await Task.sleep(nanoseconds: 1_000_000_000) }
            catch { return }
        }
        guard !othersBusy, !Task.isCancelled else { return }

        let now = Self.nowMs()
        let base = JwProtocolSession.shared.baseUrl
        guard !base.isEmpty else { return }
        let settings = sharedStore.current.settings
        let cache = sharedJwCache.current
        let saved = JwProtocolSession.shared.savedCredentials(for: base)
        let go = trigger == .scheduled
            ? JwAcademicWatch.shared.shouldRunScheduled(settings: settings, cache: cache, hasCredentials: saved != nil, nowEpochMs: now)
            : JwAcademicWatch.shared.shouldRun(settings: settings, cache: cache, hasCredentials: saved != nil, nowEpochMs: now)
        guard go else { return }
        // 后台把「教务自动同步」设成维护时，早上和打开 App 都不自动登录查成绩（和安卓一致）。
        guard await AppManagementCenter.shared.allows("jw_sync") else { return }
        guard !Task.isCancelled else { return }

        sharedJwCache.setAcademicCheckResult(epochMs: now, success: false)
        let changes: [JwAcademicChange]
        do {
            let (found, success) = try await check(base: base, saved: saved, now: now)
            if success { sharedJwCache.setAcademicCheckResult(epochMs: Self.nowMs(), success: true) }
            changes = found
        } catch {
            // 学校拒绝了密码：:core 已落 loginRejected，之后后台不再登录；其他失败等下次。都不打扰用户。
            StoreWatcher.shared.revision += 1
            return
        }
        StoreWatcher.shared.revision += 1
        guard !changes.isEmpty, !Task.isCancelled else { return }
        if UIApplication.shared.applicationState == .active {
            announcement += changes
        } else {
            await post(sharedJwCache.current.academicFresh)
        }
    }

    /// 系统唤醒的清晨检查：先排好下一次，再查。
    func runScheduledInBackground() async {
        reschedule()
        await run(.scheduled)
    }

    /// 申请下一次清晨检查（6:30 以后由系统择机）；开关关了或没记住密码就撤掉。
    func reschedule() {
        let settings = sharedStore.current.settings
        guard settings.jwAcademicNotify, settings.jwAutoLogin else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: academicRefreshTaskId)
            return
        }
        let request = BGAppRefreshTaskRequest(identifier: academicRefreshTaskId)
        request.earliestBeginDate = Self.nextCheckDate()
        try? BGTaskScheduler.shared.submit(request)
    }

    /// 设置里刚打开开关：没问过通知权限就问一次（用户自己点的，正是解释用途的时机）。
    func requestPermissionIfNeeded() {
        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { settings in
            guard settings.authorizationStatus == .notDetermined else { return }
            // 安卓渠道是低重要度、不响铃；这里也不申请声音权限。
            center.requestAuthorization(options: [.alert]) { _, _ in }
        }
    }

    /// 在成绩页看过这一学期：清掉「新」标记，通知也撤掉（用户已经打开 App 看过了）。
    func markSeen(_ term: JwAcademicTerm) {
        sharedJwCache.clearAcademicFresh(term: term)
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [academicNotificationId])
        StoreWatcher.shared.revision += 1
    }

    /// 点通知 / 提示里的「查看」：成绩页切到有新内容的学期（不止一个时取最新的那个），再请外壳切到成绩页。
    func openGrades() {
        let terms = sharedJwCache.current.academicFresh.map { $0.term }
        if let latest = terms.max(by: { ($0.year, $0.semester) < ($1.year, $1.semester) }) {
            sharedJwCache.selectAcademicTerm(term: latest)
            StoreWatcher.shared.revision += 1
        }
        announcement = []
        pendingOpenGrades = true
    }

    /// 退出登录：撤掉已经发出的成绩通知。
    func clearNotifications() {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [academicNotificationId])
    }

    // MARK: - 内部

    /// :core 的挂起函数要在主线程发起；只取用得到的两个字段，不在 Swift 里写嵌套类型名。
    private func check(base: String, saved: JwCredentials?, now: Int64) async throws -> ([JwAcademicChange], Bool) {
        try await withCheckedThrowingContinuation { continuation in
            JwProtocolSession.shared.data.checkAcademicUpdates(base: base, saved: saved, nowEpochMs: now) { result, error in
                if let result {
                    continuation.resume(returning: (result.changes, result.success))
                } else {
                    continuation.resume(throwing: error ?? CancellationError())
                }
            }
        }
    }

    /// 不响铃、不亮屏（安卓是低重要度通知），同一 id 覆盖上一条，不会越积越多。
    private func post(_ fresh: [JwAcademicChange]) async {
        guard !fresh.isEmpty else { return }
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        guard settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional else { return }
        let content = UNMutableNotificationContent()
        content.title = JwAcademicWatch.shared.title(changes: fresh)
        content.body = JwAcademicWatch.shared.lines(changes: fresh).joined(separator: "\n")
        content.categoryIdentifier = academicNotificationCategory
        content.threadIdentifier = academicNotificationCategory
        content.interruptionLevel = .passive
        content.sound = nil
        try? await center.add(UNNotificationRequest(identifier: academicNotificationId, content: content, trigger: nil))
    }

    private static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    private static func nextCheckDate(from now: Date = Date()) -> Date {
        let calendar = Calendar.current
        let hour = Int(JwAcademicWatch.shared.CHECK_HOUR)
        let minute = Int(JwAcademicWatch.shared.CHECK_MINUTE)
        let today = calendar.date(bySettingHour: hour, minute: minute, second: 0, of: now) ?? now
        if today > now { return today }
        return calendar.date(byAdding: .day, value: 1, to: today) ?? now.addingTimeInterval(86_400)
    }
}

/// 只为接住「点了成绩通知」：冷启动时也要在 didFinishLaunching 里设好代理才收得到。
/// 不实现 willPresent：前台时系统通知照旧不弹（课前提醒原来就是这样），成绩更新在前台走应用内提示。
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        if response.notification.request.content.categoryIdentifier == academicNotificationCategory {
            Task { @MainActor in AcademicWatchCenter.shared.openGrades() }
        }
        completionHandler()
    }
}

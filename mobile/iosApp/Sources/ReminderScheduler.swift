import Foundation
import UserNotifications
import SwiftUI
import SharedCore

/// 上课提醒。
///
/// **排期算在 core**（`planReminders`，13 个单测盯着「哪节课该在什么时候提醒」——
/// 原来这段逻辑只在安卓的 AlarmManager 调度里、一行测试都没有）。
/// 这里只负责把它交给 iOS 的通知中心，并把真实状态回报给界面。
@MainActor
final class ReminderScheduler: ObservableObject {

    static let shared = ReminderScheduler()

    enum Status: Equatable {
        /// 还没问过权限
        case notDetermined
        /// 用户拒绝了
        case denied
        /// 已授权，按计划排着
        case scheduled(Int)
        /// 设置里关掉了（提前 0 分钟）
        case off
    }

    @Published private(set) var status: Status = .notDetermined

    private var lastData: TimetableData?
    private var generation = 0
    private var completedGeneration: Int?
    private var refreshSucceeded = false

    /// 等待本次排期回读，不能拿上一次的通知状态回答助手。系统授权弹窗不阻塞对话。
    func refreshForAssistant() async -> Bool {
        guard sharedStore.current.settings.onboardingDone, !waitingForLogin else { return false }
        refresh()
        let expected = generation
        for _ in 0..<40 {
            guard !Task.isCancelled, expected == generation else { return false }
            if completedGeneration == expected { return refreshSucceeded }
            try? await Task.sleep(nanoseconds: 50_000_000)
        }
        return false
    }

    /// 新手引导最后一页点了「登录教务」：等登录页关掉再问通知权限，别和登录页抢（和安卓一致）。
    var waitingForLogin = false

    /// 只对排期输入变化作出响应。回到前台、跨时区和引导结束依然强制重新检查系统权限。
    func refresh(force: Bool = false) {
        let data = sharedStore.current
        guard data.settings.onboardingDone, !waitingForLogin else { return }
        let minutes = Int(data.settings.reminderMinutes)
        if !force, let lastData, data.sameSchedule(as: lastData),
           data.settings.reminderMinutes == lastData.settings.reminderMinutes,
           data.settings.skipBackToBackReminders == lastData.settings.skipBackToBackReminders { return }
        lastData = data
        generation += 1
        let expected = generation

        guard minutes > 0 else {
            status = .off
            removeCourseRequests(expected: expected) {
                self.completedGeneration = expected
                self.refreshSucceeded = true
            }
            return
        }

        ensureAuthorized { [weak self] granted in
            guard let self else { return }
            guard self.generation == expected else { return }
            guard granted else {
                self.status = .denied
                self.completedGeneration = expected
                self.refreshSucceeded = false
                return
            }
            self.schedule(expected: expected)
        }
    }

    /// 打开系统的通知设置页（被拒绝时给用户一个去处）。
    func openSystemSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }

    // MARK: - 内部

    private func ensureAuthorized(_ done: @escaping (Bool) -> Void) {
        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { settings in
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                DispatchQueue.main.async { done(true) }
            case .denied:
                DispatchQueue.main.async {
                    self.status = .denied
                    done(false)
                }
            default:
                center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
                    DispatchQueue.main.async { done(granted) }
                }
            }
        }
    }

    private func removeCourseRequests(expected: Int, then action: @escaping () -> Void) {
        let center = UNUserNotificationCenter.current()
        center.getPendingNotificationRequests { requests in
            DispatchQueue.main.async {
                guard self.generation == expected else { return }
                center.removePendingNotificationRequests(withIdentifiers: requests.filter { $0.identifier.hasPrefix("course-") }.map(\.identifier))
                action()
            }
        }
    }

    private func schedule(expected: Int) {
        let data = sharedStore.current
        let plan = ReminderPlanKt.planRemindersNow(
            semester: data.semester,
            courses: data.courses,
            minutesBefore: data.settings.reminderMinutes,
            skipBackToBack: data.settings.skipBackToBackReminders,
            // 调过课的那周按新时间提醒，停课的那周不提醒（和安卓一致）
            adjustments: data.adjustments
        )
        let center = UNUserNotificationCenter.current()
        removeCourseRequests(expected: expected) {
            let group = DispatchGroup()
            // 系统待发通知有数量预算；优先安排最近的 60 条，给成绩通知留空间。
            // 下次回到前台 / 修改课表时滚动补排，不声称后台可无限期准点补排。
            let upcoming = plan.sorted(by: { $0.triggerAtMillis < $1.triggerAtMillis }).prefix(60)
            let expectedIDs = Set(upcoming.map { "course-\($0.courseId)-\($0.dateIso)" })
            for reminder in upcoming {
                let content = UNMutableNotificationContent()
                content.title = reminder.title
                content.body = reminder.body
                content.sound = .default

                let date = Date(timeIntervalSince1970: Double(reminder.triggerAtMillis) / 1000)
                let components = Calendar.current.dateComponents(
                    [.year, .month, .day, .hour, .minute],
                    from: date
                )
                let request = UNNotificationRequest(
                    identifier: "course-\(reminder.courseId)-\(reminder.dateIso)",
                    content: content,
                    trigger: UNCalendarNotificationTrigger(dateMatching: components, repeats: false)
                )
                group.enter()
                center.add(request) { _ in group.leave() }
            }

            // 排完之后**回读系统里真实的待触发条数**，而不是拿计划条数充数——
            // 系统丢掉超限的（上限 64 条）时界面能看出来。
            group.notify(queue: .main) {
                guard self.generation == expected else { return }
                center.getPendingNotificationRequests { requests in
                    DispatchQueue.main.async {
                        guard self.generation == expected else { return }
                        let actual = Set(requests.map(\.identifier).filter { $0.hasPrefix("course-") })
                        self.status = .scheduled(actual.count)
                        self.completedGeneration = expected
                        self.refreshSucceeded = actual == expectedIDs
                    }
                }
            }
        }
    }
}

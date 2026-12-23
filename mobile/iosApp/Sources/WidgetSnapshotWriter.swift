import Foundation
import WidgetKit
import SharedCore

extension TimetableData {
    /// 课程数相同也可能换课或修改作息。优先识别同一快照，再比较排课输入。
    func sameSchedule(as previous: TimetableData) -> Bool {
        self === previous || (semester == previous.semester &&
            courses == previous.courses && adjustments == previous.adjustments)
    }
}

@MainActor
enum WidgetSnapshotWriter {
    private static var lastData: TimetableData?
    private static var lastWrite: Task<Bool, Never>?

    @discardableResult
    static func refresh(force: Bool = false) -> Task<Bool, Never> {
        let data = sharedStore.current
        if !force, let lastData, let lastWrite,
           data === lastData || (data.sameSchedule(as: lastData) && data.timeUnconfirmed == lastData.timeUnconfirmed) {
            return lastWrite
        }
        lastData = data
        let periods = data.semester.periods
        let count = Int(periods.map(\.period).max() ?? 0)
        let indices = count > 0 ? Array(1...count) : []
        let snapshot = WidgetSnapshot(
            startDate: data.semester.startDate, totalWeeks: Int(data.semester.totalWeeks),
            starts: indices.map { n in periods.first { Int($0.period) == n }?.start ?? "" },
            ends: indices.map { n in periods.first { Int($0.period) == n }?.end ?? "" },
            lessons: data.courses.map {
                WidgetSnapshot.Lesson(name: $0.name, location: $0.location, teacher: $0.teacher,
                    weekday: Int($0.weekday), startPeriod: Int($0.startPeriod), endPeriod: Int($0.endPeriod),
                    weeks: $0.weeks.map { $0.intValue })
            },
            unconfirmed: data.timeUnconfirmed.map {
                WidgetSnapshot.Unconfirmed(name: $0.name, weeks: $0.weeks.map { $0.intValue })
            },
            // 调过课的那周小组件按新时间显示、停课的不显示（和安卓小组件一样）
            adjustments: data.adjustments.map {
                WidgetSnapshot.Adjustment(week: Int($0.week), name: $0.name, weekday: Int($0.weekday),
                    startPeriod: Int($0.startPeriod), toWeekday: Int($0.toWeekday),
                    toStartPeriod: Int($0.toStartPeriod), cancelled: $0.cancelled)
            })
        // 只把纯 Swift 值传给后台。按创建顺序写入，旧的异步任务不能覆盖新课表。
        let previous = lastWrite
        let job = Task.detached(priority: .utility) {
            _ = await previous?.value
            return write(snapshot)
        }
        lastWrite = job
        return job
    }

    private nonisolated static func write(_ snapshot: WidgetSnapshot) -> Bool {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let url = WidgetSnapshot.fileURL, let bytes = try? encoder.encode(snapshot) else { return false }
        // 成绩刷新等也会增加 revision；课程没变时不浪费系统的 Widget 刷新配额。
        guard (try? Data(contentsOf: url)) != bytes else { return true }
        do {
            try bytes.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            var file = url
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try file.setResourceValues(values)
            WidgetCenter.shared.reloadAllTimelines()
            return true
        } catch {
            // 缺少 App Group 签名能力时不影响主 App；配置方法见 iosApp/README.md。
            return false
        }
    }
}

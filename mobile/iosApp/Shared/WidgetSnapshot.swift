import Foundation

// App 与扩展只共享课程快照，绝不共享教务凭据、Cookie、成绩或充电 Token。
struct WidgetSnapshot: Codable {
    static let group = "group.me.lovexh.xhagent.course"
    static let fileName = "widget-timetable.json"
    struct Lesson: Codable {
        let name: String
        let location: String
        let teacher: String
        let weekday: Int
        let startPeriod: Int
        let endPeriod: Int
        let weeks: [Int]
    }
    struct Unconfirmed: Codable {
        let name: String
        let weeks: [Int]
    }
    /// 只改某一周的调课 / 停课（:core CourseAdjustment）。扩展不链接 SharedCore，所以把记录原样带过来。
    struct Adjustment: Codable {
        let week: Int
        let name: String
        let weekday: Int
        let startPeriod: Int
        let toWeekday: Int
        let toStartPeriod: Int
        let cancelled: Bool
    }
    let startDate: String
    let totalWeeks: Int
    let starts: [String]
    let ends: [String]
    let lessons: [Lesson]
    let unconfirmed: [Unconfirmed]
    /// 旧版本写的快照没有这个字段
    let adjustments: [Adjustment]?

    func pending(on date: Date) -> [Unconfirmed] {
        guard let week = week(on: date) else { return [] }
        return unconfirmed.filter { $0.weeks.isEmpty || $0.weeks.contains(week) }
    }

    static var fileURL: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?
            .appendingPathComponent(fileName)
    }

    static var calendar: Calendar {
        var value = Calendar(identifier: .gregorian)
        value.timeZone = TimeZone(identifier: "Asia/Shanghai")!
        return value
    }

    func week(on date: Date) -> Int? {
        let format = DateFormatter()
        format.calendar = Self.calendar
        format.locale = Locale(identifier: "en_US_POSIX")
        format.timeZone = Self.calendar.timeZone
        format.dateFormat = "yyyy-MM-dd"
        guard let start = format.date(from: startDate), format.string(from: start) == startDate,
              Self.calendar.component(.weekday, from: start) == 2 else { return nil }
        let days = Self.calendar.dateComponents([.day], from: Self.calendar.startOfDay(for: start),
                                                to: Self.calendar.startOfDay(for: date)).day ?? -1
        guard days >= 0, days / 7 < totalWeeks else { return nil }
        return days / 7 + 1
    }

    func courses(on date: Date) -> [Lesson] {
        guard let week = week(on: date) else { return [] }
        let day = (Self.calendar.component(.weekday, from: date) + 5) % 7 + 1
        return lessons(inWeek: week).filter { $0.weekday == day }
            .sorted { $0.startPeriod == $1.startPeriod ? $0.name < $1.name : $0.startPeriod < $1.startPeriod }
    }

    /// 这一周实际上的课。规则和 :core `weekLayout` 一致：按「课程名 + 原星期 + 原起始节」认课，
    /// 一条记录只套一节；调课挪到新位置、节数不变，停课的去掉。
    private func lessons(inWeek week: Int) -> [Lesson] {
        let thisWeek = lessons.filter { $0.weeks.isEmpty || $0.weeks.contains(week) }
        var pending = (adjustments ?? []).filter { $0.week == week }
        guard !pending.isEmpty else { return thisWeek }
        return thisWeek.compactMap { lesson in
            let name = lesson.name.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let index = pending.firstIndex(where: {
                $0.name == name && $0.weekday == lesson.weekday && $0.startPeriod == lesson.startPeriod
            }) else { return lesson }
            let adjustment = pending.remove(at: index)
            if adjustment.cancelled { return nil }
            return Lesson(name: lesson.name, location: lesson.location, teacher: lesson.teacher,
                          weekday: adjustment.toWeekday, startPeriod: adjustment.toStartPeriod,
                          endPeriod: adjustment.toStartPeriod + max(lesson.endPeriod - lesson.startPeriod, 0),
                          weeks: lesson.weeks)
        }
    }
}

import SwiftUI
import WidgetKit

private struct CourseEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

private struct CourseProvider: TimelineProvider {
    func placeholder(in context: Context) -> CourseEntry { CourseEntry(date: Date(), snapshot: nil) }
    func getSnapshot(in context: Context, completion: @escaping (CourseEntry) -> Void) {
        completion(CourseEntry(date: Date(), snapshot: load()))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<CourseEntry>) -> Void) {
        let now = Date()
        let snapshot = load()
        let calendar = WidgetSnapshot.calendar
        let midnight = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: now)) ?? now.addingTimeInterval(86400)
        // 提前给系统第二天的条目，即使 App 没打开也能跨天；实际刷新仍由 WidgetKit 调度。
        let entries = [CourseEntry(date: now, snapshot: snapshot)] + (0..<14).compactMap { offset -> CourseEntry? in
            guard let date = calendar.date(byAdding: .day, value: offset, to: midnight) else { return nil }
            return CourseEntry(date: date, snapshot: snapshot)
        }
        completion(Timeline(entries: entries, policy: .after(midnight.addingTimeInterval(60))))
    }
    private func load() -> WidgetSnapshot? {
        guard let url = WidgetSnapshot.fileURL, let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }
}

private struct CourseWidgetView: View {
    let entry: CourseEntry
    let tomorrow: Bool
    @Environment(\.widgetFamily) private var family
    private var target: Date {
        WidgetSnapshot.calendar.date(byAdding: .day, value: tomorrow ? 1 : 0, to: entry.date) ?? entry.date
    }
    var body: some View {
        let courses = entry.snapshot?.courses(on: target) ?? []
        let pending = entry.snapshot?.pending(on: target) ?? []
        let limit = family == .systemSmall ? 2 : (family == .systemLarge ? 8 : 3)
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(tomorrow ? "明日课程" : "今日课程").font(.headline)
                Spacer(minLength: 0)
                if family != .systemSmall {
                    Text(dateLabel)
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            if entry.snapshot == nil {
                Text("打开徐小助，同步本机课表").font(.caption).foregroundStyle(.secondary)
            } else if courses.isEmpty && pending.isEmpty {
                Text(entry.snapshot?.week(on: target) == nil ? "当前日期不在已设置学期内" : (tomorrow ? "明天没有课" : "今天没有课，休息一下"))
                    .font(.caption).foregroundStyle(.secondary)
            } else {
                ForEach(Array(courses.prefix(limit).enumerated()), id: \.offset) { _, course in
                    HStack(alignment: .top, spacing: 8) {
                        Text(time(course)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(course.name).font(.subheadline.weight(.medium)).lineLimit(1)
                            if !course.location.isEmpty { Text(course.location).font(.caption2).foregroundStyle(.secondary).lineLimit(1) }
                        }
                    }
                }
                if courses.count > limit { Text("还有 \(courses.count - limit) 节…").font(.caption2).foregroundStyle(.secondary) }
            }
            if !pending.isEmpty {
                Text("\(pending.count) 项时间待确认 · \(pending[0].name)")
                    .font(.caption2).foregroundStyle(.secondary).lineLimit(2)
            }
            Spacer(minLength: 0)
        }
        .containerBackground(.background, for: .widget)
        .widgetURL(URL(string: "xhagentcourse://timetable"))
        .privacySensitive()
    }
    private var dateLabel: String {
        let format = DateFormatter()
        format.locale = Locale(identifier: "zh_CN")
        format.timeZone = WidgetSnapshot.calendar.timeZone
        format.dateFormat = "M月d日 EEE"
        return format.string(from: target)
    }
    private func time(_ lesson: WidgetSnapshot.Lesson) -> String {
        guard let snapshot = entry.snapshot, lesson.startPeriod > 0,
              snapshot.starts.indices.contains(lesson.startPeriod - 1) else { return "第\(lesson.startPeriod)节" }
        let start = snapshot.starts[lesson.startPeriod - 1]
        return start.isEmpty ? "第\(lesson.startPeriod)节" : start
    }
}

// Widget 协议要求无参 init()，所以今日 / 明日各是一个类型，配置共用一份。
private func courseWidgetConfiguration(tomorrow: Bool) -> some WidgetConfiguration {
    StaticConfiguration(kind: tomorrow ? "TomorrowCourses" : "TodayCourses", provider: CourseProvider()) {
        CourseWidgetView(entry: $0, tomorrow: tomorrow)
    }
    .configurationDisplayName(Text(tomorrow ? "明日课程" : "今日课程"))
    .description(Text("按真实日期和单双周显示自己的课程，点按打开徐小助。"))
    .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
}

private struct TodayCourseWidget: Widget {
    var body: some WidgetConfiguration { courseWidgetConfiguration(tomorrow: false) }
}

private struct TomorrowCourseWidget: Widget {
    var body: some WidgetConfiguration { courseWidgetConfiguration(tomorrow: true) }
}

@main
struct CourseWidgets: WidgetBundle {
    var body: some Widget {
        TodayCourseWidget()
        TomorrowCourseWidget()
    }
}

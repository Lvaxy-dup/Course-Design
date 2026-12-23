import SwiftUI
import SharedCore

/// 正在编辑的课程。`isNew` 决定标题是「新增课程」还是「编辑课程」、以及显不显示删除按钮。
struct EditingCourse: Identifiable {
    let course: Course
    let isNew: Bool
    /// 从课表第几周点进来的（详情里显示「只改这一周」）；从课程列表 / 新建进来是 nil
    var week: Int? = nil
    var id: String { course.id }
}

/// 编辑 / 新增课程。字段和安卓的 `CourseEditSheet` 一一对应：
/// 课程名、教师、教室、星期（七个等宽小块）、节次（开始/结束）、周次、颜色（自动 + 六支）。
///
/// 保存时走 core 的 `Course.withEdits(...)`——周次文本在那里解析成周次集合，
/// 并且会把「结束节次早于开始」纠正过来（和安卓同一套规则）。
struct CourseEditSheet: View {
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    let initial: Course
    let semester: Semester
    /// nil = 新增（不显示删除按钮），和安卓一致
    let onDelete: ((Course) -> Void)?
    let onSave: (Course, Bool) -> Void
    /// 从课表某一周点进来时是第几周；nil 时不显示「只改这一周」
    var week: Int? = nil
    /// 这一周的调课 / 停课（CourseAdjustment.kt）
    var adjustment: CourseAdjustment? = nil
    var onCancelWeek: (() -> Void)? = nil
    var onRestoreWeek: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss

    @State private var name = ""
    @State private var teacher = ""
    @State private var location = ""
    @State private var weekday: Int = 1
    @State private var startPeriod: Int = 1
    @State private var endPeriod: Int = 1
    @State private var weeksText = ""
    @State private var colorIndex: Int = -1
    @State private var reminderMinutes: Int = -1
    @State private var reminderNote = ""
    @State private var applyReminderToAll = false

    private static let weekdayShort = ["一", "二", "三", "四", "五", "六", "日"]

    private var maxPeriod: Int { max(Int(semester.maxPeriod), 1) }

    var body: some View {
        NavigationStack {
            Form {
                // 只读摘要：课程名/教师/教室/周次缺失时也一定有内容，避免点开像空白页。
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(CourseDisplay.shared.title(course: draft))
                            .font(.headline)
                        Text(CourseDisplay.shared.whenLabel(course: draft) + " · "
                            + CourseDisplay.shared.weeks(course: draft))
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                        Text("教师：" + CourseDisplay.shared.value(text: teacher)
                            + " · 教室：" + CourseDisplay.shared.value(text: location))
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                    }
                    .accessibilityIdentifier("courseSummary")
                }

                if let week, onDelete != nil {
                    weekOnlySection(week: week)
                }

                Section {
                    TextField("课程名", text: $name)
                        .accessibilityIdentifier("courseName")
                }
                Section {
                    TextField("教师", text: $teacher)
                    TextField("教室", text: $location)
                }
                Section("星期") {
                    weekdayRow
                }
                Section("节次") {
                    periodRow(
                        label: "开始",
                        value: startPeriod,
                        canDecrease: startPeriod > 1,
                        canIncrease: startPeriod < maxPeriod,
                        identifier: "startPeriod"
                    ) { newValue in
                        startPeriod = newValue
                        if endPeriod < newValue { endPeriod = newValue }
                    }
                    periodRow(
                        label: "结束",
                        value: endPeriod,
                        canDecrease: endPeriod > startPeriod,
                        canIncrease: endPeriod < maxPeriod,
                        identifier: "endPeriod"
                    ) { newValue in
                        endPeriod = newValue
                    }
                }
                Section("周次") {
                    TextField("如 1-16周、1-16周(单)、1-3周,6-9周", text: $weeksText)
                        .accessibilityIdentifier("weeksText")
                    Text("留空表示每周都上")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
                Section("提醒") {
                    Picker("这门课", selection: $reminderMinutes) {
                        Text("跟随设置").tag(-1)
                        Text("关闭").tag(0)
                        Text("提前 5 分钟").tag(5)
                        Text("提前 10 分钟").tag(10)
                        Text("提前 15 分钟").tag(15)
                        Text("提前 30 分钟").tag(30)
                        Text("提前 60 分钟").tag(60)
                    }
                    .pickerStyle(.menu)
                    .accessibilityIdentifier("courseReminder")
                    if reminderMinutes != 0 {
                        TextField("提醒里加一句要带的东西", text: $reminderNote)
                            .accessibilityIdentifier("courseReminderNote")
                        Text("例如：带实验报告、计算器")
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                    }
                    Toggle("同一门课程全部应用", isOn: $applyReminderToAll)
                        .accessibilityIdentifier("courseReminderApplyAll")
                    Text("周一、周二…所有同名课程的提醒设置一起改")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
                Section("颜色") {
                    colorRow
                }
                if let onDelete {
                    Section {
                        Button("删除", role: .destructive) {
                            onDelete(draft)
                            dismiss()
                        }
                        .accessibilityIdentifier("deleteCourse")
                    }
                }
            }
            .navigationTitle(
                onDelete == nil
                    ? "新增课程"
                    : (name.trimmingCharacters(in: .whitespaces).isEmpty ? "未命名课程" : "编辑课程")
            )
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(draft, applyReminderToAll)
                        dismiss()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                    .accessibilityIdentifier("saveCourse")
                }
            }
            .onAppear(perform: load)
        }
    }

    // MARK: - 片段

    /// 「只改这一周」（安卓 WeekOnlyCard）：调过课显示原时间和「恢复原时间」，停课显示「恢复上课」；
    /// 照常上课时给「第 N 周停课」，并提示长按拖动可以调时间。
    private func weekOnlySection(week: Int) -> some View {
        let title: String
        let detail: String
        if let adjustment {
            if adjustment.cancelled {
                title = "第 \(week) 周停课"
                detail = CourseDisplay.shared.whenLabel(course: initial) + " 这周不上，也不提醒。只改这一周，自动同步不会覆盖。"
            } else {
                title = "第 \(week) 周临时调课"
                detail = "原来 " + CourseAdjustmentText.shared.origin(source: initial) + "，这周改到 " +
                    CourseAdjustmentText.shared.target(source: initial, adjustment: adjustment) + "。只改这一周，自动同步不会覆盖。"
            }
        } else {
            title = "第 \(week) 周"
            detail = "老师临时调课？在课表上长按这节课，拖到新位置就行，只改这一周。"
        }
        return Section {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(detail).font(.caption).foregroundStyle(Color.ctSecondary)
            }
            if let adjustment, let onRestoreWeek {
                Button(adjustment.cancelled ? "恢复上课" : "恢复原时间") {
                    onRestoreWeek()
                    dismiss()
                }
                .accessibilityIdentifier("weekRestore")
            } else if adjustment == nil, let onCancelWeek {
                Button("第 \(week) 周停课") {
                    onCancelWeek()
                    dismiss()
                }
                .accessibilityIdentifier("weekCancel")
            }
        } footer: {
            Text("下面改的是每周的课")
        }
    }

    /// 七个等宽小块正好占一行（安卓那边特意不用 FilterChip，否则「日」会被挤到第二行）
    private var weekdayRow: some View {
        HStack(spacing: 4) {
            ForEach(1...7, id: \.self) { day in
                let selected = weekday == day
                Button {
                    weekday = day
                } label: {
                    Text(Self.weekdayShort[day - 1])
                        .font(.subheadline.weight(selected ? .semibold : .regular))
                        .frame(maxWidth: .infinity)
                        .frame(height: 40)
                        .foregroundStyle(selected ? Color.white : Color.primary)
                        .background(
                            RoundedRectangle(cornerRadius: 10)
                                .fill(selected ? accent : CT.face(scheme))
                        )
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("weekday-\(day)")
            }
        }
        .padding(.vertical, 2)
    }

    private func periodRow(
        label: String,
        value: Int,
        canDecrease: Bool,
        canIncrease: Bool,
        identifier: String,
        onChange: @escaping (Int) -> Void
    ) -> some View {
        HStack {
            Text(label)
                .foregroundStyle(Color.ctSecondary)
            Spacer(minLength: 8)
            Button {
                onChange(max(value - 1, 1))
            } label: {
                Image(systemName: "minus").frame(width: 34, height: 30)
            }
            .buttonStyle(.plain)
            .disabled(!canDecrease)
            .foregroundStyle(canDecrease ? accent : Color.secondary.opacity(0.4))

            Text("第 \(value) 节")
                .frame(minWidth: 74)
                .accessibilityIdentifier(identifier)

            Button {
                onChange(min(value + 1, maxPeriod))
            } label: {
                Image(systemName: "plus").frame(width: 34, height: 30)
            }
            .buttonStyle(.plain)
            .disabled(!canIncrease)
            .foregroundStyle(canIncrease ? accent : Color.secondary.opacity(0.4))
        }
    }

    /// 自动（-1）+ 前六支配色。颜色来自 :core，和安卓同一套。
    private var colorRow: some View {
        HStack(spacing: 8) {
            swatch(index: -1)
            ForEach(0..<Int(CoursePalettesKt.paletteCount > 6 ? 6 : CoursePalettesKt.paletteCount), id: \.self) { index in
                swatch(index: index)
            }
        }
        .padding(.vertical, 2)
    }

    private func swatch(index: Int) -> some View {
        let colors = CoursePalettesKt.courseColorsFor(
            courseName: draft.name,
            colorIndex: Int32(index),
            dark: false,
            saturationBoost: sharedStore.current.settings.courseSaturation
        )
        let selected = colorIndex == index
        return Button {
            colorIndex = index
        } label: {
            Group {
                if index < 0 {
                    Text("自动").font(.caption2.weight(.semibold))
                } else {
                    Color.clear
                }
            }
            .frame(width: 34, height: 34)
            .background(
                Circle().fill(
                    index < 0
                        ? accent
                        : Color(argb: colors.container)
                )
            )
            .foregroundStyle(index < 0 ? Color.white : Color(argb: colors.content))
            .overlay(
                Circle().strokeBorder(
                    selected ? Color.primary : Color.clear,
                    lineWidth: 2
                )
            )
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(index < 0 ? "color-auto" : "color-\(index)")
    }

    // MARK: - 状态

    private func load() {
        name = initial.name
        teacher = initial.teacher
        location = initial.location
        weekday = Int(initial.weekday)
        startPeriod = Int(initial.startPeriod)
        endPeriod = Int(initial.endPeriod)
        weeksText = initial.weeks.isEmpty
            ? ""
            : (initial.weeksText.isEmpty ? Course.companion.formatWeeks(weeks: initial.weeks) : initial.weeksText)
        colorIndex = Int(initial.colorIndex)
        reminderMinutes = Int(initial.reminderMinutes)
        reminderNote = initial.reminderNote
    }

    private var draft: Course {
        initial.withEdits(
            name: name,
            teacher: teacher,
            location: location,
            weekday: Int32(weekday),
            startPeriod: Int32(startPeriod),
            endPeriod: Int32(endPeriod),
            weeksText: weeksText,
            colorIndex: Int32(colorIndex),
            reminderMinutes: Int32(reminderMinutes),
            reminderNote: reminderNote
        )
    }
}

extension Color {
    /// core 里的配色是 ARGB 的 Int64（0xAARRGGBB），这里转成 SwiftUI 的 Color。
    init(argb: Int64) {
        let value = UInt32(truncatingIfNeeded: argb)
        self.init(
            .sRGB,
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255,
            opacity: Double((value >> 24) & 0xFF) / 255
        )
    }
}

import SwiftUI
import PhotosUI
import UIKit
import SharedCore

/// 设置页。
///
/// 字段和取值范围**照安卓那份来**（`app/.../ui/settings/SettingsScreen.kt`），
/// 免得两个平台的设置项、步进范围对不上。改设置都走 `TimetableStore` 上那套
/// 「一处改一个字段」的窄接口（见 core 里那些 setXxx 的注释）。
struct SettingsView: View {
    var onAppServices: () -> Void = {}
    @ObservedObject private var management = AppManagementCenter.shared
    private let store = sharedStore
    @ObservedObject private var watcher = StoreWatcher.shared
    @ObservedObject private var reminders = ReminderScheduler.shared
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme

    @State private var showGenerator = false
    @State private var photoItem: PhotosPickerItem?
    @State private var imageRequest = UUID()
    @State private var showStartDate = false
    @State private var editingPeriod: EditingPeriod?
    @State private var showClearConfirm = false
    @State private var showPersonalization = false

    var body: some View {
        let data = store.current
        Group {
            if showPersonalization {
                ScrollView {
                    PullableScrollMark()
                    VStack(alignment: .leading, spacing: 20) {
                        Button {
                            showPersonalization = false
                        } label: {
                            Label("返回设置", systemImage: "chevron.left")
                        }
                        .accessibilityIdentifier("backToSettings")
                        Text("个性化").font(.system(.title, design: .serif))
                        appearanceSection(data.settings)
                        courseColorSection(data.settings)
                    }
                    .padding(16)
                    .padding(.bottom, tabClearance)
                }
            } else {
                ScrollView {
                    PullableScrollMark()
                    VStack(alignment: .leading, spacing: 20) {
                        PageHeading(title: "设置", subtitle: "学期、个性化、提醒与数据。", kicker: "SETTINGS")
                        semesterSection(data.semester)
                        reminderSection(data.settings)
                        autoSyncSection(data.settings)
                        scheduleSection(data.semester)
                        personalizationEntry
                        widgetSection
                        dangerSection
                        onboardingReplay
                        aboutSection
                        developerSection
                    }
                    .padding(.horizontal, CT.pagePadding)
                    .padding(.vertical, 16)
                    .padding(.bottom, tabClearance)
                }
            }
        }
        .sheet(isPresented: $showGenerator) {
            // 初始参数由 core 决定（没生成过就从现有作息反推，和安卓一致）
            ScheduleGeneratorSheet(template: store.initialScheduleTemplate()) { template in
                store.setScheduleTemplate(template: template)
                store.setSemesterPeriods(periods: template.buildPeriods())
                bump()
            }
        }
        .sheet(isPresented: $showStartDate) {
            StartDateSheet(isoDate: store.current.semester.startDate) { iso in
                store.setSemesterStartDate(isoDate: iso)
                bump()
            }
        }
        .sheet(item: $editingPeriod) { item in
            PeriodTimeSheet(period: item.period) { start, end in
                store.setPeriodTime(period: item.period.period, start: start, end: end)
                bump()
            }
        }
        .alert("清空全部课程？", isPresented: $showClearConfirm) {
            Button("清空", role: .destructive) {
                store.clearCourses()
                bump()
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("这会删掉课表里的所有课程，且不能撤销。")
        }
    }

    private func bump() { watcher.revision += 1 }

    private var widgetSection: some View {
        SettingsSection("桌面小组件") {
            Text("长按手机桌面，选择添加小组件，搜索「徐小助」，可添加今日课程或明日课程，支持小、中、大尺寸。导入或修改自己的课表后会请求刷新，实际更新时间由系统决定。")
                .font(.footnote).foregroundStyle(Color.ctSecondary)
                .padding(12)
        }
    }

    // MARK: - 学期

    private func semesterSection(_ semester: Semester) -> some View {
        SettingsSection("学期") {
            SettingsTextField(label: "学期名称", value: semester.name, placeholder: "本学期") {
                store.setSemesterName(name: $0)
                bump()
            }
            SettingsDivider()
            SettingsButtonRow(
                title: "开学第一周周一",
                subtitle: semester.startDate.isEmpty ? "未设置" : semester.startDate,
                identifier: "startDate"
            ) {
                showStartDate = true
            }
            SettingsDivider()
            SettingsStepperRow(
                title: "总周数",
                value: "\(semester.totalWeeks) 周",
                canDecrease: semester.totalWeeks > Int(TimetableStore.companion.MIN_TOTAL_WEEKS),
                canIncrease: semester.totalWeeks < Int(TimetableStore.companion.MAX_TOTAL_WEEKS),
                identifier: "totalWeeks",
                onDecrease: { store.setSemesterTotalWeeks(weeks: semester.totalWeeks - 1); bump() },
                onIncrease: { store.setSemesterTotalWeeks(weeks: semester.totalWeeks + 1); bump() }
            )
            SettingsDivider()
            SettingsToggleRow(
                title: "显示周末",
                subtitle: "关掉后课表只显示周一到周五",
                isOn: semester.showWeekend
            ) { store.setShowWeekend(show: $0); bump() }
            SettingsDivider()
            SettingsToggleRow(
                title: "显示晚课",
                subtitle: eveningSubtitle(semester),
                isOn: semester.showEvening
            ) { store.setShowEvening(show: $0); bump() }
        }
    }

    private func eveningSubtitle(_ semester: Semester) -> String {
        guard let first = semester.firstEveningPeriod else {
            return "当前作息里没有 18:00 之后开始的节次"
        }
        return "第 \(first.intValue) 节起算晚课"
    }

    // MARK: - 上课提醒

    private func reminderSection(_ settings: AppSettings) -> some View {
        let current = Int(settings.reminderMinutes)
        return SettingsSection("上课提醒") {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    Text("上课前提醒")
                    Spacer(minLength: 8)
                    Button {
                        store.setReminderMinutes(minutes: Int32(max(current - 5, 0)))
                        bump()
                    } label: {
                        Image(systemName: "minus").frame(width: 34, height: 30)
                    }
                    .buttonStyle(.plain)
                    .disabled(current <= 0)
                    .accessibilityIdentifier("reminderDecrease")
                    Text(current <= 0 ? "关闭" : "\(current) 分钟")
                        .foregroundStyle(accent)
                        .frame(minWidth: 64)
                        .accessibilityIdentifier("reminderValue")
                    Button {
                        store.setReminderMinutes(minutes: Int32(min(current + 5, 120)))
                        bump()
                    } label: {
                        Image(systemName: "plus").frame(width: 34, height: 30)
                    }
                    .buttonStyle(.plain)
                    .disabled(current >= 120)
                    .accessibilityIdentifier("reminderIncrease")
                }
                Text("0 = 关闭；5 分钟一档，默认 30 分钟")
                    .font(.caption2)
                    .foregroundStyle(Color.ctTertiary)
                Toggle("连续课程不提醒", isOn: Binding(
                    get: { settings.skipBackToBackReminders },
                    set: { on in
                        store.setSkipBackToBackReminders(on: on)
                        bump()
                    }
                ))
                .accessibilityIdentifier("skipBackToBackReminders")
                Text("上一门课刚下、下一门紧接着上时（如 6-7 后接 8-10），不提醒下一门")
                    .font(.caption2)
                    .foregroundStyle(Color.ctTertiary)
                reminderStatusLine(current)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
        }
    }

    /// 提醒的真实状态。开了才显示——这里的条数是**回读系统**拿到的，不是我们计划的条数。
    @ViewBuilder
    private func reminderStatusLine(_ minutes: Int) -> some View {
        if minutes > 0 {
            switch reminders.status {
            case .notDetermined:
                statusText("首次开启会请求通知权限", systemImage: "bell", tint: .secondary)
            case .denied:
                HStack(spacing: 8) {
                    statusText("通知权限被拒绝，提醒发不出来", systemImage: "bell.slash", tint: Color(.systemRed))
                    Button("去开启") { reminders.openSystemSettings() }
                        .font(.caption)
                        .accessibilityIdentifier("openNotificationSettings")
                }
            case .scheduled(let count):
                statusText("已安排 \(count) 条提醒", systemImage: "bell.badge", tint: Color(.systemGreen))
                    .accessibilityIdentifier("reminderCount")
            case .off:
                EmptyView()
            }
        }
    }

    private func statusText(_ text: String, systemImage: String, tint: Color) -> some View {
        HStack(spacing: 5) {
            Image(systemName: systemImage)
            Text(text)
        }
        .font(.caption)
        .foregroundStyle(tint)
    }

    // MARK: - 作息时间

    // MARK: - 教务同步

    /// 「登录一次之后课表自动同步」的开关 + 上次成功时间（和安卓设置页一致）。
    private func autoSyncSection(_ settings: AppSettings) -> some View {
        let last = JwCacheStoreKt.epochMillisLabel(epochMs: settings.jwLastAutoSyncAt)
        return SettingsSection("教务同步") {
            if let paused = management.maintenance("jw_sync") {
                // 后台暂停了自动登录教务：开关还在，只是暂时不跑（和安卓一致）
                Text("自动同步暂停中：" + paused)
                    .font(.caption)
                    .foregroundStyle(CT.danger)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12)
                    .padding(.top, 12)
            }
            SettingsToggleRow(
                title: "自动同步课表",
                subtitle: "勾过「记住账号密码」并成功导入过一次后，打开 App 自动同步；超过 6 小时或跨天才跑一次",
                isOn: settings.jwAutoSync,
                onChange: { store.setJwAutoSync(on: $0); bump() }
            )
            SettingsDivider()
            HStack {
                Text("上次自动同步")
                Spacer(minLength: 8)
                Text(last.isEmpty ? "还没有自动同步过" : last)
                    .foregroundStyle(Color.ctSecondary)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .accessibilityIdentifier("autoSyncLast")
            SettingsDivider()
            SettingsToggleRow(
                title: "成绩/考试更新通知",
                subtitle: "每天早上 6:30 后由系统择机查一次（iOS 不保证准点，打开 App 时也会补查），" +
                    "新出考试安排或成绩时发一条不响铃的通知；同样需要勾选「记住账号密码」",
                isOn: settings.jwAcademicNotify,
                onChange: { on in
                    store.setJwAcademicNotify(on: on)
                    bump()
                    if on { AcademicWatchCenter.shared.requestPermissionIfNeeded() }
                    AcademicWatchCenter.shared.reschedule()
                }
            )
            SettingsDivider()
            VStack(alignment: .leading, spacing: 2) {
                Text("失败不自动重试")
                Text("教务登录失败会锁账号，所以自动同步、成绩检查失败后都不会马上重试")
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
        }
    }

    private func scheduleSection(_ semester: Semester) -> some View {
        let periods = semester.validPeriods
        let range = periods.isEmpty
            ? "还没有作息"
            : "\(periods.first?.start ?? "") - \(periods.last?.end ?? "")"
        return SettingsSection("作息时间") {
            SettingsButtonRow(
                title: "快速生成作息时间",
                subtitle: "当前共 \(periods.count) 节（\(range)），点开按参数自动排",
                systemImage: "pencil",
                identifier: "openGenerator"
            ) {
                showGenerator = true
            }
            ForEach(periods, id: \.period) { period in
                SettingsDivider()
                SettingsButtonRow(
                    title: "第 \(period.period) 节",
                    subtitle: "\(period.start) - \(period.end)",
                    identifier: "period-\(period.period)"
                ) {
                    editingPeriod = EditingPeriod(period: period)
                }
            }
        }
    }

    // MARK: - 外观

    private func appearanceSection(_ settings: AppSettings) -> some View {
        SettingsSection("外观") {
            SettingsTextField(
                label: "顶栏问候语",
                value: settings.greeting,
                placeholder: "你好"
            ) {
                store.setGreeting(text: $0)
                bump()
            }
            SettingsDivider()
            SettingsSizeRow(
                title: "每格高度",
                identifier: "rowHeight",
                isAuto: settings.gridRowHeight == 0,
                autoLabel: "自动撑满一屏",
                hint: settings.gridRowHeight == 0
                    ? "按当前显示的节数排满"
                    : "手动指定高度，超出一屏就上下滚动",
                value: Int(settings.gridRowHeight),
                range: 44...160,
                manualDefault: 72
            ) { value in
                store.setGridSize(rowHeightDp: Int32(value), columnWidthDp: settings.gridColumnWidth)
                bump()
            }
            SettingsDivider()
            SettingsSizeRow(
                title: "每格宽度",
                identifier: "columnWidth",
                isAuto: settings.gridColumnWidth == 0,
                autoLabel: "自动等分屏幕宽度",
                hint: settings.gridColumnWidth == 0 ? "一周七天平分屏幕宽度" : "手动指定列宽，放不下时左右滑动",
                value: Int(settings.gridColumnWidth),
                range: 40...120,
                manualDefault: 56
            ) { value in
                store.setGridSize(rowHeightDp: settings.gridRowHeight, columnWidthDp: Int32(value))
                bump()
            }
            SettingsDivider()
            HStack {
                Text("深浅色")
                Spacer(minLength: 8)
                Picker("深浅色", selection: themeModeBinding(settings)) {
                    Text("跟随系统").tag(ThemeMode.system)
                    Text("浅色").tag(ThemeMode.light)
                    Text("深色").tag(ThemeMode.dark)
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 220)
                .accessibilityIdentifier("themeMode")
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            SettingsDivider()
            backgroundRow(settings)
            SettingsDivider()
            dynamicColorRow(settings)
        }
    }

    /// 设置主页里通往「个性化」二级页的入口。
    private var personalizationEntry: some View {
        SettingsSection("个性化") {
            SettingsButtonRow(
                title: "外观与个性化",
                subtitle: "深浅色、问候语、课表背景、格子大小、课程色饱和度",
                systemImage: "paintbrush",
                identifier: "openPersonalization"
            ) {
                showPersonalization = true
            }
        }
    }

    /// 课程色饱和度：0 = 设计稿原色。配色表在 :core，两端共用。
    private func courseColorSection(_ settings: AppSettings) -> some View {
        SettingsSection("课程颜色") {
            VStack(alignment: .leading, spacing: 8) {
                BufferedSetting(value: settings.courseSaturation, commit: { value in
                    store.setCourseSaturation(boost: value)
                    bump()
                }) { value, flush in
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("颜色饱和度")
                            Spacer(minLength: 8)
                            Text(String(value.wrappedValue))
                                .foregroundStyle(Color.ctSecondary)
                                .accessibilityIdentifier("saturationValue")
                        }
                        Slider(value: value.sliderDouble,
                               in: Double(ModelKt.COURSE_SATURATION_MIN)...Double(ModelKt.COURSE_SATURATION_MAX),
                               step: 2, onEditingChanged: { if !$0 { flush() } })
                            .accessibilityIdentifier("courseSaturation")
                    }
                }
                Text("0 = 设计稿原色，越大色块越鲜艳（两端共用同一张配色表）")
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
            }
            .padding(12)
        }
    }

    /// 「动态取色」：和安卓同一个开关，但 iOS 没有 Material You 那套完整配色，
    /// 所以只有「设了背景图」这一条路——没设图时开关是灰的。
    private func dynamicColorRow(_ settings: AppSettings) -> some View {
        let hasBackground = !settings.backgroundImage.isEmpty
        return HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("动态取色")
                Text(hasBackground ? "从课表背景图里取主题色" : "先设一张背景图才能取色")
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
            }
            Spacer(minLength: 8)
            Toggle("", isOn: Binding(
                get: { settings.dynamicColor },
                set: { store.setDynamicColor(on: $0); bump() }
            ))
            .labelsHidden()
            .disabled(!hasBackground)
            .accessibilityIdentifier("dynamicColor")
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
    }

    /// 背景图 + 模糊程度。图片会被**复制进 App 自己的 Documents**（每次使用唯一文件名）——
    /// 和安卓一样：只存相册引用的话，授权一失效或者换了图界面上还是旧的。
    private func backgroundRow(_ settings: AppSettings) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("背景图片")
                    Text(settings.backgroundImage.isEmpty
                         ? "选一张图片铺在课表下面"
                         : "已设置，铺在课表下面")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
                Spacer(minLength: 8)
                PhotosPicker(selection: $photoItem, matching: .images) {
                    Text(settings.backgroundImage.isEmpty ? "选择" : "更换")
                }
                .accessibilityIdentifier("pickBackground")
                if !settings.backgroundImage.isEmpty {
                    Button("清除") { clearBackground() }
                        .accessibilityIdentifier("clearBackground")
                }
            }
            if !settings.backgroundImage.isEmpty {
                BufferedSetting(value: settings.backgroundBlur, commit: { value in
                    store.setBackgroundBlur(dp: value)
                    bump()
                }) { value, flush in
                    HStack(spacing: 8) {
                        Text("模糊程度").font(.caption)
                        Slider(value: value.sliderDouble,
                               in: 0...Double(TimetableStore.companion.MAX_BACKGROUND_BLUR_DP),
                               step: 1, onEditingChanged: { if !$0 { flush() } })
                            .accessibilityIdentifier("blurSlider")
                        Text("\(value.wrappedValue)").font(.caption.monospacedDigit())
                            .frame(width: 22, alignment: .trailing)
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .onChange(of: photoItem) { _, item in
            guard let item else { return }
            let request = UUID()
            imageRequest = request
            Task {
                guard let data = try? await item.loadTransferable(type: Data.self),
                      request == imageRequest else { return }
                await applyBackground(data, request: request)
            }
        }
    }

    private var documentsDirectory: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    private func applyBackground(_ data: Data, request: UUID) async {
        let name = "timetable_background_\(request.uuidString).jpg"
        let url = documentsDirectory.appendingPathComponent(name)
        let written = await Task.detached(priority: .utility) {
            do {
                try data.write(to: url, options: .atomic)
                return true
            } catch { return false }
        }.value
        guard written else { return }
        guard request == imageRequest else { removeBackgroundFile(name); return }
        let previous = store.current.settings.backgroundImage
        removeBackgroundFile(previous)
        store.setBackgroundImage(fileName: name)
        bump()
    }

    private func clearBackground() {
        imageRequest = UUID()
        photoItem = nil
        removeBackgroundFile(store.current.settings.backgroundImage)
        store.setBackgroundImage(fileName: "")
        bump()
    }

    private func removeBackgroundFile(_ name: String) {
        guard !name.isEmpty else { return }
        try? FileManager.default.removeItem(at: documentsDirectory.appendingPathComponent(name))
    }

    private func themeModeBinding(_ settings: AppSettings) -> Binding<ThemeMode> {
        Binding(
            get: { settings.themeMode },
            set: { store.setThemeMode(mode: $0); bump() }
        )
    }

    // MARK: - 关于徐小助

    /// 和安卓一样放在开发者团队上面；没接更新服务的包只显示版本号，不给一个点进去是空页面的入口。
    private var aboutSection: some View {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        return SettingsSection("关于徐小助") {
            if AppManagementCenter.shared.configured {
                SettingsButtonRow(title: "消息中心", subtitle: "当前版本 " + version,
                                  systemImage: "bell", identifier: "app-services", action: onAppServices)
            } else {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("当前版本")
                        Text("徐小助 " + version).font(.caption).foregroundStyle(Color.ctSecondary)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 12)
            }
        }
    }

    // MARK: - 开发者团队

    private var developerSection: some View {
        SettingsSection("开发者团队") {
            developerRow("1nbuhuiwan")
            SettingsDivider()
            developerRow("Lvaxy")
        }
    }

    private func developerRow(_ name: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: "person.crop.circle")
                .foregroundStyle(accent.ctAsTextAccent)
            VStack(alignment: .leading, spacing: 2) {
                Text(name).foregroundStyle(.primary)
                Text("开发者").font(.caption).foregroundStyle(Color.ctSecondary)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 12)
        .accessibilityIdentifier("developer-" + name)
    }

    // MARK: - 危险操作

    private var dangerSection: some View {
        Button {
            showClearConfirm = true
        } label: {
            HStack {
                Image(systemName: "trash")
                Text("清空全部课程")
                Spacer()
            }
            .foregroundStyle(Color(.systemRed))
            .padding(.horizontal, 12)
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentCard()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("clearCourses")
    }

    /// 和安卓「其他 → 再看一遍新手引导」一致：引导盖在整个 App 上，看完回到这里。
    private var onboardingReplay: some View {
        Button {
            store.setOnboardingDone(done: false)
            watcher.revision += 1
        } label: {
            HStack {
                Image(systemName: "sparkles")
                Text(OnboardingCopy.shared.REPLAY)
                Spacer()
            }
            .foregroundStyle(accent.ctAsTextAccent)
            .padding(.horizontal, 12)
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentCard()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("replayOnboarding")
    }
}

// MARK: - 小零件

private struct EditingPeriod: Identifiable {
    let period: PeriodTime
    var id: Int32 { period.period }
}

private struct SettingsSection<Content: View>: View {
    @Environment(\.themeAccent) private var accent
    let title: String
    @ViewBuilder var content: Content

    init(_ title: String, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(accent.ctAsTextAccent)
            VStack(spacing: 0) { content }
                .contentCard()
        }
    }
}

private struct SettingsDivider: View {
    var body: some View {
        Divider().padding(.leading, 12)
    }
}

private extension Binding where Value == Int32 {
    var sliderDouble: Binding<Double> {
        Binding<Double>(get: { Double(wrappedValue) }, set: { wrappedValue = Int32($0.rounded()) })
    }
}

/// 拖动和打字只更新本行。停顿、松手、离开或退到后台时提交最后的值。
private struct BufferedSetting<Value: Equatable, Content: View>: View {
    let value: Value
    let commit: (Value) -> Void
    let content: (Binding<Value>, @escaping () -> Void) -> Content
    @State private var draft: Value?
    @Environment(\.scenePhase) private var phase

    var body: some View {
        content(Binding(get: { draft ?? value }, set: { draft = $0 }), flush)
            .task(id: draft) {
                guard let pending = draft else { return }
                do { try await Task.sleep(nanoseconds: 350_000_000) } catch { return }
                if !Task.isCancelled, pending == draft { flush() }
            }
            .onChange(of: phase) { _, next in if next != .active { flush() } }
            .onDisappear { flush() }
    }

    private func flush() {
        guard let pending = draft else { return }
        draft = nil
        if pending != value { commit(pending) }
    }
}

private struct SettingsTextField: View {
    let label: String
    let value: String
    let placeholder: String
    let onCommit: (String) -> Void

    var body: some View {
        HStack {
            Text(label)
            Spacer(minLength: 8)
            BufferedSetting(value: value, commit: onCommit) { text, flush in
                TextField(placeholder, text: text)
                    .multilineTextAlignment(.trailing)
                    .foregroundStyle(Color.ctSecondary)
                    .onSubmit { flush() }
                    .frame(maxWidth: 200)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
    }
}

private struct SettingsButtonRow: View {
    @Environment(\.themeAccent) private var accent
    let title: String
    var subtitle: String? = nil
    var systemImage: String? = nil
    var identifier: String? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                if let systemImage {
                    Image(systemName: systemImage).foregroundStyle(accent.ctAsTextAccent)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).foregroundStyle(.primary)
                    if let subtitle {
                        Text(subtitle).font(.caption).foregroundStyle(Color.ctSecondary)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(Color.ctTertiary)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(identifier ?? title)
    }
}

private struct SettingsToggleRow: View {
    let title: String
    var subtitle: String? = nil
    let isOn: Bool
    let onChange: (Bool) -> Void

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let subtitle {
                    Text(subtitle).font(.caption).foregroundStyle(Color.ctSecondary)
                }
            }
            Spacer(minLength: 8)
            Toggle("", isOn: Binding(get: { isOn }, set: onChange))
                .labelsHidden()
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
    }
}

private struct SettingsStepperRow: View {
    let title: String
    let value: String
    let canDecrease: Bool
    let canIncrease: Bool
    var identifier: String? = nil
    let onDecrease: () -> Void
    let onIncrease: () -> Void

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(value).font(.caption).foregroundStyle(Color.ctSecondary)
            }
            Spacer(minLength: 8)
            StepperButton(
                systemImage: "minus",
                enabled: canDecrease,
                identifier: identifier.map { "\($0)-minus" },
                action: onDecrease
            )
            StepperButton(
                systemImage: "plus",
                enabled: canIncrease,
                identifier: identifier.map { "\($0)-plus" },
                action: onIncrease
            )
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }
}

/// 格子长宽：0 = 自动，按 − / + 在自动与手动之间来回切（和安卓一个行为）。
private struct SettingsSizeRow: View {
    let title: String
    var identifier: String? = nil
    let isAuto: Bool
    let autoLabel: String
    let hint: String
    let value: Int
    let range: ClosedRange<Int>
    let manualDefault: Int
    let onChange: (Int) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                    Text(isAuto ? autoLabel : "\(value) pt").font(.caption).foregroundStyle(Color.ctSecondary)
                }
                Spacer(minLength: 8)
                StepperButton(
                    systemImage: "minus",
                    enabled: !isAuto,
                    identifier: identifier.map { "\($0)-minus" }
                ) {
                    let next = value - 4
                    onChange(next < range.lowerBound ? 0 : next)
                }
                StepperButton(
                    systemImage: "plus",
                    enabled: isAuto || value < range.upperBound,
                    identifier: identifier.map { "\($0)-plus" }
                ) {
                    if isAuto {
                        onChange(manualDefault)
                    } else {
                        onChange(min(value + 4, range.upperBound))
                    }
                }
            }
            Text(hint).font(.caption2).foregroundStyle(Color.ctTertiary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }
}

private struct StepperButton: View {
    @Environment(\.themeAccent) private var accent
    let systemImage: String
    let enabled: Bool
    /// 无障碍标识。给「每格高度」这类**同类按钮不止一个**的地方用，
    /// 否则 UI 测试只能按 SF Symbol 名去找（一页里好几个 plus，找不准）。
    var identifier: String? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.body.weight(.semibold))
                .frame(width: 34, height: 30)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .foregroundStyle(enabled ? accent : Color.secondary.opacity(0.4))
        .disabled(!enabled)
        .accessibilityIdentifier(identifier ?? systemImage)
    }
}

// MARK: - 开学日期

private struct StartDateSheet: View {
    let isoDate: String
    let onPick: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var date: Date = Date()

    var body: some View {
        NavigationStack {
            VStack {
                DatePicker("开学第一周周一", selection: $date, displayedComponents: .date)
                    .datePickerStyle(.graphical)
                    .padding()
                Spacer()
            }
            .navigationTitle("开学第一周周一")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onPick(Self.formatter.string(from: date))
                        dismiss()
                    }
                    .accessibilityIdentifier("saveStartDate")
                }
            }
            .onAppear {
                if let parsed = Self.formatter.date(from: isoDate) { date = parsed }
            }
        }
    }

    private static let formatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.calendar = Calendar(identifier: .gregorian)
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()
}

// MARK: - 单节时间

private struct PeriodTimeSheet: View {
    let period: PeriodTime
    let onSave: (String, String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var start = Date()
    @State private var end = Date()

    var body: some View {
        NavigationStack {
            Form {
                Section("第 \(period.period) 节时间") {
                    DatePicker("上课", selection: $start, displayedComponents: .hourAndMinute)
                    DatePicker("下课", selection: $end, displayedComponents: .hourAndMinute)
                }
            }
            .navigationTitle("第 \(period.period) 节")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(Self.hhmm(start), Self.hhmm(end))
                        dismiss()
                    }
                    .accessibilityIdentifier("savePeriodTime")
                }
            }
            .onAppear {
                start = Self.time(period.start) ?? start
                end = Self.time(period.end) ?? end
            }
        }
    }

    private static func hhmm(_ date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "HH:mm"
        return f.string(from: date)
    }

    private static func time(_ text: String) -> Date? {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "HH:mm"
        return f.date(from: text)
    }
}

// MARK: - 快速生成作息时间

/// 参数和安卓 `ScheduleTemplateSheet` 一致；算表本身在 core 里（有 13 个单测盯着）。
private struct ScheduleGeneratorSheet: View {
    let template: ScheduleTemplate
    let onApply: (ScheduleTemplate) -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var periodMinutes: Int = 45
    @State private var shortBreak: Int = 10
    @State private var useLongBreak = true
    @State private var longBreakAfter = 2
    @State private var longBreakMinutes = 20
    @State private var morningStart = "08:00"
    @State private var morningCount = 4
    @State private var afternoonStart = "14:00"
    @State private var afternoonCount = 4
    @State private var hasEvening = false
    @State private var eveningStart = "19:00"
    @State private var eveningCount = 4

    var body: some View {
        NavigationStack {
            Form {
                Section("每节课") {
                    Stepper("上课时长　\(periodMinutes) 分钟", value: $periodMinutes, in: 20...120, step: 5)
                    Stepper("课间休息　\(shortBreak) 分钟", value: $shortBreak, in: 0...60, step: 5)
                }
                Section("大课间") {
                    Toggle("设置大课间", isOn: $useLongBreak)
                    if useLongBreak {
                        Stepper("放在第几节之后　\(longBreakAfter) 节后", value: $longBreakAfter, in: 1...8)
                        Stepper("大课间时长　\(longBreakMinutes) 分钟", value: $longBreakMinutes, in: 5...60, step: 5)
                    }
                }
                Section("上午") {
                    timeRow("第一节课开始", $morningStart)
                    Stepper("上午节数　\(morningCount) 节", value: $morningCount, in: 0...8)
                }
                Section("下午") {
                    timeRow("第一节课开始", $afternoonStart)
                    Stepper("下午节数　\(afternoonCount) 节", value: $afternoonCount, in: 0...8)
                }
                Section("晚上") {
                    Toggle("有晚课", isOn: $hasEvening)
                    if hasEvening {
                        timeRow("第一节课开始", $eveningStart)
                        Stepper("晚上节数　\(eveningCount) 节", value: $eveningCount, in: 1...8)
                    }
                }
                Section(previewTitle) {
                    ForEach(previewSections, id: \.title) { section in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(section.title).font(.caption.weight(.semibold))
                            ForEach(section.lines, id: \.self) { line in
                                Text(line).font(.caption).foregroundStyle(Color.ctSecondary)
                            }
                        }
                    }
                    ForEach(problems, id: \.self) { problem in
                        Text(problem).font(.caption).foregroundStyle(Color(.systemRed))
                    }
                }
            }
            .navigationTitle("快速生成作息时间")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("生成并应用") {
                        onApply(current)
                        dismiss()
                    }
                    .disabled(!problems.isEmpty)
                    .accessibilityIdentifier("applySchedule")
                }
            }
            .onAppear(perform: loadInitial)
        }
    }

    private func timeRow(_ label: String, _ value: Binding<String>) -> some View {
        DatePicker(
            label,
            selection: Binding(
                get: { Self.time(value.wrappedValue) ?? Date() },
                set: { value.wrappedValue = Self.hhmm($0) }
            ),
            displayedComponents: .hourAndMinute
        )
    }

    private func loadInitial() {
        periodMinutes = Int(template.periodMinutes)
        shortBreak = Int(template.shortBreakMinutes)
        useLongBreak = template.longBreakAfterPeriod > 0
        longBreakAfter = max(Int(template.longBreakAfterPeriod), 1)
        longBreakMinutes = Int(template.longBreakMinutes)
        morningStart = template.morningStart
        morningCount = Int(template.morningCount)
        afternoonStart = template.afternoonStart
        afternoonCount = Int(template.afternoonCount)
        hasEvening = template.eveningCount > 0
        eveningStart = template.eveningStart
        eveningCount = max(Int(template.eveningCount), 1)
    }

    /// 把界面上的参数拼成 core 的 ScheduleTemplate。
    /// Kotlin 的默认参数不会生成 Swift 重载，所以这里每个字段都得给。
    private var current: ScheduleTemplate {
        ScheduleTemplate(
            periodMinutes: Int32(periodMinutes),
            shortBreakMinutes: Int32(shortBreak),
            longBreakAfterPeriod: Int32(useLongBreak ? longBreakAfter : 0),
            longBreakMinutes: Int32(longBreakMinutes),
            morningStart: morningStart,
            morningCount: Int32(morningCount),
            afternoonStart: afternoonStart,
            afternoonCount: Int32(afternoonCount),
            eveningStart: eveningStart,
            eveningCount: Int32(hasEvening ? eveningCount : 0)
        )
    }

    private var problems: [String] { current.problems() }

    private var previewSections: [(title: String, lines: [String])] {
        current.buildSections().map { section in
            (
                section.title,
                section.periods.map { "第 \($0.period) 节　\($0.start) - \($0.end)" }
            )
        }
    }

    private var previewTitle: String {
        "生成结果（共 \(current.totalPeriods) 节）"
    }

    private static func hhmm(_ date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "HH:mm"
        return f.string(from: date)
    }

    private static func time(_ text: String) -> Date? {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "HH:mm"
        return f.date(from: text)
    }
}

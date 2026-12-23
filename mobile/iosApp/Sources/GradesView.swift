import SwiftUI
import SharedCore

/// 底栏「成绩」（iOS，对应安卓 `ui/profile/GradesScreen.kt`、`RankingPanel.kt`、`AcademicDesign.kt`）。
///
/// 三个页签：课程考试 / 总评排名 / 学业预警。课程考试的数据、学期缓存、「新」「有变」标记和倒计时
/// 全在 :core（JwDataSync / JwCacheStore / JwAcademicWatch / JwExamCountdown），这里只排版；
/// 排名与预警走 RankingCenter（ranking.example.invalid），和课程学期互不影响。

// MARK: - 读取所选学期

/// 换学期 / 刷新（安卓 JwBackgroundRunner.queryAcademic）：同一时刻只跑一个，
/// 不和「我的」刷新、课表自动同步、清晨检查抢同一个教务会话。
@MainActor
final class AcademicCenter: ObservableObject {
    static let shared = AcademicCenter()

    @Published private(set) var busy = false
    @Published private(set) var status = ""

    func query(_ term: JwAcademicTerm) {
        guard !busy, !JwProfileFetcher.shared.busy, !JwAutoSyncCenter.shared.running,
              !AcademicWatchCenter.shared.running else { return }
        let base = JwProtocolSession.shared.baseUrl
        guard !base.isEmpty else {
            ToastCenter.shared.show("先填教务系统地址")
            return
        }
        sharedJwCache.selectAcademicTerm(term: term)
        StoreWatcher.shared.revision += 1
        let saved = JwProtocolSession.shared.savedCredentials(for: base)
        busy = true
        status = "正在读取所选学期…"
        JwProtocolSession.shared.data.refreshAcademic(base: base, saved: saved, term: term, progress: { [weak self] label in
            DispatchQueue.main.async { self?.status = label }
        }) { [weak self] refresh, error in
            DispatchQueue.main.async {
                guard let self else { return }
                self.busy = false
                self.status = ""
                let message: String
                if let error {
                    message = recordJwFailure(error)
                } else if let refresh, !refresh.changes.isEmpty {
                    message = JwAcademicWatch.shared.title(changes: refresh.changes)
                } else if let refresh, !refresh.problems.isEmpty {
                    message = "部分数据未更新，已保留该学期缓存"
                } else {
                    message = term.label + "数据已更新"
                }
                StoreWatcher.shared.revision += 1
                ToastCenter.shared.show(message)
            }
        }
    }
}

/// 教务读取失败落进缓存：会话过期 / 学校拒绝密码分开记（页面据此露出登录入口，后台检查据此停手），
/// 其他失败记成错误。返回给用户看的一句话。
@MainActor
func recordJwFailure(_ error: Error) -> String {
    let text = jwErrorText(error)
    if let required = (error as NSError).userInfo["KotlinException"] as? JwLoginRequired {
        if required.rejected {
            sharedJwCache.setLoginRejected(message: text)
        } else {
            sharedJwCache.setSessionExpired(message: text)
        }
    } else {
        sharedJwCache.setError(message: text.isEmpty ? "教务请求失败，请检查网络" : text)
    }
    return text.isEmpty ? "教务请求失败" : text
}

// MARK: - 配色

/// 学业页配色：沿用全局纸面令牌，关键考试 / 排名用墨色信息卡（安卓 AcademicTheme 统一后的那一份）。
struct AcademicPalette {
    let scheme: ColorScheme
    /// 已按深浅色提亮过、可直接当文字用的强调色。
    let accent: Color
    var canvas: Color { CT.base(scheme) }
    var surface: Color { CT.contentSolid(scheme) }
    var soft: Color { CT.face(scheme) }
    var line: Color { CT.contentCardStroke(scheme) }
    var muted: Color { Color.ctSecondary }
    var teal: Color { Color(argb: scheme == .dark ? 0xFF87CDBD : 0xFF337D70) }
    let feature = Color(argb: 0xFF141413)
    let onFeature = Color(argb: 0xFFFAF9F5)
    let featureMuted = Color(argb: 0xFFBFB8AC)
    let amber = Color(argb: 0xFFF1BA7F)
}

// MARK: - 成绩页

struct GradesView: View {
    var active: Bool

    @ObservedObject private var watcher = StoreWatcher.shared
    @ObservedObject private var fetcher = JwProfileFetcher.shared
    @ObservedObject private var autoSync = JwAutoSyncCenter.shared
    @ObservedObject private var center = AcademicCenter.shared
    @ObservedObject private var ranking = RankingCenter.shared
    @ObservedObject private var management = AppManagementCenter.shared
    @Environment(\.colorScheme) private var scheme
    @Environment(\.themeAccent) private var accent
    @Environment(\.primaryTabClearance) private var tabClearance

    @State private var panel = 0
    @State private var query = ""
    @State private var showPast = false
    @State private var records = AcademicRows()

    /// 搜索关键词和展示方式只影响筛选。同一份成绩表仅跨 Kotlin/Swift 转换一次。
    private final class AcademicRows {
        private var source: JwAcademicResult?
        private var grades: [[String: String]] = []
        private var exams: [[String: String]] = []
        private var lastTick: Int64?
        private var timed: [ExamItem] = []

        @MainActor func rows(for result: JwAcademicResult?, now: Int64) -> (grades: [[String: String]], exams: [ExamItem]) {
            if source != result {
                source = result
                grades = result.map { JwAcademicWatch.shared.records(tables: $0.grades) } ?? []
                exams = result.map { JwAcademicWatch.shared.records(tables: $0.exams) } ?? []
                lastTick = nil
            }
            if lastTick != now {
                timed = GradesView.examItems(exams, nowMs: now)
                lastTick = now
            }
            return (grades, timed)
        }
    }
    @State private var showLogin = false
    @State private var showDiagnostics = true
    @State private var now = Date()
    /// 正在看、而且有「新」标记的学期。离开（切标签 / 换学期 / 换页签）时才清——一进来就清，用户根本看不到标记。
    @State private var viewingFresh: JwAcademicTerm?

    private var c: AcademicPalette { AcademicPalette(scheme: scheme, accent: accent.ctAsTextAccent) }
    private var running: Bool { center.busy || fetcher.busy || autoSync.running }
    private var nowMs: Int64 { Int64(now.timeIntervalSince1970 * 1000) }
    private var selected: JwAcademicTerm {
        let cache = sharedJwCache.current
        return cache.selectedAcademicTerm ?? cache.currentAcademicTerm ?? JwAcademicTerm.companion.at(epochMs: nowMs)
    }
    private var freshHere: [JwAcademicChange] {
        let term = selected
        return sharedJwCache.current.academicFresh.filter { $0.term == term }
    }
    private var rankingMaintenance: String? { management.maintenance("ranking") }

    var body: some View {
        let cache = sharedJwCache.current
        let term = selected
        ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 16) {
                header(cache: cache, term: term)
                panelPicker
                if panel != 0 {
                    if let message = rankingMaintenance {
                        ManagedMaintenanceCard(
                            feature: panel == 2 ? "学业预警" : "总评排名",
                            message: message,
                            icon: panel == 2 ? ProfileIconGeometry.shared.WARNING : ProfileIconGeometry.shared.TREND
                        )
                    } else {
                        RankingPanelView(c: c, warnings: panel == 2, loginEnabled: !running,
                                         onLogin: { showLogin = true }, onRefresh: refreshRanking)
                    }
                } else {
                    courseContent(cache: cache, term: term)
                }
            }
            .padding(.horizontal, CT.pagePadding)
            .padding(.top, 22)
            .padding(.bottom, 24 + tabClearance)
        }
        .background(c.canvas)
        .sheet(isPresented: $showLogin) {
            JwLoginSheet(onDone: { watcher.revision += 1 })
        }
        .onReceive(TimetableClock.shared.$time) { _ in
            let current = Date()
            if !Calendar.current.isDate(current, equalTo: now, toGranularity: .minute) { now = current }
        }
        .onAppear { noteViewing() }
        .onDisappear { flushSeen() }
        .onChange(of: active) { _, isActive in
            if isActive { noteViewing() } else { flushSeen() }
        }
        .onChange(of: panel) { _, _ in
            flushSeen()
            noteViewing()
        }
        .onChange(of: term.label) { _, _ in
            flushSeen()
            showPast = false
            noteViewing()
        }
        .onChange(of: freshHere.count) { _, _ in noteViewing() }
    }

    private func noteViewing() {
        if active && panel == 0 && !freshHere.isEmpty { viewingFresh = selected }
    }

    private func flushSeen() {
        guard let term = viewingFresh else { return }
        viewingFresh = nil
        AcademicWatchCenter.shared.markSeen(term)
    }

    private func refreshRanking() {
        guard !ranking.busy, rankingMaintenance == nil else { return }
        let saved = JwProtocolSession.shared.savedCredentials()
        Task { await ranking.refresh(saved: saved) }
    }

    // MARK: 页头

    private var refreshDisabled: Bool {
        running || (panel != 0 && (ranking.busy || rankingMaintenance != nil))
    }

    private func header(cache: JwCache, term: JwAcademicTerm) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Kicker(text: "ACADEMICS", color: c.accent)
                    Text("我的学业").font(.system(.largeTitle, design: .serif))
                    Text("课程成绩、考试安排与学业进度。").font(.caption).foregroundStyle(c.muted)
                }
                Spacer(minLength: 0)
                if cache.showsLoginEntry {
                    Button(cache.sessionExpired ? "重新登录" : "登录") { showLogin = true }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(c.accent)
                        .buttonStyle(.plain)
                        .disabled(running)
                        .accessibilityIdentifier("grades-login")
                }
                Button {
                    if panel == 0 { center.query(term) } else { refreshRanking() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(c.accent)
                        .frame(width: 40, height: 40)
                        .background(c.soft, in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(refreshDisabled)
                .opacity(refreshDisabled ? 0.45 : 1)
                .accessibilityLabel("刷新成绩")
                .accessibilityIdentifier("grades-refresh")
            }
            Hairline()
        }
    }

    private var panelPicker: some View {
        HStack(spacing: 4) {
            ForEach(Array(["课程考试", "总评排名", "学业预警"].enumerated()), id: \.offset) { index, title in
                Button { panel = index } label: {
                    Text(title)
                        .font(.caption.weight(panel == index ? .semibold : .regular))
                        .foregroundStyle(panel == index ? Color.primary : c.muted)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(panel == index ? c.surface : Color.clear,
                                    in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                        .shadow(color: panel == index ? Color.black.opacity(0.06) : .clear, radius: 1, y: 1)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(panel == index ? [.isSelected] : [])
                .accessibilityIdentifier("grades-panel-\(index)")
            }
        }
        .padding(4)
        .background(c.soft, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
    }

    // MARK: 课程考试

    @ViewBuilder
    private func courseContent(cache: JwCache, term: JwAcademicTerm) -> some View {
        let result = cache.academicResults.first { $0.term == term }
        let (grades, exams) = records.rows(for: result, now: nowMs)
        let nearest = exams.first { !$0.status.ended && $0.startsAt != nil }
        let pastCount = exams.filter { $0.status.ended }.count
        let visibleExams = exams.filter { !$0.status.ended || showPast }
        let keyword = query.trimmingCharacters(in: .whitespaces)
        let filteredGrades = grades.filter { keyword.isEmpty || ($0["课程名称"] ?? "").localizedCaseInsensitiveContains(keyword) }
        let resultError = result?.error ?? ""
        let error = cache.sessionExpired ? cache.lastError : (resultError.isEmpty ? (result == nil ? cache.lastError : "") : resultError)
        let fresh = freshHere
        let freshExams = Dictionary(fresh.filter { $0.kind == JwAcademicChangeKind.exam }.map { ($0.course, $0) }, uniquingKeysWith: { _, last in last })
        let freshGrades = Dictionary(fresh.filter { $0.kind == JwAcademicChangeKind.grade }.map { ($0.course, $0) }, uniquingKeysWith: { _, last in last })

        termPickers(cache: cache, term: term, result: result, fresh: fresh)
        if running {
            VStack(alignment: .leading, spacing: 7) {
                ProgressView().progressViewStyle(.linear).tint(c.accent)
                Text(center.busy ? center.status : (fetcher.busy ? fetcher.status : "正在同步课表…"))
                    .font(.caption)
                    .foregroundStyle(c.muted)
            }
        }
        if !error.isEmpty {
            Text(error).font(.caption).foregroundStyle(CT.danger).fixedSize(horizontal: false, vertical: true)
            // 失败现场（最终 URL / 状态 / 重定向 / 响应体），可复制、导出；不含密码、账号、Cookie。
            JwDiagnosticsView(
                text: JwProtocolSession.shared.client.diagnosticsText(),
                isExpanded: $showDiagnostics,
                bundleText: { JwDiagnosticsExport.bundleText() }
            )
        }
        if cache.showsLoginEntry && result == nil {
            AcademicHint(c: c, icon: "person", title: "从一次登录开始", message: "登录教务账号后，在这里查看课程成绩和考试安排。",
                         action: "登录并读取", enabled: !running, onAction: { showLogin = true })
        }
        if let nearest {
            NearestExamCard(c: c, exam: nearest, fresh: freshExams[nearest.course])
        } else {
            AcademicCard(c, featured: true) {
                Text("本学期概览").font(.caption).foregroundStyle(c.featureMuted)
                Text(result != nil && !exams.isEmpty ? "暂时没有待考安排" : "把学习进度，收在这里。")
                    .font(.system(.title2, design: .serif))
                Text(result == nil ? "选择学期并刷新，读取学校已公布的数据。" : "考试安排以教务系统后续发布为准。")
                    .font(.caption)
                    .foregroundStyle(c.featureMuted)
            }
        }
        HStack(alignment: .top, spacing: 12) {
            MetricValue(c: c, label: "课程记录", value: "\(grades.count)", note: "门课程")
            MetricValue(c: c, label: "成绩已公布", value: "\(grades.filter { nonBlank($0["成绩"]) != nil }.count)", note: "门课程")
            MetricValue(c: c, label: "尚未结束", value: "\(exams.filter { !$0.status.ended }.count)", note: "场考试")
        }
        .padding(18)
        .background(c.soft, in: RoundedRectangle(cornerRadius: 17, style: .continuous))

        AcademicSectionTitle(c: c, title: "考试日程", detail: "\(exams.count) 场安排")
        if exams.isEmpty {
            AcademicHint(c: c, icon: "calendar", title: "等待下一场考试",
                         message: result?.exams.isEmpty == false
                            ? "这个学期的考试安排还没有公布，稍后可以刷新查看。"
                            : "刷新后读取所选学期的考试安排。")
        }
        if pastCount > 0 {
            Button { showPast.toggle() } label: {
                HStack(spacing: 2) {
                    Text(showPast ? "收起 \(pastCount) 场已结束考试" : "查看 \(pastCount) 场已结束考试")
                    Image(systemName: showPast ? "chevron.up" : "chevron.down")
                }
                .font(.caption)
                .foregroundStyle(c.accent)
            }
            .buttonStyle(.plain)
        }
        ForEach(visibleExams) { exam in
            ExamCard(c: c, exam: exam, grades: grades, fresh: freshExams[exam.course])
        }

        AcademicSectionTitle(c: c, title: "课程总评", detail: "\(grades.count) 门课程")
        if !grades.isEmpty { searchField }
        if grades.isEmpty {
            AcademicHint(c: c, icon: "list.bullet", title: "成绩还在路上",
                         message: result?.grades.isEmpty == false
                            ? "这个学期暂未公布课程总评，可以切换到往期学期查看。"
                            : "选择学年、学期并刷新，读取已公布的课程总评。")
        } else if filteredGrades.isEmpty {
            Text("没有找到这门课程，试试其他关键词。").font(.footnote).foregroundStyle(c.muted)
        }
        ForEach(Array(filteredGrades.enumerated()), id: \.offset) { _, grade in
            CourseGradeCard(c: c, grade: grade, fresh: freshGrades[grade["课程名称"] ?? ""])
        }
        Text("学校教务提供课程与考试数据 · 总评排名另按已发布批次查询")
            .font(.caption2)
            .foregroundStyle(c.muted)
    }

    private func termPickers(cache: JwCache, term: JwAcademicTerm, result: JwAcademicResult?, fresh: [JwAcademicChange]) -> some View {
        let fallbackYear = Int(JwAcademicTerm.companion.at(epochMs: nowMs).year)
        let known = cache.academicYears.map { Int(truncating: $0) }
        let years = Array(Set((known.isEmpty ? Array((fallbackYear - 8)...fallbackYear) : known) + [Int(term.year)])).sorted(by: >)
        let current = cache.currentAcademicTerm
        return VStack(alignment: .leading, spacing: 9) {
            HStack(spacing: 10) {
                Menu {
                    ForEach(years, id: \.self) { year in
                        Button("\(year)-\(year + 1)") {
                            center.query(JwAcademicTerm(year: Int32(year), semester: term.semester))
                        }
                    }
                } label: {
                    academicChoiceLabel(term.yearLabel + " 学年", c: c)
                }
                .disabled(running)
                .accessibilityIdentifier("grades-year")
                Menu {
                    Button("第1学期") { center.query(JwAcademicTerm(year: term.year, semester: 1)) }
                    Button("第2学期") { center.query(JwAcademicTerm(year: term.year, semester: 2)) }
                } label: {
                    academicChoiceLabel("第\(term.semester)学期", c: c)
                }
                .disabled(running)
                .accessibilityIdentifier("grades-semester")
            }
            HStack {
                Text(result.map { $0.updatedAtEpochMs > 0 } == true
                     ? "更新于 " + JwCacheStoreKt.epochMillisLabel(epochMs: result?.updatedAtEpochMs ?? 0)
                     : "成绩与考试来自学校教务系统")
                    .font(.caption2)
                    .foregroundStyle(c.muted)
                Spacer(minLength: 0)
                if let current, current != term {
                    Button("当前学期") { center.query(current) }
                        .font(.caption)
                        .foregroundStyle(c.accent)
                        .buttonStyle(.plain)
                        .disabled(running)
                }
            }
            if !fresh.isEmpty {
                HStack(spacing: 8) {
                    Circle().fill(c.accent).frame(width: 7, height: 7)
                    Text("有更新：" + JwAcademicWatch.shared.counts(changes: fresh) + "，已在下方标出").font(.caption)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(c.soft, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
        }
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(c.muted)
            TextField("搜索课程名称", text: $query)
                .font(.footnote)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(c.muted)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("清除课程搜索")
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 11)
        .background(c.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(c.line, lineWidth: 1))
    }

    /// 没结束的在前、按开考时间从近到远；结束的在后、最近结束的在前（和安卓同一个排序，同值保持原顺序）。
    private static func examItems(_ records: [[String: String]], nowMs: Int64) -> [ExamItem] {
        let items = records.enumerated().map { index, record in
            ExamItem(id: index, record: record,
                     status: JwExamCountdown.shared.status(raw: record["考试时间"] ?? "", nowEpochMs: nowMs))
        }
        func key(_ item: ExamItem) -> Int64 {
            item.status.ended ? -(item.startsAt ?? 0) : (item.startsAt ?? Int64.max)
        }
        return items.sorted { a, b in
            if a.status.ended != b.status.ended { return !a.status.ended }
            if key(a) != key(b) { return key(a) < key(b) }
            return a.id < b.id
        }
    }
}

struct ExamItem: Identifiable {
    let id: Int
    let record: [String: String]
    let status: JwExamStatus
    var course: String { record["课程名称"] ?? "" }
    var startsAt: Int64? { status.startsAt.map { Int64(truncating: $0) } }
}

// MARK: - 课程考试的卡片

private struct NearestExamCard: View {
    let c: AcademicPalette
    let exam: ExamItem
    let fresh: JwAcademicChange?

    var body: some View {
        AcademicCard(c, featured: true) {
            HStack(spacing: 8) {
                Text("NEXT EXAM / 最近考试").font(.caption2).tracking(1).foregroundStyle(c.featureMuted)
                Spacer(minLength: 0)
                FreshBadge(c: c, change: fresh)
                Image(systemName: "calendar").foregroundStyle(c.amber)
            }
            Text(exam.course).font(.system(.title2, design: .serif))
            Text(exam.status.label).font(.system(.title, design: .serif)).foregroundStyle(c.amber)
            Text(exam.record["考试时间"] ?? "").font(.caption).foregroundStyle(c.featureMuted)
            if let place = nonBlank(exam.record["考场"]) {
                Text(place).font(.caption).foregroundStyle(c.featureMuted)
            }
        }
    }
}

private struct ExamCard: View {
    let c: AcademicPalette
    let exam: ExamItem
    let grades: [[String: String]]
    let fresh: JwAcademicChange?

    var body: some View {
        let place = [nonBlank(exam.record["考场"]), nonBlank(exam.record["考试方式"])].compactMap { $0 }.joined(separator: " · ")
        let sameCourse = grades.filter { $0["课程名称"] == exam.record["课程名称"] }
        let score = sameCourse.count == 1 ? nonBlank(sameCourse[0]["成绩"]) : nil
        AcademicCard(c) {
            HStack(alignment: .top, spacing: 12) {
                HStack(spacing: 8) {
                    Text(exam.course).font(.callout.weight(.medium))
                    FreshBadge(c: c, change: fresh)
                }
                Spacer(minLength: 0)
                Text(exam.status.label)
                    .font(.caption2)
                    .foregroundStyle(exam.status.urgent ? c.accent : c.muted)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(c.soft, in: Capsule())
            }
            Text(nonBlank(exam.record["考试时间"]) ?? "考试时间待公布").font(.caption).foregroundStyle(c.muted)
            Text(place.isEmpty ? "考场待公布" : place).font(.caption).foregroundStyle(c.muted)
            if let score {
                Divider().overlay(c.line)
                Text("课程总评  " + score).font(.caption).foregroundStyle(c.accent)
            }
        }
    }
}

private struct CourseGradeCard: View {
    let c: AcademicPalette
    let grade: [String: String]
    let fresh: JwAcademicChange?

    var body: some View {
        let score = (grade["成绩"] ?? "").trimmingCharacters(in: .whitespaces)
        let failed = (Double(score).map { $0 < 60 } ?? false) || score == "不及格" || score == "不合格"
        let credit = [("学分", grade["学分"]), ("绩点", grade["绩点"])]
            .compactMap { name, value in nonBlank(value).map { name + " " + $0 } }
            .joined(separator: " · ")
        AcademicCard(c) {
            HStack(alignment: .center, spacing: 14) {
                VStack(alignment: .leading, spacing: 9) {
                    HStack(spacing: 8) {
                        Text(grade["课程名称"] ?? "").font(.callout.weight(.medium))
                        FreshBadge(c: c, change: fresh)
                    }
                    if !credit.isEmpty {
                        Text(credit).font(.caption).foregroundStyle(c.muted)
                    }
                    if let nature = nonBlank(grade["课程性质"]) {
                        Text(nature).font(.caption2).foregroundStyle(c.muted)
                    }
                }
                Spacer(minLength: 0)
                VStack(alignment: .trailing, spacing: 5) {
                    Text(score.isEmpty ? "未公布" : score)
                        .font(.system(size: !score.isEmpty && score.count <= 5 ? 32 : 19, design: .serif))
                        .foregroundStyle(failed ? CT.danger : Color.primary)
                        .multilineTextAlignment(.trailing)
                    Text("课程总评").font(.caption2).foregroundStyle(c.muted)
                }
                .frame(maxWidth: 118, alignment: .trailing)
            }
        }
    }
}

/// 卡片上的小标签：「新」用主色，「有变」（改了时间 / 考场 / 分数）用琥珀色。看过后随缓存一起消失。
private struct FreshBadge: View {
    let c: AcademicPalette
    let change: JwAcademicChange?

    var body: some View {
        if let change {
            Text(JwAcademicWatch.shared.badge(change: change))
                .font(.caption2.weight(.semibold))
                .foregroundStyle(change.updated ? c.feature : c.surface)
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .background(change.updated ? c.amber : c.accent, in: Capsule())
        }
    }
}

// MARK: - 总评排名 / 学业预警

/// 排名批次和预警发布期各自独立，不拿课程学期去套发布范围（安卓 RankingPanel）。
private struct RankingPanelView: View {
    let c: AcademicPalette
    let warnings: Bool
    let loginEnabled: Bool
    let onLogin: () -> Void
    let onRefresh: () -> Void
    @ObservedObject private var ranking = RankingCenter.shared
    @State private var selectedId: Int?

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            if ranking.busy {
                ProgressView().progressViewStyle(.linear).tint(c.accent)
            }
            if !ranking.error.isEmpty {
                Text(ranking.error).font(.caption).foregroundStyle(CT.danger).fixedSize(horizontal: false, vertical: true)
            }
            if let report = ranking.report {
                if ranking.needsLogin {
                    Button("重新登录以更新数据", action: onLogin)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(c.accent)
                        .buttonStyle(.plain)
                        .disabled(ranking.busy || !loginEnabled)
                }
                if warnings {
                    WarningContent(c: c, warning: report.warning)
                } else {
                    batchContent(report)
                }
            } else {
                AcademicHint(c: c, icon: "person", title: warnings ? "关注你的学业状态" : "看看努力的位置",
                             message: "登录教务账号，读取本人已发布的总评排名和学业预警。",
                             action: "登录并读取", enabled: !ranking.busy && loginEnabled, onAction: onLogin)
                Button("重新读取排名与预警", action: onRefresh)
                    .font(.footnote)
                    .foregroundStyle(c.accent)
                    .buttonStyle(.plain)
                    .disabled(ranking.busy || !loginEnabled)
            }
            VStack(alignment: .leading, spacing: 5) {
                Text("ranking.example.invalid · 辅导员发布数据").font(.caption2).foregroundStyle(c.muted)
                if ranking.updatedAt > 0 {
                    Text("本机缓存 · 更新于 " + JwCacheStoreKt.epochMillisLabel(epochMs: ranking.updatedAt))
                        .font(.caption2)
                        .foregroundStyle(c.muted)
                }
            }
        }
        .onChange(of: ranking.report?.studentId) { _, _ in selectedId = nil }
    }

    @ViewBuilder
    private func batchContent(_ report: RankingReport) -> some View {
        if let batch = report.batches.first(where: { $0.id == selectedId }) ?? report.batches.first {
            Text("选择成绩范围").font(.caption2).foregroundStyle(c.muted)
            Menu {
                ForEach(report.batches) { item in
                    Button(item.name) { selectedId = item.id }
                }
            } label: {
                academicChoiceLabel(batch.name, c: c)
            }
            .disabled(ranking.busy)
            BatchCards(c: c, batch: batch)
            if report.batches.count > 1 {
                AcademicSectionTitle(c: c, title: "学期与学年记录", detail: "\(report.batches.count) 个批次")
                AcademicCard(c) {
                    Text("学期与学年统计范围不同，分别查看，不作名次升降比较。").font(.caption).foregroundStyle(c.muted)
                    ForEach(Array(report.batches.enumerated()), id: \.element.id) { index, item in
                        if index > 0 { Divider().overlay(c.line) }
                        Button { selectedId = item.id } label: {
                            VStack(alignment: .leading, spacing: 7) {
                                Text(item.name).font(.subheadline.weight(.medium)).foregroundStyle(Color.primary)
                                Text("总评 \(academicNumber(item.weightedScore))  ·  绩点 \(academicNumber(item.gpa))")
                                    .font(.caption)
                                    .foregroundStyle(c.muted)
                                Text("专业排名 " + rankLabel(item.weightedRank, item.majorTotal))
                                    .font(.caption)
                                    .foregroundStyle(c.accent)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(10)
                            .background(item.id == batch.id ? c.soft : Color.clear,
                                        in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(ranking.busy)
                    }
                }
            }
        } else {
            AcademicHint(c: c, icon: "info.circle", title: "排名还未发布", message: "辅导员暂未上传包含你的成绩批次，发布后即可查看。")
        }
    }
}

private struct BatchCards: View {
    let c: AcademicPalette
    let batch: RankingBatch

    var body: some View {
        let top = rankTopPercent(batch.weightedRank, batch.majorTotal)
        VStack(alignment: .leading, spacing: 16) {
            AcademicCard(c, featured: true) {
                Text("专业排名 · 学分加权平均分").font(.caption).foregroundStyle(c.featureMuted)
                HStack(alignment: .center, spacing: 12) {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(alignment: .lastTextBaseline, spacing: 7) {
                            Text(top != nil ? "\(batch.weightedRank)" : "—").font(.system(size: 55, design: .serif))
                            Text("/ \(max(batch.majorTotal, 0))").font(.system(size: 17)).foregroundStyle(c.featureMuted)
                        }
                        Text(top.map { "位于专业前 " + String(format: "%.1f", $0) + "%" } ?? "排名数据待核实")
                            .font(.caption)
                            .foregroundStyle(c.amber)
                    }
                    Spacer(minLength: 0)
                    if let top { RankRing(c: c, top: top) }
                }
                Text(batch.name).font(.caption).foregroundStyle(c.featureMuted)
            }
            VStack(alignment: .leading, spacing: 18) {
                HStack(alignment: .top, spacing: 16) {
                    MetricValue(c: c, label: "学分加权平均分", value: academicNumber(batch.weightedScore), note: "分 / 当前批次")
                    MetricValue(c: c, label: "平均学分绩点", value: academicNumber(batch.gpa), note: "当前批次")
                }
                Divider().overlay(c.line)
                HStack {
                    Text("绩点专业排名").font(.caption).foregroundStyle(c.muted)
                    Spacer(minLength: 8)
                    Text(rankLabel(batch.gpaRank, batch.majorTotal)).font(.subheadline.weight(.medium))
                }
            }
            .padding(19)
            .background(c.soft, in: RoundedRectangle(cornerRadius: 18, style: .continuous))

            if let average = batch.stats.majorAverage, average.isFinite {
                AcademicSectionTitle(c: c, title: "与专业平均对照", detail: "学分加权平均分")
                AcademicCard(c) {
                    ScoreBar(c: c, label: "我的总评", score: batch.weightedScore, color: c.accent)
                    ScoreBar(c: c, label: "专业平均", score: average, color: c.teal)
                    Text("同一批次、同一统计范围下的平均分对照。").font(.caption2).foregroundStyle(c.muted)
                }
            }
            AcademicSectionTitle(c: c, title: "班级表现", detail: "当前成绩批次")
            AcademicCard(c) {
                if batch.classInfo.enabled, let className = batch.className, let total = batch.classTotal, total > 0 {
                    Text(className).font(.system(.title2, design: .serif))
                    Text("本批次 \(total) 人有成绩").font(.caption).foregroundStyle(c.muted)
                    HStack(alignment: .top, spacing: 16) {
                        MetricValue(c: c, label: "总评班级排名", value: batch.weightedClassRank.map { rankLabel($0, total) } ?? "未提供")
                        MetricValue(c: c, label: "绩点班级排名", value: batch.gpaClassRank.map { rankLabel($0, total) } ?? "未提供")
                    }
                    ForEach(Array(batch.classInfo.notes.enumerated()), id: \.offset) { _, note in
                        Text(note).font(.caption2).foregroundStyle(c.muted)
                    }
                } else {
                    Text("班级统计暂不可用").font(.callout.weight(.medium))
                    Text(batch.classInfo.status == "partial" ? "该批次班级信息不完整，暂不展示班级统计。" : "该批次未提供班级信息，仅展示专业统计。")
                        .font(.caption)
                        .foregroundStyle(c.muted)
                }
            }
            if batch.classInfo.enabled && !batch.stats.classAverages.isEmpty {
                AcademicSectionTitle(c: c, title: "各班平均分", detail: "本班以珊瑚色标记")
                AcademicCard(c) {
                    ForEach(Array(batch.stats.classAverages.enumerated()), id: \.offset) { _, item in
                        ScoreBar(c: c, label: item.name + (item.isMine ? " · 本班" : ""), score: item.avg,
                                 color: item.isMine ? c.accent : c.teal, note: "\(item.count) 人")
                    }
                    Text("统计人数与班级归属以当前成绩表为准。").font(.caption2).foregroundStyle(c.muted)
                }
            }
            if !batch.uploadedAt.isEmpty {
                Text("批次发布于 " + batch.uploadedAt).font(.caption2).foregroundStyle(c.muted)
            }
        }
    }
}

private struct RankRing: View {
    let c: AcademicPalette
    let top: Double

    var body: some View {
        ZStack {
            Circle().stroke(c.featureMuted.opacity(0.18), style: StrokeStyle(lineWidth: 7, lineCap: .round))
            Circle()
                .trim(from: 0, to: CGFloat(min(max(1 - top / 100, 0), 1)))
                .stroke(c.amber, style: StrokeStyle(lineWidth: 7, lineCap: .round))
                .rotationEffect(.degrees(-90))
            Text("TOP").font(.caption2).tracking(1).foregroundStyle(c.featureMuted)
        }
        .padding(5)
        .frame(width: 82, height: 82)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("专业前 " + String(format: "%.1f", top) + "%")
    }
}

private struct ScoreBar: View {
    let c: AcademicPalette
    let label: String
    let score: Double
    let color: Color
    var note: String? = nil

    var body: some View {
        let fraction = score.isFinite ? min(max(score / 100, 0), 1) : 0
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                Text(label).font(.caption)
                Spacer(minLength: 0)
                Text(academicNumber(score)).font(.system(.title3, design: .serif))
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(c.soft)
                    Capsule().fill(color).frame(width: geo.size.width * CGFloat(fraction))
                }
            }
            .frame(height: 6)
            if let note {
                Text(note).font(.caption2).foregroundStyle(c.muted)
            }
        }
    }
}

private struct WarningContent: View {
    let c: AcademicPalette
    let warning: AcademicWarning?

    var body: some View {
        let listed = warning?.status == "listed" && warning?.record != nil && warning?.publication != nil
        let clear = warning?.status == "clear" && warning?.publication != nil
        let unpublished = warning?.status == "unpublished"
        let badge = listed ? "需要关注" : (clear ? "未列入名单" : (unpublished ? "待发布" : "待核实"))
        let headline = listed ? "给学习，一点特别关注。" : (clear ? "本期无学习预警" : (unpublished ? "等待本期名单发布" : "预警数据暂不可用"))
        let advice: String = {
            if listed { return "先核对本期不及格课程与学分，如有疑问请联系辅导员确认预警记录与后续安排。" }
            if clear { return "你未出现在本期已发布的名单中。名单没有提供未列入学生的不及格学分，不能据此判断为 0 学分。" }
            if unpublished { return "名单发布后，这里会显示本人的预警状态；如列入名单，也会展示不及格学分和预警等级。" }
            return "当前没有完整的预警记录，请刷新或联系辅导员核对。"
        }()
        VStack(alignment: .leading, spacing: 16) {
            AcademicCard(c, featured: listed) {
                HStack(spacing: 10) {
                    Text("学业状态").font(.caption).foregroundStyle(listed ? c.featureMuted : c.muted)
                    Spacer(minLength: 0)
                    Text(badge).font(.caption2).foregroundStyle(listed ? c.amber : c.accent)
                }
                Text(headline).font(.system(.title, design: .serif))
                Text(warning?.publication?.name ?? "学业预警按学校发布名单展示")
                    .font(.caption)
                    .foregroundStyle(listed ? c.featureMuted : c.muted)
                if listed, let record = warning?.record {
                    Text(academicNumber(record.failedCredits)).font(.system(size: 49, design: .serif)).foregroundStyle(c.amber)
                    Text("不及格学分").font(.caption).foregroundStyle(c.featureMuted)
                    Text("预警等级  " + record.level).font(.title3)
                }
            }
            AcademicCard(c) {
                Text(listed ? "下一步，可以这样做" : "关于这份名单").font(.system(.title2, design: .serif))
                Text(advice).font(.footnote).foregroundStyle(c.muted).fixedSize(horizontal: false, vertical: true)
                if let at = warning?.publication?.publishedAt, !at.isEmpty {
                    Text("发布于 " + at).font(.caption2).foregroundStyle(c.muted)
                }
            }
            Text("预警属于独立发布期，不随课程学期或排名批次切换。").font(.caption2).foregroundStyle(c.muted)
        }
    }
}

// MARK: - 学业页的通用零件（安卓 AcademicDesign.kt）

private struct AcademicCard<Content: View>: View {
    let c: AcademicPalette
    let featured: Bool
    let content: Content

    init(_ c: AcademicPalette, featured: Bool = false, @ViewBuilder content: () -> Content) {
        self.c = c
        self.featured = featured
        self.content = content()
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)
        VStack(alignment: .leading, spacing: 12) { content }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
            .foregroundStyle(featured ? c.onFeature : Color.primary)
            .background(featured ? c.feature : c.surface, in: shape)
            .overlay(shape.strokeBorder(featured ? Color.clear : c.line, lineWidth: 1))
    }
}

private struct AcademicSectionTitle: View {
    let c: AcademicPalette
    let title: String
    let detail: String

    var body: some View {
        HStack(alignment: .lastTextBaseline) {
            Text(title).font(.system(.title2, design: .serif))
            Spacer(minLength: 10)
            Text(detail).font(.caption2).foregroundStyle(c.muted)
        }
        .padding(.top, 8)
        .padding(.bottom, 2)
        .accessibilityAddTraits(.isHeader)
    }
}

private struct AcademicHint: View {
    let c: AcademicPalette
    let icon: String
    let title: String
    let message: String
    var action: String? = nil
    var enabled = true
    var onAction: () -> Void = {}

    var body: some View {
        AcademicCard(c) {
            Image(systemName: icon).font(.title2).foregroundStyle(c.accent)
            Text(title).font(.system(.title2, design: .serif))
            Text(message).font(.footnote).foregroundStyle(c.muted).fixedSize(horizontal: false, vertical: true)
            if let action {
                Button(action: onAction) {
                    Text(action)
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 18)
                        .padding(.vertical, 10)
                        .background(c.scheme == .dark ? CT.accent : CT.accentSolid,
                                    in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .foregroundStyle(c.scheme == .dark ? CT.ink900 : Color.white)
                }
                .buttonStyle(.plain)
                .disabled(!enabled)
                .opacity(enabled ? 1 : 0.5)
            }
        }
    }
}

private struct MetricValue: View {
    let c: AcademicPalette
    let label: String
    let value: String
    var note: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            Text(label).font(.caption2).foregroundStyle(c.muted)
            Text(value).font(.system(size: 31, design: .serif)).lineLimit(1).minimumScaleFactor(0.6)
            if let note {
                Text(note).font(.caption2).foregroundStyle(c.muted)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private func academicChoiceLabel(_ text: String, c: AcademicPalette) -> some View {
    HStack(spacing: 6) {
        Text(text).font(.footnote).lineLimit(2).foregroundStyle(Color.primary)
        Spacer(minLength: 0)
        Image(systemName: "chevron.down").font(.caption).foregroundStyle(c.muted)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 13)
    .frame(maxWidth: .infinity)
    .background(c.soft, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
}

private func academicNumber(_ value: Double) -> String {
    value.isFinite ? String(format: "%.2f", value) : "待核实"
}

/// 只展示有效排名的位置，不用平均分伪造分布或跨学期升降。
private func rankTopPercent(_ rank: Int, _ total: Int) -> Double? {
    total > 0 && (1...total).contains(rank) ? Double(rank) / Double(total) * 100 : nil
}

private func rankLabel(_ rank: Int, _ total: Int) -> String {
    rankTopPercent(rank, total) != nil ? "\(rank) / \(total)" : "待核实"
}

private func nonBlank(_ value: String?) -> String? {
    guard let value, !value.trimmingCharacters(in: .whitespaces).isEmpty else { return nil }
    return value
}

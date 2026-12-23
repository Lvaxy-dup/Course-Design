import SwiftUI
import UIKit
import UserNotifications
import SharedCore

// 选课助手（与安卓 SelectionScreen / SelectionParts 对齐）。
// 协议、志愿顺序、冲突、一周预览都走 :core（JwProtocolClient / JwSelectionPlanner），这里只有界面状态。
// 本机 Windows 只同步源码，未构建、未测试。

/// 选课开始提醒：只发一条本地通知，不会自动开始选课（与安卓 SelectionReminder 一致）。
enum SelectionReminderStore {
    private static let key = "selectionReminderStartMs"
    private static let identifier = "selection-start"

    /// 已设置且还没到的开始时间；过期的当作没设。
    static func startAt(now: Date = Date()) -> Date? {
        let ms = UserDefaults.standard.double(forKey: key)
        guard ms > 0 else { return nil }
        let date = Date(timeIntervalSince1970: ms / 1000)
        return date > now ? date : nil
    }

    /// 排好通知；回调告诉界面通知权限是否开着。
    static func set(_ start: Date, done: @escaping (Bool) -> Void) {
        UserDefaults.standard.set(start.timeIntervalSince1970 * 1000, forKey: key)
        let startMs = Int64(start.timeIntervalSince1970 * 1000)
        let fire = Date(timeIntervalSince1970: Double(JwSelectionReminder.shared.fireAt(startEpochMs: startMs)) / 1000)
        let center = UNUserNotificationCenter.current()
        center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
            let content = UNMutableNotificationContent()
            content.title = JwSelectionReminder.shared.TITLE
            content.body = JwSelectionReminder.shared.BODY
            content.sound = .default
            // 离开始已不足 5 分钟：一秒后就提醒
            let delay = fire.timeIntervalSinceNow
            let trigger: UNNotificationTrigger = delay > 60
                ? UNCalendarNotificationTrigger(
                    dateMatching: Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: fire),
                    repeats: false)
                : UNTimeIntervalNotificationTrigger(timeInterval: max(1, delay), repeats: false)
            center.removePendingNotificationRequests(withIdentifiers: [identifier])
            center.add(UNNotificationRequest(identifier: identifier, content: content, trigger: trigger)) { _ in
                DispatchQueue.main.async { done(granted) }
            }
        }
    }

    static func clear() {
        UserDefaults.standard.removeObject(forKey: key)
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [identifier])
    }

    /// 「11月20日 周五 12:00」
    static func label(_ date: Date) -> String {
        let c = Calendar.current.dateComponents([.month, .day, .weekday, .hour, .minute], from: date)
        let week = ["日", "一", "二", "三", "四", "五", "六"][(c.weekday ?? 1) - 1]
        return String(format: "%d月%d日 周%@ %02d:%02d", c.month ?? 0, c.day ?? 0, week, c.hour ?? 0, c.minute ?? 0)
    }
}

/// All protocol requests use the same Kotlin client as Android. This object owns only transient UI state.
@MainActor
final class SelectionCenter: ObservableObject {
    @Published var workspace: JwSelectionContext?
    @Published var category: JwSelectionCategory?
    @Published var courses: [JwSelectionCourse] = []
    @Published var offers: [String: [JwSelectionOffer]] = [:]
    @Published var expanded = ""
    @Published var chosen: [JwSelectionChosen] = []
    @Published var chosenNote = ""
    @Published var plans: [JwSelectionPlan] = []
    /// 按课程记最近一次尝试的结果。
    @Published var results: [String: JwSelectionAttempt] = [:]
    @Published var logs: [String] = []
    @Published var message = ""
    @Published var status = ""
    @Published var busy = false
    @Published var running = false
    @Published var round = 0
    @Published var countdown = 0
    private var stopped = true
    private var permit: JwSelectionPermit?
    private let session = JwProtocolSession.shared

    private func request<T>(_ invoke: (@escaping (T?, Error?) -> Void) -> Void) async throws -> T {
        try await withCheckedThrowingContinuation { continuation in
            invoke { value, error in
                if let error { continuation.resume(throwing: error) }
                else if let value { continuation.resume(returning: value) }
                else { continuation.resume(throwing: NSError(domain: "Selection", code: 1, userInfo: [NSLocalizedDescriptionKey: "学校未返回数据"])) }
            }
        }
    }

    var pendingPlans: [JwSelectionPlan] {
        plans.filter { plan in
            guard let attempt = results[plan.courseId] else { return true }
            return attempt.result.retryable
        }
    }

    func connect() {
        guard !busy, !running else { return }
        busy = true; workspace = nil; category = nil; courses = []; offers = [:]; expanded = ""
        chosen = []; chosenNote = ""; plans = []; results = [:]; logs = []; message = ""
        Task {
            defer { busy = false }
            do {
                let w: JwSelectionContext = try await request { done in
                    session.client.openSelection(baseUrl: session.baseUrl, saved: session.savedCredentials(), completionHandler: done)
                }
                workspace = w
                if w.open, let first = w.categories.first {
                    await refreshChosen(w)
                    category = first
                    courses = try await request { done in session.client.selectionCourses(context: w, category: first, completionHandler: done) }
                }
            } catch { message = jwErrorText(error) }
        }
    }

    func refreshChosen(_ w: JwSelectionContext) async {
        do {
            chosen = try await request { done in session.client.selectionChosen(context: w, completionHandler: done) }
            chosenNote = ""
        } catch {
            chosenNote = "已选列表暂时读不到，冲突提醒只对比清单里的课。"
        }
    }

    func choose(_ c: JwSelectionCategory) {
        guard !busy, !running, let w = workspace else { return }
        busy = true; category = c; courses = []; expanded = ""; message = ""
        Task {
            defer { busy = false }
            do {
                courses = try await request { done in session.client.selectionCourses(context: w, category: c, completionHandler: done) }
                if courses.isEmpty { message = "当前类别暂无可选课程。" }
            } catch { message = jwErrorText(error) }
        }
    }

    func toggle(_ c: JwSelectionCourse) {
        if expanded == c.id { expanded = ""; return }
        expanded = c.id
        guard offers[c.id] == nil, !busy, !running, let w = workspace else { return }
        busy = true; message = ""
        Task {
            defer { busy = false }
            do {
                let list: [JwSelectionOffer] = try await request { done in session.client.selectionSections(context: w, course: c, completionHandler: done) }
                offers[c.id] = list
                if list.isEmpty { message = "《\(c.name)》当前没有可选教学班。" }
            } catch { message = jwErrorText(error) }
        }
    }

    func clashes(_ offer: JwSelectionOffer) -> [JwSelectionClash] {
        JwSelectionPlanner.shared.clashes(offer: offer, chosen: chosen, plans: plans)
    }

    func plan(for courseId: String) -> JwSelectionPlan? { plans.first { $0.courseId == courseId } }

    /// 改了志愿就清掉这门课上次的结果，免得显示和现在的志愿对不上。
    private func replace(_ courseId: String, with plan: JwSelectionPlan?) {
        guard let i = plans.firstIndex(where: { $0.courseId == courseId }) else { return }
        if let plan { plans[i] = plan } else { plans.remove(at: i) }
        results[courseId] = nil
    }

    func addChoice(_ offer: JwSelectionOffer) {
        guard !busy, !running else { return }
        let warn = clashes(offer).isEmpty ? "" : "，注意时间冲突"
        if let current = plan(for: offer.courseId) {
            if let next = current.adding(offer: offer) {
                replace(offer.courseId, with: next)
                ToastCenter.shared.show("已设为第 \(next.choices.count) 志愿：\(offer.teacher.isEmpty ? "这个班" : offer.teacher)\(warn)")
            } else {
                ToastCenter.shared.show("每门课最多 \(JwSelectionPolicy.shared.MAX_CHOICES) 个志愿")
            }
        } else if plans.count >= Int(JwSelectionPolicy.shared.MAX_QUEUE) {
            ToastCenter.shared.show("清单最多放 \(JwSelectionPolicy.shared.MAX_QUEUE) 门课")
        } else {
            plans.append(JwSelectionPlan(choices: [offer]))
            ToastCenter.shared.show("已加入清单：\(offer.name)\(warn)")
        }
    }

    func removeChoice(_ offer: JwSelectionOffer) {
        guard let current = plan(for: offer.courseId) else { return }
        replace(offer.courseId, with: current.removing(offer: offer))
    }

    func promote(_ offer: JwSelectionOffer) {
        guard let current = plan(for: offer.courseId) else { return }
        replace(offer.courseId, with: current.promoting(offer: offer))
    }

    func removePlan(_ plan: JwSelectionPlan) { replace(plan.courseId, with: nil) }

    func stop() { stopped = true; permit?.cancel() }

    func execute(_ targets: [JwSelectionPlan], automatic: Bool) {
        guard !busy, !running, let w = workspace, !targets.isEmpty else { return }
        stopped = false; running = true; round = 0; countdown = 0; permit = JwSelectionPermit()
        // 尝试期间保持亮屏：锁屏会让尝试停下（只在前台运行是有意的限制）
        UIApplication.shared.isIdleTimerDisabled = true
        Task {
            var gotOne = false
            defer {
                running = false; stopped = true; countdown = 0; status = ""
                UIApplication.shared.isIdleTimerDisabled = false
            }
            do {
                let rounds = automatic ? Int(JwSelectionPolicy.shared.MAX_ROUNDS) : 1
                for r in 1...rounds {
                    if stopped { break }
                    round = r
                    for plan in targets {
                        if stopped { break }
                        if let previous = results[plan.courseId], !previous.result.retryable { continue }
                        status = "正在核对 \(plan.name)"
                        // Do not cancel a request that may already have reached the school.
                        let attempt: JwSelectionAttempt = try await request { done in
                            session.client.enrollChoices(context: w, choices: plan.choices, permit: permit, completionHandler: done)
                        }
                        results[plan.courseId] = attempt
                        let who = attempt.offer.map { " · 第 \(plan.rank(offer: $0)) 志愿" } ?? ""
                        logs.insert("第 \(r) 轮 · \(plan.name)\(who) · \(attempt.result.message)", at: 0)
                        logs = Array(logs.prefix(20))
                        if attempt.result.confirmed, let picked = attempt.offer {
                            gotOne = true
                            UINotificationFeedbackGenerator().notificationOccurred(.success)
                            if !chosen.contains(where: { $0.courseId == picked.courseId }) {
                                chosen.append(JwSelectionChosen(courseId: picked.courseId, offerId: picked.id, name: picked.name,
                                                                teacher: picked.teacher, schedule: picked.schedule,
                                                                location: picked.location, credits: picked.credits))
                            }
                        }
                        if !attempt.result.confirmed && !attempt.result.retryable { stopped = true; break }
                    }
                    if stopped || targets.allSatisfy({ results[$0.courseId]?.result.confirmed == true }) { break }
                    if r < rounds {
                        for left in stride(from: Int(JwSelectionPolicy.shared.INTERVAL_SECONDS), through: 1, by: -1) {
                            if stopped { break }
                            countdown = left
                            try await Task.sleep(nanoseconds: 1_000_000_000)
                        }
                        countdown = 0
                    }
                }
                if stopped { ToastCenter.shared.show("尝试已停止，已发出的请求会保留核实结果") }
                if gotOne {
                    await refreshChosen(w)
                    ToastCenter.shared.show("选上了！到「我的」刷新一下课表")
                }
            } catch { message = jwErrorText(error) }
        }
    }
}

private enum SelectionTone { case sage, ochre, danger, clay, neutral }

@MainActor
struct SelectionView: View {
    let active: Bool
    let onBack: () -> Void
    @StateObject private var center = SelectionCenter()
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @Environment(\.primaryTabClearance) private var clearance
    @Environment(\.scenePhase) private var scenePhase
    @State private var tab = 0
    @State private var search = ""
    @State private var login = false
    @State private var confirmation = false
    @State private var targets: [JwSelectionPlan] = []
    @State private var automatic = false
    @State private var reminderAt: Date? = SelectionReminderStore.startAt()
    @State private var pickingReminder = false
    @State private var reminderDraft = Date().addingTimeInterval(86_400)
    private var available: Bool { center.workspace?.open == true }
    private var idle: Bool { !center.busy && !center.running }

    var body: some View {
        ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 14) {
                HStack {
                    Button { center.stop(); onBack() } label: { Image(systemName: "arrow.left").padding(8) }.accessibilityLabel("返回小工具")
                    Spacer()
                    if center.workspace != nil {
                        Button { center.connect() } label: { Image(systemName: "arrow.clockwise").padding(8) }
                            .accessibilityLabel("重新读取选课条件").disabled(!idle)
                    }
                }
                VStack(alignment: .leading, spacing: 6) {
                    Kicker(text: "COURSE PLANNER · 选课助手")
                    Text("选好课，再出发。").font(.system(.title, design: .serif))
                }
                statusCard
                if available {
                    Picker("查看内容", selection: $tab) {
                        Text("找课").tag(0)
                        Text("清单 · \(center.plans.count)").tag(1)
                        Text("已选 · \(center.chosen.count)").tag(2)
                    }.pickerStyle(.segmented)
                }
                if center.busy { ProgressView().frame(maxWidth: .infinity) }
                if !center.message.isEmpty { Text(center.message).font(.subheadline).foregroundStyle(tone(.danger).fg) }
                if !available { beforeOpen }
                else if tab == 0 { discovery }
                else if tab == 1 { planList }
                else { chosenList }
            }.padding(.horizontal, 20).padding(.top, 14).padding(.bottom, 24 + clearance)
        }
        .tint(accent)
        .onChange(of: active) { _, value in if !value { center.stop() } }
        .onChange(of: scenePhase) { _, value in
            if value != .active { center.stop() }
            if value == .active { reminderAt = SelectionReminderStore.startAt() }
        }
        .onDisappear { center.stop() }
        .sheet(isPresented: $login) {
            // 只登录教务（和成绩页同一个登录页），不导入课表
            JwLoginSheet(onDone: { center.connect() })
        }
        .sheet(isPresented: $confirmation) { confirmSheet }
        .sheet(isPresented: $pickingReminder) { reminderSheet }
    }

    // MARK: 颜色

    private func tone(_ t: SelectionTone) -> (fg: Color, bg: Color) {
        let tokens = DesignTokens.shared
        let dark = scheme == .dark
        switch t {
        case .sage: return dark ? (Color(argb: tokens.DARK_TONE_SAGE), Color(argb: tokens.DARK_TONE_SAGE_BG)) : (Color(argb: tokens.TONE_SAGE), Color(argb: tokens.TONE_SAGE_BG))
        case .ochre: return dark ? (Color(argb: tokens.DARK_TONE_OCHRE), Color(argb: tokens.DARK_TONE_OCHRE_BG)) : (Color(argb: tokens.TONE_OCHRE), Color(argb: tokens.TONE_OCHRE_BG))
        case .danger: return dark ? (Color(argb: tokens.DARK_TONE_DANGER), Color(argb: tokens.DARK_TONE_DANGER_BG)) : (CT.danger, Color(argb: tokens.TONE_DANGER_BG))
        case .clay: return (accent.ctAsTextAccent, accent.opacity(dark ? 0.24 : 0.16))
        case .neutral: return (Color.ctSecondary, dark ? Color(argb: tokens.DARK_SOFT) : Color(argb: tokens.SOFT))
        }
    }

    private func pill(_ text: String, _ t: SelectionTone) -> some View {
        let c = tone(t)
        return Text(text).font(.caption2).foregroundStyle(c.fg).lineLimit(1)
            .padding(.horizontal, 9).padding(.vertical, 3).background(c.bg, in: Capsule())
    }

    private func seatTone(_ offer: JwSelectionOffer) -> SelectionTone {
        guard let left = offer.remaining?.intValue, let limit = offer.limit?.intValue else { return .neutral }
        if left == 0 { return .danger }
        return left <= 5 || left * 10 <= limit ? .ochre : .sage
    }

    private func credits(_ values: [String]) -> String {
        let sum = values.reduce(0.0) { $0 + (Double($1.trimmingCharacters(in: .whitespaces)) ?? 0) }
        return sum.truncatingRemainder(dividingBy: 1) == 0 ? String(Int(sum)) : String(format: "%.1f", sum)
    }

    private func card<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10, content: content).padding(18).frame(maxWidth: .infinity, alignment: .leading).contentCard(cornerRadius: CT.radiusLg)
    }

    // MARK: 状态卡

    private var statusCard: some View {
        let pending = JwSelectionPlanner.shared.pending(chosen: center.chosen, plans: center.plans)
        let kicker: String
        let dot: Color
        if center.running { kicker = "IN PROGRESS · 第 \(center.round) / \(JwSelectionPolicy.shared.MAX_ROUNDS) 轮尝试中"; dot = tone(.ochre).fg }
        else if available { kicker = "OPEN · 选课开放中"; dot = tone(.sage).fg }
        else if center.workspace != nil { kicker = "CLOSED · 暂未开放"; dot = Color.ctSecondary }
        else { kicker = "BEFORE YOU BEGIN · 开始之前"; dot = Color.ctSecondary }
        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) { Circle().fill(dot).frame(width: 8, height: 8); Kicker(text: kicker) }
            Text(center.workspace?.termLabel ?? "登录一次，沿用教务身份").font(.system(.title2, design: .serif))
            if available {
                HStack(alignment: .center) {
                    stat("学校已选", center.chosen.count, credits(center.chosen.map(\.credits)))
                    Rectangle().fill(Color.ctTertiary.opacity(0.4)).frame(width: 1, height: 40)
                    stat("清单待选", pending.count, credits(pending.map(\.credits))).padding(.leading, 18)
                }
            } else {
                Text(center.workspace?.message ?? "先登录教务，再读取学校当前的选课安排。只有学校开放时，才能查询和提交。").font(.subheadline)
                HStack {
                    Button(center.workspace == nil ? "读取选课安排" : "重新读取") { center.connect() }.buttonStyle(.borderedProminent)
                    Button("教务登录") { login = true }
                }.disabled(!idle)
            }
            reminderRow
            Text("本机直连教务 · 只在前台尝试 · 不自动退课").font(.caption).foregroundStyle(accent.ctAsTextAccent)
        }.padding(20).frame(maxWidth: .infinity, alignment: .leading).heroCard()
    }

    private func stat(_ label: String, _ count: Int, _ credits: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).font(.caption).foregroundStyle(Color.ctSecondary)
            HStack(alignment: .lastTextBaseline, spacing: 2) {
                Text("\(count)").font(.system(size: 28, weight: .semibold))
                Text(" 门 · \(credits) 学分").font(.caption).foregroundStyle(Color.ctSecondary)
            }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }

    private var reminderRow: some View {
        let lead = JwSelectionPolicy.shared.REMINDER_LEAD_MINUTES
        return HStack(spacing: 10) {
            Image(systemName: "bell").foregroundStyle(accent.ctAsTextAccent)
            VStack(alignment: .leading, spacing: 2) {
                Text(reminderAt.map { "\(SelectionReminderStore.label($0)) 开始" } ?? "选课开始提醒").font(.subheadline.weight(.semibold))
                Text(reminderAt == nil ? "照学校通知填开始时间，提前 \(lead) 分钟提醒你" : "提前 \(lead) 分钟提醒 · 只提醒，不会自动选课")
                    .font(.caption).foregroundStyle(Color.ctSecondary)
            }
            Spacer(minLength: 4)
            if reminderAt != nil {
                Button("取消") {
                    SelectionReminderStore.clear(); reminderAt = nil
                    ToastCenter.shared.show("已取消选课开始提醒")
                }.font(.subheadline)
            } else {
                Text("设置").font(.subheadline).foregroundStyle(accent.ctAsTextAccent)
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
        .background(tone(.neutral).bg.opacity(0.8), in: RoundedRectangle(cornerRadius: CT.radiusSm))
        .contentShape(Rectangle())
        .onTapGesture {
            reminderDraft = reminderAt ?? Date().addingTimeInterval(86_400)
            pickingReminder = true
        }
    }

    private var reminderSheet: some View {
        NavigationStack {
            Form {
                DatePicker("开始时间", selection: $reminderDraft, in: Date()..., displayedComponents: [.date, .hourAndMinute])
                    .datePickerStyle(.graphical)
                Text("照学校通知填，提前 \(JwSelectionPolicy.shared.REMINDER_LEAD_MINUTES) 分钟提醒。只提醒，不会自动选课。")
                    .font(.caption).foregroundStyle(Color.ctSecondary)
            }
            .navigationTitle("选课开始提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { pickingReminder = false } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("设好了") {
                        pickingReminder = false
                        let start = reminderDraft
                        guard start > Date() else { ToastCenter.shared.show("这个时间已经过了，换一个吧"); return }
                        reminderAt = start
                        SelectionReminderStore.set(start) { granted in
                            ToastCenter.shared.show(granted
                                ? "好的，\(SelectionReminderStore.label(start)) 开始前 \(JwSelectionPolicy.shared.REMINDER_LEAD_MINUTES) 分钟提醒你"
                                : "已设好，但通知权限没开，可能收不到提醒")
                        }
                    }
                }
            }
        }.tint(accent)
    }

    // MARK: 开放前

    private var beforeOpen: some View {
        card {
            Text("学校开放选课后，这里会列出可选课程").font(.headline)
            ForEach(Array([
                ("读取安排", "沿用教务登录，读取本轮可选的课程类别"),
                ("挑教学班", "看老师、时间、余量；和已选课程冲突会标出来"),
                ("排好志愿", "每门课最多 3 个班，第一志愿满了自动试下一个"),
            ].enumerated()), id: \.offset) { i, item in
                HStack(alignment: .top, spacing: 0) {
                    Text("0\(i + 1)").font(.headline).foregroundStyle(accent.ctAsTextAccent).frame(width: 34, alignment: .leading)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.0).font(.body.weight(.semibold))
                        Text(item.1).font(.caption).foregroundStyle(Color.ctSecondary)
                    }
                }
            }
        }
    }

    // MARK: 找课

    @ViewBuilder private var discovery: some View {
        if let w = center.workspace {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(w.categories, id: \.key) { c in
                        let on = center.category?.key == c.key
                        Button { center.choose(c) } label: {
                            Text(c.name).font(.subheadline).padding(.horizontal, 14).padding(.vertical, 7)
                                .foregroundStyle(on ? tone(.sage).fg : Color.primary)
                                .background(on ? tone(.sage).bg : Color.clear, in: Capsule())
                                .overlay(Capsule().stroke(on ? Color.clear : Color.ctTertiary.opacity(0.5)))
                        }.buttonStyle(.plain).disabled(!idle)
                    }
                }
            }
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(Color.ctSecondary)
                TextField("搜索课程名称或课号", text: $search)
            }.padding(12).background(tone(.neutral).bg.opacity(0.7), in: RoundedRectangle(cornerRadius: CT.radiusMd))
            let key = search.trimmingCharacters(in: .whitespaces)
            let shown = center.courses.filter { key.isEmpty || $0.name.localizedCaseInsensitiveContains(key) || $0.code.localizedCaseInsensitiveContains(key) }
            Kicker(text: "\(center.category?.name ?? "课程") · \(shown.count) 门")
            ForEach(shown, id: \.id) { course in courseCard(course) }
        }
    }

    private func courseCard(_ course: JwSelectionCourse) -> some View {
        let plan = center.plan(for: course.id)
        let chosenAlready = center.chosen.contains { $0.courseId == course.id }
        let expanded = center.expanded == course.id
        let parts: [String?] = ["\(course.credits.isEmpty ? "—" : course.credits) 学分", course.sections > 0 ? "\(course.sections) 个教学班" : nil, course.code]
        let meta = parts.compactMap { $0 }.joined(separator: " · ")
        return card {
            Button { center.toggle(course) } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(course.name).font(.headline).foregroundStyle(Color.primary)
                        Text(meta).font(.caption).foregroundStyle(Color.ctSecondary)
                    }
                    Spacer()
                    if chosenAlready { pill("已选", .sage) }
                    else if let plan { pill(plan.choices.count > 1 ? "\(plan.choices.count) 个志愿" : "在清单", .clay) }
                    Image(systemName: expanded ? "chevron.up" : "chevron.down").font(.caption).foregroundStyle(Color.ctSecondary)
                }.contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityHint(expanded ? "收起教学班" : "展开教学班")
            if expanded {
                if let list = center.offers[course.id] {
                    ForEach(list, id: \.key) { offer in offerRow(offer, plan: plan, chosenAlready: chosenAlready) }
                } else if center.busy {
                    ProgressView().frame(maxWidth: .infinity)
                } else {
                    Text("教学班还没读到，再点一下标题重试。").font(.caption).foregroundStyle(Color.ctSecondary)
                }
            }
        }
    }

    private func offerRow(_ offer: JwSelectionOffer, plan: JwSelectionPlan?, chosenAlready: Bool) -> some View {
        let seat = seatTone(offer)
        let colors = tone(seat)
        let remaining = offer.remaining?.intValue
        let rank = plan.map { Int($0.rank(offer: offer)) } ?? 0
        return VStack(alignment: .leading, spacing: 8) {
            Divider()
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(offer.teacher.isEmpty ? "老师待定" : offer.teacher).font(.subheadline.weight(.semibold))
                    Text(offer.timeLabel.isEmpty ? "上课时间待学校公布" : offer.timeLabel).font(.subheadline)
                    if !offer.location.isEmpty { Text(offer.location).font(.caption).foregroundStyle(Color.ctSecondary) }
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 0) {
                    Text(remaining.map { "\($0)" } ?? "—").font(.system(size: 26, weight: .semibold))
                        .foregroundStyle(seat == .neutral ? Color.ctSecondary : colors.fg)
                    Text(remaining == nil ? "余量待定" : remaining == 0 ? "已满" : "余量").font(.caption2).foregroundStyle(Color.ctSecondary)
                }
            }
            ForEach(center.clashes(offer), id: \.message) { clash in
                Label(clash.message, systemImage: "exclamationmark.triangle").font(.caption).foregroundStyle(tone(.danger).fg)
            }
            HStack(spacing: 10) {
                if let enrolled = offer.enrolled?.intValue, let limit = offer.limit?.intValue {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(colors.bg)
                            Capsule().fill(colors.fg).frame(width: geo.size.width * min(1, max(0, CGFloat(enrolled) / CGFloat(limit))))
                        }
                    }.frame(height: 6)
                    Text("\(enrolled)/\(limit)").font(.caption2).foregroundStyle(Color.ctSecondary)
                } else {
                    Text("余量以学校为准").font(.caption2).foregroundStyle(Color.ctSecondary)
                    Spacer()
                }
                if chosenAlready {
                    Text("已在学校选过这门课").font(.caption).foregroundStyle(Color.ctSecondary)
                } else if rank > 0 {
                    Button("第 \(rank) 志愿 · 移出") { center.removeChoice(offer) }.font(.subheadline).disabled(!idle)
                } else if let plan {
                    if plan.full {
                        Text("已排满 \(JwSelectionPolicy.shared.MAX_CHOICES) 个志愿").font(.caption).foregroundStyle(Color.ctSecondary)
                    } else {
                        Button("设为第 \(plan.choices.count + 1) 志愿") { center.addChoice(offer) }.buttonStyle(.bordered).disabled(!idle)
                    }
                } else {
                    Button("加入清单") { center.addChoice(offer) }.buttonStyle(.bordered).disabled(!idle)
                }
            }
        }
    }

    // MARK: 清单

    @ViewBuilder private var planList: some View {
        if !center.plans.isEmpty || !center.chosen.isEmpty {
            card {
                HStack {
                    Kicker(text: "WEEK · 一周预览")
                    Spacer()
                    legend(tone(.sage).bg, nil, "已选")
                    legend(accent.opacity(0.18), accent, "清单")
                    legend(Color.clear, tone(.danger).fg, "冲突")
                }
                let blocks = JwSelectionPlanner.shared.week(chosen: center.chosen, plans: center.plans)
                if blocks.isEmpty {
                    Text("已选和清单里还没有能画出来的上课时间。").font(.caption).foregroundStyle(Color.ctSecondary)
                } else {
                    SelectionWeekGrid(blocks: blocks, sage: tone(.sage), danger: tone(.danger).fg, accent: accent)
                }
                let unplaced = JwSelectionPlanner.shared.unplaced(chosen: center.chosen, plans: center.plans)
                if !unplaced.isEmpty {
                    Text("时间待定、没画进来：" + Array(Set(unplaced)).sorted().joined(separator: "、")).font(.caption).foregroundStyle(Color.ctSecondary)
                }
                Text("各周叠在一起画；只画每门课的第一志愿。").font(.caption2).foregroundStyle(Color.ctSecondary)
            }
        }
        if center.plans.isEmpty {
            Text("清单还是空的。去「找课」展开课程，挑一个教学班加进来；同一门课还能再排两个备选。").font(.subheadline).foregroundStyle(Color.ctSecondary)
        }
        ForEach(center.plans, id: \.key) { plan in planCard(plan) }
        if !center.plans.isEmpty { attemptPanel }
        if !center.logs.isEmpty {
            Kicker(text: "ACTIVITY · 本次记录")
            ForEach(Array(center.logs.enumerated()), id: \.offset) { _, line in Text(line).font(.caption).foregroundStyle(Color.ctSecondary) }
        }
    }

    private func legend(_ fill: Color, _ stroke: Color?, _ label: String) -> some View {
        HStack(spacing: 4) {
            RoundedRectangle(cornerRadius: 3).fill(fill).frame(width: 10, height: 10)
                .overlay(RoundedRectangle(cornerRadius: 3).stroke(stroke ?? Color.clear, lineWidth: 1))
            Text(label).font(.caption2).foregroundStyle(Color.ctSecondary)
        }
    }

    private func planCard(_ plan: JwSelectionPlan) -> some View {
        let attempt = center.results[plan.courseId]
        let result = attempt?.result
        let status: (String, SelectionTone) = {
            guard let result else { return ("待提交", .neutral) }
            if result.confirmed { return ("已选上", .sage) }
            if result.retryable { return ("已满 · 等空位", .ochre) }
            if result.uncertain { return ("待核实", .ochre) }
            return ("未成功", .danger)
        }()
        return card {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(plan.name).font(.headline)
                    Text("\(plan.credits.isEmpty ? "—" : plan.credits) 学分 · \(plan.choices.count) 个志愿").font(.caption).foregroundStyle(Color.ctSecondary)
                }
                Spacer()
                pill(status.0, status.1)
            }
            ForEach(Array(plan.choices.enumerated()), id: \.element.key) { i, offer in
                choiceRow(plan, offer, index: i, picked: result?.confirmed == true && attempt?.offer?.key == offer.key)
            }
            if let result {
                Text(result.confirmed ? result.message + "。到「我的」刷新一下，课表就会更新。" : result.message)
                    .font(.caption).foregroundStyle(result.confirmed ? tone(.sage).fg : Color.ctSecondary)
            } else if !plan.full {
                Text("在「找课」里还能给这门课再排 \(Int(JwSelectionPolicy.shared.MAX_CHOICES) - plan.choices.count) 个备选班，满了按顺序试。")
                    .font(.caption2).foregroundStyle(Color.ctSecondary)
            }
            HStack {
                Spacer()
                Button("移出清单") { center.removePlan(plan) }.disabled(!idle)
                if result?.confirmed != true {
                    Button("单独提交") { targets = [plan]; automatic = false; confirmation = true }
                        .buttonStyle(.bordered).disabled(!idle || !(result == nil || result?.retryable == true))
                }
            }
        }
    }

    private func choiceRow(_ plan: JwSelectionPlan, _ offer: JwSelectionOffer, index: Int, picked: Bool) -> some View {
        let seats: String? = offer.remaining.map { $0.intValue == 0 ? "已满" : "余量 \($0.intValue)" }
        let parts: [String?] = [offer.location.isEmpty ? nil : offer.location, seats]
        let meta = parts.compactMap { $0 }.joined(separator: " · ")
        return HStack(alignment: .top, spacing: 10) {
            Text("\(index + 1)").font(.caption.weight(.semibold))
                .foregroundStyle(index == 0 ? Color.white : Color.ctSecondary)
                .frame(width: 22, height: 22)
                .background(index == 0 ? accent : tone(.neutral).bg, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text("\(offer.teacher.isEmpty ? "老师待定" : offer.teacher) · \(offer.timeLabel.isEmpty ? "时间待定" : offer.timeLabel)").font(.subheadline)
                if !meta.isEmpty { Text(meta).font(.caption).foregroundStyle(Color.ctSecondary) }
                ForEach(center.clashes(offer), id: \.message) { clash in
                    Text("⚠ " + clash.message).font(.caption).foregroundStyle(tone(.danger).fg)
                }
                if picked { Text("✓ 选上的是这个班").font(.caption).foregroundStyle(tone(.sage).fg) }
            }
            Spacer(minLength: 0)
            if idle && plan.choices.count > 1 {
                if index > 0 {
                    Button { center.promote(offer) } label: { Image(systemName: "chevron.up") }.accessibilityLabel("提到第 \(index) 志愿")
                }
                Button { center.removeChoice(offer) } label: { Image(systemName: "xmark") }.accessibilityLabel("去掉这个志愿")
            }
        }
    }

    private var attemptPanel: some View {
        let pending = center.pendingPlans
        let interval = JwSelectionPolicy.shared.INTERVAL_SECONDS
        return card {
            if center.running {
                Kicker(text: "IN PROGRESS · 第 \(center.round) / \(JwSelectionPolicy.shared.MAX_ROUNDS) 轮")
                Text(center.countdown > 0 ? "下一轮 \(center.countdown) 秒后开始" : (center.status.isEmpty ? "正在提交…" : center.status)).font(.headline)
                ProgressView(value: center.countdown > 0 ? 1 - Double(center.countdown) / Double(interval) : 1)
                Text("尝试期间屏幕保持常亮；切走、返回或锁屏都会停下。").font(.caption).foregroundStyle(Color.ctSecondary)
                Button { center.stop() } label: { Text("停止后续尝试").frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent).tint(tone(.danger).fg)
            } else {
                Kicker(text: "AUTO TRY · 自动尝试")
                Text("名额满了也不怕：每 \(interval) 秒按清单再试一轮，第一志愿满了就试下一个，最多 \(JwSelectionPolicy.shared.MAX_ROUNDS) 轮。").font(.subheadline)
                Text("只有「名额已满」会继续等，其他异常立即停下；只在本页且 App 在前台时运行。").font(.caption).foregroundStyle(Color.ctSecondary)
                Button { targets = pending; automatic = true; confirmation = true } label: {
                    Text(pending.isEmpty ? "清单里的课都已处理" : "开始自动尝试 · \(pending.count) 门").frame(maxWidth: .infinity)
                }.buttonStyle(.borderedProminent).disabled(!idle || pending.isEmpty)
            }
        }
    }

    // MARK: 已选

    @ViewBuilder private var chosenList: some View {
        if !center.chosenNote.isEmpty { Text(center.chosenNote).font(.caption).foregroundStyle(Color.ctSecondary) }
        if center.chosen.isEmpty && center.chosenNote.isEmpty {
            Text("学校的已选列表是空的。").font(.subheadline).foregroundStyle(Color.ctSecondary)
        }
        ForEach(center.chosen, id: \.courseId) { item in
            card {
                HStack {
                    Text(item.name).font(.headline)
                    Spacer()
                    pill("\(item.credits.isEmpty ? "—" : item.credits) 学分", .neutral)
                }
                Text(item.timeLabel.isEmpty ? "上课时间待学校公布" : item.timeLabel).font(.subheadline)
                let meta = [item.teacher, item.location].filter { !$0.isEmpty }.joined(separator: " · ")
                if !meta.isEmpty { Text(meta).font(.caption).foregroundStyle(Color.ctSecondary) }
            }
        }
        Text("这里只读学校的已选列表。退课请到学校选课页面操作，徐小助不会自动退课。").font(.caption).foregroundStyle(Color.ctSecondary)
    }

    // MARK: 确认

    private var confirmSheet: some View {
        let clashing = targets.filter { !center.clashes($0.first).isEmpty }.count
        return NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    ForEach(targets, id: \.key) { plan in
                        VStack(alignment: .leading, spacing: 6) {
                            Text(plan.name).font(.headline)
                            ForEach(Array(plan.choices.enumerated()), id: \.element.key) { i, offer in
                                Text("\(i + 1). \(offer.summary)").font(.subheadline)
                            }
                        }
                    }
                    if clashing > 0 {
                        Text("其中 \(clashing) 门的第一志愿和已选或清单里的课时间冲突。").font(.caption).foregroundStyle(tone(.danger).fg)
                    }
                    Text(automatic
                         ? "将按清单顺序提交：每门课从第一志愿往下试，满了才试下一个；每轮间隔 \(JwSelectionPolicy.shared.INTERVAL_SECONDS) 秒，最多 \(JwSelectionPolicy.shared.MAX_ROUNDS) 轮。已有课程不会自动退选。"
                         : "将按志愿顺序向学校提交这门课（满了才试下一个）。已有课程不会自动退选。").font(.caption)
                    Button {
                        confirmation = false
                        if active && scenePhase == .active { center.execute(targets, automatic: automatic) }
                    } label: { Text("确认并开始").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent)
                }.padding(24)
            }.navigationTitle(automatic ? "确认自动选课" : "确认选课")
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("再看看") { confirmation = false } } }
        }.tint(accent)
    }
}

/// 一周预览：已选（实心）+ 清单第一志愿（描边），撞车的同一格并排画、红框。与安卓 WeekGrid 对齐。
private struct SelectionWeekGrid: View {
    let blocks: [JwSelectionBlock]
    let sage: (fg: Color, bg: Color)
    let danger: Color
    let accent: Color
    private let rowH: CGFloat = 14
    private let headerH: CGFloat = 18
    private let gutter: CGFloat = 18
    private static let dayNames = ["一", "二", "三", "四", "五", "六", "日"]

    private var days: Int { blocks.contains { $0.slot.weekday > 5 } ? 7 : 5 }
    private var periods: Int { min(14, max(10, blocks.map { Int($0.slot.end) }.max() ?? 10)) }

    var body: some View {
        GeometryReader { geo in
            let colW = (geo.size.width - gutter) / CGFloat(days)
            ZStack(alignment: .topLeading) {
                ForEach(0..<days, id: \.self) { d in
                    Text(Self.dayNames[d]).font(.caption2).foregroundStyle(Color.ctSecondary)
                        .frame(width: colW, height: headerH)
                        .offset(x: gutter + colW * CGFloat(d))
                    RoundedRectangle(cornerRadius: 6).fill(Color.ctTertiary.opacity(0.12))
                        .frame(width: colW - 2, height: rowH * CGFloat(periods))
                        .offset(x: gutter + colW * CGFloat(d) + 1, y: headerH)
                }
                ForEach(Array(stride(from: 1, through: periods, by: 2)), id: \.self) { p in
                    Text("\(p)").font(.system(size: 9)).foregroundStyle(Color.ctSecondary)
                        .frame(width: gutter, height: rowH, alignment: .leading)
                        .offset(y: headerH + rowH * CGFloat(p - 1))
                }
                ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                    blockView(block, colW: colW)
                }
            }
        }.frame(height: headerH + rowH * CGFloat(periods))
    }

    @ViewBuilder private func blockView(_ b: JwSelectionBlock, colW: CGFloat) -> some View {
        let slot = b.slot
        let start = Int(slot.start)
        if Int(slot.weekday) <= days && start <= periods {
            let end = min(Int(slot.end), periods)
            // 同一格里撞车的课并排画（已选在左），不然后画的会把先画的整个盖住
            let group = blocks.filter { $0.slot.weekday == slot.weekday && $0.slot.start <= slot.end && slot.start <= $0.slot.end }
                .sorted { ($0.queued ? 1 : 0, $0.name) < ($1.queued ? 1 : 0, $1.name) }
            let lanes = min(3, max(1, group.count))
            let lane = min(lanes - 1, group.firstIndex { $0 === b } ?? 0)
            let laneW = (colW - 4) / CGFloat(lanes)
            let shape = RoundedRectangle(cornerRadius: 5)
            Text(b.name).font(.system(size: 9)).lineLimit(3)
                .foregroundStyle(b.queued ? accent : sage.fg)
                .padding(.horizontal, 3).padding(.vertical, 2)
                .frame(width: laneW - (lanes > 1 ? 1 : 0), height: rowH * CGFloat(end - start + 1) - 2, alignment: .topLeading)
                .background(b.queued ? accent.opacity(0.18) : sage.bg, in: shape)
                .overlay(shape.stroke(b.clash ? danger : (b.queued ? accent : Color.clear), lineWidth: b.clash ? 1.5 : 1))
                .offset(x: gutter + colW * CGFloat(Int(slot.weekday) - 1) + 2 + laneW * CGFloat(lane),
                        y: headerH + rowH * CGFloat(start - 1) + 1)
        }
    }
}

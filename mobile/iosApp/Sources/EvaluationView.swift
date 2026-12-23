import SwiftUI
import SharedCore

/// 协议与问卷校验共用 Kotlin 核心，草稿仅保存在本次工具的内存中。
/// 2026-11-27 改版（和安卓 EvaluationScreen 同一结构）：总览进度 + 按状态分组的列表、每题一排分段按钮、底栏保存 / 提交 / 下一位。
@MainActor
final class EvaluationCenter: ObservableObject {
    @Published var workspace: JwEvaluationWorkspace?
    @Published var forms: [String: JwEvaluationForm] = [:]
    @Published var answers: [String: [String: String]] = [:]
    @Published var comments: [String: String] = [:]
    @Published var notices: [String: String] = [:]
    @Published var finished: Set<String> = []
    @Published var blocked: Set<String> = []
    @Published var selected: String?
    @Published var busy = false
    @Published var message = ""
    @Published var progress = ""
    private var stopped = false
    private let session = JwProtocolSession.shared

    var courses: [JwEvaluationCourse] { workspace?.courses ?? [] }
    var ready: [JwEvaluationCourse] {
        courses.filter { !$0.submitted && !finished.contains($0.key) && !blocked.contains($0.key) && validation($0.key).isEmpty }
    }
    func halt() { stopped = true }
    func isDone(_ course: JwEvaluationCourse) -> Bool { course.submitted || finished.contains(course.key) }
    /// 提交完接着评的下一位（还没提交的第一位）。
    func next(after key: String) -> JwEvaluationCourse? { courses.first { $0.key != key && !isDone($0) } }
    func validation(_ key: String) -> String {
        forms[key]?.validation(answers: answers[key] ?? [:], comment: comments[key] ?? "") ?? "请先读取问卷"
    }
    private func request<T>(_ invoke: (@escaping (T?, Error?) -> Void) -> Void) async throws -> T {
        try await withCheckedThrowingContinuation { continuation in
            invoke { value, error in
                if let error { continuation.resume(throwing: error) }
                else if let value { continuation.resume(returning: value) }
                else { continuation.resume(throwing: NSError(domain: "Evaluation", code: 1,
                    userInfo: [NSLocalizedDescriptionKey: "学校未返回评教数据"])) }
            }
        }
    }
    private func action(_ block: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true; stopped = false; message = ""
        Task {
            defer { busy = false; progress = "" }
            do { try await block() }
            catch { message = jwErrorText(error) }
        }
    }
    func connect() {
        action { [self] in
            workspace = nil; selected = nil; forms = [:]; answers = [:]; comments = [:]
            notices = [:]; finished = []; blocked = []
            workspace = try await request { done in
                session.client.openEvaluation(baseUrl: session.baseUrl, saved: session.savedCredentials(), completionHandler: done)
            }
            if courses.isEmpty { message = "学校当前没有可评价的课程，开放时间请留意学校通知。" }
        }
    }
    private func load(_ course: JwEvaluationCourse) async throws {
        guard let workspace else { return }
        let form: JwEvaluationForm = try await request { done in
            session.client.evaluationQuestions(workspace: workspace, course: course, completionHandler: done)
        }
        forms[course.key] = form
        answers[course.key] = Dictionary(uniqueKeysWithValues: form.questions.map { ($0.key, $0.initial) })
        comments[course.key] = form.comment
        notices.removeValue(forKey: course.key)
    }
    func open(_ course: JwEvaluationCourse) {
        guard !busy else { return }
        selected = course.key
        if forms[course.key] == nil && !course.submitted && !finished.contains(course.key) {
            action { [self] in try await load(course) }
        }
    }
    func readAll() {
        action { [self] in
            for course in courses where !course.submitted && forms[course.key] == nil && !finished.contains(course.key) {
                if stopped { break }
                progress = "读取 \(course.name) · \(course.teacher)"
                do { try await load(course) }
                catch {
                    notices[course.key] = jwErrorText(error)
                    if (error as NSError).userInfo["KotlinException"] is JwLoginRequired { throw error }
                }
            }
        }
    }
    func fill(_ key: String, label: String) {
        guard !busy, let form = forms[key] else { return }
        answers[key] = form.fillEmpty(answers: answers[key] ?? [:], label: label)
    }
    func answer(_ key: String, question: String, value: String) {
        guard !busy else { return }
        var draft = answers[key] ?? [:]
        draft[question] = value
        answers[key] = draft
    }
    func applyToOthers(_ key: String) {
        guard !busy, validation(key).isEmpty, let source = forms[key] else { return }
        var count = 0
        for (targetKey, target) in forms where targetKey != key && !finished.contains(targetKey) && !blocked.contains(targetKey) {
            guard source.questions.count == target.questions.count else { continue }
            guard zip(source.questions, target.questions).allSatisfy({ from, to in
                from.title == to.title && from.options.map(\.label) == to.options.map(\.label)
            }) else { continue }
            var mapped: [String: String] = [:]
            for (from, to) in zip(source.questions, target.questions) {
                let value = answers[key]?[from.key] ?? ""
                let label = from.options.first { $0.id == value }?.label
                mapped[to.key] = to.written ? value : to.options.first { $0.label == label }?.id ?? ""
            }
            let comment = comments[key] ?? ""
            if target.validation(answers: mapped, comment: comment).isEmpty {
                answers[targetKey] = mapped; comments[targetKey] = comment; count += 1
            }
        }
        message = "已应用到 \(count) 份相同题目的问卷，请逐位老师检查后再提交。"
    }
    func write(_ keys: [String], submit: Bool) {
        action { [self] in
            guard let workspace else { return }
            for key in keys {
                let error = validation(key)
                if !error.isEmpty { message = error; return }
            }
            for key in keys {
                if stopped { message = "已停止后续操作，请检查每门课的结果。"; break }
                guard let form = forms[key] else { continue }
                progress = "\(submit ? "提交" : "保存") \(form.course.name) · \(form.course.teacher)"
                let result: JwEvaluationResult = try await request { done in
                    session.client.saveEvaluation(workspace: workspace, form: form, answers: answers[key] ?? [:],
                        comment: comments[key] ?? "", submit: submit, completionHandler: done)
                }
                notices[key] = result.message
                if result.uncertain { blocked.insert(key) }
                if result.confirmed {
                    if submit { finished.insert(key) }
                    else { try await load(form.course); notices[key] = result.message }
                }
                if !result.confirmed || result.uncertain { message = result.message; break }
            }
        }
    }
}

private enum ReviewState { case submitted, blocked, ready, filling, saved, empty }

struct EvaluationView: View {
    let active: Bool
    let onBack: () -> Void
    @StateObject private var center = EvaluationCenter()
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @State private var confirmKeys: [String] = []
    @State private var confirming = false
    @State private var refreshing = false
    @State private var showingLogin = false

    var body: some View {
        Group {
            if let key = center.selected { questionnaire(key) } else { overview }
        }
        .tint(accent)
        .onChange(of: active) { _, value in if !value { center.halt() } }
        .onChange(of: scenePhase) { _, value in if value != .active { center.halt() } }
        .onDisappear { center.halt() }
        .sheet(isPresented: $showingLogin) { JwLoginSheet(onDone: { center.connect() }) }
        .alert("重新读取学校状态？", isPresented: $refreshing) {
            Button("重新读取", role: .destructive) { center.connect() }
            Button("取消", role: .cancel) {}
        } message: { Text("将清除本机当前评教草稿，并重新读取学校保存及提交的状态。") }
        .alert("提交 \(confirmKeys.count) 份教学评价？", isPresented: $confirming) {
            Button("提交评价") { center.write(confirmKeys, submit: true) }
            Button("返回检查", role: .cancel) {}
        } message: {
            Text("请确认这些评价符合你的实际体验。提交后能否修改以学校规则为准。\n\n" +
                center.courses.filter { confirmKeys.contains($0.key) }.map { "\($0.name) · \($0.teacher)" }.joined(separator: "\n"))
        }
    }

    private func tone(_ t: ToolTone) -> (fg: Color, bg: Color) { toolTone(t, scheme: scheme, accent: accent) }

    private func pill(_ text: String, _ t: ToolTone) -> some View {
        let c = tone(t)
        return Text(text).font(.caption2).foregroundStyle(c.fg).lineLimit(1)
            .padding(.horizontal, 9).padding(.vertical, 3).background(c.bg, in: Capsule())
    }

    private func state(_ course: JwEvaluationCourse) -> ReviewState {
        if center.isDone(course) { return .submitted }
        if center.blocked.contains(course.key) { return .blocked }
        if let form = center.forms[course.key] {
            if center.validation(course.key).isEmpty { return .ready }
            if form.answered(answers: center.answers[course.key] ?? [:]) > 0 { return .filling }
        }
        return course.saved ? .saved : .empty
    }

    // MARK: 总览

    private var overview: some View {
        let courses = center.courses
        let done = courses.filter { center.isDone($0) }
        let todo = courses.filter { !center.isDone($0) }
        let ready = todo.filter { state($0) == .ready }.count
        return ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 12) {
                HStack {
                    Button { center.halt(); onBack() } label: { Image(systemName: "arrow.left").padding(8) }.accessibilityLabel("返回小工具")
                    Spacer()
                    if center.workspace != nil {
                        Button { refreshing = true } label: { Image(systemName: "arrow.clockwise").padding(8) }
                            .disabled(center.busy).accessibilityLabel("重新读取，清除本地草稿")
                    }
                }
                VStack(alignment: .leading, spacing: 6) {
                    Kicker(text: "TEACHING REVIEW · 教学评价")
                    Text("回顾这学期的课堂").font(.system(.title, design: .serif))
                }
                VStack(alignment: .leading, spacing: 10) {
                    if center.workspace == nil {
                        Kicker(text: "BEFORE YOU BEGIN · 开始之前")
                        Text("登录一次，沿用教务身份").font(.title3.weight(.semibold))
                        Text("读取本学期要评的课程和老师。每位老师至少有一项选非优秀，请按真实感受填写。").font(.subheadline)
                        HStack(spacing: 10) {
                            Button("读取评教课程") { center.connect() }.buttonStyle(.borderedProminent).disabled(center.busy)
                            Button("教务登录") { showingLogin = true }.disabled(center.busy)
                        }
                    } else {
                        HStack(alignment: .lastTextBaseline, spacing: 4) {
                            Text("\(done.count)").font(.system(size: 34, weight: .semibold))
                            Text("/ \(courses.count) 位老师已提交").font(.headline)
                        }
                        progressBar(total: courses.count, done: done.count, ready: ready)
                        HStack(spacing: 14) {
                            legend(.sage, "已提交 \(done.count)")
                            legend(.clay, "可提交 \(ready)")
                            legend(.neutral, "待填写 \(todo.count - ready)")
                        }
                        Text(todo.isEmpty ? "全部评完了，辛苦啦。" : "每位老师至少一项选非优秀，请按真实感受填写。")
                            .font(.caption).foregroundStyle(Color.ctSecondary)
                        HStack(spacing: 10) {
                            if ready > 0 {
                                Button("提交 \(ready) 份") { confirmKeys = center.ready.map(\.key); confirming = true }
                                    .buttonStyle(.borderedProminent).disabled(center.busy || !active)
                            }
                            if todo.contains(where: { center.forms[$0.key] == nil && !center.blocked.contains($0.key) }) {
                                Button("读取全部问卷") { center.readAll() }.buttonStyle(.bordered).disabled(center.busy)
                            }
                        }
                    }
                }.padding(20).frame(maxWidth: .infinity, alignment: .leading).heroCard()
                if center.busy { busyRow }
                if !center.message.isEmpty { Text(center.message).font(.subheadline).foregroundStyle(tone(.danger).fg) }
                if !todo.isEmpty {
                    Kicker(text: "待完成 · \(todo.count)").padding(.top, 6)
                    courseList(todo)
                }
                if !done.isEmpty {
                    Kicker(text: "已提交 · \(done.count)").padding(.top, 6)
                    courseList(done)
                }
                if center.workspace != nil && courses.isEmpty && !center.busy {
                    Text("学校当前没有可评价的课程，开放时间请留意学校通知。").foregroundStyle(Color.ctSecondary)
                }
            }.padding(.horizontal, 20).padding(.top, 14).padding(.bottom, 24 + tabClearance)
        }
    }

    private func progressBar(total: Int, done: Int, ready: Int) -> some View {
        GeometryReader { geo in
            let width = geo.size.width
            let unit = total > 0 ? width / CGFloat(total) : 0
            ZStack(alignment: .leading) {
                Capsule().fill(tone(.neutral).bg)
                HStack(spacing: 0) {
                    Rectangle().fill(tone(.sage).fg).frame(width: unit * CGFloat(done))
                    Rectangle().fill(tone(.clay).fg.opacity(0.75)).frame(width: unit * CGFloat(ready))
                }.clipShape(Capsule())
            }
        }.frame(height: 8)
    }

    private func legend(_ t: ToolTone, _ text: String) -> some View {
        HStack(spacing: 6) {
            Circle().fill(t == .neutral ? Color.ctSecondary.opacity(0.6) : tone(t).fg).frame(width: 8, height: 8)
            Text(text).font(.caption).foregroundStyle(Color.ctSecondary)
        }
    }

    private var busyRow: some View {
        VStack(alignment: .leading, spacing: 4) {
            ProgressView().frame(maxWidth: .infinity, alignment: .leading)
            HStack {
                Text(center.progress.isEmpty ? "正在连接学校教务系统…" : center.progress).font(.caption)
                Spacer()
                Button("停止") { center.halt() }.font(.caption)
            }
        }
    }

    private func courseList(_ list: [JwEvaluationCourse]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(list.enumerated()), id: \.element.key) { index, course in
                if index > 0 { Hairline().padding(.leading, 66) }
                courseRow(course)
            }
        }.contentCard(cornerRadius: CT.radiusLg)
    }

    private func courseRow(_ course: JwEvaluationCourse) -> some View {
        let s = state(course)
        let form = center.forms[course.key]
        let label: String
        let t: ToolTone
        switch s {
        case .submitted: label = "已提交"; t = .sage
        case .blocked: label = "待核实"; t = .danger
        case .ready: label = "可提交"; t = .clay
        case .filling: label = "已填 \(form?.answered(answers: center.answers[course.key] ?? [:]) ?? 0)/\(form?.questions.count ?? 0)"; t = .ochre
        case .saved: label = "已保存 · 未提交"; t = .ochre
        case .empty: label = "未填"; t = .neutral
        }
        let c = tone(t)
        return Button { center.open(course) } label: {
            HStack(spacing: 12) {
                ZStack {
                    Circle().fill(c.bg)
                    if s == .submitted { Image(systemName: "checkmark").font(.footnote.weight(.semibold)).foregroundStyle(c.fg) }
                    else { Text(String(course.teacher.prefix(1)).isEmpty ? "师" : String(course.teacher.prefix(1))).font(.subheadline.weight(.semibold)).foregroundStyle(c.fg) }
                }.frame(width: 38, height: 38)
                VStack(alignment: .leading, spacing: 2) {
                    Text(course.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                        .foregroundStyle(s == .submitted ? Color.ctSecondary : Color.primary)
                    Text(course.teacher).font(.caption).foregroundStyle(Color.ctSecondary)
                    if let notice = center.notices[course.key] { Text(notice).font(.caption2).foregroundStyle(tone(.danger).fg).lineLimit(2) }
                }
                Spacer(minLength: 4)
                pill(label, t)
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(Color.ctSecondary)
            }.padding(.horizontal, 16).padding(.vertical, 12).contentShape(Rectangle())
        }.buttonStyle(.plain).disabled(center.busy)
    }

    // MARK: 问卷

    private func questionnaire(_ key: String) -> some View {
        let course = center.courses.first { $0.key == key }
        let form = center.forms[key]
        let done = course.map { center.isDone($0) } ?? false
        let editable = active && !center.busy && !done && !center.blocked.contains(key) && form != nil
        let answers = center.answers[key] ?? [:]
        let position = (center.courses.firstIndex { $0.key == key } ?? 0) + 1
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 4) {
                    Button { center.selected = nil } label: { Image(systemName: "arrow.left").padding(8) }.accessibilityLabel("返回评教列表")
                    Kicker(text: "第 \(position) / \(center.courses.count) 位")
                    Spacer()
                }
                if let course {
                    Text(course.name).font(.system(.title2, design: .serif))
                    Text(course.teacher).font(.headline).foregroundStyle(Color.ctSecondary)
                }
                if center.busy { busyRow }
                if let form {
                    HStack(spacing: 8) {
                        if editable {
                            Button("空项填优秀") { center.fill(key, label: "优秀") }.buttonStyle(.bordered)
                            Button("空项填良好") { center.fill(key, label: "良好") }.buttonStyle(.bordered)
                        }
                        Spacer()
                        if form.hasNonExcellent(answers: answers) { pill("✓ 有非优秀项", .sage) } else { pill("需一项非优秀", .ochre) }
                    }.font(.subheadline)
                    ForEach(Array(form.questions.enumerated()), id: \.element.key) { index, q in
                        questionCard(index + 1, q, answer: answers[q.key] ?? "", editable: editable) { center.answer(key, question: q.key, value: $0) }
                    }
                    if form.commentEnabled {
                        let comment = center.comments[key] ?? ""
                        VStack(alignment: .leading, spacing: 6) {
                            Text(form.commentRequired ? "想对老师说的话 *" : "想对老师说的话（选填）").font(.subheadline.weight(.semibold))
                            TextField("写下你的实际体验", text: Binding(get: { center.comments[key] ?? "" }, set: { if editable { center.comments[key] = $0 } }), axis: .vertical)
                                .lineLimit(3...6).textFieldStyle(.roundedBorder).disabled(!editable)
                            HStack {
                                Text(form.commentRequired ? "至少 \(form.commentMin) 字" : "")
                                Spacer()
                                Text("\(comment.count) / \(form.commentMax)")
                            }.font(.caption).foregroundStyle(Color.ctSecondary)
                        }.padding(14).contentCard(cornerRadius: CT.radiusMd)
                    }
                    if let notice = center.notices[key] { Text(notice).font(.caption).foregroundStyle(Color.ctSecondary) }
                    if editable && center.validation(key).isEmpty && center.forms.count > 1 {
                        Button("把这份答案套用到其他题目相同的问卷") { center.applyToOthers(key) }.font(.subheadline)
                    }
                    if !center.message.isEmpty { Text(center.message).font(.caption).foregroundStyle(tone(.danger).fg) }
                } else if !center.busy {
                    Text(done ? "这位老师已经提交过了。" : center.notices[key] ?? "问卷暂时不可编辑，请返回列表重新读取。").foregroundStyle(Color.ctSecondary)
                }
            }.padding(.horizontal, 20).padding(.top, 14).padding(.bottom, 24)
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) { bottomBar(key, course: course, form: form, done: done, editable: editable) }
    }

    /// 一道题：题号 + 题目，下面一排分段按钮。选「优秀」绿色、选其他档赭色。
    private func questionCard(_ number: Int, _ q: JwEvaluationQuestion, answer: String, editable: Bool, onAnswer: @escaping (String) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 9) {
            HStack(alignment: .firstTextBaseline, spacing: 0) {
                Text("\(number)").font(.subheadline.weight(.semibold)).foregroundStyle(accent.ctAsTextAccent).frame(width: 22, alignment: .leading)
                Text(q.title + (q.required ? "" : "（选填）")).font(.subheadline)
            }
            if q.written {
                TextField("填写评价", text: Binding(get: { answer }, set: { onAnswer($0) }), axis: .vertical)
                    .textFieldStyle(.roundedBorder).disabled(!editable)
            } else if q.options.count <= 5 && q.options.allSatisfy({ $0.label.count <= 4 }) {
                HStack(spacing: 6) { ForEach(q.options, id: \.id) { o in segment(o, selected: o.id == answer, editable: editable) { onAnswer(o.id) } } }
            } else {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 88), spacing: 6)], spacing: 6) {
                    ForEach(q.options, id: \.id) { o in segment(o, selected: o.id == answer, editable: editable) { onAnswer(o.id) } }
                }
            }
        }.padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading).contentCard(cornerRadius: CT.radiusMd)
    }

    private func segment(_ option: JwEvaluationOption, selected: Bool, editable: Bool, action: @escaping () -> Void) -> some View {
        let fg = tone(option.excellent ? .sage : .ochre).fg
        return Button(action: action) {
            Text(option.label).font(.subheadline.weight(selected ? .semibold : .regular)).lineLimit(1).minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity).frame(height: 36)
                .foregroundStyle(selected ? CT.contentSolid(scheme) : Color.ctSecondary)
                .background(selected ? fg : tone(.neutral).bg, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }.buttonStyle(.plain).disabled(!editable)
    }

    /// 固定在底部：进度 / 卡在哪一条，保存、提交；提交完是「下一位」。铺到屏幕底，悬浮标签栏后面不透出题目。
    private func bottomBar(_ key: String, course: JwEvaluationCourse?, form: JwEvaluationForm?, done: Bool, editable: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if done || form == nil {
                HStack {
                    Text(done ? "✓ 这位老师已提交" : "问卷还没读到").font(.subheadline)
                        .foregroundStyle(done ? tone(.sage).fg : Color.ctSecondary)
                    Spacer()
                    if let next = center.next(after: key) {
                        Button("下一位 · \(next.teacher)") { center.open(next) }.buttonStyle(.borderedProminent).disabled(center.busy)
                    } else {
                        Button("回到列表") { center.selected = nil }.buttonStyle(.borderedProminent)
                    }
                }
            } else if let form {
                let validation = center.validation(key)
                let hint = validation.isEmpty ? "可以提交了" : (validation.contains("非优秀") ? "还要有一项选非优秀" : validation)
                HStack {
                    Text("已选 \(form.answered(answers: center.answers[key] ?? [:])) / \(form.questions.count)").font(.subheadline.weight(.semibold))
                    Spacer()
                    Text(hint).font(.caption).lineLimit(1).foregroundStyle(validation.isEmpty ? tone(.sage).fg : Color.ctSecondary)
                }
                HStack(spacing: 10) {
                    Button { center.write([key], submit: false) } label: { Text("先保存").frame(maxWidth: .infinity) }.buttonStyle(.bordered)
                    Button { confirmKeys = [key]; confirming = true } label: { Text("提交这位").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent)
                }.disabled(!editable || !validation.isEmpty)
            }
        }
        .padding(.horizontal, 20).padding(.top, 12).padding(.bottom, 12 + tabClearance)
        .background(CT.contentSolid(scheme), in: UnevenRoundedRectangle(topLeadingRadius: 20, topTrailingRadius: 20, style: .continuous))
        .overlay(alignment: .top) { Hairline() }
        .shadow(color: .black.opacity(scheme == .dark ? 0 : 0.06), radius: 8, y: -2)
    }
}

import SwiftUI
import SharedCore

/// 与安卓共用协议、班级课表解析和校历校验；只在确认保存后写组织/朋友列表。
/// 按班级保存成功后不在本页堆结果，交给 onSaved 离开本页（不传就当「完成」）。
struct MemberImportView: View {
    let onDone: () -> Void
    var saveLabel = "保存班级课表"
    var onSaved: ((MemberScanOutcome) -> Void)? = nil
    let onImported: (OrgMember) -> MemberScanOutcome
    @State private var scan = false

    var body: some View {
        VStack(spacing: 8) {
            Picker("导入方式", selection: $scan) {
                Text("按班级导入").tag(false)
                Text("扫描个人二维码").tag(true)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            if scan {
                MemberScanView(onDone: onDone, onScanned: onImported)
            } else {
                ClassTimetableImportView(saveLabel: saveLabel, onSaved: onSaved ?? { _ in onDone() }, onImported: onImported)
            }
        }
    }
}

/// 智能单页「按班级导入」（与安卓 ClassTimetableImport 同一套交互）：筛选条件选完自动联动
/// 加载专业和班级（不再手动点「读取专业 / 查找班级」），点班级弹出确认卡（预览 + 备注 + 保存）；
/// 选过一次会记住筛选。以前预览和结果接在长表单最下面，点了看着像没反应。
private struct ClassTimetableImportView: View {
    @Environment(\.themeAccent) private var accent
    let saveLabel: String
    let onSaved: (MemberScanOutcome) -> Void
    let onImported: (OrgMember) -> MemberScanOutcome
    @State private var options: JwClassOptions?
    @State private var year: Int32 = 2026
    @State private var term: Int32 = 1
    @State private var department = ""
    @State private var grade = ""
    @State private var campus = ""
    @State private var majors: [JwClassOption] = []
    @State private var major = ""
    @State private var classes: [JwClassOption] = []
    @State private var selected = ""
    @State private var search = ""
    @State private var name = ""
    @State private var preview: JwClassSchedule?
    @State private var busy = false
    @State private var message = ""
    @State private var sheetOpen = false
    @State private var previewError = ""
    @State private var saveError = ""
    // 保存成功先关确认卡，等它收起（onDismiss）再离开本页，避免两层弹窗同时收起互相打断。
    @State private var savedOutcome: MemberScanOutcome?
    @State private var alive = false
    // 自动联动去抖：记住上次「程序设值」时的筛选，程序改筛选不再触发一次加载，只有用户改才加载。
    @State private var appliedBase = ""
    @State private var appliedMajor = ""
    @State private var pendingMajor = ""
    private var session: JwProtocolSession { .shared }
    private var baseSig: String { "\(year)|\(term)|\(department)|\(grade)|\(campus)" }
    private var query: JwClassQuery {
        JwClassQuery(year: year, semester: term, grade: grade, department: department, major: major, campus: campus)
    }

    var body: some View {
        Form {
            Section {
                Text("用你自己的教务登录会话查询，无需对方扫码。保存的是班级安排，可能不含个人选修、重修或分组差异。")
                    .font(.footnote)
                if busy { ProgressView("正在读取…") }
                if !message.isEmpty { Text(message).foregroundStyle(.red).font(.footnote) }
            } header: { Text("从教务查询班级课表") }
            if let options {
                Section("筛选条件") {
                    Picker("学年", selection: $year) {
                        ForEach(options.years, id: \.id) { option in
                            Text(option.label).tag(Int32(option.id) ?? year)
                        }
                    }
                    Picker("学期", selection: $term) {
                        Text("第1学期").tag(Int32(1)); Text("第2学期").tag(Int32(2))
                    }
                    choice("院系", options.departments, $department)
                    choice("入学年级", options.grades, $grade)
                    if !options.campuses.isEmpty {
                        Picker("校区", selection: $campus) {
                            Text("全部校区").tag("")
                            ForEach(options.campuses, id: \.id) { Text($0.label).tag($0.id) }
                        }
                    }
                    if !majors.isEmpty { choice("专业", majors, $major) }
                }
                .disabled(busy)
                if !classes.isEmpty {
                    Section("选择班级") {
                        TextField("搜索班级名称", text: $search)
                        let matches = classes.filter { search.isEmpty || $0.label.localizedCaseInsensitiveContains(search.trimmingCharacters(in: .whitespaces)) }
                        if matches.isEmpty { Text("没有匹配的班级").foregroundStyle(.secondary) }
                        ForEach(matches, id: \.id) { item in
                            Button {
                                openClass(item)
                            } label: {
                                HStack {
                                    Text(item.label).foregroundStyle(selected == item.id ? accent.ctAsTextAccent : Color.primary)
                                    Spacer()
                                    if selected == item.id { Image(systemName: "checkmark").foregroundStyle(accent.ctAsTextAccent) }
                                }
                            }
                        }
                    }
                    .disabled(busy)
                }
            } else {
                Section {
                    Button("重新读取查询条件", action: loadOptions).disabled(busy)
                    Text("请先在“我的”页面登录教务，再回来读取班级查询条件。")
                        .font(.footnote)
                }
            }
        }
        .sheet(isPresented: $sheetOpen, onDismiss: {
            if let done = savedOutcome { savedOutcome = nil; onSaved(done) }
        }) {
            ClassConfirmSheet(
                label: classes.first(where: { $0.id == selected })?.label ?? "",
                schedule: preview, loading: busy, error: previewError,
                name: $name, saveError: saveError, saveLabel: saveLabel,
                onRetry: loadSchedule, onSave: save
            )
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .onChange(of: name) { _, _ in saveError = "" }
        .onAppear { alive = true; if options == nil { loadOptions() } }
        .onDisappear { alive = false }
        .onChange(of: department) { _, _ in loadMajorsIfNeeded() }
        .onChange(of: grade) { _, _ in loadMajorsIfNeeded() }
        .onChange(of: year) { _, _ in loadMajorsIfNeeded() }
        .onChange(of: term) { _, _ in loadMajorsIfNeeded() }
        .onChange(of: campus) { _, _ in loadMajorsIfNeeded() }
        .onChange(of: major) { _, _ in loadClassesIfNeeded() }
    }

    private func choice(_ title: String, _ values: [JwClassOption], _ selection: Binding<String>) -> some View {
        Picker(title, selection: selection) {
            ForEach(values, id: \.id) { Text($0.label).tag($0.id) }
        }
    }

    // 只有用户改了筛选才联动；程序设值（appliedBase/appliedMajor 已对齐）不重复加载。
    private func loadMajorsIfNeeded() {
        guard options != nil, !busy, baseSig != appliedBase else { return }
        loadMajors()
    }
    private func loadClassesIfNeeded() {
        guard options != nil, !busy, !major.isEmpty, major != appliedMajor else { return }
        loadClasses()
    }

    private func clearMajors() { majors = []; major = ""; appliedMajor = ""; clearClasses() }
    private func clearClasses() { classes = []; selected = ""; preview = nil; search = "" }
    private func begin() -> Bool {
        guard !busy else { return false }
        busy = true; message = ""; return true
    }

    private func loadOptions() {
        guard begin() else { return }
        session.client.classOptions(baseUrl: session.baseUrl, saved: session.savedCredentials()) { result, error in
            DispatchQueue.main.async {
                guard alive else { return }; busy = false
                if let error { message = jwErrorText(error); return }
                guard let result else { message = "学校未返回查询条件"; return }
                options = result
                let remembered = JwClassQuery.companion.decode(text: sharedStore.current.settings.jwLastClassQuery)
                year = (remembered?.year).flatMap { $0 > 0 ? $0 : nil } ?? result.term.year
                term = remembered?.semester ?? result.term.semester
                department = result.departments.first(where: { $0.id == remembered?.department })?.id ?? result.departments.first?.id ?? ""
                grade = result.grades.first(where: { $0.id == remembered?.grade })?.id ?? result.grades.first?.id ?? ""
                campus = result.campuses.first(where: { $0.id == remembered?.campus })?.id ?? ""
                pendingMajor = remembered?.major ?? ""
                appliedBase = baseSig; appliedMajor = ""   // 以上都是程序设值，别触发 onChange 再次加载
                loadMajors()
            }
        }
    }

    private func loadMajors() {
        guard begin() else { return }
        clearMajors(); appliedBase = baseSig
        session.client.classMajors(baseUrl: session.baseUrl, query: query, saved: session.savedCredentials()) { result, error in
            DispatchQueue.main.async {
                guard alive else { return }; busy = false
                if let error { message = jwErrorText(error); return }
                let list = result ?? []
                majors = list
                if list.isEmpty { message = "该院系和年级未返回专业，请调整条件"; return }
                let chosen = list.first(where: { $0.id == pendingMajor })?.id ?? list.first?.id ?? ""
                pendingMajor = ""
                appliedMajor = chosen; major = chosen   // 先对齐 appliedMajor，再设 major，避免 onChange 重复加载
                loadClasses()
            }
        }
    }

    private func loadClasses() {
        guard begin() else { return }
        clearClasses(); appliedMajor = major
        session.client.classNames(baseUrl: session.baseUrl, query: query, saved: session.savedCredentials()) { result, error in
            DispatchQueue.main.async {
                guard alive else { return }; busy = false
                if let error { message = jwErrorText(error); return }
                classes = result ?? []
                if classes.isEmpty { message = "没有找到班级，请调整筛选条件" }
            }
        }
    }

    // 卡片先弹出来（转圈），课表读到后再填内容；同一个班已经读好就直接再弹，不重复请求教务。
    private func openClass(_ item: JwClassOption) {
        if selected == item.id, preview != nil { sheetOpen = true; return }
        guard !busy else { return }
        // 换了班级，上一个班填的备注不能带过来。
        if selected != item.id { name = "" }
        selected = item.id; saveError = ""
        sheetOpen = true
        loadSchedule()
    }

    private func loadSchedule() {
        guard begin() else { return }
        preview = nil; previewError = ""
        session.client.classSchedule(baseUrl: session.baseUrl, query: query, classId: selected, saved: session.savedCredentials()) { result, error in
            DispatchQueue.main.async {
                guard alive else { return }; busy = false
                if let error { previewError = jwErrorText(error); return }
                preview = result
            }
        }
    }

    private func save() {
        guard let preview, !busy, !(preview.courses.isEmpty && preview.timeUnconfirmed.isEmpty) else { return }
        let result = onImported(preview.member(name: String(name.prefix(40)), semester: sharedStore.current.semester))
        guard result.success else { saveError = "\(result.title)：\(result.message)"; return }
        sharedStore.setLastClassQuery(encoded: query.encoded())
        savedOutcome = result
        sheetOpen = false
    }
}

/// 点班级后弹出的确认卡（与安卓 ClassConfirmSheet 同一套）：先给门数 / 周数，课程默认收起；
/// 备注和保存按钮都在卡片里，键盘弹出时跟着上移，不用再往下找。
private struct ClassConfirmSheet: View {
    @Environment(\.themeAccent) private var accent
    let label: String
    let schedule: JwClassSchedule?
    let loading: Bool
    let error: String
    @Binding var name: String
    let saveError: String
    let saveLabel: String
    let onRetry: () -> Void
    let onSave: () -> Void
    @State private var showCourses = false

    var body: some View {
        Form {
            Section {
                Text(schedule?.className ?? label).font(.title3.weight(.semibold))
                if let schedule {
                    Text("\(schedule.term.label) · \(schedule.courses.count) 门课" +
                         (schedule.timeUnconfirmed.isEmpty ? "" : " · \(schedule.timeUnconfirmed.count) 项时间待确认") +
                         " · 共 \(schedule.totalWeeks) 周")
                        .font(.subheadline).foregroundStyle(.secondary)
                } else if !error.isEmpty {
                    Text(error).foregroundStyle(.red).font(.footnote)
                    Button("重试", action: onRetry).disabled(loading)
                } else {
                    ProgressView("正在读取班级课表…")
                }
            }
            if let schedule {
                if schedule.courses.isEmpty && schedule.timeUnconfirmed.isEmpty {
                    Section { Text("本学期暂无课程，未保存空课表").font(.footnote) }
                } else {
                    Section {
                        DisclosureGroup(isExpanded: $showCourses) {
                            Text("开学 \(schedule.startDate)（第一周周一）· 作息沿用本机设置，此课表仅作班级参考，不保证个人空闲。")
                                .font(.footnote).foregroundStyle(.secondary)
                            ForEach(schedule.courses, id: \.id) { course in
                                HStack(alignment: .top) {
                                    Text("周\(course.weekday)")
                                        .font(.caption).foregroundStyle(accent.ctAsTextAccent)
                                        .frame(width: 30, alignment: .leading)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(course.name)
                                        Text([course.periodText, course.weeksLabel, course.location].filter { !$0.isEmpty }.joined(separator: " · "))
                                            .font(.caption).foregroundStyle(.secondary)
                                    }
                                }.font(.footnote)
                            }
                            if !schedule.timeUnconfirmed.isEmpty {
                                Text("时间待确认 · \(schedule.timeUnconfirmed.count) 项")
                                    .font(.caption.weight(.semibold)).foregroundStyle(accent.ctAsTextAccent)
                                Text("这些安排只有周次，没有固定星期/节次，已保留内容和周次，不会编成每周固定课。")
                                    .font(.caption).foregroundStyle(.secondary)
                                ForEach(Array(schedule.timeUnconfirmed.enumerated()), id: \.offset) { _, item in
                                    HStack(alignment: .top) {
                                        Text("待定")
                                            .font(.caption).foregroundStyle(.secondary)
                                            .frame(width: 30, alignment: .leading)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(item.name)
                                            Text([item.weeksLabel, item.teacher, item.location, item.note]
                                                .filter { !$0.isEmpty }.joined(separator: " · "))
                                                .font(.caption).foregroundStyle(.secondary)
                                        }
                                    }.font(.footnote)
                                }
                            }
                        } label: {
                            Text(showCourses ? "收起课程" : "查看全部课程")
                        }
                    }
                    Section {
                        // 键盘上的「完成」直接保存，填完名字不用再收键盘找按钮。
                        TextField("姓名或备注（选填，不填就用班级名）", text: $name)
                            .submitLabel(.done)
                            .onSubmit(onSave)
                        Text("同班同名的班级课表会更新，个人扫码课表另行保留。")
                            .font(.footnote).foregroundStyle(.secondary)
                        if !saveError.isEmpty { Text(saveError).foregroundStyle(.red).font(.footnote) }
                        Button(saveLabel, action: onSave).disabled(loading)
                    }
                }
            }
        }
    }
}

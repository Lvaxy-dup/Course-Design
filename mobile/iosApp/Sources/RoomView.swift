import SwiftUI
import SharedCore

/// 工具页共用的语气色（和安卓 SelectionParts 的 Tone 同一组令牌）。评教页也用它。
enum ToolTone { case sage, ochre, danger, clay, neutral }

func toolTone(_ t: ToolTone, scheme: ColorScheme, accent: Color) -> (fg: Color, bg: Color) {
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

/// 空闲教室（2026-11-27 改版，和安卓 RoomModel 同一套规则）：打开自动读取筛选条件并按「今天 · 此刻起」查一次；
/// 换哪天 / 时段 / 楼 / 座位都立刻重查。只读查询，状态只在本机内存。
@MainActor
final class RoomCenter: ObservableObject {
    @Published var options: JwRoomOptions?
    @Published var scope: JwRoomScope?
    @Published var term = ""
    @Published var campus = ""
    @Published var weeks: [Int] = []
    @Published var days: [Int] = [(Calendar.current.component(.weekday, from: Date()) + 5) % 7 + 1]
    @Published var periods: [Int] = []
    @Published var building = ""
    @Published var category = ""
    @Published var subcategory = ""
    @Published var minSeats = ""
    @Published var maxSeats = ""
    @Published var name = ""
    @Published var subcategories: [JwRoomOption] = []
    @Published var rooms: [JwFreeRoom] = []
    @Published var total = 0
    @Published var searched: JwRoomQuery?
    @Published var busy = false
    @Published var message = ""
    /// 哪天：0 今天，1 明天，-1 自选周次星期
    @Published var day = 0
    /// 时段；nil = 自选节次
    @Published var slot: JwRoomSlot?
    private var page: Int32 = 0
    private var started = false
    private let session = JwProtocolSession.shared

    var query: JwRoomQuery {
        JwRoomQuery(termId: term, campusId: campus,
            weeks: weeks.map { KotlinInt(int: Int32($0)) }, days: days.map { KotlinInt(int: Int32($0)) },
            periods: periods.map { KotlinInt(int: Int32($0)) }, building: building, category: category,
            subcategory: subcategory, minSeats: minSeats, maxSeats: maxSeats, name: name)
    }
    var validation: String { JwRoomRules.shared.validation(query: query) }
    var custom: Bool { day < 0 || slot == nil }
    func invalidate() { rooms = []; total = 0; page = 0; searched = nil; message = "" }

    // MARK: 日期与时段

    private var semester: Semester { sharedStore.current.semester }
    private func date(_ offset: Int) -> Date { Calendar.current.date(byAdding: .day, value: offset, to: Date()) ?? Date() }
    private func iso(_ offset: Int) -> String {
        let f = DateFormatter(); f.calendar = Calendar(identifier: .gregorian); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        return f.string(from: date(offset))
    }
    func weekday(_ offset: Int) -> Int { (Calendar.current.component(.weekday, from: date(offset)) + 5) % 7 + 1 }
    /// 「今天 / 明天」对应的学期周次；学校这学期的周次里没有就是 nil。
    func weekFor(_ offset: Int) -> Int? {
        guard let week = semester.weekOfIso(isoDate: iso(offset))?.intValue,
              scope?.weeks.contains(where: { $0.intValue == week }) == true else { return nil }
        return Int(week)
    }
    func slotNamed(_ name: String) -> JwRoomSlot? { JwRoomPlanner.shared.SLOTS.first { $0.name == name } }
    func isNow(_ slot: JwRoomSlot) -> Bool { slot.name == "Now" }
    /// 某个时段对应学校的哪几节；明天没有「此刻起」。
    func periodsFor(_ slot: JwRoomSlot, day: Int? = nil) -> [Int] {
        let d = day ?? self.day
        guard let scope, !(isNow(slot) && d != 0) else { return [] }
        let all = scope.periods.compactMap { Int($0.id) }.map { KotlinInt(int: Int32($0)) }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "HH:mm"
        let time = d == 0 ? f.string(from: Date()) : "00:00"
        return JwRoomPlanner.shared.periodsAt(slot: slot, schoolPeriods: all, semester: semester, hhmm: time).map { Int($0.intValue) }
    }

    private func preset(day: Int, slot: JwRoomSlot?) -> Bool {
        guard day >= 0, let slot, let week = weekFor(day) else { return false }
        let p = periodsFor(slot, day: day)
        guard !p.isEmpty else { return false }
        self.day = day; self.slot = slot
        weeks = [week]; days = [weekday(day)]; periods = p
        invalidate()
        return true
    }
    /// 第一次打开：今天还有课就「今天 · 此刻起」，下课了就「明天 · 上午」。
    private func presetDefault() -> Bool {
        preset(day: 0, slot: slotNamed("Now")) || preset(day: 1, slot: slotNamed("Morning")) || preset(day: 0, slot: slotNamed("AllDay"))
    }

    // MARK: 请求

    private func request<T>(_ invoke: (@escaping (T?, Error?) -> Void) -> Void) async throws -> T {
        try await withCheckedThrowingContinuation { continuation in
            invoke { value, error in
                if let error { continuation.resume(throwing: error) }
                else if let value { continuation.resume(returning: value) }
                else { continuation.resume(throwing: NSError(domain: "Rooms", code: 1,
                    userInfo: [NSLocalizedDescriptionKey: "学校未返回教室数据"])) }
            }
        }
    }
    private func action(_ block: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true; message = ""
        Task {
            defer { busy = false }
            do { try await block() }
            catch { message = jwErrorText(error) }
        }
    }
    private func loadScope(term: String, campus: String) async throws {
        scope = nil; subcategories = []; invalidate()
        self.term = term; self.campus = campus
        weeks = []; periods = []; building = ""; category = ""; subcategory = ""; maxSeats = ""; name = ""
        scope = try await request { done in
            session.client.roomScope(baseUrl: session.baseUrl, term: term, campus: campus,
                saved: session.savedCredentials(), completionHandler: done)
        }
    }
    func start() { guard !started, options == nil else { return }; started = true; connect() }
    func connect() {
        action { [self] in
            options = nil; scope = nil; invalidate()
            let result: JwRoomOptions = try await request { done in
                session.client.roomOptions(baseUrl: session.baseUrl, saved: session.savedCredentials(), completionHandler: done)
            }
            options = result
            try await loadScope(term: result.selectedTerm, campus: result.selectedCampus)
            if presetDefault() { try await query(more: false) } else { day = -1; slot = nil }
        }
    }
    func selectScope(term: String? = nil, campus: String? = nil) {
        action { [self] in
            let keepDay = day, keepSlot = slot
            let target = term ?? self.term
            try await loadScope(term: target, campus: campus ?? self.campus)
            if preset(day: keepDay, slot: keepSlot) || (target == options?.selectedTerm && presetDefault()) { try await query(more: false) }
            else { day = -1; slot = nil }
        }
    }
    func selectCategory(_ id: String) {
        action { [self] in
            category = id; subcategory = ""; subcategories = []; invalidate()
            subcategories = try await request { done in
                session.client.roomSubcategories(baseUrl: session.baseUrl, category: id,
                    saved: session.savedCredentials(), completionHandler: done)
            }
        }
    }
    private func query(more: Bool) async throws {
        let target: JwRoomQuery
        if more {
            guard let searched else { return }
            target = searched
        } else { target = query }
        let error = JwRoomRules.shared.validation(query: target)
        guard error.isEmpty else { message = error; return }
        if !more { invalidate() }
        let next: Int32 = more ? page + 1 : 1
        let result: JwRoomPage = try await request { done in
            session.client.freeRooms(baseUrl: session.baseUrl, query: target, page: next,
                saved: session.savedCredentials(), completionHandler: done)
        }
        if more && (Int(result.total) != total || result.rooms.contains(where: { row in rooms.contains { $0.id == row.id } })) {
            message = "学校查询结果已变化，请重新查询"; return
        }
        rooms = more ? rooms + result.rooms : result.rooms
        total = Int(result.total); page = result.page; searched = target
    }
    func search(more: Bool = false) { action { [self] in try await query(more: more) } }

    /// 点「今天 / 明天」或「上午 / 下午…」：直接重查。
    func choose(day: Int? = nil, slot: JwRoomSlot? = nil) {
        guard !busy else { return }
        let d = day ?? max(self.day, 0)
        var s = slot ?? self.slot ?? slotNamed("AllDay")
        if let current = s, isNow(current), d != 0 { s = slotNamed("AllDay") }
        if preset(day: d, slot: s) { search() }
        else { message = weekFor(d) == nil ? "本机课表的开学日期和学校周次对不上，请在「更多条件」里自选周次" : "这个时段今天已经过去了，换一个试试" }
    }
    func setBuilding(_ id: String) { guard !busy else { return }; building = id; invalidate(); if validation.isEmpty { search() } }
    func setSeats(_ min: Int) { guard !busy else { return }; minSeats = min <= 0 ? "" : String(min); maxSeats = ""; invalidate(); if validation.isEmpty { search() } }
    func toggleWeek(_ value: Int) { weeks = weeks.contains(value) ? weeks.filter { $0 != value } : (weeks + [value]).sorted(); day = -1; slot = nil; invalidate() }
    func toggleDay(_ value: Int) { days = days.contains(value) ? days.filter { $0 != value } : (days + [value]).sorted(); day = -1; slot = nil; invalidate() }
    func togglePeriod(_ value: Int) { periods = periods.contains(value) ? periods.filter { $0 != value } : (periods + [value]).sorted(); slot = nil; invalidate() }
    func setPeriods(_ values: [Int]) { periods = values; slot = nil; invalidate() }
}

struct RoomView: View {
    let active: Bool
    let onBack: () -> Void
    @StateObject private var center = RoomCenter()
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @State private var more = false
    @State private var login = false
    private var enabled: Bool { active && !center.busy }
    private let weekdayNames = ["一", "二", "三", "四", "五", "六", "日"]

    var body: some View {
        ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 12) {
                HStack {
                    Button(action: onBack) { Image(systemName: "arrow.left").padding(8) }.accessibilityLabel("返回小工具")
                    Spacer()
                    Button { center.connect() } label: { Image(systemName: "arrow.clockwise").padding(8) }
                        .disabled(!enabled).accessibilityLabel("重新读取")
                }
                VStack(alignment: .leading, spacing: 6) {
                    Kicker(text: "FREE ROOMS · 空闲教室")
                    Text("找间空教室").font(.system(.title, design: .serif))
                }
                if let scope = center.scope { whenCard(scope) } else { startCard }
                if center.busy && center.scope != nil { ProgressView().frame(maxWidth: .infinity) }
                if !center.message.isEmpty && center.scope != nil {
                    Text(center.message).font(.subheadline).foregroundStyle(toolTone(.danger, scheme: scheme, accent: accent).fg)
                }
                if center.searched != nil { results }
            }.padding(.horizontal, 20).padding(.top, 14).padding(.bottom, 24 + tabClearance)
        }
        .tint(accent).scrollDismissesKeyboard(.interactively)
        .onAppear { if active { center.start() } }
        .onChange(of: active) { _, value in if value { center.start() } }
        .sheet(isPresented: $login) { JwLoginSheet(onDone: { center.connect() }) }
        .sheet(isPresented: $more) { moreSheet }
    }

    // MARK: 开始之前

    private var startCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Kicker(text: center.busy ? "LOADING · 正在读取学校的教室安排" : "BEFORE YOU BEGIN · 开始之前")
            Text(center.busy ? "马上就好" : "登录一次，沿用教务身份").font(.title3.weight(.semibold))
            if center.busy { ProgressView().frame(maxWidth: .infinity, alignment: .leading) }
            else {
                Text(center.message.isEmpty ? "打开就按「今天 · 此刻起」帮你查好空教室。先在 App 里登录教务。" : center.message)
                    .font(.subheadline)
                    .foregroundStyle(center.message.isEmpty ? Color.primary : toolTone(.danger, scheme: scheme, accent: accent).fg)
                HStack(spacing: 10) {
                    Button("读取空闲教室") { center.connect() }.buttonStyle(.borderedProminent).disabled(!enabled)
                    Button("教务登录") { login = true }.disabled(!enabled)
                }
            }
        }.padding(20).frame(maxWidth: .infinity, alignment: .leading).heroCard()
    }

    // MARK: 上面那张卡：校区 / 哪天 / 时段 / 楼 / 座位

    private func whenCard(_ scope: JwRoomScope) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            let campuses = center.options?.campuses ?? []
            if campuses.count > 1 {
                field("校区") { ForEach(campuses, id: \.id) { c in chip(c.name, selected: center.campus == c.id) { center.selectScope(campus: c.id) } } }
            }
            field("哪天") {
                ForEach([0, 1], id: \.self) { offset in
                    chip((offset == 0 ? "今天 周" : "明天 周") + weekdayNames[center.weekday(offset) - 1],
                         selected: center.day == offset, disabled: center.weekFor(offset) == nil) { center.choose(day: offset) }
                }
                chip("自选…", selected: center.day == -1, outlined: true) { more = true }
            }
            field("时段") {
                ForEach(JwRoomPlanner.shared.SLOTS, id: \.name) { s in
                    if !(center.isNow(s) && center.day != 0) {
                        // 选中的那个显示真正查过的节次（「此刻起」会随时间变）
                        let p = center.slot == s && !center.periods.isEmpty ? center.periods : center.periodsFor(s)
                        let range = p.isEmpty ? "" : " \(p.first!)" + (p.count > 1 ? "–\(p.last!)" : "")
                        chip(s.label + range, selected: center.slot == s, disabled: p.isEmpty || center.day < 0) { center.choose(slot: s) }
                    }
                }
            }
            if !scope.buildings.isEmpty {
                field("楼") {
                    chip("全部", selected: center.building.isEmpty) { center.setBuilding("") }
                    ForEach(scope.buildings, id: \.id) { b in chip(b.name, selected: center.building == b.id) { center.setBuilding(b.id) } }
                }
            }
            field("座位") {
                ForEach(JwRoomPlanner.shared.SEAT_STEPS.map { Int($0.intValue) }, id: \.self) { n in
                    chip(n == 0 ? "不限" : "\(n)+", selected: (Int(center.minSeats) ?? 0) == n && center.maxSeats.isEmpty) { center.setSeats(n) }
                }
            }
            HStack {
                Text(!center.weeks.isEmpty && !center.days.isEmpty && !center.periods.isEmpty
                     ? "\(scope.term.name) · 第\(center.query.timeLabel)" : "点「自选…」选周次、星期和节次")
                    .font(.caption).foregroundStyle(Color.ctSecondary).lineLimit(2)
                Spacer()
                Button("更多条件") { more = true }.font(.subheadline).disabled(!enabled)
            }.padding(.trailing, 16).padding(.top, 2)
            if center.custom {
                Button("按自选条件查询") { center.search() }.buttonStyle(.borderedProminent)
                    .disabled(!enabled || !center.validation.isEmpty).padding(.trailing, 16)
            }
        }.padding(.leading, 16).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading).heroCard()
    }

    /// 一行：左边小标签，右边横滑的选项。
    private func field<Content: View>(_ label: String, @ViewBuilder _ content: () -> Content) -> some View {
        HStack(spacing: 0) {
            Text(label).font(.caption).foregroundStyle(Color.ctSecondary).frame(width: 40, alignment: .leading)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) { content() }.padding(.trailing, 16).padding(.vertical, 3)
            }
        }
    }

    private func chip(_ text: String, selected: Bool, disabled: Bool = false, outlined: Bool = false, action: @escaping () -> Void) -> some View {
        let soft = toolTone(.neutral, scheme: scheme, accent: accent).bg
        return Button(action: action) {
            Text(text).font(.subheadline.weight(selected ? .semibold : .regular)).lineLimit(1)
                .padding(.horizontal, 14).padding(.vertical, 7)
                .foregroundStyle(selected ? Color.white : Color.primary)
                .background(selected ? accent : (outlined ? Color.clear : soft), in: Capsule())
                .overlay(Capsule().strokeBorder(outlined && !selected ? CT.contentCardStroke(scheme) : Color.clear, lineWidth: 1))
        }.buttonStyle(.plain).disabled(!enabled || disabled).opacity(disabled ? 0.45 : 1)
    }

    // MARK: 结果：按楼分组，一行三格

    @ViewBuilder
    private var results: some View {
        HStack(alignment: .lastTextBaseline) {
            Text("\(center.total)").font(.system(size: 30, weight: .semibold))
            Text("间空着").font(.headline)
            Spacer()
            if center.total > 0 { Text("已显示 \(center.rooms.count)").font(.caption).foregroundStyle(Color.ctSecondary) }
        }.padding(.top, 4)
        if center.rooms.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                Text("这个时段没查到空教室").font(.headline)
                Text("换个时间、换栋楼，或者把座位要求放宽一点试试。").font(.caption).foregroundStyle(Color.ctSecondary)
            }.padding(18).frame(maxWidth: .infinity, alignment: .leading).contentCard(cornerRadius: CT.radiusLg)
        }
        ForEach(JwRoomPlanner.shared.groups(rooms: center.rooms), id: \.building) { group in
            Kicker(text: "\(group.building) · \(group.rooms.count) 间").padding(.top, 6)
            let common = Dictionary(grouping: group.rooms, by: \.category).max { $0.value.count < $1.value.count }?.key
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
                ForEach(group.rooms, id: \.id) { room in tile(room, showCategory: !room.category.isEmpty && room.category != common) }
            }
        }
        if center.rooms.count < center.total {
            let left = center.total - center.rooms.count
            Button("再看 \(min(Int(JwRoomPlanner.shared.PAGE_SIZE), left)) 间 · 还有 \(left) 间") { center.search(more: true) }
                .buttonStyle(.bordered).frame(maxWidth: .infinity).disabled(!enabled)
        }
        Text("结果来自学校教务系统，教室是否开门以现场为准。").font(.caption).foregroundStyle(Color.ctSecondary)
    }

    private func tile(_ room: JwFreeRoom, showCategory: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(JwRoomPlanner.shared.roomNumber(room: room)).font(.headline).lineLimit(1)
            Text([room.floor.isEmpty ? "" : "\(room.floor)层", room.seats.isEmpty ? "" : "\(room.seats)座"].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.caption).foregroundStyle(Color.ctSecondary).lineLimit(1)
            if showCategory { Text(room.category).font(.caption2).foregroundStyle(accent.ctAsTextAccent).lineLimit(1) }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: 76, alignment: .topLeading)
        .contentCard(cornerRadius: CT.radiusMd)
    }

    // MARK: 更多条件

    private var moreSheet: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if let options = center.options {
                        menu("学期", selected: center.term, options: options.terms) { center.selectScope(term: $0) }
                    }
                    if let scope = center.scope {
                        HStack { Text("周次 · 可多选").font(.headline); Spacer(); Button("清空") { center.weeks = []; center.day = -1; center.invalidate() } }
                        grid(scope.weeks.map { Int($0.intValue) }.map { ($0, "\($0)") }, selected: center.weeks, toggle: center.toggleWeek)
                        Text("星期").font(.headline)
                        grid(weekdayNames.enumerated().map { ($0.offset + 1, $0.element) }, selected: center.days, toggle: center.toggleDay)
                        HStack {
                            Text("节次").font(.headline); Spacer()
                            Button("全天") { center.setPeriods(scope.periods.compactMap { Int($0.id) }) }
                            Button("清空") { center.setPeriods([]) }
                        }
                        grid(scope.periods.compactMap { p in Int(p.id).map { ($0, p.name) } }, selected: center.periods, toggle: center.togglePeriod)
                        menu("教室类别", selected: center.category, options: [JwRoomOption(id: "", name: "全部类别")] + scope.categories, action: center.selectCategory)
                        if !center.subcategories.isEmpty {
                            menu("二级类别", selected: center.subcategory, options: [JwRoomOption(id: "", name: "全部")] + center.subcategories) {
                                center.subcategory = $0; center.invalidate()
                            }
                        }
                        TextField("教室名称或编号", text: Binding(get: { center.name }, set: { center.name = $0; center.invalidate() }))
                            .textFieldStyle(.roundedBorder)
                        if !center.validation.isEmpty { Text(center.validation).font(.caption).foregroundStyle(toolTone(.danger, scheme: scheme, accent: accent).fg) }
                        Button { more = false; center.search() } label: { Text("按这些条件查询").frame(maxWidth: .infinity) }
                            .buttonStyle(.borderedProminent).disabled(!enabled || !center.validation.isEmpty)
                    }
                }.padding(20)
            }
            .navigationTitle("更多条件").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { more = false } } }
        }.tint(accent).disabled(center.busy)
    }

    private func grid(_ options: [(Int, String)], selected: [Int], toggle: @escaping (Int) -> Void) -> some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 7), spacing: 6) {
            ForEach(options, id: \.0) { number, label in
                Button { toggle(number) } label: {
                    Text(label).font(.callout).frame(maxWidth: .infinity).padding(.vertical, 7)
                        .foregroundStyle(selected.contains(number) ? Color.white : Color.primary)
                        .background(selected.contains(number) ? accent : toolTone(.neutral, scheme: scheme, accent: accent).bg, in: RoundedRectangle(cornerRadius: 10))
                }.buttonStyle(.plain)
            }
        }
    }

    private func menu(_ label: String, selected: String, options: [JwRoomOption], action: @escaping (String) -> Void) -> some View {
        Menu {
            ForEach(options, id: \.id) { option in Button(option.name) { action(option.id) } }
        } label: {
            HStack { Text(label); Spacer(); Text(options.first { $0.id == selected }?.name ?? "请选择"); Image(systemName: "chevron.down") }
                .font(.callout).padding(12).contentCard(cornerRadius: CT.radiusSm)
        }
    }
}

import SwiftUI
import UniformTypeIdentifiers
import SharedCore

/// 导入完成后，让别的界面重新读一次 `store.current`。
///
/// Kotlin 的 `StateFlow` 不会把 SwiftUI 的 body 标脏，所以导入成功后手动 bump 一次版本号；
/// 监听了这个对象的界面下一帧就会重新取值（和 Android 侧 ViewModel 里 StateFlow 的作用一致）。
final class StoreWatcher: ObservableObject {
    static let shared = StoreWatcher()
    let timetable = TimetableChanges()
    @Published var revision = 0 {
        didSet { timetable.refresh() }
    }
}

/// 主页与课表无需跟随成绩、通知、组织等模块的每次刷新重建。
/// 查看好友时仍跟踪好友数据；自己的课表不为此提前加载 friends.json。
final class TimetableChanges: ObservableObject {
    @Published private(set) var revision = 0
    private var last = sharedStore.current

    fileprivate func refresh() {
        let current = sharedStore.current
        guard current != last || FriendViewing.shared.friendId != nil else { return }
        last = current
        revision += 1
    }
}

/// 「导入」页：两条路都通向同一个预览 / 追加 / 覆盖导入流程。
///
/// 1. **PDF**：选文件 → `PdfKitTextReader`（平台取词）+ `PdfTimetableParser`（core 解析）
/// 2. **粘贴文本**：整段复制教务系统的课表文字 → `parsePastedText`（core 解析）
///
/// 取词之外的解析全在 `:core` 里，和 Android 共用同一份实现与同一批测试；
/// 这个界面只负责「拿到东西 → 展示 → 落库」。
struct ImportView: View {
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    /// 导入成功后的回调（外壳拿它切回课表并弹一条提示，和安卓的 snackbar 一个作用）。
    var onImported: (String) -> Void = { _ in }

    private let store = sharedStore
    @ObservedObject private var watcher = StoreWatcher.shared

    @State private var isPicking = false
    @State private var isPasting = false
    @State private var sourceName = ""
    @State private var parsed: ParsedCourses?
    @State private var errorText: String?
    @State private var banner: String?
    /// 教务系统导入页（全屏，和安卓那个独立 Activity 一样）
    @State private var showJwImport = false
    /// 教务预览的学期和校历跟随本次课程，确认导入时一起保存。
    @State private var jwResult: JwParseResult?

    var body: some View {
        ScrollView {
            PullableScrollMark()
            VStack(alignment: .leading, spacing: 16) {
                // 这一页原来有自己的导航栏标题，现在归外壳的顶栏统一管，标题挪到内容里
                PageHeading(title: "导入课表", subtitle: "选一种方式，把这学期的课程带进来。", kicker: "IMPORT")

                pickCard
                pasteCard
                jwCard

                if let errorText {
                    messageCard(errorText, systemImage: "exclamationmark.triangle.fill", tint: .orange)
                }
                if let banner {
                    messageCard(banner, systemImage: "checkmark.circle.fill", tint: .green)
                }
                if let parsed {
                    previewSection(parsed)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, CT.pagePadding)
            .padding(.vertical, 16)
            .padding(.bottom, tabClearance)
        }
        .fileImporter(isPresented: $isPicking, allowedContentTypes: [.pdf]) { result in
            handlePick(result)
        }
        .sheet(isPresented: $isPasting) {
            PasteTextSheet { text in
                jwResult = nil
                parsed = ParsedCoursesKt.parsePastedText(text: text)
                sourceName = "粘贴的文本"
                banner = nil
                errorText = parsed?.isEmpty == true
                    ? (parsed?.warnings.first ?? "没认出课程")
                    : nil
            }
        }
        // 教务系统导入：原生登录后返回课程与校历，解析由两端共用的 :core 完成。
        .fullScreenCover(isPresented: $showJwImport) {
            JwImportView { result, auto in
                let courses = result.courses
                sourceName = "教务系统"
                // 自动登录跑完 + 上次已经选过落地方式 → 直接照做，不再弹预览
                if auto,
                   let mode = JwImportModeKt.jwImportModeOf(raw: store.current.settings.jwLastImportMode) {
                    parsed = nil
                    errorText = nil
                    jwResult = nil
                    commit(
                        courses: courses,
                        schoolResult: result,
                        replace: mode == JwImportMode.replace,
                        auto: true
                    )
                    return
                }
                // 第一次（还没选过）或用户手动登录：给预览，让用户自己选追加/覆盖
                jwResult = result
                let outcome = ParsedCourses(courses: courses, warnings: [], pageCount: 0)
                parsed = outcome
                banner = nil
                errorText = outcome.isEmpty
                    ? "没读到课程。确认一下是不是已经登录，以及学年学期选对了没有"
                    : nil
            }
        }
    }

    // MARK: - 片段

    private var pickCard: some View {
        Button {
            errorText = nil
            banner = nil
            isPicking = true
        } label: {
            HStack(spacing: 14) {
                Image(systemName: "doc.badge.plus")
                    .font(.title2)
                    .foregroundStyle(accent.ctAsTextAccent)
                VStack(alignment: .leading, spacing: 3) {
                    Text("从 PDF 导入").font(.body.weight(.medium))
                    Text("选择教务系统导出的课表 PDF")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.caption)
                    .foregroundStyle(Color.ctTertiary)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentCard()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("importFromPdf")
    }

    private var pasteCard: some View {
        Button {
            errorText = nil
            banner = nil
            isPasting = true
        } label: {
            HStack(spacing: 14) {
                Image(systemName: "doc.on.clipboard")
                    .font(.title2)
                    .foregroundStyle(accent.ctAsTextAccent)
                VStack(alignment: .leading, spacing: 3) {
                    Text("粘贴文本").font(.body.weight(.medium))
                    Text("从教务系统网页上整段复制的课表文字")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.caption)
                    .foregroundStyle(Color.ctTertiary)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentCard()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("importFromText")
    }

    private var jwCard: some View {
        Button {
            errorText = nil
            banner = nil
            showJwImport = true
        } label: {
            HStack(spacing: 14) {
                Image(systemName: "network")
                    .font(.title2)
                    .foregroundStyle(accent.ctAsTextAccent)
                VStack(alignment: .leading, spacing: 3) {
                    Text("教务系统导入").font(.body.weight(.medium))
                    Text("登录学校教务系统后自动读取 · \(JwEndpoints.initialBaseUrl)")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.caption)
                    .foregroundStyle(Color.ctTertiary)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentCard()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("importFromJw")
    }

    private func messageCard(_ text: String, systemImage: String, tint: Color) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: systemImage).foregroundStyle(tint)
            Text(text).font(.footnote).frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(12)
        .background(tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))
    }

    private func previewSection(_ outcome: ParsedCourses) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Text("识别到 \(outcome.courses.count) 节课").font(.system(.title, design: .serif))
                Text("来源：\(sourceName)").font(.caption).foregroundStyle(Color.ctSecondary)
            }

            ForEach(outcome.warnings, id: \.self) { warning in
                messageCard(warning, systemImage: "info.circle.fill", tint: .orange)
            }

            if !outcome.courses.isEmpty {
                VStack(spacing: 0) {
                    ForEach(outcome.courses, id: \.id) { course in
                        courseRow(course)
                        if course.id != outcome.courses.last?.id {
                            Divider().padding(.leading, 12)
                        }
                    }
                }
                .contentCard()

                HStack(spacing: 12) {
                    Button("取消") {
                        parsed = nil
                        errorText = nil
                        jwResult = nil
                    }
                        .buttonStyle(.bordered)
                    Spacer(minLength: 0)
                    Button("追加") { apply(replace: false) }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("importAppend")
                    Button("覆盖导入") { apply(replace: true) }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("importReplace")
                }
                .padding(.top, 4)
            }
        }
    }

    private func courseRow(_ course: Course) -> some View {
        HStack(alignment: .top, spacing: 10) {
            RoundedRectangle(cornerRadius: 2)
                .fill(accent.opacity(0.75))
                .frame(width: 3, height: 34)
            VStack(alignment: .leading, spacing: 3) {
                Text(course.name).font(.subheadline.weight(.medium))
                Text([course.location, course.teacher].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: 3) {
                Text("\(weekdayLabels[Int(course.weekday) - 1]) \(course.periodText)")
                    .font(.caption)
                Text(course.weeksLabel).font(.caption2).foregroundStyle(Color.ctSecondary)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
    }

    // MARK: - 动作

    private func apply(replace: Bool) {
        guard let outcome = parsed else { return }
        commit(
            courses: outcome.courses,
            schoolResult: jwResult,
            replace: replace
        )
        parsed = nil
        errorText = nil
        jwResult = nil
    }

    /// 落库 + 记落地方式 + 提示。手动预览和自动导入走同一条（和安卓 commitImport 对应）。
    private func commit(
        courses: [Course],
        schoolResult: JwParseResult?,
        replace: Bool,
        auto: Bool = false
    ) {
        if let schoolResult {
            store.importSchoolCourses(
                imported: courses,
                replace: replace,
                semesterName: schoolResult.semesterName,
                schoolStartDate: schoolResult.schoolStartDate
            )
            store.setJwLastImportMode(mode: replace ? JwImportMode.replace : JwImportMode.append)
        } else {
            store.importCourses(imported: courses, replace: replace)
        }
        // 让课表 / 课程列表重新取值
        watcher.revision += 1
        let message: String
        if auto {
            message = "已按上次的「\(replace ? "覆盖导入" : "追加")」自动导入 \(courses.count) 节课"
        } else {
            message = replace
                ? "已覆盖导入 \(courses.count) 节课"
                : "已追加 \(courses.count) 节课"
        }
        banner = message
        // 和安卓一致：导入完就切回课表，提示由外壳弹（不然切走了就看不见了）
        onImported(message)
    }

    private func handlePick(_ result: Result<URL, Error>) {
        switch result {
        case .failure(let error):
            errorText = "选择文件失败：\(error.localizedDescription)"
        case .success(let url):
            // 文件选择器给的是「安全作用域」URL，读之前必须开、读完必须关
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            do {
                let data = try Data(contentsOf: url)
                sourceName = url.lastPathComponent
                let pages = PdfKitTextReader().readPages(bytes: data.kotlinByteArray)
                let outcome = PdfTimetableParser.shared.parsePages(pages: pages)
                jwResult = nil
                parsed = outcome
                banner = nil
                errorText = outcome.isEmpty
                    ? (outcome.warnings.first ?? "没识别出课程，换一份教务系统导出的 PDF 再试")
                    : nil
            } catch {
                errorText = "读文件失败：\(error.localizedDescription)"
                parsed = nil
            }
        }
    }
}

private extension Data {
    /// `ByteArray` 在 Swift 侧就是 `KotlinByteArray`，只能一个一个 set，没有批量入口。
    var kotlinByteArray: KotlinByteArray {
        let array = KotlinByteArray(size: Int32(count))
        for (offset, byte) in enumerated() {
            array.set(index: Int32(offset), value: Int8(bitPattern: byte))
        }
        return array
    }
}


/// 粘贴课表文字。整段复制过来即可——core 的 `parsePastedText` 会按「星期一」这类词切段。
private struct PasteTextSheet: View {
    @Environment(\.themeAccent) private var accent
    let onParse: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var text = ""

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 10) {
                Text("把课表页面上的文字整段复制过来，要带「星期一」这类字样；留空的行会被忽略。")
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)

                TextEditor(text: $text)
                    .font(.system(size: 13))
                    .frame(minHeight: 260)
                    .padding(6)
                    .overlay(
                        RoundedRectangle(cornerRadius: 10)
                            .strokeBorder(Color(.separator), lineWidth: 1)
                    )
                    .accessibilityIdentifier("pasteTextEditor")

                Button {
                    if let clip = UIPasteboard.general.string { text = clip }
                } label: {
                    Label("从剪贴板填入", systemImage: "doc.on.clipboard")
                        .font(.footnote)
                }
                .buttonStyle(.plain)
                .foregroundStyle(accent.ctAsTextAccent)
                .accessibilityIdentifier("fillFromClipboard")
            }
            .padding(16)
            .navigationTitle("粘贴课表文字")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("解析") {
                        onParse(text)
                        dismiss()
                    }
                    .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("parsePastedText")
                }
            }
        }
    }
}

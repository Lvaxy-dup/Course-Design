import SwiftUI
import UIKit
import SharedCore

/// 与全局纸面和 Android 助手一致的明暗配色。
/// 层级参考 OpenUI：灰色一律由墨色按透明度派生；主要操作（你的提问、发送、新对话）用墨色底 + 纸色字。
struct HBPalette {
    let dark: Bool
    private func color(_ light: UInt32, _ darkValue: UInt32) -> Color {
        let value = dark ? darkValue : light
        return Color(red: Double((value >> 16) & 255) / 255, green: Double((value >> 8) & 255) / 255, blue: Double(value & 255) / 255)
    }
    var canvas: Color { color(0xFAF9F5, 0x22211E) }
    var surface: Color { color(0xFFFEFA, 0x2B2A26) }
    var soft: Color { color(0xF0EEE6, 0x34332E) }
    var user: Color { color(0xF0EEE6, 0x34332E) }
    var ink: Color { color(0x141413, 0xF2F0E8) }
    var muted: Color { color(0x66645E, 0xBEBAB0) }
    var line: Color { color(0xDCD9CF, 0x4C4941) }
    var accent: Color { color(0xA84F32, 0xE8A083) }
    var fill: Color { ink.opacity(0.04) }
    var fillStrong: Color { ink.opacity(0.08) }
    var border: Color { ink.opacity(0.09) }
    var borderStrong: Color { ink.opacity(0.16) }
    var secondary: Color { ink.opacity(0.62) }
    var tertiary: Color { ink.opacity(0.38) }
    var inverted: Color { ink }
    var onInverted: Color { canvas }
}

/// Lucide 线稿图标：形状在 :core `LucideIconGeometry`（和安卓同一份），这里只描边。
struct LucideGlyph: View {
    let path: String
    var size: CGFloat = 20
    var stroke: CGFloat = 2

    var body: some View {
        AppIconShape(pathData: path)
            .stroke(style: StrokeStyle(lineWidth: size * stroke / CGFloat(AppIconGeometry.shared.VIEWPORT), lineCap: .round, lineJoin: .round))
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

private var lucide: LucideIconGeometry { LucideIconGeometry.shared }

/// 时间线里每类工具一个图标；后端新增工具没配图标时用扳手。和安卓 AssistantIcons.tool 一一对应。
private func hbToolIcon(_ name: String) -> String {
    switch name {
    case "list_catalog": return lucide.CATALOG
    case "read_section": return lucide.HANDBOOK
    case "search_text": return lucide.SEARCH
    case "next_shuttle": return lucide.SHUTTLE
    case "get_my_courses": return lucide.CALENDAR
    case "get_next_course": return lucide.NEXT_COURSE
    case "get_exams": return lucide.EXAM
    case "get_grades": return lucide.GRADES
    case "get_academic_ranking": return lucide.RANKING
    case "find_free_rooms": return lucide.FREE_ROOM
    case "get_charging_status": return lucide.CHARGING
    case "get_teaching_evaluations": return lucide.EVALUATION
    case "query_course_selection": return lucide.SELECTION
    case "get_social_availability": return lucide.SOCIAL
    case "adjust_course_schedule": return lucide.ADJUST
    case "set_course_reminder": return lucide.REMINDER
    default: return lucide.TOOL
    }
}

/// 图标呼吸：1 ↔ 0.35；系统开了「减弱动态效果」就不动。
/// 用 iOS 17 的 phaseAnimator，不用 onAppear + repeatForever（在 LazyVStack 里会连带位置一起抖）。
private struct HBPulse: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    func body(content: Content) -> some View {
        Group {
            if reduceMotion {
                content
            } else {
                content.phaseAnimator([1.0, 0.35]) { view, phase in
                    view.opacity(phase)
                } animation: { _ in
                    .easeInOut(duration: 0.8)
                }
            }
        }
    }
}

@MainActor
struct AssistantView: View {
    var active: Bool
    let onShortcut: (AssistantShortcut) -> Void
    @ObservedObject private var chat = HandbookChatModel.shared
    @ObservedObject private var tools = HBPhoneTools.shared
    @ObservedObject private var watcher = StoreWatcher.shared
    @State private var capabilities = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.primaryTabClearance) private var clearance
    @State private var draftEmpty = true
    @State private var history = false
    @State private var citation: HBCitation?
    @State private var follow = true
    @State private var latestVisible = true
    /// 键盘打开时底部胶囊会隐藏（HomeShellView），输入框直接贴着键盘，不再给胶囊留位置。
    @State private var keyboardShown = false
    @FocusState private var focused: Bool
    private var c: HBPalette { HBPalette(dark: scheme == .dark) }

    var body: some View {
        VStack(spacing: 0) {
            header
            if chat.loading { ProgressView().tint(c.accent).padding(4) }
            Group {
                if chat.messages.isEmpty { welcome } else { transcript }
            }
            .frame(maxHeight: .infinity)
            .safeAreaInset(edge: .bottom, spacing: 0) { dock }
        }
        .padding(.bottom, keyboardShown ? 8 : clearance)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(c.canvas)
        .foregroundStyle(c.ink)
        .tint(c.accent)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            // 只有在助手输入框打字才跟到最新；历史面板的搜索框、重命名弹窗弹出的键盘不算。
            if active && focused { keyboardShown = true; follow = true }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in keyboardShown = false }
        .task(id: active ? watcher.revision : nil) {
            if active { await tools.updateConnectionLabel() }
        }
        .task(id: active) {
            if active { await chat.load() }
            else { focused = false; history = false; citation = nil }
        }
        .onDisappear {
            if AppManagementCenter.shared.maintenance("assistant") != nil {
                Task { await chat.stop() }
            }
        }
        .onChange(of: tools.pending?.callId) { _, id in
            if id != nil { focused = false; follow = true }
        }
        .sheet(isPresented: $capabilities) { HBCapabilitiesView(tools: tools) }
        .sheet(isPresented: $history) { HBHistoryView(chat: chat) }
        .sheet(item: $citation) { selected in
            NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        Text(selected.title ?? "引用资料").font(.system(.title2, design: .serif))
                        if let edition = selected.edition, !edition.isEmpty { Text(edition).font(.caption).foregroundStyle(c.secondary) }
                        Divider()
                        HBMarkdown(text: selected.excerpt ?? "当前引用未返回摘录。", citations: [], onCitation: { _ in })
                    }.padding(24).frame(maxWidth: .infinity, alignment: .leading)
                }.background(c.canvas).foregroundStyle(c.ink)
                    .navigationTitle("资料来源 \(selected.id.replacingOccurrences(of: "S", with: ""))").navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { citation = nil } } }
            }.tint(c.accent).presentationDragIndicator(.visible)
        }
    }

    private var canStartNew: Bool { chat.ready && !chat.busy && !chat.messages.isEmpty }

    private var header: some View {
        HStack(spacing: 6) {
            Button { focused = false; history = true } label: {
                LucideGlyph(path: lucide.HISTORY, size: 21).frame(width: 40, height: 40)
            }.accessibilityLabel("历史对话").accessibilityIdentifier("assistant-history")
            Text(chat.messages.isEmpty ? "徐海校园助手" : chat.title).font(.system(size: 17, weight: .medium)).lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button { focused = false; capabilities = true } label: {
                LucideGlyph(path: lucide.CAPABILITIES, size: 21).frame(width: 40, height: 40)
            }.accessibilityLabel("AI 能力授权与教务连接").accessibilityIdentifier("assistant-capabilities")
            Button { if chat.newConversation() { follow = true } } label: {
                LucideGlyph(path: lucide.NEW_CHAT, size: 17)
                    .foregroundStyle(canStartNew ? c.onInverted : c.tertiary)
                    .frame(width: 36, height: 36)
                    .background(canStartNew ? c.inverted : c.fillStrong, in: Circle())
            }.disabled(!canStartNew).accessibilityLabel("新建对话").accessibilityIdentifier("assistant-new-chat")
        }.padding(.leading, 8).padding(.trailing, 14).padding(.vertical, 6).buttonStyle(.plain)
    }

    private var starters: [(String, String)] {
        var items: [(String, String)] = []
        if tools.enabled.contains(.timetable) { items.append((lucide.NEXT_COURSE, "下节课在哪上？")) }
        if tools.enabled.contains(.charging) { items.append((lucide.CHARGING, "现在哪里有空的充电桩？")) }
        if tools.enabled.contains(.academic) { items.append((lucide.EXAM, "最近有哪些考试？")) }
        items.append((lucide.HANDBOOK, "转专业有哪些申请条件？"))
        if tools.enabled.contains(.timetable) { items.append((lucide.CALENDAR, "明天有什么课？")) }
        items.append((lucide.SHUTTLE, "周末回市区的班车几点？"))
        return Array(items.prefix(4))
    }

    private var capabilityLabel: String {
        let active = HBPhoneToolPermission.allCases.filter { tools.enabled.contains($0) }
        if active.isEmpty { return "只用公开资料 · 开启课表等能力" }
        let label = active.count == 4 ? "已开启全部 4 项能力" : "已开启" + active.map(\.label).joined(separator: "、")
        return active.contains(.academic) && !tools.displayConnected ? label + " · 教务待登录" : label
    }

    private var welcome: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(spacing: 0) {
                    PullableScrollMark(active: active)
                    Spacer(minLength: 24)
                    VStack(spacing: 0) {
                        LucideGlyph(path: lucide.SPARKLES, size: 26, stroke: 1.75).foregroundStyle(c.accent)
                            .frame(width: 52, height: 52)
                            .background(c.accent.opacity(0.12), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        Text("想问点什么？").font(.system(size: 26, weight: .regular, design: .serif)).padding(.top, 16)
                        Button { focused = false; capabilities = true } label: {
                            HStack(spacing: 6) {
                                LucideGlyph(path: lucide.SHIELD, size: 14).foregroundStyle(c.accent)
                                Text(capabilityLabel).font(.caption).multilineTextAlignment(.center)
                                LucideGlyph(path: lucide.CHEVRON_RIGHT, size: 13)
                            }.foregroundStyle(c.secondary).padding(.horizontal, 12).padding(.vertical, 8)
                                .background(c.fill, in: Capsule())
                        }.buttonStyle(.plain).padding(.top, 12)
                    }
                    Spacer(minLength: 28)
                    if draftEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("试试这样问").font(.caption).foregroundStyle(c.tertiary).padding(.leading, 4)
                            VStack(spacing: 0) {
                                ForEach(Array(starters.enumerated()), id: \.offset) { index, starter in
                                    if index > 0 { Rectangle().fill(c.border).frame(height: 1).padding(.leading, 48) }
                                    Button { if chat.send(starter.1) { focused = false; follow = true } } label: {
                                        HStack(spacing: 14) {
                                            LucideGlyph(path: starter.0, size: 18).foregroundStyle(c.secondary)
                                            Text(starter.1).font(.system(size: 15)).foregroundStyle(c.ink)
                                                .frame(maxWidth: .infinity, alignment: .leading)
                                            LucideGlyph(path: lucide.ARROW_UP_RIGHT, size: 16).foregroundStyle(c.tertiary)
                                        }.padding(.horizontal, 16).padding(.vertical, 14).contentShape(Rectangle())
                                    }.buttonStyle(.plain).disabled(!chat.ready || chat.busy)
                                }
                            }
                            .background(c.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(c.border, lineWidth: 1))
                            Text("回答由 AI 生成，仅供参考，请以学校现行文件为准").font(.caption2).foregroundStyle(c.tertiary)
                                .frame(maxWidth: .infinity).padding(.top, 4)
                        }.transition(.opacity)
                    }
                }.padding(.horizontal, 20).padding(.bottom, 8).frame(minHeight: geo.size.height)
                    .animation(.easeOut(duration: 0.15), value: draftEmpty)
            }
        }
    }

    private var transcript: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 24) {
                    PullableScrollMark(active: active)
                    if chat.hasMore {
                        HStack {
                            Spacer()
                            Button { follow = false; Task { await chat.older() } } label: {
                                if chat.loadingOlder { ProgressView() } else {
                                    HStack(spacing: 6) { LucideGlyph(path: lucide.CHEVRON_UP, size: 14); Text("加载更早的消息") }
                                }
                            }.font(.caption).foregroundStyle(c.secondary).disabled(chat.busy)
                            Spacer()
                        }
                    }
                    ForEach(chat.messages) { message in
                        HBMessageView(message: message, live: chat.generating && message.id == chat.messages.last?.id,
                                      progress: message.id == chat.messages.last?.id ? chat.progress : "", enabled: chat.ready && !chat.busy,
                                      pending: chat.feedbackPending.contains(message.id),
                                      retry: message.id == chat.messages.last?.id ? chat.messages.dropLast().last(where: { $0.role == "user" })?.content : nil,
                                      onRetry: { if chat.send($0) { follow = true } },
                                      onFeedback: { value in Task { await chat.feedback(message.id, value: value) } },
                                      onCitation: { citation = $0 }, onShortcut: onShortcut)
                            .equatable()
                    }
                    Color.clear.frame(height: 1).id("assistant-tail")
                        .onAppear { latestVisible = true }.onDisappear { latestVisible = false }
                }.padding(.horizontal, 20).padding(.top, 12).padding(.bottom, 8)
            }
            .simultaneousGesture(DragGesture(minimumDistance: 12).onChanged { _ in follow = false })
            .onChange(of: chat.messages.last?.content) { _, _ in if follow { proxy.scrollTo("assistant-tail", anchor: .bottom) } }
            .onChange(of: chat.scrollRevision) { _, _ in
                follow = true
                Task { @MainActor in await Task.yield(); proxy.scrollTo("assistant-tail", anchor: .bottom) }
            }
            // 弹出键盘就是要接着问：跟到最新一条（等键盘动画把可见区缩小后再滚）。
            .onChange(of: keyboardShown) { _, shown in
                if shown {
                    Task { @MainActor in
                        try? await Task.sleep(nanoseconds: 300_000_000)
                        withAnimation(.easeOut(duration: 0.2)) { proxy.scrollTo("assistant-tail", anchor: .bottom) }
                    }
                }
            }
            .overlay(alignment: .bottom) {
                if !latestVisible && !follow {
                    Button { follow = true; proxy.scrollTo("assistant-tail", anchor: .bottom) } label: {
                        LucideGlyph(path: lucide.ARROW_DOWN, size: 18).foregroundStyle(c.ink)
                            .frame(width: 36, height: 36).background(c.surface, in: Circle())
                            .overlay(Circle().stroke(c.border, lineWidth: 1))
                            .shadow(color: c.ink.opacity(0.1), radius: 6, y: 2)
                    }.buttonStyle(.plain).padding(.bottom, 8).accessibilityLabel("回到最新消息")
                }
            }
        }
    }

    /// 底部悬浮区：上沿渐隐，消息从输入框后面淡出（OpenUI 的遮罩）。
    private var dock: some View {
        VStack(spacing: 8) {
            if let error = chat.error {
                HStack(spacing: 12) {
                    RoundedRectangle(cornerRadius: 1).fill(Color.red.opacity(0.8)).frame(width: 2)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("出了点问题").font(.footnote.weight(.semibold)).foregroundStyle(.red)
                        Text(error).font(.footnote).foregroundStyle(c.secondary)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    Button("重试") { Task { await chat.load(force: true) } }.font(.footnote).foregroundStyle(c.ink).disabled(chat.busy)
                }.fixedSize(horizontal: false, vertical: true).padding(.horizontal, 20)
            }
            if chat.remoteGenerating {
                HStack {
                    Text(chat.messages.last?.status == "waiting_tool" ? "这段对话正在等手机工具结果，可停止后重新提问。" : "这段对话仍在后台生成，可停止或刷新查看进度。").font(.caption).foregroundStyle(c.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button("刷新") { Task { await chat.load(force: true) } }.font(.caption).foregroundStyle(c.ink)
                        .disabled(chat.stopping || chat.loading)
                }.padding(.horizontal, 20)
            }
            if let ui = tools.pending {
                HBConfirmationCard(ui: ui) { approved in
                    tools.respond(to: ui.callId, approved: approved)
                }.id(ui.callId)
            }
            HBComposer(chat: chat, focused: $focused, draftEmpty: $draftEmpty, follow: $follow)
        }
        .padding(.top, 24)
        .background(
            VStack(spacing: 0) {
                LinearGradient(colors: [c.canvas.opacity(0), c.canvas], startPoint: .top, endPoint: .bottom).frame(height: 24)
                c.canvas
            }
        )
    }

}

/// 输入法每次改动只更新输入区。上层只关心草稿是否为空，以控制推荐问题。
@MainActor
private struct HBComposer: View {
    @ObservedObject var chat: HandbookChatModel
    @FocusState.Binding var focused: Bool
    @Binding var draftEmpty: Bool
    @Binding var follow: Bool
    @SceneStorage("assistant.draft") private var draft = ""
    @Environment(\.colorScheme) private var scheme
    private var c: HBPalette { HBPalette(dark: scheme == .dark) }

    private var generating: Bool { chat.generating || chat.remoteGenerating || chat.stopping }
    private var canSend: Bool {
        chat.ready && !chat.busy && !chat.loadingOlder && !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        VStack(alignment: .trailing, spacing: 4) {
            if draft.count > 3600 { Text("\(draft.count)/4000").font(.caption2).foregroundStyle(c.tertiary).padding(.trailing, 12) }
            HStack(alignment: .bottom, spacing: 8) {
                TextField("问问课程、考试、校园生活…", text: $draft, axis: .vertical)
                    .lineLimit(1...6).font(.system(size: 15)).focused($focused)
                    .submitLabel(.send).onSubmit { if canSend { ask(draft) } }
                    .onChange(of: draft) { _, value in if value.count > 4000 { draft = String(value.prefix(4000)) } }
                    .padding(.vertical, 8)
                    .accessibilityLabel("输入问题")
                Button {
                    if chat.generating || chat.remoteGenerating { Task { await chat.stop() } } else { ask(draft) }
                } label: {
                    ZStack {
                        Circle().fill(generating || canSend ? c.inverted : c.fillStrong)
                        if chat.stopping { ProgressView().tint(c.onInverted) }
                        else if generating { RoundedRectangle(cornerRadius: 3).fill(c.onInverted).frame(width: 12, height: 12) }
                        else { LucideGlyph(path: lucide.SEND, size: 18, stroke: 2.4).foregroundStyle(canSend ? c.onInverted : c.tertiary) }
                    }.frame(width: 36, height: 36)
                }.buttonStyle(.plain)
                    .disabled(chat.stopping || (!(chat.generating || chat.remoteGenerating) && !canSend))
                    .accessibilityLabel(chat.generating || chat.remoteGenerating ? "停止生成" : "发送问题")
            }
            .padding(.leading, 20).padding(.trailing, 8).padding(.vertical, 8)
            .background(c.surface, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(c.border, lineWidth: 1))
            .shadow(color: c.ink.opacity(0.08), radius: 10, y: 4)
        }.padding(.horizontal, 16).padding(.bottom, 4)
        .onChange(of: draft.isEmpty, initial: true) { _, empty in
            if draftEmpty != empty { draftEmpty = empty }
        }
    }

    private func ask(_ text: String) {
        if chat.send(text) { draft = ""; focused = false; follow = true }
    }
}

private extension HBPhoneToolPermission {
    var label: String {
        switch self {
        case .timetable: return "课表"
        case .academic: return "教务"
        case .charging: return "充电桩"
        case .social: return "好友社团"
        }
    }

    var icon: String {
        switch self {
        case .timetable: return lucide.CALENDAR
        case .academic: return lucide.GRADES
        case .charging: return lucide.CHARGING
        case .social: return lucide.SOCIAL
        }
    }

    var detail: String {
        switch self {
        case .timetable: return "查课表和下节课。调课、停课、恢复或修改提醒前需要你确认。"
        case .academic: return "查成绩、考试、排名、空闲教室、评教状态和选课余量。"
        case .charging: return "查询校园各片区的空闲插口。"
        case .social: return "查好友空闲时间，或汇总组织成员的共同空闲时段。"
        }
    }
}

@MainActor
private struct HBCapabilitiesView: View {
    @ObservedObject var tools: HBPhoneTools
    @ObservedObject private var watcher = StoreWatcher.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var login = false
    private var c: HBPalette { HBPalette(dark: scheme == .dark) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text("AI 能力").font(.system(.title, design: .serif))
                    HStack(alignment: .top, spacing: 10) {
                        LucideGlyph(path: lucide.LOCK, size: 16)
                        Text("提问时，已开启的功能会把回答所需的查询结果发给助手服务器和 DeepSeek，结果会保存在这段对话中。教务账号、密码和 Cookie 不会发送给助手。")
                            .font(.footnote).fixedSize(horizontal: false, vertical: true)
                    }.foregroundStyle(c.secondary)
                    connection
                    VStack(spacing: 0) {
                        ForEach(HBPhoneToolPermission.allCases, id: \.rawValue) { item in
                            if item != .timetable { Divider().padding(.leading, 56) }
                            Toggle(isOn: Binding(
                                get: { tools.enabled.contains(item) },
                                set: { tools.set(item, enabled: $0) }
                            )) {
                                HStack(alignment: .top, spacing: 12) {
                                    LucideGlyph(path: item.icon, size: 18).frame(width: 32, height: 32)
                                        .background(c.fill, in: RoundedRectangle(cornerRadius: 10))
                                    VStack(alignment: .leading, spacing: 5) {
                                        Text(item.label).font(.subheadline.weight(.medium))
                                        Text(item.detail).font(.footnote).foregroundStyle(c.secondary)
                                            .fixedSize(horizontal: false, vertical: true)
                                    }
                                }
                            }.padding(14).accessibilityIdentifier("assistant-\(item.rawValue)-permission")
                        }
                    }
                    .background(c.surface, in: RoundedRectangle(cornerRadius: 18))
                    .overlay(RoundedRectangle(cornerRadius: 18).stroke(c.border))
                    if tools.saveFailed {
                        Text("无法保存权限，请检查可用空间并重新设置。").font(.footnote).foregroundStyle(.red)
                    }
                }.padding(20)
            }
            .background(c.canvas).foregroundStyle(c.ink)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
            .task(id: watcher.revision) { await tools.updateConnectionLabel() }
            .sheet(isPresented: $login) { JwLoginSheet() }
        }.tint(c.accent).presentationDragIndicator(.visible)
    }

    private var connection: some View {
        let connected = tools.displayConnected
        return HStack(spacing: 12) {
            LucideGlyph(path: lucide.SHIELD, size: 18).foregroundStyle(connected ? c.accent : c.secondary)
            VStack(alignment: .leading, spacing: 4) {
                Text("教务连接").font(.subheadline.weight(.medium))
                Text(connected ? "已连接，可查询教务数据" : (tools.expired ? "会话已过期，请重新登录" : "实时查询需先登录教务"))
                    .font(.footnote).foregroundStyle(c.secondary)
            }
            Spacer()
            if !connected {
                Button("登录") { login = true }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                    .accessibilityIdentifier("assistant-jw-login")
            }
        }.padding(14)
            .background(c.surface, in: RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).stroke(c.border))
    }
}

private struct HBConfirmationCard: View {
    let ui: AssistantConfirmationUi
    let decide: (Bool) -> Void
    @Environment(\.colorScheme) private var scheme
    private var c: HBPalette { HBPalette(dark: scheme == .dark) }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                LucideGlyph(path: lucide.SHIELD, size: 17).foregroundStyle(c.accent)
                Text(ui.title).font(.headline)
            }
            ViewThatFits(in: .vertical) {
                details.fixedSize(horizontal: false, vertical: true)
                ScrollView { details }.frame(maxHeight: 124)
            }.frame(maxHeight: 144)
            HStack(spacing: 12) {
                Button { decide(false) } label: {
                    Text("取消").frame(maxWidth: .infinity, minHeight: 42).background(c.fill, in: Capsule())
                }.accessibilityIdentifier("assistant-tool-cancel")
                Button { decide(true) } label: {
                    Text("确认").foregroundStyle(c.onInverted).frame(maxWidth: .infinity, minHeight: 42)
                        .background(c.inverted, in: Capsule())
                }.accessibilityIdentifier("assistant-tool-confirm")
            }.font(.subheadline.weight(.medium)).buttonStyle(.plain)
        }
        .padding(16)
        .background(c.surface, in: RoundedRectangle(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(c.borderStrong))
        .padding(.horizontal, 16)
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(ui.courseName).font(.subheadline.weight(.semibold))
            Text(ui.summary).font(.subheadline)
            Text(ui.footnote).font(.caption).foregroundStyle(c.secondary)
        }.frame(maxWidth: .infinity, alignment: .leading)
    }
}

private enum HBStepState { case running, done, failed, stopped }

private struct HBTimelineRow: Identifiable {
    let id: String
    let name: String
    let label: String
    let title: String
    let state: HBStepState

    var caption: String {
        let text = label.isEmpty ? "查阅资料" : label
        switch state {
        case .running: return "正在\(text)"
        // 取消确认卡和真正出错，后端都记成 ok=false；统一说「没完成」，原因由回答正文交代。
        case .failed: return "\(text)没有完成"
        case .stopped: return "\(text)（未完成）"
        case .done: return text
        }
    }
}

/// 同一个工具调用的 tool_start / tool_end 合成一行；回答结束还没收到 tool_end 的算「未完成」。和安卓 timeline() 一致。
private func hbTimeline(_ steps: [HBStep], live: Bool) -> [HBTimelineRow] {
    var order: [String] = []
    var rows: [String: HBTimelineRow] = [:]
    for (index, step) in steps.enumerated() {
        let key = (step.id ?? "").isEmpty ? "\(step.name ?? "")-\(index)" : (step.id ?? "")
        let previous = rows[key]
        var state = previous?.state ?? .running
        if step.type == "tool_end" { state = step.ok == false ? .failed : .done }
        if previous == nil { order.append(key) }
        let name = (step.name ?? "").isEmpty ? (previous?.name ?? "") : (step.name ?? "")
        let label = (step.label ?? "").isEmpty ? (previous?.label ?? "") : (step.label ?? "")
        let title = (step.title ?? "").isEmpty ? (previous?.title ?? "") : (step.title ?? "")
        rows[key] = HBTimelineRow(id: key, name: name, label: label, title: title, state: state)
    }
    return order.compactMap { rows[$0] }.map { row in
        !live && row.state == .running ? HBTimelineRow(id: row.id, name: row.name, label: row.label, title: row.title, state: .stopped) : row
    }
}

/// 每轮回答上方的「幕后过程」（参考 OpenUI ToolCallTimeline）：生成中一行当前步骤，结束后收成摘要，点开是虚线卡片。
private struct HBTimeline: View {
    let steps: [HBStep]
    let live: Bool
    let progress: String
    let answering: Bool
    @State private var expanded = false
    @Environment(\.colorScheme) private var scheme
    private var c: HBPalette { HBPalette(dark: scheme == .dark) }

    var body: some View {
        let rows = hbTimeline(steps, live: live)
        let failed = rows.filter { $0.state == .failed }.count
        let running = rows.last(where: { $0.state == .running })
        if rows.isEmpty {
            if live && !answering {
                HStack(spacing: 8) {
                    LucideGlyph(path: lucide.SPARKLES, size: 17, stroke: 1.75).foregroundStyle(c.accent).modifier(HBPulse())
                    Text(cleanProgress).font(.footnote).foregroundStyle(c.secondary).lineLimit(1)
                }.padding(.vertical, 6)
            }
        } else {
            VStack(alignment: .leading, spacing: 6) {
                Button { withAnimation(.easeOut(duration: 0.25)) { expanded.toggle() } } label: {
                    HStack(spacing: 8) {
                        if live && (running != nil || !answering) {
                            if let running {
                                LucideGlyph(path: hbToolIcon(running.name), size: 17, stroke: 1.75).foregroundStyle(c.secondary).modifier(HBPulse())
                                Text(progress.hasPrefix("等你确认") ? progress : running.caption).font(.footnote).foregroundStyle(c.secondary).lineLimit(1)
                            } else {
                                LucideGlyph(path: lucide.SPARKLES, size: 17, stroke: 1.75).foregroundStyle(c.accent).modifier(HBPulse())
                                Text(cleanProgress).font(.footnote).foregroundStyle(c.secondary).lineLimit(1)
                            }
                        } else {
                            LucideGlyph(path: failed > 0 ? lucide.STEP_FAILED : lucide.STEP_DONE, size: 16, stroke: 1.75)
                                .foregroundStyle(failed > 0 ? Color.red : c.tertiary)
                            Text(summary(rows, failed: failed)).font(.footnote).foregroundStyle(c.secondary).lineLimit(1)
                        }
                        LucideGlyph(path: lucide.CHEVRON_RIGHT, size: 15).foregroundStyle(c.tertiary)
                            .rotationEffect(.degrees(expanded ? 90 : 0))
                    }.padding(.vertical, 6).contentShape(Rectangle())
                }.buttonStyle(.plain)
                    .accessibilityLabel(expanded ? "收起查询过程" : "展开查询过程")
                    .accessibilityIdentifier("assistant-timeline-header")
                if expanded {
                    VStack(spacing: 0) {
                        ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                            if index > 0 {
                                Line().stroke(c.border, style: StrokeStyle(lineWidth: 1, dash: [4, 3])).frame(height: 1).padding(.horizontal, 12)
                            }
                            HStack(spacing: 10) {
                                LucideGlyph(path: hbToolIcon(row.name), size: 18, stroke: 1.75)
                                    .foregroundStyle(row.state == .failed ? Color.red : c.secondary).frame(width: 24, height: 24)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(row.caption).font(.subheadline).foregroundStyle(c.ink).lineLimit(2)
                                    if !row.title.isEmpty && row.title != row.label {
                                        Text(row.title).font(.caption).foregroundStyle(c.tertiary).lineLimit(2)
                                    }
                                }.frame(maxWidth: .infinity, alignment: .leading)
                                if row.state == .done { LucideGlyph(path: lucide.CHECK, size: 15).foregroundStyle(c.tertiary) }
                                if row.state == .failed { LucideGlyph(path: lucide.STEP_FAILED, size: 16, stroke: 1.75).foregroundStyle(Color.red) }
                            }.padding(.horizontal, 12).padding(.vertical, 10)
                                .accessibilityElement(children: .combine)
                        }
                    }
                    .padding(.vertical, 2)
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(c.borderStrong, style: StrokeStyle(lineWidth: 1, dash: [5, 4])))
                    .transition(.opacity)
                }
            }
        }
    }

    private var cleanProgress: String {
        var text = progress
        if text.hasPrefix("正在执行：") { text = String(text.dropFirst(5)) }
        while text.hasSuffix("…") || text.hasSuffix(".") || text.hasSuffix(" ") { text = String(text.dropLast()) }
        return text.isEmpty ? "正在思考" : text
    }

    private func summary(_ rows: [HBTimelineRow], failed: Int) -> String {
        if rows.count == 1 { return rows[0].caption }
        if failed > 0 { return "\(rows.count) 步 · \(failed) 步没完成" }
        var names: [String] = []
        for row in rows {
            let name = row.label.isEmpty ? "查阅资料" : row.label
            if !names.contains(name) { names.append(name) }
        }
        return "\(rows.count) 步 · " + names.joined(separator: "、")
    }
}

/// 一条横线（给虚线分隔用）。
private struct Line: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.midY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.midY))
        return path
    }
}

@MainActor
private struct HBMessageView: View, Equatable {
    nonisolated static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.message == rhs.message && lhs.live == rhs.live && lhs.progress == rhs.progress &&
        lhs.enabled == rhs.enabled && lhs.pending == rhs.pending && lhs.retry == rhs.retry
    }

    let message: HBMessage
    let live: Bool
    let progress: String
    let enabled: Bool
    let pending: Bool
    let retry: String?
    var onRetry: (String) -> Void
    var onFeedback: (Int) -> Void
    var onCitation: (HBCitation) -> Void
    var onShortcut: (AssistantShortcut) -> Void
    @Environment(\.colorScheme) private var scheme
    @State private var copied = false
    private var c: HBPalette { HBPalette(dark: scheme == .dark) }

    var body: some View {
        if message.role == "user" {
            // 你的提问：右对齐的墨色胶囊。
            HStack { Spacer(minLength: 48)
                Text(message.content).font(.system(size: 15)).foregroundStyle(c.onInverted).textSelection(.enabled)
                    .padding(.horizontal, 16).padding(.vertical, 10)
                    .background(c.inverted, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            }
        } else {
            VStack(alignment: .leading, spacing: 10) {
                HBTimeline(steps: message.steps ?? [], live: live, progress: progress, answering: !message.content.isEmpty)
                if !message.content.isEmpty { HBMarkdown(text: message.content, citations: message.citations ?? [], onCitation: onCitation) }
                else if !live { Text("这次没有收到完整回答，可以重新提问。").foregroundStyle(c.secondary) }
                if !live, let status = message.status, status != "completed" {
                    HStack(spacing: 6) {
                        LucideGlyph(path: lucide.ALERT, size: 14).foregroundStyle(c.tertiary)
                        Text(status == "stopped" || status == "cancelled" ? "已停止生成" : "回答未完成，请刷新对话核实。")
                            .font(.caption).foregroundStyle(c.tertiary)
                    }
                }
                if !live, let sources = message.citations, !sources.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(sources) { source in
                                Button { onCitation(source) } label: {
                                    HStack(spacing: 7) {
                                        Text(source.id.replacingOccurrences(of: "S", with: "")).font(.caption2.weight(.semibold)).foregroundStyle(c.accent)
                                            .padding(.horizontal, 5).padding(.vertical, 1)
                                            .background(c.accent.opacity(0.14), in: RoundedRectangle(cornerRadius: 5))
                                        Text(source.title ?? "引用资料").font(.footnote).foregroundStyle(c.ink).lineLimit(1)
                                    }.padding(.leading, 8).padding(.trailing, 11).padding(.vertical, 7)
                                        .background(c.fill, in: RoundedRectangle(cornerRadius: 10))
                                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(c.border, lineWidth: 1))
                                }.buttonStyle(.plain)
                            }
                        }
                    }
                }
                if !live, message.status == "completed", let steps = message.steps {
                    let links = HBPhoneTools.shared.shortcuts(for: steps)
                    if !links.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(links, id: \.name) { link in
                                    Button { onShortcut(link) } label: {
                                        HStack(spacing: 5) {
                                            Text(link.label).font(.footnote)
                                            LucideGlyph(path: lucide.ARROW_UP_RIGHT, size: 14)
                                        }.padding(.horizontal, 12).padding(.vertical, 9)
                                            .background(c.fill, in: Capsule())
                                    }.buttonStyle(.plain)
                                }
                            }
                        }
                    }
                }
                if !live && !message.content.isEmpty {
                    HStack(spacing: 4) {
                        actionButton(copied ? lucide.CHECK : lucide.COPY, copied ? "已复制" : "复制回答", tint: copied ? c.accent : c.tertiary) {
                            UIPasteboard.general.string = message.content; copied = true
                        }
                        if message.status == "completed" {
                            actionButton(lucide.THUMB_UP, "回答有帮助", tint: message.feedback == 1 ? c.accent : c.tertiary) {
                                onFeedback(message.feedback == 1 ? 0 : 1)
                            }.disabled(!enabled || pending)
                            actionButton(lucide.THUMB_DOWN, "回答需改进", tint: message.feedback == -1 ? c.accent : c.tertiary) {
                                onFeedback(message.feedback == -1 ? 0 : -1)
                            }.disabled(!enabled || pending)
                        }
                        if let retry {
                            actionButton(lucide.RETRY, "重新提问", tint: c.tertiary) { onRetry(retry) }.disabled(!enabled)
                        }
                    }.padding(.leading, -10)
                }
            }.frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func actionButton(_ path: String, _ label: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            LucideGlyph(path: path, size: 17).foregroundStyle(tint).frame(width: 40, height: 40).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel(label)
    }
}

/// 对话记录（参考 OpenUI 线程列表）：胶囊搜索框、墨色「新对话」、按日期分组的单行列表，当前对话用 8% 墨色底标出。
@MainActor
private struct HBHistoryView: View {
    @ObservedObject var chat: HandbookChatModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var query = ""
    @State private var renaming: HBConversation?
    @State private var deleting: HBConversation?
    @State private var name = ""
    private var c: HBPalette { HBPalette(dark: scheme == .dark) }
    private var filtered: [HBConversation] { chat.conversations.filter { query.isEmpty || ($0.title ?? "新对话").localizedCaseInsensitiveContains(query) } }
    private var canStart: Bool { chat.ready && !chat.busy }

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 10) {
                        HStack(spacing: 8) {
                            LucideGlyph(path: lucide.SEARCH, size: 17).foregroundStyle(c.secondary)
                            TextField("搜索对话", text: $query).font(.system(size: 15))
                            if !query.isEmpty {
                                Button { query = "" } label: { LucideGlyph(path: lucide.CLOSE, size: 16).foregroundStyle(c.secondary) }
                                    .buttonStyle(.plain).accessibilityLabel("清除搜索")
                            }
                        }.padding(.horizontal, 14).frame(height: 44).background(c.fillStrong, in: Capsule())
                        Button { if chat.newConversation() { dismiss() } } label: {
                            HStack(spacing: 6) {
                                LucideGlyph(path: lucide.PLUS, size: 17)
                                Text("新对话").font(.subheadline)
                            }.foregroundStyle(canStart ? c.onInverted : c.tertiary)
                                .padding(.horizontal, 16).frame(height: 44)
                                .background(canStart ? c.inverted : c.fillStrong, in: Capsule())
                        }.buttonStyle(.plain).disabled(!canStart)
                    }.padding(.bottom, 8)
                    if chat.loadingHistory { ProgressView().frame(maxWidth: .infinity).padding(.vertical, 8) }
                    if let error = chat.historyError {
                        Text(error).foregroundStyle(.red).font(.caption)
                        Button("重新加载") { Task { await chat.refreshHistory() } }.font(.caption)
                    }
                    if chat.busy { Text("请等待当前操作完成；生成中的回答可先返回停止。").font(.caption).foregroundStyle(c.secondary) }
                    ForEach(["今天", "昨天", "近 7 天", "更早"], id: \.self) { group in
                        let entries = filtered.filter { dateGroup($0.updated_at ?? 0) == group }
                        if !entries.isEmpty {
                            Text(group).font(.caption).foregroundStyle(c.tertiary).padding(.leading, 12).padding(.top, 14).padding(.bottom, 6)
                            ForEach(entries) { entry in historyRow(entry) }
                        }
                    }
                    if filtered.isEmpty && !chat.loadingHistory {
                        VStack(spacing: 12) {
                            LucideGlyph(path: query.isEmpty ? lucide.CONVERSATION : lucide.SEARCH, size: 24).foregroundStyle(c.tertiary)
                                .frame(width: 52, height: 52).background(c.fill, in: Circle())
                            Text(query.isEmpty ? "你的校园问答，会留在这里" : "没有找到相关对话").font(.callout)
                            Text(query.isEmpty ? "发起一次对话，就可以随时回来接着聊。" : "试试标题里的其他关键词。")
                                .font(.footnote).foregroundStyle(c.secondary)
                        }.frame(maxWidth: .infinity).padding(.vertical, 48)
                    }
                    if chat.conversations.count >= 200 { Text("当前服务展示最近 200 段对话。").font(.caption).foregroundStyle(c.tertiary) }
                    if let error = chat.error { Text(error).font(.caption).foregroundStyle(.red) }
                }.padding(.horizontal, 20).padding(.top, 8).padding(.bottom, 24)
            }.background(c.canvas).foregroundStyle(c.ink)
                .navigationTitle("对话记录").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button { Task { await chat.refreshHistory() } } label: { LucideGlyph(path: lucide.REFRESH, size: 19) }
                            .accessibilityLabel("刷新历史对话")
                    }
                    ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
                }
        }.tint(c.ink).presentationDragIndicator(.visible)
            .task { await chat.refreshHistory() }
            .alert("重命名对话", isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
                TextField("对话标题", text: $name)
                Button("取消", role: .cancel) { renaming = nil }
                Button("保存") {
                    if let entry = renaming { Task { _ = await chat.rename(entry.id, title: name) } }
                    renaming = nil
                }.disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || name.count > 80)
            }
            .alert("删除这段对话？", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } })) {
                Button("取消", role: .cancel) { deleting = nil }
                Button("删除", role: .destructive) {
                    if let entry = deleting { Task { _ = await chat.delete(entry.id) } }
                    deleting = nil
                }
            } message: { Text("对话及其中的消息将被删除。") }
    }

    private func historyRow(_ entry: HBConversation) -> some View {
        let selected = entry.id == chat.conversationID
        return HStack(spacing: 0) {
            Button { Task { if await chat.open(entry.id) { dismiss() } } } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(entry.title ?? "新对话").font(.system(size: 15, weight: selected ? .medium : .regular)).lineLimit(1)
                    Text(entry.generating == true ? "正在生成回答" : Date(timeIntervalSince1970: entry.updated_at ?? 0).formatted(date: .abbreviated, time: .shortened))
                        .font(.caption).foregroundStyle(entry.generating == true ? c.accent : c.tertiary)
                }.frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 10).padding(.leading, 12).contentShape(Rectangle())
            }.buttonStyle(.plain).disabled(chat.busy || !chat.ready)
            Menu {
                Button("重命名", systemImage: "pencil") { name = entry.title ?? ""; renaming = entry }
                Button("删除对话", systemImage: "trash", role: .destructive) { deleting = entry }
            } label: { LucideGlyph(path: lucide.MORE, size: 18).foregroundStyle(c.tertiary).frame(width: 40, height: 40) }
                .disabled(chat.busy || !chat.ready).accessibilityLabel("管理对话：\(entry.title ?? "新对话")")
        }.background(selected ? c.fillStrong : c.canvas, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private func dateGroup(_ timestamp: Double) -> String {
        let calendar = Calendar.current; let date = Date(timeIntervalSince1970: timestamp)
        if calendar.isDateInToday(date) { return "今天" }
        if calendar.isDateInYesterday(date) { return "昨天" }
        if let week = calendar.date(byAdding: .day, value: -6, to: calendar.startOfDay(for: Date())), date >= week { return "近 7 天" }
        return "更早"
    }
}

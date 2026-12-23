import SwiftUI

private struct PrimaryTabClearanceKey: EnvironmentKey {
    static let defaultValue: CGFloat = 0
}

private struct PrimaryTabPageIDKey: EnvironmentKey {
    static let defaultValue = "standalone"
}

extension EnvironmentValues {
    var primaryTabClearance: CGFloat {
        get { self[PrimaryTabClearanceKey.self] }
        set { self[PrimaryTabClearanceKey.self] = newValue }
    }

    var primaryTabPageID: String {
        get { self[PrimaryTabPageIDKey.self] }
        set { self[PrimaryTabPageIDKey.self] = newValue }
    }
}

/// 328pt 小胶囊；只有胶囊有材质和描边，外围不绘制底板。
struct FloatingPrimaryTabBar: View {
    let selected: HomeTab
    @Binding var position: CGFloat
    let reduceMotion: Bool
    let onSelect: (HomeTab) -> Void
    let onDragStart: () -> Void
    let onDragEnd: (Int) -> Void
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @Environment(\.layoutDirection) private var layoutDirection
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @ScaledMetric(relativeTo: .caption) private var labelHeight: CGFloat = 15
    @ScaledMetric(relativeTo: .caption) private var labelSize: CGFloat = 11
    @State private var dragging = false
    @State private var dragMoved = false
    @State private var dragGeneration = 0
    @GestureState private var touchActive = false
    @State private var pillStretch: CGFloat = 0
    @State private var lastTabX: CGFloat = 0

    private var tabs: [HomeTab] { HomeTab.allCases.filter { $0.isPrimary } }
    private var rowHeight: CGFloat { max(48, 31 + labelHeight) }

    var body: some View {
        GeometryReader { geo in
            let slot = (geo.size.width - 8) / CGFloat(tabs.count)
            let logicalPosition = min(max(position, 0), CGFloat(tabs.count - 1))
            let visualPosition = layoutDirection == .rightToLeft ? CGFloat(tabs.count - 1) - logicalPosition : logicalPosition
            let center = 4 + slot * (visualPosition + 0.5)
            let blockWidth = max(0, slot - 2)
            // 强调色跟页面位置走，不跟松手才更新的 selected。
            let highlightedIndex = min(max(Int(position.rounded()), 0), tabs.count - 1)
            ZStack(alignment: .topLeading) {
                HStack(spacing: 0) {
                    ForEach(Array(tabs.enumerated()), id: \.element.id) { index, entry in
                        Button {
                            if !dragMoved { onSelect(entry) }
                        } label: {
                            VStack(spacing: 2) {
                                PrimaryTabIcon(entry: entry)
                                    .stroke(style: StrokeStyle(lineWidth: 1.8, lineCap: .round, lineJoin: .round))
                                    .frame(width: 22, height: 22)
                                Text(entry.label)
                                    .font(.system(size: labelSize, weight: .semibold))
                                    .lineLimit(1)
                            }
                            // 图标 / 文字始终留在各自格子里；色块只做背景。
                            .foregroundStyle(index == highlightedIndex ? accent.ctAsTextAccent : Color.ctSecondary)
                            .frame(maxWidth: .infinity)
                            .frame(height: rowHeight)
                            .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(entry.label)
                        .accessibilityAddTraits(entry == selected ? .isSelected : [])
                        .accessibilityIdentifier("tab-\(entry.rawValue)")
                    }
                }
                .padding(.horizontal, 4)

                // 选中色块包住图标 + 文字，宽度是一整格：静止在选中格，
                // 按住拖动时跟手，松手弹回落点。
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(accent.opacity(0.18))
                    .frame(width: blockWidth, height: rowHeight)
                    .scaleEffect(x: 1 + pillStretch, y: 1, anchor: .center)
                    .position(x: center, y: rowHeight / 2)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
            .padding(.vertical, 4)
            .contentShape(Capsule())
            .background(CT.contentSolid(scheme).opacity(0.98), in: Capsule())
            .overlay { Capsule().strokeBorder(CT.glassStroke(scheme), lineWidth: 1) }
            .shadow(color: .black.opacity(scheme == .dark ? 0.2 : 0.08), radius: 2, y: 1)
            .scaleEffect(dragging && !reduceMotion ? 1.015 : 1)
            .animation(reduceMotion ? nil : .spring(response: 0.28, dampingFraction: 0.8), value: dragging)
            .simultaneousGesture(
                DragGesture(minimumDistance: 6)
                    .updating($touchActive) { _, active, _ in active = true }
                    .onChanged { value in
                        guard slot > 0 else { return }
                        if !dragging {
                            dragging = true
                            dragMoved = true
                            dragGeneration += 1
                            pillStretch = 0
                            lastTabX = value.location.x
                            onDragStart()
                        }
                        let delta = value.location.x - lastTabX
                        lastTabX = value.location.x
                        // 克制的液态拉伸：快速滑动最多横向 +12%
                        pillStretch = reduceMotion ? 0 : min(abs(delta) / 28, 0.12)
                        // 页面也跟着手指走：position 是 HomeShell 的页面位置。
                        let physical = min(max((value.location.x - 4) / slot - 0.5, 0), CGFloat(tabs.count - 1))
                        let logical = layoutDirection == .rightToLeft ? CGFloat(tabs.count - 1) - physical : physical
                        position = logical
                    }
                    .onEnded { value in
                        guard slot > 0 else { return }
                        let physical = min(max((value.location.x - 4) / slot - 0.5, 0), CGFloat(tabs.count - 1))
                        let logical = layoutDirection == .rightToLeft ? CGFloat(tabs.count - 1) - physical : physical
                        dragging = false
                        onDragEnd(Int(logical.rounded()))
                        if reduceMotion {
                            pillStretch = 0
                        } else {
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.7)) {
                                pillStretch = 0
                            }
                        }
                        let generation = dragGeneration
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
                            if generation == dragGeneration { dragMoved = false }
                        }
                    }
            )
            .onChange(of: touchActive) { _, active in
                if !active && dragging {
                    dragging = false
                    dragMoved = false
                    pillStretch = 0
                    onDragEnd(tabs.firstIndex(of: selected) ?? 0)
                }
            }
        }
        .frame(height: rowHeight + 8)
        // iPhone Duo 内屏是 regular width；别让胶囊还停在手机的 328pt。
        .frame(maxWidth: 328)
    }
}



@MainActor
final class PrimaryTabBridge: ObservableObject {
    static let shared = PrimaryTabBridge()
    @Published var selected: HomeTab = .timetable
    var onSelect: ((HomeTab) -> Void)?
}

private struct DuoSideBarActiveKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    var duoSideBarActive: Bool {
        get { self[DuoSideBarActiveKey.self] }
        set { self[DuoSideBarActiveKey.self] = newValue }
    }
}

func usesDuoSideBar(width: CGFloat, height: CGFloat) -> Bool {
    if width >= 600 && width <= 950 && height >= 550 && height <= 750 { return true }
    if width >= 600 && width <= 750 && height >= 400 && height <= 500 { return true }
    if width >= 380 && width <= 520 && height >= 600 && height <= 750 && width / height > 0.55 { return true }
    return false
}

struct DuoSideBarRoot<Content: View>: View {
    @ObservedObject private var bridge = PrimaryTabBridge.shared
    @ViewBuilder let content: () -> Content

    var body: some View {
        GeometryReader { geo in
            let fullWidth = geo.size.width + geo.safeAreaInsets.trailing
            let fullHeight = geo.size.height + geo.safeAreaInsets.bottom
            let side = usesDuoSideBar(width: fullWidth, height: fullHeight)
            ZStack(alignment: .topLeading) {
                content()
                    .environment(\.duoSideBarActive, side)
                if side {
                    FloatingPrimarySideBar(selected: bridge.selected, onSelect: { bridge.onSelect?($0) })
                        .position(x: fullWidth - 40, y: 335)
                }
            }
        }
        .ignoresSafeArea(.container, edges: .trailing)
    }
}

/// iPhone Duo 的侧边栏：放在屏幕右侧空白/状态栏一侧，五个标签竖排。
/// 只负责点按；横向拖动仍由底栏负责，侧边栏不抢页面的横划。
struct FloatingPrimarySideBar: View {
    let selected: HomeTab
    let onSelect: (HomeTab) -> Void
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @ScaledMetric(relativeTo: .caption) private var labelHeight: CGFloat = 15
    @ScaledMetric(relativeTo: .caption) private var labelSize: CGFloat = 11

    private var tabs: [HomeTab] { HomeTab.allCases.filter { $0.isPrimary } }
    private var rowHeight: CGFloat { max(48, 31 + labelHeight) }

    var body: some View {
        VStack(spacing: 4) {
            ForEach(tabs) { entry in
                Button { onSelect(entry) } label: {
                    VStack(spacing: 2) {
                        PrimaryTabIcon(entry: entry)
                            .stroke(style: StrokeStyle(lineWidth: 1.8, lineCap: .round, lineJoin: .round))
                            .frame(width: 22, height: 22)
                        Text(entry.label)
                            .font(.system(size: max(9, labelSize - 1), weight: .semibold))
                            .lineLimit(1)
                    }
                    .foregroundStyle(entry == selected ? accent.ctAsTextAccent : Color.ctSecondary)
                    .frame(width: 56, height: rowHeight)
                    .background {
                        if entry == selected {
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .fill(accent.opacity(0.18))
                        }
                    }
                    .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(entry.label)
                .accessibilityAddTraits(entry == selected ? .isSelected : [])
                .accessibilityIdentifier("tab-\(entry.rawValue)")
            }
        }
        .padding(4)
        .background(CT.contentSolid(scheme).opacity(0.98), in: RoundedRectangle(cornerRadius: 28, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 28, style: .continuous)
                .strokeBorder(CT.glassStroke(scheme), lineWidth: 1)
        }
        .shadow(color: .black.opacity(scheme == .dark ? 0.2 : 0.08), radius: 2, y: 1)
        .frame(width: 64)
    }
}

/// 与 Android PrimaryTabIcons 相同的 24×24 线稿，不随选中底片移动。
private struct PrimaryTabIcon: Shape {
    let entry: HomeTab

    func path(in rect: CGRect) -> Path {
        var path = Path()
        func move(_ x: CGFloat, _ y: CGFloat) { path.move(to: CGPoint(x: x, y: y)) }
        func line(_ x: CGFloat, _ y: CGFloat) { path.addLine(to: CGPoint(x: x, y: y)) }
        func curve(_ x1: CGFloat, _ y1: CGFloat, _ x2: CGFloat, _ y2: CGFloat, _ x: CGFloat, _ y: CGFloat) {
            path.addCurve(to: CGPoint(x: x, y: y), control1: CGPoint(x: x1, y: y1), control2: CGPoint(x: x2, y: y2))
        }
        switch entry {
        case .timetable:
            move(6, 4); line(18, 4); curve(20, 4, 21, 5, 21, 7)
            line(21, 18); curve(21, 20, 20, 21, 18, 21); line(6, 21)
            curve(4, 21, 3, 20, 3, 18); line(3, 7); curve(3, 5, 4, 4, 6, 4); path.closeSubpath()
            move(7, 2.5); line(7, 6); move(17, 2.5); line(17, 6); move(3, 9); line(21, 9)
            move(7, 13); line(10, 13); move(14, 13); line(17, 13)
            move(7, 17); line(10, 17); move(14, 17); line(17, 17)
        case .assistant:
            move(20, 13.5); curve(20, 17.5, 16.8, 20, 12, 20)
            line(8, 20); line(3, 22); line(4.2, 17); curve(2.8, 15.5, 2, 13.7, 2, 11.5)
            curve(2, 6.8, 6, 3, 11, 3); line(12.5, 3)
            move(17.5, 2); line(18.7, 5.3); line(22, 6.5); line(18.7, 7.7); line(17.5, 11)
            line(16.3, 7.7); line(13, 6.5); line(16.3, 5.3); path.closeSubpath()
            move(7, 12); line(12, 12); move(7, 16); line(15, 16)
        case .grades:
            move(4, 4); line(4, 18); curve(4, 19.3, 4.7, 20, 6, 20); line(21, 20)
            move(8, 15); line(8, 11); move(13, 15); line(13, 7); move(18, 15); line(18, 3)
        case .tools:
            // 2×2 工具格
            move(4, 4); line(10, 4); line(10, 10); line(4, 10); path.closeSubpath()
            move(14, 4); line(20, 4); line(20, 10); line(14, 10); path.closeSubpath()
            move(4, 14); line(10, 14); line(10, 20); line(4, 20); path.closeSubpath()
            move(14, 14); line(20, 14); line(20, 20); line(14, 20); path.closeSubpath()
        case .profile:
            path.addEllipse(in: CGRect(x: 8, y: 3, width: 8, height: 8))
            move(4, 21); line(4, 19); curve(4, 15.7, 7, 14, 12, 14)
            curve(17, 14, 20, 15.7, 20, 19); line(20, 21)
        case .courses, .importPdf:
            break
        }
        return path.applying(CGAffineTransform(scaleX: rect.width / 24, y: rect.height / 24)
            .concatenating(CGAffineTransform(translationX: rect.minX, y: rect.minY)))
    }
}

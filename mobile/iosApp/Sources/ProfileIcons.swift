import SwiftUI
import SharedCore

/// 「我的」页的线稿图标：形状在 :core `ProfileIconGeometry`（和安卓同一份），这里只描边。
/// 和安卓 ProfileIcons.kt / IconChip 一一对应。
struct ProfileGlyph: View {
    let path: String
    var size: CGFloat = 20

    var body: some View {
        AppIconShape(pathData: path)
            .stroke(
                style: StrokeStyle(
                    lineWidth: size * CGFloat(ProfileIconGeometry.shared.STROKE)
                        / CGFloat(AppIconGeometry.shared.VIEWPORT),
                    lineCap: .round,
                    lineJoin: .round
                )
            )
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

/// 圆角方块底 + 线稿图标。
struct IconChip: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.themeAccent) private var accent
    let path: String
    let tone: IconTone
    var size: CGFloat = 36
    var iconSize: CGFloat = 20

    var body: some View {
        let colors = tone.colors(scheme: scheme, accent: accent)
        ProfileGlyph(path: path, size: iconSize)
            .foregroundStyle(colors.content)
            .frame(width: size, height: size)
            .background(colors.container, in: RoundedRectangle(cornerRadius: size * 0.32, style: .continuous))
    }
}

extension IconTone {
    /// 底块色 + 图标色。陶土跟强调色走（换背景图取色时一起变，和安卓的 primary 一致），
    /// 灰绿 / 雾蓝 / 赭黄 / 危险读 :core `DesignTokens` 的 TONE_*。
    func colors(scheme: ColorScheme, accent: Color) -> (container: Color, content: Color) {
        let tokens = DesignTokens.shared
        let dark = scheme == .dark
        switch self {
        case .clay:
            return (accent.opacity(dark ? 0.24 : 0.16), accent.ctAsTextAccent)
        case .sage:
            return dark
                ? (Color(argb: tokens.DARK_TONE_SAGE_BG), Color(argb: tokens.DARK_TONE_SAGE))
                : (Color(argb: tokens.TONE_SAGE_BG), Color(argb: tokens.TONE_SAGE))
        case .slate:
            return dark
                ? (Color(argb: tokens.DARK_TONE_SLATE_BG), Color(argb: tokens.DARK_TONE_SLATE))
                : (Color(argb: tokens.TONE_SLATE_BG), Color(argb: tokens.TONE_SLATE))
        case .ochre:
            return dark
                ? (Color(argb: tokens.DARK_TONE_OCHRE_BG), Color(argb: tokens.DARK_TONE_OCHRE))
                : (Color(argb: tokens.TONE_OCHRE_BG), Color(argb: tokens.TONE_OCHRE))
        case .danger:
            return dark
                ? (Color(argb: tokens.DARK_TONE_DANGER_BG), Color(argb: tokens.DARK_TONE_DANGER))
                : (Color(argb: tokens.TONE_DANGER_BG), CT.danger)
        default:
            return dark
                ? (Color(argb: tokens.DARK_SOFT), Color.ctSecondary)
                : (Color(argb: tokens.SOFT), Color.ctSecondary)
        }
    }
}

/// 学院 / 专业 / 班级小胶囊用的流式排版：一行放不下就换行（长学院名不再挤成省略号）。
struct FlowLayout: Layout {
    var spacing: CGFloat = 6

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(subviews: subviews, width: proposal.width ?? .infinity)
        let height = rows.last.map { $0.y + $0.height } ?? 0
        let width = rows.map { $0.width }.max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let rows = arrange(subviews: subviews, width: bounds.width)
        for row in rows {
            var x = bounds.minX
            for index in row.indices {
                let size = subviews[index].sizeThatFits(.unspecified)
                subviews[index].place(at: CGPoint(x: x, y: bounds.minY + row.y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
        }
    }

    private struct Row {
        var indices: [Int] = []
        var y: CGFloat = 0
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    private func arrange(subviews: Subviews, width: CGFloat) -> [Row] {
        var rows: [Row] = []
        var current = Row()
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(.unspecified)
            let needed = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            if needed > width, !current.indices.isEmpty {
                rows.append(current)
                current = Row(y: current.y + current.height + spacing)
            }
            current.width = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            current.height = max(current.height, size.height)
            current.indices.append(index)
        }
        if !current.indices.isEmpty { rows.append(current) }
        return rows
    }
}

import SwiftUI
import SharedCore

/// Claude 风格暖纸设计的 iOS 侧令牌与组件。
///
/// 数值全部来自 `:core` 的 `DesignTokens`——和安卓是**同一组数**，
/// 两端风格不会各飘各的。
enum CT {
    // ink 色阶
    static let ink900 = Color(argb: DesignTokens.shared.INK_900)
    static let ink700 = Color(argb: DesignTokens.shared.INK_700)
    static let ink600 = Color(argb: DesignTokens.shared.INK_600)
    static let ink500 = Color(argb: DesignTokens.shared.INK_500)
    static let ink400 = Color(argb: DesignTokens.shared.INK_400)
    static let ink300 = Color(argb: DesignTokens.shared.INK_300)

    // 主色
    static let accent = Color(argb: DesignTokens.shared.ACCENT)
    static let accentSolid = Color(argb: DesignTokens.shared.ACCENT_SOLID)
    static let accentText = Color(argb: DesignTokens.shared.ACCENT_TEXT)
    static let danger = Color(argb: DesignTokens.shared.DANGER)

    // 玻璃
    private static let glass = Color(argb: DesignTokens.shared.GLASS)
    private static let glass2 = Color(argb: DesignTokens.shared.GLASS_2)
    private static let glassLine = Color(argb: DesignTokens.shared.GLASS_LINE)
    private static let darkGlass = Color(argb: DesignTokens.shared.DARK_GLASS)
    private static let darkGlass2 = Color(argb: DesignTokens.shared.DARK_GLASS_2)
    private static let darkGlassLine = Color(argb: DesignTokens.shared.DARK_GLASS_LINE)

    // 背景
    private static let bgBase = Color(argb: DesignTokens.shared.BG_BASE)
    private static let darkBgBase = Color(argb: DesignTokens.shared.DARK_BG_BASE)
    private static let blobs: [Color] = [
        Color(argb: DesignTokens.shared.BG_BLOB_1),
        Color(argb: DesignTokens.shared.BG_BLOB_2),
        Color(argb: DesignTokens.shared.BG_BLOB_3),
        Color(argb: DesignTokens.shared.BG_BLOB_4),
    ]
    private static let darkBlobs: [Color] = [
        Color(argb: DesignTokens.shared.DARK_BG_BLOB_1),
        Color(argb: DesignTokens.shared.DARK_BG_BLOB_2),
        Color(argb: DesignTokens.shared.DARK_BG_BLOB_3),
        Color(argb: DesignTokens.shared.DARK_BG_BLOB_4),
    ]

    // 圆角
    static let radiusLg: CGFloat = CGFloat(DesignTokens.shared.RADIUS_LG)
    static let radiusMd: CGFloat = CGFloat(DesignTokens.shared.RADIUS_MD)
    static let radiusSm: CGFloat = CGFloat(DesignTokens.shared.RADIUS_SM)

    static func glassFill(_ scheme: ColorScheme, strong: Bool = false) -> Color {
        if scheme == .dark { return strong ? darkGlass2 : darkGlass }
        return strong ? glass2 : glass
    }

    static func glassStroke(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? darkGlassLine : glassLine
    }

    static func base(_ scheme: ColorScheme) -> Color { scheme == .dark ? darkBgBase : bgBase }

    static func pageBackdrop(_ scheme: ColorScheme) -> Color {
        Color(argb: scheme == .dark ? DesignTokens.shared.DARK_PAGE_BACKDROP : DesignTokens.shared.PAGE_BACKDROP)
    }

    /// 两端共用的实心纸面，比深色画布亮一层。
    static func contentSolid(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(argb: DesignTokens.shared.DARK_PANEL) : Color(argb: DesignTokens.shared.PANEL)
    }

    /// 分组内容卡的描边。浅色下不能用玻璃那条白线（白边压在白卡上等于没有）。
    static func contentCardStroke(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? darkGlassLine : glassLine
    }

    /// 次级按钮与选项底色。
    static func face(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(argb: DesignTokens.shared.DARK_SOFT) : Color(argb: DesignTokens.shared.SOFT)
    }

    /// 充电桩「空闲」的灰绿（与安卓 chargeIdleColor 同一组令牌）。
    static func chargeIdle(_ scheme: ColorScheme) -> Color {
        Color(argb: scheme == .dark ? DesignTokens.shared.DARK_CHARGE_IDLE : DesignTokens.shared.CHARGE_IDLE)
    }
    /// 背景图上的压层浓度：图离主题底色越远压得越厚（和安卓 `imageScrim` 同一套规则）。
    /// 0.45（图本来就接近底色）→ 0.85（纯白图配深色主题，压完文字仍有 ≈5:1 对比度）。
    static func scrimOpacity(imageLuminance: Double?, scheme: ColorScheme) -> Double {
        let bgLum = scheme == .dark ? 0.02 : 0.98
        let lum = imageLuminance ?? bgLum
        return min(max(0.45 + 0.55 * abs(lum - bgLum), 0.45), 0.85)
    }

    static func blob(_ scheme: ColorScheme, _ index: Int) -> Color {
        let list = scheme == .dark ? darkBlobs : blobs
        return list[index % list.count]
    }
}

// MARK: - 文字用的自适应色

private func ctUIColor(_ argb: Int64) -> UIColor {
    UIColor(
        red: CGFloat((argb >> 16) & 0xFF) / 255,
        green: CGFloat((argb >> 8) & 0xFF) / 255,
        blue: CGFloat(argb & 0xFF) / 255,
        alpha: CGFloat((argb >> 24) & 0xFF) / 255
    )
}

/// 深/浅两套值的自适应颜色（SwiftUI 会跟着 colorScheme 走，用的时候不用再传 scheme）。
private func ctDynamic(light: Int64, dark: Int64) -> Color {
    Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? ctUIColor(dark) : ctUIColor(light) })
}

extension Color {
    /// 次级文字：浅色 INK_600 / 深色 DARK_INK_600。
    /// 比系统的 `.secondary` 对比度高——系统在深色底上只有 ~3.3:1（用户报过「对比度太低」）。
    static let ctSecondary = ctDynamic(
        light: DesignTokens.shared.INK_600, dark: DesignTokens.shared.DARK_INK_600
    )

    /// 三级文字：浅色 INK_500 / 深色 DARK_INK_400。
    static let ctTertiary = ctDynamic(
        light: DesignTokens.shared.INK_500, dark: DesignTokens.shared.DARK_INK_400
    )

    /// 把强调色当「文字 / 图标」用时的版本：浅色下就是它本身，深色下**提亮**——
    /// 不然 #52697D 压在深色底上只有 ~1.6:1（用户截图里那些小节标题就是这么糊的）。
    /// 填充用的强调色别用它（填充要深，白字才压得住）。
    var ctAsTextAccent: Color {
        let base = UIColor(self)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard base.getRed(&r, green: &g, blue: &b, alpha: &a) else { return self }
        // 42% 时实测只有 3.5:1（小字要 ≥4.5），提到 62% → 约 4.9:1
        func lift(_ value: CGFloat) -> CGFloat { value + (1 - value) * 0.62 }
        let lifted = UIColor(red: lift(r), green: lift(g), blue: lift(b), alpha: a)
        return Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? lifted : base })
    }
}

extension UIImage {
    /// 整张图的平均明度（0=黑、1=白）：缩到 1×1 画一次得到的就是平均色。
    var ctMeanLuminance: Double? {
        guard let cg = cgImage else { return nil }
        var pixel = [UInt8](repeating: 0, count: 4)
        guard let context = CGContext(
            data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return nil }
        context.draw(cg, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        let r = Double(pixel[0]) / 255, g = Double(pixel[1]) / 255, b = Double(pixel[2]) / 255
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}

/// 主页纸面外的暖灰底，让顶部圆角与下拉时的外轮廓可见。
struct DesignCanvas: View {
    @Environment(\.colorScheme) private var scheme
    var body: some View { CT.pageBackdrop(scheme).ignoresSafeArea() }
}

// MARK: - 纸面容器（保留旧调用名）

private struct GlassPanelModifier<S: InsettableShape>: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    let shape: S
    let strong: Bool

    func body(content: Content) -> some View {
        content
            .background {
                shape.fill(CT.glassFill(scheme, strong: strong))
            }
            .overlay(shape.strokeBorder(CT.glassStroke(scheme), lineWidth: 1))
    }
}

extension View {
    /// 给内容套上统一纸面（圆角矩形）。
    func glassPanel(cornerRadius: CGFloat = CT.radiusMd, strong: Bool = false) -> some View {
        modifier(GlassPanelModifier(shape: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous), strong: strong))
    }

    /// 同上的任意形状版本（比如外壳那张顶部圆角的大卡片）。
    func glassPanel<S: InsettableShape>(shape: S, strong: Bool = false) -> some View {
        modifier(GlassPanelModifier(shape: shape, strong: strong))
    }

    /// 内容分组：实心纸面与细边缘。
    func contentCard(cornerRadius: CGFloat = CT.radiusMd) -> some View {
        modifier(ContentCardModifier(cornerRadius: cornerRadius))
    }

    /// 带柔和暖投影的主卡（安卓 HeroCard）：浅色下浮起来，深色只描边不投影（深底上投影发浑）。
    func heroCard() -> some View {
        modifier(HeroCardModifier())
    }
}

private struct HeroCardModifier: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    /// 低饱和暖褐，和安卓 HeroShadowColor 0xFF7A6B52 同色。
    private static let shadowColor = Color(red: 0x7A / 255, green: 0x6B / 255, blue: 0x52 / 255)

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: CT.radiusLg, style: .continuous)
        content
            .background(CT.contentSolid(scheme), in: shape)
            .overlay(shape.strokeBorder(CT.contentCardStroke(scheme), lineWidth: 1))
            .shadow(color: scheme == .dark ? .clear : Self.shadowColor.opacity(0.2), radius: 10, x: 0, y: 4)
    }
}

// MARK: - 编辑式排版零件（安卓 ui/theme/Editorial.kt、PageHeading.kt；HANDOFF 第 93 节）

extension CT {
    /// 各内容页统一的左右内边距（安卓 PagePadding = 20dp），切 Tab 时内容左缘不跳。
    static let pagePadding: CGFloat = 20
}

/// 字母间距小标签（如「SETTINGS」「CHARGING」）。
struct Kicker: View {
    let text: String
    var color: Color = .ctSecondary
    var tracking: CGFloat = 1.5

    var body: some View {
        Text(text)
            .font(.caption.weight(.medium))
            .tracking(tracking)
            .foregroundStyle(color)
            .lineLimit(1)
    }
}

/// 发丝分割线：标题与内容之间的节奏（颜色同安卓 outlineVariant = 卡片描边令牌）。
struct Hairline: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Rectangle()
            .fill(CT.contentCardStroke(scheme))
            .frame(height: 1)
            .accessibilityHidden(true)
    }
}

/// 页头：可选眉标 + 衬线大标题 + 副标题 + 发丝线（安卓 PageHeading）。
struct PageHeading: View {
    @Environment(\.themeAccent) private var accent
    let title: String
    var subtitle: String = ""
    var kicker: String = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if !kicker.isEmpty {
                Kicker(text: kicker, color: accent.ctAsTextAccent)
            }
            Text(title).font(.system(.largeTitle, design: .serif))
            if !subtitle.isEmpty {
                Text(subtitle)
                    .font(.footnote)
                    .foregroundStyle(Color.ctSecondary)
            }
            Hairline().padding(.top, 6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 10)
        .padding(.bottom, 10)
    }
}

private struct ContentCardModifier: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    let cornerRadius: CGFloat

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content
            .background(CT.contentSolid(scheme), in: shape)
            .overlay(shape.strokeBorder(CT.contentCardStroke(scheme), lineWidth: 1))
    }
}

/// 二级页推进 / 返回的**唯一**一份实现（220ms easeInOut + 水平推进 + 淡入淡出）：
/// 「我的」的二级菜单和课表的子页（课程 / 导入）共用，不要再写另一套。
enum SecondaryRoute {
    static let duration: Double = 0.22

    /// 进入：从右边推进来；返回：从左边回来。配一点淡入淡出，别硬切。
    static func transition(forward: Bool) -> AnyTransition {
        .asymmetric(
            insertion: .move(edge: forward ? .trailing : .leading).combined(with: .opacity),
            removal: .move(edge: forward ? .leading : .trailing).combined(with: .opacity)
        )
    }

    /// 跟随系统「减少动态效果」：开了就瞬间切换，不强行播。
    static func animation(reduceMotion: Bool) -> Animation? {
        reduceMotion ? nil : .easeInOut(duration: duration)
    }
}

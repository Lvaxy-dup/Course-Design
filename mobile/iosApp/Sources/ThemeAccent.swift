import SwiftUI
import SharedCore

/// 「主题色跟着背景图走」这套东西的 iOS 侧。
///
/// 整条链路和安卓共用同一份算法，只有**像素解码**是平台代码：
/// 解码（这里，CoreGraphics）→ 挑主色（core 的 `ThemeSeeds.seedsFromPixels`）
/// → 生成配色（core 的 `ColorMath`）。
/// iOS 没有 Material You 那套完整配色，所以这里只取**主色**当强调色
/// （按钮、开关、今天那一列、选中的星期几……都是它）。

// MARK: - 强调色走环境传递

/// 自己定义一个环境值来传强调色。
///
/// 为什么不直接用 `Color.accentColor`：它读的是资源目录里的 AccentColor（或系统蓝），
/// **不会**跟着 `.tint()` 变，所以视图里写死的 `Color.accentColor` 在动态取色下会纹丝不动。
private struct ThemeAccentKey: EnvironmentKey {
    // 没设背景图（或没开动态取色）时用设计主色，而不是系统蓝
    static let defaultValue: Color = CT.accentSolid
}

extension EnvironmentValues {
    /// 当前强调色。默认是系统强调色；开了动态取色就是背景图里挑出来的主色。
    var themeAccent: Color {
        get { self[ThemeAccentKey.self] }
        set { self[ThemeAccentKey.self] = newValue }
    }
}

// MARK: - 像素解码（唯一的平台代码）

enum ImagePixels {

    /// 把图片降采样后读成 ARGB 像素。
    ///
    /// 和安卓一样先降采样再逐像素看：抽色不需要原图精度，一张 4000px 的照片
    /// 全解码要几十兆内存，白花。
    static func decodeArgb(path: String, targetLongestSide: Int) -> KotlinIntArray? {
        let url = URL(fileURLWithPath: path)
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }

        // ImageIO 直接给缩略图，省得自己算采样率
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: targetLongestSide,
            kCGImageSourceCreateThumbnailWithTransform: true,
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return nil
        }

        let width = image.width
        let height = image.height
        guard width > 0, height > 0 else { return nil }

        var buffer = [UInt8](repeating: 0, count: width * height * 4)
        let ok = buffer.withUnsafeMutableBytes { raw -> Bool in
            guard let context = CGContext(
                data: raw.baseAddress,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: width * 4,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else {
                return false
            }
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        guard ok else { return nil }

        let pixels = KotlinIntArray(size: Int32(width * height))
        for index in 0..<(width * height) {
            let r = UInt32(buffer[index * 4])
            let g = UInt32(buffer[index * 4 + 1])
            let b = UInt32(buffer[index * 4 + 2])
            let a = UInt32(buffer[index * 4 + 3])
            // ⚠️ 必须先拼成 UInt32 再转。直接用 Int32 做 (255 << 24) 会溢出、
            // Swift 在溢出时是直接 trap 的（不是回绕）。
            let argb = (a << 24) | (r << 16) | (g << 8) | b
            pixels.set(index: Int32(index), value: Int32(bitPattern: argb))
        }
        return pixels
    }
}

// MARK: - 取主题色

enum DynamicTheme {

    /// 抽色用的降采样边长，和安卓的 `COLOR_SAMPLE_SIZE` 一致。
    static let sampleSize = 64

    /// 从背景图里挑一个主色。图不存在、解不开、或者整张图挑不出彩色（灰度照片）都返回 nil，
    /// 调用方回落到系统强调色。
    static func accentColor(backgroundImage name: String) -> Color? {
        guard !name.isEmpty else { return nil }
        let path = FileManager.default
            .urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent(name)
            .path
        guard FileManager.default.fileExists(atPath: path) else { return nil }
        guard let pixels = ImagePixels.decodeArgb(path: path, targetLongestSide: sampleSize) else {
            return nil
        }
        guard let seeds = ThemeSeedsKt.seedsFromPixels(pixels: pixels) else { return nil }
        return Color(argb: Int64(seeds.primary))
    }
}

/// 算好的主题色。解码有 I/O，放后台算，算完回主线程。
final class DynamicTintModel: ObservableObject {
    @Published private(set) var accent: Color = CT.accentSolid

    private var currentKey = ""

    /// 换图时文件名必变。成绩、聊天和普通设置不需要重新解码图片。
    func refresh() {
        let data = sharedStore.current
        let settings = data.settings
        let enabled = settings.dynamicColor && !settings.backgroundImage.isEmpty
        let key = enabled ? settings.backgroundImage : "off"
        guard key != currentKey else { return }
        currentKey = key

        guard enabled else {
            accent = CT.accentSolid
            return
        }
        let name = settings.backgroundImage
        DispatchQueue.global(qos: .userInitiated).async {
            let color = DynamicTheme.accentColor(backgroundImage: name)
            DispatchQueue.main.async {
                guard self.currentKey == key else { return }
                self.accent = color ?? CT.accentSolid
            }
        }
    }
}

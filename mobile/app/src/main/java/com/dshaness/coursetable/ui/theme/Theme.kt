package com.dshaness.coursetable.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import com.dshaness.coursetable.data.COURSE_SATURATION_DEFAULT
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 全 App 主题。
 *
 * 纸底/内容面固定用**设计令牌**（[DesignLightScheme] / [DesignDarkScheme]）。
 *
 * `dynamicColor` 现在只表示「**跟背景图取色**」：设了背景图并且开关打开时，
 * 强调色从图里算（和 iOS 的行为一致）；没设图就用统一的陶土橙主色。
 * （以前还会跟随手机壁纸，那会让两端风格对不上，也不符合这次统一的设计——已去掉。）
 */
@Composable
fun CourseTableTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    /** 课表背景图的文件名（在 filesDir 下）。设了图就从这张图取色。 */
    backgroundImage: String = "",
    /** 课程色饱和度（HSL 百分点），见 AppSettings.courseSaturation。 */
    courseSaturation: Int = COURSE_SATURATION_DEFAULT,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scheme = if (dynamicColor && backgroundImage.isNotBlank()) {
        // 以**设计配色**为底，只用图片算出来的强调色覆盖它——这样 surfaces / 玻璃 / 文字
        // 永远是设计的那套，换背景图只会让主色变，不会让某些行「变了个色」
        val image = rememberBackgroundScheme(context, backgroundImage, darkTheme)
        if (image != null) designScheme(darkTheme).withImageAccent(image) else designScheme(darkTheme)
    } else {
        designScheme(darkTheme)
    }

    CompositionLocalProvider(
        LocalIsDark provides darkTheme,
        LocalCourseSaturation provides courseSaturation,
        // ⚠️ 必须有这一句：MaterialTheme 自己不设 LocalContentColor，默认是 **Color.Black**。
        // 我们的主卡片用的是 glassFill()（不是 ColorScheme 的角色色），Surface 的
        // contentColorFor() 匹配不到角色、就回落到 LocalContentColor——于是卡片里所有
        // 「没显式写色」的文字在深色模式下全是黑的（导入页标题就中过这个招）。
        LocalContentColor provides scheme.onBackground,
    ) {
        MaterialTheme(colorScheme = scheme, typography = DesignTypography, shapes = DesignShapes, content = content)
    }
}

private fun designScheme(dark: Boolean): ColorScheme =
    if (dark) DesignDarkScheme else DesignLightScheme

// 抽色要解码整张照片，冷启动会看见颜色跳一下。按「文件名 + 明暗」缓存，
// 同一次运行里切页面、切深浅色都不用重算。
private var backgroundSchemeKey: String? = null
private var backgroundScheme: ColorScheme? = null

@Composable
private fun rememberBackgroundScheme(
    context: Context,
    imageName: String,
    dark: Boolean,
): ColorScheme? {
    val key = "$imageName|$dark"
    val scheme by produceState(
        initialValue = if (backgroundSchemeKey == key) backgroundScheme else null,
        key,
    ) {
        if (backgroundSchemeKey == key) {
            value = backgroundScheme
            return@produceState
        }
        value = withContext(Dispatchers.Default) { schemeFromBackground(context, imageName, dark) }
        backgroundSchemeKey = key
        backgroundScheme = value
    }
    return scheme
}

/** 读出背景图、抽主色、生成配色。图不存在或抽不出彩色时返回 null。 */
private fun schemeFromBackground(
    context: Context,
    imageName: String,
    dark: Boolean,
): ColorScheme? {
    val file = File(context.filesDir, imageName)
    if (!file.exists()) return null
    // 抽色不需要原图精度，先降采样到 64px 上下再逐像素看
    val pixels = AndroidImageDecoder.decodeArgb(file.absolutePath, COLOR_SAMPLE_SIZE) ?: return null
    val seeds = seedsFromPixels(pixels) ?: return null
    return colorSchemeFromSeeds(seeds, dark)
}

private const val COLOR_SAMPLE_SIZE = 64

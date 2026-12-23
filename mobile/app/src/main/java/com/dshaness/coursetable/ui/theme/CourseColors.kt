package com.dshaness.coursetable.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

/** 课程方块的一支配色：底色 + 上面的文字色。 */
data class CoursePalette(val container: Color, val content: Color)

/**
 * 取课程配色。
 *
 * 颜色表和「按课程名自动分配」的规则现在都在 `:core` 里
 * （`core/.../ui/theme/CourseColors.kt`），和 iOS 共用同一套——
 * 原来这份表只存在于安卓，iOS 只能自己挑系统色，同一个「高等数学」两边颜色完全不同。
 * 这里只做一层 Compose 包装。
 *
 * @param colorIndex 用户手选的序号；-1 = 按课程名自动分配
 */
@Composable
@ReadOnlyComposable
fun paletteFor(courseName: String, colorIndex: Int = -1): CoursePalette {
    val colors = courseColorsFor(
        courseName = courseName,
        colorIndex = colorIndex,
        dark = LocalIsDark.current,
        saturationBoost = LocalCourseSaturation.current,
    )
    return CoursePalette(
        container = Color(colors.container.toInt()),
        content = Color(colors.content.toInt()),
    )
}

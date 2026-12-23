package com.dshaness.coursetable.ui.assistant

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.dshaness.coursetable.ui.theme.LocalIsDark

/**
 * 助手沿用全局纸面角色。层级参考 OpenUI：灰色一律由墨色按透明度派生
 * （底纹 4/8%、描边 9/16%、次要文字 62%、提示文字 38%），深色模式里墨色变浅、自动反过来；
 * 主要操作（你的提问、发送、新对话）用「反色」= 墨色底 + 纸色字，陶土色只留给品牌标记和链接。
 */
internal data class AssistantColors(
    val canvas: Color, val surface: Color, val soft: Color, val bubble: Color,
    val ink: Color, val muted: Color, val line: Color, val accent: Color, val onAccent: Color,
) {
    val fill: Color get() = ink.copy(alpha = .04f)
    val fillStrong: Color get() = ink.copy(alpha = .08f)
    val border: Color get() = ink.copy(alpha = .09f)
    val borderStrong: Color get() = ink.copy(alpha = .16f)
    val secondary: Color get() = ink.copy(alpha = .62f)
    val tertiary: Color get() = ink.copy(alpha = .38f)
    val inverted: Color get() = ink
    val onInverted: Color get() = canvas
}

private val Light = AssistantColors(Color(0xFFFAF9F5), Color(0xFFFFFEFB), Color(0xFFF5F0E8), Color(0xFFEEECE7),
    Color(0xFF292723), Color(0xFF6C6A64), Color(0xFFE0DACE), Color(0xFFB86549), Color.White)
private val Dark = AssistantColors(Color(0xFF262624), Color(0xFF30302E), Color(0xFF201F1C), Color(0xFF35332E),
    Color(0xFFF0EEE6), Color(0xFFA5A199), Color(0xFF4A4740), Color(0xFFE08E72), Color(0xFF1C1B19))
internal val LocalAssistantColors = staticCompositionLocalOf { Light }

@Composable
internal fun AssistantTheme(content: @Composable () -> Unit) {
    val dark = LocalIsDark.current
    val c = if (dark) Dark else Light
    val scheme = MaterialTheme.colorScheme
    val unified = c.copy(canvas = scheme.background, surface = scheme.surface, soft = scheme.surfaceVariant,
        bubble = scheme.surfaceVariant, ink = scheme.onSurface, muted = scheme.onSurfaceVariant,
        line = scheme.outlineVariant, accent = scheme.primary, onAccent = scheme.onPrimary)
    CompositionLocalProvider(LocalAssistantColors provides unified) {
        MaterialTheme(colorScheme = scheme,
            typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content)
    }
}

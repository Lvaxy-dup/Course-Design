package com.dshaness.coursetable.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.JwMenuGlyph
import com.dshaness.coursetable.ui.theme.DesignTokens
import com.dshaness.coursetable.ui.theme.IconTone
import com.dshaness.coursetable.ui.theme.LocalIsDark
import com.dshaness.coursetable.ui.theme.ProfileIconGeometry

/**
 * 「我的」页的线稿图标：形状在 :core [ProfileIconGeometry]（和 iOS 同一份），这里只描边渲染。
 * 和底栏 PrimaryTabIcons 同一套画法（24dp 画布、1.8 描边、圆头圆角）。
 */
internal object ProfileIcons {
    val Settings = outline("设置", ProfileIconGeometry.SETTINGS)
    val Refresh = outline("刷新", ProfileIconGeometry.REFRESH)
    val Trash = outline("清除", ProfileIconGeometry.TRASH)
    val Logout = outline("退出", ProfileIconGeometry.LOGOUT)
    val External = outline("在教务页打开", ProfileIconGeometry.EXTERNAL)

    private val byPath = HashMap<String, ImageVector>()

    /** 同一串 path 只建一次 ImageVector（快捷入口、三组入口、二级条目共用）。 */
    fun of(pathData: String): ImageVector = byPath.getOrPut(pathData) { outline("icon", pathData) }

    private fun outline(name: String, pathData: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(pathData),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = ProfileIconGeometry.STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}

/** 菜单条目的图标和底色，都由 :core 决定。 */
internal fun JwMenuGlyph.icon(): Pair<ImageVector, IconTone> =
    ProfileIcons.of(ProfileIconGeometry.pathFor(this)) to ProfileIconGeometry.toneFor(this)

/**
 * 底块色 to 图标色。陶土 / 灰绿 / 雾蓝跟主题走（换背景图取色时一起变），
 * 赭黄是固定的第四色，凑够四格快捷不重色；危险操作用 error。
 */
@Composable
@ReadOnlyComposable
internal fun IconTone.colors(): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        IconTone.Clay -> scheme.primaryContainer to scheme.primary
        IconTone.Sage -> scheme.secondaryContainer to scheme.secondary
        IconTone.Slate -> scheme.tertiaryContainer to scheme.tertiary
        IconTone.Ochre -> if (LocalIsDark.current) {
            Color(DesignTokens.DARK_TONE_OCHRE_BG.toInt()) to Color(DesignTokens.DARK_TONE_OCHRE.toInt())
        } else {
            Color(DesignTokens.TONE_OCHRE_BG.toInt()) to Color(DesignTokens.TONE_OCHRE.toInt())
        }
        IconTone.Neutral -> scheme.surfaceVariant to scheme.onSurfaceVariant
        IconTone.Danger -> scheme.errorContainer to scheme.error
    }
}

/** 圆角方块底 + 线稿图标。 */
@Composable
internal fun IconChip(icon: ImageVector, tone: IconTone, size: Dp = 36.dp, iconSize: Dp = 20.dp) {
    val (container, content) = tone.colors()
    Box(
        modifier = Modifier.size(size).background(container, RoundedCornerShape(size * 0.32f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(iconSize))
    }
}

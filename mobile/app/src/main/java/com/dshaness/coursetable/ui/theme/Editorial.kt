package com.dshaness.coursetable.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 「精装版 Claude」编辑式设计语言的共享零件。
 *
 * 在原有暖纸 / 墨色 / 陶土橙 / 衬线标题之上，补一层「被精心排版过」的质感：
 * 字母间距小标签（Kicker）、小节标签、发丝线、带柔和暖投影的 hero 卡。
 * 只用现有颜色令牌，不引入新色系。
 */

/** 卡片 / 区块上方的字母间距小标签（如「UP NEXT · 下一节」）——编辑式排版的点睛。 */
@Composable
fun Kicker(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    letterSpacing: TextUnit = 1.5.sp,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        letterSpacing = letterSpacing,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 列表分组上方的字母间距小节标签，紧贴着它所属的那张卡。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Kicker(
        text = text,
        modifier = modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 1.2.sp,
    )
}

/** 发丝分割线：用来在标题与内容之间建立编辑式节奏。 */
@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.outlineVariant) {
    HorizontalDivider(modifier = modifier, color = color)
}

/** hero 卡的柔和暖投影色（低饱和暖褐）。 */
private val HeroShadowColor = Color(0xFF7A6B52)

/**
 * 带柔和暖投影的 hero 卡：浅色模式让主卡「浮」起来，深色模式只描边不投影
 * （深底上的投影发浑，靠描边 + 纸面层级区分即可）。
 */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(DesignTokens.RADIUS_LG.dp)
    val elevation = if (LocalIsDark.current) 0.dp else 9.dp
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = elevation, shape = shape, clip = false, ambientColor = HeroShadowColor, spotColor = HeroShadowColor),
        shape = shape,
        color = contentCardFill(),
        border = BorderStroke(1.dp, contentCardStroke()),
    ) {
        Column(content = content)
    }
}

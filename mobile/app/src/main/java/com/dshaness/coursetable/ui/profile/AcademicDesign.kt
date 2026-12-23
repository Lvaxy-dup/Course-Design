package com.dshaness.coursetable.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.ui.theme.LocalIsDark
import java.util.Locale

/** 学业指标沿用全局纸面，关键考试/排名保留墨色信息卡。 */
internal data class AcademicColors(
    val canvas: Color, val surface: Color, val soft: Color, val line: Color,
    val ink: Color, val muted: Color, val accent: Color, val teal: Color,
    val feature: Color = Color(0xFF201E1B), val onFeature: Color = Color(0xFFFAF9F5),
    val featureMuted: Color = Color(0xFFBFB8AC), val amber: Color = Color(0xFFF1BA7F),
)
private val AcademicLight = AcademicColors(Color(0xFFFAF9F5), Color(0xFFFFFEFB), Color(0xFFF1EBE1),
    Color(0xFFE3DCD1), Color(0xFF252523), Color(0xFF6C6A64), Color(0xFFAC563E), Color(0xFF337D70))
private val AcademicDark = AcademicColors(Color(0xFF262624), Color(0xFF30302C), Color(0xFF38352F),
    Color(0xFF4C4840), Color(0xFFF0EEE6), Color(0xFFB3AFA4), Color(0xFFE99A7C), Color(0xFF87CDBD))
internal val LocalAcademicColors = staticCompositionLocalOf { AcademicLight }

@Composable
internal fun AcademicTheme(content: @Composable () -> Unit) {
    val dark = LocalIsDark.current
    val c = if (dark) AcademicDark else AcademicLight
    val scheme = MaterialTheme.colorScheme
    val unified = c.copy(canvas = scheme.background, surface = scheme.surface, soft = scheme.surfaceVariant,
        line = scheme.outlineVariant, ink = scheme.onSurface, muted = scheme.onSurfaceVariant, accent = scheme.primary,
        feature = Color(0xFF141413))
    CompositionLocalProvider(LocalAcademicColors provides unified, LocalContentColor provides unified.ink) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
internal fun AcademicCard(modifier: Modifier = Modifier, featured: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalAcademicColors.current
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = if (featured) c.feature else c.surface,
        contentColor = if (featured) c.onFeature else c.ink, border = if (featured) null else BorderStroke(1.dp, c.line)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun AcademicSection(title: String, detail: String) {
    val c = LocalAcademicColors.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, Modifier.weight(1f), fontFamily = FontFamily.Serif, fontSize = 23.sp, color = c.ink)
        Text(detail, color = c.muted, fontSize = 11.sp, modifier = Modifier.padding(start = 10.dp, bottom = 3.dp))
    }
}

@Composable
internal fun AcademicHint(icon: ImageVector, title: String, body: String, action: String? = null, onAction: () -> Unit = {}, enabled: Boolean = true) {
    val c = LocalAcademicColors.current
    AcademicCard {
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(26.dp))
        Text(title, fontFamily = FontFamily.Serif, fontSize = 22.sp)
        Text(body, fontSize = 13.sp, lineHeight = 21.sp, color = c.muted)
        if (action != null) Button(onClick = onAction, enabled = enabled, shape = RoundedCornerShape(12.dp)) { Text(action) }
    }
}

@Composable
internal fun ChoiceButton(label: String, choices: List<Pair<Int, String>>, enabled: Boolean, onSelect: (Int) -> Unit, modifier: Modifier) {
    val c = LocalAcademicColors.current
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(onClick = { expanded = true }, enabled = enabled, color = c.soft,
            shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Outlined.KeyboardArrowDown, null, tint = c.muted, modifier = Modifier.padding(start = 6.dp).size(18.dp))
            }
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false },
            containerColor = c.surface, tonalElevation = 0.dp, border = BorderStroke(1.dp, c.line)) {
            choices.forEach { (value, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { expanded = false; onSelect(value) }) }
        }
    }
}

@Composable
internal fun MetricValue(label: String, value: String, modifier: Modifier = Modifier, note: String? = null) {
    val c = LocalAcademicColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(label, color = c.muted, fontSize = 11.sp, lineHeight = 17.sp)
        Text(value, fontSize = 31.sp, fontFamily = FontFamily.Serif, color = c.ink)
        note?.let { Text(it, color = c.muted, fontSize = 11.sp, lineHeight = 17.sp) }
    }
}

internal fun Double.academicNumber(): String = if (isFinite()) String.format(Locale.CHINA, "%.2f", this) else "待核实"

/** 只展示有效排名的位置，不用平均分伪造分布或跨学期升降。 */
internal fun rankTopPercent(rank: Int, total: Int): Double? =
    if (total > 0 && rank in 1..total) rank.toDouble() / total * 100.0 else null

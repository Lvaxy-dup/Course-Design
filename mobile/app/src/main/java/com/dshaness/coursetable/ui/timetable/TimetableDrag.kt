package com.dshaness.coursetable.ui.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseAdjustmentText
import com.dshaness.coursetable.data.PeriodTime
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.WeekCourse
import com.dshaness.coursetable.data.moveBlocker
import com.dshaness.coursetable.ui.theme.paletteFor
import kotlin.math.roundToInt

/**
 * 课表上「长按拖动，只改这一周」的零件（2026-11-11）。规则和存储在 :core 的 CourseAdjustment.kt。
 *
 * 为什么是长按再拖：课表本身左右翻周、上下滚动、往下拉窗帘，轻划一下都有用处；
 * 长按拿起（震一下）之后才算拖课，不会和这些手势抢。
 */
internal data class DropSlot(
    val weekday: Int,
    val row: Int,
    val startPeriod: Int,
    val endPeriod: Int,
    /** 这个位置这周已经有的课；null = 可以放 */
    val blocker: Course?,
)

/** 手指拖到哪就吸附到哪一格；节数不变，放不下（超出网格 / 节次不连续）返回 null。 */
internal fun dropSlotOf(
    entry: WeekCourse,
    fromRow: Int,
    offset: Offset,
    columnPx: Float,
    rowPx: Float,
    days: Int,
    periods: List<PeriodTime>,
    data: TimetableData,
    fromWeek: Int,
    toWeek: Int = fromWeek,
): DropSlot? {
    val span = entry.course.span
    if (periods.size < span || columnPx <= 0f || rowPx <= 0f) return null
    val day = (entry.course.weekday - 1 + (offset.x / columnPx).roundToInt()).coerceIn(0, days - 1) + 1
    val row = (fromRow + (offset.y / rowPx).roundToInt()).coerceIn(0, periods.size - span)
    val start = periods[row].period
    val end = periods[row + span - 1].period
    if (end - start + 1 != span) return null
    return DropSlot(day, row, start, end, data.moveBlocker(entry.source, fromWeek, day, start, toWeek))
}

/** 拖动时放下去的那一格：能放是主题色，撞课是红色。 */
@Composable
internal fun DropHighlight(slot: DropSlot, modifier: Modifier) {
    val color = if (slot.blocker == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.16f)),
    )
}

/** 拖动中顶部的一句话：「放到 周五 3–4节」/「和《大学物理》撞了」。 */
@Composable
internal fun DropHint(entry: WeekCourse, slot: DropSlot?, week: Int, modifier: Modifier) {
    val blocked = slot?.blocker != null
    val text = when {
        slot == null -> "这里放不下"
        slot.blocker != null -> "和《" + slot.blocker.name.ifBlank { "未命名课程" } + "》撞了"
        slot.weekday == entry.source.weekday && slot.startPeriod == entry.source.startPeriod -> "放回原来的时间"
        else -> "放到 " + CourseAdjustmentText.slot(slot.weekday, slot.startPeriod, slot.endPeriod) + " · 只改第 " + week + " 周"
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (blocked || slot == null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.inverseSurface,
        contentColor = if (blocked || slot == null) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 4.dp,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 调过课的方块右上角的小「调」字。 */
@Composable
internal fun MovedBadge(course: Course, modifier: Modifier) {
    val palette = paletteFor(course.name, course.colorIndex)
    Box(
        modifier.size(14.dp).background(palette.content.copy(alpha = 0.85f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text("调", color = palette.container, fontSize = 8.sp, lineHeight = 8.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * 调走 / 停课后原来的位置：淡淡的虚线框，提醒「这里本来有课」。点它和点课一样打开详情（可恢复）。
 */
@Composable
internal fun VacatedBlock(entry: WeekCourse, modifier: Modifier, onClick: () -> Unit) {
    val palette = paletteFor(entry.source.name, entry.source.colorIndex)
    val line = palette.content.copy(alpha = 0.38f)
    val adjustment = entry.adjustment ?: return
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(palette.container.copy(alpha = 0.22f))
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    color = line,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                    style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
                )
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val muted = palette.content.copy(alpha = 0.6f)
        Column(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = entry.source.name,
                color = muted,
                fontSize = 8.sp,
                lineHeight = 10.sp,
                textAlign = TextAlign.Center,
                textDecoration = if (adjustment.cancelled) TextDecoration.LineThrough else null,
                maxLines = if (entry.source.span >= 2) 3 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (adjustment.cancelled) "本周停课" else "调到" + CourseAdjustmentText.target(entry.source, adjustment).replace(" ", "\n"),
                color = muted,
                fontSize = 8.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 3,
            )
        }
    }
}

package com.dshaness.coursetable.ui.assistant

import android.animation.ValueAnimator
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.assistant.ChatStep

internal enum class StepState { Running, Done, Failed, Stopped }

internal data class TimelineStep(val id: String, val name: String, val label: String, val title: String, val state: StepState)

/** 同一个工具调用的 tool_start / tool_end 合成一行；回答结束还没收到 tool_end 的算「未完成」。 */
internal fun List<ChatStep>.timeline(live: Boolean): List<TimelineStep> {
    val rows = LinkedHashMap<String, TimelineStep>()
    forEachIndexed { index, step ->
        val key = step.id.ifBlank { "${step.name}-$index" }
        val previous = rows[key]
        val state = when {
            step.type == "tool_end" && step.ok == false -> StepState.Failed
            step.type == "tool_end" -> StepState.Done
            previous != null -> previous.state
            else -> StepState.Running
        }
        rows[key] = TimelineStep(key, step.name.ifBlank { previous?.name.orEmpty() }, step.label.ifBlank { previous?.label.orEmpty() },
            step.title.ifBlank { previous?.title.orEmpty() }, state)
    }
    return rows.values.map { if (!live && it.state == StepState.Running) it.copy(state = StepState.Stopped) else it }
}

internal fun TimelineStep.caption(): String {
    val label = label.ifBlank { "查阅资料" }
    return when (state) {
        StepState.Running -> "正在$label"
        // 取消确认卡和真正出错，后端都记成 ok=false；统一说「没完成」，原因由回答正文交代。
        StepState.Failed -> "${label}没有完成"
        StepState.Stopped -> "$label（未完成）"
        StepState.Done -> label
    }
}

/** 「正在执行：查询课表…」这类进度去掉前缀和省略号，留给时间线头部显示。 */
internal fun cleanProgress(progress: String): String =
    progress.removePrefix("正在执行：").trimEnd('…', '.', ' ').ifBlank { "正在思考" }

@Composable
internal fun reduceMotion(): Boolean = remember { !ValueAnimator.areAnimatorsEnabled() }

/**
 * 每轮回答上方的「幕后过程」（参考 OpenUI ToolCallTimeline）：
 * 生成中是一行带微光的当前步骤；结束后收成「N 步 · 查询课表、…」，点开是一张虚线卡片。
 * 没完成的步骤只把图标标红：用户在确认卡上点「取消」也会记成没完成，不能一律当成出错。
 */
@Composable
internal fun AssistantTimeline(steps: List<ChatStep>, live: Boolean, progress: String, answering: Boolean) {
    val c = LocalAssistantColors.current
    val rows = remember(steps, live) { steps.timeline(live) }
    if (rows.isEmpty()) {
        if (live && !answering) WorkingLine(AssistantIcons.Sparkles, cleanProgress(progress), c.accent)
        return
    }
    val failed = rows.count { it.state == StepState.Failed }
    var expanded by rememberSaveable(rows.firstOrNull()?.id) { mutableStateOf(false) }
    val running = rows.lastOrNull { it.state == StepState.Running }
    Column(Modifier.fillMaxWidth().animateContentSize(tween(250))) {
        Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .padding(vertical = 6.dp).testTag("assistant-timeline-header"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (live && (running != null || !answering)) {
                val text = when {
                    running != null && progress.startsWith("等待你确认") -> "等你确认：${running.label.ifBlank { "操作" }}"
                    running != null -> running.caption()
                    else -> cleanProgress(progress)
                }
                WorkingContent(running?.let { AssistantIcons.tool(it.name) } ?: AssistantIcons.Sparkles, text,
                    if (running == null) c.accent else c.secondary, Modifier.weight(1f, fill = false))
            } else {
                Icon(if (failed > 0) AssistantIcons.StepFailed else AssistantIcons.StepDone, null, Modifier.size(16.dp),
                    tint = if (failed > 0) MaterialTheme.colorScheme.error else c.tertiary)
                val names = rows.map { it.label.ifBlank { "查阅资料" } }.distinct().joinToString("、")
                Text(when {
                    rows.size == 1 -> rows[0].caption()
                    failed > 0 -> "${rows.size} 步 · $failed 步没完成"
                    else -> "${rows.size} 步 · $names"
                },
                    color = c.secondary, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            val turn by animateFloatAsState(if (expanded) 90f else 0f, tween(200), label = "chevron")
            Icon(AssistantIcons.ChevronRight, if (expanded) "收起查询过程" else "展开查询过程",
                Modifier.size(15.dp).rotate(turn), tint = c.tertiary)
        }
        if (expanded) DashedCard(Modifier.padding(top = 6.dp)) {
            rows.forEachIndexed { index, row ->
                if (index > 0) DashedDivider()
                StepRow(row, live)
            }
        }
    }
}

@Composable
private fun StepRow(row: TimelineStep, live: Boolean) {
    val c = LocalAssistantColors.current
    val error = MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
        .semantics(mergeDescendants = true) { contentDescription = listOf(row.caption(), row.title).filter { it.isNotBlank() }.joinToString("，") },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            val pulse = if (row.state == StepState.Running && live) pulseAlpha() else null
            Icon(AssistantIcons.tool(row.name), null, Modifier.size(18.dp).graphicsLayer { alpha = pulse?.value ?: 1f },
                tint = if (row.state == StepState.Failed) error else c.secondary)
        }
        Column(Modifier.weight(1f)) {
            Text(row.caption(), fontSize = 14.sp, lineHeight = 20.sp, color = c.ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (row.title.isNotBlank() && row.title != row.label) Text(row.title, fontSize = 12.sp, lineHeight = 17.sp, color = c.tertiary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        when (row.state) {
            StepState.Done -> Icon(AssistantIcons.Check, null, Modifier.size(15.dp), tint = c.tertiary)
            StepState.Failed -> Icon(AssistantIcons.StepFailed, null, Modifier.size(16.dp), tint = error)
            else -> {}
        }
    }
}

@Composable
private fun WorkingLine(icon: ImageVector, text: String, tint: Color) {
    Row(Modifier.padding(vertical = 6.dp).testTag("assistant-working"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) { WorkingContent(icon, text, tint) }
}

@Composable
private fun RowScope.WorkingContent(icon: ImageVector, text: String, tint: Color, modifier: Modifier = Modifier) {
    val c = LocalAssistantColors.current
    val pulse = pulseAlpha()
    Icon(icon, null, Modifier.size(17.dp).graphicsLayer { alpha = pulse.value }, tint = tint)
    ShimmerText(text, c.secondary, c.ink, modifier)
}

/** 图标呼吸：.35 ↔ 1，1.6 秒一个来回；系统关了动画就保持不透明。返回 State，只在 graphicsLayer 里读，不会逐帧重组。 */
@Composable
private fun pulseAlpha(): State<Float> {
    if (reduceMotion()) return remember { mutableFloatStateOf(1f) }
    val transition = rememberInfiniteTransition(label = "pulse")
    return transition.animateFloat(.35f, 1f, infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "alpha")
}

/** 文字上扫过一道亮光（OpenUI text-shimmer）。只在绘制阶段读动画值，不会每帧重组。 */
@Composable
internal fun ShimmerText(text: String, base: Color, highlight: Color, modifier: Modifier = Modifier) {
    val still = reduceMotion()
    val transition = rememberInfiniteTransition(label = "shimmer")
    val sweep = transition.animateFloat(-.4f, 1.4f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "sweep")
    Text(text, color = base, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            if (!still) {
                val x = sweep.value * size.width
                val band = size.width * .35f + 24f
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, highlight, Color.Transparent), x - band, x + band),
                    blendMode = BlendMode.SrcAtop)
            }
        })
}

@Composable
private fun DashedCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalAssistantColors.current
    Column(modifier.fillMaxWidth().drawBehind {
        val stroke = 1.dp.toPx()
        drawRoundRect(c.borderStrong, topLeft = Offset(stroke / 2, stroke / 2),
            size = size.copy(width = size.width - stroke, height = size.height - stroke),
            cornerRadius = CornerRadius(14.dp.toPx()),
            style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
    }.padding(vertical = 2.dp), content = content)
}

@Composable
private fun DashedDivider(inset: Dp = 12.dp) {
    val c = LocalAssistantColors.current
    Box(Modifier.fillMaxWidth().padding(horizontal = inset).height(1.dp).drawBehind {
        drawLine(c.border, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
    })
}

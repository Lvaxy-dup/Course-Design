package com.dshaness.coursetable.ui.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.jw.*
import com.dshaness.coursetable.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

// 选课助手的界面零件。页面状态和网络都在 SelectionScreen.kt，这里只管画。

internal enum class Tone { Sage, Ochre, Danger, Clay, Neutral }

@Composable
internal fun toneColors(tone: Tone): Pair<Color, Color> {
    val dark = LocalIsDark.current
    val scheme = MaterialTheme.colorScheme
    fun c(v: Long) = Color(v.toInt())
    return when (tone) {
        Tone.Sage -> if (dark) c(DesignTokens.DARK_TONE_SAGE) to c(DesignTokens.DARK_TONE_SAGE_BG) else c(DesignTokens.TONE_SAGE) to c(DesignTokens.TONE_SAGE_BG)
        Tone.Ochre -> if (dark) c(DesignTokens.DARK_TONE_OCHRE) to c(DesignTokens.DARK_TONE_OCHRE_BG) else c(DesignTokens.TONE_OCHRE) to c(DesignTokens.TONE_OCHRE_BG)
        Tone.Danger -> if (dark) c(DesignTokens.DARK_TONE_DANGER) to c(DesignTokens.DARK_TONE_DANGER_BG) else c(DesignTokens.DANGER) to c(DesignTokens.TONE_DANGER_BG)
        Tone.Clay -> scheme.primary to scheme.primaryContainer
        Tone.Neutral -> scheme.onSurfaceVariant to scheme.surfaceVariant
    }
}

@Composable
internal fun Pill(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val (fg, bg) = toneColors(tone)
    Text(
        text, maxLines = 1, color = fg, style = MaterialTheme.typography.labelSmall,
        modifier = modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

internal fun seatTone(offer: JwSelectionOffer): Tone {
    val left = offer.remaining ?: return Tone.Neutral
    val limit = offer.limit ?: return Tone.Neutral
    return when {
        left == 0 -> Tone.Danger
        left <= 5 || left * 10 <= limit -> Tone.Ochre
        else -> Tone.Sage
    }
}

internal fun credits(values: List<String>): String {
    val sum = values.sumOf { it.trim().toDoubleOrNull() ?: 0.0 }
    return if (sum % 1.0 == 0.0) sum.toInt().toString() else ((sum * 10).toInt() / 10.0).toString()
}

/** 「11月20日 周五 12:00」 */
internal fun reminderLabel(epochMs: Long): String {
    val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    val week = "一二三四五六日"[t.dayOfWeek.value - 1]
    return "${t.monthValue}月${t.dayOfMonth}日 周$week %02d:%02d".format(t.hour, t.minute)
}

@Composable
internal fun SelectionCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(DesignTokens.RADIUS_LG.dp), color = contentCardFill(),
        border = BorderStroke(1.dp, contentCardStroke())) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

// ───────────────────────────────────────────── 状态卡

@Composable
internal fun StatusCard(
    workspace: JwSelectionContext?, available: Boolean, running: Boolean, round: Int,
    chosen: List<JwSelectionChosen>, pending: List<JwSelectionPlan>, busy: Boolean,
    reminderAt: Long?, onConnect: () -> Unit, onLogin: () -> Unit, onSetReminder: () -> Unit, onClearReminder: () -> Unit,
) {
    val (dot, kicker) = when {
        running -> toneColors(Tone.Ochre).first to "IN PROGRESS · 第 $round / ${JwSelectionPolicy.MAX_ROUNDS} 轮尝试中"
        available -> toneColors(Tone.Sage).first to "OPEN · 选课开放中"
        workspace != null -> toneColors(Tone.Neutral).first to "CLOSED · 暂未开放"
        else -> toneColors(Tone.Neutral).first to "BEFORE YOU BEGIN · 开始之前"
    }
    HeroCard {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Kicker(kicker, Modifier.padding(start = 8.dp))
            }
            Text(workspace?.termLabel ?: "登录一次，沿用教务身份", style = MaterialTheme.typography.titleLarge)
            if (available) {
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Stat("学校已选", chosen.size, credits(chosen.map { it.credits }), Modifier.weight(1f))
                    Box(Modifier.width(1.dp).height(40.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    Stat("清单待选", pending.size, credits(pending.map { it.credits }), Modifier.weight(1f).padding(start = 18.dp))
                }
            } else {
                Text(workspace?.message ?: "先登录教务，再读取学校当前的选课安排。只有学校开放时，才能查询和提交。",
                    style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onConnect, enabled = !busy) { Text(if (workspace == null) "读取选课安排" else "重新读取") }
                    TextButton(onClick = onLogin, enabled = !busy) { Text("教务登录") }
                }
            }
            ReminderRow(reminderAt, onSetReminder, onClearReminder)
            Text("本机直连教务 · 只在前台尝试 · 不自动退课", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun Stat(label: String, count: Int, credits: String, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = muted)
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$count", fontSize = 28.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
            Text(" 门 · $credits 学分", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}

@Composable
private fun ReminderRow(startAt: Long?, onSet: () -> Unit, onClear: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.RADIUS_SM.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .clickable(onClick = onSet).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Notifications, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(if (startAt == null) "选课开始提醒" else "${reminderLabel(startAt)} 开始",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(if (startAt == null) "照学校通知填开始时间，提前 ${JwSelectionPolicy.REMINDER_LEAD_MINUTES} 分钟提醒你"
                else "提前 ${JwSelectionPolicy.REMINDER_LEAD_MINUTES} 分钟提醒 · 只提醒，不会自动选课",
                style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (startAt != null) TextButton(onClick = onClear) { Text("取消") }
        else Text("设置", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp))
    }
}

/** 先选日期、再选时间；返回本地时区的时刻。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderPicker(onDismiss: () -> Unit, onPicked: (Long) -> Unit) {
    var dateUtc by remember { mutableStateOf<Long?>(null) }
    val todayUtc = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val picked = dateUtc
    if (picked == null) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = todayUtc,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= todayUtc
            },
        )
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextButton(onClick = { dateUtc = state.selectedDateMillis }, enabled = state.selectedDateMillis != null) { Text("下一步") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        ) {
            DatePicker(state, title = { Text("选课哪天开始", Modifier.padding(start = 24.dp, top = 16.dp)) }, showModeToggle = false)
        }
    } else {
        val state = rememberTimePickerState(initialHour = 12, initialMinute = 0, is24Hour = true)
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("几点开始") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeInput(state)
                    Text("照学校通知填，提前 ${JwSelectionPolicy.REMINDER_LEAD_MINUTES} 分钟提醒。", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val day = Instant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate()
                    onPicked(day.atTime(state.hour, state.minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
                }) { Text("设好了") }
            },
            dismissButton = { TextButton(onClick = { dateUtc = null }) { Text("上一步") } },
        )
    }
}

@Composable
internal fun BeforeOpenCard() {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SelectionCard {
        Text("学校开放选课后，这里会列出可选课程", style = MaterialTheme.typography.titleMedium)
        listOf(
            "读取安排" to "沿用教务登录，读取本轮可选的课程类别",
            "挑教学班" to "看老师、时间、余量；和已选课程冲突会标出来",
            "排好志愿" to "每门课最多 3 个班，第一志愿满了自动试下一个",
        ).forEachIndexed { i, (title, body) ->
            Row(verticalAlignment = Alignment.Top) {
                Text("0${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(34.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(body, style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
        }
    }
}

// ───────────────────────────────────────────── 找课

@Composable
internal fun CourseCard(
    course: JwSelectionCourse, expanded: Boolean, loaded: List<JwSelectionOffer>?, loading: Boolean,
    chosenAlready: Boolean, plan: JwSelectionPlan?, enabled: Boolean,
    clashesOf: (JwSelectionOffer) -> List<JwSelectionClash>,
    onToggle: () -> Unit, onAdd: (JwSelectionOffer) -> Unit, onRemove: (JwSelectionOffer) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(DesignTokens.RADIUS_LG.dp),
        color = contentCardFill(),
        border = BorderStroke(1.dp, contentCardStroke()),
    ) {
        Column(Modifier.padding(bottom = if (expanded) 16.dp else 0.dp)) {
            // 只有标题行能展开 / 收起，点教学班里的文字不会把卡片收回去
            Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(course.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val sections = if (course.sections > 0) "${course.sections} 个教学班" else null
                    Text(listOfNotNull("${course.credits.ifBlank { "—" }} 学分", sections, course.code).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = muted)
                }
                when {
                    chosenAlready -> Pill("已选", Tone.Sage)
                    plan != null -> Pill(if (plan.choices.size > 1) "${plan.choices.size} 个志愿" else "在清单", Tone.Clay)
                }
                Icon(
                    if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起教学班" else "展开教学班",
                    tint = muted, modifier = Modifier.padding(start = 8.dp).size(20.dp),
                )
            }
            if (expanded) Column(Modifier.padding(horizontal = 18.dp)) {
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    loaded == null -> Text("教学班还没读到，再点一下标题重试。", style = MaterialTheme.typography.bodySmall, color = muted)
                    else -> loaded.forEach { offer ->
                        OfferRow(
                            offer = offer, clashes = clashesOf(offer), chosenAlready = chosenAlready,
                            plan = plan, enabled = enabled, onAdd = { onAdd(offer) }, onRemove = { onRemove(offer) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfferRow(
    offer: JwSelectionOffer, clashes: List<JwSelectionClash>, chosenAlready: Boolean,
    plan: JwSelectionPlan?, enabled: Boolean, onAdd: () -> Unit, onRemove: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val tone = seatTone(offer)
    val (fg, bg) = toneColors(tone)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Hairline()
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(offer.teacher.ifBlank { "老师待定" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(offer.timeLabel.ifBlank { "上课时间待学校公布" }, style = MaterialTheme.typography.bodyMedium)
                if (offer.location.isNotBlank()) Text(offer.location, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(offer.remaining?.toString() ?: "—", fontSize = 26.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold,
                    color = if (tone == Tone.Neutral) muted else fg)
                Text(when (offer.remaining) { null -> "余量待定"; 0 -> "已满"; else -> "余量" },
                    style = MaterialTheme.typography.labelSmall, color = muted)
            }
        }
        clashes.forEach { clash ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Warning, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(15.dp))
                Text(clash.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 6.dp))
            }
        }
        // 余量条和操作按钮同一行：条在左、按钮在右，每个教学班省一行高度
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val limit = offer.limit
            val enrolled = offer.enrolled
            if (limit != null && enrolled != null) {
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(bg)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth((enrolled.toFloat() / limit).coerceIn(0f, 1f)).background(fg))
                }
                Text("$enrolled/$limit", style = MaterialTheme.typography.labelSmall, color = muted,
                    modifier = Modifier.padding(start = 8.dp, end = 12.dp))
            } else {
                Text("余量以学校为准", style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(1f))
            }
            val rank = plan?.rank(offer) ?: 0
            when {
                chosenAlready -> Text("已在学校选过这门课", style = MaterialTheme.typography.labelMedium, color = muted)
                rank > 0 -> TextButton(onClick = onRemove, enabled = enabled) { Text("第 $rank 志愿 · 移出") }
                plan == null -> FilledTonalButton(onClick = onAdd, enabled = enabled) { Text("加入清单") }
                plan.full -> Text("已排满 ${JwSelectionPolicy.MAX_CHOICES} 个志愿", style = MaterialTheme.typography.labelMedium, color = muted)
                else -> OutlinedButton(onClick = onAdd, enabled = enabled) { Text("设为第 ${plan.choices.size + 1} 志愿") }
            }
        }
    }
}

// ───────────────────────────────────────────── 清单

@Composable
internal fun PlanCard(
    plan: JwSelectionPlan, attempt: JwSelectionAttempt?, clashesOf: (JwSelectionOffer) -> List<JwSelectionClash>,
    enabled: Boolean, onSubmit: () -> Unit, onRemovePlan: () -> Unit,
    onPromote: (JwSelectionOffer) -> Unit, onRemoveChoice: (JwSelectionOffer) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val result = attempt?.result
    val (label, tone) = when {
        result == null -> "待提交" to Tone.Neutral
        result.confirmed -> "已选上" to Tone.Sage
        result.retryable -> "已满 · 等空位" to Tone.Ochre
        result.uncertain -> "待核实" to Tone.Ochre
        else -> "未成功" to Tone.Danger
    }
    val sage = toneColors(Tone.Sage).first
    SelectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(plan.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("${plan.credits.ifBlank { "—" }} 学分 · ${plan.choices.size} 个志愿", style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Pill(label, tone)
        }
        plan.choices.forEachIndexed { i, offer ->
            val picked = result?.confirmed == true && attempt.offer?.key == offer.key
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 1.dp).size(22.dp).clip(CircleShape)
                    .background(if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium,
                        color = if (i == 0) MaterialTheme.colorScheme.onPrimary else muted)
                }
                Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(offer.teacher.ifBlank { "老师待定" } + " · " + offer.timeLabel.ifBlank { "时间待定" }, style = MaterialTheme.typography.bodyMedium)
                    val meta = listOfNotNull(offer.location.ifBlank { null }, offer.remaining?.let { if (it == 0) "已满" else "余量 $it" })
                    if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted)
                    clashesOf(offer).forEach { Text("⚠ " + it.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    if (picked) Text("✓ 选上的是这个班", style = MaterialTheme.typography.bodySmall, color = sage)
                }
                if (enabled && plan.choices.size > 1) {
                    if (i > 0) IconButton(onClick = { onPromote(offer) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.KeyboardArrowUp, "提到第 $i 志愿", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { onRemoveChoice(offer) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, "去掉这个志愿", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        if (result != null) Text(
            if (result.confirmed) result.message + "。到「我的」刷新一下，课表就会更新。" else result.message,
            style = MaterialTheme.typography.bodySmall, color = if (result.confirmed) sage else muted,
        )
        else if (!plan.full) Text("在「找课」里还能给这门课再排 ${JwSelectionPolicy.MAX_CHOICES - plan.choices.size} 个备选班，满了按顺序试。",
            style = MaterialTheme.typography.labelSmall, color = muted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRemovePlan, enabled = enabled) { Text("移出清单") }
            if (result?.confirmed != true) FilledTonalButton(onClick = onSubmit, enabled = enabled && (result == null || result.retryable),
                modifier = Modifier.padding(start = 8.dp)) { Text("单独提交") }
        }
    }
}

@Composable
internal fun AttemptPanel(
    running: Boolean, round: Int, countdown: Int, status: String, pending: Int, enabled: Boolean,
    onStart: () -> Unit, onStop: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SelectionCard {
        if (running) {
            Kicker("IN PROGRESS · 第 $round / ${JwSelectionPolicy.MAX_ROUNDS} 轮")
            Text(if (countdown > 0) "下一轮 $countdown 秒后开始" else status.ifBlank { "正在提交…" }, style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { if (countdown > 0) 1f - countdown / JwSelectionPolicy.INTERVAL_SECONDS.toFloat() else 1f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("尝试期间屏幕保持常亮；切走、返回或锁屏都会停下。", style = MaterialTheme.typography.bodySmall, color = muted)
            Button(onClick = onStop, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("停止后续尝试") }
        } else {
            Kicker("AUTO TRY · 自动尝试")
            Text("名额满了也不怕：每 ${JwSelectionPolicy.INTERVAL_SECONDS} 秒按清单再试一轮，第一志愿满了就试下一个，最多 ${JwSelectionPolicy.MAX_ROUNDS} 轮。",
                style = MaterialTheme.typography.bodyMedium)
            Text("只有「名额已满」会继续等，其他异常立即停下；只在本页且 App 在前台时运行。",
                style = MaterialTheme.typography.bodySmall, color = muted)
            Button(onClick = onStart, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(if (pending > 0) "开始自动尝试 · $pending 门" else "清单里的课都已处理")
            }
        }
    }
}

// ───────────────────────────────────────────── 一周预览

@Composable
internal fun WeekPreview(blocks: List<JwSelectionBlock>, unplaced: List<String>) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SelectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Kicker("WEEK · 一周预览", Modifier.weight(1f))
            Legend(toneColors(Tone.Sage).second, null, "已选")
            Legend(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, "清单")
            Legend(Color.Transparent, toneColors(Tone.Danger).first, "冲突")
        }
        if (blocks.isEmpty()) Text("已选和清单里还没有能画出来的上课时间。", style = MaterialTheme.typography.bodySmall, color = muted)
        else WeekGrid(blocks)
        if (unplaced.isNotEmpty()) Text("时间待定、没画进来：" + unplaced.distinct().joinToString("、"),
            style = MaterialTheme.typography.bodySmall, color = muted)
        Text("各周叠在一起画；只画每门课的第一志愿。", style = MaterialTheme.typography.labelSmall, color = muted)
    }
}

@Composable
private fun Legend(fill: Color, stroke: Color?, label: String) {
    Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(3.dp)
        Box(Modifier.size(10.dp).clip(shape).background(fill).then(if (stroke != null) Modifier.border(1.dp, stroke, shape) else Modifier))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun WeekGrid(blocks: List<JwSelectionBlock>) {
    val days = if (blocks.any { it.slot.weekday > 5 }) 7 else 5
    val periods = blocks.maxOf { it.slot.end }.coerceIn(10, 14)
    val rowH = 14.dp
    val headerH = 18.dp
    val gutter = 18.dp
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val (sageFg, sageBg) = toneColors(Tone.Sage)
    val clay = MaterialTheme.colorScheme.primary
    val clayBg = MaterialTheme.colorScheme.primaryContainer
    val danger = toneColors(Tone.Danger).first
    val lane = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    BoxWithConstraints(Modifier.fillMaxWidth().height(headerH + rowH * periods)) {
        val colW = (maxWidth - gutter) / days
        for (d in 0 until days) {
            Text("一二三四五六日"[d].toString(), modifier = Modifier.offset(x = gutter + colW * d).width(colW).height(headerH),
                textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = muted)
            Box(Modifier.offset(x = gutter + colW * d + 1.dp, y = headerH).width(colW - 2.dp).height(rowH * periods)
                .clip(RoundedCornerShape(6.dp)).background(lane))
        }
        for (p in 1..periods step 2) {
            Text("$p", modifier = Modifier.offset(y = headerH + rowH * (p - 1)).width(gutter).height(rowH),
                fontSize = 9.sp, lineHeight = 10.sp, color = muted)
        }
        for (b in blocks) {
            val slot = b.slot
            if (slot.weekday > days || slot.start > periods) continue
            val end = minOf(slot.end, periods)
            val shape = RoundedCornerShape(5.dp)
            val stroke = when {
                b.clash -> BorderStroke(1.5.dp, danger)
                b.queued -> BorderStroke(1.dp, clay)
                else -> null
            }
            // 同一格里撞车的课并排画（已选在左），不然后画的会把先画的整个盖住
            val group = blocks.filter { o -> o.slot.weekday == slot.weekday && o.slot.start <= slot.end && slot.start <= o.slot.end }
                .sortedWith(compareBy({ it.queued }, { it.name }))
            val lanes = group.size.coerceAtMost(3)
            val lane = group.indexOf(b).coerceAtMost(lanes - 1)
            val laneW = (colW - 4.dp) / lanes
            Box(
                Modifier.offset(x = gutter + colW * (slot.weekday - 1) + 2.dp + laneW * lane, y = headerH + rowH * (slot.start - 1) + 1.dp)
                    .width(laneW - if (lanes > 1) 1.dp else 0.dp).height(rowH * (end - slot.start + 1) - 2.dp)
                    .clip(shape).background(if (b.queued) clayBg.copy(alpha = 0.6f) else sageBg)
                    .then(if (stroke != null) Modifier.border(stroke, shape) else Modifier)
                    .padding(horizontal = 3.dp, vertical = 2.dp),
            ) {
                Text(b.name, fontSize = 9.sp, lineHeight = 10.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = if (b.queued) clay else sageFg)
            }
        }
    }
}

// ───────────────────────────────────────────── 已选

@Composable
internal fun ChosenCard(item: JwSelectionChosen) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SelectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Pill("${item.credits.ifBlank { "—" }} 学分", Tone.Neutral)
        }
        Text(item.timeLabel.ifBlank { "上课时间待学校公布" }, style = MaterialTheme.typography.bodyMedium)
        val meta = listOf(item.teacher, item.location).filter(String::isNotBlank).joinToString(" · ")
        if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

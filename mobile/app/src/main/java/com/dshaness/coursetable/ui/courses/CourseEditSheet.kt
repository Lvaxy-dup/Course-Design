package com.dshaness.coursetable.ui.courses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseAdjustment
import com.dshaness.coursetable.data.CourseAdjustmentText
import com.dshaness.coursetable.data.CourseDisplay
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.parse.CourseParser
import com.dshaness.coursetable.ui.theme.paletteCount
import com.dshaness.coursetable.ui.theme.paletteFor

private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/** -1 = 跟随全局，0 = 这门课关闭，其余为单独提前分钟数。 */
private val COURSE_REMINDER_OPTIONS = listOf(
    -1 to "跟随设置",
    0 to "关闭",
    5 to "5",
    10 to "10",
    15 to "15",
    30 to "30",
    60 to "60",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseEditSheet(
    initial: Course,
    semester: Semester,
    onDismiss: () -> Unit,
    onSave: (Course, Boolean) -> Unit,
    onDelete: ((Course) -> Unit)? = null,
    /** 从课表某一周点进来时是第几周；null = 从课程列表进来，不显示「只改这一周」 */
    week: Int? = null,
    /** 这一周的调课 / 停课 */
    adjustment: CourseAdjustment? = null,
    onCancelWeek: (() -> Unit)? = null,
    onRestoreWeek: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(initial) { mutableStateOf(initial) }
    var weeksInput by remember(initial) {
        mutableStateOf(if (initial.weeks.isEmpty()) "" else initial.weeksText.ifBlank { Course.formatWeeks(initial.weeks) })
    }
    // 同一门课一周上多次时，课表里是多个 Course；默认只改当前这一节。
    var applyReminderToAll by remember(initial) { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // 弹层必须实心，否则底下的课表会透上来（深色下尤其糊）
        containerColor = com.dshaness.coursetable.ui.theme.overlayContainer(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = when {
                    onDelete == null -> "新增课程"
                    draft.name.isBlank() -> CourseDisplay.UNNAMED
                    else -> "编辑课程"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            // 只读摘要：课程名/教师/教室/周次缺失时也一定有内容，避免点开像空白页。
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = CourseDisplay.title(draft),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = CourseDisplay.whenLabel(draft) + " · " + CourseDisplay.weeks(draft),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "教师：" + CourseDisplay.value(draft.teacher) +
                            " · 教室：" + CourseDisplay.value(draft.location),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (week != null && onDelete != null) {
                WeekOnlyCard(initial, week, adjustment, onCancelWeek, onRestoreWeek)
                Text(
                    text = "下面改的是每周的课",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = draft.name,
                onValueChange = { draft = draft.copy(name = it) },
                label = { Text("课程名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = draft.teacher,
                    onValueChange = { draft = draft.copy(teacher = it) },
                    label = { Text("教师") },
                    placeholder = { Text("未填写") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = draft.location,
                    onValueChange = { draft = draft.copy(location = it) },
                    label = { Text("教室") },
                    placeholder = { Text("未填写") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            SectionLabel("星期")
            // 七个等宽小块，正好占满一行；用 FilterChip 的话第七个「日」会被挤到第二行
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                WEEKDAY_LABELS.forEachIndexed { index, label ->
                    val selected = draft.weekday == index + 1
                    Surface(
                        onClick = { draft = draft.copy(weekday = index + 1) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label.removePrefix("周"),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            SectionLabel("节次")
            PeriodPicker(
                semester = semester,
                startPeriod = draft.startPeriod,
                endPeriod = draft.endPeriod,
                onChange = { start, end -> draft = draft.copy(startPeriod = start, endPeriod = end) },
            )

            SectionLabel("周次")
            OutlinedTextField(
                value = weeksInput,
                onValueChange = { weeksInput = it },
                label = { Text("如 1-16周、1-16周(单)、1-3周,6-9周") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "留空表示每周都上",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionLabel("提醒")
            Text(
                text = if (draft.reminderMinutes < 0) {
                    "跟随设置里的全局提前时间"
                } else if (draft.reminderMinutes == 0) {
                    "这门课不提醒"
                } else {
                    "这门课提前 ${draft.reminderMinutes} 分钟"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                COURSE_REMINDER_OPTIONS.forEach { (minutes, label) ->
                    FilterChip(
                        selected = draft.reminderMinutes == minutes,
                        onClick = { draft = draft.copy(reminderMinutes = minutes) },
                        label = { Text(label) },
                    )
                }
            }
            if (draft.reminderMinutes != 0) {
                OutlinedTextField(
                    value = draft.reminderNote,
                    onValueChange = { draft = draft.copy(reminderNote = it.take(80)) },
                    label = { Text("提醒里加一句要带的东西") },
                    placeholder = { Text("如：带实验报告、计算器") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("同一门课程全部应用", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "周一、周二…所有同名课程的提醒设置一起改",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = applyReminderToAll,
                    onCheckedChange = { applyReminderToAll = it },
                )
            }

            SectionLabel("颜色")
            ColorPicker(
                selected = draft.colorIndex,
                courseName = draft.name,
                onSelect = { draft = draft.copy(colorIndex = it) },
            )

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onDelete != null) {
                    TextButton(onClick = { onDelete(draft) }) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
                Button(
                    onClick = {
                        val weeks = CourseParser.parseWeeks(weeksInput)
                        onSave(
                            draft.copy(
                                name = draft.name.trim(),
                                weeks = weeks,
                                weeksText = if (weeksInput.isBlank()) "" else weeksInput.trim(),
                                endPeriod = draft.endPeriod.coerceAtLeast(draft.startPeriod),
                            ),
                            applyReminderToAll,
                        )
                    },
                    enabled = draft.name.isNotBlank(),
                ) {
                    Text("保存")
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 「只改这一周」：调过课显示原时间和「恢复原时间」，停课显示「恢复上课」；
 * 照常上课时给「本周停课」并提示长按拖动可以调时间。
 */
@Composable
private fun WeekOnlyCard(
    source: Course,
    week: Int,
    adjustment: CourseAdjustment?,
    onCancelWeek: (() -> Unit)?,
    onRestoreWeek: (() -> Unit)?,
) {
    val changed = adjustment != null
    Surface(
        color = if (changed) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        contentColor = if (changed) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = when {
                    adjustment == null -> "第 $week 周"
                    adjustment.cancelled -> "第 $week 周停课"
                    else -> "第 $week 周临时调课"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = when {
                    adjustment == null -> "老师临时调课？在课表上长按这节课，拖到新位置就行，只改这一周。"
                    adjustment.cancelled -> CourseDisplay.whenLabel(source) + " 这周不上，也不提醒。只改这一周，自动同步不会覆盖。"
                    else -> "原来 " + CourseAdjustmentText.origin(source) + "，这周改到 " +
                        CourseAdjustmentText.target(source, adjustment) + "。只改这一周，自动同步不会覆盖。"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (adjustment != null && onRestoreWeek != null) {
                Button(onClick = onRestoreWeek) { Text(if (adjustment.cancelled) "恢复上课" else "恢复原时间") }
            } else if (adjustment == null && onCancelWeek != null) {
                OutlinedButton(onClick = onCancelWeek) { Text("第 $week 周停课") }
            }
        }
    }
}

@Composable
private fun PeriodPicker(
    semester: Semester,
    startPeriod: Int,
    endPeriod: Int,
    onChange: (Int, Int) -> Unit,
) {
    val max = semester.maxPeriod
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PeriodSpinner(
            label = "开始",
            value = startPeriod,
            range = 1..max,
            onChange = { onChange(it, endPeriod.coerceAtLeast(it)) },
            modifier = Modifier.weight(1f),
        )
        PeriodSpinner(
            label = "结束",
            value = endPeriod,
            range = startPeriod..max,
            onChange = { onChange(startPeriod, it) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PeriodSpinner(
    label: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            TextButton(onClick = { onChange((value - 1).coerceAtLeast(range.first)) }) { Text("−") }
            Text(
                text = "第 $value 节",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            TextButton(onClick = { onChange((value + 1).coerceAtMost(range.last)) }) { Text("+") }
        }
    }
}

@Composable
private fun ColorPicker(selected: Int, courseName: String, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // -1 = 自动
        val auto = paletteFor(courseName, -1)
        Surface(
            modifier = Modifier.size(34.dp).clip(CircleShape),
            color = if (selected == -1) MaterialTheme.colorScheme.primary else auto.container,
            onClick = { onSelect(-1) },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "自动",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected == -1) MaterialTheme.colorScheme.onPrimary else auto.content,
                )
            }
        }
        for (index in 0 until minOf(paletteCount, 6)) {
            val palette = paletteFor(courseName, index)
            Surface(
                modifier = Modifier.size(34.dp).clip(CircleShape),
                color = palette.container,
                border = if (selected == index) {
                    androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                } else {
                    null
                },
                onClick = { onSelect(index) },
            ) {}
        }
    }
}

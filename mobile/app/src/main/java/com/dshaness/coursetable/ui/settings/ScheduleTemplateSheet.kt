package com.dshaness.coursetable.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.ScheduleTemplate
import com.dshaness.coursetable.data.toLocalTimeOrNull

/**
 * 「快速生成作息时间」。
 *
 * 只问每节课多长、课间多长、上午/下午/晚上几点开始、各上几节，
 * 剩下的下课时间、大课间位置全部算出来，右边实时预览。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleTemplateSheet(
    initial: ScheduleTemplate,
    /** 现有课程用到的最大节次，用来提示「生成后会看不见哪几节」 */
    maxUsedPeriod: Int,
    onDismiss: () -> Unit,
    onApply: (ScheduleTemplate) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(initial) { mutableStateOf(initial) }
    var eveningEnabled by remember(initial) { mutableStateOf(initial.eveningCount > 0) }

    val problems = draft.problems()
    val warnings = draft.warnings()
    val sections = draft.buildSections()
    val hidden = (maxUsedPeriod - draft.totalPeriods).coerceAtLeast(0)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = com.dshaness.coursetable.ui.theme.overlayContainer(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                // 边缘到边缘显示时，弹窗底边在导航栏后面，不补这一块会把操作按钮压住
                .navigationBarsPadding()
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "快速生成作息时间",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "填几个参数就行，上下课时间自动算出来。原本一节一节设的时间会被覆盖。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ---------------------------------------------------------- 每节课
            SectionLabel("每节课")
            NumberStepper(
                title = "上课时长",
                value = draft.periodMinutes,
                suffix = " 分钟",
                step = 5,
                range = ScheduleTemplate.MIN_PERIOD_MINUTES..ScheduleTemplate.MAX_PERIOD_MINUTES,
                onChange = { draft = draft.copy(periodMinutes = it) },
            )
            NumberStepper(
                title = "课间休息",
                value = draft.shortBreakMinutes,
                suffix = " 分钟",
                step = 5,
                range = 0..ScheduleTemplate.MAX_BREAK_MINUTES,
                onChange = { draft = draft.copy(shortBreakMinutes = it) },
            )

            HorizontalDivider()

            // ---------------------------------------------------------- 大课间
            SectionLabel("大课间")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("设置大课间", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "上午 / 下午 / 晚上各自在本段第几节之后插入",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = draft.longBreakAfterPeriod > 0,
                    onCheckedChange = { on ->
                        draft = draft.copy(longBreakAfterPeriod = if (on) 2 else 0)
                    },
                )
            }
            if (draft.longBreakAfterPeriod > 0) {
                NumberStepper(
                    title = "放在第几节之后",
                    value = draft.longBreakAfterPeriod,
                    suffix = " 节后",
                    step = 1,
                    range = 1..ScheduleTemplate.MAX_SECTION_PERIODS,
                    onChange = { draft = draft.copy(longBreakAfterPeriod = it) },
                )
                NumberStepper(
                    title = "大课间时长",
                    value = draft.longBreakMinutes,
                    suffix = " 分钟",
                    step = 5,
                    range = 1..ScheduleTemplate.MAX_BREAK_MINUTES,
                    onChange = { draft = draft.copy(longBreakMinutes = it) },
                )
            }

            HorizontalDivider()

            // ------------------------------------------------------ 三段起始
            SectionLabel("上午")
            TimeField(
                label = "第一节课开始",
                value = draft.morningStart,
                onChange = { draft = draft.copy(morningStart = it) },
            )
            NumberStepper(
                title = "上午节数",
                value = draft.morningCount,
                suffix = " 节",
                step = 1,
                range = 1..ScheduleTemplate.MAX_SECTION_PERIODS,
                onChange = { draft = draft.copy(morningCount = it) },
            )

            SectionLabel("下午")
            TimeField(
                label = "第一节课开始",
                value = draft.afternoonStart,
                onChange = { draft = draft.copy(afternoonStart = it) },
            )
            NumberStepper(
                title = "下午节数",
                value = draft.afternoonCount,
                suffix = " 节",
                step = 1,
                range = 0..ScheduleTemplate.MAX_SECTION_PERIODS,
                onChange = { draft = draft.copy(afternoonCount = it) },
            )

            SectionLabel("晚上")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("有晚课", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "关掉就不显示晚间节次",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = eveningEnabled,
                    onCheckedChange = { on ->
                        eveningEnabled = on
                        draft = draft.copy(eveningCount = if (on) draft.eveningCount.coerceAtLeast(1) else 0)
                    },
                )
            }
            if (eveningEnabled) {
                TimeField(
                    label = "第一节课开始",
                    value = draft.eveningStart,
                    onChange = { draft = draft.copy(eveningStart = it) },
                )
                NumberStepper(
                    title = "晚上节数",
                    value = draft.eveningCount,
                    suffix = " 节",
                    step = 1,
                    range = 1..ScheduleTemplate.MAX_SECTION_PERIODS,
                    onChange = { draft = draft.copy(eveningCount = it) },
                )
            }

            HorizontalDivider()

            // ---------------------------------------------------------- 预览
            SectionLabel("生成结果（共 ${draft.totalPeriods} 节）")
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    sections.forEach { section ->
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        section.periods.forEach { period ->
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "第 ${period.period} 节",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.width(64.dp),
                                )
                                Text(
                                    text = "${period.start} - ${period.end}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }

            problems.forEach { message ->
                Text(
                    text = "· $message",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (problems.isEmpty()) {
                warnings.forEach { message ->
                    Text(
                        text = "· $message",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (hidden > 0) {
                    Text(
                        text = "· 现有课程里有课排在第 ${draft.totalPeriods + 1} 节之后，" +
                            "生成后这 $hidden 节会从课表上消失（课程本身还在，改回去就能再看到）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
                Button(
                    onClick = { onApply(draft.copy(eveningCount = if (eveningEnabled) draft.eveningCount else 0)) },
                    enabled = problems.isEmpty(),
                ) {
                    Text("生成并应用")
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun NumberStepper(
    title: String,
    value: Int,
    suffix: String,
    step: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        TextButton(
            onClick = { onChange((value - step).coerceIn(range.first, range.last)) },
            enabled = value > range.first,
        ) { Text("−") }
        Text(
            text = "$value$suffix",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        TextButton(
            onClick = { onChange((value + step).coerceIn(range.first, range.last)) },
            enabled = value < range.last,
        ) { Text("+") }
    }
}

@Composable
private fun TimeField(label: String, value: String, onChange: (String) -> Unit) {
    val valid = value.toLocalTimeOrNull() != null
    OutlinedTextField(
        value = value,
        onValueChange = { input -> onChange(input.filter { it.isDigit() || it == ':' }.take(5)) },
        label = { Text(label) },
        placeholder = { Text("08:00") },
        singleLine = true,
        isError = !valid,
        supportingText = if (!valid) {
            { Text("格式应该是 08:00") }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

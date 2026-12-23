package com.dshaness.coursetable.ui.settings

import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.AppSettings
import com.dshaness.coursetable.data.COURSE_SATURATION_MAX
import com.dshaness.coursetable.data.COURSE_SATURATION_MIN
import com.dshaness.coursetable.data.OnboardingCopy
import com.dshaness.coursetable.data.PeriodTime
import com.dshaness.coursetable.data.ScheduleTemplate
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.currentDate
import com.dshaness.coursetable.data.epochMillisLabel
import com.dshaness.coursetable.data.toIsoString
import com.dshaness.coursetable.reminder.ReminderScheduler
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import com.dshaness.coursetable.ui.theme.PageHeading
import com.dshaness.coursetable.ui.theme.PagePadding
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt

// 标签只写数字，单位放到标题里：五个选项才能在一行放下，
// 不然「20 分钟」会被挤到第二行单独待着


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    data: TimetableData,
    onUpdateSemester: ((Semester) -> Semester) -> Unit,
    onSetSemesterStartDate: (String) -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onClearCourses: () -> Unit,
    onPickBackground: (Uri) -> Unit,
    onClearBackground: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    /** null = 这个包没接更新服务。 */
    onCheckUpdates: (() -> Unit)? = null,
    /** 后台暂停「教务自动同步」时给用户的说明；null = 照常。 */
    jwSyncPaused: String? = null,
) {
    val context = LocalContext.current
    var showDatePicker by remember { mutableStateOf(false) }
    var editingPeriod by remember { mutableStateOf<PeriodTime?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showWidgetDiagnostics by remember { mutableStateOf(false) }
    var showTemplateSheet by remember { mutableStateOf(false) }
    var showPersonalization by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val semester = data.semester
    val settings = data.settings

    // 个性化是设置内部的二级页：系统返回先关它、回到设置主页，
    // 别被「我的」路由栈的返回或根部的退出拦截。
    BackHandler(enabled = active && showPersonalization) { showPersonalization = false }


    if (showPersonalization) {
        PersonalizationScreen(
            data = data,
            onUpdateSettings = onUpdateSettings,
            onPickBackground = onPickBackground,
            onClearBackground = onClearBackground,
            onBack = { showPersonalization = false },
            modifier = modifier,
        )
        return
    }


    Box(modifier = modifier) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(PagePadding, 16.dp, PagePadding, 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { PageHeading("设置", "学期、个性化、提醒与数据。", kicker = "SETTINGS") }

        item {
            SettingsGroup("学期") {
                SettingsTextFieldRow(
                    label = "学期名称",
                    value = semester.name,
                    placeholder = "2026 秋",
                    onCommit = { name -> onUpdateSemester { it.copy(name = name) } },
                )
                GroupDivider()
                SettingRow(
                    title = "开学第一周周一",
                    subtitle = semester.startMonday?.let { "${it.toIsoString()}（周${"一二三四五六日"[it.dayOfWeek.value - 1]}）" }
                        ?: "未设置，设置后才能定位到当前第几周",
                    horizontalPadding = 16.dp,
                    onClick = { showDatePicker = true },
                )
                GroupDivider()
                SettingRow(
                    title = "总周数",
                    subtitle = "${semester.totalWeeks} 周",
                    horizontalPadding = 16.dp,
                    trailing = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = {
                                onUpdateSemester { it.copy(totalWeeks = (it.totalWeeks - 1).coerceAtLeast(1)) }
                            }) { Text("−") }
                            // 数字放在加减中间：不再只依赖副标题，避免某些字体/主题下副标题被裁掉
                            Box(
                                modifier = Modifier.widthIn(min = 56.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${semester.totalWeeks} 周",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                            TextButton(onClick = {
                                onUpdateSemester { it.copy(totalWeeks = (it.totalWeeks + 1).coerceAtMost(30)) }
                            }) { Text("+") }
                        }
                    },
                )
                GroupDivider()
                SettingRow(
                    title = "显示周末",
                    subtitle = "关掉后课表只显示周一到周五",
                    horizontalPadding = 16.dp,
                    trailing = {
                        Switch(
                            checked = semester.showWeekend,
                            onCheckedChange = { show ->
                                onUpdateSemester { it.copy(showWeekend = show) }
                            },
                        )
                    },
                )
                GroupDivider()
                SettingRow(
                    title = "显示晚课",
                    subtitle = semester.firstEveningPeriod?.let { "关掉后课表只显示到第 ${it - 1} 节" }
                        ?: "当前作息里没有 18:00 之后开始的节次",
                    horizontalPadding = 16.dp,
                    trailing = {
                        Switch(
                            checked = semester.showEvening,
                            enabled = semester.firstEveningPeriod != null,
                            onCheckedChange = { show ->
                                onUpdateSemester { it.copy(showEvening = show) }
                            },
                        )
                    },
                )
            }
        }

        item {
            SettingsGroup("作息时间") {
                val first = semester.validPeriods.firstOrNull()
                val last = semester.validPeriods.lastOrNull()
                androidx.compose.material3.Surface(
                    onClick = { showTemplateSheet = true },
                    color = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.padding(horizontal = 7.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("快速生成作息时间", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (first != null && last != null) {
                                    "当前共 ${semester.validPeriods.size} 节（${first.start} - ${last.end}），点开按参数自动排"
                                } else {
                                    "只填开始时间和时长，上下课时间自动算"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                semester.validPeriods.forEach { period ->
                    GroupDivider()
                    SettingRow(
                        title = "第 ${period.period} 节",
                        subtitle = "${period.start} - ${period.end}",
                        horizontalPadding = 16.dp,
                        onClick = { editingPeriod = period },
                    )
                }
            }
        }

        item {
            SettingsGroup("提醒") {
                val exact = remember { ReminderScheduler(context).canScheduleExact() }
                if (!exact) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.padding(horizontal = 5.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "精确闹钟权限被关闭了",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = "提醒会退化成「大概这个时间」，可能晚几分钟",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        TextButton(onClick = { openExactAlarmSettings(context) }) { Text("去开启") }
                    }
                }
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("上课前提醒", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(
                            text = if (settings.reminderMinutes <= 0) "关闭" else "${settings.reminderMinutes} 分钟",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "拖动选择 0–120 分钟（5 分钟一档）；0 = 关闭",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = settings.reminderMinutes.toFloat(),
                        onValueChange = { value ->
                            val minutes = (value / 5f).roundToInt() * 5
                            onUpdateSettings { it.copy(reminderMinutes = minutes.coerceIn(0, 120)) }
                        },
                        valueRange = 0f..120f,
                    )
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("连续课程不提醒", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "上一门课刚下、下一门紧接着上时（如 6-7 后接 8-10），不提醒下一门",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.skipBackToBackReminders,
                            onCheckedChange = { on ->
                                onUpdateSettings { it.copy(skipBackToBackReminders = on) }
                            },
                        )
                    }
                }
            }
        }

        item {
            SettingsGroup("教务同步") {
                if (jwSyncPaused != null) {
                    // 后台暂停了自动登录教务：开关还在，只是暂时不跑，说清楚免得以为坏了
                    Text(
                        text = "自动同步暂停中：$jwSyncPaused",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                SettingRow(
                    title = "自动同步课表",
                    subtitle = "勾过「记住账号密码」并成功导入过一次后，打开 App 自动同步；超过 6 小时或跨天才跑一次",
                    horizontalPadding = 16.dp,
                    trailing = {
                        Switch(
                            checked = settings.jwAutoSync,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(jwAutoSync = on) } },
                        )
                    },
                )
                GroupDivider()
                SettingRow(
                    title = "上次自动同步",
                    subtitle = epochMillisLabel(settings.jwLastAutoSyncAt).ifBlank { "还没有自动同步过" },
                    horizontalPadding = 16.dp,
                )
                GroupDivider()
                SettingRow(
                    title = "成绩/考试更新通知",
                    subtitle = "每天早上 6:30 左右查一次，新出考试安排或成绩时发一条不响铃的通知；同样需要勾选「记住账号密码」",
                    horizontalPadding = 16.dp,
                    trailing = {
                        Switch(
                            checked = settings.jwAcademicNotify,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(jwAcademicNotify = on) } },
                        )
                    },
                )
                GroupDivider()
                SettingRow(
                    title = "失败不自动重试",
                    subtitle = "教务登录失败会锁账号，所以自动同步、成绩检查失败后都不会马上重试",
                    horizontalPadding = 16.dp,
                )
            }
        }

        item {
            SettingsGroup("个性化") {
                SettingRow(
                    title = "外观与个性化",
                    subtitle = "深浅色、问候语、课表背景、格子大小、课程色饱和度",
                    horizontalPadding = 16.dp,
                    onClick = { showPersonalization = true },
                )
            }
        }

        item {
            SettingsGroup("其他") {
                Column(modifier = Modifier.padding(8.dp)) {
                    TextButton(onClick = { showClearConfirm = true }) {
                        Text("清空全部课程", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { showWidgetDiagnostics = true }) {
                        Text("小组件诊断")
                    }
                    // 引导盖在整个 App 上，看完回到这里
                    TextButton(onClick = { onUpdateSettings { it.copy(onboardingDone = false) } }) {
                        Text(OnboardingCopy.REPLAY)
                    }
                }
            }
        }

        item {
            SettingsGroup("关于徐小助") {
                // 没接更新服务的包只显示版本号，不给一个点进去是空页面的入口
                val version = com.dshaness.coursetable.BuildConfig.VERSION_NAME
                if (onCheckUpdates != null) {
                    SettingRow(title = "检查更新与公告", subtitle = "当前版本 $version",
                        horizontalPadding = 16.dp, onClick = onCheckUpdates)
                } else {
                    SettingRow(title = "当前版本", subtitle = "徐小助 $version", horizontalPadding = 16.dp)
                }
            }
        }

        item {
            SettingsGroup("开发者团队") {
                SettingRow(
                    title = "1nbuhuiwan",
                    subtitle = "开发者",
                    horizontalPadding = 16.dp,
                )
                GroupDivider()
                SettingRow(
                    title = "Lvaxy",
                    subtitle = "开发者",
                    horizontalPadding = 16.dp,
                )
            }
        }
    }


    }

    if (showWidgetDiagnostics) {
        WidgetDiagnosticsDialog(onDismiss = { showWidgetDiagnostics = false })
    }

    if (showDatePicker) {
        val initial = semester.startMonday ?: currentDate()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = initial.atStartOfDayIn(TimeZone.currentSystemDefault())
                .toEpochMilliseconds(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            colors = androidx.compose.material3.DatePickerDefaults.colors(
                containerColor = com.dshaness.coursetable.ui.theme.overlayContainer(),
            ),
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        val date = Instant.fromEpochMilliseconds(millis)
                            .toLocalDateTime(TimeZone.UTC).date
                        onSetSemesterStartDate(date.toIsoString())
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = pickerState, title = null, headline = null, showModeToggle = false)
        }
    }

    editingPeriod?.let { period ->
        PeriodEditDialog(
            period = period,
            onDismiss = { editingPeriod = null },
            onSave = { updated ->
                onUpdateSemester { semesterValue ->
                    semesterValue.copy(
                        periods = semesterValue.periods.map { if (it.period == updated.period) updated else it },
                    )
                }
                editingPeriod = null
            },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = com.dshaness.coursetable.ui.theme.overlayContainer(),
            title = { Text("清空全部课程？") },
            text = { Text("这会删掉课表里的所有课程，且不能撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    onClearCourses()
                    showClearConfirm = false
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }

    if (showTemplateSheet) {
        val stored = settings.scheduleTemplate
        val initial = if (stored == ScheduleTemplate()) {
            ScheduleTemplate.guessFrom(semester.periods)
        } else {
            stored
        }
        ScheduleTemplateSheet(
            initial = initial,
            maxUsedPeriod = data.courses.maxOfOrNull { it.endPeriod } ?: 0,
            onDismiss = { showTemplateSheet = false },
            onApply = { template ->
                // 先记参数，再把生成出来的作息写进学期
                onUpdateSettings { it.copy(scheduleTemplate = template) }
                onUpdateSemester { it.copy(periods = template.buildPeriods()) }
                showTemplateSheet = false
            },
        )
    }
}

/**
 * 一个设置分组：小节标题 + **一张半透明卡片**（行与行之间用细分割线）。
 *
 * 这是 iOS 那边的形状（`SettingsSection` + `contentCard`），用户明确要求安卓也这样：
 * 每个设置块都要有自己的一块半透明底，而不是所有行摊在一张大卡上。
 */
@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionTitle(title)
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = contentCardFill()),
            // 浅色下靠这道边把卡片从近白主卡里划出来（深色下是玻璃白线）
            border = BorderStroke(1.dp, contentCardStroke()),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(content = content)
        }
    }
}

/**
 * 「标签 + 右侧输入」的一行——和 iOS 的 `SettingsTextField` 一致。
 *
 * 不用方框 `OutlinedTextField`：方框嵌在分组卡里显得很重，两端看起来差得远（用户提过）。
 */
@Composable
private fun SettingsTextFieldRow(
    label: String,
    value: String,
    placeholder: String,
    onCommit: (String) -> Unit,
) {
    var text by remember { mutableStateOf(value) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.weight(1f))
        BasicTextField(
            value = text,
            onValueChange = { input ->
                text = input
                onCommit(input)
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.widthIn(min = 100.dp),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (text.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }
                    inner()
                }
            },
        )
    }
}

/** 分组卡内部的行间分割线。 */
@Composable
private fun GroupDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** 「自动 / 手动 + 滑杆」这种设置项，行高和列宽共用。 */
@Composable
private fun SizeSetting(
    title: String,
    auto: Boolean,
    autoLabel: String,
    manualLabel: String,
    hint: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    defaultValue: Int,
    onAutoChange: (Boolean) -> Unit,
    onValueChange: (Float) -> Unit,
) {
    // 左右也要留白：以前这个组件直接铺在主卡上，靠外层 LazyColumn 的 contentPadding 给 16dp；
    // 放进分组 Card 之后就没有了，文字和开关都贴着卡片边（用户报过「太靠边」）
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = if (auto) autoLabel else manualLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = auto, onCheckedChange = onAutoChange)
        }
        if (!auto) {
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                valueRange = range,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { onValueChange(defaultValue.toFloat()) }) {
                Text("恢复推荐值（$defaultValue）")
            }
        } else {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 设置页统一用的小选择 chip。
 *
 * **显式**给描边和选中态：Material 默认在深色下用的描边色很弱（outlineVariant），
 * 在深卡片上几乎看不见边缘（用户报过「深色模式按钮边缘不清楚」）。
 * 未选中 → `outline` 描边；选中 → `primary` 描边 + `primaryContainer` 底。
 */
@Composable
private fun SettingChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outline,
            selectedBorderColor = MaterialTheme.colorScheme.primary,
        ),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Transparent,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

@Composable
private fun SettingRow(
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** 左右内边距。放在分组卡里时要给（否则文字贴着卡片边缘），直接铺在主卡片上的行传 0 即可。 */
    horizontalPadding: Dp = 0.dp,
) {
    val row: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            trailing?.invoke()
        }
    }
    if (onClick != null) {
        // 可点击行**不画自己的底**：整块内容已经在玻璃卡片上，行再铺一层 surface 就会
        // 变成一摞分离的方块（深色下尤其突兀）。点击反馈交给 ripple。
        androidx.compose.material3.Surface(
            onClick = onClick,
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            row()
        }
    } else {
        row()
    }
}

@Composable
private fun PeriodEditDialog(
    period: PeriodTime,
    onDismiss: () -> Unit,
    onSave: (PeriodTime) -> Unit,
) {
    var start by remember(period) { mutableStateOf(period.start) }
    var end by remember(period) { mutableStateOf(period.end) }
    val valid = TIME_REGEX.matches(start) && TIME_REGEX.matches(end)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = com.dshaness.coursetable.ui.theme.overlayContainer(),
        title = { Text("第 ${period.period} 节时间") },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = start,
                    onValueChange = { start = it },
                    label = { Text("上课") },
                    singleLine = true,
                    isError = !TIME_REGEX.matches(start),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = end,
                    onValueChange = { end = it },
                    label = { Text("下课") },
                    singleLine = true,
                    isError = !TIME_REGEX.matches(end),
                    modifier = Modifier.weight(1f),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(period.copy(start = start, end = end)) },
                enabled = valid,
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private val TIME_REGEX = Regex("""\d{1,2}:\d{2}""")

/**
 * 小组件诊断。
 *
 * 有些桌面（尤其是国产 ROM）不列出第三方小组件，但从外面看不出到底是
 * 「系统没注册上」还是「桌面把它藏了」。这个对话框直接问系统：
 * 系统里一共注册了多少个小组件、其中属于本应用的有几个。
 *
 * - 属于本应用 = 0 → 是打包/清单的问题
 * - 属于本应用 ≥ 1 但桌面里找不到 → 是桌面端的过滤，跟应用无关
 */
@Composable
private fun WidgetDiagnosticsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val report = remember { buildWidgetReport(context) }
    var pinMessage by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = com.dshaness.coursetable.ui.theme.overlayContainer(),
        title = { Text("小组件诊断") },
        text = {
            Column {
                Text(text = report, style = MaterialTheme.typography.bodySmall)
                pinMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Column {
                TextButton(onClick = {
                    pinMessage = requestPin(context, "com.dshaness.coursetable.widget.TodayWidgetReceiver")
                }) { Text("把「今日课程」加到桌面") }
                TextButton(onClick = {
                    pinMessage = requestPin(context, "com.dshaness.coursetable.widget.TomorrowWidgetReceiver")
                }) { Text("把「明日课程」加到桌面") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}

/**
 * 请求桌面直接把小部件放上去（AppWidgetManager.requestPinAppWidget，API 26+）。
 *
 * 这条路绕开了「添加小部件」面板——面板在部分国产 ROM 上不列第三方部件，
 * 但桌面基本都支持 pin 请求，会弹一个确认框让用户点「添加」。
 */
private fun requestPin(context: Context, receiverClass: String): String {
    val manager = AppWidgetManager.getInstance(context)
    val provider = ComponentName(context.packageName, receiverClass)
    val supported = runCatching { manager.isRequestPinAppWidgetSupported }.getOrElse { false }
    if (!supported) {
        return "这个桌面不支持直接添加，只能用「添加小部件」面板"
    }
    val ok = runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrElse { false }
    return if (ok) "已经向桌面发出请求，稍等会出现确认框" else "请求没发出去，试试用「添加小部件」面板"
}

/**
 * 屏幕刷新率诊断：让用户**不用 adb** 也能确认应用有没有跑在高刷上。
 * 国内 ROM 常对没主动声明的应用按 60Hz 走，MainActivity 里已主动请求最高刷新率。
 */
private fun refreshRateReport(context: Context): String {
    val display = context.display ?: return "屏幕刷新率：取不到 display"
    val rates = display.supportedModes.map { it.refreshRate }.distinct().sorted()
    val max = rates.lastOrNull() ?: display.refreshRate
    return "屏幕刷新率：当前 %.0fHz / 最高 %.0fHz（支持 %s）".format(
        display.mode.refreshRate,
        max,
        rates.joinToString("/") { "%.0f".format(it) },
    )
}

private fun buildWidgetReport(context: Context): String {
    val manager = AppWidgetManager.getInstance(context)
    val all = runCatching { manager.installedProviders }.getOrElse { emptyList() }
    val mine = all.filter { it.provider.packageName == context.packageName }
    val density = context.resources.displayMetrics.density

    return buildString {
        appendLine(refreshRateReport(context))
        appendLine()
        appendLine("本应用：${context.packageName}")
        appendLine()
        appendLine("系统共注册 ${all.size} 个小组件，")
        appendLine("来自 ${all.map { it.provider.packageName }.distinct().size} 个应用")
        appendLine()
        appendLine("属于本应用：${mine.size} 个")
        if (mine.isEmpty()) {
            appendLine()
            appendLine("→ 系统没认到本应用的小部件，问题在应用侧。")
        } else {
            mine.forEach { info ->
                // 注意：minWidth/minHeight 系统给的是像素，不是 dp
                val w = (info.minWidth / density).roundToInt()
                val h = (info.minHeight / density).roundToInt()
                val ids = runCatching {
                    manager.getAppWidgetIds(ComponentName(context, info.provider.className))
                }.getOrElse { IntArray(0) }
                appendLine("· ${info.provider.className.substringAfterLast('.')}")
                appendLine("  ${w}×${h} dp，桌面已放 ${ids.size} 个")
            }
            appendLine()
            appendLine("→ 系统认到了。桌面里找不到的话，是桌面的过滤。")
            appendLine()
            appendLine("其它应用（前 8 个）：")
            all.filterNot { it.provider.packageName == context.packageName }
                .groupBy { it.provider.packageName }
                .entries.take(8)
                .forEach { (pkg, list) -> appendLine("· $pkg → ${list.size} 个") }
        }
    }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
        data = android.net.Uri.parse("package:${context.packageName}")
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
    }
    runCatching { context.startActivity(intent) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonalizationScreen(
    data: TimetableData,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onPickBackground: (Uri) -> Unit,
    onClearBackground: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = data.settings
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(PagePadding, 16.dp, PagePadding, 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            TextButton(onClick = onBack) { Text("‹ 返回设置") }
        }
        item {
            Text(
                text = "个性化",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        item {
            SettingsGroup("外观") {
                SettingRow(
                    title = "动态取色",
                    subtitle = if (settings.backgroundImage.isNotBlank()) {
                        "从课表背景图里取主题色"
                    } else {
                        // 新版统一成固定的雾蓝主色，不再跟随手机壁纸；要有背景图才能从图里取色
                        "先设一张课表背景图才能从图里取色（否则用默认主色）"
                    },
                    horizontalPadding = 16.dp,
                    trailing = {
                        Switch(
                            checked = settings.dynamicColor,
                            enabled = settings.backgroundImage.isNotBlank(),
                            onCheckedChange = { on -> onUpdateSettings { it.copy(dynamicColor = on) } },
                        )
                    },
                )
                GroupDivider()
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("深浅色", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(null to "跟随系统", false to "浅色", true to "深色").forEach { (value, label) ->
                            SettingChip(
                                selected = settings.darkMode == value,
                                label = label,
                                onClick = { onUpdateSettings { it.copy(darkMode = value) } },
                            )
                        }
                    }
                }
            }
        }

        item {
            SettingsGroup("主界面") {
                SettingsTextFieldRow(
                    label = "顶栏问候语",
                    value = settings.greeting,
                    placeholder = "你好",
                    onCommit = { text -> onUpdateSettings { it.copy(greeting = text) } },
                )
            }
        }

        item {
            SettingsGroup("课表背景") {
                val picker = rememberLauncherForActivityResult(
                    ActivityResultContracts.PickVisualMedia(),
                ) { uri -> uri?.let(onPickBackground) }
                val hasBackground = settings.backgroundImage.isNotBlank()
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("背景图片", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = if (hasBackground) {
                                    "已设置，铺在课表下面；开了「动态取色」时主题色跟着这张图"
                                } else {
                                    "选一张图片铺在课表下面（设了之后主题色会从图里取）"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = {
                                picker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        ) { Text(if (hasBackground) "更换" else "选择") }
                        if (hasBackground) {
                            TextButton(onClick = onClearBackground) { Text("清除") }
                        }
                    }
                    if (hasBackground) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "模糊程度 ${settings.backgroundBlur}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Slider(
                            value = settings.backgroundBlur.toFloat(),
                            onValueChange = { v ->
                                onUpdateSettings { it.copy(backgroundBlur = v.roundToInt()) }
                            },
                            valueRange = 0f..40f,
                        )
                        Text(
                            text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                "往右拉更糊。0 是原图；照片花的时候建议 15 以上"
                            } else {
                                "模糊需要 Android 12 及以上，当前系统只做半透明压暗"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            SettingsGroup("课表格子") {
                SizeSetting(
                    title = "每格高度",
                    auto = settings.gridRowHeight == 0,
                    autoLabel = "自动撑满一屏",
                    manualLabel = "${settings.gridRowHeight} dp",
                    hint = if (settings.gridRowHeight == 0) {
                        "按当前显示的节数排满，关掉「显示晚课」时正好是上午第一节到下午最后一节"
                    } else {
                        "手动指定高度，超出一屏就上下滚动"
                    },
                    value = settings.gridRowHeight.toFloat(),
                    range = 44f..160f,
                    defaultValue = 72,
                    onAutoChange = { auto ->
                        onUpdateSettings { it.copy(gridRowHeight = if (auto) 0 else 72) }
                    },
                    onValueChange = { v ->
                        onUpdateSettings { it.copy(gridRowHeight = v.roundToInt()) }
                    },
                )
                GroupDivider()
                SizeSetting(
                    title = "每格宽度",
                    auto = settings.gridColumnWidth == 0,
                    autoLabel = "自动等分屏幕宽度",
                    manualLabel = "${settings.gridColumnWidth} dp",
                    hint = if (settings.gridColumnWidth == 0) {
                        "一周七天平分屏幕宽度"
                    } else {
                        "手动指定列宽，放不下时左右滑动"
                    },
                    value = settings.gridColumnWidth.toFloat(),
                    range = 40f..120f,
                    defaultValue = 56,
                    onAutoChange = { auto ->
                        onUpdateSettings { it.copy(gridColumnWidth = if (auto) 0 else 56) }
                    },
                    onValueChange = { v ->
                        onUpdateSettings { it.copy(gridColumnWidth = v.roundToInt()) }
                    },
                )
            }
        }

        item {
            SettingsGroup("课程颜色") {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "颜色饱和度",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Text(settings.courseSaturation.toString(), style = MaterialTheme.typography.bodyMedium)
                    }
                    Slider(
                        value = settings.courseSaturation.toFloat(),
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(courseSaturation = v.roundToInt()) }
                        },
                        valueRange = COURSE_SATURATION_MIN.toFloat()..COURSE_SATURATION_MAX.toFloat(),
                        steps = (COURSE_SATURATION_MAX - COURSE_SATURATION_MIN) / 2 - 1,
                    )
                    Text(
                        text = "0 = 设计稿原色，越大色块越鲜艳（两端共用同一张配色表）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

package com.dshaness.coursetable.ui.profile

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.JwImportActivity
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.WeekOnlyCourse
import com.dshaness.coursetable.jw.*
import com.dshaness.coursetable.ui.theme.overlayContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 组织与朋友共用同一个原生导入入口；二维码仍可作为个人选课的离线补充。
 * 按班级保存成功后不在本页堆结果卡，交给 [onSaved] 离开本页并提示（[ScanOutcome.notice]）。
 */
@Composable
internal fun MemberImportBody(
    onDone: () -> Unit,
    saveLabel: String = "保存班级课表",
    onSaved: (ScanOutcome) -> Unit = { onDone() },
    onImported: (OrgMember) -> ScanOutcome,
) {
    var scan by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !scan, onClick = { scan = false }, label = { Text("按班级导入") })
            FilterChip(selected = scan, onClick = { scan = true }, label = { Text("扫描个人二维码") })
        }
        Box(Modifier.weight(1f)) {
            if (scan) MemberScanBody(onDone = onDone, onScanned = onImported)
            else ClassTimetableImportBody(saveLabel, onSaved, onImported)
        }
    }
}

/**
 * 智能单页「按班级导入」：筛选条件选完自动联动加载专业和班级（不再手动点「读取专业 / 查找班级」），
 * 班级列表点一下从底部弹出确认卡（预览 + 备注 + 保存）；选过一次会记住筛选，下次打开自动带出。
 * 以前预览、备注、结果都接在长列表最下面，点了班级、点了保存都在屏幕外，看着像没反应。
 */
@Composable
private fun ClassTimetableImportBody(
    saveLabel: String,
    onSaved: (ScanOutcome) -> Unit,
    onImported: (OrgMember) -> ScanOutcome,
) {
    val context = LocalContext.current
    val container = (context.applicationContext as ScheduleApp).container
    val client = container.jwClient
    val base = container.store.current.settings.jwBaseUrl
    val scope = rememberCoroutineScope()
    val currentOnImported = rememberUpdatedState(onImported)

    // 网络、缓存、联动顺序、错误和保存都在这个深模块里；这里只负责渲染和把事件转进去。
    val flow = remember(container, base) {
        ClassImportFlow(
            gateway = object : ClassImportGateway {
                override suspend fun options() = client.classOptions(base, container.jwRunner.credentials())
                override suspend fun majors(query: JwClassQuery) =
                    client.classMajors(base, query, container.jwRunner.credentials())
                override suspend fun classes(query: JwClassQuery) =
                    client.classNames(base, query, container.jwRunner.credentials())
                override suspend fun schedule(query: JwClassQuery, classId: String) =
                    client.classSchedule(base, query, classId, container.jwRunner.credentials())
            },
            sink = ClassImportSink { member -> currentOnImported.value(member).asClassImportOutcome() },
            semester = { container.store.current.semester },
            rememberedQuery = { JwClassQuery.decode(container.store.current.settings.jwLastClassQuery) },
            persistQuery = { container.store.setLastClassQuery(it.encoded()) },
            onLoginRequired = { container.jwCache.setSessionExpired(it.message.orEmpty()) },
            scope = scope,
        )
    }
    val state by flow.state.collectAsState()

    fun openLogin() {
        context.startActivity(
            Intent(context, JwImportActivity::class.java)
                .putExtra(JwImportActivity.EXTRA_BASE_URL, base),
        )
    }

    LaunchedEffect(flow) { flow.load() }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("从教务查询班级课表", style = MaterialTheme.typography.headlineSmall)
        Text(
            "用你自己的教务登录会话查询，无需对方扫码。保存的是班级安排，可能不含个人选修、重修或分组差异。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.message.isNotBlank()) {
            Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        if (state.options == null || state.message.isNotBlank()) {
            Button(onClick = flow::load, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text("重新读取查询条件")
            }
            OutlinedButton(onClick = ::openLogin, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text("登录教务账号")
            }
        }

        state.options?.let { filters ->
            if (state.filtersExpanded) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ClassChoice("学年", filters.years.ifEmpty { listOf(JwClassOption(state.year.toString(), state.year.toString() + "-" + (state.year + 1))) }, state.year.toString(), !state.busy) {
                            flow.setYear(it.toInt())
                        }
                        ClassChoice("学期", listOf(JwClassOption("1", "第1学期"), JwClassOption("2", "第2学期")), state.term.toString(), !state.busy) {
                            flow.setTerm(it.toInt())
                        }
                        ClassChoice("院系", filters.departments, state.department, !state.busy) { flow.setDepartment(it) }
                        ClassChoice("入学年级", filters.grades, state.grade, !state.busy) { flow.setGrade(it) }
                        if (filters.campuses.isNotEmpty()) {
                            ClassChoice("校区", listOf(JwClassOption("", "全部校区")) + filters.campuses, state.campus, !state.busy) { flow.setCampus(it) }
                        }
                        if (state.majors.isNotEmpty()) {
                            ClassChoice("专业", state.majors, state.major, !state.busy) { flow.setMajor(it) }
                        }
                        if (state.classes.isNotEmpty()) {
                            TextButton(onClick = flow::toggleFilters, enabled = !state.busy, modifier = Modifier.align(Alignment.End)) {
                                Text("收起筛选")
                            }
                        }
                    }
                }
            } else {
                FilterSummaryBar(
                    summary = filterSummary(filters, state.year, state.term, state.department, state.grade, state.major, state.campus, state.majors),
                    enabled = !state.busy,
                    onExpand = flow::toggleFilters,
                )
            }

            if (state.classes.isNotEmpty()) {
                OutlinedTextField(
                    state.search, flow::setSearch,
                    label = { Text("搜索班级名称") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
                )
                val matches = state.classes.filter { it.label.contains(state.search.trim(), true) }
                if (matches.isEmpty()) {
                    Text("没有匹配的班级", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column {
                            matches.forEachIndexed { index, item ->
                                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                ClassRow(item.label, state.selected?.id == item.id, !state.busy) { flow.selectClass(item) }
                            }
                        }
                    }
                }
            }
        }
    }

    val chosen = state.selected
    if (state.sheetOpen && chosen != null) {
        ClassConfirmSheet(
            label = chosen.label, schedule = state.preview, loading = state.busy,
            error = state.previewError, needsLogin = state.previewNeedsLogin,
            name = state.name, onName = flow::setName,
            saveError = state.saveError, saveLabel = saveLabel,
            onRetry = flow::retryPreview, onLogin = ::openLogin,
            onSave = {
                val outcome = flow.save()
                if (outcome?.success == true) onSaved(outcome.asScanOutcome())
            },
            onDismiss = flow::dismissSheet,
        )
    }
}

private fun ScanOutcome.asClassImportOutcome() = ClassImportOutcome(success, title, message, notice)
private fun ClassImportOutcome.asScanOutcome() = ScanOutcome(success, title, message, notice)

/**
 * 点班级后从底部弹出的确认卡：先给门数 / 周数这几个一眼能看懂的，课程列表默认收起；
 * 备注和保存按钮跟着卡片贴在键盘上方，不用再往下找。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClassConfirmSheet(
    label: String,
    schedule: JwClassSchedule?,
    loading: Boolean,
    error: String,
    needsLogin: Boolean,
    name: String,
    onName: (String) -> Unit,
    saveError: String,
    saveLabel: String,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = LocalFocusManager.current
    var showCourses by remember(schedule) { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // 弹层必须实心，否则底下的班级列表会透上来
        containerColor = overlayContainer(),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(schedule?.className ?: label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            when {
                schedule != null -> Text(
                    schedule.term.label + " · " + schedule.courses.size + " 门课" +
                        (if (schedule.timeUnconfirmed.isEmpty()) "" else " · " + schedule.timeUnconfirmed.size + " 项待确认") +
                        " · 共 " + schedule.totalWeeks + " 周",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error.isNotBlank() -> {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRetry, enabled = !loading) { Text("重试") }
                        if (needsLogin) OutlinedButton(onClick = onLogin) { Text("登录教务账号") }
                    }
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("正在读取班级课表…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (schedule != null && schedule.courses.isEmpty() && schedule.timeUnconfirmed.isEmpty()) {
                Text("本学期暂无课程，未保存空课表", style = MaterialTheme.typography.bodySmall)
            } else if (schedule != null) {
                Surface(
                    // 正在输入时点开课程：先收键盘，不然列表把输入框顶出屏幕、键盘还挡着下半截。
                    onClick = { focus.clearFocus(); showCourses = !showCourses },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (showCourses) "收起课程" else "查看全部课程", style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                            )
                            Icon(
                                if (showCourses) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (showCourses) ClassCourseList(schedule)
                    }
                }
                OutlinedTextField(
                    name, onName,
                    label = { Text("姓名或备注（选填）") },
                    placeholder = { Text("不填就用班级名") },
                    singleLine = true, enabled = !loading,
                    // 键盘上的「完成」直接保存，填完名字不用再收键盘找按钮。
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); onSave() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "同班同名的班级课表会更新，个人扫码课表另行保留。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (saveError.isNotBlank()) Text(saveError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = { focus.clearFocus(); onSave() },
                    enabled = !loading, modifier = Modifier.fillMaxWidth(),
                ) { Text(saveLabel) }
            }
        }
    }
}

/** 收起后的一行筛选摘要：学年 第n学期 · 院系 · 年级 · 专业（校区非默认才带）。 */
private fun filterSummary(
    filters: JwClassOptions, year: Int, term: Int, department: String, grade: String, major: String, campus: String, majors: List<JwClassOption>,
): String {
    fun labelOf(list: List<JwClassOption>, id: String) = list.firstOrNull { it.id == id }?.label ?: id
    val yearLabel = filters.years.firstOrNull { it.id == year.toString() }?.label ?: year.toString()
    return buildList {
        add("$yearLabel 第${term}学期")
        add(labelOf(filters.departments, department))
        add(labelOf(filters.grades, grade))
        if (majors.isNotEmpty()) add(labelOf(majors, major))
        if (campus.isNotBlank()) add(labelOf(filters.campuses, campus))
    }.joinToString(" · ")
}

@Composable
private fun FilterSummaryBar(summary: String, enabled: Boolean, onExpand: () -> Unit) {
    Surface(
        onClick = onExpand, enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("筛选条件", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(summary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("修改", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ClassRow(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (selected) Icon(Icons.Outlined.Check, contentDescription = "已选", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    }
}

/** 确认卡展开后的课程列表，开学日期和「仅作班级参考」的说明放在最前面。 */
@Composable
private fun ClassCourseList(schedule: JwClassSchedule) {
    Text(
        "开学 ${schedule.startDate}（第一周周一）· 作息沿用本机设置，此课表仅作班级参考，不保证个人空闲。",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    schedule.courses.forEach { course ->
        Row(verticalAlignment = Alignment.Top) {
            Text(
                "周${course.weekday}", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(34.dp).padding(top = 2.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(course.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(course.periodText, course.weeksLabel, course.location.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (schedule.timeUnconfirmed.isNotEmpty()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Text(
            "时间待确认 · " + schedule.timeUnconfirmed.size + " 项",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "这些安排只有周次，没有固定星期/节次，已保留内容和周次，不会编成每周固定课。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        schedule.timeUnconfirmed.forEach { item -> UnconfirmedCourseRow(item) }
    }
}

@Composable
private fun UnconfirmedCourseRow(item: WeekOnlyCourse) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            "待定", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.width(34.dp).padding(top = 2.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    item.weeksLabel,
                    item.teacher.takeIf { it.isNotBlank() },
                    item.location.takeIf { it.isNotBlank() },
                    item.note.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ClassChoice(label: String, choices: List<JwClassOption>, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(label + " · " + (choices.firstOrNull { it.id == value }?.label ?: "请选择"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded && enabled, { expanded = false }, containerColor = overlayContainer()) {
            choices.forEach { option -> DropdownMenuItem(text = { Text(option.label) }, onClick = { expanded = false; onChange(option.id) }) }
        }
    }
}

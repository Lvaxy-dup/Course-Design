package com.dshaness.coursetable.ui.tools

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dshaness.coursetable.JwImportActivity
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.jw.*
import com.dshaness.coursetable.reminder.SelectionReminder
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.*

/**
 * 选课助手。三栏：找课（类别 → 课程 → 教学班，带余量和时间冲突）/ 清单（每门课 1–3 个志愿、一周预览、
 * 提交与限次自动尝试）/ 已选（学校已选列表，只读）。状态卡里可以设「选课开始提醒」（只发通知）。
 *
 * 状态与流程在 [SelectionModel]（ViewModel，页面重建不丢、只在内存），零件在 SelectionParts.kt。
 * 冲突只和「学校已选」+「清单里其他课的第一志愿」比；学校时间文字认不出的不判断，不会误报「不冲突」。
 */
@Composable
internal fun SelectionScreen(
    active: Boolean,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val android = LocalContext.current
    val model: SelectionModel = viewModel()
    val haptics = LocalHapticFeedback.current
    val currentMessage by rememberUpdatedState(onShowMessage)
    SideEffect {
        model.onMessage = { currentMessage(it) }
        model.onConfirmed = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
    var reminderAt by remember { mutableStateOf(SelectionReminder.startAt(android)) }
    var pickingReminder by remember { mutableStateOf(false) }
    // 页面因为切深色 / 调字体 / 旋转而重建时不算「离开」，尝试继续；真正离开、切后台、锁屏才停
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && android.findActivity()?.isChangingConfigurations != true) model.halt()
            // 提醒响过会自己清掉；回到前台时重读一次，别显示已经过去的时间
            if (event == Lifecycle.Event.ON_RESUME) reminderAt = SelectionReminder.startAt(android)
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            if (android.findActivity()?.isChangingConfigurations != true) model.halt()
            owner.lifecycle.removeObserver(observer)
        }
    }
    LaunchedEffect(active) { if (!active) model.halt() }
    // 自动尝试期间保持亮屏：锁屏会让尝试停下（只在前台运行是有意的限制）。
    val view = LocalView.current
    DisposableEffect(model.running) {
        view.keepScreenOn = model.running
        onDispose { view.keepScreenOn = false }
    }

    val available = model.available
    val busy = model.busy
    val running = model.running
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    LazyColumn(
        modifier = modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(20.dp, 14.dp, 20.dp, 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { model.halt(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回小工具") }
                Spacer(Modifier.weight(1f))
                if (model.workspace != null) IconButton(onClick = model::connect, enabled = !busy && !running) {
                    Icon(Icons.Outlined.Refresh, "重新读取选课条件")
                }
            }
            Kicker("COURSE PLANNER · 选课助手")
            Text("选好课，再出发。", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 6.dp))
        }
        item {
            StatusCard(
                workspace = model.workspace, available = available, running = running, round = model.round,
                chosen = model.chosen, pending = JwSelectionPlanner.pending(model.chosen, model.plans), busy = busy,
                reminderAt = reminderAt,
                onConnect = model::connect,
                onLogin = {
                    val app = (android.applicationContext as ScheduleApp).container
                    android.startActivity(Intent(android, JwImportActivity::class.java)
                        .putExtra(JwImportActivity.EXTRA_BASE_URL, app.store.current.settings.jwBaseUrl))
                },
                onSetReminder = { pickingReminder = true },
                onClearReminder = {
                    SelectionReminder.clear(android); reminderAt = null
                    onShowMessage("已取消选课开始提醒")
                },
            )
        }
        if (available) item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("找课", "清单 · ${model.plans.size}", "已选 · ${model.chosen.size}").forEachIndexed { i, label ->
                    SegmentedButton(
                        selected = model.tab == i, onClick = { model.tab = i },
                        shape = SegmentedButtonDefaults.itemShape(i, 3), icon = {},
                    ) { Text(label, maxLines = 1) }
                }
            }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (model.message.isNotBlank()) item {
            Text(model.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        when {
            !available -> item { BeforeOpenCard() }
            model.tab == 0 -> {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(model.workspace!!.categories, key = { it.key }) { c ->
                            FilterChip(model.category?.key == c.key, { model.readCategory(c) }, enabled = !busy && !running, label = { Text(c.name) })
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        model.search, { model.search = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("搜索课程名称或课号") },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        shape = RoundedCornerShape(DesignTokens.RADIUS_MD.dp),
                    )
                }
                val key = model.search.trim()
                val shown = model.courses.filter { key.isEmpty() || it.name.contains(key, true) || it.code.contains(key, true) }
                item { SectionLabel("${model.category?.name ?: "课程"} · ${shown.size} 门") }
                items(shown, key = { "course-" + it.id }) { course ->
                    CourseCard(
                        course = course,
                        expanded = model.expanded == course.id,
                        loaded = model.offers[course.id],
                        loading = busy && model.expanded == course.id && model.offers[course.id] == null,
                        chosenAlready = model.chosen.any { it.courseId == course.id },
                        plan = model.planOf(course.id),
                        enabled = !busy && !running,
                        clashesOf = model::clashesOf,
                        onToggle = { model.toggle(course) },
                        onAdd = model::addChoice,
                        onRemove = model::removeChoice,
                    )
                }
            }
            model.tab == 1 -> {
                if (model.plans.isNotEmpty() || model.chosen.isNotEmpty()) item {
                    WeekPreview(JwSelectionPlanner.week(model.chosen, model.plans), JwSelectionPlanner.unplaced(model.chosen, model.plans))
                }
                if (model.plans.isEmpty()) item {
                    Text("清单还是空的。去「找课」展开课程，挑一个教学班加进来；同一门课还能再排两个备选。",
                        style = MaterialTheme.typography.bodyMedium, color = muted)
                }
                items(model.plans.toList(), key = { "plan-" + it.key }) { plan ->
                    PlanCard(
                        plan = plan, attempt = model.results[plan.courseId], clashesOf = model::clashesOf,
                        enabled = !busy && !running,
                        onSubmit = { model.automatic = false; model.confirm = listOf(plan) },
                        onRemovePlan = { model.replacePlan(plan.courseId, null) },
                        onPromote = model::promote,
                        onRemoveChoice = model::removeChoice,
                    )
                }
                if (model.plans.isNotEmpty()) item {
                    val pending = model.pending
                    AttemptPanel(
                        running = running, round = model.round, countdown = model.countdown, status = model.status,
                        pending = pending.size, enabled = !busy && pending.isNotEmpty(),
                        onStart = { model.automatic = true; model.confirm = pending },
                        onStop = model::halt,
                    )
                }
                if (model.logs.isNotEmpty()) item {
                    SectionLabel("ACTIVITY · 本次记录")
                    model.logs.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(vertical = 4.dp)) }
                }
            }
            else -> {
                if (model.chosenNote.isNotBlank()) item { Text(model.chosenNote, style = MaterialTheme.typography.bodySmall, color = muted) }
                if (model.chosen.isEmpty() && model.chosenNote.isBlank()) item {
                    Text("学校的已选列表是空的。", style = MaterialTheme.typography.bodyMedium, color = muted)
                }
                items(model.chosen, key = { "chosen-" + it.courseId + it.offerId }) { ChosenCard(it) }
                item {
                    Text("这里只读学校的已选列表。退课请到学校选课页面操作，徐小助不会自动退课。",
                        style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
    model.confirm?.let { targets ->
        val automatic = model.automatic
        val clashing = targets.count { p -> model.clashesOf(p.first).isNotEmpty() }
        AlertDialog(onDismissRequest = { model.confirm = null }, title = { Text(if (automatic) "确认自动选课" else "确认选课") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    targets.forEach { p ->
                        Text(p.name + p.choices.mapIndexed { i, o -> "\n${i + 1}. " + o.summary }.joinToString(""),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    if (clashing > 0) Text("其中 $clashing 门的第一志愿和已选或清单里的课时间冲突。", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    Text(if (automatic) "将按清单顺序提交：每门课从第一志愿往下试，满了才试下一个；每轮间隔 ${JwSelectionPolicy.INTERVAL_SECONDS} 秒，最多 ${JwSelectionPolicy.MAX_ROUNDS} 轮。已有课程不会自动退选。"
                        else "将按志愿顺序向学校提交这门课（满了才试下一个）。已有课程不会自动退选。", style = MaterialTheme.typography.bodySmall)
                }
            }, confirmButton = { TextButton(onClick = { model.confirm = null; model.execute(targets, automatic, active) }) { Text("确认并开始") } },
            dismissButton = { TextButton(onClick = { model.confirm = null }) { Text("再看看") } })
    }
    if (pickingReminder) ReminderPicker(
        onDismiss = { pickingReminder = false },
        onPicked = { at ->
            pickingReminder = false
            if (at <= System.currentTimeMillis()) onShowMessage("这个时间已经过了，换一个吧")
            else {
                SelectionReminder.set(android, at); reminderAt = at
                onShowMessage(if (SelectionReminder.notificationsAllowed(android)) "好的，${reminderLabel(at)} 开始前 ${JwSelectionPolicy.REMINDER_LEAD_MINUTES} 分钟提醒你"
                    else "已设好，但通知权限没开，可能收不到提醒")
            }
        },
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

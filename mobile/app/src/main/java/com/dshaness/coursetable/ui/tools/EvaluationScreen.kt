package com.dshaness.coursetable.ui.tools

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dshaness.coursetable.JwImportActivity
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.jw.JwEvaluationCourse
import com.dshaness.coursetable.jw.JwEvaluationForm
import com.dshaness.coursetable.jw.JwEvaluationQuestion
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.DesignTokens
import com.dshaness.coursetable.ui.theme.Hairline
import com.dshaness.coursetable.ui.theme.HeroCard
import com.dshaness.coursetable.ui.theme.Kicker
import com.dshaness.coursetable.ui.theme.SectionLabel
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import com.dshaness.coursetable.ui.theme.overlayContainer

/**
 * 小工具 → 教学评价（2026-11-27 改版）。
 *
 * 一学期一次、要评七八位老师：总览卡一眼看到「提交了几位 / 还差几位」，列表把没评完的放前面；
 * 问卷每题一排分段按钮（优秀 良好 中等 及格 不及格），一屏能看五六题，不用一竖排单选划好几屏；
 * 保存 / 提交固定在底栏，提交完直接「下一位」。规则（每位老师至少一项非优秀、提交前确认名单）不变。
 */
@Composable
internal fun EvaluationScreen(active: Boolean, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val model: EvaluationModel = viewModel()
    val android = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var confirmation by remember { mutableStateOf<Pair<List<String>, Boolean>?>(null) }
    LaunchedEffect(active) { if (!active) model.halt() }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) model.halt() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); model.halt() }
    }
    androidx.activity.compose.BackHandler(enabled = model.selected != null) { model.selected = null }
    val login = {
        val app = (android.applicationContext as ScheduleApp).container
        android.startActivity(Intent(android, JwImportActivity::class.java).putExtra(JwImportActivity.EXTRA_BASE_URL, app.store.current.settings.jwBaseUrl))
    }
    val form = model.selected?.let { model.forms[it] }
    if (model.selected == null) Overview(model, onBack, login, onAskRefresh = { confirmation = model.courses.map { it.key } to false },
        onAskSubmit = { confirmation = model.ready().map { it.key } to true }, modifier = modifier)
    else Questionnaire(model, form, onAskSubmit = { key -> confirmation = listOf(key) to true }, modifier = modifier)

    confirmation?.let { (keys, submit) ->
        AlertDialog(onDismissRequest = { confirmation = null },
            title = { Text(if (submit) "提交 ${keys.size} 份教学评价？" else "重新读取学校状态？") },
            text = { Text(if (submit) "请确认这些评价符合你的实际体验。提交后能否修改以学校规则为准。\n\n" +
                model.courses.filter { it.key in keys }.joinToString("\n") { "${it.name} · ${it.teacher}" }
                else "将清除本机当前评教草稿，并重新读取学校保存及提交的状态。") },
            confirmButton = { TextButton(onClick = { confirmation = null; if (submit) model.write(keys, true) else model.connect() }) { Text(if (submit) "提交评价" else "重新读取") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("返回检查") } })
    }
}

// ───────────────────────────────────────────── 总览

private enum class RowState { Submitted, Blocked, Ready, Filling, Saved, Empty }

private fun EvaluationModel.state(course: JwEvaluationCourse): RowState {
    val form = forms[course.key]
    return when {
        course.submitted || finished[course.key] == true -> RowState.Submitted
        blocked[course.key] == true -> RowState.Blocked
        form != null && validation(course.key).isEmpty() -> RowState.Ready
        form != null && form.answered(answers[course.key].orEmpty()) > 0 -> RowState.Filling
        course.saved -> RowState.Saved
        else -> RowState.Empty
    }
}

@Composable
private fun Overview(
    model: EvaluationModel, onBack: () -> Unit, onLogin: () -> Unit, onAskRefresh: () -> Unit, onAskSubmit: () -> Unit, modifier: Modifier,
) {
    val courses = model.courses
    val states = courses.associate { it.key to model.state(it) }
    val (done, todo) = courses.partition { states[it.key] == RowState.Submitted }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp, 14.dp, 20.dp, 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { model.halt(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回小工具") }
                Spacer(Modifier.weight(1f))
                if (model.workspace != null) IconButton(onClick = onAskRefresh, enabled = !model.busy) { Icon(Icons.Outlined.Refresh, "重新读取，清除本地草稿") }
            }
            Kicker("TEACHING REVIEW · 教学评价")
            Text("回顾这学期的课堂", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 6.dp))
        }
        item {
            HeroCard {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (model.workspace == null) {
                        Kicker("BEFORE YOU BEGIN · 开始之前")
                        Text("登录一次，沿用教务身份", style = MaterialTheme.typography.titleLarge)
                        Text("读取本学期要评的课程和老师。每位老师至少有一项选非优秀，请按真实感受填写。", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = model::connect, enabled = !model.busy) { Text("读取评教课程") }
                            TextButton(onClick = onLogin, enabled = !model.busy) { Text("教务登录") }
                        }
                    } else {
                        val ready = courses.count { states[it.key] == RowState.Ready }
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("${done.size}", fontSize = 34.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold)
                            Text(" / ${courses.size} 位老师已提交", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
                        }
                        ProgressBar(courses.size, done.size, ready)
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Legend(Tone.Sage, "已提交 ${done.size}")
                            Legend(Tone.Clay, "可提交 $ready")
                            Legend(Tone.Neutral, "待填写 ${todo.size - ready}")
                        }
                        Text(if (todo.isEmpty()) "全部评完了，辛苦啦。" else "每位老师至少一项选非优秀，请按真实感受填写。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (ready > 0) Button(onClick = onAskSubmit, enabled = !model.busy) { Text("提交 $ready 份") }
                            if (todo.any { model.forms[it.key] == null && states[it.key] != RowState.Blocked })
                                OutlinedButton(onClick = model::readAll, enabled = !model.busy) { Text("读取全部问卷") }
                        }
                    }
                }
            }
        }
        if (model.busy) item { BusyRow(model) }
        if (model.message.isNotBlank()) item { Text(model.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        if (todo.isNotEmpty()) {
            item { SectionLabel("待完成 · ${todo.size}") }
            item { CourseList(model, todo, states) }
        }
        if (done.isNotEmpty()) {
            item { SectionLabel("已提交 · ${done.size}") }
            item { CourseList(model, done, states) }
        }
        if (model.workspace != null && courses.isEmpty() && !model.busy) item {
            Text("学校当前没有可评价的课程，开放时间请留意学校通知。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProgressBar(total: Int, done: Int, ready: Int) {
    val (sage, _) = toneColors(Tone.Sage)
    val (clay, _) = toneColors(Tone.Clay)
    Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (total > 0) {
            if (done > 0) Box(Modifier.weight(done.toFloat()).fillMaxHeight().background(sage))
            if (ready > 0) Box(Modifier.weight(ready.toFloat()).fillMaxHeight().background(clay.copy(alpha = 0.75f)))
            if (total - done - ready > 0) Spacer(Modifier.weight((total - done - ready).toFloat()))
        }
    }
}

@Composable
private fun Legend(tone: Tone, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (tone == Tone.Neutral) MaterialTheme.colorScheme.outline else toneColors(tone).first))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun BusyRow(model: EvaluationModel) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(model.progress.ifBlank { "正在连接学校教务系统…" }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = model::halt) { Text("停止") }
        }
    }
}

@Composable
private fun CourseList(model: EvaluationModel, list: List<JwEvaluationCourse>, states: Map<String, RowState>) {
    Surface(shape = RoundedCornerShape(DesignTokens.RADIUS_LG.dp), color = contentCardFill(), border = BorderStroke(1.dp, contentCardStroke())) {
        Column {
            list.forEachIndexed { i, course ->
                if (i > 0) Hairline(Modifier.padding(start = 66.dp))
                CourseRow(model, course, states[course.key] ?: RowState.Empty)
            }
        }
    }
}

@Composable
private fun CourseRow(model: EvaluationModel, course: JwEvaluationCourse, state: RowState) {
    val form = model.forms[course.key]
    val (label, tone) = when (state) {
        RowState.Submitted -> "已提交" to Tone.Sage
        RowState.Blocked -> "待核实" to Tone.Danger
        RowState.Ready -> "可提交" to Tone.Clay
        RowState.Filling -> "已填 ${form?.answered(model.answers[course.key].orEmpty()) ?: 0}/${form?.questions?.size ?: 0}" to Tone.Ochre
        RowState.Saved -> "已保存 · 未提交" to Tone.Ochre
        RowState.Empty -> "未填" to Tone.Neutral
    }
    val (fg, bg) = toneColors(if (state == RowState.Empty) Tone.Neutral else tone)
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !model.busy) { model.open(course) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            if (state == RowState.Submitted) Icon(Icons.Outlined.Check, null, tint = fg, modifier = Modifier.size(18.dp))
            else Text(course.teacher.take(1).ifBlank { "师" }, color = fg, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(course.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (state == RowState.Submitted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            Text(course.teacher, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            model.notices[course.key]?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 2) }
        }
        Pill(label, tone)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = 4.dp).size(20.dp))
    }
}

// ───────────────────────────────────────────── 问卷

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Questionnaire(model: EvaluationModel, form: JwEvaluationForm?, onAskSubmit: (String) -> Unit, modifier: Modifier) {
    val key = model.selected ?: return
    val course = model.courses.firstOrNull { it.key == key } ?: return
    val finished = course.submitted || model.finished[key] == true
    val editable = !model.busy && !finished && model.blocked[key] != true && form != null
    val answers = model.answers[key].orEmpty()
    val position = model.courses.indexOfFirst { it.key == key } + 1
    val listState = rememberLazyListState()
    val inset = LocalPrimaryTabInset.current
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().imePadding(), state = listState,
            contentPadding = PaddingValues(20.dp, 14.dp, 20.dp, 140.dp + inset),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { model.selected = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回评教列表") }
                    Kicker("第 $position / ${model.courses.size} 位", Modifier.weight(1f))
                }
                Text(course.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 4.dp))
                Text(course.teacher, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (model.busy) item { BusyRow(model) }
            if (form == null) {
                if (!model.busy) item {
                    Text(if (finished) "这位老师已经提交过了。" else model.notices[key] ?: "问卷暂时不可编辑，请返回列表重新读取。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@LazyColumn
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (editable) {
                        AssistChip(onClick = { model.fill(key, "优秀") }, label = { Text("空项填优秀") })
                        AssistChip(onClick = { model.fill(key, "良好") }, label = { Text("空项填良好") })
                    }
                    Spacer(Modifier.weight(1f))
                    if (form.hasNonExcellent(answers)) Pill("✓ 有非优秀项", Tone.Sage) else Pill("需一项非优秀", Tone.Ochre)
                }
            }
            itemsIndexed(form.questions, key = { _, q -> q.key }) { i, q -> QuestionCard(i + 1, q, answers[q.key].orEmpty(), editable) { model.answer(key, q.key, it) } }
            if (form.commentEnabled) item {
                val comment = model.comments[key].orEmpty()
                OutlinedTextField(comment, { if (editable) model.comments[key] = it }, enabled = editable, modifier = Modifier.fillMaxWidth(), minLines = 3,
                    label = { Text(if (form.commentRequired) "想对老师说的话 *" else "想对老师说的话（选填）") },
                    supportingText = {
                        Row { Text(if (form.commentRequired) "至少 ${form.commentMin} 字" else "", Modifier.weight(1f)); Text("${comment.length} / ${form.commentMax}") }
                    })
            }
            model.notices[key]?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            if (editable && model.validation(key).isEmpty() && model.forms.size > 1) item {
                TextButton(onClick = { model.applyToOthers(key) }) { Text("把这份答案套用到其他题目相同的问卷") }
            }
            if (model.message.isNotBlank()) item { Text(model.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        BottomBar(model, form, course, finished, editable, onAskSubmit, inset, Modifier.align(Alignment.BottomCenter))
    }
}

/** 一道题：题号 + 题目，下面一排分段按钮。选「优秀」绿色，选其他档赭色，一眼看出哪几项不是优秀。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(number: Int, q: JwEvaluationQuestion, answer: String, editable: Boolean, onAnswer: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(DesignTokens.RADIUS_MD.dp), color = contentCardFill(), border = BorderStroke(1.dp, contentCardStroke())) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row {
                Text("$number", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(22.dp))
                Text(q.title + if (q.required) "" else "（选填）", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (q.written) OutlinedTextField(answer, onAnswer, enabled = editable, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("${answer.length} / ${q.maxLength}") })
            else {
                val compact = q.options.size <= 5 && q.options.all { it.label.length <= 4 }
                if (compact) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    q.options.forEach { o -> Segment(o.label, o.id == answer, o.excellent, editable, Modifier.weight(1f)) { onAnswer(o.id) } }
                } else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    q.options.forEach { o -> Segment(o.label, o.id == answer, o.excellent, editable, Modifier) { onAnswer(o.id) } }
                }
            }
        }
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, excellent: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val fg = toneColors(if (excellent) Tone.Sage else Tone.Ochre).first
    val container = if (selected) fg else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    val content = if (selected) contentCardFill() else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier.height(38.dp).clip(RoundedCornerShape(10.dp)).background(container)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = content, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** 固定在底部：进度 / 卡在哪一条，保存、提交；提交完是「下一位」。 */
@Composable
private fun BottomBar(
    model: EvaluationModel, form: JwEvaluationForm?, course: JwEvaluationCourse, finished: Boolean, editable: Boolean,
    onAskSubmit: (String) -> Unit, inset: androidx.compose.ui.unit.Dp, modifier: Modifier,
) {
    val key = course.key
    val next = model.courses.firstOrNull { it.key != key && !it.submitted && model.finished[it.key] != true }
    Surface(modifier.fillMaxWidth(), color = overlayContainer(), shadowElevation = 10.dp, border = BorderStroke(1.dp, contentCardStroke()),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp + inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (finished || form == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (finished) "✓ 这位老师已提交" else "问卷还没读到", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                        color = if (finished) toneColors(Tone.Sage).first else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (next != null) Button(onClick = { model.open(next) }, enabled = !model.busy) { Text("下一位 · ${next.teacher}") }
                    else Button(onClick = { model.selected = null }) { Text("回到列表") }
                }
            } else {
                val answers = model.answers[key].orEmpty()
                val validation = model.validation(key)
                // 学校原话太长，底栏一行放不下：只差「非优秀」时换成短句
                val hint = when {
                    validation.isEmpty() -> "可以提交了"
                    "非优秀" in validation -> "还要有一项选非优秀"
                    else -> validation
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已选 ${form.answered(answers)} / ${form.questions.size}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(hint, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (validation.isEmpty()) toneColors(Tone.Sage).first else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(2f, fill = false))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { model.write(listOf(key), false) }, enabled = editable && validation.isEmpty(), modifier = Modifier.weight(1f)) { Text("先保存") }
                    Button(onClick = { onAskSubmit(key) }, enabled = editable && validation.isEmpty(), modifier = Modifier.weight(1f)) { Text("提交这位") }
                }
            }
        }
    }
}

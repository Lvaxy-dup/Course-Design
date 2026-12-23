package com.dshaness.coursetable.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.JwBackgroundRunner
import java.io.File
import com.dshaness.coursetable.data.*
import com.dshaness.coursetable.ranking.RankingState
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.Hairline
import com.dshaness.coursetable.ui.theme.Kicker
import com.dshaness.coursetable.ui.theme.PagePadding
import com.dshaness.coursetable.ui.theme.ProfileIconGeometry
import kotlinx.coroutines.delay

@Composable
internal fun GradesScreen(
    cache: JwCache,
    ranking: RankingState,
    onRefreshRanking: () -> Unit,
    progress: JwBackgroundRunner.State,
    onQuery: (JwAcademicTerm) -> Unit,
    onLogin: () -> Unit,
    /** 失败现场（:core 生成），点「诊断信息」直接看 / 复制。 */
    diagnostics: () -> String,
    /** 导出诊断包；返回 null 表示写文件失败。 */
    onExportDiagnostics: () -> File?,
    modifier: Modifier = Modifier,
    /** 成绩页是不是当前标签（翻页器会预先组合相邻页，不能拿「组合了」当「看过了」）。 */
    active: Boolean = true,
    /** 看过某学期的新成绩 / 考试之后调用，清掉「新」标记。 */
    onSeen: (JwAcademicTerm) -> Unit = {},
    rankingMaintenance: String? = null,
) = AcademicTheme {
    val c = LocalAcademicColors.current
    var panel by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val now by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(30_000) }
    }
    val fallback = JwAcademicTerm.at(now)
    val selected = cache.selectedAcademicTerm ?: cache.currentAcademicTerm ?: fallback
    val years = (cache.academicYears.ifEmpty { (fallback.year downTo fallback.year - 8).toList() } + selected.year).distinct().sortedDescending()
    val result = cache.academicResults.firstOrNull { it.term == selected }
    val grades = remember(result) { result?.grades.orEmpty().academicRecords() }
    val exams = remember(result, now) {
        result?.exams.orEmpty().academicRecords().map { it to JwExamCountdown.status(it["考试时间"].orEmpty(), now) }
            .sortedWith(compareBy<Pair<Map<String, String>, JwExamStatus>> { it.second.ended }
                .thenBy { if (it.second.ended) -(it.second.startsAt ?: 0) else it.second.startsAt ?: Long.MAX_VALUE })
    }
    val nearest = exams.firstOrNull { !it.second.ended && it.second.startsAt != null }
    var showPast by rememberSaveable(selected) { mutableStateOf(false) }
    val pastCount = exams.count { it.second.ended }
    val visibleExams = exams.filter { !it.second.ended || showPast }
    val filteredGrades = remember(grades, query) { grades.filter { query.isBlank() || it["课程名称"].orEmpty().contains(query.trim(), ignoreCase = true) } }
    val error = if (cache.sessionExpired) cache.lastError else result?.error.orEmpty().ifBlank { if (result == null) cache.lastError else "" }
    val fresh = cache.academicFresh.filter { it.term == selected }
    val freshExams = remember(fresh) { fresh.filter { it.kind == JwAcademicChangeKind.Exam }.associateBy { it.course } }
    val freshGrades = remember(fresh) { fresh.filter { it.kind == JwAcademicChangeKind.Grade }.associateBy { it.course } }
    // 看过就消失：离开这一页（切走标签 / 换学期）时才清——一进来就清，用户根本看不到标记。
    if (active && panel == 0 && fresh.isNotEmpty()) {
        DisposableEffect(selected) { onDispose { onSeen(selected) } }
    }

    LazyColumn(modifier.background(c.canvas),
        contentPadding = PaddingValues(start = PagePadding, top = 22.dp, end = PagePadding, bottom = 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Kicker("ACADEMICS", color = c.accent)
                    Text("我的学业", style = MaterialTheme.typography.headlineLarge, color = c.ink)
                    Text("课程成绩、考试安排与学业进度。", fontSize = 12.sp, color = c.muted)
                }
                if (cache.showsLoginEntry) TextButton(onClick = onLogin, enabled = !progress.running) {
                    Text(if (cache.sessionExpired) "重新登录" else "登录")
                }
                IconButton(onClick = { if (panel == 0) onQuery(selected) else onRefreshRanking() },
                    enabled = !progress.running && (panel == 0 || (!ranking.busy && rankingMaintenance == null)),
                    colors = IconButtonDefaults.iconButtonColors(containerColor = c.soft, contentColor = c.accent)) {
                    Icon(Icons.Outlined.Refresh, "刷新成绩")
                }
            }
            Hairline(color = c.line)
            }
        }
        item {
            Surface(shape = RoundedCornerShape(15.dp), color = c.soft) {
                Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("课程考试", "总评排名", "学业预警").forEachIndexed { index, title ->
                        Surface(onClick = { panel = index }, modifier = Modifier.weight(1f).semantics { this.selected = panel == index; role = Role.Tab }, shape = RoundedCornerShape(11.dp),
                            color = if (panel == index) c.surface else c.soft,
                            contentColor = if (panel == index) c.ink else c.muted,
                            shadowElevation = if (panel == index) 1.dp else 0.dp) {
                            Box(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
                                Text(title, fontSize = 12.sp, fontWeight = if (panel == index) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        }
        if (panel != 0) {
            item {
                if (rankingMaintenance != null) com.dshaness.coursetable.management.MaintenanceCard(
                    feature = if (panel == 2) "学业预警" else "总评排名", message = rankingMaintenance,
                    icon = ProfileIcons.of(if (panel == 2) ProfileIconGeometry.WARNING else ProfileIconGeometry.TREND),
                )
                else RankingPanel(ranking, panel == 2, onRefreshRanking, onLogin, !progress.running)
            }
            return@LazyColumn
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChoiceButton("${selected.yearLabel} 学年", years.map { it to "$it-${it + 1}" }, !progress.running,
                        { onQuery(selected.copy(year = it)) }, Modifier.weight(1.35f))
                    ChoiceButton("第${selected.semester}学期", listOf(1 to "第1学期", 2 to "第2学期"), !progress.running,
                        { onQuery(selected.copy(semester = it)) }, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (result != null && result.updatedAtEpochMs > 0) "更新于 ${epochMillisLabel(result.updatedAtEpochMs)}" else "成绩与考试来自学校教务系统",
                        color = c.muted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                    cache.currentAcademicTerm?.takeIf { it != selected }?.let { current ->
                        TextButton(onClick = { onQuery(current) }, enabled = !progress.running, contentPadding = PaddingValues(4.dp)) {
                            Text("当前学期", fontSize = 11.sp)
                        }
                    }
                }
                if (fresh.isNotEmpty()) FreshBanner(fresh)
            }
        }
        if (progress.running) item {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.soft)
            Text(progress.status, fontSize = 12.sp, color = c.muted, modifier = Modifier.padding(top = 7.dp))
        }
        if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, lineHeight = 19.sp) }
        // 成绩查询失败时把最终 URL / 状态 / 重定向 / 参数 / CSRF / 响应体摊开，
        // 用户可复制或导出诊断包；不含密码、账号、Cookie。
        if (error.isNotBlank()) item {
            JwDiagnosticsPanel(text = diagnostics(), onExport = onExportDiagnostics, startExpanded = true)
        }
        if (cache.showsLoginEntry && result == null) item {
            AcademicHint(Icons.Outlined.Person, "从一次登录开始", "登录教务账号后，在这里查看课程成绩和考试安排。", "登录并读取", onLogin, !progress.running)
        }
        if (nearest != null) item { NearestExam(nearest.first, nearest.second, freshExams[nearest.first["课程名称"].orEmpty()]) }
        else item {
            AcademicCard(featured = true) {
                Text("本学期概览", fontSize = 12.sp, color = c.featureMuted)
                Text(if (result != null && exams.isNotEmpty()) "暂时没有待考安排" else "把学习进度，收在这里。",
                    fontSize = 24.sp, lineHeight = 33.sp, fontFamily = FontFamily.Serif)
                Text(if (result == null) "选择学期并刷新，读取学校已公布的数据。" else "考试安排以教务系统后续发布为准。",
                    color = c.featureMuted, fontSize = 12.sp, lineHeight = 20.sp)
            }
        }
        item {
            Surface(color = c.soft, shape = RoundedCornerShape(17.dp)) {
                Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MetricValue("课程记录", "${grades.size}", Modifier.weight(1f), "门课程")
                    MetricValue("成绩已公布", "${grades.count { !it["成绩"].isNullOrBlank() }}", Modifier.weight(1f), "门课程")
                    MetricValue("尚未结束", "${exams.count { !it.second.ended }}", Modifier.weight(1f), "场考试")
                }
            }
        }
        item { AcademicSection("考试日程", "${exams.size} 场安排") }
        if (exams.isEmpty()) item {
            AcademicHint(Icons.Outlined.DateRange, "等待下一场考试", if (result?.exams?.isNotEmpty() == true)
                "这个学期的考试安排还没有公布，稍后可以刷新查看。" else "刷新后读取所选学期的考试安排。")
        }
        if (pastCount > 0) item {
            TextButton(onClick = { showPast = !showPast }, contentPadding = PaddingValues(0.dp)) {
                Text(if (showPast) "收起 $pastCount 场已结束考试" else "查看 $pastCount 场已结束考试", fontSize = 12.sp)
                Icon(if (showPast) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, null, Modifier.size(18.dp))
            }
        }
        items(visibleExams) { (exam, status) -> ExamCard(exam, status, grades, freshExams[exam["课程名称"].orEmpty()]) }
        item { AcademicSection("课程总评", "${grades.size} 门课程") }
        if (grades.isNotEmpty()) item {
            OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("搜索课程名称", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(19.dp)) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "清除课程搜索", Modifier.size(18.dp)) } },
                singleLine = true, shape = RoundedCornerShape(14.dp), colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = c.line))
        }
        if (grades.isEmpty()) item {
            AcademicHint(Icons.Outlined.List, "成绩还在路上", if (result?.grades?.isNotEmpty() == true)
                "这个学期暂未公布课程总评，可以切换到往期学期查看。" else "选择学年、学期并刷新，读取已公布的课程总评。")
        }
        else if (filteredGrades.isEmpty()) item { Text("没有找到这门课程，试试其他关键词。", color = c.muted, fontSize = 13.sp) }
        items(filteredGrades) { grade -> CourseGradeCard(grade, freshGrades[grade["课程名称"].orEmpty()]) }
        item { Text("学校教务提供课程与考试数据 · 总评排名另按已发布批次查询", fontSize = 10.sp, lineHeight = 17.sp, color = c.muted) }
    }
}

@Composable
private fun NearestExam(exam: Map<String, String>, status: JwExamStatus, fresh: JwAcademicChange?) {
    val c = LocalAcademicColors.current
    AcademicCard(featured = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("NEXT EXAM / 最近考试", fontSize = 10.sp, letterSpacing = 1.sp, color = c.featureMuted, modifier = Modifier.weight(1f))
            FreshBadge(fresh)
            Icon(Icons.Outlined.DateRange, null, tint = c.amber, modifier = Modifier.size(21.dp))
        }
        Text(exam["课程名称"].orEmpty(), fontSize = 23.sp, lineHeight = 32.sp, fontFamily = FontFamily.Serif)
        Text(status.label, fontSize = 30.sp, lineHeight = 38.sp, fontFamily = FontFamily.Serif, color = c.amber)
        Text(exam["考试时间"].orEmpty(), color = c.featureMuted, fontSize = 12.sp, lineHeight = 20.sp)
        exam["考场"]?.takeIf(String::isNotBlank)?.let { Text(it, color = c.featureMuted, fontSize = 12.sp) }
    }
}

@Composable
private fun ExamCard(exam: Map<String, String>, status: JwExamStatus, grades: List<Map<String, String>>, fresh: JwAcademicChange?) {
    val c = LocalAcademicColors.current
    AcademicCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(exam["课程名称"].orEmpty(), Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 23.sp)
                FreshBadge(fresh)
            }
            Text(status.label, color = if (status.urgent) c.accent else c.muted, fontSize = 11.sp, lineHeight = 17.sp,
                modifier = Modifier.background(c.soft, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp))
        }
        Text(exam["考试时间"].orEmpty().ifBlank { "考试时间待公布" }, color = c.muted, fontSize = 12.sp, lineHeight = 19.sp)
        Text(listOfNotNull(exam["考场"]?.takeIf(String::isNotBlank), exam["考试方式"]?.takeIf(String::isNotBlank)).joinToString(" · ").ifBlank { "考场待公布" }, color = c.muted, fontSize = 12.sp)
        grades.filter { it["课程名称"] == exam["课程名称"] }.singleOrNull()?.get("成绩")?.takeIf(String::isNotBlank)?.let {
            HorizontalDivider(color = c.line)
            Text("课程总评  $it", fontSize = 12.sp, color = c.accent)
        }
    }
}

@Composable
private fun CourseGradeCard(grade: Map<String, String>, fresh: JwAcademicChange?) {
    val c = LocalAcademicColors.current
    val score = grade["成绩"].orEmpty()
    val failed = score.trim().toDoubleOrNull()?.let { it < 60 } == true || score.trim() in listOf("不及格", "不合格")
    AcademicCard {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(grade["课程名称"].orEmpty(), Modifier.weight(1f, fill = false), fontSize = 16.sp, fontWeight = FontWeight.Medium, lineHeight = 23.sp)
                    FreshBadge(fresh)
                }
                Text(listOf("学分" to grade["学分"], "绩点" to grade["绩点"]).mapNotNull { (name, value) ->
                    value?.takeIf(String::isNotBlank)?.let { "$name $it" }
                }.joinToString(" · "), color = c.muted, fontSize = 12.sp, lineHeight = 19.sp)
                grade["课程性质"]?.takeIf(String::isNotBlank)?.let { Text(it, color = c.muted, fontSize = 10.sp) }
            }
            Column(Modifier.widthIn(max = 118.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(score.ifBlank { "未公布" }, fontFamily = FontFamily.Serif, fontSize = if (score.length <= 5 && score.isNotBlank()) 32.sp else 19.sp,
                    color = if (failed) MaterialTheme.colorScheme.error else c.ink)
                Text("课程总评", color = c.muted, fontSize = 10.sp)
            }
        }
    }
}

/** 「有更新：2 门考试、3 门成绩」：点通知进来第一眼就知道看哪几张卡。 */
@Composable
private fun FreshBanner(fresh: List<JwAcademicChange>) {
    val c = LocalAcademicColors.current
    Row(Modifier.fillMaxWidth().background(c.soft, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(7.dp).background(c.accent, CircleShape))
        Text("有更新：${JwAcademicWatch.counts(fresh)}，已在下方标出", fontSize = 12.sp, color = c.ink, modifier = Modifier.weight(1f))
    }
}

/**
 * 卡片上的小标签：「新」用主色，「有变」（改了时间/考场/分数）用琥珀色，一眼分得开。
 * 看过之后随 [JwCache.academicFresh] 一起消失。
 */
@Composable
private fun FreshBadge(change: JwAcademicChange?) {
    change ?: return
    val c = LocalAcademicColors.current
    Text(JwAcademicWatch.badge(change), color = if (change.updated) c.feature else c.surface, fontSize = 10.sp, lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(if (change.updated) c.amber else c.accent, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
}

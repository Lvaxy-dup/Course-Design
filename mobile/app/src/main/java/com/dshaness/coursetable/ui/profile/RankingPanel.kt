package com.dshaness.coursetable.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.data.epochMillisLabel
import com.dshaness.coursetable.ranking.*
import java.util.Locale

/** 排名批次和预警发布期独立，保留数据语义，不用课程学期替代发布范围。 */
@Composable
internal fun RankingPanel(state: RankingState, warnings: Boolean, onRefresh: () -> Unit, onLogin: () -> Unit, loginEnabled: Boolean) {
    val c = LocalAcademicColors.current
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.soft)
        if (state.error.isNotBlank()) Text(state.error, fontSize = 12.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.error)
        val report = state.report
        if (report == null) {
            AcademicHint(Icons.Outlined.Person, if (warnings) "关注你的学业状态" else "看看努力的位置",
                "登录教务账号，读取本人已发布的总评排名和学业预警。", "登录并读取", onLogin, !state.busy && loginEnabled)
            TextButton(onClick = onRefresh, enabled = !state.busy && loginEnabled) { Text("重新读取排名与预警") }
        } else {
            if (state.needsLogin) OutlinedButton(onClick = onLogin, enabled = !state.busy && loginEnabled) { Text("重新登录以更新数据") }
            if (warnings) WarningContent(report.warning)
            else {
                var selectedId by rememberSaveable(report.studentId) { mutableStateOf<Int?>(null) }
                val batch = report.batches.firstOrNull { it.id == selectedId } ?: report.batches.firstOrNull()
                if (batch == null) AcademicHint(Icons.Outlined.Info, "排名还未发布", "辅导员暂未上传包含你的成绩批次，发布后即可查看。")
                else {
                    Text("选择成绩范围", fontSize = 11.sp, color = c.muted)
                    ChoiceButton(batch.name, report.batches.map { it.id to it.name }, !state.busy, { selectedId = it }, Modifier.fillMaxWidth())
                    BatchCards(batch)
                    if (report.batches.size > 1) {
                        AcademicSection("学期与学年记录", "${report.batches.size} 个批次")
                        AcademicCard {
                            Text("学期与学年统计范围不同，分别查看，不作名次升降比较。", fontSize = 12.sp, lineHeight = 20.sp, color = c.muted)
                            report.batches.forEachIndexed { index, item ->
                                if (index > 0) HorizontalDivider(color = c.line)
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !state.busy) { selectedId = item.id }
                                    .background(if (item.id == batch.id) c.soft else Color.Transparent).padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text(item.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("总评 ${item.weightedScore.academicNumber()}  ·  绩点 ${item.gpa.academicNumber()}", fontSize = 12.sp, color = c.muted)
                                    Text("专业排名 ${rankLabel(item.weightedRank, item.majorTotal)}", fontSize = 12.sp, color = c.accent)
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("ranking.example.invalid · 辅导员发布数据", fontSize = 10.sp, color = c.muted)
            if (state.updatedAt > 0) Text("本机缓存 · 更新于 ${epochMillisLabel(state.updatedAt)}", fontSize = 10.sp, color = c.muted)
        }
    }
}

@Composable
private fun BatchCards(batch: RankingBatch) {
    val c = LocalAcademicColors.current
    val top = rankTopPercent(batch.weightedRank, batch.majorTotal)
    AcademicCard(featured = true) {
        Text("专业排名 · 学分加权平均分", color = c.featureMuted, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(if (top != null) "${batch.weightedRank}" else "—", fontSize = 55.sp, lineHeight = 61.sp, fontFamily = FontFamily.Serif)
                    Text("/ ${batch.majorTotal.coerceAtLeast(0)}", fontSize = 17.sp, color = c.featureMuted, modifier = Modifier.padding(bottom = 6.dp))
                }
                Text(if (top != null) "位于专业前 ${String.format(Locale.CHINA, "%.1f", top)}%" else "排名数据待核实", fontSize = 12.sp, color = c.amber, lineHeight = 19.sp)
            }
            if (top != null) RankRing(top, c)
        }
        Text(batch.name, fontSize = 12.sp, color = c.featureMuted, lineHeight = 20.sp)
    }
    Surface(color = c.soft, shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(19.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MetricValue("学分加权平均分", batch.weightedScore.academicNumber(), Modifier.weight(1f), "分 / 当前批次")
                MetricValue("平均学分绩点", batch.gpa.academicNumber(), Modifier.weight(1f), "当前批次")
            }
            HorizontalDivider(color = c.line)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("绩点专业排名", fontSize = 12.sp, color = c.muted)
                Text(rankLabel(batch.gpaRank, batch.majorTotal), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
    batch.stats.majorAverage?.takeIf(Double::isFinite)?.let { average ->
        AcademicSection("与专业平均对照", "学分加权平均分")
        AcademicCard {
            ScoreBar("我的总评", batch.weightedScore, c.accent)
            ScoreBar("专业平均", average, c.teal)
            Text("同一批次、同一统计范围下的平均分对照。", fontSize = 11.sp, color = c.muted, lineHeight = 18.sp)
        }
    }
    AcademicSection("班级表现", "当前成绩批次")
    AcademicCard {
        if (batch.classInfo.enabled && batch.className != null && batch.classTotal != null && batch.classTotal > 0) {
            Text(batch.className, fontFamily = FontFamily.Serif, fontSize = 22.sp)
            Text("本批次 ${batch.classTotal} 人有成绩", color = c.muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MetricValue("总评班级排名", batch.weightedClassRank?.let { rankLabel(it, batch.classTotal) } ?: "未提供", Modifier.weight(1f))
                MetricValue("绩点班级排名", batch.gpaClassRank?.let { rankLabel(it, batch.classTotal) } ?: "未提供", Modifier.weight(1f))
            }
            batch.classInfo.notes.forEach { Text(it, fontSize = 11.sp, lineHeight = 18.sp, color = c.muted) }
        } else {
            Text("班级统计暂不可用", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(if (batch.classInfo.status == "partial") "该批次班级信息不完整，暂不展示班级统计。" else "该批次未提供班级信息，仅展示专业统计。",
                fontSize = 12.sp, lineHeight = 20.sp, color = c.muted)
        }
    }
    if (batch.classInfo.enabled && batch.stats.classAverages.isNotEmpty()) {
        AcademicSection("各班平均分", "本班以珊瑚色标记")
        AcademicCard {
            batch.stats.classAverages.forEach { item ->
                ScoreBar(item.name + if (item.isMine) " · 本班" else "", item.avg, if (item.isMine) c.accent else c.teal,
                    "${item.count} 人")
            }
            Text("统计人数与班级归属以当前成绩表为准。", fontSize = 11.sp, color = c.muted, lineHeight = 18.sp)
        }
    }
    if (batch.uploadedAt.isNotBlank()) Text("批次发布于 ${batch.uploadedAt}", fontSize = 10.sp, color = c.muted)
}

@Composable
private fun RankRing(top: Double, c: AcademicColors) {
    Box(Modifier.size(82.dp).semantics { contentDescription = "专业前 ${String.format(Locale.CHINA, "%.1f", top)}%" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            val width = 7.dp.toPx()
            val inset = width / 2
            val arcSize = Size(size.width - width, size.height - width)
            drawArc(c.featureMuted.copy(alpha = .18f), -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(width, cap = StrokeCap.Round))
            drawArc(c.amber, -90f, (360 * (1 - top / 100)).toFloat(), false, Offset(inset, inset), arcSize, style = Stroke(width, cap = StrokeCap.Round))
        }
        Text("TOP", color = c.featureMuted, fontSize = 10.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun ScoreBar(label: String, score: Double, color: Color, note: String? = null) {
    val c = LocalAcademicColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 12.sp, lineHeight = 19.sp)
            Text(score.academicNumber(), fontFamily = FontFamily.Serif, fontSize = 20.sp)
        }
        LinearProgressIndicator(progress = { if (score.isFinite()) (score / 100).coerceIn(0.0, 1.0).toFloat() else 0f },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = color, trackColor = c.soft,
            gapSize = 0.dp, drawStopIndicator = {})
        note?.let { Text(it, fontSize = 10.sp, color = c.muted) }
    }
}

@Composable
private fun WarningContent(warning: AcademicWarning?) {
    val c = LocalAcademicColors.current
    val listed = warning?.status == "listed" && warning.record != null && warning.publication != null
    val clear = warning?.status == "clear" && warning.publication != null
    val unpublished = warning?.status == "unpublished"
    AcademicCard(featured = listed) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("学业状态", Modifier.weight(1f), fontSize = 12.sp, color = if (listed) c.featureMuted else c.muted)
            Text(when { listed -> "需要关注"; clear -> "未列入名单"; unpublished -> "待发布"; else -> "待核实" },
                fontSize = 11.sp, color = if (listed) c.amber else c.accent)
        }
        Text(when { listed -> "给学习，一点特别关注。"; clear -> "本期无学习预警"; unpublished -> "等待本期名单发布"; else -> "预警数据暂不可用" },
            fontFamily = FontFamily.Serif, fontSize = 27.sp, lineHeight = 38.sp)
        Text(warning?.publication?.name ?: "学业预警按学校发布名单展示", fontSize = 12.sp, lineHeight = 20.sp,
            color = if (listed) c.featureMuted else c.muted)
        if (listed) {
            Text(warning!!.record!!.failedCredits.academicNumber(), fontFamily = FontFamily.Serif, fontSize = 49.sp, color = c.amber)
            Text("不及格学分", fontSize = 12.sp, color = c.featureMuted)
            Text("预警等级  ${warning.record.level}", fontSize = 18.sp)
        }
    }
    AcademicCard {
        Text(if (listed) "下一步，可以这样做" else "关于这份名单", fontFamily = FontFamily.Serif, fontSize = 22.sp)
        Text(when {
            listed -> "先核对本期不及格课程与学分，如有疑问请联系辅导员确认预警记录与后续安排。"
            clear -> "你未出现在本期已发布的名单中。名单没有提供未列入学生的不及格学分，不能据此判断为 0 学分。"
            unpublished -> "名单发布后，这里会显示本人的预警状态；如列入名单，也会展示不及格学分和预警等级。"
            else -> "当前没有完整的预警记录，请刷新或联系辅导员核对。"
        }, fontSize = 13.sp, lineHeight = 22.sp, color = c.muted)
        warning?.publication?.publishedAt?.takeIf(String::isNotBlank)?.let { Text("发布于 $it", fontSize = 11.sp, color = c.muted) }
    }
    Text("预警属于独立发布期，不随课程学期或排名批次切换。", fontSize = 11.sp, color = c.muted, lineHeight = 18.sp)
}

private fun rankLabel(rank: Int, total: Int): String = if (rankTopPercent(rank, total) != null) "$rank / $total" else "待核实"

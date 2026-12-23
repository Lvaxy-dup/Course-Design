package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.AppContainer
import com.dshaness.coursetable.charging.ChargingSnapshot
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.JwTable
import com.dshaness.coursetable.data.JwUrl
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.jw.JwLoginRequired
import com.dshaness.coursetable.ranking.RankingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.Instant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Reads the same repositories as the App screens. Only projected tool results leave the device. */
class AndroidAssistantTools internal constructor(
    private val sources: AssistantToolSources,
    private val advanced: AndroidAssistantAdvancedTools? = null,
    private val edits: TimetableStore? = null,
    private val refreshAfterEdit: () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
) : AssistantToolBridge {
    constructor(container: AppContainer) : this(AssistantToolSources(
        timetable = { container.store.current },
        academicCache = { container.jwCache.current },
        jwConnected = { isAssistantJwConnected(container) },
        fetchAcademic = { term, exams ->
            readAssistantJw(container) { base, saved ->
                container.jwClient.tables(base, saved, exams, selectedTerm = term)
            }
        },
        currentAcademicTerm = {
            readAssistantJw(container) { base, saved -> container.jwClient.academicOptions(base, saved).current }
        },
        ranking = {
            if (container.ranking.state.value.report == null && container.management.maintenance("ranking") == null) {
                val saved = assistantSavedCredentials(container)
                if (saved != null) container.ranking.refresh(saved)
            }
            container.ranking.state.value
        },
        charging = {
            container.charging.refresh(force = false)
            // 充电页可能正在查（refresh 发现有人在查会直接返回）：等那次查完再读，别把「还没查」当成「没有数据」。
            container.charging.state.first { !it.busy }.snapshot
        },
        maintenance = container.management::maintenance,
    ), AndroidAssistantAdvancedTools(container), container.store, container::refreshTimetableOutputs)

    override suspend fun clientContext() = withContext(Dispatchers.IO) {
        val data = sources.timetable()
        val today = Instant.fromEpochMilliseconds(clock()).toLocalDateTime(assistantTimeZone).date
        buildJsonObject {
            data.semester.weekOf(today)?.let { put("current_week", it) }
            put("has_timetable", data.hasAssistantTimetable())
            put("jw_logged_in", sources.jwConnected())
            put("has_friends", advanced?.friends()?.friends?.isNotEmpty() == true)
            put("has_orgs", advanced?.orgs()?.organizations?.isNotEmpty() == true)
        }
    }

    override suspend fun execute(request: ChatEvent): ClientToolResultItem = withContext(Dispatchers.IO) {
        val now = clock()
        try {
            when (request.name) {
                "get_my_courses" -> queryAssistantCourses(request, sources.timetable(), now)
                "get_next_course" -> queryAssistantNextCourse(request, sources.timetable(), now)
                "get_exams", "get_grades" -> academic(request, exams = request.name == "get_exams", now = now)
                "get_academic_ranking" -> ranking(request)
                "find_free_rooms", "get_teaching_evaluations", "query_course_selection", "get_social_availability" ->
                    advanced?.query(request, sources.timetable(), now) ?: request.toolError("unknown_tool", "此版本尚未接入这个手机工具。")
                "get_charging_status" -> {
                    val maintenance = sources.maintenance("charging")
                    if (maintenance != null) request.toolError("maintenance", maintenance.take(240))
                    else sources.charging().let { snapshot ->
                        if (snapshot.refreshedAtEpochMs <= 0) request.toolError("charging_unavailable", "充电桩数据暂时没有查到，请稍后再试。")
                        else assistantChargingResult(request, snapshot)
                    }
                }
                else -> request.toolError("unknown_tool", "此版本尚未接入这个手机工具。")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: JwLoginRequired) {
            request.toolError("jw_login_required", JwLoginMessage)
        } catch (e: AssistantQueryError) {
            request.toolError(e.code, e.message.orEmpty())
        } catch (_: IllegalArgumentException) {
            request.toolError("invalid_arguments", "查询条件格式或范围有误，请调整后重试。")
        } catch (_: Exception) {
            request.toolError("tool_failed", "手机暂时无法读取查询数据，请稍后重试。")
        }
    }

    override suspend fun prepareConfirmation(request: ChatEvent): AssistantConfirmationPlan {
        val store = edits ?: return super.prepareConfirmation(request)
        return when (val prepared = prepareAssistantEdit(request, store.current)) {
            is AssistantEditPreview.Immediate -> AssistantConfirmationPlan.ImmediateResult(prepared.result)
            is AssistantEditPreview.Approval -> AssistantConfirmationPlan.NeedsUserApproval(prepared.ui) {
                withContext(Dispatchers.IO) {
                    if (!commitAssistantEdit(store, request, prepared)) {
                        return@withContext request.toolError("schedule_changed", "课表在确认期间已变化，请重新提出操作。")
                    }
                    val refreshed = runCatching(refreshAfterEdit).getOrDefault(false)
                    request.toolResult("本机课表已更新", buildJsonObject {
                        put("changed", true)
                        put("course_name", prepared.ui.courseName.take(80))
                        put("operation", request.arguments.toolString("action") ?: "set_course_reminder")
                        put("outputs_refreshed", refreshed)
                        put("message", if (refreshed) "已保存并刷新课程提醒和桌面小组件。"
                            else "课表已保存，课程提醒或小组件尚未确认刷新。")
                    })
                }
            }
        }
    }

    private suspend fun academic(request: ChatEvent, exams: Boolean, now: Long): ClientToolResultItem {
        val cache = sources.academicCache()
        val provisional = assistantAcademicTerm(request.arguments, cache, now)
        val cached = cache.assistantTables(provisional, exams, now)
        if (cached != null) {
            val updatedAt = cache.assistantTablesUpdatedAt(provisional)
            val stale = cached.isEmpty() || updatedAt <= 0 || now - updatedAt > AssistantAcademicFreshMs
            // 缓存可能是几周前读的空表（那时考试还没排）：教务连着就重新读一次，读不到再退回缓存并标明时间。
            val live = if (stale && sources.jwConnected()) {
                try {
                    sources.fetchAcademic(provisional, exams)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) { null }
            } else null
            return if (live != null) assistantAcademicResult(request, provisional, live, exams, now)
            else assistantAcademicResult(request, provisional, cached, exams, now, updatedAt)
        }
        val current = if (cache.currentAcademicTerm == null &&
            (request.arguments.toolInt("year") == null || request.arguments.toolInt("semester") == null)
        ) sources.currentAcademicTerm() else null
        val term = if (current != null) assistantAcademicTerm(request.arguments, cache.copy(currentAcademicTerm = current), now) else provisional
        val tables = cache.assistantTables(term, exams, now) ?: sources.fetchAcademic(term, exams)
        return assistantAcademicResult(request, term, tables, exams, now)
    }

    private suspend fun ranking(request: ChatEvent): ClientToolResultItem {
        val includeClassAverages = request.arguments.toolBoolean("include_class_averages") == true
        val state = sources.ranking()
        val report = state.report
        if (report == null) {
            sources.maintenance("ranking")?.let { return request.toolError("maintenance", it.take(240)) }
            if (state.needsLogin || !sources.jwConnected() && state.error.isBlank()) {
                return request.toolError("jw_login_required", JwLoginMessage)
            }
            return request.toolError("ranking_unavailable", "暂时没有可用的排名或预警报告，请在成绩页刷新后重试。")
        }
        val batches = assistantRows(report.batches.asSequence().map { batch -> buildJsonObject {
            put("batch_name", batch.name.take(100))
            batch.weightedScore.takeIf(Double::isFinite)?.let { put("weighted_score", it) }
            batch.gpa.takeIf(Double::isFinite)?.let { put("gpa", it) }
            put("weighted_rank", batch.weightedRank)
            put("gpa_rank", batch.gpaRank)
            put("major_total", batch.majorTotal)
            batch.className?.let { put("class_name", it.take(60)) }
            batch.classTotal?.let { put("class_total", it) }
            batch.weightedClassRank?.let { put("weighted_class_rank", it) }
            batch.gpaClassRank?.let { put("gpa_class_rank", it) }
            batch.stats.majorAverage?.takeIf(Double::isFinite)?.let { put("major_avg", it) }
            if (includeClassAverages) put("class_averages", assistantRows(
                batch.stats.classAverages.asSequence().sortedByDescending { it.isMine }.map { item -> buildJsonObject {
                    put("class_name", item.name.take(60))
                    item.avg.takeIf(Double::isFinite)?.let { put("avg", it) }
                    put("count", item.count)
                    put("is_mine", item.isMine)
                } }, 15, 1_100,
            ))
        } }, 10)
        return request.toolResult("专业排名与学业预警", buildJsonObject {
            put("batches", batches)
            put("total_count", report.batches.size)
            if (state.updatedAt > 0) put("updated_at_ms", state.updatedAt)
            report.warning?.let { warning -> put("warning", buildJsonObject {
                put("status", warning.status.take(60))
                warning.publication?.let { put("publication", it.name.take(100)) }
                warning.record?.let { record ->
                    record.failedCredits.takeIf(Double::isFinite)?.let { put("failed_credits", it) }
                    put("warning_level", record.level.take(60))
                }
            }) }
        })
    }
}

internal class AssistantToolSources(
    val timetable: () -> TimetableData,
    val academicCache: () -> JwCache,
    val jwConnected: () -> Boolean,
    val fetchAcademic: suspend (JwAcademicTerm, Boolean) -> List<JwTable>,
    val ranking: suspend () -> RankingState,
    val charging: suspend () -> ChargingSnapshot,
    val maintenance: (String) -> String? = { null },
    val currentAcademicTerm: suspend () -> JwAcademicTerm? = { null },
)

private const val JwLoginMessage = "本机尚未连接教务系统，请先在徐小助中登录教务。"

internal suspend fun <T> readAssistantJw(container: AppContainer, read: suspend (String, JwCredentials?) -> T): T {
    // 学校已经拒绝过保存的密码：AI 一次可能连发好几个教务查询，再自动提交旧密码容易把账号锁住。
    // 和后台检查一样停手，只用现有会话；会话也没了就请用户自己去「我的」重新登录。
    val saved = assistantSavedCredentials(container)
    if (!container.jwClient.hasSession && saved == null) throw JwLoginRequired()
    val base = container.store.current.settings.jwBaseUrl.ifBlank { JwUrl.DEFAULT_BASE_URL }
    return try {
        read(base, saved)
    } catch (e: JwLoginRequired) {
        if (e.rejected) container.jwCache.setLoginRejected(JwLoginMessage)
        else container.jwCache.setSessionExpired(JwLoginMessage)
        throw e
    }
}

/** 密码被学校拒绝后返回 null，AI 工具不再拿它自动登录。 */
internal fun assistantSavedCredentials(container: AppContainer): JwCredentials? =
    if (container.jwCache.current.loginRejected) null else container.jwRunner.credentials()

internal fun isAssistantJwConnected(container: AppContainer): Boolean {
    val cache = container.jwCache.current
    return !cache.sessionExpired && !cache.loginRejected &&
        (container.jwClient.hasSession || container.jwRunner.credentials() != null)
}

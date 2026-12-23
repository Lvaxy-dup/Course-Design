package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.charging.ChargingSnapshot
import com.dshaness.coursetable.data.FriendStore
import com.dshaness.coursetable.data.JwCacheStore
import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.OrgStore
import com.dshaness.coursetable.data.TextFileStore
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.jw.JwLoginRequired
import com.dshaness.coursetable.jw.JwProtocolClient
import com.dshaness.coursetable.jw.JwRoomPlanner
import com.dshaness.coursetable.jw.JwSelectionCourse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Swift 的 TextFileStore.writeText 不抛异常。让 updateConfirmed 只在原子写入成功后发布新课表。
interface IosTimetableStorage : TextFileStore {
    val lastWriteSucceeded: Boolean
}

class IosTimetableFile(private val storage: IosTimetableStorage) : TextFileStore by storage {
    override fun writeText(text: String) {
        storage.writeText(text)
        check(storage.lastWriteSucceeded)
    }
}

/** Swift 只传原始 SSE 中的工具帧。保留 JSON 数字和布尔类型，和 Android 使用同一套参数校验。 */
class IosAssistantCall internal constructor(internal val request: ChatEvent) {
    val callId = request.callId
    val name = request.name
    val label = request.label
    val needsConfirmation = request.requiresConfirmation || name in assistantWriteTools

    fun failure(code: String, message: String) = request.toolError(code, message)
    fun timeout() = failure("tool_timeout", "手机查询超时，请稍后重试。")
    fun unauthorized() = failure("tool_not_authorized", "本次对话未授权使用此手机工具。")

    fun charging(snapshot: ChargingSnapshot): ClientToolResultItem = guarded {
        if (snapshot.refreshedAtEpochMs <= 0) failure("charging_unavailable", "充电桩数据暂时没有查到，请稍后再试。")
        else assistantChargingResult(request, snapshot)
    }

    fun ranking(rowsJson: String): ClientToolResultItem = guarded {
        request.toolResult("专业排名与学业预警", handbookJson.parseToJsonElement(rowsJson) as JsonObject)
    }

    val includeClassAverages: Boolean
        get() = runCatching { request.arguments.toolBoolean("include_class_averages") == true }.getOrDefault(false)

    internal inline fun guarded(block: () -> ClientToolResultItem): ClientToolResultItem = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: JwLoginRequired) {
        failure("jw_login_required", LOGIN_MESSAGE)
    } catch (e: AssistantQueryError) {
        failure(e.code, e.message.orEmpty())
    } catch (_: IllegalArgumentException) {
        failure("invalid_arguments", "查询条件格式或范围有误，请调整后重试。")
    } catch (_: Exception) {
        failure("tool_failed", "手机暂时无法读取查询数据，请稍后重试。")
    }
}

private const val LOGIN_MESSAGE = "本机尚未连接教务系统，请先在徐小助中登录教务。"

/** 一张确认卡绑定一次预检结果，确认时仍由共享层重新检查冲突和课表版本。 */
class IosAssistantEdit internal constructor(
    private val call: IosAssistantCall,
    private val store: TimetableStore,
    private val preview: AssistantEditPreview,
) {
    val ui = (preview as? AssistantEditPreview.Approval)?.ui
    val immediate = (preview as? AssistantEditPreview.Immediate)?.result
    private var changed = false

    /** 返回失败结果，或在落盘成功时返回 null，交给 Swift 刷新本机输出。 */
    fun commit(): ClientToolResultItem? {
        val approval = preview as? AssistantEditPreview.Approval
        return try {
            if (approval == null || changed || !commitAssistantEdit(store, call.request, approval)) {
                call.failure("schedule_changed", "课表在确认期间已变化，请重新提出操作。")
            } else {
                changed = true
                null
            }
        } catch (_: Exception) {
            call.failure("tool_failed", "课表未能保存，请检查本机存储空间后重试。")
        }
    }

    fun savedResult(outputsRefreshed: Boolean): ClientToolResultItem = call.guarded {
        if (!changed || ui == null) return@guarded call.failure("tool_failed", "课表尚未保存。")
        call.request.toolResult("本机课表已更新", buildJsonObject {
            put("changed", true)
            put("course_name", ui.courseName.take(80))
            put("operation", if (call.name == "set_course_reminder") call.name else call.request.arguments.toolString("action"))
            put("outputs_refreshed", outputsRefreshed)
            put("message", if (outputsRefreshed) "已保存并刷新课程提醒和桌面小组件。"
                else "课表已保存，课程提醒或小组件尚未确认刷新。")
        })
    }
}

class IosAssistantTools(
    private val store: TimetableStore,
    private val cache: JwCacheStore,
    private val client: JwProtocolClient,
    private val friends: FriendStore,
    private val orgs: OrgStore,
) {
    fun shortcuts(successfulTools: List<String>): List<AssistantShortcut> =
        successfulTools.map { ChatStep(type = "tool_end", ok = true, name = it) }.assistantShortcuts()

    fun parseCall(json: String): IosAssistantCall? = runCatching {
        val event = handbookJson.decodeFromString(ChatEvent.serializer(), json)
        require(event.type == "tool_request" && event.callId.isNotBlank() && event.callId.length <= 120)
        IosAssistantCall(event)
    }.getOrNull()

    fun context(connected: Boolean): String {
        val data = store.current
        val today = Clock.System.now().toLocalDateTime(assistantTimeZone).date
        return buildJsonObject {
            data.semester.weekOf(today)?.let { put("current_week", it) }
            put("has_timetable", data.hasAssistantTimetable())
            put("jw_logged_in", connected)
            put("has_friends", friends.current.friends.isNotEmpty())
            put("has_orgs", orgs.current.organizations.isNotEmpty())
        }.safeAssistantContext().toString()
    }

    fun payload(results: List<ClientToolResultItem>): String? {
        if (results.size !in 1..8 || results.map { it.callId }.distinct().size != results.size) return null
        val safe = results.map {
            if (it.result?.hasPrivateAssistantKey() == true) {
                ClientToolResultItem(it.callId, error = "private_result", message = "手机查询结果含有无法分享的字段。")
            } else it
        }
        val json = handbookJson.encodeToJsonElement(ToolResultsPayload.serializer(), ToolResultsPayload(safe))
        return json.takeUnless { it.hasPrivateAssistantKey() }?.toString()
    }

    fun prepare(call: IosAssistantCall): IosAssistantEdit = IosAssistantEdit(
        call, store, prepareAssistantEdit(call.request, store.current),
    )

    // Swift 逐个执行调用，启动和停止都在主线程；显式取消可中断等待中的教务请求。
    private var activeQuery: Job? = null
    fun cancelQuery() { activeQuery?.cancel() }

    @Throws(CancellationException::class)
    suspend fun query(
        call: IosAssistantCall, base: String, saved: JwCredentials?, timeoutMs: Long,
    ): ClientToolResultItem = withContext(Dispatchers.Main.immediate) {
        val job = coroutineContext.job
        activeQuery = job
        try {
            withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.Default) {
                    call.guarded { executeQuery(call, base, saved) }
                }
            } ?: call.timeout()
        } finally {
            if (activeQuery === job) activeQuery = null
        }
    }

    private suspend fun executeQuery(
        call: IosAssistantCall, base: String, saved: JwCredentials?,
    ): ClientToolResultItem {
        val request = call.request
        val now = Clock.System.now().toEpochMilliseconds()
        val data = store.current
        return when (call.name) {
            "get_my_courses" -> queryAssistantCourses(request, data, now)
            "get_next_course" -> queryAssistantNextCourse(request, data, now)
            "get_social_availability" -> assistantSocialResult(request, friends.current, orgs.current, data, now)
            "get_grades", "get_exams" -> academic(request, now, base, saved)
            "find_free_rooms" -> readSchool(saved) { rooms(request, base, it, now) }
            "get_teaching_evaluations" -> readSchool(saved) {
                assistantEvaluationResult(request, client.openEvaluation(base, it).courses)
            }
            "query_course_selection" -> readSchool(saved) { selection(request, base, it) }
            else -> call.failure("unknown_tool", "此版本尚未接入这个手机工具。")
        }
    }

    private suspend fun <T> readSchool(saved: JwCredentials?, read: suspend (JwCredentials?) -> T): T {
        val credentials = saved.takeUnless { cache.current.loginRejected }
        if (!client.hasSession && credentials == null) throw JwLoginRequired()
        return try {
            read(credentials)
        } catch (e: JwLoginRequired) {
            if (e.rejected) cache.setLoginRejected(LOGIN_MESSAGE) else cache.setSessionExpired(LOGIN_MESSAGE)
            throw e
        }
    }

    private suspend fun academic(request: ChatEvent, now: Long, base: String, saved: JwCredentials?): ClientToolResultItem {
        val exams = request.name == "get_exams"
        val snapshot = cache.current
        var term = assistantAcademicTerm(request.arguments, snapshot, now)
        var cached = snapshot.assistantTables(term, exams, now)
        if (cached == null && snapshot.currentAcademicTerm == null &&
            (request.arguments.toolInt("year") == null || request.arguments.toolInt("semester") == null)) {
            val current = readSchool(saved) { client.academicOptions(base, it).current }
            term = assistantAcademicTerm(request.arguments, snapshot.copy(currentAcademicTerm = current), now)
            cached = snapshot.assistantTables(term, exams, now)
        }
        val updated = snapshot.assistantTablesUpdatedAt(term)
        val connected = !snapshot.sessionExpired && !snapshot.loginRejected && (client.hasSession || saved != null)
        if (cached == null || connected && (cached.isEmpty() || updated <= 0 || now - updated > AssistantAcademicFreshMs)) {
            try {
                val live = readSchool(saved) { client.tables(base, it, exams, selectedTerm = term) }
                return assistantAcademicResult(request, term, live, exams, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cached == null) throw e
            }
        }
        return assistantAcademicResult(request, term, requireNotNull(cached), exams, now, updated)
    }

    private suspend fun rooms(request: ChatEvent, base: String, saved: JwCredentials?, now: Long): ClientToolResultItem {
        val options = client.roomOptions(base, saved)
        val campus = assistantRoomCampus(request, options)
        val scope = client.roomScope(base, options.selectedTerm, campus, saved)
        val search = assistantRoomSearch(request, scope, store.current, now)
        val first = client.freeRooms(base, search.query, 1, saved)
        val second = if (search.limit > JwRoomPlanner.PAGE_SIZE && first.total > first.rooms.size) {
            client.freeRooms(base, search.query, 2, saved)
        } else null
        return assistantRoomResult(request, search, first, second)
    }

    private suspend fun selection(request: ChatEvent, base: String, saved: JwCredentials?): ClientToolResultItem {
        val context = client.openSelection(base, saved)
        val chosen = if (context.open) client.selectionChosen(context) else emptyList()
        val keyword = request.arguments.toolString("course_query").orEmpty()
        if (!context.open || keyword.isBlank()) {
            return assistantSelectionResult(request, context, chosen, emptyList(), store.current, 0, false)
        }
        val matches = linkedMapOf<String, JwSelectionCourse>()
        var checked = 0
        for (category in context.categories.take(3)) {
            checked++
            for (course in client.selectionCourses(context, category)) {
                if (course.name.contains(keyword, true) || course.code.contains(keyword, true)) {
                    matches.getOrPut(course.id) { course }
                }
            }
            if (matches.size >= 5) break
        }
        val offers = matches.values.take(5).map { AssistantSelectionOffers(it, client.selectionSections(context, it)) }
        return assistantSelectionResult(request, context, chosen, offers, store.current, checked,
            matches.size > offers.size || checked < context.categories.size)
    }
}

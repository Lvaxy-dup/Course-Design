package com.dshaness.coursetable.jw

import com.dshaness.coursetable.crypto.Base64Codec
import com.dshaness.coursetable.crypto.JwRsa
import com.dshaness.coursetable.data.JwAcademicOptions
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.JwSession
import com.dshaness.coursetable.data.JwSessionAction
import com.dshaness.coursetable.data.JwSessionRecovery
import com.dshaness.coursetable.data.JwUrl
import com.dshaness.coursetable.net.JwHttp
import com.dshaness.coursetable.net.JwHttpException
import com.dshaness.coursetable.net.JwHttpTrace
import com.dshaness.coursetable.net.formEncode
import com.dshaness.coursetable.net.parseUrl
import com.dshaness.coursetable.net.sameOrigin
import com.dshaness.coursetable.parse.JwParseResult
import com.dshaness.coursetable.parse.JwProtocolParser
import com.dshaness.coursetable.parse.JwTimetableParser
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 需要重新登录。[rejected] = 学校**明确拒绝**了这次登录（账号密码不对 / 要验证码 / 没填）——
 * 拿同一份密码再试只会离锁号更近，后台检查据此停手；其他情况（会话过期、重登时网络断了、
 * 重登后会话没建立）换个时间再试无妨。
 */
class JwLoginRequired(message: String = "教务会话已过期，请重新登录", val rejected: Boolean = false) : Exception(message)
class JwProtocolException(message: String) : Exception(message)

/**
 * App 内唯一教务 HTTP 会话（:core commonMain，安卓 + iOS 共用）。
 * 密码只在内存中，持久凭据仍由平台 Keystore / Keychain 加密存储。
 * 不设置全局 CookieHandler；切换地址/账号和退出均丢弃旧 Cookie。
 */
class JwProtocolClient(
    private val http: JwHttp,
) {
    constructor() : this(JwHttp())

    private val gate = Mutex()
    private var base = ""
    private var credentials: JwCredentials? = null

    /** 进程内是否已经有一份登录后的身份（没勾「记住」时它就是唯一可用来重登的凭据）。 */
    val hasSession: Boolean get() = credentials != null

    /**
     * 最近一次请求的诊断信息（最终 URL / 状态 / 重定向链 / 参数 / 正文）。
     * 界面上的「诊断信息」优先用 [lastFailure]：成功请求不能盖掉失败证据。
     */
    var lastTrace: JwHttpTrace? = null
        private set

    /** 最近一次**失败**请求（网络错误、非 2xx、或教务回了错误页）的诊断。 */
    var lastFailure: JwHttpTrace? = null
        private set

    /**
     * 最近 [JwDiagnostics.RECORD_LIMIT] 条请求（不可变列表，整体替换，UI 读到的一定是完整快照）。
     * 导出诊断包时按「最新在前」写出去。
     */
    private var records: List<JwHttpTrace> = emptyList()

    /** 响应体脱敏时要抹掉的已知敏感值（登录账号等）；不参与任何持久化。 */
    private var redactions: List<String> = emptyList()

    /** 从页面里解析到的 CSRF 令牌（登录页 / 成绩页 / 考试页 / 课表页）；登录、换地址时清空。 */
    private var activeCsrf = ""

    /** 各功能页的地址与令牌：查询时用页面地址做 Referer，并带上该页解析出的令牌。 */
    private val pageContexts = mutableMapOf<String, PageContext>()
    private var selectionEpoch = 0L
    private var selectionContext: JwSelectionContext? = null
    private var evaluationWorkspace: JwEvaluationWorkspace? = null
    private val evaluationForms = mutableMapOf<String, JwEvaluationForm>()
    private val evaluationUncertain = mutableSetOf<String>()

    private suspend fun roomExchange(path: String, fields: List<Pair<String, String>>? = null): Reply {
        val reply = request(path, fields, referer = JwUrl.resolve(base, JwRoomParser.INDEX), ajax = path != JwRoomParser.INDEX, sensitive = true)
        expired(reply)
        return reply
    }

    private suspend fun fetchRoomOptions(): JwRoomOptions {
        val reply = roomExchange(JwRoomParser.INDEX)
        rememberPage(JwRoomParser.INDEX, reply)
        return JwRoomParser.options(reply.text)
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun roomOptions(baseUrl: String, saved: JwCredentials?): JwRoomOptions = locked {
        selectBase(baseUrl)
        protected(saved, null) { fetchRoomOptions() }
    }

    private suspend fun fetchRoomScope(options: JwRoomOptions, term: String, campus: String): JwRoomScope {
        if (options.terms.none { it.id == term } || options.campuses.none { it.id == campus })
            throw JwProtocolException("学校学期或校区已变化，请重新读取")
        val parts = term.split('-')
        if (parts.size != 2) throw JwProtocolException("学校学期格式需要适配")
        val fields = listOf("xnm" to parts[0], "xqm" to parts[1], "xqh_id" to campus)
        val termData = if (term == options.selectedTerm) null else {
            JwRoomParser.json(roomExchange(JwRoomParser.TERM, fields + ("flag" to "0")).text) as? JsonObject
                ?: throw JwProtocolException("尚未读取到所选学期周次")
        }
        val suffix = (fields + ("gnmkdm" to "N2155")).joinToString("&") { formEncode(it.first) + "=" + formEncode(it.second) }
        val dynamic = JwRoomParser.json(roomExchange(JwRoomParser.PERIODS + "?" + suffix).text) as? JsonObject
            ?: throw JwProtocolException("未读取到校区楼宇和节次")
        return JwRoomParser.scope(options, term, campus, dynamic, termData)
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun roomScope(baseUrl: String, term: String, campus: String, saved: JwCredentials?): JwRoomScope = locked {
        selectBase(baseUrl)
        protected(saved, null) { fetchRoomScope(fetchRoomOptions(), term, campus) }
    }

    private suspend fun fetchRoomSubcategories(category: String): List<JwRoomOption> {
        if (category.isEmpty()) return emptyList()
        return JwRoomParser.choices(JwRoomParser.json(roomExchange(JwRoomParser.SUBCATEGORIES +
            "?sscdlb_id=" + formEncode(category) + "&cdyysfkj=1&gnmkdm=N2155").text), "CDLB_ID", "CDLBMC")
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun roomSubcategories(baseUrl: String, category: String, saved: JwCredentials?): List<JwRoomOption> = locked {
        selectBase(baseUrl)
        protected(saved, null) {
            val options = fetchRoomOptions()
            if (category.isNotEmpty() && options.categories.none { it.id == category }) throw JwProtocolException("教室类别已变化，请重新读取")
            fetchRoomSubcategories(category)
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun freeRooms(baseUrl: String, query: JwRoomQuery, page: Int, saved: JwCredentials?): JwRoomPage = locked {
        selectBase(baseUrl)
        JwRoomRules.validation(query).takeIf { it.isNotBlank() }?.let { throw JwProtocolException(it) }
        protected(saved, null) {
            val options = fetchRoomOptions()
            val scope = fetchRoomScope(options, query.termId, query.campusId)
            val categories = if (query.subcategory.isNotEmpty()) fetchRoomSubcategories(query.category) else emptyList()
            val fields = JwRoomParser.fields(query, scope, options.fields, categories, page)
            JwRoomParser.page(roomExchange(JwRoomParser.QUERY, fields).text, page, query.campusId)
        }
    }

    private suspend fun evaluationExchange(path: String, fields: List<Pair<String, String>>? = null): Reply {
        val reply = request(path, fields, referer = JwUrl.resolve(base, JwEvaluationParser.INDEX), ajax = fields != null, sensitive = true,
            followRedirects = path != JwEvaluationParser.SAVE && path != JwEvaluationParser.SUBMIT)
        expired(reply)
        return reply
    }

    private fun checkEvaluation(workspace: JwEvaluationWorkspace) {
        if (workspace !== evaluationWorkspace || workspace.epoch != selectionEpoch)
            throw JwLoginRequired("账号或会话已变化，请重新读取评教课程")
    }

    private suspend fun fetchEvaluationCourses(): List<JwEvaluationCourse> {
        val rows = linkedMapOf<String, JwEvaluationCourse>()
        for (page in 1..20) {
            val (courses, total) = JwEvaluationParser.rows(evaluationExchange(JwEvaluationParser.LIST, listOf(
                "_search" to "false", "queryModel.showCount" to "50", "queryModel.currentPage" to page.toString(),
                "queryModel.sortName" to "kcmc,jzgmc", "queryModel.sortOrder" to "asc", "time" to "0",
            )).text)
            if (courses.any { rows.containsKey(it.key) } || courses.distinctBy { it.key }.size != courses.size)
                throw JwProtocolException("学校评教列表分页重复，请通过学校网页核对")
            courses.forEach { rows[it.key] = it }
            if (total != null && rows.size >= total) return rows.values.toList()
            if (courses.size < 50) {
                if (total != null && rows.size < total) throw JwProtocolException("评教课程列表不完整，请重新读取")
                return rows.values.toList()
            }
        }
        throw JwProtocolException("评教课程过多，请通过学校网页完成")
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun openEvaluation(baseUrl: String, saved: JwCredentials?): JwEvaluationWorkspace = locked {
        selectBase(baseUrl)
        evaluationWorkspace = null
        evaluationForms.clear()
        evaluationUncertain.clear()
        protected(saved, null) {
            val page = evaluationExchange(JwEvaluationParser.INDEX)
            rememberPage(JwEvaluationParser.INDEX, page)
            JwEvaluationWorkspace(selectionEpoch, fetchEvaluationCourses())
        }.also { evaluationWorkspace = it }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun evaluationQuestions(workspace: JwEvaluationWorkspace, course: JwEvaluationCourse): JwEvaluationForm = locked {
        checkEvaluation(workspace)
        if (workspace.courses.none { it.key == course.key }) throw JwProtocolException("请重新选择评教课程")
        val current = fetchEvaluationCourses().singleOrNull { it.key == course.key }
            ?: throw JwProtocolException("该课程已不在当前评教列表，请重新读取")
        if (current.submitted || current.fields["fqpjzt"] == "1") throw JwProtocolException("该课程已提交或已放弃评价，请重新读取状态")
        JwEvaluationParser.questionnaire(current, evaluationExchange(JwEvaluationParser.DISPLAY, current.fields.toList()).text)
            .also { evaluationForms[course.key] = it }
    }

    /** 仅在用户确认后写一次；写入与结果核实不自动登录、不重放。 */
    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun saveEvaluation(
        workspace: JwEvaluationWorkspace, form: JwEvaluationForm, answers: Map<String, String>, comment: String, submit: Boolean,
    ): JwEvaluationResult = locked {
        checkEvaluation(workspace)
        val key = form.course.key
        if (evaluationForms[key] !== form) throw JwProtocolException("问卷已更新，请重新打开课程")
        if (key in evaluationUncertain) throw JwProtocolException("上次结果待核实，请先重新读取学校状态")
        val fields = JwEvaluationParser.form(form, answers, comment, submit)
        val current = fetchEvaluationCourses().singleOrNull { it.key == key }
            ?: throw JwProtocolException("该课程已不在当前评教列表，请重新读取")
        if (current.submitted) return@locked JwEvaluationResult(true, false, "学校已确认该课程提交完成")
        if (current.fields["fqpjzt"] == "1") throw JwProtocolException("该课程已放弃评价，请重新读取")
        val fresh = JwEvaluationParser.questionnaire(current, evaluationExchange(JwEvaluationParser.DISPLAY, current.fields.toList()).text)
        if (form.signature != fresh.signature || form.fields != fresh.fields)
            throw JwProtocolException("学校问卷或保存记录已变化，请重新打开课程后检查")
        // 发出写请求前标记，任何超时、取消、无法识别的响应都不能自动重试。
        evaluationUncertain += key
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            try {
                val response = evaluationExchange(if (submit) JwEvaluationParser.SUBMIT else JwEvaluationParser.SAVE, fields)
                if (!JwEvaluationParser.accepted(response.text))
                    return@withContext JwEvaluationResult(false, true, "学校未返回明确成功结果，请重新读取状态或到学校网页核实")
                val updated = fetchEvaluationCourses().singleOrNull { it.key == key }
                val confirmed = if (submit) updated?.submitted == true else updated != null && updated.fields["tjzt"] == "0" && run {
                    val saved = JwEvaluationParser.questionnaire(updated, evaluationExchange(JwEvaluationParser.DISPLAY, updated.fields.toList()).text)
                    saved.questions.all { it.initial == answers[it.key].orEmpty() } && (!form.commentEnabled || saved.comment == comment)
                }
                if (confirmed) {
                    evaluationUncertain.remove(key)
                    evaluationForms.remove(key)
                }
                JwEvaluationResult(confirmed, !confirmed, when {
                    !confirmed -> "学校提示成功，结果尚未核实，请重新读取状态"
                    submit -> "已提交，并核实学校状态"
                    else -> "已保存，并核实填写内容；尚未最终提交"
                })
            } catch (_: Exception) {
                JwEvaluationResult(false, true, "本次结果待核实，请重新读取状态或到学校网页检查后再操作")
            }
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun openSelection(baseUrl: String, saved: JwCredentials?): JwSelectionContext = locked {
        selectBase(baseUrl)
        protected(saved, null) {
            val reply = selectionExchange(JwSelectionParser.INDEX)
            rememberPage(JwSelectionParser.INDEX, reply)
            JwSelectionParser.context(reply.text, selectionEpoch)
        }.also { selectionContext = it }
    }

    private fun checkSelection(context: JwSelectionContext) {
        if (context !== selectionContext || context.epoch != selectionEpoch || credentials == null) throw JwLoginRequired("账号或会话已变化，请重新读取选课条件")
        if (!context.open) throw JwProtocolException(context.message)
    }

    private suspend fun selectionExchange(path: String, fields: List<Pair<String, String>>? = null): Reply {
        val reply = request(path, fields, referer = JwUrl.resolve(base, JwSelectionParser.INDEX), ajax = fields != null, sensitive = true)
        expired(reply)
        return reply
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun selectionCourses(context: JwSelectionContext, category: JwSelectionCategory): List<JwSelectionCourse> = locked {
        checkSelection(context)
        if (category !in context.categories) throw JwProtocolException("课程类别已失效，请重新读取")
        val display = selectionExchange(JwSelectionParser.path(JwSelectionParser.DISPLAY), JwSelectionParser.form(category.fields, mapOf("kspage" to "0", "jspage" to "0"))).text
        val f = JwSelectionParser.merge(context, category, display)
        // 正方的课程列表通常「一个教学班一行」：同一门课开几个班就出现几次，按课程编号合并。
        // 只有整页都是已经见过的行，才当作学校重复返回同一页，避免无限翻页。
        val courses = LinkedHashMap<String, JwSelectionCourse>()
        val sections = mutableMapOf<String, MutableSet<String>>()
        val seenRows = mutableSetOf<String>()
        for (page in 0 until 20) {
            val rows = JwSelectionParser.rows(selectionExchange(JwSelectionParser.path(JwSelectionParser.COURSES),
                JwSelectionParser.form(f, mapOf("kspage" to (page * 50 + 1).toString(), "jspage" to ((page + 1) * 50).toString()))).text)
            var fresh = 0
            for (row in rows) {
                val course = JwSelectionParser.course(row, category, f)
                val section = JwSelectionParser.rowSection(row)
                if (seenRows.add(course.id + "|" + section)) fresh++
                courses.getOrPut(course.id) { course }
                if (section.isNotBlank()) sections.getOrPut(course.id) { mutableSetOf() } += section
            }
            if (rows.isNotEmpty() && fresh == 0) throw JwProtocolException("学校重复返回同一页，未显示不完整列表")
            if (rows.size < 50) return@locked courses.values.map { it.copy(sections = sections[it.id]?.size ?: 0) }
        }
        throw JwProtocolException("课程超过查询上限，请使用学校选课页面查询；未显示不完整列表")
    }

    private suspend fun selectionOffers(context: JwSelectionContext, course: JwSelectionCourse): List<JwSelectionOffer> {
        checkSelection(context)
        val reply = selectionExchange(JwSelectionParser.path(JwSelectionParser.SECTIONS),
            JwSelectionParser.form(course.fields, mapOf("kch_id" to course.id)))
        if (reply.text.trim() in setOf("0", "\"0\"")) return emptyList()
        return JwSelectionParser.rows(reply.text).map { JwSelectionParser.offer(it, course) }.also { offers ->
            if (offers.map { it.id }.distinct().size != offers.size) throw JwProtocolException("教学班编号重复，无法准确选课")
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun selectionSections(context: JwSelectionContext, course: JwSelectionCourse): List<JwSelectionOffer> = locked {
        selectionOffers(context, course)
    }

    /** 学校「已选课程」（只读）。用于学分合计与冲突提醒；读不到时由界面提示，不影响选课。 */
    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun selectionChosen(context: JwSelectionContext): List<JwSelectionChosen> = locked {
        checkSelection(context)
        JwSelectionParser.rows(selectionExchange(JwSelectionParser.path(JwSelectionParser.SELECTED), JwSelectionParser.form(context.fields)).text)
            .mapNotNull(JwSelectionParser::chosen).distinctBy { it.courseId + "|" + it.offerId }
    }

    /** 单个教学班提交，等同只有一个志愿的 [enrollChoices]。 */
    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun enrollSelection(context: JwSelectionContext, offer: JwSelectionOffer, permit: JwSelectionPermit? = null): JwSelectionResult =
        enrollChoices(context, listOf(offer), permit).result

    /**
     * 按志愿顺序选同一门课的教学班（1–[JwSelectionPolicy.MAX_CHOICES] 个）。
     *
     * 每次只做一遍预检：刷新选课页 → 查已选 → 查这门课的教学班；然后从第一志愿往下，找第一个
     * 「还在列表里、没显示满员、老师时间地点没变」的班提交。学校回「已满」才接着试下一个志愿，
     * 其他拒绝、结果不明都立即返回，由界面停下。一门课一轮最多提交志愿个数次，正常只有一次。
     *
     * 写操作故意不走 protected()：会话过期不自动重登、不重放 POST。
     */
    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun enrollChoices(context: JwSelectionContext, choices: List<JwSelectionOffer>, permit: JwSelectionPermit? = null): JwSelectionAttempt = locked {
        if (choices.isEmpty() || choices.size > JwSelectionPolicy.MAX_CHOICES ||
            choices.map { it.courseId }.distinct().size != 1 || choices.map { it.id }.distinct().size != choices.size)
            throw JwProtocolException("志愿设置不正确：同一门课 1–${JwSelectionPolicy.MAX_CHOICES} 个不同的教学班")
        checkSelection(context)
        val course = choices.first().course
        val freshPage = selectionExchange(JwSelectionParser.INDEX)
        rememberPage(JwSelectionParser.INDEX, freshPage)
        val current = JwSelectionParser.context(freshPage.text, selectionEpoch)
        if (!current.open || current.categories.none { it.key == course.category.key } ||
            current.fields["xkxnm"] != context.fields["xkxnm"] || current.fields["xkxqm"] != context.fields["xkxqm"])
            throw JwProtocolException("选课时间或轮次已变化，请重新读取条件")
        val chosenRows = selectedRows(context)
        choices.firstOrNull { choice -> chosenRows.any { JwSelectionParser.matches(it, choice) } }?.let {
            return@locked JwSelectionAttempt(it, JwSelectionResult(true, false, false, "已在学校的已选列表中确认，无需重复提交"))
        }
        if (chosenRows.any { JwSelectionParser.sameCourse(it, course) })
            return@locked JwSelectionAttempt(null, JwSelectionResult(false, false, false, "学校已选里已有这门课的其他教学班，未提交；要换班请到学校选课页面操作"))
        // 正方在教学班满员 / 限选时，详情里常常直接不给这个班（或整门课回 "0"），按「等空位」处理。
        val freshList = selectionOffers(context, course)
        var lastFull: JwSelectionAttempt? = null
        for ((index, choice) in choices.withIndex()) {
            val fresh = freshList.singleOrNull { it.id == choice.id } ?: continue
            if (fresh.teacher != choice.teacher || fresh.schedule != choice.schedule || fresh.location != choice.location)
                return@locked JwSelectionAttempt(choice, JwSelectionResult(false, false, false,
                    (if (choices.size > 1) "第 ${index + 1} 志愿" else "教学班") + "的老师、时间或地点已变化，请重新确认"))
            if (fresh.remaining == 0) continue // 学校显示已满：不提交，看下一个志愿
            if (permit?.active == false) return@locked JwSelectionAttempt(null, JwSelectionResult(false, false, false, "已停止，未提交"))
            val result = submitSection(context, choice, fresh)
            if (!result.retryable) return@locked JwSelectionAttempt(choice, result)
            lastFull = JwSelectionAttempt(choice, result)
        }
        lastFull ?: JwSelectionAttempt(null, JwSelectionResult(false, true, false,
            if (choices.size == 1) "目标教学班暂时不在可选列表或已满，继续等空位；不会改选别的班"
            else "${choices.size} 个志愿都满了或暂不可选，继续等空位"))
    }

    private suspend fun selectedRows(context: JwSelectionContext) =
        JwSelectionParser.rows(selectionExchange(JwSelectionParser.path(JwSelectionParser.SELECTED), JwSelectionParser.form(context.fields)).text)

    /** 真正的一次写：只用学校返回的参数和凭据，提交后再查已选列表核实。 */
    private suspend fun submitSection(context: JwSelectionContext, offer: JwSelectionOffer, fresh: JwSelectionOffer): JwSelectionResult {
        val opaque = fresh.fields["do_jxb_id"].orEmpty()
        if (opaque.isBlank()) throw JwProtocolException("学校未返回选课凭据，未提交选课")
        val fields = offer.course.fields + fresh.fields.filterKeys { it !in setOf("xkkz_id", "xkkz_xh") }
        // Only server-returned values; never invent rwlx/xklc or grade/year/category defaults.
        val required = listOf("rwlx", "xklc", "xkxnm", "xkxqm", "kklxdm", "njdm_id", "zyh_id")
        if (required.any { fields[it].isNullOrBlank() }) throw JwProtocolException("学校返回的选课参数不完整，未提交选课")
        val submitKeys = ("rwlx rlkz cdrlkz rlzlkz sxbj xxkbj qz cxbj njdm_id zyh_id kklxdm xklc xkxnm xkxqm jcxx_id xkly sfkxq xkkz_id xkkz_xh").split(' ').toSet()
        // kcmc 与学校页面一致：「(课程号)课程名 - 2 学分」，课程号用纯数字 kch，学分去掉多余的 .0
        val credits = offer.credits.trim().replace(Regex("""\.0+$"""), "")
        val form = fields.filterKeys { it in submitKeys }.toList() + listOf("jxb_ids" to opaque, "kch_id" to offer.course.id,
            "kcmc" to "(${offer.course.code})${offer.name} - $credits 学分")
        val response = try {
            JwSelectionParser.json(selectionExchange(JwSelectionParser.path(JwSelectionParser.SUBMIT), form).text) as? kotlinx.serialization.json.JsonObject
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            return JwSelectionResult(false, false, true, "提交结果待核实，请到学校已选列表确认；自动尝试已停止，不会重复提交")
        }
        val flag = (response?.get("flag") as? JsonPrimitive)?.contentOrNull
        val message = JwSelectionParser.text((response?.get("msg") as? JsonPrimitive)?.contentOrNull.orEmpty()).take(200)
        if (flag != "1") {
            if (flag !in setOf("0", "-1")) return JwSelectionResult(false, false, true, "学校返回的提交结果无法识别，请到已选列表核实")
            val full = message.contains("已满") || message.contains("人数已达") || message.contains("无余量")
            return JwSelectionResult(false, full, false, message.ifBlank { "学校未接受本次选课，已停止尝试" })
        }
        return try {
            if (selectedRows(context).any { JwSelectionParser.matches(it, offer) }) JwSelectionResult(true, false, false, "选课成功，已核实学校已选列表")
            else JwSelectionResult(false, false, true, "学校提示成功，但已选列表尚未确认，请手动核实；不会重复提交")
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            JwSelectionResult(false, false, true, "学校提示成功，结果核实失败，请手动查看已选列表；不会重复提交")
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun login(baseUrl: String, username: String, password: String) = locked {
        selectBase(baseUrl)
        credentials = null
        http.cookies.clear()
        clearCsrf()
        resetDiagnosticsLocked()
        authenticate(JwCredentials(username.trim(), password, base))
    }

    suspend fun clear() = locked {
        http.cookies.clear()
        credentials = null
        base = ""
        clearCsrf()
        redactions = emptyList()
        resetDiagnosticsLocked()
    }

    /**
     * [recovery] 由调用方在一次刷新 / 同步里共用一份，保证整次读取**最多自动重登一次**
     * （:core 的 JwSessionRecovery 节流语义，正方会锁账号）；不传就按「这一次请求」判定。
     */
    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun html(baseUrl: String, path: String, saved: JwCredentials?, recovery: JwSessionRecovery? = null): String = locked {
        selectBase(baseUrl)
        protected(saved, recovery) { fetchPage(path) }.text
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun timetable(baseUrl: String, saved: JwCredentials?, recovery: JwSessionRecovery? = null): String = locked {
        fetchTimetable(baseUrl, saved, recovery).raw
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun personalTimetable(
        baseUrl: String,
        saved: JwCredentials?,
        recovery: JwSessionRecovery?,
        readCalendar: Boolean,
    ): JwParseResult = locked {
        val (_, data, term) = fetchTimetable(baseUrl, saved, recovery)
        val parsed = JwTimetableParser.parse(data)
        if (!readCalendar || parsed.courses.isEmpty()) return@locked parsed
        val start = JwSchoolCalendar.startDateOrNull(data)
            ?: term?.let { withTimeoutOrNull(6_000) { personalClassStartDate(data, it) } }
        parsed.copy(schoolStartDate = start)
    }

    private data class TimetableReply(val raw: String, val data: JsonObject, val term: JwAcademicTerm?)

    private suspend fun fetchTimetable(
        baseUrl: String,
        saved: JwCredentials?,
        recovery: JwSessionRecovery?,
    ): TimetableReply {
        selectBase(baseUrl)
        val result = protected(saved, recovery) {
            val page = fetchPage(TIMETABLE_PAGE)
            expired(page)
            val (year, term) = semester(page.text)
            // 查询接口带上课表页解析到的令牌；Referer 也用课表页，不再一律用登录页。
            val context = pageContext(TIMETABLE_PAGE)
            request(
                TIMETABLE_API,
                listOf("xnm" to year, "xqm" to term, "kzlx" to "ck"),
                referer = context.url,
                csrf = context.token,
                note = context.describe("课表查询页"),
            ).also(::expired) to JwAcademicTerm.fromSchool(year, term)
        }
        val (reply, term) = result
        val raw = reply.text
        val data = try {
            JwProtocolParser.page(raw)
        } catch (e: JwProtocolException) {
            markFailure(reply.trace, e.message ?: "课表接口返回的不是数据页")
            throw e
        }
        if (!data.containsKey("kbList")) {
            markFailure(reply.trace, "课表接口没有返回 kbList 字段")
            throw JwProtocolException("课表接口未返回课程数据，未改动现有课表")
        }
        return TimetableReply(raw, data, term)
    }

    private suspend fun personalClassStartDate(data: JsonObject, term: JwAcademicTerm): String? {
        val student = data["xsxx"] as? JsonObject ?: return null
        fun studentField(name: String) = (student[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val grade = studentField("NJDM_ID")
        val major = studentField("ZYH_ID")
        val name = studentField("BJMC")
        if (grade.isBlank() || major.isBlank() || name.isBlank()) return null
        val query = JwClassQuery(term.year, term.semester, grade, studentField("JG_ID"), major, studentField("XQH_ID"))
        // 临时补查只读校历，使用当前会话，不因失败再次提交密码。
        val previousFailure = lastFailure
        return try {
            val matches = fetchClassChoices(query, "/xtgl/comm_cxBjdmList.html", "bh_id", "bj")
                .filter { it.label.trim() == name }.distinctBy { it.id }
            val classId = matches.singleOrNull()?.id ?: return null
            val (_, raw) = fetchClassTimetable(query, classId, maxPages = 1)
            JwSchoolCalendar.startDateOrNull(JwProtocolParser.page(raw))
        } catch (_: JwLoginRequired) {
            null
        } catch (_: JwProtocolException) {
            null
        } catch (_: JwHttpException) {
            null
        } catch (_: SerializationException) {
            null
        } finally {
            lastFailure = previousFailure
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun academicOptions(baseUrl: String, saved: JwCredentials?, recovery: JwSessionRecovery? = null): JwAcademicOptions = locked {
        selectBase(baseUrl)
        val page = protected(saved, recovery) { fetchPage(TIMETABLE_PAGE) }
        val (year, term) = semester(page.text)
        val current = JwAcademicTerm.fromSchool(year, term) ?: throw JwProtocolException("学校返回了无法识别的学年学期")
        val years = JwProtocolParser.optionValues(page.text, "xnm").mapNotNull { it.toIntOrNull() }
            .filter { it in 1900..2200 }.plus(current.year).distinct().sortedDescending()
        JwAcademicOptions(current, years)
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun classOptions(baseUrl: String, saved: JwCredentials?): JwClassOptions = locked {
        selectBase(baseUrl)
        protected(saved, null) {
            val page = fetchPage(CLASS_PAGE)
            expired(page)
            JwClassTimetableParser.options(page.text)
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun classMajors(baseUrl: String, query: JwClassQuery, saved: JwCredentials?): List<JwClassOption> =
        classChoices(baseUrl, query, saved, "/xtgl/comm_cxZydmList.html", "zyh_id", "zymc")

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun classNames(baseUrl: String, query: JwClassQuery, saved: JwCredentials?): List<JwClassOption> =
        classChoices(baseUrl, query, saved, "/xtgl/comm_cxBjdmList.html", "bh_id", "bj")

    private suspend fun classChoices(baseUrl: String, query: JwClassQuery, saved: JwCredentials?, path: String, id: String, label: String): List<JwClassOption> = locked {
        selectBase(baseUrl)
        protected(saved, null) { fetchClassChoices(query, path, id, label) }
    }

    private suspend fun fetchClassChoices(query: JwClassQuery, path: String, id: String, label: String): List<JwClassOption> {
        val context = ensurePage(CLASS_PAGE)
        // 下拉联动接口在抓包中为 GET。院系/年级/专业都来自学校返回值。
        val fields = query.fields().filter { it.first in setOf("jg_id", "zyh_id", "njdm_id") }
        val suffix = (fields + ("gnmkdm" to "N214505")).joinToString("&") { formEncode(it.first) + "=" + formEncode(it.second) }
        val response = request("$path?$suffix", referer = context.url, csrf = context.token, ajax = true)
        expired(response)
        return JwClassTimetableParser.choices(response.text, id, label)
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun classSchedule(baseUrl: String, query: JwClassQuery, classId: String, saved: JwCredentials?): JwClassSchedule = locked {
        if (classId.isBlank()) throw JwProtocolException("请先选择班级")
        selectBase(baseUrl)
        protected(saved, null) {
            val (className, raw) = fetchClassTimetable(query, classId, maxPages = 100)
            JwClassTimetableParser.schedule(raw, classId, className, query.term)
        }
    }

    private suspend fun fetchClassTimetable(query: JwClassQuery, classId: String, maxPages: Int): Pair<String, String> {
        val context = ensurePage(CLASS_PAGE)
        val filters = query.fields() + listOf("bh_id" to classId, "sfcxxqh" to "1", "_search" to "false",
            "queryModel.showCount" to "100", "queryModel.sortName" to " ", "queryModel.sortOrder" to "asc", "time" to "0")
        var selected: JsonObject? = null
        var page = 1
        while (selected == null) {
            val reply = request(CLASS_LIST, filters + ("queryModel.currentPage" to page.toString()), context.url, context.token, ajax = true)
            expired(reply)
            val data = JwProtocolParser.page(reply.text)
            val rows = (data["items"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it as? JsonObject }
                ?: throw JwProtocolException("学校没有返回班级查询结果")
            fun JsonObject.field(key: String) = (get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
            selected = rows.firstOrNull { it.field("bh_id") == classId && it.field("xnm") == query.year.toString() && it.field("xqm") == query.term.schoolTerm }
            val total = (data["totalPage"] as? JsonPrimitive)?.content?.toIntOrNull()
            if (selected != null || rows.isEmpty() || (total != null && page >= total) || (total == null && rows.size < 100)) break
            if (++page > maxPages) throw JwProtocolException("班级查询页数过多，请缩小筛选范围")
        }
        val row = selected ?: throw JwProtocolException("该班级本学期没有可查询课表，或当前账号无查询权限")
        fun value(key: String) = (row[key] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val className = value("bj").ifBlank { value("bjmc") }
        if (className.isBlank()) throw JwProtocolException("学校未返回班级名称，未保存")
        // 只带查询所需字段，不复制响应中的教师联系方式、userModel 等对象。
        val keys = listOf("xnm", "xqm", "xnmc", "xqmmc", "xqh_id", "njdm_id", "zyh_id", "bh_id",
            "tjkbzdm", "tjkbzxsdm", "zymc", "jgmc", "njmc", "bj", "xkrs", "bh")
        val form = keys.map { it to value(it) } + listOf("jsxm" to "", "lxdh" to "", "zs" to "", "zxszjjs" to "false",
            "akcxqjchb" to "false", "xsdm" to "", "kclxdm" to "", "kclbdm" to "", "kbsjlyqz" to "", "yf" to "", "kzlx" to "ck", "sfcxxqh" to "1")
        val reply = request(CLASS_API, form, context.url, context.token, ajax = true)
        expired(reply)
        return className to reply.text
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun tables(
        baseUrl: String,
        saved: JwCredentials?,
        exams: Boolean,
        selectedTerm: JwAcademicTerm? = null,
        recovery: JwSessionRecovery? = null,
    ): List<com.dshaness.coursetable.data.JwTable> = locked {
        selectBase(baseUrl)
        protected(saved, recovery) {
            val (year, term) = if (selectedTerm != null) selectedTerm.year.toString() to selectedTerm.schoolTerm else {
                val page = fetchPage(TIMETABLE_PAGE)
                expired(page)
                semester(page.text)
            }
            // 成绩/考试查询页先 GET 一次取 CSRF 令牌；同一次会话里缓存，翻页/刷新不重复请求页面。
            val pagePath = if (exams) EXAMS_PAGE else GRADES_PAGE
            val pageLabel = if (exams) "考试查询页" else "成绩查询页"
            val context = ensurePage(pagePath)
            val items = mutableListOf<JsonObject>()
            var currentPage = 1
            while (true) {
                val response = request(
                    if (exams) EXAMS_API else GRADES_API,
                    listOf(
                        "xnm" to year, "xqm" to term, "_search" to "false", "nd" to Clock.System.now().toEpochMilliseconds().toString(),
                        "queryModel.showCount" to "100", "queryModel.currentPage" to currentPage.toString(),
                        "queryModel.sortName" to "", "queryModel.sortOrder" to "asc", "time" to "0",
                    ),
                    referer = context.url,
                    csrf = context.token,
                    note = context.describe(pageLabel),
                )
                expired(response)
                val data = try {
                    JwProtocolParser.page(response.text)
                } catch (e: JwProtocolException) {
                    // 这里就是用户真机上那张 2204 字节「错误提示」页的落点：
                    // 把这次请求的最终 URL / 参数 / CSRF / 正文记成失败，界面才能给出证据。
                    markFailure(response.trace, e.message ?: "教务返回的不是数据页")
                    throw e
                }
                val rows = JwProtocolParser.rows(data)
                items += rows
                val totalPages = data["totalPage"]?.jsonPrimitive?.content?.toIntOrNull()
                if (rows.isEmpty() || (totalPages != null && currentPage >= totalPages) || (totalPages == null && rows.size < 100)) break
                if (++currentPage > 100) throw JwProtocolException("教务返回的页数过多，未覆盖已有缓存")
            }
            listOf(if (exams) JwProtocolParser.exams(items) else JwProtocolParser.grades(items))
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun photo(baseUrl: String, path: String, saved: JwCredentials?, recovery: JwSessionRecovery? = null): String = locked {
        selectBase(baseUrl)
        val response = protected(saved, recovery) { request(path, referer = menuUrl()) }
        if (!response.contentType.startsWith("image/")) throw JwProtocolException("照片接口未返回图片")
        Base64Codec.encode(response.body)
    }

    /** 仅供尚未原生化的交互网页使用。登录与 Cookie 仍由本协议层建立。 */
    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun browserCookies(baseUrl: String, path: String, saved: JwCredentials?, recovery: JwSessionRecovery? = null): List<Pair<String, String>> = locked {
        selectBase(baseUrl)
        protected(saved, recovery) { request(path, referer = menuUrl()) }
        val now = Clock.System.now().toEpochMilliseconds()
        http.cookies.all(now).map { cookie ->
            base to cookie.asSetCookieFor(base)
        }
    }

    suspend fun acceptBrowserCookies(baseUrl: String, pageUrl: String, header: String) = locked {
        if (base != JwUrl.normalizeBase(baseUrl) || credentials == null || !sameOrigin(base, pageUrl)) return@locked
        http.cookies.storeRawHeader(header, pageUrl, defaultPath = "/jwglxt")
    }

    /**
     * 开始一次用户可见的读取（刷新 / 查成绩 / 登录后初始化）前清空诊断。
     * 一次刷新里会计很多条请求，界面要看到的是**这次刷新**的完整链路，不是上次的残留。
     */
    suspend fun resetDiagnostics() = gate.withLock { resetDiagnosticsLocked() }

    /**
     * 界面「诊断信息」的正文：优先给最近一次失败请求，没有失败就给最近一次请求。
     * 这里不抛异常，也不发请求——纯读内存，给 Compose / SwiftUI 直接显示。
     */
    fun diagnosticsText(): String {
        // 先找成绩/考试查询的失败：一次「我的」刷新里后面可能还有头像等请求失败，
        // 用户要看的仍然是成绩/考试那张错误页。没有再退回最近一次失败 / 最近一次请求。
        val dataFailure = records.lastOrNull { trace ->
            trace.failed && (trace.requestUrl.contains("/cjcx/") || trace.requestUrl.contains("/kscx/"))
        }
        val trace = dataFailure ?: lastFailure ?: lastTrace ?: records.lastOrNull()
        return if (trace == null) "还没有教务请求记录。" else JwDiagnostics.describe(trace)
    }

    /**
     * 「导出诊断包」的正文：最近 [JwDiagnostics.RECORD_LIMIT] 条请求（最新在前），
     * 加上平台传进来的应用/系统信息。不含账号、密码、Cookie 值。
     */
    fun diagnosticsBundleText(extraLines: List<String>): String {
        val head = listOf("教务地址：" + base.ifBlank { "（还没设置）" })
        return JwDiagnostics.bundle(records, head + extraLines)
    }

    private fun resetDiagnosticsLocked() {
        records = emptyList()
        lastTrace = null
        lastFailure = null
    }

    private suspend fun <T> locked(block: suspend () -> T): T = gate.withLock {
        lastTrace = null
        currentCoroutineContext().ensureActive()
        block()
    }

    private fun selectBase(value: String) {
        val normalized = JwUrl.normalizeBase(value)
        val parts = parseUrl(normalized)
        if (parts == null || parts.scheme !in setOf("http", "https") || parts.host.isBlank() || parts.query.isNotBlank()) {
            throw JwProtocolException("请填写有效的 http 或 https 教务系统地址")
        }
        if (normalized != base) {
            http.cookies.clear()
            credentials = null
            base = normalized
            clearCsrf()
            redactions = emptyList()
            resetDiagnosticsLocked()
        }
    }

    private suspend fun authenticate(value: JwCredentials) {
        if (value.username.isBlank() || value.password.isEmpty()) throw JwLoginRequired("请填写学号和教务密码", rejected = true)
        // 诊断包里绝不能出现账号/密码：登录页响应偶尔会把账号回显到 HTML 里，
        // 这里把已知值登记下来，写响应体正文时统一抹掉（长度太短的值不登记，免得误伤页面）。
        redactions = listOf(value.username, value.password).filter { it.length >= 3 }
        clearCsrf()
        val page = request(JwUrl.LOGIN_PATH)
        if (JwProtocolParser.needsCaptcha(page.text)) throw JwLoginRequired("学校要求验证码，当前协议登录暂不支持，请稍后再试", rejected = true)
        val csrf = JwProtocolParser.csrfToken(page.text)
        if (csrf.isBlank()) throw JwProtocolException("登录页缺少 CSRF 令牌，未提交密码")
        activeCsrf = csrf
        pageContexts[pageKey(JwUrl.LOGIN_PATH)] = PageContext(page.url, csrf)
        val key = JwProtocolParser.page(request("/xtgl/login_getPublicKey.html?time=" + Clock.System.now().toEpochMilliseconds()).text)
        val modulus = key["modulus"]?.jsonPrimitive?.content ?: throw JwProtocolException("学校未返回 RSA 公钥")
        val exponent = key["exponent"]?.jsonPrimitive?.content ?: throw JwProtocolException("学校未返回 RSA 公钥")
        val encrypted = try {
            JwRsa.encryptPassword(value.password, modulus, exponent)
        } catch (e: IllegalArgumentException) {
            throw JwProtocolException(e.message ?: "密码加密失败，未提交")
        }
        val response = request(
            JwUrl.LOGIN_PATH,
            listOf("csrftoken" to csrf, "yhm" to value.username, "mm" to encrypted),
            csrf = csrf,
            note = "登录表单提交（密码是 RSA 密文；诊断只记参数名，不记值）",
        )
        if (JwSession.isExpired(response.url, response.text)) {
            markFailure(response.trace, if (JwProtocolParser.needsCaptcha(response.text)) "登录被验证码拦下" else "登录后仍返回登录页（账号或密码不对 / 被风控）")
            http.cookies.clear()
            throw JwLoginRequired(
                if (JwProtocolParser.needsCaptcha(response.text)) "学校要求验证码，当前协议登录暂不支持" else "登录失败，请核对学号和密码；本次未自动重试",
                rejected = true,
            )
        }
        // 不能把任意跳转或错误页当作登录成功，实际读取受保护的首页验证会话。
        val home = fetchPage(MENU_PAGE)
        if (JwSession.isExpired(home.url, home.text)) {
            markFailure(home.trace, "登录后访问教务首页仍返回登录页")
            throw JwLoginRequired("学校未建立有效会话，请重新登录")
        }
        credentials = value
    }

    /**
     * 受保护请求：撞到登录页就按 [recovery] 的节流自动重登一次再重试。
     *
     * - available 取自进程内身份或调用方给的已保存凭据（地址必须对得上）；
     * - **没有凭据直接放弃**，不尝试提交任何密码；
     * - JwSessionRecovery 保证同一份节流器（= 同一次刷新/同步）最多自动重登一次；
     *   失败、重登后再次过期都不再重试（错误密码不会循环提交）。
     */
    private suspend fun <T> protected(saved: JwCredentials?, recovery: JwSessionRecovery?, block: suspend () -> T): T {
        val available = credentials ?: saved?.takeIf { JwUrl.normalizeBase(it.baseUrl) == base }
        // 没传节流器就按「这一次请求」建一个；调用方传了就用它，跨整次读取共用。
        val guard = recovery ?: JwSessionRecovery(hasCredentials = available != null)
        try {
            return block().also { if (it is Reply) expired(it) }
        } catch (e: JwLoginRequired) {
            if (available == null || guard.onExpired() != JwSessionAction.AUTO_LOGIN) throw e
            credentials = null
            http.cookies.clear()
            try {
                authenticate(available)
            } catch (failure: JwLoginRequired) {
                guard.onAutoLoginFinished(success = false)
                throw failure
            }
            guard.onAutoLoginFinished(success = true)
            return block().also { if (it is Reply) expired(it) }
        }
    }

    private fun expired(reply: Reply) {
        if (JwSession.isExpired(reply.url, if (reply.contentType.startsWith("image/")) "" else reply.text)) throw JwLoginRequired()
    }

    private fun semester(html: String): Pair<String, String> {
        val year = JwProtocolParser.field(html, "xnm")
        val term = JwProtocolParser.field(html, "xqm")
        if (year.isBlank() || term.isBlank()) throw JwProtocolException("课表查询页缺少学年学期，请确认学校页面未变更")
        return year to term
    }

    private data class Reply(
        val url: String,
        val body: ByteArray,
        val contentType: String,
        /** 这次请求在会话诊断里的那条记录（上层判定错误页时用它补失败原因）。 */
        val trace: JwHttpTrace,
    ) {
        val text: String get() = body.decodeToString()
    }

    /** 一个功能页的地址（Referer）和从它解析出的 CSRF 令牌。cached = 复用了会话里的页面上下文。 */
    private data class PageContext(val url: String, val token: String, val cached: Boolean = false) {
        /** 诊断里的「这次查询的令牌是从哪来的」——不写令牌值。 */
        fun describe(label: String): String = buildString {
            append(label)
            append(if (cached) "：复用会话里缓存的页面上下文" else "：本次新 GET 的页面")
            append("；")
            append(if (token.isBlank()) "页面没有给出 csrftoken" else "页面 csrftoken 已取到（" + token.length + " 位）")
            append("；Referer 用该查询页")
        }
    }

    /** GET 一个页面，并把页面里的 CSRF 令牌记到当前会话（页面本身不重复请求）。 */
    private suspend fun fetchPage(path: String, referer: String = menuUrl()): Reply {
        val reply = request(path, referer = referer)
        rememberPage(path, reply)
        return reply
    }

    private fun rememberPage(path: String, reply: Reply) {
        val fresh = if (reply.contentType.contains("html", ignoreCase = true)) JwProtocolParser.csrfToken(reply.text) else ""
        if (fresh.isNotBlank()) activeCsrf = fresh
        // 页面没给令牌时沿用登录页/前一个页面的会话令牌（有些学校只在登录页输出一次）。
        pageContexts[pageKey(path)] = PageContext(reply.url, fresh.ifBlank { activeCsrf })
    }

    /** 需要令牌的查询页：会话里没有就 GET 一次页面拿令牌。 */
    private suspend fun ensurePage(path: String): PageContext {
        val key = pageKey(path)
        pageContexts[key]?.let { return it.copy(cached = true) }
        expired(fetchPage(path))
        return pageContexts.getValue(key)
    }

    private fun pageContext(path: String): PageContext =
        pageContexts[pageKey(path)]?.copy(cached = true)
            ?: PageContext(JwUrl.resolve(base, path), activeCsrf, cached = false)

    private fun pageKey(path: String): String = path.substringBefore('?')

    private fun menuUrl(): String = JwUrl.resolve(base, MENU_PAGE)

    private fun clearCsrf() {
        selectionEpoch++
        selectionContext = null
        evaluationWorkspace = null
        evaluationForms.clear()
        evaluationUncertain.clear()
        activeCsrf = ""
        pageContexts.clear()
    }

    private suspend fun request(
        path: String,
        form: List<Pair<String, String>>? = null,
        referer: String = JwUrl.loginUrl(base),
        csrf: String = activeCsrf,
        note: String = "",
        ajax: Boolean = false,
        sensitive: Boolean = false,
        followRedirects: Boolean = true,
    ): Reply {
        val url = JwUrl.resolve(base, path)
        val fields = form?.toMutableList()
        if (fields != null && csrf.isNotBlank() && fields.none { it.first.equals("csrftoken", ignoreCase = true) }) {
            // 正方不同学校/版本读取位置不一样：有的只认 X-CSRF-TOKEN 头，有的只认 csrftoken 表单参数。
            // 两者同时带一般无害；登录表单自己已经带了 csrftoken，这里不重复追加。
            fields += "csrftoken" to csrf
        }
        val body = fields?.joinToString("&") { (key, value) -> formEncode(key) + "=" + formEncode(value) }?.encodeToByteArray()
        val method = if (body == null) "GET" else "POST"
        val startedAt = Clock.System.now().toEpochMilliseconds()
        val headers = buildList {
            // 用浏览器 UA，不要暴露成 App 客户端：学校前面的 WAF / 代理偶尔会按 UA 返回 500。
            add("User-Agent" to BROWSER_USER_AGENT)
            add("Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            add("Accept-Language" to "zh-CN,zh;q=0.9")
            add("Referer" to referer)
            if (ajax) {
                add("X-Requested-With" to "XMLHttpRequest")
                add("X-KL-KIS-Ajax-Request" to "Ajax_Request")
                if (sensitive) parseUrl(base)?.origin?.let { add("Origin" to it) }
            }
            if (csrf.isNotBlank()) add("X-CSRF-TOKEN" to csrf)
            if (body != null) add("Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8")
        }
        val response = try {
            http.request(
                method = method,
                url = url,
                headers = headers,
                body = body,
                maxRedirects = 6,
                followRedirects = followRedirects,
                redirectGuard = { _, next ->
                    if (!sameOrigin(base, next)) {
                        throw JwProtocolException("学校请求跳转到其他站点，已停止发送登录凭据")
                    }
                },
            )
        } catch (e: JwHttpException) {
            recordNetworkFailure(url, method, if (sensitive) fields?.map { it.first to "（已隐藏）" } else fields, referer, csrf, note, startedAt, e.message ?: "教务请求失败")
            throw JwProtocolException(e.message ?: "教务请求失败")
        } catch (e: JwProtocolException) {
            recordNetworkFailure(url, method, if (sensitive) fields?.map { it.first to "（已隐藏）" } else fields, referer, csrf, note, startedAt, e.message ?: "教务请求失败")
            throw e
        }

        val failedStatus = response.status !in 200..299
        val trace = JwHttpTrace(
            url = response.url,
            status = response.status,
            redirectCount = response.redirectCount,
            bodyPreview = if (sensitive) "敏感操作响应正文不写入诊断" else previewOf(response),
            method = method,
            requestUrl = url,
            redirectChain = response.redirectChain.ifEmpty { listOf(url) },
            params = if (sensitive) fields.orEmpty().map { it.first to "（已隐藏）" } else JwDiagnostics.sanitizeParams(fields.orEmpty()),
            referer = referer,
            csrfHeader = csrf.isNotBlank(),
            csrfParam = fields?.any { it.first.equals("csrftoken", ignoreCase = true) } == true,
            csrfTokenLength = csrf.length,
            contentType = response.contentType,
            bodyBytes = response.body.size,
            atEpochMs = startedAt,
            durationMs = (Clock.System.now().toEpochMilliseconds() - startedAt).coerceAtLeast(0),
            note = note,
            error = when {
                response.status == 401 -> "HTTP 401：需要重新登录"
                failedStatus -> "HTTP " + response.status + "：请求没有成功"
                else -> ""
            },
        )
        record(trace)
        if (response.contentType.contains("html", ignoreCase = true)) {
            // 页面里的令牌会轮换：每读到一个新令牌就更新会话，后续查询直接使用。
            JwProtocolParser.csrfToken(response.text).takeIf { it.isNotBlank() }?.let { activeCsrf = it }
        }
        if (response.status == 401) throw JwLoginRequired()
        if (failedStatus) throw JwProtocolException("教务请求失败（" + response.status + "），请稍后再试")
        return Reply(response.url, response.body, response.contentType, trace)
    }

    /** 记一条「连 HTTP 响应都没拿到」的失败（网络错误 / 跨站跳转被拦）。 */
    private fun recordNetworkFailure(
        url: String,
        method: String,
        fields: List<Pair<String, String>>?,
        referer: String,
        csrf: String,
        note: String,
        startedAt: Long,
        reason: String,
    ) {
        val trace = JwHttpTrace(
            url = url,
            status = 0,
            redirectCount = 0,
            bodyPreview = "",
            method = method,
            requestUrl = url,
            redirectChain = listOf(url),
            params = JwDiagnostics.sanitizeParams(fields.orEmpty()),
            referer = referer,
            csrfHeader = csrf.isNotBlank(),
            csrfParam = fields?.any { it.first.equals("csrftoken", ignoreCase = true) } == true,
            csrfTokenLength = csrf.length,
            atEpochMs = startedAt,
            durationMs = (Clock.System.now().toEpochMilliseconds() - startedAt).coerceAtLeast(0),
            note = note,
            error = "请求失败：" + reason,
        )
        record(trace)
    }

    /** 响应体正文：图片只描述字节数，其余抹掉 csrftoken/账号后再截到 2000 字。 */
    private fun previewOf(response: com.dshaness.coursetable.net.JwHttpResponse): String =
        if (response.contentType.startsWith("image/")) {
            "（图片响应，" + response.body.size + " 字节）"
        } else {
            JwDiagnostics.sanitizeBody(response.text, redactions).take(JwDiagnostics.BODY_PREVIEW_LIMIT)
        }

    private fun record(trace: JwHttpTrace) {
        lastTrace = trace
        records = (records + trace).takeLast(JwDiagnostics.RECORD_LIMIT)
        if (trace.failed) lastFailure = trace
    }

    /** 上层判定「这不是数据页」时，把已经记下的那条请求补上失败原因。 */
    private fun markFailure(trace: JwHttpTrace, reason: String) {
        val marked = trace.copy(error = reason)
        records = records.map { if (it === trace) marked else it }
        if (lastTrace === trace) lastTrace = marked
        lastFailure = marked
    }

    companion object {
        /**
         * 浏览器 UA。真实站点在部分移动网络 / 代理下会对非浏览器 UA 返回 500；
         * 这个字符串只用于协议请求，不改 WebView 的 UA。
         */
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        const val MENU_PAGE = "/xtgl/index_initMenu.html"
        const val TIMETABLE_PAGE = "/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151"
        const val TIMETABLE_API = "/kbcx/xskbcx_cxXsgrkb.html"
        const val CLASS_PAGE = "/kbdy/bjkbdy_cxBjkbdyIndex.html?gnmkdm=N214505&layout=default"
        const val CLASS_LIST = "/kbdy/bjkbdy_cxBjkbdyTjkbList.html?gnmkdm=N214505"
        const val CLASS_API = "/kbdy/bjkbdy_cxBjKb.html?gnmkdm=N214505"
        /** 成绩查询页（先 GET 它拿 CSRF，再 POST [GRADES_API]）。 */
        const val GRADES_PAGE = "/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005"
        const val GRADES_API = "/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005"
        /** 考试查询页（先 GET 它拿 CSRF，再 POST [EXAMS_API]）。 */
        const val EXAMS_PAGE = "/kwgl/kscx_cxXsksxxIndex.html?gnmkdm=N358105"
        const val EXAMS_API = "/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105"
    }
}

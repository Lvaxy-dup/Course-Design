package com.dshaness.coursetable.jw

import com.dshaness.coursetable.parse.HtmlParser
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.MutableStateFlow

/** A live, account-bound workspace. Hidden fields and opaque submission IDs never go to disk. */
class JwSelectionContext internal constructor(
    internal val epoch: Long,
    internal val fields: Map<String, String>,
    val categories: List<JwSelectionCategory>,
    val open: Boolean,
    val message: String,
    val termLabel: String,
)

data class JwSelectionCategory internal constructor(
    val key: String, val name: String,
    internal val fields: Map<String, String>,
)

data class JwSelectionCourse internal constructor(
    val id: String, val name: String, val credits: String,
    internal val category: JwSelectionCategory,
    internal val fields: Map<String, String>,
    /** 课程列表里看到的教学班个数；学校按课程一行返回时为 0（未知，展开后才知道）。 */
    val sections: Int = 0,
) {
    /** 给人看的课程号：正方的 kch 是纯数字（如 207786），kch_id 可能是 32 位长串，只在协议里用。 */
    val code: String get() = fields["kch"]?.trim()?.takeIf { it.isNotEmpty() } ?: id
}

data class JwSelectionOffer internal constructor(
    val id: String, val name: String, val teacher: String, val schedule: String,
    val location: String, val capacity: String, val credits: String,
    internal val course: JwSelectionCourse,
    internal val fields: Map<String, String>,
) {
    val courseId: String get() = course.id
    val key: String get() = course.category.key + ":" + course.id + ":" + id
    val summary: String get() = listOf(teacher, timeLabel, location).filter(String::isNotBlank).joinToString(" · ")
    /** 解析出的上课时间；认不出为 null（不参与冲突判断）。 */
    val slots: List<JwSelectionSlot>? get() = JwSelectionSchedule.parse(schedule)
    /** `周三 9–10节 · 1–8周`；认不出时是学校原文。 */
    val timeLabel: String get() = JwSelectionSchedule.label(schedule)
    /** 已选人数 / 容量，学校没给就是 null，界面显示「余量以学校为准」，不猜。 */
    val enrolled: Int? get() = fields["yxzrs"]?.trim()?.toIntOrNull()
    val limit: Int? get() = fields["jxbrl"]?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    val remaining: Int? get() { val e = enrolled ?: return null; val l = limit ?: return null; return (l - e).coerceAtLeast(0) }
}

/** 学校「已选课程」里的一条（只读）：用于学分合计和冲突提醒，不提供退课。 */
data class JwSelectionChosen(
    val courseId: String, val offerId: String, val name: String,
    val teacher: String, val schedule: String, val location: String, val credits: String,
) {
    val slots: List<JwSelectionSlot>? get() = JwSelectionSchedule.parse(schedule)
    val timeLabel: String get() = JwSelectionSchedule.label(schedule)
}

data class JwSelectionResult(val confirmed: Boolean, val retryable: Boolean, val uncertain: Boolean, val message: String)

/** 一门课一次尝试的结果：[offer] 是实际提交（或在已选里确认）的那个志愿；null = 这次没有提交任何班。 */
data class JwSelectionAttempt(val offer: JwSelectionOffer?, val result: JwSelectionResult)

/** Cancellation gate, also visible to the native HTTP callback thread on iOS. */
class JwSelectionPermit {
    private val allowed = MutableStateFlow(true)
    val active: Boolean get() = allowed.value
    fun cancel() { allowed.value = false }
}

/** Small, deliberately strict adapter for the school's existing Zhengfang autonomous-selection menu.
 * Inspired by the protocol sequence in grabber; independently implemented for the shared KMP client.
 * No fixed student/year/round, no fallback to the first section, no automatic withdrawal.
 */
internal object JwSelectionParser {
    const val INDEX = "/xsxk/zzxkyzb_cxZzxkYzbIndex.html?gnmkdm=N253512"
    const val DISPLAY = "zzxkyzb_cxZzxkYzbDisplay.html"
    const val COURSES = "zzxkyzb_cxZzxkYzbPartDisplay.html"
    const val SECTIONS = "zzxkyzbjk_cxJxbWithKchZzxkYzb.html"
    const val SELECTED = "zzxkyzb_cxZzxkYzbChoosedDisplay.html"
    const val SUBMIT = "zzxkyzbjk_xkBcZyZzxkYzb.html"
    fun path(endpoint: String) = "/xsxk/$endpoint?gnmkdm=N253512"
    private val common = ("rwlx xklc xkly bklx_id sfkkjyxdxnxq kzkcgs xqh_id jg_id njdm_id zyh_id zyfx_id bh_id xbm xslbdm mzm xz ccdm xsbj gnjkxdnj sfkknj sfkkzy kzybkxy sfznkx zdkxms sfkxq sfkcfx kkbk kkbkdj bklbkcj xkxnm xkxqm kklxdm bbhzxjxb zxgbxkkg rlkz xkkz_id xkkz_xh").split(' ').toSet()
    private val extras = ("xszxzt xkxskcgskg jxbzcxskg bhbcyxkjxb cxcykclxxskg rlzlkz txbsfrl cdrlkz bjgkczxbbjwcx sfrxtgkcxd tykczgxdcs xkzgbj jxbzb zh cxbj fxbj sxbj xxkbj qz jcxx_id").split(' ').toSet()
    private val controls = setOf("xkkz_id", "xkkz_xh")
    private val calls = Regex("""queryCourse\s*\(\s*(?:this\s*,\s*)?((?:['"][^'"]*['"]\s*,\s*){3,4}['"][^'"]*['"])\s*\)""")
    private val strings = Regex("""['"]([^'"]*)['"]""")

    fun fields(html: String): Map<String, String> = buildMap {
        for (node in HtmlParser.parse(html).descendants()) {
            val key = node.id.ifBlank { node.attrs["name"].orEmpty() }
            if (node.tag == "input" && key.isNotBlank() && node.attrs["type"].orEmpty() !in setOf("password", "submit", "button"))
                put(key, node.attrs["value"].orEmpty())
            if (node.tag == "select" && key.isNotBlank()) {
                val options = node.descendantsWithTag("option").toList()
                put(key, (options.firstOrNull { "selected" in it.attrs } ?: options.firstOrNull())?.attrs?.get("value").orEmpty())
            }
        }
    }

    fun context(html: String, epoch: Long): JwSelectionContext {
        val f = fields(html)
        val explicitClosed = f["iskxk"] == "0" || f["isInXksj"] == "0"
        val categories = mutableListOf<JwSelectionCategory>()
        val firstId = f["firstXkkzId"].orEmpty().ifBlank { f["xkkz_id"].orEmpty() }
        val firstXh = f["firstXkkzXh"].orEmpty().ifBlank { f["xkkz_xh"].orEmpty() }
        for (node in HtmlParser.parse(html).descendants()) {
            val call = calls.find(node.attrs["onclick"].orEmpty()) ?: continue
            val a = strings.findAll(call.groupValues[1]).map { it.groupValues[1] }.toList()
            val c = mutableMapOf("kklxdm" to a[0], "njdm_id" to a[2], "zyh_id" to a[3])
            if (firstId.isBlank() && firstXh.isNotBlank()) c["xkkz_xh"] = a[1] else {
                c["xkkz_id"] = a[1]
                a.getOrNull(4)?.takeIf(String::isNotBlank)?.let { c["xkkz_xh"] = it }
            }
            categories += JwSelectionCategory(c.values.joinToString("|"), node.text.ifBlank { "课程类别 ${a[0]}" }, c)
        }
        if (categories.isEmpty() && (firstId.isNotBlank() || firstXh.isNotBlank())) {
            val c = mutableMapOf("kklxdm" to f["firstKklxdm"].orEmpty().ifBlank { f["kklxdm"].orEmpty() },
                "njdm_id" to f["firstNjdmId"].orEmpty().ifBlank { f["njdm_id"].orEmpty() },
                "zyh_id" to f["firstZyhId"].orEmpty().ifBlank { f["zyh_id"].orEmpty() })
            if (firstId.isNotBlank()) c["xkkz_id"] = firstId
            if (firstXh.isNotBlank()) c["xkkz_xh"] = firstXh
            categories += JwSelectionCategory(c.values.joinToString("|"), f["firstKklxmc"].orEmpty().ifBlank { "当前选课" }, c)
        }
        val valid = !explicitClosed && f["iskxk"] == "1" && categories.isNotEmpty() &&
            f["xkxnm"].orEmpty().isNotBlank() && f["xkxqm"].orEmpty().isNotBlank()
        val year = f["xkxnm"].orEmpty()
        val term = when (f["xkxqm"]) { "3" -> "第一学期"; "12" -> "第二学期"; else -> "" }
        return JwSelectionContext(epoch, f, categories.distinctBy { it.key }, valid,
            when { explicitClosed -> "学校暂未开放选课，请在选课开放后重新读取。"
                valid -> "已读取学校选课条件，请选择课程类别。"
                else -> "暂未取得完整选课条件，可能尚未开放或页面需要适配；未启用选课提交。" },
            if (year.isBlank()) "开放时间以学校通知为准" else "$year–${year.toIntOrNull()?.plus(1) ?: ""} $term")
    }

    fun merge(context: JwSelectionContext, category: JwSelectionCategory, display: String): Map<String, String> {
        val f = context.fields.filterKeys { it !in controls }.toMutableMap()
        val d = fields(display)
        for (key in controls) {
            val expected = category.fields[key].orEmpty()
            if (d[key].orEmpty().isNotBlank() && d[key] != expected)
                throw JwProtocolException("选课轮次已变化，请重新读取选课条件")
        }
        f.putAll(d.filterKeys { it !in controls }); f.putAll(category.fields)
        if (f["xkxnm"].isNullOrBlank() || f["xkxqm"].isNullOrBlank()) throw JwProtocolException("缺少选课学年学期")
        return f
    }

    fun form(fields: Map<String, String>, extra: Map<String, String> = emptyMap()): List<Pair<String, String>> =
        (fields.filterKeys { it in common || it in extras || it.matches(Regex("(njdm_id_list|jg_id_list|filter_list)\\[\\d+].*")) } + extra).toList()

    fun objectFields(row: JsonObject): Map<String, String> = row.mapNotNull { (k, v) ->
        (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
    }.toMap()
    fun text(raw: String): String = HtmlParser.parse(raw).text
    fun json(raw: String): JsonElement = try { Json.parseToJsonElement(raw) } catch (_: Exception) {
        throw JwProtocolException("学校未返回可识别的选课数据，未提交任何选课")
    }
    fun rows(raw: String): List<JsonObject> {
        val data = json(raw)
        val array = when (data) {
            is JsonArray -> data
            is JsonObject -> data["tmpList"] as? JsonArray ?: data["items"] as? JsonArray
            else -> null
        } ?: throw JwProtocolException("选课数据结构尚未适配，请稍后重试")
        if (array.any { it !is JsonObject }) throw JwProtocolException("选课数据不完整")
        return array.map { it as JsonObject }
    }
    fun course(row: JsonObject, category: JwSelectionCategory, base: Map<String, String>): JwSelectionCourse {
        val f = objectFields(row)
        val id = f["kch_id"].orEmpty().ifBlank { f["kch"].orEmpty() }
        if (id.isBlank() || f["kcmc"].isNullOrBlank()) throw JwProtocolException("课程缺少名称或编号，已停止查询")
        return JwSelectionCourse(id, text(f.getValue("kcmc")), f["xf"].orEmpty(), category, base + f.filterKeys { it !in controls })
    }
    fun offer(row: JsonObject, course: JwSelectionCourse): JwSelectionOffer {
        val f = objectFields(row)
        val id = f["jxb_id"].orEmpty()
        if (id.isBlank()) throw JwProtocolException("教学班缺少准确编号，无法加入待选")
        return JwSelectionOffer(id, course.name, text(f["jsxx"].orEmpty().ifBlank { f["jsxm"].orEmpty() }),
            text(f["sksj"].orEmpty()), text(f["jxdd"].orEmpty()),
            f["yxzrs"].orEmpty().let { selected ->
                val total = f["jxbrl"].orEmpty()
                if (selected.isNotBlank() && total.isNotBlank()) "$selected / $total 人" else "余量以学校实时结果为准"
            }, course.credits, course, f)
    }
    fun chosen(row: JsonObject): JwSelectionChosen? {
        val f = objectFields(row)
        val id = f["kch_id"].orEmpty().ifBlank { f["kch"].orEmpty() }
        val name = text(f["kcmc"].orEmpty())
        if (id.isBlank() || name.isBlank()) return null
        return JwSelectionChosen(id, f["jxb_id"].orEmpty(), name,
            text(f["jsxx"].orEmpty().ifBlank { f["jsxm"].orEmpty() }), text(f["sksj"].orEmpty()), text(f["jxdd"].orEmpty()), f["xf"].orEmpty())
    }
    /** 课程列表一行对应的教学班编号（学校按教学班一行返回时才有）。 */
    fun rowSection(row: JsonObject): String = objectFields(row)["jxb_id"].orEmpty()
    /** 已选列表里这一行是不是同一门课（任何教学班）。 */
    fun sameCourse(row: JsonObject, course: JwSelectionCourse): Boolean {
        val f = objectFields(row)
        return f["kch_id"] == course.id || f["kch"] == course.id || (f["kch"] != null && f["kch"] == course.code)
    }
    fun matches(row: JsonObject, offer: JwSelectionOffer): Boolean {
        val f = objectFields(row)
        return f["jxb_id"] == offer.id && (f["kch_id"] == offer.course.id || f["kch"] == offer.course.id)
    }
}

/** Foreground-only bounded attempts, shared by both native UIs. */
object JwSelectionPolicy {
    const val INTERVAL_SECONDS = 10
    const val MAX_ROUNDS = 30
    const val MAX_QUEUE = 10
    /** 每门课最多排几个志愿（教学班），第一个满了按顺序试下一个。 */
    const val MAX_CHOICES = 3
    /** 选课开始提醒提前几分钟。 */
    const val REMINDER_LEAD_MINUTES = 5
}

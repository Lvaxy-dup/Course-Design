package com.dshaness.coursetable.jw

import com.dshaness.coursetable.net.formEncode
import com.dshaness.coursetable.parse.HtmlNode
import com.dshaness.coursetable.parse.HtmlParser
import kotlinx.serialization.json.*

class JwEvaluationWorkspace internal constructor(internal val epoch: Long, val courses: List<JwEvaluationCourse>)

class JwEvaluationCourse internal constructor(
    val key: String, val name: String, val teacher: String, val status: String,
    val submitted: Boolean, internal val fields: Map<String, String>,
) {
    /** 学校里已保存、还没最终提交（tjzt=0）。 */
    val saved: Boolean get() = !submitted && fields["tjzt"] == "0"
}

data class JwEvaluationOption(val id: String, val label: String) {
    val excellent: Boolean get() = label.trim() == "优秀"
}

class JwEvaluationQuestion internal constructor(
    val key: String, val title: String, val required: Boolean, val options: List<JwEvaluationOption>,
    val initial: String, val minLength: Int, val maxLength: Int, internal val fields: Map<String, String>,
) {
    val written: Boolean get() = options.isEmpty()
}

class JwEvaluationForm internal constructor(
    val course: JwEvaluationCourse, val questions: List<JwEvaluationQuestion>,
    val comment: String, val commentRequired: Boolean, val commentMin: Int, val commentMax: Int,
    internal val fields: Map<String, String>, val commentEnabled: Boolean,
) {
    /** 同一课程老师单独校验；保留用户的逐题选择，不自动挑一题降档。 */
    fun validation(answers: Map<String, String>, comment: String): String {
        for (q in questions) {
            val answer = answers[q.key].orEmpty()
            if (q.required && answer.isBlank()) return "请完成：${q.title}"
            if (q.written && answer.isNotEmpty() && answer.length < q.minLength) return "${q.title}至少 ${q.minLength} 字"
            if (q.written && answer.length > q.maxLength) return "${q.title}最多 ${q.maxLength} 字"
            if (!q.written && answer.isNotBlank() && q.options.none { it.id == answer }) return "${q.title}的选项已变化，请重新读取"
        }
        val ratings = questions.filterNot { it.written }
        if (ratings.isEmpty() || ratings.none { q -> q.options.any { it.id == answers[q.key] && !it.excellent } })
            return "每门课程的每位老师至少有一项需选择非优秀，请按实际情况调整"
        if (commentRequired && comment.trim().length < commentMin) return "评语至少填写 $commentMin 字"
        if (comment.length > commentMax) return "评语最多 $commentMax 字"
        return ""
    }

    /** 已作答的题数（选了选项 / 写了字）。 */
    fun answered(answers: Map<String, String>): Int = questions.count { answers[it.key].orEmpty().isNotBlank() }

    /** 至少一项选了非优秀（学校规则）。 */
    fun hasNonExcellent(answers: Map<String, String>): Boolean =
        questions.any { q -> !q.written && q.options.any { it.id == answers[q.key] && !it.excellent } }

    /** 只填空题，已经选择的非优秀答案会保留。 */
    fun fillEmpty(answers: Map<String, String>, label: String): Map<String, String> = buildMap {
        putAll(answers)
        for (q in questions.filterNot { it.written }) {
            if (get(q.key).isNullOrBlank()) q.options.singleOrNull { it.label == label }?.let { put(q.key, it.id) }
        }
    }

    internal val signature: String get() = fields.filterKeys { !it.endsWith("xspfb_id") }.toString() +
        questions.map { listOf(it.key, it.title, it.required, it.options, it.initial, it.fields, it.minLength, it.maxLength) }.toString() +
        listOf(comment, commentRequired, commentMin, commentMax, commentEnabled)
}

data class JwEvaluationResult(val confirmed: Boolean, val uncertain: Boolean, val message: String)

/** 依据学校 xspj_index / xspj_display 的 DOM 与 buildRequestMap，限定支持普通单选及文字题。 */
internal object JwEvaluationParser {
    const val INDEX = "/xspjgl/xspj_cxXspjIndex.html?doType=details&gnmkdm=N401605"
    const val LIST = "/xspjgl/xspj_cxXspjIndex.html?doType=query&gnmkdm=N401605"
    const val DISPLAY = "/xspjgl/xspj_cxXspjDisplay.html?gnmkdm=N401605"
    const val SAVE = "/xspjgl/xspj_bcXspj.html?gnmkdm=N401605"
    const val SUBMIT = "/xspjgl/xspj_tjXspj.html?gnmkdm=N401605"
    private val identity = listOf("jxb_id", "kch_id", "jgh_id", "xsdm", "pjmbmcb_id")

    fun rows(raw: String): Pair<List<JwEvaluationCourse>, Int?> {
        val root = try { Json.parseToJsonElement(raw) as? JsonObject } catch (_: Exception) { null }
            ?: throw JwProtocolException("未取得评教课程，可能尚未开放，请稍后重新读取")
        val items = root["items"] as? JsonArray ?: throw JwProtocolException("学校返回的评教列表格式需要适配")
        val courses = items.map { item ->
            val obj = item as? JsonObject ?: throw JwProtocolException("评教课程数据不完整")
            val fields = obj.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
            if (identity.any { fields[it].isNullOrBlank() }) throw JwProtocolException("评教课程缺少老师或问卷标识，已停止读取")
            val submitted = fields["tjzt"] == "1"
            if (fields["tjzt"] !in setOf("-1", "0", "1")) throw JwProtocolException("学校返回了尚未识别的评教状态，请通过学校网页核对")
            JwEvaluationCourse(identity.joinToString("|") { fields.getValue(it) }, fields["kcmc"].orEmpty(),
                fields["jzgmc"].orEmpty(), fields["tjztmc"].orEmpty().ifBlank {
                    when (fields["tjzt"]) { "1" -> "已提交"; "0" -> "已保存"; else -> "待评价" }
                }, submitted, fields.filterKeys { it in identity || it in setOf("tjzt", "sfcjlrjs", "fqpjzt") })
        }
        return courses to (root["totalResult"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    }

    private fun HtmlNode.data(name: String) = attrs["data-$name"].orEmpty()
    private fun unsupported(): Nothing = throw JwProtocolException("该问卷包含尚未适配的题型或规则，请通过学校网页完成，并提供问卷数据帮助适配")

    fun questionnaire(course: JwEvaluationCourse, html: String): JwEvaluationForm {
        val root = HtmlParser.parse(html)
        val nodes = root.descendants().toList()
        val values = nodes.filter { it.tag == "input" }.associate { it.id.ifBlank { it.attrs["name"].orEmpty() } to it.attrs["value"].orEmpty() }
        // 特殊分数、联动子题和附加问卷不能按普通单选提交。
        if (listOf("sfkzjzdf", "sfkxzfdj", "xmsfgldj", "pjgjckg").any { values[it] == "1" } ||
            listOf("jmsfxhjs", "jmyd", "jmbz").any { !values[it].isNullOrBlank() }) unsupported()
        val body = nodes.singleOrNull { "xspj-body" in it.classes } ?: unsupported()
        if (listOf("jxb_id", "kch_id", "jgh_id", "xsdm").any { body.data(it) != course.fields[it] })
            throw JwProtocolException("学校返回的问卷与所选课程老师不一致，请重新读取")
        val panels = nodes.filter { "panel-pjdx" in it.classes }
        // 当前工具按一门课一位老师处理，不猜测其他评价对象的比例与限制。
        val panel = panels.singleOrNull()?.takeIf { it.data("pjdxdm") == "01" && it.data("pjmbmcb_id") == course.fields["pjmbmcb_id"] } ?: unsupported()
        val baseFields = buildMap {
            for (key in listOf("ztpjbl", "jszdpjbl", "xykzpjbl", "jxb_id", "kch_id", "jgh_id", "xsdm")) put(key, body.data(key))
            for (key in listOf("pjmbmcb_id", "pjmbmc", "pjdxdm", "fxzgf", "xspfb_id")) put("modelList[0].$key", panel.data(key))
            put("modelList[0].sfbhmgc", values["sfbhmgc"].orEmpty().ifBlank { "0" })
            put("sfbhmgc", values["sfbhmgc"].orEmpty().ifBlank { "0" })
        }
        if (listOf("ztpjbl", "jszdpjbl", "xykzpjbl").any { baseFields[it].isNullOrBlank() }) unsupported()
        val questions = mutableListOf<JwEvaluationQuestion>()
        panel.descendants().filter { it.tag == "table" && "table-xspj" in it.classes }.forEachIndexed { j, table ->
            val parentId = table.data("pjzbxm_id").ifBlank { unsupported() }
            val rows = table.descendants().filter { it.tag == "tr" && "tr-xspj" in it.classes }.toList()
            rows.forEachIndexed { k, row ->
                val prefix = "modelList[0].xspjList[$j].childXspjList[$k]"
                val questionId = row.data("pjzbxm_id").ifBlank { unsupported() }
                val controls = row.descendants().toList()
                val options = controls.filter { it.tag == "input" && it.attrs["type"] == "radio" }.map { input ->
                    val label = input.ancestor { it.tag == "label" }?.text
                        ?: controls.firstOrNull { it.tag == "label" && it.attrs["for"] == input.id }?.text
                    JwEvaluationOption(input.data("pfdjdmxmb_id").ifBlank { unsupported() }, label?.trim()?.takeIf { it.isNotEmpty() } ?: unsupported())
                }
                val written = row.data("dtlx") == "1"
                val textarea = controls.singleOrNull { it.tag == "textarea" }
                if ((!written && (row.data("dtlx") != "2" || options.size < 2 || options.none { it.excellent })) ||
                    (written && textarea == null) || options.distinctBy { it.id }.size != options.size ||
                    options.distinctBy { it.label }.size != options.size ||
                    controls.any { it.attrs["type"] == "checkbox" || it.tag == "select" }) unsupported()
                val questionFields = buildMap {
                    put("modelList[0].xspjList[$j].pjzbxm_id", parentId)
                    for (key in listOf("pjzbxm_id", "pfdjdmb_id", "zsmbmcb_id")) put("$prefix.$key", row.data(key))
                }
                val title = row.children.firstOrNull { it.tag in setOf("td", "th") }?.text.orEmpty().ifBlank { "评价项目 ${questions.size + 1}" }
                val selected = controls.firstOrNull { it.tag == "input" && "checked" in it.attrs }?.data("pfdjdmxmb_id").orEmpty()
                questions += JwEvaluationQuestion(prefix, title, row.data("sfbt") != "0", options,
                    if (written) textarea!!.text else selected,
                    (textarea?.data("zsxx")?.toIntOrNull() ?: textarea?.attrs?.get("minlength")?.toIntOrNull() ?: 0).coerceAtLeast(0),
                    (textarea?.data("zssx")?.toIntOrNull() ?: textarea?.attrs?.get("maxlength")?.toIntOrNull() ?: 1000).coerceIn(1, 5000), questionFields)
            }
        }
        if (questions.isEmpty() || questions.none { !it.written }) unsupported()
        val py = nodes.firstOrNull { it.id == panel.data("pjmbmcb_id") + "_py" || it.id == "js_py" }
        val required = values["xspjpybtkz"] == "1"
        if (required && (py == null || values["xspjpykz"] !in setOf("1", "2"))) unsupported()
        return JwEvaluationForm(course, questions, py?.text.orEmpty(), required,
            values["xspjpyzszs"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
            (values["xspjpyzskz"]?.toIntOrNull() ?: py?.attrs?.get("maxlength")?.toIntOrNull() ?: 1000).coerceIn(1, 5000),
            baseFields, values["xspjpykz"] in setOf("1", "2"))
    }

    fun form(form: JwEvaluationForm, answers: Map<String, String>, comment: String, submit: Boolean): List<Pair<String, String>> {
        form.validation(answers, comment).takeIf { it.isNotEmpty() }?.let { throw JwProtocolException(it) }
        return buildMap {
            putAll(form.fields)
            put("tjzt", if (submit) "1" else "0")
            put("modelList[0].pjzt", "1")
            put("modelList[0].py", if (form.commentEnabled) formEncode(comment).replace("+", "%20") else "")
            for (q in form.questions) {
                putAll(q.fields)
                put(q.key + if (q.written) ".zgpj" else ".pfdjdmxmb_id", answers[q.key].orEmpty())
            }
        }.toList()
    }

    fun accepted(raw: String): Boolean {
        val value = try { Json.parseToJsonElement(raw) as? JsonPrimitive } catch (_: Exception) { null }
        val message = value?.contentOrNull.orEmpty()
        return message in setOf("保存成功", "提交成功", "整体提交成功", "保存成功！", "提交成功！", "整体提交成功！", "Overall submission successful")
    }
}

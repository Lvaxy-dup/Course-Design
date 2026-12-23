package com.dshaness.coursetable.jw

import com.dshaness.coursetable.parse.HtmlParser
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.toLocalTimeOrNull
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.*

data class JwRoomOption(val id: String, val name: String)

class JwRoomOptions internal constructor(
    val terms: List<JwRoomOption>, val campuses: List<JwRoomOption>, val categories: List<JwRoomOption>,
    val selectedTerm: String, val selectedCampus: String,
    internal val weeks: List<Int>, internal val fields: Map<String, String>,
)

class JwRoomScope internal constructor(
    val term: JwRoomOption, val campus: JwRoomOption, val weeks: List<Int>,
    val periods: List<JwRoomOption>, val buildings: List<JwRoomOption>,
    val categories: List<JwRoomOption>,
)

data class JwRoomQuery(
    val termId: String, val campusId: String, val weeks: List<Int>, val days: List<Int>, val periods: List<Int>,
    val building: String = "", val category: String = "", val subcategory: String = "",
    val minSeats: String = "", val maxSeats: String = "", val name: String = "",
) {
    val timeLabel: String get() = "${Course.formatWeeks(weeks)} · " +
        days.distinct().sorted().joinToString("、") { "周" + listOf("一", "二", "三", "四", "五", "六", "日").getOrElse(it - 1) { "?" } } +
        " · 第${Course.formatWeeks(periods).removeSuffix("周")}节"
}

data class JwFreeRoom(
    val id: String, val code: String, val name: String, val campus: String, val building: String,
    val floor: String, val category: String, val seats: String, val examSeats: String,
)

data class JwRoomPage(val rooms: List<JwFreeRoom>, val total: Int, val page: Int)

object JwRoomRules {
    /** 正方按位相加，不能把多个周次或节次直接拼成数字。使用 Long 支持第 32 周以后。 */
    fun mask(values: List<Int>): String {
        require(values.isNotEmpty() && values.all { it in 1..53 }) { "请选择有效的周次或节次" }
        return values.distinct().fold(0L) { mask, value -> mask or (1L shl (value - 1)) }.toString()
    }

    fun validation(query: JwRoomQuery): String = when {
        query.termId.isBlank() || query.campusId.isBlank() -> "请选择学年学期和校区"
        query.weeks.isEmpty() || query.weeks.any { it !in 1..53 } -> "请选择周次"
        query.days.isEmpty() || query.days.any { it !in 1..7 } -> "请选择星期"
        query.periods.isEmpty() || query.periods.any { it !in 1..53 } -> "请选择节次"
        listOf(query.minSeats, query.maxSeats).any { it.isNotEmpty() && (it.toIntOrNull() == null || it.toIntOrNull() !in 0..100000) } -> "座位数请填写有效的非负整数"
        query.minSeats.isNotEmpty() && query.maxSeats.isNotEmpty() && query.minSeats.toInt() > query.maxSeats.toInt() -> "最少座位数不能大于最多座位数"
        query.name.length > 100 -> "教室名称最多输入 100 字"
        else -> ""
    }
}

internal object JwRoomParser {
    const val INDEX = "/cdjy/cdjy_cxKxcdlb.html?gnmkdm=N2155&layout=default"
    const val QUERY = "/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155"
    const val PERIODS = "/cdjy/cdjy_cxXqjc.html"
    const val TERM = "/cdjy/cdjy_cxQtlb.html?gnmkdm=N2155"
    const val SUBCATEGORIES = "/query/query_cxEjjxcdlbList.html"
    const val PAGE_SIZE = 15

    fun json(raw: String): JsonElement = try { Json.parseToJsonElement(raw) } catch (_: Exception) {
        throw JwProtocolException("学校未返回可识别的空闲教室数据，请重新读取筛选条件")
    }
    fun JsonObject.text(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    fun options(html: String): JwRoomOptions {
        val root = HtmlParser.parse(html)
        val nodes = root.descendants().toList()
        fun select(id: String): List<JwRoomOption> = nodes.firstOrNull { it.id == id }?.descendantsWithTag("option")
            ?.map { JwRoomOption(it.attrs["value"].orEmpty(), it.text) }?.filter { it.id.isNotBlank() && it.name.isNotBlank() }?.toList().orEmpty()
        fun selected(id: String): String = nodes.firstOrNull { it.id == id }?.descendantsWithTag("option")
            ?.firstOrNull { "selected" in it.attrs }?.attrs?.get("value").orEmpty()
        val terms = select("dm_cx")
        val campuses = select("xqh_id")
        if (terms.isEmpty() || campuses.isEmpty()) throw JwProtocolException("未读到学校的学期和校区，请先登录教务系统")
        val weeks = nodes.firstOrNull { it.id == "selectTR_ZC" }?.descendants()?.filter { "selectTH" in it.classes && "displaynone" !in it.classes }
            ?.mapNotNull { it.attrs["value"]?.toIntOrNull()?.takeIf { n -> n in 1..53 } }?.distinct()?.toList().orEmpty()
        val fields = nodes.filter { it.tag == "input" }.associate { it.id to it.attrs["value"].orEmpty() }
        val currentTerm = selected("dm_cx").ifBlank { "${fields["xnm"]}-${fields["xqm"]}" }
        if (terms.none { it.id == currentTerm }) throw JwProtocolException("学校当前学期无法识别，请重新读取")
        return JwRoomOptions(terms, campuses, select("cdlb_id"), currentTerm, selected("xqh_id").ifBlank { campuses.first().id }, weeks,
            fields.filterKeys { it in setOf("cdjylx", "sfbhkc") })
    }

    fun choices(data: JsonElement?, id: String, label: String): List<JwRoomOption> {
        val rows = data as? JsonArray ?: throw JwProtocolException("学校筛选列表格式需要适配")
        return rows.map { item ->
            val row = item as? JsonObject ?: throw JwProtocolException("学校筛选选项不完整")
            JwRoomOption(row.text(id), row.text(label)).also {
                if (it.id.isBlank() || it.name.isBlank()) throw JwProtocolException("学校筛选选项缺少编号或名称")
            }
        }.distinctBy { it.id }
    }

    fun scope(options: JwRoomOptions, term: String, campus: String, dynamic: JsonObject, termData: JsonObject?): JwRoomScope {
        val t = options.terms.singleOrNull { it.id == term } ?: throw JwProtocolException("所选学期已变化，请重新读取")
        val c = options.campuses.singleOrNull { it.id == campus } ?: throw JwProtocolException("所选校区已变化，请重新读取")
        val weeks = if (termData == null) options.weeks else {
            val list = termData["nxqzcList"] as? JsonArray ?: throw JwProtocolException("未读到所选学期周次，请重新读取")
            list.mapNotNull { (it as? JsonObject)?.takeIf { row -> row.text("zczt") != "0" }?.text("dxqzc")?.toIntOrNull()?.takeIf { n -> n in 1..53 } }.distinct()
        }
        val periods = choices(dynamic["jcList"], "JCMC", "JCMC")
        if (weeks.isEmpty() || periods.isEmpty() || periods.any { it.id.toIntOrNull() !in 1..53 })
            throw JwProtocolException("学校尚未提供所选学期的完整周次或节次")
        return JwRoomScope(t, c, weeks, periods, choices(dynamic["lhList"], "JXLDM", "JXLMC"), options.categories)
    }

    fun fields(query: JwRoomQuery, scope: JwRoomScope, extras: Map<String, String>, subcategories: List<JwRoomOption>, page: Int): List<Pair<String, String>> {
        val error = JwRoomRules.validation(query)
        if (error.isNotBlank()) throw JwProtocolException(error)
        if (page !in 1..10000 || query.weeks.any { it !in scope.weeks } || query.periods.any { n -> scope.periods.none { it.id == n.toString() } } ||
            (query.building.isNotEmpty() && scope.buildings.none { it.id == query.building }) ||
            (query.category.isNotEmpty() && scope.categories.none { it.id == query.category }) ||
            (query.subcategory.isNotEmpty() && subcategories.none { it.id == query.subcategory }))
            throw JwProtocolException("筛选选项已变化，请重新选择后查询")
        val term = query.termId.split('-')
        if (term.size != 2) throw JwProtocolException("学年学期格式需要适配")
        return listOf("xqh_id" to query.campusId, "xnm" to term[0], "xqm" to term[1],
            "cdlb_id" to query.category, "cdejlb_id" to query.subcategory, "qszws" to query.minSeats,
            "jszws" to query.maxSeats, "cdmc" to query.name.trim(), "lh" to query.building, "jyfs" to "0",
            "cdjylx" to extras["cdjylx"].orEmpty(), "sfbhkc" to extras["sfbhkc"].orEmpty(),
            "zcd" to JwRoomRules.mask(query.weeks), "xqj" to query.days.distinct().sorted().joinToString(","),
            "jcd" to JwRoomRules.mask(query.periods), "_search" to "false", "queryModel.showCount" to PAGE_SIZE.toString(),
            "queryModel.currentPage" to page.toString(), "queryModel.sortName" to "cdbh", "queryModel.sortOrder" to "asc", "time" to "0")
    }

    fun page(raw: String, page: Int, campusId: String = ""): JwRoomPage {
        val data = json(raw) as? JsonObject ?: throw JwProtocolException("学校教室列表格式需要适配")
        val rows = data["items"] as? JsonArray ?: throw JwProtocolException("学校没有返回教室列表")
        val total = data.text("totalResult").toIntOrNull() ?: throw JwProtocolException("学校没有返回教室总数")
        if (total < 0 || data.text("currentPage").toIntOrNull() != page || rows.size > PAGE_SIZE ||
            rows.size != (total - (page - 1) * PAGE_SIZE).coerceIn(0, PAGE_SIZE))
            throw JwProtocolException("学校分页数据不完整或已变化，请重新查询")
        val rooms = rows.map { item ->
            val row = item as? JsonObject ?: throw JwProtocolException("教室信息不完整")
            if (campusId.isNotEmpty() && row.text("xqh_id").isNotEmpty() && row.text("xqh_id") != campusId)
                throw JwProtocolException("学校返回的教室校区与筛选不一致，请重新查询")
            JwFreeRoom(row.text("cd_id"), row.text("cdbh"), row.text("cdmc"), row.text("xqmc"), row.text("jxlmc").ifBlank { row.text("lh") },
                row.text("lch"), row.text("cdlbmc"), row.text("zws"), row.text("kszws1")).also {
                if (it.id.isBlank() || it.name.isBlank()) throw JwProtocolException("教室缺少编号或名称，请重新查询")
            }
        }
        if (rooms.distinctBy { it.id }.size != rooms.size) throw JwProtocolException("学校教室列表存在重复项，请重新查询")
        return JwRoomPage(rooms, total, page)
    }
}

/** 空闲教室的常用时段（2026-11-27 改版：打开就按「今天 · 此刻」查，不用先勾周次节次）。 */
enum class JwRoomSlot(val label: String) { Now("此刻起"), Morning("上午"), Afternoon("下午"), Evening("晚上"), AllDay("全天") }

/** 一栋楼里已加载的空教室。 */
data class JwRoomGroup(val building: String, val rooms: List<JwFreeRoom>)

object JwRoomPlanner {
    /** 学校每页给多少间。 */
    const val PAGE_SIZE: Int = JwRoomParser.PAGE_SIZE

    /** 座位档位：不限 / 30+ / 60+ / 100+。 */
    val SEAT_STEPS: List<Int> = listOf(0, 30, 60, 100)

    /** 学校的第 [period] 节属于上午 / 下午 / 晚上：按本机作息的上课时间分；作息里没有的节次按常见 5 + 5 + 晚课推。 */
    fun half(period: Int, semester: Semester): JwRoomSlot {
        val start = semester.validPeriods.firstOrNull { it.period == period }?.startTime
        if (start != null) return when {
            start.hour < 12 -> JwRoomSlot.Morning
            start.hour < Semester.EVENING_START_HOUR -> JwRoomSlot.Afternoon
            else -> JwRoomSlot.Evening
        }
        return when {
            period > 10 -> JwRoomSlot.Evening
            period > 5 -> JwRoomSlot.Afternoon
            else -> JwRoomSlot.Morning
        }
    }

    /**
     * 某个时段对应学校的哪几节。「此刻起」= 还没下课的第一节到这半天结束（比如 15:00 → 第 7–10 节）；
     * 今天的课都上完了返回空。
     */
    fun periods(slot: JwRoomSlot, schoolPeriods: List<Int>, semester: Semester, now: LocalTime): List<Int> {
        val sorted = schoolPeriods.distinct().sorted()
        return when (slot) {
            JwRoomSlot.AllDay -> sorted
            JwRoomSlot.Now -> {
                val first = sorted.firstOrNull { p ->
                    val end = semester.validPeriods.firstOrNull { it.period == p }?.endTime
                    end != null && now <= end
                } ?: return emptyList()
                val part = half(first, semester)
                sorted.filter { it >= first && half(it, semester) == part }
            }
            else -> sorted.filter { half(it, semester) == slot }
        }
    }

    /** 给 Swift：全部时段（不用在 Swift 里写 Kotlin 枚举成员名）。 */
    val SLOTS: List<JwRoomSlot> = JwRoomSlot.entries

    /** 给 Swift：时间用 "HH:mm"，不用桥 LocalTime；认不出按 00:00。 */
    fun periodsAt(slot: JwRoomSlot, schoolPeriods: List<Int>, semester: Semester, hhmm: String): List<Int> =
        periods(slot, schoolPeriods, semester, hhmm.toLocalTimeOrNull() ?: LocalTime(0, 0))

    /** 「第 7–10 节」/「第 1、3 节」 */
    fun periodLabel(periods: List<Int>): String {
        val p = periods.distinct().sorted()
        if (p.isEmpty()) return ""
        val contiguous = p.last() - p.first() + 1 == p.size
        return when {
            p.size == 1 -> "第 ${p.first()} 节"
            contiguous -> "第 ${p.first()}–${p.last()} 节"
            else -> "第 " + p.joinToString("、") + " 节"
        }
    }

    /** 「主楼-1002」在主楼分组里只写「1002」；名字不带楼名时原样。 */
    fun roomNumber(room: JwFreeRoom): String {
        val name = room.name.trim()
        val building = room.building.trim()
        if (building.isEmpty()) return name
        for (sep in listOf("-", "－", "—", " ")) if (name.startsWith(building + sep)) return name.removePrefix(building + sep).ifBlank { name }
        return name
    }

    /** 按楼分组，组和组内保持学校返回的顺序。 */
    fun groups(rooms: List<JwFreeRoom>): List<JwRoomGroup> =
        rooms.groupBy { it.building.ifBlank { "其他" } }.map { (building, list) -> JwRoomGroup(building, list) }
}

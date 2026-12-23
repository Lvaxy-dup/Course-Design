package com.dshaness.coursetable.jw

import com.dshaness.coursetable.data.toLocalDateOrNull
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class JwSchoolCalendar(val startDate: String, val totalWeeks: Int) {
    companion object {
        fun read(root: JsonObject): JwSchoolCalendar {
            val weeks = (root["weekNum"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val first = weeks.firstOrNull { it.field("zs") == "1" }?.field("rq")?.substringBefore('/')
            val start = first?.toLocalDateOrNull()?.takeIf { it.dayOfWeek.isoDayNumber == 1 }
                ?: throw JwProtocolException("学校未返回第一周周一日期，无法准确对齐课表，未保存")
            val total = weeks.mapNotNull { it.field("zs").toIntOrNull() }.maxOrNull()
                ?.takeIf { it in 1..60 } ?: throw JwProtocolException("学校未返回有效总周数，未保存")
            if (weeks.any { week ->
                val number = week.field("zs").toIntOrNull()
                number == null || number !in 1..total ||
                    week.field("rq").substringBefore('/') != start.plus(DatePeriod(days = (number - 1) * 7)).toString()
            }) throw JwProtocolException("学校校历日期不连续，未保存")
            return JwSchoolCalendar(start.toString(), total)
        }

        fun startDateOrNull(root: JsonObject): String? = try {
            read(root).startDate
        } catch (_: JwProtocolException) {
            null
        }

        private fun JsonObject.field(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}

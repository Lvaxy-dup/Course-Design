package com.dshaness.coursetable.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

data class JwExamStatus(val label: String, val urgent: Boolean = false, val ended: Boolean = false, val startsAt: Long? = null)

/** 学校时间按上海时区解释；解析不了的时间保留原文，不捏造倒计时。 */
object JwExamCountdown {
    private val datePattern = Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})""")
    private val timePattern = Regex("""(\d{1,2})[:：](\d{2})""")
    private val zone = TimeZone.of("Asia/Shanghai")

    fun status(raw: String, nowEpochMs: Long): JwExamStatus = runCatching {
        val match = datePattern.find(raw) ?: return JwExamStatus("时间待公布")
        val date = LocalDate(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt())
        val times = timePattern.findAll(raw.substring(match.range.last + 1)).take(2).map {
            LocalTime(it.groupValues[1].toInt(), it.groupValues[2].toInt())
        }.toList()
        val today = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone).date
        val days = today.daysUntil(date)
        val start = LocalDateTime(date, times.firstOrNull() ?: LocalTime(0, 0)).toInstant(zone).toEpochMilliseconds()
        val end = times.getOrNull(1)?.let {
            LocalDateTime(if (it < times[0]) date.plus(DatePeriod(days = 1)) else date, it).toInstant(zone).toEpochMilliseconds()
        }
        when {
            end != null && nowEpochMs >= end -> JwExamStatus("已结束", ended = true, startsAt = start)
            days < 0 && end == null -> JwExamStatus("已结束", ended = true, startsAt = start)
            end != null && nowEpochMs >= start -> JwExamStatus("正在考试", urgent = true, startsAt = start)
            times.isNotEmpty() && nowEpochMs >= start -> JwExamStatus("已开始", startsAt = start)
            days == 0 && times.isNotEmpty() -> {
                val minutes = ((start - nowEpochMs + 59_999) / 60_000).coerceAtLeast(1)
                val remaining = if (minutes >= 60) "${minutes / 60}小时${minutes % 60}分" else "${minutes}分钟"
                JwExamStatus("距开始 $remaining", urgent = true, startsAt = start)
            }
            days == 0 -> JwExamStatus("今天考试", urgent = true, startsAt = start)
            days == 1 -> JwExamStatus("明天考试", urgent = true, startsAt = start)
            else -> JwExamStatus("还有 $days 天", urgent = days <= 3, startsAt = start)
        }
    }.getOrElse { JwExamStatus("时间待确认") }
}

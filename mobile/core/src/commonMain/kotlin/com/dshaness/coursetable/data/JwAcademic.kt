package com.dshaness.coursetable.data

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable

/** 学年以起始年表示；界面上的第一、二学期分别对应正方的 3、12。 */
@Serializable
data class JwAcademicTerm(val year: Int, val semester: Int) {
    init { require(year in 1900..2200 && semester in 1..2) }
    val schoolTerm: String get() = if (semester == 1) "3" else "12"
    val yearLabel: String get() = "$year-${year + 1}"
    val label: String get() = "$yearLabel 第${semester}学期"

    companion object {
        fun fromSchool(year: String, term: String): JwAcademicTerm? {
            val start = year.toIntOrNull()?.takeIf { it in 1900..2200 } ?: return null
            val semester = when (term) { "3" -> 1; "12" -> 2; else -> return null }
            return JwAcademicTerm(start, semester)
        }

        /** 未登录时仅用于选择器初值；登录后以学校返回的当前学期为准。 */
        fun at(epochMs: Long): JwAcademicTerm {
            val today = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.of("Asia/Shanghai"))
            return JwAcademicTerm(if (today.monthNumber >= 8) today.year else today.year - 1,
                if (today.monthNumber >= 8 || today.monthNumber == 1) 1 else 2)
        }
    }
}

data class JwAcademicOptions(val current: JwAcademicTerm, val years: List<Int>)

/** 每个学期独立缓存，切换查询不能把旧学期的数据显示为新学期。 */
@Serializable
data class JwAcademicResult(
    val term: JwAcademicTerm,
    val grades: List<JwTable> = emptyList(),
    val exams: List<JwTable> = emptyList(),
    val updatedAtEpochMs: Long = 0L,
    val error: String = "",
    /**
     * 成绩 / 考试这一半是否**成功读到过**（哪怕是空表）。新旧对比只比读到过的那一半，
     * 第一次读到只记个底（见 [JwAcademicWatch.diff]）。老缓存没有这两个字段，按 false 读进来。
     */
    val gradesLoaded: Boolean = false,
    val examsLoaded: Boolean = false,
)

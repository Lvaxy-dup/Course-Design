package com.dshaness.coursetable.data

import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn

/**
 * Wall-clock arithmetic on [LocalTime].
 *
 * kotlinx-datetime does not offer plus/minus on LocalTime (checked against both 0.6.2 and 0.8.0),
 * so the couple of operations this app needs live here. Plain integer arithmetic on
 * seconds-of-day keeps them pure, exact, and identical on every platform.
 */
private const val SECONDS_PER_DAY = 24 * 60 * 60
private const val SECONDS_PER_MINUTE = 60

/** This time shifted by [minutes] (negative goes backwards), wrapping at midnight. */
fun LocalTime.plusMinutes(minutes: Int): LocalTime {
    var seconds = (toSecondOfDay() + minutes * SECONDS_PER_MINUTE) % SECONDS_PER_DAY
    if (seconds < 0) seconds += SECONDS_PER_DAY
    val hour = seconds / 3600
    val minute = seconds % 3600 / SECONDS_PER_MINUTE
    return LocalTime(hour, minute, seconds % SECONDS_PER_MINUTE)
}

/**
 * Whole minutes from this time to [other], truncated toward zero -- the same result the old
 * java.time code produced with Duration.between(a, b).toMinutes().
 */
fun LocalTime.minutesUntil(other: LocalTime): Int =
    (other.toSecondOfDay() - toSecondOfDay()) / SECONDS_PER_MINUTE

/** Today's date in the system time zone. */
fun currentDate(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** The current wall-clock time in the system time zone. */
fun currentTime(): LocalTime =
    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time

/** This date shifted by [days]. */
fun LocalDate.plusDays(days: Int): LocalDate = plus(days, DateTimeUnit.DAY)

/** Day as M/d, e.g. 9/1. */
fun LocalDate.shortLabel(): String = "${monthNumber}/${dayOfMonth}"

/** Day as MM/dd, e.g. 09/01. */
fun LocalDate.paddedLabel(): String =
    "${monthNumber.toString().padStart(2, '0')}/${dayOfMonth.toString().padStart(2, '0')}"

/** Day as 9月1日 (Chinese month/day suffix). */
fun LocalDate.chineseLabel(): String = "${monthNumber}\u6708${dayOfMonth}\u65e5"

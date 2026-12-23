package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals

class CourseDisplayTest {

    @Test
    fun blankCourseStillHasReadableTitleAndFields() {
        val course = Course(name = "   ", teacher = "", location = "")
        assertEquals("未命名课程", CourseDisplay.title(course))
        assertEquals("未填写", CourseDisplay.value(course.teacher))
        assertEquals("未填写", CourseDisplay.value(course.location))
        assertEquals("周一 第1节", CourseDisplay.whenLabel(course))
        assertEquals("每周", CourseDisplay.weeks(course))
    }

    @Test
    fun missingTeacherAndLocationAreFilledIndependently() {
        val course = Course(name = "高等数学", teacher = "", location = "教三-201")
        assertEquals("高等数学", CourseDisplay.title(course))
        assertEquals("未填写", CourseDisplay.value(course.teacher))
        assertEquals("教三-201", CourseDisplay.value(course.location))
    }

    @Test
    fun invalidWeekdayFallsBackInsteadOfCrashing() {
        val course = Course(name = "课", weekday = 0)
        assertEquals("未填写", CourseDisplay.weekday(course))
        val course2 = Course(name = "课", weekday = 9)
        assertEquals("未填写", CourseDisplay.weekday(course2))
    }

    @Test
    fun periodRangeIsNormalized() {
        val course = Course(name = "课", startPeriod = 5, endPeriod = 3)
        assertEquals("第5节", CourseDisplay.periods(course))
        assertEquals("第3-5节", CourseDisplay.periods(Course(name = "课", startPeriod = 3, endPeriod = 5)))
    }

    @Test
    fun weeksTextWinsWhenPresent() {
        val course = Course(name = "课", weeksText = "1-16周(单)", weeks = listOf(1, 3, 5))
        assertEquals("1-16周(单)", CourseDisplay.weeks(course))
    }
}

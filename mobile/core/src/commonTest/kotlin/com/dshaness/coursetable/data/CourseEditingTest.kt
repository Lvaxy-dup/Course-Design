package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 编辑课程的两个助手：新建、按界面字段拼。
 *
 * 这两个是专门为 iOS 出的接口（Swift 用不了 Kotlin 的默认参数），所以行为要盯住——
 * 尤其「周次文本 → 周次集合」的解析和「结束节次不能小于开始节次」这两条。
 */
class CourseEditingTest {

    @Test
    fun `新建的课程 id 各不相同`() {
        val a = blankCourse(weekday = 1, startPeriod = 1)
        val b = blankCourse(weekday = 1, startPeriod = 1)
        assertNotEquals(a.id, b.id)
        assertTrue(a.id.isNotBlank())
    }

    @Test
    fun `新建时结束节次跟着开始节次`() {
        val course = blankCourse(weekday = 3, startPeriod = 5)
        assertEquals(3, course.weekday)
        assertEquals(5, course.startPeriod)
        assertEquals(5, course.endPeriod)
        assertTrue(course.name.isEmpty())
    }

    @Test
    fun `指定起止节次时会把结束夹到不早于开始`() {
        val course = blankCourse(weekday = 2, startPeriod = 4, endPeriod = 2)
        assertEquals(4, course.startPeriod)
        assertEquals(4, course.endPeriod)
    }

    @Test
    fun `周次文本会被解析成周次集合`() {
        val edited = blankCourse(weekday = 1, startPeriod = 1)
            .withEdits(
                name = "  高等数学  ",
                teacher = " 张伟 ",
                location = " 教三-201 ",
                weekday = 2,
                startPeriod = 3,
                endPeriod = 4,
                weeksText = "1-16周(单)",
                colorIndex = 2,
            )

        assertEquals("高等数学", edited.name, "首尾空格要去掉")
        assertEquals("张伟", edited.teacher)
        assertEquals("教三-201", edited.location)
        assertEquals(2, edited.weekday)
        assertEquals(3, edited.startPeriod)
        assertEquals(4, edited.endPeriod)
        assertEquals(listOf(1, 3, 5, 7, 9, 11, 13, 15), edited.weeks, "单周要解析对")
        assertEquals("1-16周(单)", edited.weeksText, "原样回显")
        assertEquals(2, edited.colorIndex)
    }

    @Test
    fun `周次留空表示每周都上`() {
        val edited = blankCourse(weekday = 1, startPeriod = 1)
            .withEdits("英语", "", "", 1, 1, 1, "   ", -1)
        assertTrue(edited.weeks.isEmpty(), "留空 → 空集合 = 每周")
        assertEquals("", edited.weeksText)
    }

    @Test
    fun `结束节次早于开始时会被纠正`() {
        val edited = blankCourse(weekday = 1, startPeriod = 1)
            .withEdits("课", "", "", 1, 5, 2, "", -1)
        assertEquals(5, edited.startPeriod)
        assertEquals(5, edited.endPeriod)
    }

    @Test
    fun `id 和备注不会被编辑弹窗改掉`() {
        val original = blankCourse(weekday = 1, startPeriod = 1)
            .copy(name = "旧名", note = "学分:3.0")
        val edited = original.withEdits("新名", "", "", 1, 1, 2, "", -1)
        assertEquals(original.id, edited.id)
        assertEquals("学分:3.0", edited.note)
    }
}

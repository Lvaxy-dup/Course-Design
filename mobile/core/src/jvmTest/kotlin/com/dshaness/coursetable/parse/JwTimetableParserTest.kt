package com.dshaness.coursetable.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 使用模拟的正方教务系统 `/kbcx/xskbcx_cxXsgrkb.html` 响应做回归。
 * 仅保存解析所需字段，师生姓名、学号和教学班均使用虚拟值。
 */
class JwTimetableParserTest {

    private fun fixture(): String =
        requireNotNull(javaClass.getResourceAsStream("/jw_kblist.json")) {
            "缺少测试样本 jw_kblist.json"
        }.bufferedReader().use { it.readText() }

    @Test
    fun `解析出全部 23 条课程`() {
        val result = JwTimetableParser.parse(fixture())
        assertEquals(23, result.courses.size)
    }

    @Test
    fun `课表接口的 xsxx 也能给出姓名学号班级`() {
        // 个人信息页坏掉/改版时的兜底：这些字段就在课表接口的 xsxx 里，不用再猜页面。
        val student = requireNotNull(JwTimetableParser.parse(fixture()).student) { "xsxx 没解析出学生信息" }
        assertEquals("测试同学", student.name)
        assertEquals("0000000000", student.studentId)
        assertEquals("计算机2024-3班", student.className)
        assertEquals("计算机科学与技术", student.major)
        assertTrue(student.hasContent)
    }

    @Test
    fun `星期几和节次正确`() {
        val courses = JwTimetableParser.parse(fixture()).courses
        val os = courses.first { it.name == "操作系统" && it.weekday == 1 && it.weeksText == "1-3周,6-9周" }
        assertEquals(1, os.weekday)
        assertEquals(3, os.startPeriod)
        assertEquals(5, os.endPeriod)
    }

    @Test
    fun `周次文本原样保留并解析成集合`() {
        val courses = JwTimetableParser.parse(fixture()).courses
        val os = courses.first { it.weeksText == "1-3周,6-9周" }
        assertEquals(listOf(1, 2, 3, 6, 7, 8, 9), os.weeks)
        assertEquals("1-3周,6-9周", os.weeksLabel)

        val singleWeek = courses.first { it.weeksText == "第13周" }
        assertEquals(listOf(13), singleWeek.weeks)
    }

    @Test
    fun `教室带上校区 教师和备注都取到了`() {
        val courses = JwTimetableParser.parse(fixture()).courses
        val os = courses.first { it.name == "操作系统" && it.weekday == 3 }
        assertEquals("文昌校区 主楼-513", os.location)
        assertEquals("教师22", os.teacher)
        assertTrue("备注里应该有讲课类型", os.note.contains("讲课"))
        assertTrue("备注里应该有学分", os.note.contains("学分:3.0"))
    }

    /**
     * 同一门课在不同周次段可能换教室，教务系统会拆成多条，
     * 解析时必须都留下（马克思主义基本原理在周一就是这种情况）。
     */
    @Test
    fun `同一时段不同周次的课不会被合并掉`() {
        val courses = JwTimetableParser.parse(fixture()).courses
        val marx = courses.filter { it.name == "马克思主义基本原理" && it.weekday == 1 }
        assertEquals(2, marx.size)
        assertEquals(setOf("1-3周,6-10周", "11-17周"), marx.map { it.weeksText }.toSet())
    }

    @Test
    fun `带上了学期名`() {
        val result = JwTimetableParser.parse(fixture())
        assertEquals("2026-2027 第1学期", result.semesterName)
    }

    // ------------------------------------------------------------ 异常输入

    @Test
    fun `返回的不是 JSON 时给空结果而不是崩掉`() {
        assertTrue(JwTimetableParser.parse("<html>请先登录</html>").courses.isEmpty())
    }

    @Test
    fun `没有 kbList 字段时给空结果`() {
        assertTrue(JwTimetableParser.parse("""{"foo":1}""").courses.isEmpty())
    }

    @Test
    fun `缺字段的条目会被跳过而不是产生空课程`() {
        val raw = """
            {"kbList":[
              {"kcmc":"没有星期","jcs":"1-2","zcd":"1周"},
              {"kcmc":"正常课","xqj":"2","jcs":"1-2","zcd":"1周","cdmc":"教1-101","xqmc":"文昌校区","xm":"张老师"}
            ]}
        """.trimIndent()
        val courses = JwTimetableParser.parse(raw).courses
        assertEquals(1, courses.size)
        assertEquals("正常课", courses[0].name)
        assertEquals(2, courses[0].weekday)
    }
}

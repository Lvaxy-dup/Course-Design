package com.dshaness.coursetable.parse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 粘贴文本导入：走的是和 PDF 同一个结果形状，界面才能共用预览 / 导入流程。
 * 真正的解析规则在 CourseParser（那边有 16 个用例），这里盯的是这层的包装行为。
 */
class PastedTextTest {

    private val sample = """
        星期一
        高等数学
        (1-2节)1-16周/场地:教三-201/教师:张伟
        星期三
        大学物理
        (5-6节)1-8周/场地:理科楼-102/教师:李娜
    """.trimIndent()

    @Test
    fun `粘一段课表文字能解析成课程`() {
        val result = parsePastedText(sample)
        assertEquals(2, result.courses.size)
        assertEquals("高等数学", result.courses[0].name)
        assertEquals(1, result.courses[0].weekday)
        assertEquals("大学物理", result.courses[1].name)
        assertEquals(3, result.courses[1].weekday)
        assertTrue(result.warnings.isEmpty(), "认出课程了就不该有警告")
    }

    @Test
    fun `没认出课程时给一条能照做的提示`() {
        val result = parsePastedText("今天天气不错")
        assertTrue(result.courses.isEmpty())
        assertTrue(result.warnings.single().contains("星期"), "提示要说清得带「星期一」这类字样")
    }

    @Test
    fun `空文本也不会崩`() {
        val result = parsePastedText("")
        assertTrue(result.courses.isEmpty())
        assertEquals(1, result.warnings.size)
    }
}

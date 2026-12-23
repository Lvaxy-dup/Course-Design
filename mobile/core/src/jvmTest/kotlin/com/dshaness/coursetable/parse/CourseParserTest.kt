package com.dshaness.coursetable.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseParserTest {

    // ---------------------------------------------------------------- 周次

    @Test
    fun `连续周次`() {
        assertEquals((1..16).toList(), CourseParser.parseWeeks("1-16周"))
    }

    @Test
    fun `不连续周次用逗号分隔`() {
        assertEquals(listOf(1, 2, 3, 6, 7, 8, 9), CourseParser.parseWeeks("1-3周,6-9周"))
    }

    @Test
    fun `单个周次`() {
        assertEquals(listOf(13), CourseParser.parseWeeks("第13周"))
    }

    @Test
    fun `单周`() {
        assertEquals(listOf(1, 3, 5), CourseParser.parseWeeks("1-5周(单)"))
    }

    @Test
    fun `双周`() {
        assertEquals(listOf(2, 4, 6), CourseParser.parseWeeks("1-6周（双）"))
    }

    @Test
    fun `同一段文字里的多个周次会合并去重`() {
        assertEquals((1..9).toList(), CourseParser.parseWeeks("1-5周,4-9周"))
    }

    @Test
    fun `没有周次信息时返回空列表`() {
        assertTrue(CourseParser.parseWeeks("每周").isEmpty())
    }

    // ------------------------------------------------------------ 明细块

    private val detailColumn = """
        操作系统★
        (3-5节)7-9周/校区:文昌校区/场地:主楼-513/教师:教师22/教学班:操作系统-0003/
        教学班组成:计算机2024-3班;计算机2024-4班/考核方式:考试/学分:3.0
        数据结构
        (1-2节)1-16周/场地:教三-201/教师:李文/学分:4.0
    """.trimIndent()

    @Test
    fun `解析明细块列`() {
        val courses = CourseParser.parseDetailBlocks(detailColumn, weekday = 3)
        assertEquals(2, courses.size)

        val first = courses[0]
        assertEquals("操作系统", first.name)
        assertEquals(3, first.weekday)
        assertEquals(3, first.startPeriod)
        assertEquals(5, first.endPeriod)
        assertEquals(listOf(7, 8, 9), first.weeks)
        assertEquals("教师22", first.teacher)
        assertEquals("文昌校区 主楼-513", first.location)
        assertEquals("讲课", first.note.substringBefore(" ·"))

        val second = courses[1]
        assertEquals("数据结构", second.name)
        assertEquals(1, second.startPeriod)
        assertEquals(2, second.endPeriod)
        assertEquals((1..16).toList(), second.weeks)
        assertEquals("教三-201", second.location)
    }

    @Test
    fun `单节写法的括号也能识别`() {
        val text = """
            大学英语
            (2节)1-16周/场地:外语楼-305/教师:王芳
        """.trimIndent()
        val courses = CourseParser.parseDetailBlocks(text, weekday = 5)
        assertEquals(1, courses.size)
        assertEquals(2, courses[0].startPeriod)
        assertEquals(2, courses[0].endPeriod)
    }

    @Test
    fun `解析不出课程名时丢弃该块`() {
        assertTrue(CourseParser.parseDetailBlocks("(1-2节)1-16周", weekday = 1).isEmpty())
    }

    /**
     * 从真实 PDF 里回归出来的两个坑：格子窄的时候，PDF 会把一行文字折成两行，
     * 提取出来就带上换行符。字段值要收紧，课程名换行要能拼回去。
     */
    @Test
    fun `字段值里的折行会被去掉`() {
        val wrapped = """
            高等数学
            (1-2节)1-16周/场地:教三-201/教师:张
            伟/学分:5.0
        """.trimIndent()
        val course = CourseParser.parseDetailBlocks(wrapped, weekday = 1).single()
        assertEquals("张伟", course.teacher)
        assertEquals("教三-201", course.location)
    }

    @Test
    fun `折行的课程名会拼回去`() {
        val wrapped = """
            数据结构与算法
            (3-4节)1-16周/场地:信息楼-402/教师:李文/学分:4.0
            操作系
            统
            (5-6节)7-9周/场地:主楼-513/教师:教师22/学分:3.0
        """.trimIndent()
        val courses = CourseParser.parseDetailBlocks(wrapped, weekday = 2)
        assertEquals(2, courses.size)
        assertEquals("数据结构与算法", courses[0].name)
        assertEquals("操作系统", courses[1].name)
        assertEquals(5, courses[1].startPeriod)
        assertEquals(6, courses[1].endPeriod)
    }

    @Test
    fun `课程名不受页眉文字影响`() {
        val withHeader = """
            2026-2027学年 第1学期 个人课表
            姓名：张三　学号：2024000001
            线性代数
            (5-6节)1-16周(双)/场地:教二-108/教师:赵强/学分:3.0
        """.trimIndent()
        val course = CourseParser.parseDetailBlocks(withHeader, weekday = 4).single()
        assertEquals("线性代数", course.name)
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16), course.weeks)
        assertEquals("赵强", course.teacher)
    }

    // ------------------------------------------------------------ 粘贴文本

    @Test
    fun `粘贴文本按星期切段`() {
        val text = """
            星期一
            高等数学
            (1-2节)1-16周/场地:教三-201/教师:张伟
            星期三
            大学物理
            (5-6节)1-8周/场地:理科楼-102/教师:李娜
        """.trimIndent()
        val courses = CourseParser.parseFreeText(text)
        assertEquals(2, courses.size)
        assertEquals("高等数学", courses[0].name)
        assertEquals(1, courses[0].weekday)
        assertEquals("大学物理", courses[1].name)
        assertEquals(3, courses[1].weekday)
    }

    // ------------------------------------------------------------ 表格结构

    @Test
    fun `用表头中心点定位七列`() {
        val items = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
            .mapIndexed { index, text ->
                TextItem(text = text, x = index * 100f + 20f, y = 10f, width = 40f, height = 12f)
            }
        val columns = CourseParser.detectWeekdayColumns(items)
        assertEquals(7, columns?.size)
        assertEquals(1, columns!!.first().weekday)
        assertEquals(7, columns.last().weekday)
        // 表头中心分别是 40/140/.../640，列宽 100 → 最外侧各留半个列宽
        assertEquals(-10f, columns.first().left, 0.01f)
        assertEquals(690f, columns.last().right, 0.01f)
    }

    /**
     * 真实导出件左边有一栏「1-2节 / 3-4节」的节次标签。
     * 如果第一列直接顶到页面左边缘，这些标签会被当成星期一的内容，
     * 结果就是课程教室里混进一个「1-2节」。
     */
    @Test
    fun `左侧节次栏不会被算进星期一`() {
        val items = buildList {
            // 左侧节次栏，中心 x ≈ 66
            listOf("1-2节", "3-4节").forEachIndexed { row, text ->
                add(TextItem(text, x = 42f, y = 100f + row * 60f, width = 48f, height = 12f))
            }
            // 七个表头，中心 x 从 121 开始，间距 66
            listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
                .forEachIndexed { index, text ->
                    val center = 121f + index * 66f
                    add(TextItem(text, x = center - 22f, y = 10f, width = 44f, height = 12f))
                }
        }
        val columns = CourseParser.detectWeekdayColumns(items)!!

        val gutter = items.first { it.text == "1-2节" }
        val monday = columns.first()
        assertTrue("星期一的左边界应越过节次栏中心", monday.left > gutter.centerX)
        assertTrue("节次标签不该落进任何一列", columns.none { it.contains(gutter) })
    }
}

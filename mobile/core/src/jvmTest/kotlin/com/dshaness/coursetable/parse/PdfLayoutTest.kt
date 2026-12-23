package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.Course
import org.apache.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 拿一份「教务系统风格」的 PDF 端到端回归解析。
 *
 * 样本由 tools/make_sample_timetable_pdf.py 生成（内容是编造的，不含真实学生信息）。
 * 这个测试覆盖了 PDF 取词 → 列定位 → 明细块解析的完整链路，
 * 前面几个坑（左侧节次栏被算进星期一、字段折行、跨节课程）都是它抓出来的。
 */
class PdfLayoutTest {

    private fun parseSample(resource: String = "/sample_timetable.pdf"): List<Course> {
        val stream = requireNotNull(javaClass.getResourceAsStream(resource)) {
            "缺少测试样本 $resource"
        }
        return stream.use { input ->
            PDDocument.load(input).use { document ->
                // 直接跑生产的整页解析逻辑，测试才有意义
                val pages = (0 until document.numberOfPages).map { index ->
                    DesktopPdfText.extractItems(document, index)
                }
                PdfTimetableParser.parsePages(pages).courses
            }
        }
    }

    @Test
    fun `整份样本 PDF 能解析出全部八节课`() {
        val courses = parseSample()
        assertEquals(
            listOf(
                "高等数学", "大学英语", "数据结构", "大学物理",
                "操作系统", "线性代数", "计算机网络", "体育",
            ),
            courses.map { it.name },
        )
    }

    @Test
    fun `星期几与节次正确`() {
        val courses = parseSample().associateBy { it.name }
        assertEquals(1 to 1, courses.getValue("高等数学").let { it.weekday to it.startPeriod })
        assertEquals(1 to 5, courses.getValue("大学英语").let { it.weekday to it.startPeriod })
        assertEquals(2 to 3, courses.getValue("数据结构").let { it.weekday to it.startPeriod })
        assertEquals(3 to 1, courses.getValue("大学物理").let { it.weekday to it.startPeriod })
        assertEquals(4 to 5, courses.getValue("线性代数").let { it.weekday to it.startPeriod })
        assertEquals(5 to 7, courses.getValue("体育").let { it.weekday to it.startPeriod })
    }

    /** 左侧节次栏的「1-2节」曾经被当成星期一格子的内容混进教室名。 */
    @Test
    fun `教室名里不会混进左侧节次栏的文字`() {
        val courses = parseSample().associateBy { it.name }
        assertEquals("教三-201", courses.getValue("高等数学").location)
        assertEquals("外语楼-305", courses.getValue("大学英语").location)
        assertEquals("体育馆", courses.getValue("体育").location)
    }

    /**
     * 格子窄的时候 PDF 会折行：教师:张伟 会被拆成「教师:张」+「伟」，
     * 提取出来带着换行符，必须收紧。
     */
    @Test
    fun `折行的教师名会被拼回去`() {
        val courses = parseSample().associateBy { it.name }
        assertEquals("张伟", courses.getValue("高等数学").teacher)
        assertEquals("王芳", courses.getValue("大学英语").teacher)
        assertEquals("李文", courses.getValue("数据结构").teacher)
        assertEquals("李娜", courses.getValue("大学物理").teacher)
        assertEquals("教师22", courses.getValue("操作系统").teacher)
        assertEquals("赵强", courses.getValue("线性代数").teacher)
        assertEquals("陈静", courses.getValue("计算机网络").teacher)
        assertEquals("刘伟", courses.getValue("体育").teacher)
    }

    /** 课程块后面的内容不能漏到下一块：备注里曾经混进下一个课程名。 */
    @Test
    fun `备注里不会混进下一节课的名字`() {
        val courses = parseSample().associateBy { it.name }
        assertEquals(listOf("学分:5.0"), courses.getValue("高等数学").note.lines())
        assertEquals(listOf("学分:3.0"), courses.getValue("计算机网络").note.lines())
    }

    @Test
    fun `跨节的课程跨度正确`() {
        val os = parseSample().first { it.name == "操作系统" }
        assertEquals(3, os.startPeriod)
        assertEquals(5, os.endPeriod)
        assertEquals(3, os.span)
        assertEquals(listOf(7, 8, 9), os.weeks)
    }

    @Test
    fun `单双周解析正确`() {
        val linear = parseSample().first { it.name == "线性代数" }
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16), linear.weeks)
    }

    // ------------------------------------------------- 多页宽表（真实导出件的版式）

    /**
     * 真实教务系统导出件有两个特点，这个样本专门还原：
     * 1. 表格比 PDF 声明的纸张还宽（MediaBox 595pt，内容排到 825pt）；
     * 2. 表头只印在第一页，后面几页接着排节次。
     * 老代码按页面宽度裁剪列边界，把周六周日压成零宽；又因为没有表头整页跳过第二页。
     */
    @Test
    fun `多页宽表里的课一条都不能丢`() {
        val courses = parseSample("/sample_multipage.pdf")
        assertEquals(
            listOf(
                "JavaEE基础", "操作系统", "操作系统", "软件工程", "马克思主义基本原理",
            ),
            courses.map { it.name }.sorted(),
        )
    }

    @Test
    fun `超出纸张宽度的周六列不会被压成零宽`() {
        val saturday = parseSample("/sample_multipage.pdf").filter { it.weekday == 6 }
        assertEquals(listOf("操作系统", "马克思主义基本原理"), saturday.map { it.name }.sorted())
    }

    @Test
    fun `没有表头的第二页也能解析`() {
        val fromPage2 = parseSample("/sample_multipage.pdf").first { it.name == "软件工程" }
        assertEquals(1, fromPage2.weekday)
        assertEquals(8, fromPage2.startPeriod)
        assertEquals(10, fromPage2.endPeriod)
        assertEquals(listOf(7, 8, 9, 10, 11, 12, 13, 14), fromPage2.weeks)
    }
}

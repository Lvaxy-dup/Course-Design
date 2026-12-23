package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.Course
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * PDFKit 取词层的回归测试，跑在 iOS 模拟器上：`./build.sh :core:iosSimulatorArm64Test`。
 *
 * 断言的是和 [PdfLayoutTest]（JVM + PDFBox）**同一批结论**——同一份样本 PDF，
 * iOS 这条链路必须解析出同样的课程。样本由 base64 生成进来（见 core/build.gradle.kts），
 * 所以两边用的确定是同一份文件，不会出现「样本悄悄不一致」。
 *
 * 这条测试的价值在于：取词层是整条流水线里唯一的平台代码，而它下面每一行解析规则
 * 都已经被 JVM 上的 70 个测试盯着。取词层只要产出正确的 [TextItem]，下游就没得可错。
 */
class PdfKitTextReaderTest {

    private fun parsePages(base64: String): List<List<TextItem>> =
        PdfKitTextReader().readPages(base64.decodeBase64())

    private fun parseCourses(base64: String): List<Course> =
        PdfTimetableParser.parsePages(parsePages(base64)).courses

    /**
     * 这条是取词层最关键的约定：**表头必须是一段一段分开的文字**。
     *
     * 如果哪天有人图省事改用 `PDFSelection.selectionsByLine()`，整个表头行会并成一段，
     * `CourseParser.detectWeekdayColumns` 只找得到一个锚点（它要求至少 5 个），
     * 于是整份 PDF 一节课都解析不出来。那时这条测试会先炸，比端到端失败好定位得多。
     */
    @Test
    fun `表头的七个星期几必须是七段独立文字`() {
        val headers = parsePages(TestPdfSamples.sampleTimetableBase64)
            .first()
            .filter { PdfTextLayout.isWeekdayHeader(it) }

        assertEquals(7, headers.size, "表头应该正好七段，实际：${headers.map { it.text }}")
        assertEquals(
            7,
            headers.map { it.centerX }.distinct().size,
            "七段表头的中心点应该互不相同，否则列定位会退化",
        )
        assertTrue(
            headers.map { it.x }.zipWithNext().all { (a, b) -> b > a },
            "从左到右 x 必须递增",
        )
    }

    @Test
    fun `整份样本 PDF 能解析出全部八节课`() {
        val courses = parseCourses(TestPdfSamples.sampleTimetableBase64)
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
        val courses = parseCourses(TestPdfSamples.sampleTimetableBase64).associateBy { it.name }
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
        val courses = parseCourses(TestPdfSamples.sampleTimetableBase64).associateBy { it.name }
        assertEquals("教三-201", courses.getValue("高等数学").location)
        assertEquals("外语楼-305", courses.getValue("大学英语").location)
        assertEquals("体育馆", courses.getValue("体育").location)
    }

    /** 格子窄的时候 PDF 会折行：教师:张伟 被拆成「教师:张」+「伟」，必须收紧拼回去。 */
    @Test
    fun `折行的教师名会被拼回去`() {
        val courses = parseCourses(TestPdfSamples.sampleTimetableBase64).associateBy { it.name }
        assertEquals("张伟", courses.getValue("高等数学").teacher)
        assertEquals("王芳", courses.getValue("大学英语").teacher)
        assertEquals("李文", courses.getValue("数据结构").teacher)
        assertEquals("李娜", courses.getValue("大学物理").teacher)
        assertEquals("教师22", courses.getValue("操作系统").teacher)
        assertEquals("赵强", courses.getValue("线性代数").teacher)
        assertEquals("陈静", courses.getValue("计算机网络").teacher)
        assertEquals("刘伟", courses.getValue("体育").teacher)
    }

    @Test
    fun `跨节与单双周都正确`() {
        val courses = parseCourses(TestPdfSamples.sampleTimetableBase64)
        val os = courses.first { it.name == "操作系统" }
        assertEquals(3, os.startPeriod)
        assertEquals(5, os.endPeriod)
        assertEquals(3, os.span)
        assertEquals(listOf(7, 8, 9), os.weeks)

        val linear = courses.first { it.name == "线性代数" }
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16), linear.weeks)
    }

    /**
     * 真实导出件的两个版式坑：表格比纸张还宽（后面几列容易被压成零宽）、
     * 表头只印在第一页（第二页没有表头就得沿用第一页的列）。
     */
    @Test
    fun `多页宽表里的课一条都不能丢`() {
        val courses = parseCourses(TestPdfSamples.sampleMultipageBase64)
        assertEquals(
            listOf("JavaEE基础", "操作系统", "操作系统", "软件工程", "马克思主义基本原理"),
            courses.map { it.name }.sorted(),
        )

        val saturday = courses.filter { it.weekday == 6 }
        assertEquals(listOf("操作系统", "马克思主义基本原理"), saturday.map { it.name }.sorted())

        val fromPage2 = courses.first { it.name == "软件工程" }
        assertEquals(1, fromPage2.weekday)
        assertEquals(8, fromPage2.startPeriod)
        assertEquals(10, fromPage2.endPeriod)
        assertEquals(listOf(7, 8, 9, 10, 11, 12, 13, 14), fromPage2.weeks)
    }

    @Test
    fun `空输入不会崩`() {
        assertEquals(emptyList(), PdfKitTextReader().readPages(ByteArray(0)))
        assertEquals(emptyList(), PdfKitTextReader().readPages(byteArrayOf(1, 2, 3, 4)))
    }
}

@OptIn(ExperimentalEncodingApi::class)
private fun String.decodeBase64(): ByteArray = Base64.decode(this)

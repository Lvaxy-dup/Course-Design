package com.dshaness.coursetable.parse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 个人信息页 / 成绩页 / 考试页 / 首页菜单的解析回归。
 *
 * 样本是脱敏的手写 fixture（见 JwPortalFixtures）：值全是占位符，结构按 JW-PORTAL-MAP
 * 记录的标签名来。**没有真实页面的 DOM 之前，这里就是在守住「标签驱动的解析规则」**。
 */
class JwPortalParserTest {

    @Test
    fun personalInfoGroupedByTabsInPageOrder() {
        val profile = JwProfileParser.parse(JwPortalFixtures.profileHtml)
        assertEquals(listOf("基本信息", "学籍信息", "联系方式"), profile.groups.map { it.title })
    }

    @Test
    fun identityFieldsComeFromKnownLabels() {
        val profile = JwProfileParser.parse(JwPortalFixtures.profileHtml)
        assertEquals("张三", profile.name)
        assertEquals("2023000000", profile.studentId)
        assertEquals("示例学院", profile.college)
        assertEquals("示例专业", profile.major)
        assertEquals("示例2301班", profile.className)
    }

    @Test
    fun nameExactMatchNotPinyin() {
        val profile = JwProfileParser.parse(JwPortalFixtures.profileHtml)
        assertEquals("张三", profile.name)
        assertTrue(
            profile.groups.flatMap { it.fields }.any { it.label == "姓名拼音" && it.value == "ZHANG SAN" },
            "姓名拼音应该作为普通字段保留",
        )
    }

    @Test
    fun basicInfoFormGroupLayout() {
        val basic = JwProfileParser.parse(JwPortalFixtures.profileHtml).groups.first { it.title == "基本信息" }
        val labels = basic.fields.map { it.label }
        assertTrue(labels.containsAll(listOf("学号", "姓名", "性别", "出生日期", "民族")), "实际标签：" + labels)
    }

    @Test
    fun enrollmentInfoTableLayoutSplitsPairs() {
        val enroll = JwProfileParser.parse(JwPortalFixtures.profileHtml).groups.first { it.title == "学籍信息" }
        val labels = enroll.fields.map { it.label }
        assertTrue(labels.containsAll(listOf("学院名称", "系名称", "专业名称", "班级名称", "学制", "学籍状态")))
    }

    @Test
    fun contactGroupParsed() {
        val contact = JwProfileParser.parse(JwPortalFixtures.profileHtml).groups.first { it.title == "联系方式" }
        assertEquals("13800000000", contact.fields.first { it.label == "手机号码" }.value)
    }

    @Test
    fun flatLayoutWithoutTabAnchorsStillGroups() {
        val profile = JwProfileParser.parse(JwPortalFixtures.profileFlatHtml)
        assertEquals("张三", profile.name)
        assertEquals("2023000000", profile.studentId)
        assertTrue(profile.groups.isNotEmpty(), "至少应该有一个分组")
    }

    @Test
    fun photoPathKeepsParamsAndDropsAmpEntity() {
        val path = JwProfileParser.parse(JwPortalFixtures.profileHtml).photoPath
        assertEquals(
            "/jwglxt/photo/photo_cxEncodedXszp.html?type=2&encodeXhid=AbC123xyz&zplx=rxhzp",
            path,
        )
    }

    @Test
    fun photoPathBuiltFromEncodedIdWhenAbsent() {
        val path = JwProfileParser.extractPhotoPath("<div data-encodeXhid=\"XY9\"></div>")
        assertEquals("/jwglxt/photo/photo_cxEncodedXszp.html?type=2&encodeXhid=XY9&zplx=rxhzp", path)
    }

    @Test
    fun photoPathEmptyWhenNoPhotoEntry() {
        assertEquals("", JwProfileParser.extractPhotoPath("<html><body>没有照片</body></html>"))
    }

    @Test
    fun gradePageParsesIntoTables() {
        val tables = JwTableParser.parse(JwPortalFixtures.gradeHtml)
        assertEquals(1, tables.size)
        val table = tables[0]
        assertEquals(
            listOf("学年", "学期", "课程名称", "成绩", "学分", "绩点", "课程性质"),
            table.headers,
        )
        assertEquals(2, table.rows.size)
        assertEquals("高等数学", table.rows[0][2])
        assertEquals("92", table.rows[0][3])
    }

    @Test
    fun examPageKeepsCaptionAsTitle() {
        val tables = JwTableParser.parse(JwPortalFixtures.examHtml)
        assertEquals(1, tables.size)
        assertEquals("考试安排", tables[0].title)
        assertEquals("高等数学", tables[0].rows[0][0])
    }

    @Test
    fun nonTablePagesGiveEmptyTables() {
        assertTrue(JwTableParser.parse("<html><body>请先登录</body></html>").isEmpty())
        assertTrue(JwTableParser.parse("").isEmpty())
    }

    @Test
    fun menuParserReadsRealNamesAndStripsScopePrefix() {
        val titles = JwMenuParser.parse(JwPortalFixtures.menuHtml)
        assertEquals("个人课表查询", titles["/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151"])
        assertEquals("学生成绩查询", titles["/cjcx/cjcx_cxDgXscj.html"])
        assertEquals("学籍异动申请", titles["/xjyd/xjydsq_cxXjydsq.html?doType=details"])
        assertEquals(3, titles.size)
    }

    @Test
    fun brokenInputDoesNotThrow() {
        assertEquals(0, JwProfileParser.parse("").groups.size)
        assertEquals("", JwProfileParser.parse("").name)
        assertTrue(JwMenuParser.parse("<html></html>").isEmpty())
        assertTrue(JwProfileParser.parse("<table><tr><td>学号<td>2023").groups.size <= 1)
    }
}

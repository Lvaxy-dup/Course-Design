package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JwMenuGlyphTest {

    @Test
    fun `具体的词先于泛词`() {
        assertEquals(JwMenuGlyph.Warning, jwMenuGlyph("学业预警处理查询"))
        assertEquals(JwMenuGlyph.Trend, jwMenuGlyph("学生学业情况查询"))
        assertEquals(JwMenuGlyph.Swap, jwMenuGlyph("学籍异动审批状态"))
        assertEquals(JwMenuGlyph.Room, jwMenuGlyph("空教室查询"))
        assertEquals(JwMenuGlyph.Timetable, jwMenuGlyph("学生课表查询(新)"))
        assertEquals(JwMenuGlyph.IdCard, jwMenuGlyph("学生个人信息维护"))
        assertEquals(JwMenuGlyph.Search, jwMenuGlyph("信息查询"))
        assertEquals(JwMenuGlyph.Edit, jwMenuGlyph("信息维护"))
    }

    @Test
    fun `运行时才知道名字的报名申请也能配上`() {
        assertEquals(JwMenuGlyph.Exam, jwMenuGlyph("等级考试报名"))
        assertEquals(JwMenuGlyph.Grades, jwMenuGlyph("成绩学分认定申请"))
        assertEquals(JwMenuGlyph.Form, jwMenuGlyph("学生资助申请"))
        assertEquals(JwMenuGlyph.Document, jwMenuGlyph("xjydsq"))
    }

    @Test
    fun `目录里写死名字的条目都有专属图标`() {
        val titles = (JwMenuCatalog.academics + JwMenuCatalog.personalInfo + JwMenuCatalog.services +
            JwMenuCatalog.services.flatMap { it.children })
            .map { it.title }
            .filter { it.isNotBlank() }
        assertTrue(titles.size > 40)
        val unmatched = titles.filter { jwMenuGlyph(it) == JwMenuGlyph.Document }
        assertTrue(unmatched.isEmpty(), "没配上图标：$unmatched")
    }
}

package com.dshaness.coursetable.data

import com.dshaness.coursetable.parse.JwProfileParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「我的」页的菜单目录。
 *
 * 数量与路径都来自 docs/JW-PORTAL-MAP.md 第 1 节（顶栏 5 组共 41 项），这份用例就是
 * 把「不许猜」钉住：谁要是手滑删了一行、或者把某个路径改错，这里会红。
 */
class JwMenuCatalogTest {

    @Test
    fun topBarGroupsHave41ItemsInTotal() {
        assertEquals(19, JwMenuCatalog.inquiry.size)
        assertEquals(3, JwMenuCatalog.maintenance.size)
        assertEquals(15, JwMenuCatalog.applications.size)
        assertEquals(2, JwMenuCatalog.courseSelection.size)
        assertEquals(2, JwMenuCatalog.evaluation.size)
        val total = JwMenuCatalog.services.sumOf { it.children.size }
        assertEquals(41, total)
    }

    @Test
    fun sectionsAreServiceAcademicPersonal() {
        // 按使用频率排：教务服务最常用放最前，个人信息最后（2026-10-16 对调）
        assertEquals(listOf("教务服务", "学业", "个人信息"), JwMenuCatalog.sections.map { it.title })
        assertEquals(3, JwMenuCatalog.sections.size)
    }

    @Test
    fun personalSectionHasThe10TabsFromTheMap() {
        val items = JwMenuCatalog.sections.first { it.id == "personal" }.items
        assertEquals(JwProfileParser.TAB_TITLES, items.map { it.title })
        assertTrue(items.all { it.native is JwNativeTarget.ProfileGroup })
    }

    @Test
    fun pathsAreScopedWithoutJwglxtPrefix() {
        val paths = JwMenuCatalog.services.flatMap { it.children }.map { it.path }
        assertTrue(paths.all { it.startsWith("/") && !it.startsWith("/jwglxt") }, "路径应去掉 /jwglxt 前缀")
        assertTrue(paths.none { it.isBlank() })
    }

    @Test
    fun normalizePathStripsScope() {
        assertEquals(
            "/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151",
            JwMenuCatalog.normalizePath("/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151"),
        )
        // 已经是相对路径就原样
        assertEquals("/cjcx/cjcx_cxDgXscj.html", JwMenuCatalog.normalizePath("/cjcx/cjcx_cxDgXscj.html"))
    }

    @Test
    fun fallbackTitleUsesLastPathSegment() {
        assertEquals("xjydsq", JwMenuCatalog.fallbackTitle("/xjyd/xjydsq_cxXjydsq.html?doType=details"))
        assertEquals("cjcx", JwMenuCatalog.fallbackTitle("/cjcx/cjcx_cxDgXscj.html"))
    }

    @Test
    fun displayTitlePrefersStaticThenRuntimeThenFallback() {
        val static = JwNavItem("q", "我的成绩", "/cjcx/cjcx_cxDgXscj.html")
        assertEquals("我的成绩", static.displayTitle(emptyMap()))

        // 报名申请这类 MAP 没记中文名的：运行时菜单名优先
        val blank = JwNavItem("a", "", "/xjyd/xjydsq_cxXjydsq.html?doType=details")
        assertEquals("学籍异动申请", blank.displayTitle(mapOf("/xjyd/xjydsq_cxXjydsq.html?doType=details" to "学籍异动申请")))

        // 连运行时名字都没有：退化成路径末段（诚实，不编中文名）
        assertEquals("xjydsq", blank.displayTitle(emptyMap()))
    }

    @Test
    fun everyWebItemCarriesTheRealGnmkdmCode() {
        val webs = (JwMenuCatalog.services.flatMap { it.children } +
            JwMenuCatalog.sections.first { it.id == "academic" }.items).filter { it.opensWeb }
        assertTrue(webs.all { it.gnmkdm.isNotBlank() }, "每个教务 Web 页都必须带菜单里的 gnmkdm")
        val withQuery = webs.first { it.path.contains('?') }
        assertTrue(withQuery.webPath().contains("&gnmkdm="), "已有 query 时要用 & 追加")
        val withoutQuery = webs.first { !it.path.contains('?') }
        assertTrue(withoutQuery.webPath().contains("?gnmkdm="), "没有 query 时要用 ? 追加")
    }

    @Test
    fun academicSectionSplitsNativeAndWeb() {
        val items = JwMenuCatalog.sections.first { it.id == "academic" }.items
        val native = items.filter { it.native != null }.map { it.title }
        assertEquals(listOf("我的成绩", "考试信息", "个人课表"), native)
        assertTrue(items.count { it.opensWeb } >= 3, "学业里应该有若干只能跳教务页的项")
    }
}

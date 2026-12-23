package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * URL 拼装的回归：菜单目录里的路径**不带** /jwglxt，直接拼会 404（用户实测到的
 * “Sorry, Page Not Found”），[JwUrl.resolve] 必须把那一层补回来。
 */
class JwUrlTest {

    private val base = "http://jw.example.invalid"

    @Test
    fun addsJwglxtScopeToBareMapPaths() {
        assertEquals(
            "http://jw.example.invalid/jwglxt/cdjy/cdjy_cxKxcdlb.html",
            JwUrl.resolve(base, "/cdjy/cdjy_cxKxcdlb.html"),
        )
        assertEquals(
            "http://jw.example.invalid/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html",
            JwUrl.resolve(base, "/kbcx/xskbcx_cxXskbcxIndex.html"),
        )
        assertEquals(
            "http://jw.example.invalid/jwglxt/cjcx/cjcx_cxDgXscj.html",
            JwUrl.resolve(base, "/cjcx/cjcx_cxDgXscj.html"),
        )
        assertEquals(
            "http://jw.example.invalid/jwglxt/kwgl/kscx_cxXsksxxIndex.html",
            JwUrl.resolve(base, "/kwgl/kscx_cxXsksxxIndex.html"),
        )
    }

    @Test
    fun keepsQueryString() {
        assertEquals(
            "http://jw.example.invalid/jwglxt/xsxy/xsxyqk_cxXsxyqk.html?echarts=1",
            JwUrl.resolve(base, "/xsxy/xsxyqk_cxXsxyqk.html?echarts=1"),
        )
    }

    @Test
    fun isIdempotentWhenPathIsAlreadyScoped() {
        val path = "/jwglxt/cdjy/cdjy_cxKxcdlb.html"
        assertEquals(base + path, JwUrl.resolve(base, path))
        // 取数那几步本来就写的是带前缀的绝对路径，走同一个函数也不会变成 /jwglxt/jwglxt
        assertEquals(
            "http://jw.example.invalid/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151",
            JwUrl.resolve(base, "/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151"),
        )
    }

    @Test
    fun keepsAbsoluteUrls() {
        val absolute = "http://other.example/photo.png"
        assertEquals(absolute, JwUrl.resolve(base, absolute))
    }

    @Test
    fun normalizesBaseUrl() {
        assertEquals("http://jw.example.invalid/jwglxt/a.html", JwUrl.resolve("http://jw.example.invalid/", "/a.html"))
        assertEquals("http://jw.example.invalid/jwglxt/a.html", JwUrl.resolve("  http://jw.example.invalid  ", "/a.html"))
        // 用户把 /jwglxt 也填进地址栏时，不要拼出两层
        assertEquals("http://jw.example.invalid/jwglxt/a.html", JwUrl.resolve("http://jw.example.invalid/jwglxt", "/a.html"))
        // 地址为空回落默认站点（和 AppSettings.jwBaseUrl 默认一致）
        assertEquals("http://jw.example.invalid/jwglxt/a.html", JwUrl.resolve("", "/a.html"))
    }

    @Test
    fun loginUrlLandsOnSlogin() {
        assertEquals(
            "http://jw.example.invalid/jwglxt/xtgl/login_slogin.html",
            JwUrl.loginUrl(base),
        )
    }

    @Test
    fun everyCatalogPathIsScopedExactlyOnce() {
        val paths = (JwMenuCatalog.services.flatMap { it.children } +
            JwMenuCatalog.sections.first { it.id == "academic" }.items)
            .map { it.path }
            .filter { it.isNotBlank() }
        assertTrue(paths.isNotEmpty())
        for (path in paths) {
            val url = JwUrl.resolve(base, path)
            assertTrue(url.startsWith("$base/jwglxt/"), "没补 /jwglxt: $path -> $url")
            assertFalse(url.contains("/jwglxt/jwglxt"), "重复补了 /jwglxt: $path -> $url")
        }
    }
}

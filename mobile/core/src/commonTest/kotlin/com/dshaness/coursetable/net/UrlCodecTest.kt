package com.dshaness.coursetable.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UrlCodecTest {

    @Test
    fun parsesHostPortAndPath() {
        val parts = assertNotNull(parseUrl("http://127.0.0.1:8765/jwglxt/xtgl/login_slogin.html?x=1"))
        assertEquals("http", parts.scheme)
        assertEquals("127.0.0.1", parts.host)
        assertEquals(8765, parts.port)
        assertEquals("/jwglxt/xtgl/login_slogin.html", parts.path)
        assertEquals("x=1", parts.query)
        assertEquals("http://127.0.0.1:8765", parts.origin)
    }

    @Test
    fun rejectsUserInfoAndMissingHost() {
        assertNull(parseUrl("http://user:pass@jw.example.edu.cn/x"))
        assertNull(parseUrl("http:///x"))
        assertNull(parseUrl("ftp://jw.example.edu.cn/x"))
    }

    @Test
    fun resolvesRelativeRedirects() {
        val base = "http://jw.example.edu.cn/jwglxt/xtgl/login_slogin.html"
        assertEquals("http://jw.example.edu.cn/jwglxt/xtgl/index_initMenu.html", resolveLocation(base, "index_initMenu.html"))
        assertEquals("http://jw.example.edu.cn/jwglxt/kbcx/x.html", resolveLocation(base, "/jwglxt/kbcx/x.html"))
        assertEquals("http://jw.example.edu.cn/a/b", resolveLocation("http://jw.example.edu.cn/a/c/d", "../b"))
        assertEquals("https://other.example.edu.cn/x", resolveLocation(base, "https://other.example.edu.cn/x"))
        assertEquals("http://jw.example.edu.cn/jwglxt/xtgl/login_slogin.html?q=1", resolveLocation(base, "?q=1"))
    }

    @Test
    fun sameOriginIgnoresCaseAndDefaultPort() {
        assertTrue(sameOrigin("http://JW.example.edu.cn:80/a", "http://jw.example.edu.cn/b"))
        assertFalse(sameOrigin("http://jw.example.edu.cn/a", "https://jw.example.edu.cn/a"))
        assertFalse(sameOrigin("http://jw.example.edu.cn/a", "http://jw.example.edu.cn:8080/a"))
    }

    @Test
    fun formEncodingMatchesUrlEncoderForCommonValues() {
        assertEquals("csrf%26token%3D1", formEncode("csrf&token=1"))
        assertEquals("a+b", formEncode("a b"))
        assertEquals("%E5%AD%A6%E5%8F%B7", formEncode("学号"))
        assertEquals("a-_.*", formEncode("a-_.*"))
    }

    @Test
    fun defaultCookiePathUsesDirectory() {
        assertEquals("/jwglxt/xtgl", defaultCookiePath("/jwglxt/xtgl/login_slogin.html"))
        assertEquals("/", defaultCookiePath("/x"))
    }
}

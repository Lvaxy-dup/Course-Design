package com.dshaness.coursetable.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JwCookieJarTest {

    private val base = "http://jw.example.edu.cn"
    private val loginUrl = base + "/jwglxt/xtgl/login_slogin.html"

    @Test
    fun hostOnlyCookieIsSentOnMatchingHostAndPathOnly() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "JSESSIONID=abc123; Path=/jwglxt; HttpOnly", nowEpochMs = 0)
        assertEquals("JSESSIONID=abc123", jar.cookieHeader(base + "/jwglxt/kbcx/xskbcx_cxXsgrkb.html", 0))
        assertNull(jar.cookieHeader(base + "/other/page.html", 0))
        // 不带 Domain 的 Cookie 不能发给子域
        assertNull(jar.cookieHeader("http://sub.jw.example.edu.cn/jwglxt/x.html", 0))
    }

    @Test
    fun domainCookieMatchesSubdomainsButNotLookalike() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "SID=1; Domain=.example.edu.cn; Path=/", nowEpochMs = 0)
        assertNotNull(jar.cookieHeader("http://jw.example.edu.cn/jwglxt/a", 0))
        assertNotNull(jar.cookieHeader("http://other.example.edu.cn/a", 0))
        assertNull(jar.cookieHeader("http://notexample.edu.cn/a", 0))
        assertNull(jar.cookieHeader("http://example.edu.cn.evil.test/a", 0))
    }

    @Test
    fun defaultPathComesFromRequestDirectory() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "SID=1", nowEpochMs = 0)
        // 登录页在 /jwglxt/xtgl/，默认 Path 就是 /jwglxt/xtgl
        assertNotNull(jar.cookieHeader(base + "/jwglxt/xtgl/index_initMenu.html", 0))
        assertNull(jar.cookieHeader(base + "/jwglxt/kbcx/xskbcx.html", 0))
    }

    @Test
    fun secureCookieOnlyGoesOverHttps() {
        val jar = JwCookieJar()
        jar.storeSetCookie("https://jw.example.edu.cn/jwglxt/xtgl/login_slogin.html", "SID=1; Path=/; Secure", 0)
        assertNull(jar.cookieHeader(base + "/jwglxt/x", 0))
        assertNotNull(jar.cookieHeader("https://jw.example.edu.cn/jwglxt/x", 0))
    }

    @Test
    fun maxAgeExpiresAndExpiredCookiesAreRemoved() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "SID=1; Path=/; Max-Age=60", nowEpochMs = 1_000)
        assertNotNull(jar.cookieHeader(base + "/x", 1_000))
        assertNull(jar.cookieHeader(base + "/x", 61_001))
        assertTrue(jar.all(61_001).isEmpty())
    }

    @Test
    fun expiresDatesAreParsed() {
        // 2021-06-09T10:18:14Z = 1623233894000；用 2023 年当「现在」
        val now = 1_700_000_000_000L
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "SID=1; Path=/; Expires=Wed, 09 Jun 2021 10:18:14 GMT", nowEpochMs = now)
        assertEquals(null, jar.cookieHeader(base + "/x", now))
        val jar2 = JwCookieJar()
        jar2.storeSetCookie(loginUrl, "SID=1; Path=/; Expires=Wed, 09 Jun 2031 10:18:14 GMT", nowEpochMs = now)
        assertNotNull(jar2.cookieHeader(base + "/x", now))
    }

    @Test
    fun sameNameDifferentPathOrDomainCoexist() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "SID=root; Path=/", 0)
        jar.storeSetCookie(loginUrl, "SID=scoped; Path=/jwglxt", 0)
        // 长路径优先
        assertEquals("SID=scoped; SID=root", jar.cookieHeader(base + "/jwglxt/x", 0))
        assertEquals("SID=root", jar.cookieHeader(base + "/x", 0))
    }

    @Test
    fun replacingSameCookieDoesNotDuplicate() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "SID=old; Path=/", 0)
        jar.storeSetCookie(loginUrl, "SID=new; Path=/", 0)
        assertEquals("SID=new", jar.cookieHeader(base + "/x", 0))
        assertEquals(1, jar.all(0).size)
    }

    @Test
    fun rejectsDomainThatDoesNotCoverRequestHost() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "SID=1; Domain=evil.test; Path=/", 0)
        assertTrue(jar.all(0).isEmpty())
    }

    @Test
    fun combinedSetCookieHeaderKeepsExpiresComma() {
        val parts = JwCookieJar.splitCombinedSetCookie(
            "a=1; Expires=Wed, 09 Jun 2021 10:18:14 GMT; Path=/, b=2; Path=/jwglxt"
        )
        assertEquals(2, parts.size)
        assertTrue(parts[0].contains("Expires=Wed, 09 Jun 2021 10:18:14 GMT"))
        assertTrue(parts[1].startsWith("b=2"))
    }

    @Test
    fun malformedSetCookieIsIgnored() {
        val jar = JwCookieJar()
        jar.storeSetCookie(loginUrl, "not-a-cookie", 0)
        jar.storeSetCookie(loginUrl, "=empty; Path=/", 0)
        assertTrue(jar.all(0).isEmpty())
    }

    @Test
    fun rawBrowserCookieHeaderRoundTrips() {
        val jar = JwCookieJar()
        jar.storeRawHeader("a=1; b=2", loginUrl, defaultPath = "/jwglxt")
        assertEquals("a=1; b=2", jar.cookieHeader(base + "/jwglxt/x", 0))
    }
}

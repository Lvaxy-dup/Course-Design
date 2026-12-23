package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 教务会话过期判定 + 「自动重登最多一次」的节流。
 *
 * 全部用占位符（假账号 / 假页面），不含任何用户信息。
 */
class JwSessionTest {

    /** 和正方登录页同构的假页面（只有 id，没有任何真实数据）。 */
    private val loginHtml = """
        <html><head><title>登录</title></head><body>
        <form method="post" action="/jwglxt/xtgl/login_slogin.html">
          <input type="text" id="yhm" name="yhm">
          <input type="password" id="mm" name="mm">
          <button type="button" id="dl">登 录</button>
        </form></body></html>
    """.trimIndent()

    private val profileHtml = """
        <html><body><div class="form-group"><label>学号</label><span>2023000000</span></div>
        <table><tr><th>学号</th><th>2023000000</th></tr></table></body></html>
    """.trimIndent()

    @Test
    fun loginPageHtmlIsDetectedAsExpired() {
        assertTrue(JwSession.isLoginHtml(loginHtml))
        assertTrue(JwSession.isExpired("/jwglxt/xsxxxggl/xsgrxxwh_cxXsgrxx.html", loginHtml))
    }

    @Test
    fun ordinaryPageIsNotExpired() {
        assertFalse(JwSession.isLoginHtml(profileHtml))
        assertFalse(JwSession.isExpired("/jwglxt/xsxxxggl/xsgrxxwh_cxXsgrxx.html", profileHtml))
    }

    @Test
    fun loginUrlIsDetectedAsExpired() {
        assertTrue(JwSession.isLoginUrl("http://jw.example.invalid/jwglxt/xtgl/login_slogin.html"))
        assertTrue(JwSession.isExpired("http://jw.example.invalid/jwglxt/xtgl/login_slogin.html", ""))
        assertFalse(JwSession.isLoginUrl("http://jw.example.invalid/jwglxt/cdjy/cdjy_cxKxcdlb.html"))
    }

    @Test
    fun reloginSucceedsThenRetriesExactlyOnceWithoutLooping() {
        val recovery = JwSessionRecovery(hasCredentials = true)
        // 第一次撞到登录页：自动重登一次
        assertEquals(JwSessionAction.AUTO_LOGIN, recovery.onExpired())
        assertEquals(1, recovery.autoLoginCount)
        // 重登成功：重试原来那一步取数
        assertEquals(JwSessionAction.RETRY, recovery.onAutoLoginFinished(success = true))
        // 重试后**又**是登录页：不再自动重登，回落到「去登录」
        assertEquals(JwSessionAction.GIVE_UP, recovery.onExpired())
        assertEquals(1, recovery.autoLoginCount, "每次刷新最多自动重登一次")
    }

    @Test
    fun withoutCredentialsGoesStraightToGiveUp() {
        val recovery = JwSessionRecovery(hasCredentials = false)
        assertEquals(JwSessionAction.GIVE_UP, recovery.onExpired())
        assertEquals(0, recovery.autoLoginCount)
    }

    @Test
    fun failedReloginGivesUpAndDoesNotRetry() {
        val recovery = JwSessionRecovery(hasCredentials = true)
        assertEquals(JwSessionAction.AUTO_LOGIN, recovery.onExpired())
        assertEquals(JwSessionAction.GIVE_UP, recovery.onAutoLoginFinished(success = false))
        // 失败之后哪怕再撞到登录页也不重来
        assertEquals(JwSessionAction.GIVE_UP, recovery.onExpired())
    }
}

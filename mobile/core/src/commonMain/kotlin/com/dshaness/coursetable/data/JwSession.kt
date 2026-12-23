package com.dshaness.coursetable.data

/**
 * 教务会话是否过期，以及「自动重登最多一次」的节流状态机（安卓 + iOS 共用）。
 *
 * 判定规则来自用户实测反馈（2026-10-16）：
 * - URL 落到 `login_slogin` —— 被 302 弹回登录页；
 * - 或者取到的 HTML 本身就是登录页（有 `#yhm` / `#dl` 登录表单）——
 *   有些请求 URL 不变、服务端直接把登录页渲染在请求路径上。
 *
 * 重登节流是硬性要求：正方输错多次会锁账号（页面里的 `dlsbsdsj`），所以每次进
 * 「我的」/刷新**最多自动重登一次**，失败不再重试。
 */
object JwSession {

    /** 判断「还在登录页」用的 URL 片段。 */
    const val LOGIN_PAGE_MARK = "login_slogin"

    /** URL 落到登录页。 */
    fun isLoginUrl(url: String): Boolean = url.contains(LOGIN_PAGE_MARK, ignoreCase = true)

    private val USERNAME_FIELD = Regex("""id\s*=\s*["\']yhm["\']""", RegexOption.IGNORE_CASE)
    private val PASSWORD_FIELD = Regex("""(id|name)\s*=\s*["\']mm["\']""", RegexOption.IGNORE_CASE)
    private val LOGIN_BUTTON = Regex("""id\s*=\s*["\']dl["\']""", RegexOption.IGNORE_CASE)

    /**
     * HTML 是不是登录页：有账号输入框（`#yhm`），并且有密码框（`#mm`）或登录按钮（`#dl`）。
     *
     * 宁可严一点：真实业务页不会同时出现这三个 id，所以不会把个人信息页误判成过期。
     */
    fun isLoginHtml(html: String): Boolean {
        if (html.isBlank()) return false
        if (!USERNAME_FIELD.containsMatchIn(html)) return false
        return PASSWORD_FIELD.containsMatchIn(html) || LOGIN_BUTTON.containsMatchIn(html)
    }

    /** 取数结果是否代表会话已过期。 */
    fun isExpired(url: String, html: String): Boolean = isLoginUrl(url) || isLoginHtml(html)
}

/** [JwSessionRecovery] 给出的一步动作。 */
enum class JwSessionAction {
    /** 用已保存的凭据自动登录一次。 */
    AUTO_LOGIN,

    /** 重登成功，重试原来那一步取数。 */
    RETRY,

    /** 不再自动重登：没凭据、重登失败、或这次刷新已经重登过一次。 */
    GIVE_UP,
}

/**
 * 「会话过期 → 自动重登一次 → 重试」的节流器。每次刷新 new 一个，不跨刷新复用。
 *
 * 用法：
 * 1. 取数撞到登录页 → [onExpired]；
 * 2. 自动登录跑完 → [onAutoLoginFinished]（成功 RETRY，失败 GIVE_UP）；
 * 3. 重试后**再**撞到登录页 → [onExpired] 会返回 GIVE_UP（已经用过那一次），不会循环。
 */
class JwSessionRecovery(private val hasCredentials: Boolean) {

    private var autoLogins = 0

    /** 本次刷新自动重登了几次（测试用来断言「最多一次」）。 */
    val autoLoginCount: Int get() = autoLogins

    /** 撞到登录页时该怎么办。 */
    fun onExpired(): JwSessionAction =
        if (hasCredentials && autoLogins < MAX_AUTO_LOGINS) {
            autoLogins++
            JwSessionAction.AUTO_LOGIN
        } else {
            JwSessionAction.GIVE_UP
        }

    /** 自动登录跑完（成功 = URL 离开登录页）。 */
    fun onAutoLoginFinished(success: Boolean): JwSessionAction =
        if (success) JwSessionAction.RETRY else JwSessionAction.GIVE_UP

    companion object {
        /** 每次刷新最多自动重登一次（正方会锁账号）。 */
        const val MAX_AUTO_LOGINS = 1
    }
}

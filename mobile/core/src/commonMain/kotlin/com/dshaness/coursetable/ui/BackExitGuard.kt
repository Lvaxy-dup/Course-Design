package com.dshaness.coursetable.ui

/**
 * 「再按一次退出」的判定（安卓系统返回键）。
 *
 * 在 App 的**根**（没有可关闭的二级页 / 弹窗 / sheet / 编辑面板）按系统返回时：
 * 第一次只记下时间、返回 false（界面回一句「再按一次退出」）；
 * [windowMillis] 毫秒内再按一次返回 true（真的退出）；超过窗口计数清零，
 * 下一次又算第一次。
 *
 * 抽到 :core 是为了能用 JVM / iOS 单测把「2 秒内第二次才退、超时重置」直接验掉，
 * 不必依赖模拟器。时间由调用方传入（安卓传 System.currentTimeMillis()），单测里给固定值。
 *
 * 只拦「确实无路可退」那一次：任何一次真正的导航返回（关二级页 / 弹窗 / sheet）
 * 之后调用 [reset]，别让旧计时把下一次根返回误判成第二次。
 */
class BackExitGuard(private val windowMillis: Long = DEFAULT_WINDOW_MILLIS) {

    private var armedAtMillis: Long? = null

    /**
     * 记一次系统返回：该真正退出了返回 true，只是第一次（或已超过窗口）返回 false。
     *
     * nowMillis 比上次还小（系统时钟回拨）也当作超时，重新计时——不拿负数当「2 秒内」。
     */
    fun onBack(nowMillis: Long): Boolean {
        val armed = armedAtMillis
        if (armed != null && nowMillis >= armed && nowMillis - armed <= windowMillis) {
            armedAtMillis = null
            return true
        }
        armedAtMillis = nowMillis
        return false
    }

    /** 计数清零：任何一次真正的「关掉二级页 / 弹窗 / sheet」之后调用。 */
    fun reset() {
        armedAtMillis = null
    }

    companion object {
        /** 用户要求：2 秒内再按一次才算连按。 */
        const val DEFAULT_WINDOW_MILLIS: Long = 2_000L
    }
}

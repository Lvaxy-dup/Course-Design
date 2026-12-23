package com.dshaness.coursetable.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「连按两次返回才退出」的判定：第一次不退、2 秒内第二次退、超时 / 重置后重新计数。
 *
 * 时间戳全部写死，不依赖系统时钟；窗口边界（正好 2000ms）也要覆盖。
 */
class BackExitGuardTest {

    @Test
    fun firstPressNeverExits() {
        val guard = BackExitGuard()
        assertFalse(guard.onBack(1_000), "第一次返回不该退出")
    }

    @Test
    fun secondPressInsideWindowExits() {
        val guard = BackExitGuard()
        assertFalse(guard.onBack(0))
        assertTrue(guard.onBack(1_000), "2 秒内的第二次返回应该退出")
    }

    @Test
    fun secondPressExactlyAtWindowBoundaryExits() {
        val guard = BackExitGuard()
        assertFalse(guard.onBack(0))
        assertTrue(guard.onBack(2_000), "正好 2 秒（含）仍算连按")
    }

    @Test
    fun secondPressAfterWindowDoesNotExitAndRearms() {
        val guard = BackExitGuard()
        assertFalse(guard.onBack(0))
        assertFalse(guard.onBack(2_001), "超过 2 秒不该退出，计数要清零")
        // 上一句已经把时间重置到 2001：再在窗口内按一次才退
        assertTrue(guard.onBack(3_000), "超时后重新计时的第二次应该退出")
    }

    @Test
    fun afterExitCounterResets() {
        val guard = BackExitGuard()
        assertFalse(guard.onBack(0))
        assertTrue(guard.onBack(1_000))
        assertFalse(guard.onBack(1_500), "退出判定用掉之后要清零，下一次重新算第一次")
    }

    @Test
    fun resetClearsPendingCounter() {
        val guard = BackExitGuard()
        assertFalse(guard.onBack(0))
        guard.reset()
        assertFalse(guard.onBack(100), "重置之后即使马上再按也只算第一次")
    }

    @Test
    fun clockGoingBackwardsIsTreatedAsFirstPress() {
        val guard = BackExitGuard()
        assertFalse(guard.onBack(5_000))
        assertFalse(guard.onBack(4_000), "时钟回拨不能算作「2 秒内」")
        assertTrue(guard.onBack(4_500), "回拨后按新的时间重新计时")
    }

    @Test
    fun customWindowIsHonoured() {
        val guard = BackExitGuard(windowMillis = 500)
        assertFalse(guard.onBack(0))
        assertFalse(guard.onBack(501), "自定义窗口之外不退")
        assertTrue(guard.onBack(900), "自定义窗口之内退")
    }
}

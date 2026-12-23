package com.dshaness.coursetable.data

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 自动同步的「该不该跑」判定：资格（没勾记住密码就绝不跑）+ 节流（6 小时 / 跨天）。
 *
 * 全部用固定时间戳与 UTC，不含任何用户信息，也不依赖系统时钟。
 */
class JwAutoSyncTest {

    private val utc = TimeZone.UTC

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilliseconds()

    // ------------------------------------------------------------- 资格

    @Test
    fun eligibleOnlyWhenEverythingIsReady() {
        assertTrue(
            JwAutoSync.isEligible(
                autoSyncEnabled = true,
                rememberCredentials = true,
                lastImportMode = "append",
                hasCredentials = true,
            ),
        )
    }

    @Test
    fun neverRunsWithoutRememberedCredentials() {
        assertFalse(
            JwAutoSync.isEligible(
                autoSyncEnabled = true,
                rememberCredentials = false,
                lastImportMode = "append",
                hasCredentials = true,
            ),
            "没勾「记住账号密码」时绝不自动登录",
        )
    }

    @Test
    fun neverRunsWithoutImportOrCredentialsOrWhenDisabled() {
        assertFalse(
            JwAutoSync.isEligible(true, true, lastImportMode = "", hasCredentials = true),
            "没成功导入过（落地方式为空）不该自动跑",
        )
        assertFalse(
            JwAutoSync.isEligible(true, true, lastImportMode = "append", hasCredentials = false),
            "本机没有匹配的凭据不该自动跑",
        )
        assertFalse(
            JwAutoSync.isEligible(autoSyncEnabled = false, true, "append", true),
            "用户关掉自动同步后不该跑",
        )
    }

    // ------------------------------------------------------------- 节流

    @Test
    fun runsWhenNeverSyncedBefore() {
        assertTrue(JwAutoSync.isDue(nowEpochMs = ms("2026-10-16T02:00:00Z"), lastAttemptEpochMs = 0L, zone = utc))
    }

    @Test
    fun doesNotRunWithinSixHoursOnTheSameDay() {
        val last = ms("2026-10-16T02:00:00Z")
        assertFalse(JwAutoSync.isDue(ms("2026-10-16T03:00:00Z"), last, utc), "1 小时后不该同步")
        assertFalse(JwAutoSync.isDue(ms("2026-10-16T07:59:00Z"), last, utc), "差 1 分钟到 6 小时不该同步")
    }

    @Test
    fun runsAfterSixHours() {
        val last = ms("2026-10-16T02:00:00Z")
        assertTrue(JwAutoSync.isDue(ms("2026-10-16T08:00:00Z"), last, utc), "正好 6 小时该同步")
        assertTrue(JwAutoSync.isDue(ms("2026-10-16T09:30:00Z"), last, utc))
    }

    @Test
    fun runsAfterCrossingMidnightEvenWithinSixHours() {
        val last = ms("2026-10-16T23:00:00Z")
        assertTrue(JwAutoSync.isDue(ms("2026-10-17T01:00:00Z"), last, utc), "跨天只差 2 小时也该同步")
    }

    @Test
    fun clockGoingBackwardsCountsAsDue() {
        val last = ms("2026-10-16T02:00:00Z")
        assertTrue(JwAutoSync.isDue(ms("2026-10-16T01:00:00Z"), last, utc))
    }

    @Test
    fun midnightIsJudgedInTheGivenTimeZone() {
        // UTC 下这两个时刻分属两天（跨天）；UTC+8 下是同一天早上、只差 1 小时 → 不跑。
        val zone = TimeZone.of("Asia/Shanghai")
        val last = ms("2026-10-16T23:30:00Z")
        assertFalse(JwAutoSync.isDue(ms("2026-10-17T00:30:00Z"), last, zone))
        assertTrue(JwAutoSync.isDue(ms("2026-10-17T00:30:00Z"), last, utc))
    }

    // ------------------------------------------------------------- 复用上次落地方式

    @Test
    fun reusesLastImportModeReplaceOnly() {
        assertTrue(JwAutoSync.importReplace("replace"))
        assertTrue(JwAutoSync.importReplace(" REPLACE "))
        assertFalse(JwAutoSync.importReplace("append"))
        assertFalse(JwAutoSync.importReplace(""), "没选过时默认追加，不替用户猜覆盖")
        assertEquals(JwImportMode.Replace, jwImportModeOf("replace"))
    }

    @Test
    fun shouldRunCombinesEligibilityAndThrottle() {
        val ready = AppSettings(jwAutoLogin = true, jwLastImportMode = "append", jwAutoSync = true)
        assertTrue(
            JwAutoSync.shouldRun(ready, hasCredentials = true, nowEpochMs = ms("2026-10-16T02:00:00Z")),
        )

        // 刚尝试过（同一天、间隔不够）→ 不再跑
        val justTried = ready.copy(jwLastAutoSyncAttemptAt = ms("2026-10-16T01:00:00Z"))
        assertFalse(
            JwAutoSync.shouldRun(justTried, hasCredentials = true, nowEpochMs = ms("2026-10-16T02:00:00Z")),
        )

        // 没勾记住账号密码 → 绝不跑
        assertFalse(
            JwAutoSync.shouldRun(
                AppSettings(jwLastImportMode = "append"),
                hasCredentials = true,
                nowEpochMs = ms("2026-10-16T02:00:00Z"),
            ),
        )
    }
}

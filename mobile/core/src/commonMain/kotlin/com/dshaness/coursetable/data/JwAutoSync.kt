package com.dshaness.coursetable.data

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 「登录一次之后课表自动同步」的纯判定逻辑（安卓 + iOS 共用）。
 *
 * 用户原话是「学生登录一次后后面就什么都不用管了」：勾过「记住账号密码」且成功导入过
 * 一次之后，打开 App 就后台把课表抓回来，按上次选过的落地方式直接落库。
 *
 * 两条硬约束：
 * 1. **没勾记住密码 / 没导入过 → 绝不自动跑任何登录**（[isEligible]）；
 * 2. **节流**：不是每次进前台都跑，超过 [INTERVAL_HOURS] 或跨天才同步一次；
 *    失败也算「尝试过」，不立即重试（正方登录失败有锁定，见 HANDOFF 第 44/45.1 节）。
 *
 * 这里不碰系统时钟也不碰平台 API，时间和时区由调用方传进来，方便两端共用、也方便单测。
 */
object JwAutoSync {

    /** 缓存超过这么久就同步一次。 */
    const val INTERVAL_HOURS = 6

    private const val MILLIS_PER_HOUR = 3_600_000L

    /**
     * 前置条件：开关开着、勾过记住账号密码、成功导入过至少一次（[AppSettings.jwLastImportMode]
     * 非空）、并且本机确实存着**与当前教务地址匹配**的凭据。
     *
     * 任一条不满足都不自动跑——尤其「没勾记住密码」这一条是红线，绝不偷偷登录。
     * 凭据地址匹配的判定由平台侧做（安卓 JwCredentialsStore、iOS Keychain），
     * 这里只收「有没有可用凭据」这一个布尔。
     */
    fun isEligible(
        autoSyncEnabled: Boolean,
        rememberCredentials: Boolean,
        lastImportMode: String,
        hasCredentials: Boolean,
    ): Boolean = autoSyncEnabled &&
        rememberCredentials &&
        lastImportMode.isNotBlank() &&
        hasCredentials

    /**
     * 节流：从没同步过 → 该跑；跨天 → 该跑；距上次**尝试**超过 [intervalHours] → 该跑；
     * 否则不跑。
     *
     * 只看 [lastAttemptEpochMs]（含失败的尝试），所以一次失败之后不会在当天反复去登录。
     * 时钟回拨（now <= last）时当作过期，跑一次。
     */
    fun isDue(
        nowEpochMs: Long,
        lastAttemptEpochMs: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        intervalHours: Int = INTERVAL_HOURS,
    ): Boolean {
        if (lastAttemptEpochMs <= 0L) return true
        if (nowEpochMs <= lastAttemptEpochMs) return true
        if (nowEpochMs - lastAttemptEpochMs >= intervalHours * MILLIS_PER_HOUR) return true
        return localDate(nowEpochMs, zone) != localDate(lastAttemptEpochMs, zone)
    }

    /**
     * 一把梭的入口：资格 + 节流都满足才返回 true。
     *
     * 两端界面都调这个，保证安卓 / iOS 的判定完全一致；内部用系统时区算「跨天」。
     * （Swift 用不了 Kotlin 默认参数，所以这里参数给全。）
     */
    fun shouldRun(
        settings: AppSettings,
        hasCredentials: Boolean,
        nowEpochMs: Long,
    ): Boolean = isEligible(
        autoSyncEnabled = settings.jwAutoSync,
        rememberCredentials = settings.jwAutoLogin,
        lastImportMode = settings.jwLastImportMode,
        hasCredentials = hasCredentials,
    ) && isDue(nowEpochMs, settings.jwLastAutoSyncAttemptAt)

    /**
     * 复用「上次用户选过的落地方式」：replace → 覆盖，其它（含空串）→ 追加。
     * 自动同步走到这里时前置条件已经保证非空，但落到这里也不替用户猜：默认追加更安全。
     */
    fun importReplace(lastImportMode: String): Boolean =
        jwImportModeOf(lastImportMode) == JwImportMode.Replace

    private fun localDate(epochMs: Long, zone: TimeZone) =
        Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).date
}

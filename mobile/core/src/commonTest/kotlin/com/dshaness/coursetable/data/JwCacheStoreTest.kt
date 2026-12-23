package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「我的」页缓存的读写契约。
 *
 * 重点：**刷新失败不能把旧数据清掉**（离线还要能看），以及清缓存是真清。
 */
class JwCacheStoreTest {

    private class MemoryFile(private var text: String = "") : TextFileStore {
        override val exists: Boolean get() = text.isNotEmpty()
        override fun readText(): String = text
        override fun writeText(text: String) { this.text = text }
        fun raw(): String = text
    }

    private fun profile() = JwProfile(
        name = "张三",
        studentId = "2023000000",
        groups = listOf(JwGroup("基本信息", listOf(JwField("学号", "2023000000")))),
    )

    private fun store(file: MemoryFile = MemoryFile()) = JwCacheStore(file)

    @Test
    fun emptyByDefault() {
        val cache = store().current
        assertTrue(cache.isEmpty)
        assertEquals("", cache.photoBase64)
        assertEquals(0L, cache.updatedAtEpochMs)
    }

    @Test
    fun profileRoundTripsAndMarksUpdated() {
        val file = MemoryFile()
        val store = JwCacheStore(file)
        store.setProfile(profile(), epochMs = 1_700_000_000_000L)

        val reloaded = JwCacheStore(file).current
        assertEquals("张三", reloaded.profile?.name)
        assertEquals(1_700_000_000_000L, reloaded.updatedAtEpochMs)
        assertFalse(reloaded.isEmpty)
    }

    @Test
    fun tablesAndPhotoAndMenuTitles() {
        val store = store()
        store.setTables(
            grades = listOf(JwTable(headers = listOf("课程名称", "成绩"), rows = listOf(listOf("高等数学", "92")))),
            exams = listOf(JwTable(headers = listOf("课程名称", "考试地点"), rows = listOf(listOf("高等数学", "教三-201")))),
            epochMs = 42L,
        )
        store.setPhotoBase64("AAAA")
        store.setMenuTitles(mapOf("/a/b.html" to "菜单甲"))

        val cache = store.current
        assertEquals(1, cache.grades.size)
        assertEquals(1, cache.exams.size)
        assertEquals("AAAA", cache.photoBase64)
        assertEquals("菜单甲", cache.menuTitles["/a/b.html"])
    }

    @Test
    fun aFailedRefreshKeepsOldData() {
        val store = store()
        store.setProfile(profile(), epochMs = 1L)
        store.setError("网络不通")

        val cache = store.current
        assertEquals("张三", cache.profile?.name)
        assertEquals("网络不通", cache.lastError)
        assertEquals(1L, cache.updatedAtEpochMs, "失败不该动上次成功的时间")
    }

    @Test
    fun sessionExpiredFlagIsExplicitAndClearedOnSuccess() {
        val store = store()
        store.setSessionExpired("教务登录已过期")
        assertTrue(store.current.sessionExpired)
        assertEquals("教务登录已过期", store.current.lastError)

        // 普通失败不带这个标记
        store.setError("网络不通")
        assertFalse(store.current.sessionExpired)

        // 一次成功取数会清掉它
        store.setSessionExpired("again")
        store.setProfile(profile(), epochMs = 2L)
        assertFalse(store.current.sessionExpired)
    }

    @Test
    fun loginEntryOnlyShowsBeforeLoginOrAfterSessionExpiry() {
        // 全新安装 / 刚退出：还没读到过数据，给一个登录入口。
        assertTrue(store().current.showsLoginEntry, "没登录过时该露出登录入口")
        assertEquals("登录教务", store().current.loginEntryLabel)

        // 成功读到数据 = 已登录：成绩页只保留「刷新」，别再摆一个「登录」。
        val loggedIn = store().apply { setProfile(profile(), epochMs = 1L) }.current
        assertFalse(loggedIn.showsLoginEntry, "已登录时不该再显示登录按钮")

        // 刷新撞到会话过期：重新露出登录入口，并让文案有机会切成「重新登录」。
        val expired = store().apply {
            setProfile(profile(), epochMs = 1L)
            setSessionExpired("教务会话已过期")
        }.current
        assertTrue(expired.sessionExpired)
        assertTrue(expired.showsLoginEntry, "会话过期时要露出登录入口")
        assertEquals("重新登录", expired.loginEntryLabel)

        // 退出登录把缓存清空：回到「没登录」。
        val cleared = store().apply {
            setProfile(profile(), epochMs = 1L)
            clear()
        }.current
        assertTrue(cleared.showsLoginEntry, "退出登录后回到未登录状态")
    }

    @Test
    fun basicProfileFromTimetableOnlyFillsBlanks() {
        val store = store()
        store.setProfile(profile(), epochMs = 1L)
        store.mergeBasicProfile(
            JwProfile(
                name = "",
                studentId = "2023000000",
                className = "示例2301",
                major = "示例专业",
            ),
        )
        val cache = store.current
        assertEquals("张三", cache.profile?.name, "已经有了的姓名不能被兜底值覆盖")
        assertEquals("示例2301", cache.profile?.className, "缺的班级要补上")
        assertEquals("示例专业", cache.profile?.major)
        assertEquals(1L, cache.updatedAtEpochMs, "兜底不是一次完整刷新，不能改「上次更新」")
    }

    @Test
    fun basicProfileFromAnotherAccountReplacesTheOldCard() {
        val store = store()
        store.setProfile(profile(), epochMs = 1L)
        store.mergeBasicProfile(JwProfile(name = "李四", studentId = "2024000000", className = "新班级"))
        assertEquals("李四", store.current.profile?.name, "换账号不能保留上一个人的姓名")
        assertEquals("2024000000", store.current.profile?.studentId)
        assertEquals("新班级", store.current.profile?.className)
    }

    @Test
    fun basicProfileAppearsEvenWithoutAFullProfile() {
        val store = store()
        store.mergeBasicProfile(JwProfile(name = "测试同学", studentId = "2023000000", className = "示例2301"))
        assertEquals("测试同学", store.current.profile?.name)
        assertEquals("示例2301", store.current.profile?.className)
        assertEquals(0L, store.current.updatedAtEpochMs)
    }

    @Test
    fun clearWipesEverything() {
        val store = store()
        store.setProfile(profile(), epochMs = 1L)
        store.setPhotoBase64("AAAA")
        store.clear()

        assertTrue(store.current.isEmpty)
        assertEquals("", store.current.photoBase64)
        assertEquals(0L, store.current.updatedAtEpochMs)
    }

    @Test
    fun epochLabelIsEmptyForZero() {
        assertEquals("", epochMillisLabel(0L))
        assertEquals("", epochMillisLabel(-5L))
        assertTrue(epochMillisLabel(1_700_000_000_000L).isNotBlank())
    }
}

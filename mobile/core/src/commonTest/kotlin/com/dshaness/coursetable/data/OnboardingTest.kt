package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 新手引导只给新装的人看：老用户升级上来不弹，看过之后不再弹，设置里能重新打开。 */
class OnboardingTest {

    private class MemoryFile(var text: String = "") : TextFileStore {
        override val exists: Boolean get() = text.isNotEmpty()
        override fun readText(): String = text
        override fun writeText(text: String) { this.text = text }
    }

    @Test
    fun `新装没有数据文件时要看引导`() {
        assertFalse(TimetableStore(MemoryFile()).current.settings.onboardingDone)
    }

    @Test
    fun `iOS 新装写的示例数据显式带着没看过`() {
        // iOS 第一次打开会先写一份示例课表（CourseTableApp.swift 的 seedJSON），字段必须在
        val seed = MemoryFile("""{"settings":{"onboardingDone":false},"courses":[{"id":"c1","name":"高等数学"}]}""")
        assertFalse(TimetableStore(seed).current.settings.onboardingDone)
    }

    @Test
    fun `引导上线前写的数据算老用户且只迁移一次`() {
        // 旧版本的 timetable.json：settings 里没有 onboardingDone
        val file = MemoryFile("""{"courses":[{"id":"c1","name":"高等数学"}],"settings":{"greeting":"早"}}""")
        val store = TimetableStore(file)
        assertTrue(store.current.settings.onboardingDone)
        assertEquals("早", store.current.settings.greeting)
        assertEquals(1, store.current.courses.size)
        assertTrue(file.text.contains("\"onboardingDone\": true"), "迁移结果要落盘，下次不再判断")
    }

    @Test
    fun `新版本写过的数据保留没看过的状态`() {
        val first = MemoryFile()
        TimetableStore(first).updateSettings { it.copy(greeting = "嗨") }
        assertTrue(first.text.contains("\"onboardingDone\": false"))
        assertFalse(TimetableStore(first).current.settings.onboardingDone, "引导还没看完就被杀进程，下次还要看")

        TimetableStore(first).setOnboardingDone(true)
        assertTrue(TimetableStore(first).current.settings.onboardingDone)
        assertEquals("嗨", TimetableStore(first).current.settings.greeting, "只改这一个字段")
        // 设置里「再看一遍」
        TimetableStore(first).setOnboardingDone(false)
        assertFalse(TimetableStore(first).current.settings.onboardingDone)
    }

    @Test
    fun `密码说明和实际做的一致`() {
        assertTrue(onboardingPrivacy(ranking = true).contains("查询排名"))
        assertFalse(onboardingPrivacy(ranking = false).contains("排名"), "没接排名服务的一端不能这么写")
    }

    @Test
    fun `每端只列已经做了的`() {
        assertEquals(
            listOf(OnboardingPerk.Timetable, OnboardingPerk.Grades, OnboardingPerk.Exams, OnboardingPerk.Alerts),
            onboardingPerks(gradesTab = true),
        )
        assertEquals(listOf(OnboardingPerk.Timetable, OnboardingPerk.Records), onboardingPerks(gradesTab = false))
        assertEquals(3, OnboardingPage.entries.size)
        assertEquals(OnboardingPage.Login, OnboardingPage.entries.last(), "最后一页要带登录按钮")
        OnboardingFeature.entries.forEach { assertTrue(it.place.isNotBlank(), "${it.title} 要写在哪儿找") }
    }
}

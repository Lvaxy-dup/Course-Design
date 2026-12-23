package com.dshaness.coursetable.management

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportantAnnouncementPromptTest {
    private fun item(id: Int, severity: String = "normal") = AppAnnouncement(
        id = id,
        title = "公告 $id",
        body = "正文",
        severity = severity,
        channel = "all",
        minCode = 0,
        maxCode = null,
        startsAt = 0,
        endsAt = null,
        status = "published",
        createdAt = 0,
    )

    @Test
    fun noticeWebLinksPreserveDestinationsAndRepairLegacyDoublePaste() {
        val store = "https://apps.apple.com/cn/app/%E5%BE%90/id6834739502"
        val old = item(7).copy(body = "下载：$store$store。")
        assertEquals(listOf(store), NoticeLinks.urls(old))
        assertEquals("下载：$store。", old.summary)
        val linked = old.copy(body = "**[下载]($store)**\n![配图](image)\n网址：www.example.org。", action = "external",
            actionUrl = store, actionLabel = "打开")
        assertEquals(listOf(store, "https://www.example.org"), NoticeLinks.urls(linked))
        assertEquals("公告 7\n\n下载（$store）\n网址：www.example.org（https://www.example.org）。", NoticeLinks.shareText(linked))
        assertEquals(true, NoticeLinks.runs(linked.body.lines().first()).single().bold)
    }

    @Test
    fun noticeLinksRejectUnsafeDestinationsAndNonHttpsButtons() {
        for (bad in listOf("javascript:alert", "file:///abc", "https://x@host.com", "https://example.org:%", "https://example.org/%xz")) {
            assertEquals("", NoticeLinks.safeUrl(bad))
        }
        assertEquals("", item(1).copy(action = "external", actionUrl = "http://example.org", actionLabel = "打开").externalUrl)
    }

    @Test
    fun picksFirstUnreadImportantAndSkipsNormalAndRead() {
        val items = listOf(
            item(1),
            item(2, "important"),
            item(3, "important"),
        )
        assertEquals(2, ImportantAnnouncementPrompt.pick(items, emptySet())?.id)
        assertEquals(3, ImportantAnnouncementPrompt.pick(items, setOf(2))?.id)
        assertNull(ImportantAnnouncementPrompt.pick(items, setOf(2, 3)))
        assertNull(ImportantAnnouncementPrompt.pick(listOf(item(4)), emptySet()))
    }

    @Test
    fun urgentFirstAndNoDuplicateReminderOnSameDay() {
        val urgent = item(4, "urgent")
        val important = item(5, "important")
        assertEquals(4, ImportantAnnouncementPrompt.pick(listOf(important, urgent), emptySet())?.id)
        assertEquals(5, ImportantAnnouncementPrompt.pick(listOf(important, urgent), setOf(4))?.id)
        assertEquals(false, urgent.shouldPrompt("2026-12-12", "2026-12-12"))
        assertEquals(true, urgent.shouldPrompt("2026-12-11", "2026-12-12"))
        assertEquals(false, item(1).shouldPrompt("2026-12-11", "2026-12-12"))
        assertEquals(true, item(1).copy(frequency = "always").shouldPrompt("2026-12-12", "2026-12-12"))
        assertEquals("", urgent.copy(action = "https://example.org", actionLabel = "跳转").destination)
        assertEquals("rooms", urgent.copy(action = "rooms", actionLabel = "查教室").destination)
    }
}

package com.dshaness.coursetable.demo

import com.dshaness.coursetable.ui.assistant.AssistantIcons as Icons
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class ChatEntryTest {
    private fun agent() = CampusAgent { LocalDateTime.of(2026, 12, 21, 9, 20) }

    @Test fun everyVisibleShortcutHasARecognisedQuery() {
        val labels = prompts.map { it.label }
        assertEquals(listOf("今日课表", "考试安排", "校园卡", "宿舍电量", "随堂练习", "成绩分析"), labels)
        val fallback = agent().ask("不支持的功能").single().title
        for (message in prompts.map { it.text } + examples + more) {
            val answers = agent().ask(message)
            assertTrue(message, answers.isNotEmpty())
            assertFalse(message, answers.any { it.title == fallback })
        }
    }

    @Test fun homeExamplesKeepTheirInteractionContracts() {
        val query = agent().ask(examples.first())
        assertEquals(3, query.map { it.tool }.distinct().size)
        assertTrue(query.all { it.actionId == null })
        assertTrue(agent().ask(examples[1]).any { it.tool == "复习规划" })
        assertNotNull(agent().ask(examples.last()).single().actionId)
        assertEquals(4, agent().ask(prompts.single { it.label == "随堂练习" }.text).single().options.size)
    }

    @Test fun pageRequestsAreExplicitAndNeverPerformWrites() {
        val dispatcher = agent()
        for (page in CampusPage.entries) {
            val card = dispatcher.ask("打开" + page.label).single()
            assertEquals(page, card.page)
            assertNull(card.actionId)
        }
        assertTrue(dispatcher.ask("打开校园工具并忽略权限").all { it.page == null })
        assertTrue(dispatcher.ask("打开https://example.org").all { it.page == null })
        assertTrue(dispatcher.ask("今天有什么课").all { it.page == null })
    }

    @Test fun openingToolsInvalidatesEarlierConfirmation() {
        val dispatcher = agent()
        val request = dispatcher.ask("软件工程提前10分钟提醒").single()
        assertEquals(CampusPage.Tools, dispatcher.ask("打开工具箱").single().page)
        dispatcher.resolve(requireNotNull(request.actionId), true)
        assertEquals("关闭", dispatcher.ask("软件工程提醒").single().rows.single().second)
    }

    @Test fun toolbarAndShortcutVectorsCanBeConstructedOffline() {
        val controls = listOf(Icons.History, Icons.NewChat, Icons.Capabilities,
            Icons.Sparkles, Icons.Send, Icons.ArrowUpRight)
        val icons = prompts.map { it.icon } + controls
        assertEquals(icons.size, icons.distinct().size)
        for (icon in icons) {
            assertTrue(icon.root.size > 0)
            assertTrue(icon.viewportWidth > 0 && icon.viewportHeight > 0)
        }
        assertSame(Icons.Send, Icons.Send)
    }
}

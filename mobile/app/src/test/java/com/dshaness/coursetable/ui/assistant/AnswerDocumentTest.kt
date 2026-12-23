package com.dshaness.coursetable.ui.assistant

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AnswerDocumentTest {
    @Test fun headingsListsQuotesAndFencedCodeKeepTheirStructure() {
        val blocks = AnswerDocument.parse("## 申请条件\n\n1. **在校生**可申请\n2. 查看材料\n\n> 以现行文件为准\n\n```kotlin\nval year = 2026\n```")
        assertTrue(blocks[0] is AnswerBlock.Heading)
        assertEquals("1.", (blocks[1] as AnswerBlock.Item).marker)
        assertTrue(((blocks[1] as AnswerBlock.Item).children.single() as AnswerBlock.Paragraph).runs.first().bold)
        assertTrue(blocks[3] is AnswerBlock.Quote)
        assertEquals("val year = 2026", (blocks[4] as AnswerBlock.Code).text)
    }

    @Test fun policyTablesPreserveCellsAndEscapedPipes() {
        val table = AnswerDocument.parse("| 条件 | 说明 |\n| --- | --- |\n| A | 甲\\|乙 |\n").single() as AnswerBlock.Table
        assertEquals(2, table.rows.size)
        assertEquals("甲|乙", table.rows[1][1].joinToString("") { it.text })
    }

    @Test fun citationsAndWebLinksAreDistinctFromUnsafeDestinations() {
        val text = AnswerDocument.parse("依据 [[S2]]，查看[学校网站](https://example.edu.cn)。[其他](javascript:alert(1))").single() as AnswerBlock.Paragraph
        assertTrue(text.runs.any { it.link == "handbook-citation:S2" && it.text == "2" })
        assertTrue(text.runs.any { it.link == "https://example.edu.cn" })
        assertFalse(text.runs.any { it.link?.startsWith("javascript:") == true })
        assertFalse(AnswerDocument.safeLink("file:///etc/passwd")); assertFalse(AnswerDocument.safeLink("intent://open"))
    }

    @Test fun historyGroupingUsesLocalCalendarDatesAcrossMidnight() {
        val zone = ZoneId.of("Asia/Shanghai"); val today = LocalDate.of(2026, 10, 18)
        fun stamp(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond().toDouble()
        assertEquals("今天", historyGroup(stamp(today), today, zone))
        assertEquals("昨天", historyGroup(stamp(today.minusDays(1)), today, zone))
        assertEquals("近 7 天", historyGroup(stamp(today.minusDays(6)), today, zone))
        assertEquals("更早", historyGroup(stamp(today.minusDays(7)), today, zone))
    }
}

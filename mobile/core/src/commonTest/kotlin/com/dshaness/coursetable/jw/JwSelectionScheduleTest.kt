package com.dshaness.coursetable.jw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JwSelectionScheduleTest {
    @Test fun singleSegmentBecomesReadable() {
        val slot = JwSelectionSchedule.parse("星期三第9-10节{1-8周}")!!.single()
        assertEquals(JwSelectionSlot(3, 9, 10, (1..8).toList(), "1–8周"), slot)
        assertEquals("周三 9–10节 · 1–8周", JwSelectionSchedule.label("星期三第9-10节{1-8周}"))
    }

    @Test fun multipleSegmentsWithAnySeparator() {
        for (raw in listOf("星期一第1-2节{1-16周};星期三第3-4节{1-16周}", "星期一第1-2节{1-16周}<br/>星期三第3-4节{1-16周}", "星期一第1-2节{1-16周}星期三第3-4节{1-16周}")) {
            assertEquals(listOf(1, 3), JwSelectionSchedule.parse(raw)!!.map { it.weekday }, raw)
        }
    }

    @Test fun oddEvenWeeksAndSinglePeriod() {
        val slot = JwSelectionSchedule.parse("星期日第5节{2-16周(双)}")!!.single()
        assertEquals(7, slot.weekday); assertEquals(5, slot.start); assertEquals(5, slot.end)
        assertEquals((2..16 step 2).toList(), slot.weeks)
        assertEquals("周日 5节 · 2–16周（双）", slot.label)
    }

    @Test fun unknownTextIsNeverGuessed() {
        assertNull(JwSelectionSchedule.parse("待定"))
        assertNull(JwSelectionSchedule.parse(""))
        // 有一段认不出就整体不认，避免漏掉一段导致误报「不冲突」
        assertNull(JwSelectionSchedule.parse("星期一第1-2节{1-16周};另行通知"))
        assertEquals("待定", JwSelectionSchedule.label("待定"))
    }

    @Test fun clashNeedsSameDayOverlappingPeriodsAndSharedWeeks() {
        val mine = JwSelectionSchedule.parse("星期四第11-12节{1-16周}")
        val algebra = "线性代数" to JwSelectionSchedule.parse("星期四第11-12节{1-8周}")
        val laterHalf = "后八周" to JwSelectionSchedule.parse("星期四第11-12节{9-16周}")
        val otherDay = "周五课" to JwSelectionSchedule.parse("星期五第11-12节{1-16周}")
        val unknown = "待定课" to JwSelectionSchedule.parse("待定")
        val clashes = JwSelectionSchedule.clashes(mine, listOf(algebra, laterHalf, otherDay, unknown))
        assertEquals(listOf("线性代数", "后八周"), clashes.map { it.name })
        assertEquals("和《线性代数》周四 11–12节冲突", clashes.first().message)
        val firstHalf = JwSelectionSchedule.parse("星期四第11-12节{1-8周}")
        assertTrue(JwSelectionSchedule.clashes(firstHalf, listOf(laterHalf)).isEmpty())
        assertTrue(JwSelectionSchedule.clashes(null, listOf(algebra)).isEmpty())
    }

    @Test fun weeksWithoutZhouCharacter() {
        // 有的学校花括号里不写「周」（参考 grabber 的样例）
        val plain = JwSelectionSchedule.parse("星期一第3-4节{1-8}<br/>星期三第5-6节{1-16}")!!
        assertEquals((1..8).toList(), plain[0].weeks); assertEquals("1–8周", plain[0].weeksText)
        assertEquals((1..16).toList(), plain[1].weeks)
        assertEquals((1..15 step 2).toList(), JwSelectionSchedule.parse("星期一第3-4节{1-15(单)}")!!.single().weeks)
        assertEquals("1–15周（单）", JwSelectionSchedule.parse("星期一第3-4节{1-15(单)}")!!.single().weeksText)
        assertEquals((3..10).toList(), JwSelectionSchedule.parse("星期二第1-2节{1-16(3-10)}")!!.single().weeks)
        assertEquals(listOf(1, 2, 3, 4, 6, 7, 8, 9), JwSelectionSchedule.parse("星期二第1-2节{1-4周,6-9周}")!!.single().weeks)
        // 不带「周」的前八周 vs 后八周：不能被当成「每周都上」而误报冲突
        val first = JwSelectionSchedule.parse("星期四第3-4节{1-8}")
        assertTrue(JwSelectionSchedule.clashes(first, listOf("后八周" to JwSelectionSchedule.parse("星期四第3-4节{9-16}"))).isEmpty())
    }

    @Test fun unreadableWeeksMeanUnknownNotEveryWeek() {
        assertNull(JwSelectionSchedule.parse("星期四第3-4节{第一至八周}"))
    }

    @Test fun oddAndEvenWeeksDoNotClash() {
        val odd = JwSelectionSchedule.parse("星期二第3-4节{1-16周(单)}")
        val even = "双周课" to JwSelectionSchedule.parse("星期二第3-4节{1-16周(双)}")
        assertTrue(JwSelectionSchedule.clashes(odd, listOf(even)).isEmpty())
    }
}

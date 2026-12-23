package com.dshaness.coursetable.jw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JwSelectionPlannerTest {
    private val category = JwSelectionCategory("cat", "通识选修", emptyMap())
    private fun course(id: String, name: String) = JwSelectionCourse(id, name, "2", category, emptyMap())
    private fun offer(course: JwSelectionCourse, id: String, teacher: String, time: String) =
        JwSelectionOffer(id, course.name, teacher, time, "示例楼", "", course.credits, course, emptyMap())

    private val photo = course("C1", "摄影")
    private val p1 = offer(photo, "S1", "甲老师", "星期三第9-10节{1-8周}")
    private val p2 = offer(photo, "S2", "乙老师", "星期四第11-12节{1-16周}")
    private val p3 = offer(photo, "S3", "丙老师", "星期五第1-2节{1-16周}")
    private val p4 = offer(photo, "S4", "丁老师", "星期五第3-4节{1-16周}")
    private val music = course("C2", "音乐")
    private val m1 = offer(music, "T1", "周老师", "星期三第9-10节{1-16周}")

    @Test fun choicesAddUpToThreeOfTheSameCourse() {
        val plan = JwSelectionPlan(listOf(p1)).adding(p2)!!.adding(p3)!!
        assertEquals(listOf("S1", "S2", "S3"), plan.choices.map { it.id })
        assertNull(plan.adding(p4), "最多 3 个志愿")
        assertNull(JwSelectionPlan(listOf(p1)).adding(m1), "不能把别的课加成志愿")
        assertNull(JwSelectionPlan(listOf(p1)).adding(p1), "不重复")
        assertEquals(2, plan.rank(p2))
    }

    @Test fun promoteAndRemove() {
        val plan = JwSelectionPlan(listOf(p1, p2, p3))
        assertEquals(listOf("S2", "S1", "S3"), plan.promoting(p2).choices.map { it.id })
        assertEquals(plan, plan.promoting(p1))
        assertEquals(listOf("S1", "S3"), plan.removing(p2)!!.choices.map { it.id })
        assertNull(JwSelectionPlan(listOf(p1)).removing(p1))
    }

    @Test fun clashesUseChosenAndOtherFirstChoicesOnly() {
        val chosen = listOf(JwSelectionChosen("M1", "M1-A", "线性代数", "", "星期四第11-12节{1-8周}", "", "2"))
        val plans = listOf(JwSelectionPlan(listOf(m1)))
        assertEquals(listOf("音乐"), JwSelectionPlanner.clashes(p1, chosen, plans).map { it.name })
        assertEquals(listOf("线性代数"), JwSelectionPlanner.clashes(p2, chosen, plans).map { it.name })
        // 同一门课自己的其他志愿不算冲突
        assertTrue(JwSelectionPlanner.clashes(p1, emptyList(), listOf(JwSelectionPlan(listOf(p2, p1)))).isEmpty())
    }

    @Test fun weekPreviewMarksClashesAndSkipsChosenPlans() {
        val chosen = listOf(JwSelectionChosen("C2", "T1", "音乐", "", "星期三第9-10节{1-16周}", "", "1"))
        val blocks = JwSelectionPlanner.week(chosen, listOf(JwSelectionPlan(listOf(p1)), JwSelectionPlan(listOf(m1))))
        // 音乐已选上：清单里那份不再重复画
        assertEquals(listOf("音乐" to false, "摄影" to true), blocks.map { it.name to it.queued })
        assertTrue(blocks.all { it.clash })
    }

    @Test fun unreadableTimesAreListedNotHidden() {
        val vague = offer(music, "T9", "某老师", "待定")
        assertEquals(listOf("音乐"), JwSelectionPlanner.unplaced(emptyList(), listOf(JwSelectionPlan(listOf(vague)))))
    }

    @Test fun reminderFiresFiveMinutesEarly() {
        assertEquals(1_000_000L - 5 * 60_000L, JwSelectionReminder.fireAt(1_000_000L))
    }
}

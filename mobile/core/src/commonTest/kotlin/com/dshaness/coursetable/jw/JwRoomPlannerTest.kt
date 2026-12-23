package com.dshaness.coursetable.jw

import com.dshaness.coursetable.data.Semester
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 空闲教室改版：常用时段、房间号、按楼分组（2026-11-27）。 */
class JwRoomPlannerTest {
    /** 默认作息：1–5 上午、6–10 下午、11–12 晚上。学校给 12 节。 */
    private val semester = Semester()
    private val school = (1..12).toList()

    @Test
    fun `上午下午晚上按作息时间分`() {
        assertEquals((1..5).toList(), JwRoomPlanner.periods(JwRoomSlot.Morning, school, semester, LocalTime(8, 0)))
        assertEquals((6..10).toList(), JwRoomPlanner.periods(JwRoomSlot.Afternoon, school, semester, LocalTime(8, 0)))
        assertEquals(listOf(11, 12), JwRoomPlanner.periods(JwRoomSlot.Evening, school, semester, LocalTime(8, 0)))
        assertEquals(school, JwRoomPlanner.periods(JwRoomSlot.AllDay, school, semester, LocalTime(8, 0)))
    }

    @Test
    fun `此刻起是还没下课的那节到这半天结束`() {
        // 15:00 在第 7 节（14:45–15:25）里
        assertEquals((7..10).toList(), JwRoomPlanner.periods(JwRoomSlot.Now, school, semester, LocalTime(15, 0)))
        // 课间 12:30（午休）→ 下午第一节起
        assertEquals((6..10).toList(), JwRoomPlanner.periods(JwRoomSlot.Now, school, semester, LocalTime(12, 30)))
        // 晚上课都上完了
        assertTrue(JwRoomPlanner.periods(JwRoomSlot.Now, school, semester, LocalTime(21, 0)).isEmpty())
    }

    @Test
    fun `作息里没有的节次按位置推`() {
        val shortDay = Semester(periods = Semester.DEFAULT_PERIODS.take(8))
        assertEquals(JwRoomSlot.Afternoon, JwRoomPlanner.half(10, shortDay))
        assertEquals(JwRoomSlot.Evening, JwRoomPlanner.half(13, shortDay))
    }

    @Test
    fun `房间号去掉楼名，按楼分组保持顺序`() {
        fun room(id: String, name: String, building: String) = JwFreeRoom(id, id, name, "文昌校区", building, "10", "公用普教", "35", "17")
        val rooms = listOf(room("1", "主楼-1002", "主楼"), room("2", "博学楼 203", "博学楼"), room("3", "主楼-1004", "主楼"), room("4", "体育馆", ""))
        assertEquals("1002", JwRoomPlanner.roomNumber(rooms[0]))
        assertEquals("203", JwRoomPlanner.roomNumber(rooms[1]))
        assertEquals("体育馆", JwRoomPlanner.roomNumber(rooms[3]))
        assertEquals(listOf("主楼" to 2, "博学楼" to 1, "其他" to 1), JwRoomPlanner.groups(rooms).map { it.building to it.rooms.size })
        assertEquals("第 7–10 节", JwRoomPlanner.periodLabel(listOf(10, 7, 8, 9)))
        assertEquals("第 1、3 节", JwRoomPlanner.periodLabel(listOf(3, 1)))
    }
}

package com.dshaness.coursetable.data

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「好友课表」：二维码要带上周次 / 开学日期 / 作息，存储要能增删改，
 * 切换看人时周次按真实日期对齐。
 */
class FriendTest {

    private class MemoryFile(var text: String = "") : TextFileStore {
        override val exists: Boolean get() = text.isNotEmpty()
        override fun readText(): String = text
        override fun writeText(text: String) {
            this.text = text
        }
    }

    private val mySemester = Semester(startDate = "2026-09-07", totalWeeks = 20, periods = OrgFixtures.periods)

    // ------------------------------------------------------------ 二维码新字段

    @Test
    fun `二维码带上周次开学日期作息和总周数并能还原`() {
        val courses = listOf(
            Course(name = "高等数学", weekday = 1, startPeriod = 1, endPeriod = 2, weeks = listOf(1, 3, 5, 7)),
            Course(name = "大学物理", weekday = 2, startPeriod = 3, endPeriod = 4, weeks = (1..16).toList()),
            Course(name = "体育", weekday = 3, startPeriod = 6, endPeriod = 7),
        )
        val me = shareMemberOf("李四", "软件2302", mySemester, courses)
        val encoded = assertIs<MemberQrEncode.Encoded>(MemberQrCode.encode(me))
        val decoded = assertIs<MemberQrDecode.Success>(MemberQrCode.decode(encoded.text)).member

        assertEquals("2026-09-07", decoded.semesterStart)
        assertEquals(20, decoded.totalWeeks)
        assertEquals("08:40", decoded.periodEnds.first())
        assertEquals(OrgFixtures.periodStarts, decoded.periodStarts)
        assertEquals(listOf(1, 3, 5, 7), decoded.courses[0].weeks)
        assertEquals((1..16).toList(), decoded.courses[1].weeks)
        assertTrue(decoded.courses[2].weeks.isEmpty(), "每周上的课解出来仍是空集合")
    }

    @Test
    fun `满载课表带上周次后仍在容量上限内`() {
        // 23 门课全部是「1-8,10-17 周」这种非连续周次，最占字节的常见情况
        val courses = OrgFixtures.fullCourses.map { it.copy(weeks = (1..8).toList() + (10..17).toList()) }
        val encoded = assertIs<MemberQrEncode.Encoded>(
            MemberQrCode.encode(shareMemberOf("张三", "计科2301", mySemester, courses)),
        )
        println("带周次的满载二维码：" + encoded.bytes + " 字节（上限 " + MemberQrCode.MAX_CONTENT_BYTES + "）")
        assertTrue(encoded.bytes <= MemberQrCode.MAX_CONTENT_BYTES)
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun `旧版二维码（没有新字段）照样能扫，周次按每周处理`() {
        val legacyJson = """{"v":1,"n":"王五","c":"机电2301","p":["08:00"],"s":[{"d":1,"a":1,"b":2,"n":"高数"}]}"""
        val packed = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .encode(GzipCodec.compress(legacyJson.encodeToByteArray()))
        val member = assertIs<MemberQrDecode.Success>(MemberQrCode.decode(MemberQrCode.PREFIX + packed)).member

        assertEquals("王五", member.name)
        assertEquals("", member.semesterStart)
        assertEquals(0, member.totalWeeks)
        assertTrue(member.periodEnds.isEmpty())
        assertTrue(member.courses.single().weeks.isEmpty())
    }

    @Test
    fun `周次压缩写法可以往返且坏片段被丢掉`() {
        assertEquals("1-3,5,7-9", MemberQrCode.packWeeks(listOf(9, 1, 2, 3, 5, 7, 8)))
        assertEquals("", MemberQrCode.packWeeks(emptyList()))
        assertEquals(listOf(1, 2, 3, 5, 7, 8, 9), MemberQrCode.unpackWeeks("1-3,5,7-9"))
        assertEquals(listOf(2, 4), MemberQrCode.unpackWeeks("2,x,4,5-3,1-2-3,0,61"))
        assertEquals(listOf(1, 2), MemberQrCode.unpackWeeks(" 1-2 "))
        assertTrue(MemberQrCode.unpackWeeks("1-999999").isEmpty(), "超出上限的区间整段丢掉，不撑爆列表")
    }

    // ------------------------------------------------------------ 存储

    @Test
    fun `添加好友会落盘，同班同名更新课表并保留原 id`() {
        val file = MemoryFile()
        val store = FriendStore(file)
        val first = assertIs<OrgMemberImport.Added>(store.add(OrgFixtures.member(name = "李四"), epochMs = 100))
        assertTrue(file.text.contains("李四"))

        val newer = OrgFixtures.member(name = "李四", courses = OrgFixtures.fullCourses.take(2))
        val second = assertIs<OrgMemberImport.Updated>(store.add(newer, epochMs = 200))
        assertEquals(first.member.id, second.member.id)
        assertEquals(1, store.current.friends.size)
        assertEquals(2, store.current.friends.single().courses.size)
        assertEquals(200, store.current.friends.single().importedAtEpochMs)

        // 重新打开文件，内容一致
        assertEquals(store.current, FriendStore(file).current)
    }

    @Test
    fun `空名不收，删除后 JSON 里不留姓名`() {
        val file = MemoryFile()
        val store = FriendStore(file)
        assertNull(store.add(OrgFixtures.member(name = "  ")))
        val added = assertIs<OrgMemberImport.Added>(store.add(OrgFixtures.member(name = "赵六")))
        assertNotNull(store.friend(added.member.id))

        store.remove(added.member.id)
        assertNull(store.friend(added.member.id))
        assertFalse(file.text.contains("赵六"))
    }

    @Test
    fun `坏文件按空列表处理`() {
        assertTrue(FriendStore(MemoryFile("{ 不是 json")).current.friends.isEmpty())
    }

    // ------------------------------------------------------------ 课表视图

    @Test
    fun `好友视图用他的课和作息，显示偏好沿用我的`() {
        val friend = OrgMember(
            name = "李四",
            periodStarts = listOf("08:30", "09:20"),
            periodEnds = listOf("09:15"),
            courses = listOf(Course(name = "线代", weekday = 2, startPeriod = 1, endPeriod = 2)),
            semesterStart = "2026-08-31",
            totalWeeks = 18,
        )
        val mine = TimetableData(
            semester = mySemester.copy(showWeekend = false),
            courses = listOf(Course(name = "我的课")),
            settings = AppSettings(gridRowHeight = 60),
        )
        val view = FriendTimetable.view(friend, mine)

        assertEquals(listOf("线代"), view.courses.map { it.name })
        assertEquals("2026-08-31", view.semester.startDate)
        assertEquals(18, view.semester.totalWeeks)
        assertFalse(view.semester.showWeekend)
        assertEquals(60, view.settings.gridRowHeight)
        assertEquals(PeriodTime(1, "08:30", "09:15"), view.semester.periods[0])
        assertEquals(PeriodTime(2, "09:20", ""), view.semester.periods[1])
    }

    @Test
    fun `旧数据没有开学日期和作息时沿用我的`() {
        val friend = OrgMember(name = "王五")
        val semester = FriendTimetable.semesterOf(friend, mySemester)
        assertEquals(mySemester.startDate, semester.startDate)
        assertEquals(mySemester.totalWeeks, semester.totalWeeks)
        assertEquals(mySemester.periods, semester.periods)
    }

    @Test
    fun `切换看人时按同一个周一对齐周次`() {
        val friend = mySemester.copy(startDate = "2026-08-31", totalWeeks = 18)
        // 我的第 8 周周一 = 10-26；好友 8-31 开学，那天是他的第 9 周
        assertEquals(9, FriendTimetable.alignedWeek(mySemester, 8, friend))
        assertEquals(8, FriendTimetable.alignedWeek(friend, 9, mySemester))
        // 超出范围夹到首末周
        assertEquals(18, FriendTimetable.alignedWeek(mySemester, 20, friend))
        assertEquals(1, FriendTimetable.alignedWeek(friend, 1, mySemester))
        // 没有开学日期就保持周数
        assertEquals(5, FriendTimetable.alignedWeek(mySemester.copy(startDate = ""), 5, friend))
    }

    @Test
    fun `更新时间文案`() {
        val hour = 60L * 60 * 1000
        assertEquals("", FriendTimetable.updatedLabel(0, 10 * hour))
        assertEquals("刚刚更新", FriendTimetable.updatedLabel(hour, hour + 5))
        assertEquals("5 小时前更新", FriendTimetable.updatedLabel(hour, 6 * hour))
        assertEquals("3 天前更新", FriendTimetable.updatedLabel(hour, hour + 72 * hour))
        assertEquals("刚刚更新", FriendTimetable.updatedLabel(10 * hour, hour), "时钟回拨不出现负数")
    }
}

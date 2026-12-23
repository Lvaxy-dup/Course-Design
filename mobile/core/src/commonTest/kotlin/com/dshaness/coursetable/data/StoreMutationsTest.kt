package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 设置界面用的「一处改一个字段」接口。
 *
 * 它们存在的理由是 Swift：Kotlin 的 `copy` 到 Swift 是 `doCopy(...)`，每个字段都得列出来，
 * Semester 加一个字段 Swift 那边所有调用点就全断。所以这些方法的行为要盯住——
 * 尤其是「只改这一个字段、别把别的碰坏」和「边界要夹住」。
 */
class StoreMutationsTest {

    private class MemoryFile(private var text: String = "") : TextFileStore {
        override val exists: Boolean get() = text.isNotEmpty()
        override fun readText(): String = text
        override fun writeText(text: String) { this.text = text }
        fun raw(): String = text
    }

    private fun store() = TimetableStore(MemoryFile())

    @Test
    fun `导入默认九月七日周一并保留用户自定义日期`() {
        val store = store()
        assertEquals("2026-09-07", store.current.semester.startDate)
        assertEquals(1, store.current.semester.weekOf(kotlinx.datetime.LocalDate(2026, 9, 7)))
        store.setSemesterStartDate("")
        store.importCourses(listOf(Course(name = "测试")), false)
        assertEquals("2026-09-07", store.current.semester.startDate)
        store.setSemesterStartDate("2026-09-14")
        store.importCourses(listOf(Course(name = "测试")), true)
        assertEquals("2026-09-14", store.current.semester.startDate)
    }

    @Test
    fun `改学期名称不会动到别的字段`() {
        val store = store()
        store.setSemesterStartDate("2026-08-31")
        store.setSemesterTotalWeeks(18)
        val before = store.current.semester

        store.setSemesterName("2027 春")

        assertEquals("2027 春", store.current.semester.name)
        assertEquals("2026-08-31", store.current.semester.startDate)
        assertEquals(18, store.current.semester.totalWeeks)
        assertEquals(before.periods, store.current.semester.periods)
    }

    @Test
    fun `总周数会被夹在合理范围里`() {
        val store = store()
        store.setSemesterTotalWeeks(999)
        assertEquals(TimetableStore.MAX_TOTAL_WEEKS, store.current.semester.totalWeeks)
        store.setSemesterTotalWeeks(-5)
        assertEquals(TimetableStore.MIN_TOTAL_WEEKS, store.current.semester.totalWeeks)
    }

    @Test
    fun `课程色饱和度会被夹在合法范围，且只改这一个字段`() {
        val store = store()
        store.setSemesterName("2027 春")
        store.setCourseSaturation(999)
        assertEquals(COURSE_SATURATION_MAX, store.current.settings.courseSaturation)
        store.setCourseSaturation(-3)
        assertEquals(COURSE_SATURATION_MIN, store.current.settings.courseSaturation)
        store.setCourseSaturation(24)
        assertEquals(24, store.current.settings.courseSaturation)
        assertEquals("2027 春", store.current.semester.name)
    }

    @Test
    fun `改单节时间只动那一节，而且会按节次排好`() {
        val store = store()
        store.setSemesterPeriods(
            listOf(
                PeriodTime(period = 2, start = "08:55", end = "09:40"),
                PeriodTime(period = 1, start = "08:00", end = "08:45"),
            ),
        )
        // 顺序要排好，不能按传入顺序原样存
        assertEquals(listOf(1, 2), store.current.semester.periods.map { it.period })

        store.setPeriodTime(period = 1, start = "08:10", end = "08:55")

        val periods = store.current.semester.periods
        assertEquals(2, periods.size)
        assertEquals("08:10" to "08:55", periods.first { it.period == 1 }.let { it.start to it.end })
        assertEquals("08:55" to "09:40", periods.first { it.period == 2 }.let { it.start to it.end })
    }

    @Test
    fun `格子尺寸传 0 表示自动，超上限会被夹住`() {
        val store = store()
        store.setGridSize(rowHeightDp = 0, columnWidthDp = 0)
        assertEquals(0, store.current.settings.gridRowHeight)
        assertEquals(0, store.current.settings.gridColumnWidth)

        store.setGridSize(rowHeightDp = 999, columnWidthDp = -3)
        assertEquals(TimetableStore.MAX_GRID_CELL_DP, store.current.settings.gridRowHeight)
        assertEquals(0, store.current.settings.gridColumnWidth)
    }

    @Test
    fun `深浅色三种取值都能来回切`() {
        val store = store()
        store.setThemeMode(ThemeMode.Dark)
        assertEquals(true, store.current.settings.darkMode)
        store.setThemeMode(ThemeMode.Light)
        assertEquals(false, store.current.settings.darkMode)
        store.setThemeMode(ThemeMode.System)
        assertEquals(null, store.current.settings.darkMode)
    }

    @Test
    fun `问候语为空时存空串（界面自己回落「你好」）`() {
        val store = store()
        store.setGreeting("")
        assertEquals("", store.current.settings.greeting)
        store.setGreeting("小马")
        assertEquals("小马", store.current.settings.greeting)
    }

    @Test
    fun `生成器的初始参数：没生成过就从现有作息反推`() {
        val store = store()
        // 默认学期带 8 节（1-4 上午 + 5-8 下午），没有晚课
        store.setSemesterPeriods(
            listOf(
                PeriodTime(period = 1, start = "08:00", end = "08:45"),
                PeriodTime(period = 2, start = "08:55", end = "09:40"),
                PeriodTime(period = 3, start = "14:00", end = "14:45"),
                PeriodTime(period = 4, start = "14:55", end = "15:40"),
            ),
        )
        val initial = store.initialScheduleTemplate()
        // 反推出来的不该带晚课（默认参数里是 4 节晚课，那样一打开就是开着的）
        assertEquals(0, initial.eveningCount)
        assertEquals(45, initial.periodMinutes)
    }

    @Test
    fun `生成过之后就记着上次的参数`() {
        val store = store()
        val custom = ScheduleTemplate(periodMinutes = 50, morningCount = 3, afternoonCount = 2, eveningCount = 0)
        store.setScheduleTemplate(template = custom)
        assertEquals(custom, store.initialScheduleTemplate())
    }

    @Test
    fun `背景图文件名与模糊程度`() {
        val store = store()
        store.setBackgroundImage(fileName = "timetable_background_123.jpg")
        assertEquals("timetable_background_123.jpg", store.current.settings.backgroundImage)
        // 清掉背景图（空串）也要能存住
        store.setBackgroundImage(fileName = "")
        assertEquals("", store.current.settings.backgroundImage)
    }

    @Test
    fun `模糊程度会被夹在 0 到上限之间`() {
        val store = store()
        store.setBackgroundBlur(dp = 12)
        assertEquals(12, store.current.settings.backgroundBlur)
        store.setBackgroundBlur(dp = 999)
        assertEquals(TimetableStore.MAX_BACKGROUND_BLUR_DP, store.current.settings.backgroundBlur)
        store.setBackgroundBlur(dp = -3)
        assertEquals(0, store.current.settings.backgroundBlur)
    }

    @Test
    fun `动态取色开关`() {
        val store = store()
        assertTrue(store.current.settings.dynamicColor, "默认是开的（和安卓一致）")
        store.setDynamicColor(on = false)
        assertFalse(store.current.settings.dynamicColor)
        store.setDynamicColor(on = true)
        assertTrue(store.current.settings.dynamicColor)
    }

    @Test
    fun `提醒分钟数 0 表示关闭，超范围会被夹住`() {
        val store = store()
        store.setReminderMinutes(minutes = 0)
        assertEquals(0, store.current.settings.reminderMinutes)
        store.setReminderMinutes(minutes = 20)
        assertEquals(20, store.current.settings.reminderMinutes)
        store.setReminderMinutes(minutes = 999)
        assertEquals(TimetableStore.MAX_REMINDER_MINUTES, store.current.settings.reminderMinutes)
        store.setReminderMinutes(minutes = -5)
        assertEquals(0, store.current.settings.reminderMinutes)
    }

    @Test
    fun `重新导入课表时保留课程级提醒`() {
        val store = store()
        store.upsertCourse(
            Course(
                name = "高等数学",
                weekday = 1,
                startPeriod = 1,
                reminderMinutes = 5,
                reminderNote = "带习题册",
            ),
        )

        store.importCourses(
            listOf(Course(name = "高等数学", weekday = 1, startPeriod = 1, teacher = "新老师")),
            replace = true,
        )

        val imported = store.current.courses.single()
        assertEquals(5, imported.reminderMinutes)
        assertEquals("带习题册", imported.reminderNote)
        assertEquals("新老师", imported.teacher)
    }

    @Test
    fun `同一门课程全部应用提醒只同步提醒字段`() {
        val store = store()
        val monday = Course(id = "mon", name = "高等数学", weekday = 1, teacher = "张老师")
        val tuesday = Course(id = "tue", name = "高等数学", weekday = 2, teacher = "张老师")
        store.upsertCourse(monday)
        store.upsertCourse(tuesday)

        store.upsertCourse(
            monday.copy(reminderMinutes = 5, reminderNote = "带习题册"),
            applyReminderToSameName = true,
        )
        val afterAll = store.current.courses.associateBy { it.id }
        assertEquals(5, afterAll.getValue("mon").reminderMinutes)
        assertEquals(5, afterAll.getValue("tue").reminderMinutes, "周二那节也要一起改")
        assertEquals("带习题册", afterAll.getValue("tue").reminderNote)
        assertEquals(2, afterAll.getValue("tue").weekday, "只同步提醒，不能改周几")

        store.upsertCourse(monday.copy(reminderMinutes = 10), applyReminderToSameName = false)
        val afterOne = store.current.courses.associateBy { it.id }
        assertEquals(10, afterOne.getValue("mon").reminderMinutes)
        assertEquals(5, afterOne.getValue("tue").reminderMinutes, "不勾选时只改当前这一节")
    }

    @Test
    fun `改设置会落盘`() {
        val file = MemoryFile()
        val store = TimetableStore(file)
        store.setGreeting("落盘测试")
        assertTrue(file.raw().contains("落盘测试"), "改完应该写进文件：${file.raw().take(120)}")
    }

    // --------------------------------------------------- 教务导入：自动登录 / 落地方式

    @Test
    fun `自动登录开关默认关，能开能关`() {
        val store = store()
        assertFalse(store.current.settings.jwAutoLogin, "默认必须是关的（用户勾了才存）")
        store.setJwAutoLogin(true)
        assertTrue(store.current.settings.jwAutoLogin)
        store.setJwAutoLogin(false)
        assertFalse(store.current.settings.jwAutoLogin)
    }

    @Test
    fun `上次的落地方式：没选过是 null，选过能读回来`() {
        val store = store()
        assertEquals(null, jwImportModeOf(store.current.settings.jwLastImportMode))
        store.setJwLastImportMode(JwImportMode.Replace)
        assertEquals(JwImportMode.Replace, jwImportModeOf(store.current.settings.jwLastImportMode))
        store.setJwLastImportMode(JwImportMode.Append)
        assertEquals(JwImportMode.Append, jwImportModeOf(store.current.settings.jwLastImportMode))
    }

    @Test
    fun `落地方式字符串解析对大小写和空白宽容，不认识的值当没选过`() {
        assertEquals(JwImportMode.Append, jwImportModeOf(" Append "))
        assertEquals(JwImportMode.Replace, jwImportModeOf("REPLACE"))
        assertEquals(null, jwImportModeOf(""))
        assertEquals(null, jwImportModeOf("merge"))
    }

    @Test
    fun `关掉自动登录不会把记住的落地方式清掉`() {
        val store = store()
        store.setJwAutoLogin(true)
        store.setJwLastImportMode(JwImportMode.Replace)
        store.setJwAutoLogin(false)
        assertFalse(store.current.settings.jwAutoLogin)
        assertEquals(
            JwImportMode.Replace,
            jwImportModeOf(store.current.settings.jwLastImportMode),
            "关自动登录只动开关，不该把上次的落地方式一起清了",
        )
    }

    // --------------------------------------------------- 自动同步开关与节流时间

    @Test
    fun autoSyncIsOnByDefaultAndTogglable() {
        val store = store()
        assertTrue(store.current.settings.jwAutoSync, "自动同步默认开")
        assertEquals(0L, store.current.settings.jwLastAutoSyncAt)
        assertEquals(0L, store.current.settings.jwLastAutoSyncAttemptAt)
        store.setJwAutoSync(false)
        assertFalse(store.current.settings.jwAutoSync)
    }

    @Test
    fun aFailedAttemptMovesThrottleButKeepsLastSuccess() {
        val store = store()
        store.setJwAutoSyncResult(epochMs = 1_000L, success = true)
        assertEquals(1_000L, store.current.settings.jwLastAutoSyncAt)
        assertEquals(1_000L, store.current.settings.jwLastAutoSyncAttemptAt)

        store.setJwAutoSyncResult(epochMs = 2_000L, success = false)
        assertEquals(1_000L, store.current.settings.jwLastAutoSyncAt, "失败不该清掉上次成功时间")
        assertEquals(2_000L, store.current.settings.jwLastAutoSyncAttemptAt, "失败也要推进节流时间")
    }
}

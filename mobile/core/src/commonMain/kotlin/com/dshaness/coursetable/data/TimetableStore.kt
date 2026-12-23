package com.dshaness.coursetable.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * 课表数据的唯一真相来源。
 *
 * 存储选型：单个 JSON 文件 + StateFlow。
 * 课表数据量很小（几十条），不需要 Room 的查询能力；JSON 还顺带解决了
 * 导入导出与备份。等真要多学期检索、按条件查询时再换 Room，
 * 届时只需要替换这个类的实现，UI 拿的接口不变。
 */
class TimetableStore(private val file: TextFileStore) {
    private val writes = TimetableWriteLock()

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val _data = MutableStateFlow(load())
    val data: StateFlow<TimetableData> = _data.asStateFlow()

    val current: TimetableData get() = _data.value

    private fun load(): TimetableData {
        if (!file.exists) return TimetableData()
        val text = runCatching { file.readText() }.getOrElse { return TimetableData() }
        val decoded = runCatching {
            json.decodeFromString(TimetableData.serializer(), text)
        }.getOrElse { return TimetableData() }
        val migrated = migrate(decoded, text)
        if (migrated != decoded) {
            runCatching { file.writeText(json.encodeToString(TimetableData.serializer(), migrated)) }
        }
        return migrated
    }

    private fun migrate(decoded: TimetableData, text: String): TimetableData {
        var settings = decoded.settings
        if (!settings.reminderDefaultMigrated) {
            // 旧版本默认 10 分钟；用户要求默认半小时。只迁移一次，之后保留用户自己选的值。
            settings = settings.copy(
                reminderMinutes = if (settings.reminderMinutes == 10) 30 else settings.reminderMinutes,
                reminderDefaultMigrated = true,
            )
        }
        // 文件是引导上线前的版本写的（没有这个字段）= 老用户，不再弹新手引导。
        // 新版本一律 encodeDefaults，写过一次之后字段一定在，所以只会迁移一次。
        val hasOnboardingFlag = runCatching {
            json.parseToJsonElement(text).jsonObject["settings"]?.jsonObject?.containsKey("onboardingDone") == true
        }.getOrDefault(true)
        if (!hasOnboardingFlag) settings = settings.copy(onboardingDone = true)
        return if (settings == decoded.settings) decoded else decoded.copy(settings = settings)
    }

    /**
     * The store replaces the file atomically (see [TextFileStore]); runCatching keeps
     * a failed write from crashing the UI.
     */
    private fun persist(data: TimetableData) {
        runCatching {
            file.writeText(json.encodeToString(TimetableData.serializer(), data))
        }
    }

    fun update(transform: (TimetableData) -> TimetableData) = writes.locked {
        val before = _data.value
        val next = transform(before)
        if (next == before) return@locked
        _data.value = next
        persist(next)
    }

    /** The confirmed preview must still describe this snapshot, and a failed write must not publish an edit. */
    internal fun updateConfirmed(expected: TimetableData, transform: (TimetableData) -> TimetableData): Boolean = writes.locked {
        if (_data.value != expected) return@locked false
        val next = transform(expected)
        if (next != expected) {
            file.writeText(json.encodeToString(TimetableData.serializer(), next))
            _data.value = next
        }
        true
    }

    // --- 课程 ---

    /**
     * 保存一门课。
     *
     * @param applyReminderToSameName true = 把提醒分钟数和留言同步到所有同名课程
     *   （同一门课一周上多次时，课表里是多个 [Course]，提醒设置默认只改当前那一节）。
     */
    fun upsertCourse(course: Course, applyReminderToSameName: Boolean = false) = update { data ->
        val targetName = course.name.trim()
        // 手动改了这节课的名字 / 星期 / 起始节：它的单周调课跟着换钥匙，别悄悄失效
        val before = data.courses.firstOrNull { it.id == course.id }
        val adjustments = if (before == null || data.adjustments.none { it.isFor(before) }) data.adjustments else
            data.adjustments.map {
                if (it.isFor(before)) it.copy(name = targetName, weekday = course.weekday, startPeriod = course.startPeriod) else it
            }
        val courses = data.courses.map { existing ->
            when {
                existing.id == course.id -> course
                applyReminderToSameName && existing.name.trim() == targetName ->
                    existing.copy(
                        reminderMinutes = course.reminderMinutes,
                        reminderNote = course.reminderNote,
                    )
                else -> existing
            }
        }
        data.copy(
            courses = if (courses.any { it.id == course.id }) courses else courses + course,
            adjustments = adjustments,
        )
    }

    /** 给 Swift 的显式入口：Kotlin 的默认参数在 Swift 侧不能省略。 */
    fun upsertCourseWithReminderScope(course: Course, applyReminderToSameName: Boolean) =
        upsertCourse(course, applyReminderToSameName)

    fun deleteCourse(id: String) = update { data ->
        val removed = data.courses.firstOrNull { it.id == id }
        val rest = data.courses.filterNot { it.id == id }
        // 这节课删了（且没有同名同时段的另一节）：它的单周调课也一起清掉
        val adjustments = if (removed == null || rest.any { it.sameSlotAs(removed) }) data.adjustments
            else data.adjustments.filterNot { it.isFor(removed) }
        data.copy(courses = rest, adjustments = adjustments)
    }

    // --- 只改某一周（调课 / 停课，见 CourseAdjustment.kt） ---

    /** 把 [source] 第 [week] 周的调课设成 [adjustment]；null = 恢复原样。撤销也走这里。 */
    fun setWeekAdjustment(source: Course, week: Int, adjustment: CourseAdjustment?) =
        update { it.withWeekAdjustment(source, week, adjustment, alsoRestoreTargetWeek = true) }

    /** 第 [week] 周把 [source] 调到星期 [toWeekday] 第 [toStartPeriod] 节开始；[toWeek] 不同 = 调到别的周。 */
    fun moveCourseInWeek(
        source: Course,
        week: Int,
        toWeekday: Int,
        toStartPeriod: Int,
        toWeek: Int = week,
    ) = setWeekAdjustment(
        source,
        week,
        if (toWeek == week && toWeekday == source.weekday && toStartPeriod == source.startPeriod) null
        else CourseAdjustment.moved(source, week, toWeekday, toStartPeriod, toWeek),
    )

    /** 第 [week] 周停课：这一周不显示、不提醒。 */
    fun cancelCourseInWeek(source: Course, week: Int) =
        setWeekAdjustment(source, week, CourseAdjustment.cancelled(source, week))

    /** 第 [week] 周恢复原时间（调课、停课都撤掉）。 */
    fun restoreCourseInWeek(source: Course, week: Int) = setWeekAdjustment(source, week, null)

    /**
     * 导入时写入课程。
     * @param replace true 覆盖全部课表，false 追加（重复的时段会被替换）
     */
    fun importCourses(imported: List<Course>, replace: Boolean) = importCourses(imported, replace) {
        if (it.startDate.isBlank()) it.copy(startDate = Semester().startDate) else it
    }

    fun importSchoolCourses(
        imported: List<Course>,
        replace: Boolean,
        semesterName: String?,
        schoolStartDate: String?,
    ) = importCourses(imported, replace) { semester ->
        semester.copy(
            name = semesterName?.takeIf { it.isNotBlank() && semester.name == Semester().name } ?: semester.name,
            startDate = schoolStartDate?.takeUnless { semester.startDateManuallySet } ?: semester.startDate,
        )
    }

    private fun importCourses(
        imported: List<Course>,
        replace: Boolean,
        resolveSemester: (Semester) -> Semester,
    ) = update { data ->
        val semester = resolveSemester(data.semester)
        // 同一门课再次导入时，课表内容以教务为准，但用户手动设置的课前提醒必须保留；
        // 否则每次自动同步/更新后，课程级提醒会悄悄变回「跟随全局」。
        val key = { c: Course -> Triple(c.weekday, c.startPeriod, c.name) }
        val existingByKey = data.courses.associateBy(key)
        val merged = imported.map { incoming ->
            val previous = existingByKey[key(incoming)]
            if (previous == null) {
                incoming
            } else {
                incoming.copy(
                    reminderMinutes = previous.reminderMinutes,
                    reminderNote = previous.reminderNote,
                )
            }
        }
        if (replace) {
            data.copy(courses = merged, semester = semester)
        } else {
            // 追加模式：同一「星期几 + 起始节 + 名称」视为同一格，用新数据覆盖
            val importedKeys = merged.map(key).toSet()
            data.copy(courses = data.courses.filterNot { key(it) in importedKeys } + merged, semester = semester)
        }
    }

    fun clearCourses() = update { it.copy(courses = emptyList(), adjustments = emptyList()) }

    // --- 学期与设置 ---

    fun updateSemester(transform: (Semester) -> Semester) = update { it.copy(semester = transform(it.semester)) }

    fun updateSettings(transform: (AppSettings) -> AppSettings) = update { it.copy(settings = transform(it.settings)) }

    // --- 一处改一个字段的窄接口 ---
    //
    // 给不写 Kotlin 的界面（Swift）用：Kotlin 的 `copy` 到 Swift 是 `doCopy(...)`，
    // **每个字段都得列出来**——Semester 加一个字段，Swift 那边所有调用点就全断了。
    // 所以设置界面要改什么，这里就给一个只改那个字段的方法。

    fun setSemesterName(name: String) = updateSemester { it.copy(name = name) }

    /** @param isoDate "yyyy-MM-dd"，空串表示没设置 */
    fun setSemesterStartDate(isoDate: String) =
        updateSemester { it.copy(startDate = isoDate, startDateManuallySet = isoDate.isNotBlank()) }

    fun setSemesterTotalWeeks(weeks: Int) =
        updateSemester { it.copy(totalWeeks = weeks.coerceIn(MIN_TOTAL_WEEKS, MAX_TOTAL_WEEKS)) }

    fun setShowWeekend(show: Boolean) = updateSemester { it.copy(showWeekend = show) }

    fun setShowEvening(show: Boolean) = updateSemester { it.copy(showEvening = show) }

    /** 整张作息表一起换（改单节时间、或「快速生成作息时间」都走这里）。 */
    fun setSemesterPeriods(periods: List<PeriodTime>) =
        updateSemester { it.copy(periods = periods.sortedBy { p -> p.period }) }

    /** 改某一节的上下课时间。 */
    fun setPeriodTime(period: Int, start: String, end: String) = setSemesterPeriods(
        current.semester.periods.map {
            if (it.period == period) it.copy(start = start, end = end) else it
        },
    )

    fun setGreeting(text: String) = updateSettings { it.copy(greeting = text) }

    /**
     * 教务系统地址（各校域名不同）。导入页的地址栏改过、读取成功之后存这里。
     *
     * 为什么单独给一个方法：Swift 没有 Kotlin 的 `copy` 默认参数，只能把 AppSettings 的
     * 每个字段都列出来——以后加字段会悄悄漏掉，所以走这套「一处改一个字段」的窄接口。
     */
    fun setJwBaseUrl(url: String) = updateSettings { it.copy(jwBaseUrl = url.trim()) }

    /**
     * 「记住账号密码，自动登录」开关。**账号密码本身不在这里**——它们在平台的安全存储里，
     * 这里只记用户要不要自动登录（默认 false，用户勾了才为 true）。
     */
    fun setJwAutoLogin(on: Boolean) = updateSettings { it.copy(jwAutoLogin = on) }

    /** 记住按班级导入上次用的筛选（[com.dshaness.coursetable.jw.JwClassQuery.encoded]），下次自动带出。 */
    fun setLastClassQuery(encoded: String) = updateSettings { it.copy(jwLastClassQuery = encoded) }

    /**
     * 记住教务导入上次的落地方式，下次自动导入直接照做。
     * 存的是 [JwImportMode.storageValue]（"append" / "replace"）。
     */
    fun setJwLastImportMode(mode: JwImportMode) =
        updateSettings { it.copy(jwLastImportMode = mode.storageValue) }

    /**
     * 「登录一次之后课表自动同步」的总开关（默认开）。
     *
     * 只是用户许可；真正跑不跑还要看 [JwAutoSync.isEligible]（勾过记住账号 + 导入过 + 有凭据）。
     */
    fun setJwAutoSync(on: Boolean) = updateSettings { it.copy(jwAutoSync = on) }

    /** 「成绩/考试更新通知」开关（默认开；真正跑不跑看 [JwAcademicWatch.isEligible]）。 */
    fun setJwAcademicNotify(on: Boolean) = updateSettings { it.copy(jwAcademicNotify = on) }

    /** 新手引导看完 / 跳过（true），或设置里「再看一遍」（false）。 */
    fun setOnboardingDone(done: Boolean) = updateSettings { it.copy(onboardingDone = done) }

    /**
     * 记一次自动同步的结果（节流与设置页显示共用）。
     *
     * - 无论成功失败都更新 [AppSettings.jwLastAutoSyncAttemptAt]（节流只看它，
     *   失败不会在下次进前台时立刻重试——正方登录失败会锁账号）；
     * - 成功时才把 [AppSettings.jwLastAutoSyncAt] 推到 [epochMs]。
     */
    fun setJwAutoSyncResult(epochMs: Long, success: Boolean) = updateSettings {
        it.copy(
            jwLastAutoSyncAttemptAt = epochMs,
            jwLastAutoSyncAt = if (success) epochMs else it.jwLastAutoSyncAt,
        )
    }

    /**
     * 背景图文件名（放在 App 自己的目录下）。空串 = 没设置。
     *
     * 存文件名而不是图片本身：选图时会把图片复制进应用目录（Android 是 filesDir，
     * iOS 是 Documents），文件名带时间戳——固定文件名会让界面的缓存 key 不变，
     * 换了图还显示旧的。
     */
    fun setBackgroundImage(fileName: String) = updateSettings { it.copy(backgroundImage = fileName) }

    /**
     * 是否「动态取色」：主题色跟着背景图走。
     *
     * 安卓那边这个开关还有「跟随壁纸（Material You）」的含义，iOS 没有对应物，
     * 所以 iOS 上只在设了背景图时才有意义（界面会把开关灰掉并说明）。
     */
    fun setDynamicColor(on: Boolean) = updateSettings { it.copy(dynamicColor = on) }

    /**
     * 上课前多少分钟提醒。**0 = 关闭**（和安卓的设置一致）。
     *
     * 排期本身由 `planReminders` 算（在 ReminderPlan.kt 里，13 个单测），
     * 这里只管存这个数字。
     */
    fun setReminderMinutes(minutes: Int) =
        updateSettings { it.copy(reminderMinutes = minutes.coerceIn(0, MAX_REMINDER_MINUTES)) }

    /** 连续课程不提醒（给 Swift 的窄接口；Android 也可以直接 copy）。 */
    fun setSkipBackToBackReminders(on: Boolean) =
        updateSettings { it.copy(skipBackToBackReminders = on) }

    /** 背景模糊程度（dp），0 = 不模糊。上限见 [MAX_BACKGROUND_BLUR_DP]。 */
    fun setBackgroundBlur(dp: Int) =
        updateSettings { it.copy(backgroundBlur = dp.coerceIn(0, MAX_BACKGROUND_BLUR_DP)) }

    /** 记住「快速生成作息时间」上次用的参数，下次打开直接带出来。 */
    fun setScheduleTemplate(template: ScheduleTemplate) =
        updateSettings { it.copy(scheduleTemplate = template) }

    /** 课表格子尺寸。传 0 = 自动（行高撑满一屏 / 列宽按屏幕平分）。 */
    fun setGridSize(rowHeightDp: Int, columnWidthDp: Int) = updateSettings {
        it.copy(
            gridRowHeight = rowHeightDp.coerceIn(0, MAX_GRID_CELL_DP),
            gridColumnWidth = columnWidthDp.coerceIn(0, MAX_GRID_CELL_DP),
        )
    }

    /** 课程色饱和度（HSL 百分点）。两端共用同一张配色表，见 CoursePalettes。 */
    fun setCourseSaturation(boost: Int) = updateSettings {
        it.copy(courseSaturation = boost.coerceIn(COURSE_SATURATION_MIN, COURSE_SATURATION_MAX))
    }

    /** 深浅色。Android 侧用可空布尔，这里是给 Swift 的枚举入口。 */
    fun setThemeMode(mode: ThemeMode) = updateSettings {
        it.copy(
            darkMode = when (mode) {
                ThemeMode.System -> null
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            },
        )
    }

    /**
     * 作息生成器的初始参数。
     *
     * 和安卓一致：**没生成过就从现有作息反推**（[ScheduleTemplate.guessFrom]），
     * 而不是直接给一套默认值——默认值里有晚课，而大多数人的作息里没有，
     * 一打开就看到「有晚课」是开着的会很奇怪。生成过一次之后就记着上次的参数。
     */
    fun initialScheduleTemplate(): ScheduleTemplate {
        val stored = current.settings.scheduleTemplate
        return if (stored == ScheduleTemplate()) {
            ScheduleTemplate.guessFrom(current.semester.periods)
        } else {
            stored
        }
    }

    companion object {
        const val MIN_TOTAL_WEEKS = 1
        const val MAX_TOTAL_WEEKS = 30

        /** 课表格子长宽的可调上限（dp）。0 表示自动，见 [setGridSize]。 */
        const val MAX_GRID_CELL_DP = 160

        /** 背景模糊的可调上限（dp）。和安卓的滑杆一致（0–40）。 */
        const val MAX_BACKGROUND_BLUR_DP = 40

        /** 提醒分钟数的可调上限。0 表示关闭。 */
        const val MAX_REMINDER_MINUTES = 60
    }
}

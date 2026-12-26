package com.dshaness.coursetable

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dshaness.coursetable.data.*
import com.dshaness.coursetable.parse.PdfParseResult
import com.dshaness.coursetable.ui.ImportUiState
import com.dshaness.coursetable.ui.courses.*
import com.dshaness.coursetable.ui.imports.ImportScreen
import com.dshaness.coursetable.ui.onboarding.OnboardingScreen
import com.dshaness.coursetable.ui.settings.*
import com.dshaness.coursetable.ui.theme.CourseTableTheme
import com.dshaness.coursetable.ui.timetable.TimetableScreen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The test host has no account, network responses, system file picker or real notifications. */
abstract class ScreenFixture {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    val course = Course(id = "sample", name = "数据结构", teacher = "教师甲", location = "示例楼 201",
        endPeriod = 2, note = "带教材", reminderMinutes = 15)
    val schedule = TimetableData(courses = listOf(course, course.copy(id = "b", weekday = 3, name = "算法设计")))

    fun render(dark: Boolean = false, content: @Composable () -> Unit) {
        ui.setContent {
            CourseTableTheme(darkTheme = dark, dynamicColor = false) {
                Surface(modifier = Modifier.fillMaxSize()) { content() }
            }
        }
    }

    fun has(label: String) = ui.onAllNodesWithText(label, substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().isNotEmpty()
    fun see(label: String) {
        ui.waitUntil(5000) { has(label) }
    }
    fun tap(label: String) {
        ui.onAllNodesWithText(label, useUnmergedTree = true).onFirst().performClick()
        ui.waitForIdle()
    }
    fun reveal(label: String) {
        if (!has(label)) ui.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(label))
        see(label)
    }
}

@RunWith(AndroidJUnit4::class)
class CampusUiTest : ScreenFixture() {
    @Test fun tutorialOffersAnAccountFreePath() {
        var finished = false
        render { OnboardingScreen({ fail("unexpected login") }, { finished = true }, {}) }
        see(OnboardingCopy.SKIP)
        tap(OnboardingCopy.NEXT)
        see(OnboardingPage.Campus.title)
        tap(OnboardingCopy.NEXT)
        see(OnboardingCopy.BROWSE)
        tap(OnboardingCopy.BROWSE)
        ui.runOnIdle { assertTrue(finished) }
    }

    @Test fun courseListOpensTheSelectedCourse() {
        var selected: Course? = null
        render(true) { CoursesScreen(schedule.courses, { selected = it }, {}) }
        see("2 条课程安排")
        tap(course.name)
        ui.runOnIdle { assertEquals(course, selected) }
    }

    @Test fun calendarRendersBothClassesAndAllowsWeekNavigation() {
        render { TimetableScreen(schedule, { _, _ -> }, { _, _ -> }) }
        see(course.name)
        see("算法设计")
        val week = (1..schedule.semester.totalWeeks).first { has("第 $it 周") }
        val forward = week < schedule.semester.totalWeeks
        ui.onNodeWithContentDescription(if (forward) "下一周" else "上一周").performClick()
        see("第 ${week + if (forward) 1 else -1} 周")
        see("示例楼")
    }

    @Test fun editPreservesIdentityAndChangesOnlyTheName() {
        var saved: Course? = null
        render { CourseEditSheet(course, schedule.semester, {}, { value, _ -> saved = value }, {}, 2,
            onCancelWeek = {}, onRestoreWeek = {}) }
        see("课程名")
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("实验课")
        ui.onNodeWithText("保存").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals("实验课", saved?.name)
            assertEquals(course.id, saved?.id)
            assertEquals(course.location, saved?.location)
        }
    }

    @Test fun timetableGenerationRequiresApply() {
        var applied: ScheduleTemplate? = null
        render(true) { ScheduleTemplateSheet(ScheduleTemplate(), 15, {}, { applied = it }) }
        see("第一节课开始")
        assertNull(applied)
        ui.onNodeWithText("生成并应用").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(12, applied?.totalPeriods) }
    }

    @Test fun textImportDoesNotRequestExternalStorage() {
        var pasted = ""
        render { ImportScreen(ImportUiState(), { fail("picker") }, { pasted = it }, {}, {}, {}, {}) }
        tap("粘贴文本")
        see("粘贴课表文字")
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("周一 数据结构")
        tap("解析")
        ui.runOnIdle { assertEquals("周一 数据结构", pasted) }
    }

    @Test fun previewSupportsAppendWithoutOverwriting() {
        var replace: Boolean? = null
        render { ImportScreen(ImportUiState(sourceName = "示例文件", result = PdfParseResult(schedule.courses)),
            {}, {}, { replace = it }, {}, {}, {}) }
        see("识别到 2 节课")
        see("覆盖导入")
        tap("追加")
        ui.runOnIdle { assertEquals(false, replace) }
    }

    @Test fun settingsCancelClearAndInspectPeriod() {
        var cleared = false
        render { SettingsScreen(schedule, {}, {}, {}, { cleared = true }, {}, {}, onCheckUpdates = {}) }
        reveal("第 1 节")
        tap("第 1 节")
        see("第 1 节时间")
        tap("取消")
        reveal("清空全部课程")
        tap("清空全部课程")
        see("不能撤销")
        tap("取消")
        ui.runOnIdle { assertFalse(cleared) }
    }

    @Test fun appearanceHasIndependentControls() {
        render(true) { SettingsScreen(schedule, {}, {}, {}, {}, {}, {}) }
        reveal("外观与个性化")
        tap("外观与个性化")
        see("课表背景")
        reveal("颜色饱和度")
    }
}

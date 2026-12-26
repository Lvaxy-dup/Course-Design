package com.dshaness.coursetable

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dshaness.coursetable.assistant.*
import com.dshaness.coursetable.charging.*
import com.dshaness.coursetable.data.*
import com.dshaness.coursetable.jw.*
import com.dshaness.coursetable.ranking.*
import com.dshaness.coursetable.ui.assistant.*
import com.dshaness.coursetable.ui.charging.ChargingScreen
import com.dshaness.coursetable.ui.profile.*
import com.dshaness.coursetable.ui.tools.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServiceUiTest : ScreenFixture() {
    private val person = JwProfile(name = "演示同学", college = "测试学院", className = "示例班",
        groups = listOf(JwGroup("基础信息", listOf(JwField("姓名", "演示同学")))))
    private val member = OrgMember(name = "成员甲", className = "示例班", courses = listOf(course))
    private val team = Organization(name = "课程小组", members = listOf(member))
    private val orgs = OrgData(listOf(team), "演示同学", "示例班")
    private val cache = JwCache(profile = person, updatedAtEpochMs = 1700000000000)
    private val ranking = RankingState(RankingReport("demo", listOf(
        RankingBatch(id = 1, name = "模拟学年", weightedRank = 4, gpaRank = 5, weightedScore = 88.0,
            gpa = 3.5, majorTotal = 90, classTotal = 30, className = "示例班")
    ), AcademicWarning("none")), updatedAt = 1700000000000)

    @Test fun cachedGradesAreBoundToOneTerm() {
        val term = JwAcademicTerm(2026, 1)
        val grades = JwTable("课程成绩", listOf("课程名称", "成绩", "学分", "绩点"), listOf(listOf("算法分析", "88", "4", "3.5")))
        val exams = JwTable("考试安排", listOf("课程名称", "考试时间", "考场"), listOf(listOf("离散数学", "2099-06-12 09:00-11:00", "示例楼")))
        val record = JwAcademicResult(term, listOf(grades), listOf(exams), gradesLoaded = true, examsLoaded = true)
        val populated = cache.copy(academicYears = listOf(2026), currentAcademicTerm = term, selectedAcademicTerm = term,
            academicResults = listOf(record))
        render { GradesScreen(populated, ranking, {}, JwBackgroundRunner.State(), {}, {}, { "" }, { null }) }
        see("我的学业")
        reveal("算法分析")
        see("88")
    }

    @Test fun rankingCanBeReviewedWithoutResubmittingCredentials() {
        var refreshes = 0
        render(true) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RankingPanel(ranking, false, { refreshes++ }, { fail("login") }, true)
            }
        }
        see("模拟学年")
        see("绩点专业排名")
        assertFalse(has("重新登录以更新数据"))
        ui.runOnIdle { assertEquals(0, refreshes) }
    }

    @Test fun createOrganizationRequiresAName() {
        var requested = ""
        render { OrgListBody(orgs, { name -> requested = name; null }, {}) }
        see(team.name)
        tap("创建组织")
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput(team.name)
        tap("创建")
        see("重名")
        ui.runOnIdle { assertEquals(team.name, requested) }
    }

    @Test fun groupAvailabilityAndCancelExit() {
        var removed = false
        render { OrgDetailBody(team, schedule, cache, orgs, {}, {}, {}, { removed = true }) }
        see("一周可用性")
        reveal("退出组织")
        tap("退出组织")
        see("退出并删除")
        tap("取消")
        ui.runOnIdle { assertFalse(removed) }
    }

    @Test fun sharingUsesTheLocalAlias() {
        var identity: Pair<String, String>? = null
        render { OrgQrBody(orgs, schedule, cache) { n, c -> identity = n to c } }
        see(person.name)
        tap("记住姓名和班级")
        ui.runOnIdle { assertEquals(person.name to person.className, identity) }
    }

    @Test fun chargingSeparatesIdleAndUnknownPorts() {
        val device = ChargingDevice("001", "02", 3)
        val site = ChargingLocation("site", "教学楼东", "测试区", listOf(device))
        val status = ChargingDeviceStatus(device, listOf(ChargingPort(0, ChargingPortState.Idle),
            ChargingPort(1, ChargingPortState.Charging), ChargingPort(2, ChargingPortState.Unknown)), 1700000000000)
        val state = ChargingRepository.State(ChargingSnapshot(listOf(ChargingLocationStatus(site, listOf(status))), 1700000000000))
        var refresh = false
        render { ChargingScreen(state, false, { refresh = it }) }
        see(site.name)
        tap(site.name)
        see("未知")
        ui.onNodeWithContentDescription("刷新充电桩状态").performClick()
        ui.runOnIdle { assertTrue(refresh) }
    }

    @Test fun courseChoiceRequiresLoginBeforeShowingSubmitActions() {
        render { SelectionScreen(false, {}, {}) }
        see("读取选课安排")
        see("先登录教务")
        see("教务登录")
        assertFalse(has("单独提交"))
        assertFalse(has("确认选课"))
    }

    @Test fun weeklyPreviewKeepsUnplacedCourses() {
        val slot = JwSelectionSlot(1, 2, 4, listOf(1, 2), "1-2周")
        render { Column(Modifier.verticalScroll(rememberScrollState())) {
            WeekPreview(listOf(JwSelectionBlock("算法", slot, false, false),
                JwSelectionBlock("编译", slot.copy(weekday = 2), true, true)), listOf("毕业设计"))
            ChosenCard(JwSelectionChosen("sample", "option", "算法设计", "教师甲", "周一", "实验楼", "3"))
        } }
        see("毕业设计")
        see("算法设计")
    }

    @Test fun evaluationDoesNotSubmitOnEntry() {
        render { EvaluationScreen(false, {}) }
        see("读取评教课程")
        assertFalse(has("提交成功"))
    }

    @Test fun classroomQueryWaitsForAnExplicitActionWhenInactive() {
        render { RoomScreen(false, {}) }
        see("空闲教室")
        see("读取空闲教室")
    }

    @Test fun toolsOfferOfflineAndAcademicActions() {
        render { ToolsScreen(ChargingRepository.State(ChargingSnapshot(emptyList())), true, {}) }
        see("小工具")
        see("选课助手")
        tap("教学评价")
        see("读取评教课程")
    }

    @Test fun noAudioIsRecordedByAnInactiveMeter() {
        render { SnoreMeterScreen(false, onBack = {}) }
        see("需要麦克风权限")
        assertFalse(has("正在录音"))
    }

    @Test fun confirmationDoesNotWriteBeforeApproval() {
        var accepted = 0
        var cancelled = 0
        val action = AssistantConfirmationUi("mock", "提醒变更", course.name, "提前 10 分钟", "仅本机")
        render { AssistantConfirmationCard(action, { accepted++ }, { cancelled++ }) }
        see("提前 10 分钟")
        tap("取消")
        ui.runOnIdle { assertEquals(0, accepted); assertEquals(1, cancelled) }
    }

    @Test fun permissionSheetDistinguishesExpiredSessions() {
        var result = AssistantPermissions()
        render { AssistantPermissionSheet(result, false, true, true, {}, {}, { result = it(result) }) }
        see("会话已过期")
        tap("个人课表与时间")
        ui.runOnIdle { assertFalse(result.timetableEnabled); assertTrue(result.academicEnabled) }
    }

    @Test fun assistantRendersSuccessfulShortcutsOnly() {
        var chosen: AssistantShortcut? = null
        val msg = ChatMessage("mock", "assistant", "**建议**\n\n- 周一看课表\n- 周二复习\n\n> 注意时间",
            citations = listOf(ChatCitation("c1", "示例资料", "摘录")),
            steps = listOf(ChatStep("tool_end", "a", "课表", ok = true, name = "get_my_courses"),
                ChatStep("tool_end", "b", "考试", ok = false, name = "get_exams")))
        render { Column(Modifier.verticalScroll(rememberScrollState())) {
            UserMessage(ChatMessage("u", "user", "明天有课吗"))
            AssistantMessage(msg, false, "", true, false, null, {}, {}, {}, { chosen = it })
        } }
        see("建议")
        assertFalse(has("查看成绩页"))
        tap("查看课表")
        ui.runOnIdle { assertEquals(AssistantShortcut.Timetable, chosen) }
    }
}

package com.dshaness.coursetable

import android.Manifest
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 悬浮底栏连续拖动的设备回归：移动时预览跟手，选中/业务激活在松手落定后更新。
 * 主分支原来的瞬时切页断言已按当前导航方案调整，保留跨两格、未抬手、最后落定的覆盖。
 */
@RunWith(AndroidJUnit4::class)
class TabDragInstrumentedTest {

    @get:Rule(order = 0)
    val notifications: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun dragSettlesOnDestinationAfterFingerUp() {
        compose.waitForIdle()
        // 干净安装会先出新手引导：跳过它，回到课表
        if (compose.onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("跳过").performClick()
            compose.waitForIdle()
        }
        val timetable = compose.onNodeWithText("课表").fetchSemanticsNode().boundsInRoot
        val assistant = compose.onNodeWithText("助手").fetchSemanticsNode().boundsInRoot
        val grades = compose.onNodeWithText("成绩").fetchSemanticsNode().boundsInRoot

        compose.onRoot().performTouchInput {
            down(timetable.center)
            moveTo(Offset(timetable.center.x + 12f, timetable.center.y))
            // 滑到「助手」：还没有 up
            moveTo(assistant.center, delayMillis = 350)
        }
        compose.waitForIdle()
        compose.onNodeWithText("课表").assertIsSelected()
        assertPreview(0, 1f, assistant.center.x)

        // 手指继续按着，再滑到「成绩」
        compose.onRoot().performTouchInput {
            moveTo(grades.center, delayMillis = 350)
        }
        compose.waitForIdle()
        compose.onNodeWithText("课表").assertIsSelected()
        assertPreview(0, 2f, grades.center.x)

        // 最后才抬手
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        // 页面上也有「成绩」标题，这里只选可点击的底栏标签节点。
        compose.onNode(hasText("成绩") and hasClickAction()).assertIsSelected()
        compose.onNodeWithText("课程考试").assertExists()
    }
    private fun assertPreview(page: Int, position: Float, pillX: Float) {
        val width = compose.onRoot().fetchSemanticsNode().size.width.toFloat()
        val actualX = compose.onNodeWithTag("primary-page-$page", useUnmergedTree = true)
            .fetchSemanticsNode().positionInRoot.x
        assertEquals("page must move before finger up", (page - position) * width, actualX, 5f)
        val pill = compose.onNodeWithTag("primary-tab-pill", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals("pill must follow the same progress", pillX, pill.boundsInRoot.center.x, 5f)
        val highlight = compose.onNodeWithTag("primary-highlight", useUnmergedTree = true).fetchSemanticsNode()
        val first = compose.onNode(hasText("课表") and hasClickAction()).fetchSemanticsNode().boundsInRoot.center.x
        val next = compose.onNode(hasText("助手") and hasClickAction()).fetchSemanticsNode().boundsInRoot.center.x
        val expectedHighlight = first + kotlin.math.round(position) * (next - first)
        assertEquals("highlight follows the nearest page", expectedHighlight, highlight.boundsInRoot.center.x, 5f)
    }

    @Test
    fun pageDragMovesPillAndHighlightBeforeReleaseAndCanReverse() {
        compose.waitForIdle()
        if (compose.onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("跳过").performClick()
        }
        compose.onNode(hasText("成绩") and hasClickAction()).performClick()
        compose.waitForIdle()
        val width = compose.onRoot().fetchSemanticsNode().size.width.toFloat()
        val grades = compose.onNode(hasText("成绩") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val tools = compose.onNode(hasText("小工具") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val slot = tools.center.x - grades.center.x
        // 先超过手势阈值，再基于真实页面位移核对胶囊，避免把 touch slop 当成页面位移。
        compose.onRoot().performTouchInput {
            down(Offset(width * 0.85f, 350f))
            moveTo(Offset(width * 0.2f, 350f), delayMillis = 350)
        }
        compose.waitForIdle()
        val x = compose.onNodeWithTag("primary-page-2", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        assertTrue("content drag must move page", x < -width * 0.5f)
        val progress = 2f - x / width
        assertPreview(2, progress, grades.center.x + (progress - 2f) * slot)
        // 不松手反向拖回，色块和强调色也必须回到成绩。
        compose.onRoot().performTouchInput {
            moveTo(Offset(width * 0.7f, 350f), delayMillis = 350)
        }
        compose.waitForIdle()
        val reverseX = compose.onNodeWithTag("primary-page-2", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        val reverseProgress = 2f - reverseX / width
        assertTrue(reverseProgress < 2.5f)
        assertPreview(2, reverseProgress, grades.center.x + (reverseProgress - 2f) * slot)
        compose.onRoot().performTouchInput { cancel() }
        compose.waitForIdle()
        assertPreview(2, 2f, grades.center.x)
    }

    @Test
    fun tapAnimationAndInterruptedTapSharePresentedProgress() {
        compose.waitForIdle()
        if (compose.onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("跳过").performClick()
        }
        compose.onNode(hasText("成绩") and hasClickAction()).performClick()
        compose.waitForIdle()
        val width = compose.onRoot().fetchSemanticsNode().size.width.toFloat()
        val gradesX = compose.onNode(hasText("成绩") and hasClickAction()).fetchSemanticsNode().boundsInRoot.center.x
        val toolsX = compose.onNode(hasText("小工具") and hasClickAction()).fetchSemanticsNode().boundsInRoot.center.x
        val slot = toolsX - gradesX
        compose.mainClock.autoAdvance = false
        try {
            compose.onNode(hasText("我的") and hasClickAction()).performClick()
            compose.mainClock.advanceTimeBy(96)
            compose.waitForIdle()
            var x = compose.onNodeWithTag("primary-page-2", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
            var progress = 2f - x / width
            assertTrue(progress > 2f && progress < 4f)
            assertPreview(2, progress, gradesX + (progress - 2f) * slot)
            compose.onNode(hasText("助手") and hasClickAction()).performClick()
            compose.mainClock.advanceTimeBy(64)
            compose.waitForIdle()
            x = compose.onNodeWithTag("primary-page-2", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
            progress = 2f - x / width
            assertPreview(2, progress, gradesX + (progress - 2f) * slot)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.onNode(hasText("助手") and hasClickAction()).assertIsSelected()
    }

}

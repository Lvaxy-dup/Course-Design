package com.dshaness.coursetable

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dshaness.coursetable.demo.ChatActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses only the in-process synthetic account. Checks what the user sees and can actually do. */
@RunWith(AndroidJUnit4::class)
class ChatFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ChatActivity>()

    private fun button(label: String) = ui.onNodeWithContentDescription(label).performClick()
    private fun tap(label: String) = ui.onAllNodesWithText(label).onLast().performClick()
    private fun visible(label: String) {
        ui.waitUntil(6000) { ui.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun ask(text: String) {
        ui.onNodeWithTag("chat-input").performTextReplacement(text)
        button("发送")
        ui.waitForIdle()
    }

    @Test fun multipleServicesReturnAndHistoryCanBeReset() {
        visible("离线演示")
        val query = "查校园卡余额、宿舍电量和明天的课表"
        tap(query)
        visible("3 项结果")
        button("新对话")
        button("历史对话")
        tap(query)
        visible("3 项结果")
        button("演示设置")
        tap("重置演示数据")
        tap("确认重置")
        visible("你好，我是徐小海")
        ui.onNodeWithText("3 项结果", substring = true).assertDoesNotExist()
    }

    @Test fun editNeedsApprovalAndCancelKeepsPreviousValue() {
        ask("软件工程提前10分钟提醒")
        visible("确认修改")
        tap("取消")
        visible("保留原设置")
        ask("软件工程提前15分钟提醒")
        tap("确认修改")
        visible("已更新模拟提醒")
        tap("查看提醒")
        visible("提前 15 分钟")
        ui.onNode(hasText("确认修改") and hasClickAction()).assertDoesNotExist()
    }

    @Test fun wrongAnswerCanBeReviewedAndCleared() {
        visible("随堂练习")
        tap("随堂练习")
        visible("先进先出")
        ask("A")
        visible("已加入错题本")
        tap("我的错题")
        visible("错题重练")
        ask("B")
        visible("答对了")
        ask("我的错题")
        visible("目前没有错题")
    }

    @Test fun navigationRequiresAnExplicitTap() {
        tap("更多提问")
        tap("打开校园工具")
        visible("进入校园工具")
        ui.onNodeWithText("小工具").assertDoesNotExist()
        button("新对话")
        ui.onNodeWithText("进入校园工具").assertDoesNotExist()
    }
}

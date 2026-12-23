package com.dshaness.coursetable.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 采集「冷启动 → 课表左右翻周 → 切四个主页面」用到的代码，生成 app 的 Baseline Profile。
 *
 * 用户反馈：首次打开 App 后第一次翻周明显卡顿，之后正常。实测（HANDOFF 第 74 节）是课表 / Pager /
 * 拖动手势这些代码第一次跑时还在解释执行 + JIT；全量 AOT 后首次翻周和之后一样。
 * 这里只走真实用户最先做的几件事，不登录教务、不给助手发消息。
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun timetableSwipeAndTabs() = rule.collect(
        packageName = "com.dshaness.coursetable",
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()

        // 干净安装先出新手引导：点「跳过」；之后 Android 13+ 会弹通知权限，有就点「不允许」，不影响后续流程
        device.wait(Until.findObject(By.text("跳过")), 3_000)?.click()
        device.wait(Until.findObject(By.res("com.android.permissioncontroller", "permission_deny_button")), 2_000)
            ?.click()
        device.wait(Until.hasObject(By.textStartsWith("第 ")), 15_000)

        val w = device.displayWidth
        val y = device.displayHeight * 55 / 100

        // 生成时装的是干净的包，课表是空的：先点空格新建两门课，课程方块 / 配色 / 编辑弹层也进 profile
        for ((x, name) in listOf(w * 30 / 100 to "高等数学", w * 60 / 100 to "数据结构")) {
            device.click(x, device.displayHeight * 35 / 100)
            val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 3_000) ?: break
            field.text = name
            device.findObject(By.text("保存"))?.click()
            device.wait(Until.gone(By.text("保存")), 3_000)
            device.waitForIdle()
        }
        // 翻周：先往后翻三周再翻回来（左滑 = 下一周）
        repeat(3) {
            device.swipe(w * 85 / 100, y, w * 15 / 100, y, 20)
            device.waitForIdle()
        }
        repeat(3) {
            device.swipe(w * 15 / 100, y, w * 85 / 100, y, 20)
            device.waitForIdle()
        }

        // 底栏切到其余三个主页面再回课表（启动时它们也会一起组合）
        for (tab in listOf("助手", "成绩", "我的", "课表")) {
            device.findObject(By.text(tab))?.click()
            device.waitForIdle()
        }
        device.wait(Until.hasObject(By.textStartsWith("第 ")), 5_000)
        device.swipe(w * 85 / 100, y, w * 15 / 100, y, 20)
        device.waitForIdle()
    }
}

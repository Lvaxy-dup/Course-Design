package com.dshaness.coursetable.data

import com.dshaness.coursetable.ui.theme.IconTone
import com.dshaness.coursetable.ui.theme.ProfileIconGeometry

/**
 * 首次打开的新手引导，三页的文案、图标和顺序两端共用一份（2026-11-01，见 HANDOFF 第 107 节）。
 *
 * 顺序：欢迎 → 校园小事 → 登录一次。最后一页直接给「登录教务」按钮，讲完就能动手；
 * 只说用户能办成什么事，不讲技术。枚举名都是单个单词：导出到 Swift 会整段转小写。
 */
enum class OnboardingPage(val kicker: String, val title: String, val body: String) {
    Welcome("WELCOME · 初次见面", "你好，\n我是徐小助", "课表、成绩、考试，还有校园里的小事，交给我就好。"),
    Campus("CAMPUS · 校园小事", "这些小事，\n也帮你想到了", "每一样都写了在哪儿找。"),
    Login("ONE LOGIN · 登录一次", "登录一次，\n剩下的交给我", "用教务系统的学号和密码登录，这些会自动准备好："),
}

/**
 * 「校园小事」一页的四格，顺序即显示顺序。[place] 写入口在哪——好友课表不在底栏，最容易找不到。
 * 副标题按词组手动断行（每行不超过 9 个字，360dp 宽的手机也放得下），免得自动折行把「什么」拆开。
 */
enum class OnboardingFeature(val title: String, val subtitle: String, val place: String) {
    Charging("校园充电", "哪个桩有空插口，\n出门前先看一眼", "底栏「小工具」"),
    Friends("好友课表", "扫码互加好友，\n看看对方哪节有空", "课表页周次旁的「我」"),
    Assistant("手册问答", "转专业、评奖评优，\n问一句就知道", "底栏「助手」"),
    Snore("呼噜分贝仪", "舍友打呼有多响，\n测一测就知道", "底栏「小工具」");

    val iconPath: String
        get() = when (this) {
            Charging -> ProfileIconGeometry.CHARGE
            Friends -> ProfileIconGeometry.GROUP
            Assistant -> ProfileIconGeometry.CHAT
            Snore -> ProfileIconGeometry.MIC
        }

    val tone: IconTone
        get() = when (this) {
            Charging -> IconTone.Ochre
            Friends -> IconTone.Sage
            Assistant -> IconTone.Slate
            Snore -> IconTone.Clay
        }
}

/** 「登录一次」一页列出的：登录之后自动有的东西。 */
enum class OnboardingPerk(val title: String, val subtitle: String) {
    Timetable("课表", "自动导入，之后打开 App 会自己更新"),
    Grades("成绩与排名", "各科成绩和绩点，还有专业、班级排名"),
    Exams("考试安排", "时间地点一目了然，还有倒计时"),
    Alerts("新成绩提醒", "每天早上查一次，出了新成绩就告诉你"),

    /** 没有成绩页的一端用（2026-11-07 起两端都有成绩页，暂无调用方）。 */
    Records("成绩与考试", "在「我的 → 学业」里随时查看");

    val iconPath: String
        get() = when (this) {
            Timetable -> ProfileIconGeometry.TIMETABLE
            Grades -> ProfileIconGeometry.GRADES
            Exams -> ProfileIconGeometry.EXAM
            Alerts -> ProfileIconGeometry.BELL
            Records -> ProfileIconGeometry.ACADEMIC
        }

    val tone: IconTone
        get() = when (this) {
            Timetable -> IconTone.Clay
            Grades, Records -> IconTone.Sage
            Exams -> IconTone.Slate
            Alerts -> IconTone.Ochre
        }
}

/**
 * 只说这一端已经做了的：有成绩页和每天早上的成绩检查（安卓 HANDOFF 第 97 节，iOS 第 119 节）才传 true；
 * 否则只列课表和「我的」里的成绩 / 考试。
 */
fun onboardingPerks(gradesTab: Boolean): List<OnboardingPerk> =
    if (gradesTab) {
        listOf(OnboardingPerk.Timetable, OnboardingPerk.Grades, OnboardingPerk.Exams, OnboardingPerk.Alerts)
    } else {
        listOf(OnboardingPerk.Timetable, OnboardingPerk.Records)
    }

/**
 * 第 3 页的密码说明。登录后还会把账号密码交给 ranking.example.invalid 查排名的一端（HANDOFF 第 66、119 节）才传 true——
 * 说明必须和实际做的一致。
 */
fun onboardingPrivacy(ranking: Boolean): String =
    "勾选「记住账号密码」才能自动同步。密码加密存在本机，只用于登录教务" + if (ranking) "和查询排名。" else "。"

/** 引导里的按钮和小字。 */
object OnboardingCopy {
    const val SKIP = "跳过"
    const val NEXT = "下一步"
    const val LOGIN = "登录教务，一键导入"
    const val BROWSE = "先随便看看"
    const val PULL_TIP = "小技巧：在课表页往下拉，能找到「课程」和「导入」。"
    const val REPLAY = "再看一遍新手引导"
}

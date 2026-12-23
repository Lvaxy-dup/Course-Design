package com.dshaness.coursetable.ui.profile

import com.dshaness.coursetable.data.JwNativeTarget
import com.dshaness.coursetable.data.JwNavItem

/**
 * 「我的」页的内部路由栈。
 *
 * 一级是 [ProfileRoute.Home]；点进去的二级（条目列表 / 原生详情）和**设置**都是这条栈里
 * 的一页——设置不再是顶层 Tab（原来安卓 Tab.Settings、iOS 顶层 switch 的分支），
 * 所以系统返回 / 页内返回箭头都回到「我的」，底部标签栏也始终高亮「我的」。
 *
 * 路由与栈都是纯逻辑（不含 Compose），好在 JVM 单测里直接验
 * 「点设置 → 返回 → 回到我的」这类导航断言。
 */
internal sealed interface ProfileRoute {
    val title: String

    data object Home : ProfileRoute {
        override val title: String get() = "我的"
    }

    data class Items(override val title: String, val items: List<JwNavItem>) : ProfileRoute

    data class Native(
        override val title: String,
        val target: JwNativeTarget,
    ) : ProfileRoute

    /** 设置页：从名片右上角齿轮推入，是「我的」的二级页。 */
    data object Settings : ProfileRoute {
        override val title: String get() = "设置"
    }
    data object Management : ProfileRoute {
        override val title: String get() = "消息中心"
    }

    /** 「我的组织」列表（「我的」的二级页）。 */
    data object OrgList : ProfileRoute {
        override val title: String get() = "我的组织"
    }

    /** 某个组织的详情：成员 + 一周可用性表 + 二维码/扫码入口。 */
    data class OrgDetail(val orgId: String, override val title: String) : ProfileRoute

    /** 为「我」生成二维码（「我的」页和组织详情两个入口都进这一页）。 */
    data object OrgQr : ProfileRoute {
        override val title: String get() = "我的课表二维码"
    }

    /** 扫码导入成员（从组织详情进入）。 */
    data class OrgScan(val orgId: String) : ProfileRoute {
        override val title: String get() = "导入成员"
    }
}

/**
 * 不可变路由栈。push / pop 都返回新状态，Compose 里用 mutableStateOf 持有即可，
 * AnimatedContent 也能直接比较前后两个栈来判断方向。
 */
internal data class ProfileNavState(
    val stack: List<ProfileRoute> = listOf(ProfileRoute.Home),
) {
    val current: ProfileRoute get() = stack.last()

    /** 栈里还有上一级（含设置）时为真；回到一级后为假，不再抢系统返回。 */
    val canGoBack: Boolean get() = stack.size > 1

    fun push(route: ProfileRoute): ProfileNavState = copy(stack = stack + route)

    /** 一级不再往后退。 */
    fun pop(): ProfileNavState = if (canGoBack) copy(stack = stack.dropLast(1)) else this
}

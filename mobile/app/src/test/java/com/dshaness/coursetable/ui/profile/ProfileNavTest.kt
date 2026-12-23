package com.dshaness.coursetable.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「我的」页路由栈：**设置是「我的」的二级页**——从齿轮进去，返回要落到「我的」，
 * 而不是退出 App，也不是回到别的顶层 Tab。
 */
class ProfileNavTest {

    @Test
    fun startsAtHome() {
        val nav = ProfileNavState()
        assertEquals(ProfileRoute.Home, nav.current)
        assertFalse("一级不该有可返回的上一页", nav.canGoBack)
    }

    @Test
    fun settingsIsPushedOnTopOfProfileAndBackLandsOnProfile() {
        val nav = ProfileNavState().push(ProfileRoute.Settings)
        assertEquals("设置应该是「我的」栈顶的一页", ProfileRoute.Settings, nav.current)
        assertTrue("设置页必须能返回", nav.canGoBack)

        val back = nav.pop()
        assertEquals("从设置返回应该落到「我的」", ProfileRoute.Home, back.current)
        assertFalse(back.canGoBack)
    }

    @Test
    fun cannotPopPastProfileHome() {
        val nav = ProfileNavState().pop()
        assertEquals(ProfileRoute.Home, nav.current)
    }

    @Test
    fun orgPagesLiveInTheSameProfileStack() {
        val list = ProfileNavState().push(ProfileRoute.OrgList)
        assertEquals(ProfileRoute.OrgList, list.current)
        assertEquals("我的组织", list.current.title)

        val detail = list.push(ProfileRoute.OrgDetail("org-1", "算法小组"))
        assertEquals("算法小组", detail.current.title)
        assertEquals(ProfileRoute.OrgList, detail.pop().current)

        val qr = detail.push(ProfileRoute.OrgQr)
        assertEquals("我的课表二维码", qr.current.title)
        val scan = detail.push(ProfileRoute.OrgScan("org-1"))
        assertEquals("导入成员", scan.current.title)
        // 从二维码/扫码返回都落回组织详情，而不是直接回「我的」
        assertEquals(detail.current, qr.pop().current)
        assertEquals(detail.current, scan.pop().current)
    }

    @Test
    fun otherSecondLevelPagesStillRoundTrip() {
        val items = ProfileRoute.Items("个人信息", emptyList())
        val pushed = ProfileNavState().push(items)
        assertEquals(items, pushed.current)
        assertEquals(ProfileRoute.Home, pushed.pop().current)
    }
}

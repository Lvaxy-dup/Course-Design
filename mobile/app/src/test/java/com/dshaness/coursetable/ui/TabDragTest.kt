package com.dshaness.coursetable.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 底栏拖动「滑到哪切到哪」的判定区计算。
 *
 * 悬浮胶囊使用 PrimaryTabGeometry 的连续位置；跨过判定区就更新高亮和预览位置，
 * 业务激活与选中语义在松手落定后更新。保留主分支的边界回归，迁移至新几何接口。
 */
class TabDragTest {

    private val bar = 400f
    private val count = 4

    private fun tabIndexForPill(x: Float, width: Float, count: Int): Int =
        PrimaryTabGeometry.nearest(PrimaryTabGeometry.positionAt(x, width, count), count)

    @Test
    fun `进入每一格立即返回对应下标`() {
        assertEquals(0, tabIndexForPill(10f, bar, count))
        assertEquals(1, tabIndexForPill(120f, bar, count))
        assertEquals(2, tabIndexForPill(230f, bar, count))
        assertEquals(3, tabIndexForPill(390f, bar, count))
    }

    @Test
    fun `恰好压在分界线上算后一格`() {
        assertEquals(1, tabIndexForPill(100f, bar, count))
        assertEquals(2, tabIndexForPill(200f, bar, count))
        assertEquals(3, tabIndexForPill(300f, bar, count))
    }

    @Test
    fun `滑回上一格会立刻算回旧下标`() {
        assertEquals(3, tabIndexForPill(395f, bar, count))
        assertEquals(2, tabIndexForPill(299f, bar, count))
        assertEquals(1, tabIndexForPill(199f, bar, count))
        assertEquals(0, tabIndexForPill(99f, bar, count))
    }

    @Test
    fun `底栏五个主标签按枚举顺序且每格都能落到`() {
        val tabs = Tab.entries.filter { it.primary }
        assertEquals(listOf(Tab.Timetable, Tab.Assistant, Tab.Grades, Tab.Tools, Tab.Profile), tabs)
        // 400px 宽五等分：每格 80px，格内任一点都落在自己那格
        assertEquals(listOf(0, 1, 2, 3, 4), listOf(10f, 120f, 200f, 300f, 390f).map { tabIndexForPill(it, bar, tabs.size) })
        assertEquals(3, tabIndexForPill(319f, bar, tabs.size))
        assertEquals(4, tabIndexForPill(320f, bar, tabs.size))
    }

    @Test
    fun `越界和零宽都夹到合法范围`() {
        assertEquals(0, tabIndexForPill(-50f, bar, count))
        assertEquals(3, tabIndexForPill(9999f, bar, count))
        assertEquals(0, tabIndexForPill(50f, 0f, count))
        assertEquals(0, tabIndexForPill(50f, bar, 0))
    }
}

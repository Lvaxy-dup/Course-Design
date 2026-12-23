package com.dshaness.coursetable.ui.timetable

import kotlin.math.floor

/** 触摸坐标映射到实际节次；列宽/行高均取自网格自身，支持手动横向滚动及 RTL。 */
internal object TimetableCellHitTest {
    data class Cell(val weekday: Int, val period: Int)

    fun cellAt(x: Float, y: Float, width: Float, height: Float, days: Int, periods: List<Int>, rtl: Boolean): Cell? {
        if (!x.isFinite() || !y.isFinite() || !width.isFinite() || !height.isFinite() ||
            width <= 0f || height <= 0f || days <= 0 || periods.isEmpty() ||
            x < 0f || y < 0f || x >= width || y >= height) return null
        val physicalDay = floor(x / width * days).toInt().coerceIn(0, days - 1)
        val row = floor(y / height * periods.size).toInt().coerceIn(0, periods.lastIndex)
        return Cell(if (rtl) days - physicalDay else physicalDay + 1, periods[row])
    }
}

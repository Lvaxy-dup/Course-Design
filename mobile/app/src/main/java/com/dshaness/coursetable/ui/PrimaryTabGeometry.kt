package com.dshaness.coursetable.ui

import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** 共享页面/底栏的连续逻辑位置：整数表示落定的标签，触摸坐标按各格中心映射。 */
internal object PrimaryTabGeometry {
    fun positionAt(x: Float, width: Float, count: Int, rtl: Boolean = false): Float {
        if (width <= 0f || !width.isFinite() || !x.isFinite() || count <= 1) return 0f
        val physical = x / width * count - 0.5f
        return (if (rtl) count - 1 - physical else physical).coerceIn(0f, count - 1f)
    }

    fun centerAt(position: Float, width: Float, count: Int, rtl: Boolean = false): Float {
        if (count < 1 || width <= 0f) return 0f
        val clamped = position.coerceIn(0f, count - 1f)
        return ((if (rtl) count - 1 - clamped else clamped) + 0.5f) * width / count
    }

    fun nearest(position: Float, count: Int): Int =
        if (count <= 1 || !position.isFinite()) 0 else position.roundToInt().coerceIn(0, count - 1)

    /** 快速短划按方向翻页；返回目标而不改当前位移，松手后仍从手指位置平滑吸附。 */
    fun swipeTarget(position: Float, velocityPagesPerSecond: Float, count: Int): Int {
        if (count <= 1 || !position.isFinite()) return 0
        if (!velocityPagesPerSecond.isFinite() || abs(velocityPagesPerSecond) <= 0.6f) return nearest(position, count)
        val target = if (velocityPagesPerSecond > 0) ceil(position + 0.02f) else floor(position - 0.02f)
        return target.toInt().coerceIn(0, count - 1)
    }
}

package com.dshaness.coursetable.ui

import android.os.SystemClock
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 菜单完全展开时的高度：两行按钮 + 间距 + 底部留白。数值在 :core 里，和 iOS 共用一份。 */
internal val MENU_HEIGHT: Dp = MENU_HEIGHT_DP.dp

/**
 * 满开高度按**行数**算。
 *
 * :core 里的 [MENU_HEIGHT_DP]（148dp）对应两行：2×56 按钮 + 10 行距 + 26 上下留白。
 * 行数随页面数量变化，所以这个换算放在平台侧，别去改共用常量。
 */
internal fun menuHeightForRows(rows: Int): Dp =
    (rows * 56f + (rows - 1) * 10f + 26f).dp

/**
 * 「下拉划出顶部菜单」，跟手的那种——Android 侧的适配层。
 *
 * 手感（弹簧积分、速度跟踪、橡皮筋、松手吸附）全在 :core 的 [MenuPullPhysics] 里，
 * 和 iOS 跑的是同一份代码；这里只负责把它接到 Compose 上：
 *
 * 1. [nestedScrollConnection]：挂在整块内容的外层。里层列表会先把自己能滚的位移吃干净，
 *    剩下的才通过 `onPostScroll` 落到这里——课表没到顶时下拉只是把课表滚回去，
 *    滚到顶之后再用力的那部分才拉着菜单往下走。这样「必须已经在顶部」是天然的，
 *    不用自己去读滚动位置，也不会和翻周、列表滚动抢手势。
 * 2. [dragModifier]：给不滚动的区域用（课表上方的周次栏 / 星期栏、顶栏问候语那一行）。
 *    那些地方没有 scrollable 替我们分发，得自己识别竖直拖拽。
 *
 * 显示位移 [pullPx] 每帧从物理层拷进 Compose 状态——拖拽时才有一帧几次赋值，
 * 不重建动画对象、不切协程。**不要**退回「每个位移事件起一次动画」：
 * 那会让事件密集时永远轮不到渲染（实测显示值 140-160ms 才更新一次）。
 */
internal class MenuPull(
    val fullHeightPx: Float,
    private val scope: CoroutineScope,
    /** 系统「减少动态效果」：程序性开合直接跳过去，不播弹簧动画。 */
    private val reduceMotion: Boolean = false,
    nowMillis: () -> Long = { SystemClock.uptimeMillis() },
) {
    private val physics = MenuPullPhysics(fullHeightPx = fullHeightPx, nowMillis = nowMillis)

    /** 真正显示出来的位移（来自物理层的弹簧积分），界面拿它当高度 */
    private val offset = mutableFloatStateOf(0f)

    private var openState by mutableStateOf(false)

    /** 帧积分循环是否在跑 */
    private var loopRunning = false

    /** 逻辑上的开合状态，也就是松手后吸附的目标。文案、箭头看它。 */
    val isOpen: Boolean get() = openState

    /** 当前拉出多少像素（0..[fullHeightPx]）。界面拿它当高度。 */
    val pullPx: Float get() = offset.floatValue

    /** 手指拉出的进度，0f..1f。判断「拖过没过一半」用它。 */
    val progress: Float get() = physics.progress

    private fun dragBy(deltaY: Float) {
        physics.dragBy(deltaY)
        openState = physics.isOpen
        ensureLoop()
    }

    /** @param velocity 松手时的竖直速度（px/s，正数是往下）。传 null 就用自己跟踪的那个。 */
    private fun settle(velocity: Float?) {
        if (reduceMotion) {
            // 减少动态效果：按「拖过没过一半」直接吸附到位，不播弹簧
            physics.snapTo(shouldOpenAfterDrag(physics.progress, 0f))
            offset.floatValue = physics.offsetPx
            openState = physics.isOpen
            return
        }
        physics.settle(velocity)
        openState = physics.isOpen
        ensureLoop()
    }

    /** 展开 / 收起。点提示条、切 tab、松手吸附都走这里。 */
    fun animateTo(open: Boolean) {
        if (reduceMotion) {
            physics.snapTo(open)
            offset.floatValue = physics.offsetPx
            openState = open
            return
        }
        physics.animateTo(open)
        openState = open
        ensureLoop()
    }

    /**
     * 唯一的帧循环：每帧积分一次弹簧；到静止就退出，所以不拖的时候没有任何帧回调。
     */
    private fun ensureLoop() {
        if (loopRunning) return
        loopRunning = true
        scope.launch {
            var lastNanos = 0L
            while (true) {
                val nowNanos = withFrameNanos { it }
                if (lastNanos == 0L) {
                    lastNanos = nowNanos
                    continue
                }
                val dt = (nowNanos - lastNanos) / 1_000_000_000.0
                lastNanos = nowNanos
                val settled = physics.integrate(dt)
                offset.floatValue = physics.offsetPx
                openState = physics.isOpen
                if (settled) {
                    loopRunning = false
                    return@launch
                }
            }
        }
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            // 往上拖：先把菜单收回去，收完了剩下的才轮到课表自己滚
            if (available.y >= 0f || physics.rawPx <= 0f) return Offset.Zero
            dragBy(available.y)
            return Offset(0f, available.y)
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            // 往下拖、而里层已经滚不动了（课表在顶部）：这段位移全归菜单
            if (available.y <= 0f) return Offset.Zero
            dragBy(available.y)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            // 这个回调是「手指离开」的信号；但系统给的 available.y 恒为 0（列表没得甩），
            // 所以松手该开该合，用自己的跟踪速度判断。
            if (physics.rawPx <= 0f) return Velocity.Zero
            settle(velocity = null)
            // 这次手势算菜单的，别让课表跟着再滑一下
            return Velocity(0f, available.y)
        }
    }

    /**
     * 不滚动区域的拖拽：整个手势期间把位移直接喂给物理层。
     * `draggable` 要等超过 touch slop 才接手，所以叠在按钮、可点击文字上不会把点击吃掉。
     */
    val dragModifier: Modifier = Modifier.draggable(
        state = DraggableState { delta -> dragBy(delta) },
        orientation = Orientation.Vertical,
        onDragStopped = { velocity -> settle(velocity) },
    )
}

@Composable
internal fun rememberMenuPull(
    menuHeight: Dp = MENU_HEIGHT,
    reduceMotion: Boolean = false,
): MenuPull {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    return remember(density, menuHeight, reduceMotion) {
        MenuPull(
            fullHeightPx = with(density) { menuHeight.toPx() },
            scope = scope,
            reduceMotion = reduceMotion,
        )
    }
}

/**
 * 把节点高度设成「当前拉出了多少」，但内容仍按完整高度测量——
 * 按钮不会被压扁，拉出多少就露出多少（从顶往下露）。
 *
 * 高度是在 layout 阶段读的，拖拽过程中不重组整棵树，只走布局。
 */
internal fun Modifier.menuReveal(pull: MenuPull): Modifier = layout { measurable, constraints ->
    val full = pull.fullHeightPx.roundToInt()
    // 注意不要往上夹到 full：弹簧回弹时会短暂超过满开高度，
    // 这里要是夹住了、而卡片的位移没夹，两者就会错开一条缝（能从缝里看到底色）。
    val height = pull.pullPx.roundToInt().coerceAtLeast(0)
    val placeable = measurable.measure(
        constraints.copy(minHeight = full, maxHeight = Constraints.Infinity),
    )
    layout(constraints.maxWidth, height) { placeable.place(0, 0) }
}

package com.dshaness.coursetable.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection

/** 固定主页面保留视图身份。切页只更新渲染层平移，不在每帧重新测量业务页面。 */
@Stable
internal class PrimaryTabPagerState(initialPage: Int, val pageCount: Int) {
    private val animation = Animatable(initialPage.toFloat())
    private var dragging by mutableStateOf(false)
    private var dragPosition by mutableFloatStateOf(initialPage.toFloat())
    var settledPage by mutableIntStateOf(initialPage)
        private set

    val position: Float get() = (if (dragging) dragPosition else animation.value).coerceIn(0f, (pageCount - 1).toFloat())

    fun beginDrag() {
        dragPosition = position
        dragging = true
    }

    fun dragTo(position: Float) {
        dragPosition = position.coerceIn(0f, (pageCount - 1).toFloat())
    }

    suspend fun select(page: Int, animate: Boolean) {
        val target = page.coerceIn(0, pageCount - 1)
        val releasedDrag = dragging
        animation.snapTo(position)
        dragging = false
        if (animate) animation.animateTo(target.toFloat(),
            if (releasedDrag) spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
            else tween(380, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)))
        else animation.snapTo(target.toFloat())
        settledPage = target
    }
}

@Composable
internal fun PrimaryTabPager(
    state: PrimaryTabPagerState,
    selectedPage: Int,
    userScrollEnabled: Boolean,
    onDragStart: () -> Unit,
    onDragEnd: (cancelled: Boolean, target: Int?) -> Unit,
    content: @Composable (Int) -> Unit,
) {
    val start by rememberUpdatedState(onDragStart)
    val end by rememberUpdatedState(onDragEnd)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val direction = if (rtl) -1f else 1f
    Box(Modifier.fillMaxSize().clipToBounds().pointerInput(state, userScrollEnabled, rtl) {
        if (!userScrollEnabled) return@pointerInput
        val velocity = VelocityTracker()
        detectHorizontalDragGestures(
            onDragStart = { velocity.resetTracking(); start() },
            onHorizontalDrag = { change, delta ->
                change.consume()
                velocity.addPosition(change.uptimeMillis, change.position)
                if (size.width > 0) state.dragTo(state.position - direction * delta / size.width)
            },
            onDragEnd = {
                // 快速短划也能翻页；慢拖按最近页落定。
                val speed = if (size.width > 0) -direction * velocity.calculateVelocity().x / size.width else 0f
                end(false, PrimaryTabGeometry.swipeTarget(state.position, speed, state.pageCount))
            },
            onDragCancel = { end(true, null) },
        )
    }) {
        repeat(state.pageCount) { index ->
            key(index) {
                Box(Modifier.fillMaxSize()
                    .graphicsLayer { translationX = direction * (index - state.position) * size.width }
                    .testTag("primary-page-$index")
                    .then(if (index != selectedPage) Modifier.clearAndSetSemantics { } else Modifier)) {
                    content(index)
                }
            }
        }
    }
}

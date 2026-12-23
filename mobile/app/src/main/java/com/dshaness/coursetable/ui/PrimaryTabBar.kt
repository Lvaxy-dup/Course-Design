package com.dshaness.coursetable.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.ui.theme.glassLine
import com.dshaness.coursetable.ui.theme.overlayContainer
import kotlin.math.abs
import kotlin.math.roundToInt

/** 只给滚动内容末尾、固定输入框和浮动按钮让位，不缩短页面背景。 */
internal val LocalPrimaryTabInset = staticCompositionLocalOf { 0.dp }

/** 键盘是否打开：只在开关那一刻变化，不像键盘高度那样逐帧变，组合阶段读取不会逐帧重组。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun imeVisible(): Boolean = WindowInsets.isImeVisible

@Composable
internal fun primaryTabHeight(): Dp = (maxOf(48f, 31f + 15f * LocalDensity.current.fontScale) + 8f).dp

/** 页面、色块和强调色共用 position；仅形变有独立动画，不单独动画色块位置。 */
@Composable
internal fun BottomTabBar(
    selected: Tab,
    position: () -> Float,
    onSelect: (Tab) -> Unit,
    onScrubStart: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubEnd: (cancelled: Boolean) -> Unit,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val tabs = remember { Tab.entries.filter { it.primary } }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val rowHeight = primaryTabHeight() - 8.dp
    val selectedIndex = tabs.indexOf(selected).coerceAtLeast(0)

    var barWidth by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var stretch by remember { mutableFloatStateOf(0f) }
    var lastX by remember { mutableFloatStateOf(0f) }

    // 选中块包住图标 + 文字，宽度是一整格（不是只包图标的小胶囊）。
    val pillWidth = with(density) {
        ((barWidth / tabs.size) - 2.dp.toPx()).coerceAtLeast(1f).toDp()
    }
    val pillHalfPx = with(density) {
        ((barWidth / tabs.size) - 2.dp.toPx()).coerceAtLeast(1f) / 2f
    }
    val start by rememberUpdatedState(onScrubStart)
    val scrub by rememberUpdatedState(onScrub)
    val endScrub by rememberUpdatedState(onScrubEnd)
    // 强调色不跟 selected（松手才更新），而是跟当前页面位置：
    // 滑到哪一格，哪一格就变 accent；0.3.17 的做法。
    val currentPosition by rememberUpdatedState(position)
    val highlighted by remember {
        derivedStateOf { PrimaryTabGeometry.nearest(currentPosition(), tabs.size) }
    }

    val animatedStretch by animateFloatAsState(
        targetValue = if (dragging && !reduceMotion) stretch else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
        label = "tab-pill-stretch",
    )
    val enlargement = animateFloatAsState(
        if (dragging && !reduceMotion) 1.015f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 450f),
        label = "navigation-press",
    )
    val accent = MaterialTheme.colorScheme.primary
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant

    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.widthIn(max = 328.dp).fillMaxWidth().graphicsLayer {
                scaleX = enlargement.value
                scaleY = enlargement.value
            },
            shape = RoundedCornerShape(36.dp),
            color = overlayContainer().copy(alpha = 0.98f),
            border = BorderStroke(1.dp, glassLine()),
            shadowElevation = 2.dp,
        ) {
            Box(
                Modifier.fillMaxWidth().height(rowHeight + 8.dp).padding(4.dp)
                    .onSizeChanged { barWidth = it.width.toFloat() }
                    .selectableGroup()
                    .pointerInput(tabs, barWidth, rtl) {
                        if (barWidth <= 0f) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                stretch = 0f
                                lastX = offset.x
                                start()
                                scrub(PrimaryTabGeometry.positionAt(offset.x, barWidth, tabs.size, rtl))
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val x = change.position.x.coerceIn(pillHalfPx, barWidth - pillHalfPx)
                                val delta = change.position.x - lastX
                                lastX = change.position.x
                                // 克制一点的液态拉伸：快速滑动最多横向 +12%
                                stretch = (abs(delta) / 28f).coerceIn(0f, 0.12f)
                                // 页面也跟着手指走：逻辑位置和胶囊同源，松手再落定。
                                scrub(PrimaryTabGeometry.positionAt(x, barWidth, tabs.size, rtl))
                            },
                            onDragEnd = {
                                dragging = false
                                stretch = 0f
                                endScrub(false)
                            },
                            onDragCancel = {
                                dragging = false
                                stretch = 0f
                                endScrub(true)
                            },
                        )
                    },
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEachIndexed { index, tab ->
                        val isSelected = index == selectedIndex
                        val tint = if (highlighted == index) accent else neutral
                        Column(
                            Modifier.testTag(if (highlighted == index) "primary-highlight" else "primary-tab-$index").weight(1f).height(rowHeight).clip(RoundedCornerShape(28.dp))
                                .selectable(
                                    selected = isSelected,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        onSelect(tab)
                                    },
                                    role = Role.Tab,
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                        ) {
                            // 图标 / 文字始终留在各自格子里；下面的色块只做背景，
                            // 拖动时不能在别的标签上再画一份移动的图标。
                            Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                            Text(
                                tab.label,
                                color = tint,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset {
                            IntOffset(
                                x = (PrimaryTabGeometry.centerAt(position(), barWidth, tabs.size, rtl) - pillHalfPx).roundToInt(),
                                y = 0,
                            )
                        }
                        .width(pillWidth)
                        .height(rowHeight)
                        .scale(scaleX = 1f + animatedStretch, scaleY = 1f)
                        .testTag("primary-tab-pill")
                        .background(accent.copy(alpha = 0.18f), RoundedCornerShape(28.dp)),
                )
            }
        }
    }
}

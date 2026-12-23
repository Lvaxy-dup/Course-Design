package com.dshaness.coursetable.ui.onboarding

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.R
import com.dshaness.coursetable.data.OnboardingCopy
import com.dshaness.coursetable.data.OnboardingFeature
import com.dshaness.coursetable.data.OnboardingPage
import com.dshaness.coursetable.data.onboardingPerks
import com.dshaness.coursetable.data.onboardingPrivacy
import com.dshaness.coursetable.ui.profile.IconChip
import com.dshaness.coursetable.ui.profile.ProfileIcons
import com.dshaness.coursetable.ui.profile.colors
import com.dshaness.coursetable.ui.theme.DesignTokens
import com.dshaness.coursetable.ui.theme.Hairline
import com.dshaness.coursetable.ui.theme.HeroCard
import com.dshaness.coursetable.ui.theme.IconTone
import com.dshaness.coursetable.ui.theme.Kicker
import com.dshaness.coursetable.ui.theme.LocalIsDark
import com.dshaness.coursetable.ui.theme.ProfileIconGeometry
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 首次打开的新手引导（2026-11-01，HANDOFF 第 107 节）：欢迎 → 校园小事 → 登录一次。
 *
 * 文案、图标、顺序都在 :core `Onboarding.kt`，和 iOS 同一份；这里只排版。
 * 右上角随时「跳过」，最后一页直接给「登录教务」——讲完就能动手，不用看完再自己找入口。
 * 每页一屏放得下；小屏 / 大字号时页内可以上下滚。
 */
@Composable
fun OnboardingScreen(
    onLogin: () -> Unit,
    onFinish: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pages = OnboardingPage.entries
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val reduceMotion = remember { !ValueAnimator.areAnimatorsEnabled() }
    val last = pager.currentPage == pages.lastIndex

    fun goTo(page: Int) {
        scope.launch { if (reduceMotion) pager.scrollToPage(page) else pager.animateScrollToPage(page) }
    }
    // 系统返回先翻回上一页；第一页再返回就是离开 App（引导没看完，下次打开还在）
    BackHandler { if (pager.currentPage > 0) goTo(pager.currentPage - 1) else onExit() }

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
                androidx.compose.animation.AnimatedVisibility(visible = !last, enter = fadeIn(), exit = fadeOut()) {
                    TextButton(onClick = onFinish) {
                        Text(OnboardingCopy.SKIP, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                beyondViewportPageCount = 1,
            ) { index ->
                when (pages[index]) {
                    OnboardingPage.Welcome -> PageColumn(centered = true) { WelcomePage(pages[index], reduceMotion) }
                    OnboardingPage.Campus -> PageColumn(centered = false) { CampusPage(pages[index]) }
                    OnboardingPage.Login -> PageColumn(centered = false) { LoginPage(pages[index]) }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 10.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PageDots(current = pager.currentPage, count = pages.size)
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = { if (last) onLogin() else goTo(pager.currentPage + 1) },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(DesignTokens.RADIUS_MD.dp),
                ) {
                    AnimatedContent(
                        targetState = if (last) OnboardingCopy.LOGIN else OnboardingCopy.NEXT,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                        label = "onboarding-primary",
                    ) { label -> Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp)) }
                }
                // 只在最后一页出现；前两页留着同样的高度，翻页时上面的内容不跳
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.animation.AnimatedVisibility(visible = last, enter = fadeIn(), exit = fadeOut()) {
                        TextButton(onClick = onFinish) {
                            Text(OnboardingCopy.BROWSE, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** 一页的容器：内容不够高时 [centered] 决定居中还是靠上；太高（小屏 / 大字号）就能滚。 */
@Composable
private fun PageColumn(centered: Boolean, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = if (centered) Arrangement.Center else Arrangement.Top,
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            content = content,
        )
    }
}

@Composable
private fun PageHeader(page: OnboardingPage, centered: Boolean = false) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    Kicker(page.kicker, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(10.dp))
    Text(page.title, style = MaterialTheme.typography.displaySmall, textAlign = align)
    if (page.body.isNotBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(
            page.body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = align,
        )
    }
}

// ---------------------------------------------------------------- 第 1 页：欢迎

@Composable
private fun WelcomePage(page: OnboardingPage, reduceMotion: Boolean) {
    WelcomeArt(reduceMotion)
    Spacer(Modifier.height(30.dp))
    PageHeader(page, centered = true)
}

/** 环绕小猫的四个功能：角度（度，0 = 正右、顺时针）和一点点歪，像贴纸。 */
private data class OrbitChip(val path: String, val tone: IconTone, val angle: Double, val tilt: Float)

private val orbitChips = listOf(
    OrbitChip(ProfileIconGeometry.TIMETABLE, IconTone.Clay, -140.0, -8f),
    OrbitChip(ProfileIconGeometry.GRADES, IconTone.Sage, -38.0, 6f),
    OrbitChip(ProfileIconGeometry.CHARGE, IconTone.Ochre, 36.0, -5f),
    OrbitChip(ProfileIconGeometry.CHAT, IconTone.Slate, 144.0, 7f),
)

private const val ART_SIZE = 264
private const val ORBIT_OUTER = 106
private const val ORBIT_INNER = 72

@Composable
private fun WelcomeArt(reduceMotion: Boolean) {
    val scheme = MaterialTheme.colorScheme
    // 四个贴纸轻轻上下浮；只在 graphicsLayer 里读相位，不触发重组。系统关了动画就不动。
    val phase: State<Float>? = if (reduceMotion) {
        null
    } else {
        rememberInfiniteTransition(label = "orbit").animateFloat(
            initialValue = 0f,
            targetValue = (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing)),
            label = "orbit-phase",
        )
    }
    Box(Modifier.size(ART_SIZE.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(scheme.primaryContainer.copy(alpha = 0.9f), Color.Transparent),
                    center = center,
                    radius = (ORBIT_OUTER + 24).dp.toPx(),
                ),
                radius = (ORBIT_OUTER + 24).dp.toPx(),
            )
            drawCircle(
                color = scheme.outlineVariant,
                radius = ORBIT_OUTER.dp.toPx(),
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 7.dp.toPx())),
                ),
            )
            drawCircle(color = scheme.outlineVariant, radius = ORBIT_INNER.dp.toPx(), style = Stroke(1.dp.toPx()))
            // 轨道上两颗小点，让画面有「在转」的感觉
            fun dot(radius: Int, degrees: Double, size: Float) {
                val a = degrees * PI / 180
                drawCircle(
                    color = scheme.primary,
                    radius = size.dp.toPx(),
                    center = center.copy(
                        x = center.x + (radius.dp.toPx() * cos(a)).toFloat(),
                        y = center.y + (radius.dp.toPx() * sin(a)).toFloat(),
                    ),
                )
            }
            dot(ORBIT_INNER, -90.0, 3f)
            dot(ORBIT_OUTER, 90.0, 2.5f)
        }
        AppMark()
        orbitChips.forEachIndexed { i, chip ->
            val a = chip.angle * PI / 180
            Box(
                Modifier
                    .offset(
                        x = (ORBIT_OUTER * cos(a)).dp,
                        y = (ORBIT_OUTER * sin(a)).dp,
                    )
                    .graphicsLayer {
                        rotationZ = chip.tilt
                        translationY = phase?.let { sin(it.value + i * 1.6f) * 4.dp.toPx() } ?: 0f
                    },
            ) { Sticker(chip.path, chip.tone) }
        }
    }
}

/** App 图标本体：白底圆角方块 + 小猫（自适应图标前景，取中间 2/3，和桌面上看到的一样）。 */
@Composable
private fun AppMark() {
    val shape = RoundedCornerShape(30.dp)
    val shadow = if (LocalIsDark.current) 0.dp else 14.dp
    Box(
        Modifier
            .size(104.dp)
            .shadow(shadow, shape, clip = false, ambientColor = WarmShadow, spotColor = WarmShadow)
            .clip(shape)
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "徐小助",
            modifier = Modifier.requiredSize(156.dp),
        )
    }
}

private val WarmShadow = Color(0xFF7A6B52)

@Composable
private fun Sticker(path: String, tone: IconTone) {
    val shape = RoundedCornerShape(16.dp)
    val shadow = if (LocalIsDark.current) 0.dp else 6.dp
    Box(
        Modifier
            .size(50.dp)
            .shadow(shadow, shape, clip = false, ambientColor = WarmShadow, spotColor = WarmShadow)
            .background(contentCardFill(), shape)
            .border(1.dp, contentCardStroke(), shape),
        contentAlignment = Alignment.Center,
    ) {
        IconChip(ProfileIcons.of(path), tone, size = 38.dp, iconSize = 21.dp)
    }
}

// ---------------------------------------------------------------- 第 2 页：校园小事

@Composable
private fun CampusPage(page: OnboardingPage) {
    Spacer(Modifier.height(16.dp))
    PageHeader(page)
    Spacer(Modifier.height(22.dp))
    OnboardingFeature.entries.chunked(2).forEach { row ->
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            row.forEach { FeatureCard(it, Modifier.weight(1f).fillMaxHeight()) }
        }
        Spacer(Modifier.height(12.dp))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                RoundedCornerShape(DesignTokens.RADIUS_MD.dp),
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            ProfileIcons.of(ProfileIconGeometry.PULL_DOWN),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(OnboardingCopy.PULL_TIP, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun FeatureCard(feature: OnboardingFeature, modifier: Modifier) {
    val (container, content) = feature.tone.colors()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(DesignTokens.RADIUS_LG.dp),
        color = contentCardFill(),
        border = BorderStroke(1.dp, contentCardStroke()),
    ) {
        Column(Modifier.padding(14.dp)) {
            IconChip(ProfileIcons.of(feature.iconPath), feature.tone, size = 38.dp, iconSize = 21.dp)
            Spacer(Modifier.height(12.dp))
            Text(feature.title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp))
            Spacer(Modifier.height(3.dp))
            Text(
                feature.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(10.dp))
            Text(
                feature.place,
                style = MaterialTheme.typography.labelSmall,
                color = content,
                maxLines = 1,
                modifier = Modifier
                    .background(container.copy(alpha = 0.7f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- 第 3 页：登录一次

@Composable
private fun LoginPage(page: OnboardingPage) {
    Spacer(Modifier.height(16.dp))
    PageHeader(page)
    Spacer(Modifier.height(20.dp))
    val perks = remember { onboardingPerks(gradesTab = true) }
    HeroCard {
        perks.forEachIndexed { i, perk ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconChip(ProfileIcons.of(perk.iconPath), perk.tone)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(perk.title, style = MaterialTheme.typography.titleSmall)
                    Text(
                        perk.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (i < perks.lastIndex) Hairline(Modifier.padding(start = 66.dp))
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.Top) {
        Icon(
            ProfileIcons.of(ProfileIconGeometry.LOCK),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp).size(15.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            onboardingPrivacy(ranking = true),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- 页码

@Composable
private fun PageDots(current: Int, count: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.semantics { contentDescription = "第 ${current + 1} 页，共 $count 页" },
    ) {
        repeat(count) { i ->
            val selected = i == current
            val width by animateDpAsState(if (selected) 22.dp else 6.dp, label = "dot-width")
            val color by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                label = "dot-color",
            )
            Box(Modifier.height(6.dp).width(width).background(color, CircleShape))
        }
    }
}

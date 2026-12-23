package com.dshaness.coursetable.ui.timetable

import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import com.dshaness.coursetable.data.WeekCourse
import com.dshaness.coursetable.data.weekLayout
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import com.dshaness.coursetable.data.TimelinePosition
import com.dshaness.coursetable.data.timelinePositionOf
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.FriendTimetable
import com.dshaness.coursetable.data.AppSettings
import com.dshaness.coursetable.data.PeriodTime
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.WeekOnlyCourse
import com.dshaness.coursetable.data.currentDate
import com.dshaness.coursetable.data.currentTime
import com.dshaness.coursetable.data.paddedLabel
import com.dshaness.coursetable.data.plusDays
import com.dshaness.coursetable.data.shortLabel
import com.dshaness.coursetable.ui.theme.AndroidImageDecoder
import com.dshaness.coursetable.ui.theme.imageScrim
import com.dshaness.coursetable.ui.theme.labOf
import com.dshaness.coursetable.ui.theme.paletteFor
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.BitmapFactory
import java.io.File
import kotlinx.datetime.LocalDate

private val GUTTER_WIDTH = 48.dp
private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/** 自动撑满时的行高上下限，免得只排两三节时格子高得离谱 */
private val MIN_ROW_HEIGHT = 52.dp
private val MAX_ROW_HEIGHT = 200.dp

/** 切换看人之前停在哪一周：按「上一位」的学期换算到「这一位」的同一个周一。 */
private class ShownSemester(var viewerId: String?, var semester: Semester)

/**
 * @param viewer 正在看谁；null = 自己的课表。看好友时整页只读：[onEmptyClick] 传 null，
 *   点空白格不新建；网格格式、翻周手势和平时完全一样。
 * @param onPickViewer 点周次旁边的「我 ▾」；null 时不显示切换器。
 * @param onCourseClick 点课（或调走后留下的虚线框）：学校课表里原来那节 + 第几周。
 * @param onMoveCourse 长按拖动松手：只改这一周（null = 只读，看好友时不能拖）。
 * @param onMessage 拖到撞课的位置等一句话提示。
 */
@Composable
fun TimetableScreen(
    data: TimetableData,
    onCourseClick: (source: Course, week: Int) -> Unit,
    onEmptyClick: ((weekday: Int, period: Int) -> Unit)?,
    onMoveCourse: ((source: Course, fromWeek: Int, toWeek: Int, toWeekday: Int, toStartPeriod: Int) -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    pullModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
    viewer: TimetableViewer? = null,
    onPickViewer: (() -> Unit)? = null,
    onBackToMine: () -> Unit = {},
) {
    val semester = data.semester
    val today = rememberToday()
    val currentWeek = semester.weekOf(today)
    val totalWeeks = semester.totalWeeks.coerceAtLeast(1)

    val pagerState = rememberPagerState(
        initialPage = ((currentWeek ?: 1) - 1).coerceIn(0, totalWeeks - 1),
        pageCount = { totalWeeks },
    )
    val scope = rememberCoroutineScope()
    // 调课拖动时临时显示目标周；真正的 pager 不跟着滚，避免把正在拖的手势页销毁。
    var previewWeek by remember { mutableStateOf<Int?>(null) }
    var dragActive by remember { mutableStateOf(false) }
    fun previewTo(delta: Int) {
        val base = previewWeek ?: (pagerState.currentPage + 1)
        previewWeek = (base + delta).coerceIn(1, totalWeeks)
    }

    // 跨周（周日夜里放在后台，周一早上回来）：正停在「上一个本周」就跟着翻到新的本周；
    // 用户自己翻到别的周就不动。只在日期真的跨周时跑一次。
    val followedWeek = remember { intArrayOf(currentWeek ?: 0) }
    LaunchedEffect(currentWeek) {
        val previous = followedWeek[0]
        followedWeek[0] = currentWeek ?: 0
        if (currentWeek == null || previous == 0 || previous == currentWeek) return@LaunchedEffect
        if (pagerState.currentPage + 1 == previous) pagerState.scrollToPage((currentWeek - 1).coerceIn(0, totalWeeks - 1))
    }

    /**
     * 默认的翻页手感是「滑过屏幕一半才翻」——轻轻一划弹回去。
     * 把 snapPositionalThreshold 从 0.5 降到 0.15，轻划一下就翻页。
     * pagerSnapDistance 限制一次最多翻一页，免得甩太快连翻好几周。
     */
    // 换人时按真实日期对齐：我的第 8 周 = 好友开学早一周的话就是他的第 9 周。
    // 只在 viewer 变化时跳一次；平时改作息/开学日期不动当前页。
    val shown = remember { ShownSemester(viewer?.id, semester) }
    SideEffect { if (shown.viewerId == viewer?.id) shown.semester = semester }
    LaunchedEffect(viewer?.id) {
        if (shown.viewerId == viewer?.id) return@LaunchedEffect
        val target = FriendTimetable.alignedWeek(shown.semester, pagerState.currentPage + 1, semester)
        shown.viewerId = viewer?.id
        shown.semester = semester
        pagerState.scrollToPage((target - 1).coerceIn(0, totalWeeks - 1))
    }

    val flingBehavior = PagerDefaults.flingBehavior(
        state = pagerState,
        pagerSnapDistance = PagerSnapDistance.atMost(1),
        snapPositionalThreshold = 0.15f,
    )

    Box(modifier.fillMaxSize()) {
        TimetableBackground(data.settings, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            // 周次栏和星期栏本身不滚动，下拉手势得自己接一个，
            // 这样「在课表上任何地方往下拉」都能划出菜单。
            WeekNavigation(
                pager = pagerState,
                semester = semester,
                today = today,
                currentWeek = currentWeek,
                viewer = viewer,
                timeUnconfirmed = data.timeUnconfirmed,
                onPickViewer = onPickViewer,
                onBackToMine = onBackToMine,
                weekOverride = previewWeek,
                modifier = Modifier.fillMaxWidth().then(pullModifier),
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                flingBehavior = flingBehavior,
                userScrollEnabled = !dragActive,
                // 只预备左右各一周，避免首次触摸时才创建完整网格；不展开整个学期。
                beyondViewportPageCount = 1,
                key = { it },
            ) { page ->
                WeekGrid(
                    data = data,
                    settings = data.settings,
                    week = page + 1,
                    isCurrentWeek = page + 1 == currentWeek,
                    today = today,
                    onCourseClick = onCourseClick,
                    onEmptyClick = onEmptyClick,
                    onMoveCourse = if (onMoveCourse == null) null else { source, fromWeek, toWeek, day, start ->
                        onMoveCourse(source, fromWeek, toWeek, day, start)
                        if (toWeek != fromWeek) scope.launch { pagerState.scrollToPage((toWeek - 1).coerceIn(0, totalWeeks - 1)) }
                    },
                    onMessage = onMessage,
                    previewWeek = if (page == pagerState.currentPage) previewWeek else null,
                    onPreviewWeek = ::previewTo,
                    onDragActive = { active ->
                        dragActive = active
                        if (!active) previewWeek = null
                    },
                    modifier = Modifier.graphicsLayer(),
                )
            }
        }
        if (dragActive) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    var total = 0f
                    // 一次完整滑动最多翻一页；以前每过 36dp 就翻一次，长滑会连跳两周。
                    var swiped = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            total = 0f
                            swiped = false
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            if (!swiped) {
                                total += amount
                                val threshold = 36.dp.toPx()
                                // 和 pager 同向：手指往左滑看下一周（新内容从右边滑入），往右滑看上一周。
                                if (total < -threshold) { previewTo(1); swiped = true }
                                if (total > threshold) { previewTo(-1); swiped = true }
                            }
                        },
                    )
                },
            )
        }
    }
}

/** currentPage 的观察限于标题，不让翻过页中心的状态变化重组整张课表。 */
@Composable
private fun WeekNavigation(
    pager: PagerState,
    semester: Semester,
    today: LocalDate,
    currentWeek: Int?,
    viewer: TimetableViewer?,
    timeUnconfirmed: List<WeekOnlyCourse> = emptyList(),
    onPickViewer: (() -> Unit)?,
    onBackToMine: () -> Unit,
    weekOverride: Int? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var navigationJob by remember { mutableStateOf<Job?>(null) }
    fun navigate(page: Int) {
        navigationJob?.cancel()
        navigationJob = scope.launch { pager.animateScrollToPage(page.coerceIn(0, pager.pageCount - 1)) }
    }
    val week = weekOverride ?: (pager.currentPage + 1)
    val monday = remember(semester, week) { semester.mondayOfWeek(week) }
    Column(modifier) {
        WeekHeader(
            semester = semester,
            week = week,
            weekStart = monday,
            onPrev = { navigate(pager.targetPage - 1) },
            onNext = { navigate(pager.targetPage + 1) },
            onBackToToday = currentWeek?.takeIf { it != week }?.let { { navigate(it - 1) } },
            viewer = viewer,
            onPickViewer = onPickViewer,
        )
        if (viewer != null) FriendBanner(viewer, onBackToMine, Modifier.padding(bottom = 4.dp))
        if (timeUnconfirmed.isNotEmpty()) {
            UnconfirmedBanner(timeUnconfirmed, Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        }
        WeekdayHeader(semester = semester, today = today, weekStart = monday)
    }
}

/** 班级课表里只有周次、没有固定时段的安排：单独提示，不画进网格。 */
@Composable
private fun UnconfirmedBanner(items: List<WeekOnlyCourse>, modifier: Modifier = Modifier) {
    val summary = items.take(3).joinToString("；") { it.name + "（" + it.weeksLabel + "）" } +
        if (items.size > 3) " 等 " + items.size + " 项" else ""
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.10f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "时间待确认 · " + items.size + " 项",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.tertiary,
            )
            Text(
                summary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "这些安排只有周次，没有固定星期/节次，未编入网格。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 课表背景图。图片在选的时候已经复制进 filesDir，这里直接按文件名读。
 * 模糊需要 Android 12+（RenderEffect），更低版本就只做压暗保证文字可读。
 */
@Composable
private fun TimetableBackground(settings: AppSettings, modifier: Modifier = Modifier) {
    val name = settings.backgroundImage
    if (name.isBlank()) return
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.Default) {
            val file = File(context.filesDir, name)
            if (!file.exists()) {
                null
            } else {
                runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    val image = bitmap ?: return
    // 图的平均明度（LAB L* / 100）：交给 imageScrim 决定压多厚，保证图上的文字始终有对比度
    val imageLuminance by produceState<Double?>(null, name) {
        value = withContext(Dispatchers.Default) {
            val file = File(context.filesDir, name)
            val pixels = AndroidImageDecoder.decodeArgb(file.absolutePath, 32) ?: return@withContext null
            var sum = 0.0
            for (pixel in pixels) sum += labOf(pixel)[0]
            (sum / pixels.size) / 100.0
        }
    }
    val blurModifier = if (settings.backgroundBlur > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur(settings.backgroundBlur.dp)
    } else {
        Modifier
    }
    Image(
        bitmap = image,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.then(blurModifier),
    )
    // 压一层**主题背景色**（不透明色 + 透明度）。纯模糊还不够——照片里鲜艳的色块会让
    // 节次栏的时间、网格线糊在一起；而且浅色照片会把浅色主题字冲掉。
    // 规则见 imageScrim()：图片只是底，压层必须往主题背景色方向拉，压在它上面的文字才始终有对比度。
    Box(
        modifier = modifier.background(imageScrim(imageLuminance)),
    )
}

@Composable
private fun WeekHeader(
    semester: Semester,
    week: Int,
    weekStart: LocalDate?,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBackToToday: (() -> Unit)?,
    viewer: TimetableViewer?,
    onPickViewer: (() -> Unit)?,
) {
    val range = weekStart?.let { start ->
        "  ${start.shortLabel()} - ${start.plusDays(6).shortLabel()}"
    }.orEmpty()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一周")
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "第 $week 周",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                )
                if (onPickViewer != null) {
                    Spacer(Modifier.width(8.dp))
                    ViewerChip(viewer, onPickViewer)
                }
            }
            Text(
                text = semester.name + range,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onBackToToday != null) {
            TextButton(onClick = onBackToToday) { Text("本周") }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        IconButton(onClick = onNext) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一周")
        }
    }
}

@Composable
private fun WeekdayHeader(semester: Semester, today: LocalDate, weekStart: LocalDate?) {
    val days = if (semester.showWeekend) 7 else 5
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp)) {
        Spacer(Modifier.width(GUTTER_WIDTH))
        for (i in 0 until days) {
            val date = weekStart?.plusDays(i)
            val isToday = date == today
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = WEEKDAY_LABELS[i],
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = (12f / fontScale).sp),
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                        color = if (isToday) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    // 具体日期（mm/dd）。没设开学日期时算不出来，就不显示
                    if (date != null) {
                        Text(
                            text = date.paddedLabel(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = (10f / fontScale).sp),
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekGrid(
    data: TimetableData,
    settings: com.dshaness.coursetable.data.AppSettings,
    week: Int,
    isCurrentWeek: Boolean,
    today: LocalDate,
    onCourseClick: (source: Course, week: Int) -> Unit,
    onEmptyClick: ((weekday: Int, period: Int) -> Unit)?,
    onMoveCourse: ((source: Course, fromWeek: Int, toWeek: Int, toWeekday: Int, toStartPeriod: Int) -> Unit)?,
    onMessage: (String) -> Unit,
    previewWeek: Int? = null,
    onPreviewWeek: (Int) -> Unit = {},
    onDragActive: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val semester = data.semester
    val days = if (semester.showWeekend) 7 else 5
    // 用 gridPeriods：作息表之外、但被课程占到的节次也要排出来，
    // 否则那块课会画到网格背景下面去（见 Semester.gridPeriods 的说明）
    val periods = remember(semester, data.courses) { semester.gridPeriods(data.courses) }
    // 拖动预览周时用目标周布局；平时就是 pager 的这一页。
    val displayWeek = previewWeek ?: week
    val previewing = previewWeek != null && previewWeek != week
    // 这一周的课：学校课表 + 只改这一周的调课 / 停课（CourseAdjustment.kt）
    val layout = remember(data.courses, data.adjustments, displayWeek) { data.weekLayout(displayWeek) }
    val rows = remember(periods) { periods.mapIndexed { index, period -> period.period to index }.toMap() }
    val placedCourses = remember(layout, rows, days) {
        layout.courses.mapNotNull { entry ->
            val row = rows[entry.course.startPeriod]
            if (row == null || entry.course.weekday !in 1..days) null else entry to row
        }
    }
    val vacatedSlots = remember(layout, rows, days) {
        layout.vacated.mapNotNull { entry ->
            val row = rows[entry.course.startPeriod]
            if (row == null || entry.course.weekday !in 1..days) null else entry to row
        }
    }
    // 拖动中：哪节课、手指挪了多少（只在绘制阶段读，拖动不重组整张网格）
    var dragging by remember { mutableStateOf<Pair<WeekCourse, Int>?>(null) }
    // 换预览周时让新一周从手指来的方向滑进来，不再硬切；只动内容，标题另由 weekOverride 切。
    val previewShift = remember { Animatable(0f) }
    var lastAnimatedWeek by remember { mutableStateOf(displayWeek) }
    LaunchedEffect(displayWeek, dragging) {
        // 拖动过程中任何一次换周都要滑入，包括从目标周滑回原周；只有松手/取消才直接归零。
        if (dragging != null && displayWeek != lastAnimatedWeek) {
            val direction = if (displayWeek > lastAnimatedWeek) 1f else -1f
            previewShift.snapTo(direction * 0.5f)
            previewShift.animateTo(0f, animationSpec = tween(durationMillis = 240))
        } else if (dragging == null) {
            previewShift.snapTo(0f)
        }
        lastAnimatedWeek = displayWeek
    }
    // 预览别的周时，背景换成目标周的课；正在拖的那节课继续留在手底下（用原来的位置）。
    // 用同一把 key 让它跨预览重组不换节点，长按手势才不会被取消。
    val dragged = dragging
    val renderEntries = if (previewing && dragged != null) {
        placedCourses.filterNot { it.first.source.id == dragged.first.source.id } + dragged
    } else placedCourses
    val dragOffset = remember { mutableStateOf(Offset.Zero) }
    // 松手后、新数据还没到的那一帧，方块先停在落点，免得闪回原位
    var landing by remember { mutableStateOf<Pair<String, Any>?>(null) }
    // 拿起过的那一下松手不算「点击」：原地松手时方块的 clickable 照样会报一次点击（它先于拖动收到抬手），
    // 不拦的话放下就弹出详情。拖动结束 / 取消时清掉。
    val suppressClick = remember { mutableStateOf<String?>(null) }
    val haptic = LocalHapticFeedback.current
    val scrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()
    val todayIndex = today.dayOfWeek.value
    // 不显示周末时，周六周日就没有「今天」这一列——以前被夹到周五，底色和时间线都画在了周五。
    val showToday = !previewing && isCurrentWeek && todayIndex <= days
    // 时间线和左侧节次高亮共用一个按分钟走的钟，只有「今天」这一页才走。
    val timeline = if (showToday) rememberTimeline(semester) else null
    val activePeriod = remember(timeline) { derivedStateOf { timeline?.value?.period } }
    val density = LocalDensity.current
    // 大字体下让三行节次/时间完整显示；保持原来的网格结构与普通字号下的手动行高。
    val accessibleMinHeight = with(density) {
        // Android 的字体缩放可能非线性，各行必须分别换算后再相加。
        MaterialTheme.typography.labelLarge.lineHeight.toDp() + MaterialTheme.typography.labelSmall.lineHeight.toDp() * 2
    } + 4.dp
    val minRowHeight = if (density.fontScale > 1.1f) maxOf(MIN_ROW_HEIGHT, accessibleMinHeight) else MIN_ROW_HEIGHT

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val availableWidth = maxWidth - GUTTER_WIDTH
        // 列宽：自动按剩余宽度平分；手动的话就用用户设的，放不下时横向滚动
        val columnWidth = if (settings.gridColumnWidth > 0) {
            settings.gridColumnWidth.dp
        } else {
            availableWidth / days
        }
        val gridWidth = columnWidth * days
        // 行高：默认自动撑满——「显示晚课」关掉时正好是上午第一节到下午最后一节，一屏排满
        val rowHeight = if (settings.gridRowHeight > 0) {
            settings.gridRowHeight.dp.coerceAtLeast(minRowHeight)
        } else {
            (maxHeight / periods.size).coerceIn(minRowHeight, maxOf(minRowHeight, MAX_ROW_HEIGHT))
        }
        val gridHeight = rowHeight * periods.size
        val columnPx = with(density) { columnWidth.toPx() }
        val rowPx = with(density) { rowHeight.toPx() }
        val gridWidthPx = with(density) { gridWidth.toPx() }
        val drop by remember(columnPx, rowPx, days, periods, layout, data, displayWeek) {
            derivedStateOf {
                dragging?.let { (entry, row) ->
                    dropSlotOf(entry, row, dragOffset.value, columnPx, rowPx, days, periods, data, week, displayWeek)
                }
            }
        }
        // 手势协程不随重组重启，松手时要拿到最新的落点 / 数据，所以经 rememberUpdatedState 转一手
        val finishDrag by rememberUpdatedState {
            val (entry, row) = dragging ?: return@rememberUpdatedState
            val slot = drop
            val sourceWeek = week
            val targetWeek = displayWeek
            dragging = null
            val moved = slot != null && slot.blocker == null &&
                (targetWeek != sourceWeek || slot.weekday != entry.course.weekday ||
                    slot.startPeriod != entry.course.startPeriod)
            if (moved && onMoveCourse != null) {
                dragOffset.value = Offset(columnPx * (slot!!.weekday - entry.course.weekday), rowPx * (slot.row - row))
                landing = entry.source.id to layout
                onMoveCourse(entry.source, sourceWeek, targetWeek, slot.weekday, slot.startPeriod)
            } else {
                dragOffset.value = Offset.Zero
                slot?.blocker?.let { onMessage("这个时间已经有《" + it.name.ifBlank { "未命名课程" } + "》了") }
            }
        }

        Row(modifier = Modifier.fillMaxSize().verticalScroll(scrollState).padding(bottom = LocalPrimaryTabInset.current)) {
            PeriodGutter(periods = periods, gridHeight = gridHeight, rowHeight = rowHeight, activePeriod = activePeriod)

            Box(
                modifier = Modifier
                    .width(availableWidth)
                    .height(gridHeight)
                    // 只有手动列宽、内容确实超出屏幕时才挂横向滚动。
                    // 平时不挂，免得它的滚动手势和左右翻周打架。
                    .then(
                        if (gridWidth > availableWidth) {
                            Modifier.horizontalScroll(horizontalScrollState)
                        } else {
                            Modifier
                        },
                    ),
            ) {
            Box(
                modifier = Modifier
                    .width(gridWidth)
                    .height(gridHeight)
                    .graphicsLayer { translationX = previewShift.value * gridWidthPx },
            ) {
                GridBackground(
                    days = days,
                    periodCount = periods.size,
                    columnWidth = columnWidth,
                    rowHeight = rowHeight,
                )

                // 今天所在列加一层淡色底，一眼能找到
                if (showToday) {
                    Box(
                        modifier = Modifier
                            .offset(x = columnWidth * (todayIndex - 1))
                            .width(columnWidth)
                            .height(gridHeight)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)),
                    )
                }

                // 空白热区必须画在课程方块下面，否则会挡住课程的点击。看好友课表时只读，不挂热区。
                if (onEmptyClick != null) {
                    EmptyCellTargets(
                        days = days,
                        periods = periods,
                        columnWidth = columnWidth,
                        rowHeight = rowHeight,
                        onEmptyClick = onEmptyClick,
                    )
                }

                // 调走 / 停课留下的虚线框，画在课下面（被别的课占了就被盖住）
                for ((entry, row) in vacatedSlots) {
                    key("vacated-" + entry.source.id) {
                        VacatedBlock(
                            entry = entry,
                            modifier = Modifier
                                .offset(x = columnWidth * (entry.course.weekday - 1) + 2.dp, y = rowHeight * row + 2.dp)
                                .width(columnWidth - 4.dp)
                                .height(rowHeight * entry.course.span - 4.dp),
                            onClick = { onCourseClick(entry.source, week) },
                        )
                    }
                }

                drop?.let { slot ->
                    DropHighlight(
                        slot,
                        Modifier
                            .offset(x = columnWidth * (slot.weekday - 1) + 2.dp, y = rowHeight * slot.row + 2.dp)
                            .width(columnWidth - 4.dp)
                            .height(rowHeight * (slot.endPeriod - slot.startPeriod + 1) - 4.dp),
                    )
                }

                for ((entry, row) in renderEntries) {
                    val course = entry.course
                    key(entry.source.id + "-" + course.weekday + "-" + course.startPeriod) {
                        val isDragged = previewing && dragged?.first?.source?.id == entry.source.id
                        val lifted = dragging?.first?.source?.id == entry.source.id
                        val held = lifted || landing?.let { it.first == entry.source.id && it.second === layout } == true
                        val current by rememberUpdatedState(entry to row)
                        CourseBlock(
                            course = course,
                            moved = entry.moved,
                            modifier = Modifier
                                .offset(x = columnWidth * (course.weekday - 1) + 2.dp, y = rowHeight * row + 2.dp)
                                .width(columnWidth - 4.dp)
                                .height(rowHeight * course.span - 4.dp)
                                .zIndex(if (held) 2f else 0f)
                                // 手势要挂在位移之前：方块跟着手指挪，手势的坐标系不能跟着挪
                                .then(
                                    if (onMoveCourse == null || (previewing && !isDragged)) Modifier else Modifier.pointerInput(entry.source.id) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                suppressClick.value = entry.source.id
                                                landing = null
                                                dragOffset.value = Offset.Zero
                                                dragging = current
                                                onDragActive(true)
                                            },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragOffset.value += amount
                                            },
                                            onDragEnd = {
                                                suppressClick.value = null
                                                finishDrag()
                                                onDragActive(false)
                                            },
                                            onDragCancel = {
                                                suppressClick.value = null
                                                dragging = null
                                                dragOffset.value = Offset.Zero
                                                onDragActive(false)
                                            },
                                        )
                                    },
                                )
                                .graphicsLayer {
                                    if (held) {
                                        // 背景整层在换周时滑入；被拿起的方块反向抵消，始终跟在手指下。
                                        translationX = dragOffset.value.x - previewShift.value * gridWidthPx
                                        translationY = dragOffset.value.y
                                    }
                                    if (lifted) {
                                        scaleX = 1.06f
                                        scaleY = 1.06f
                                        shadowElevation = 12.dp.toPx()
                                        shape = RoundedCornerShape(8.dp)
                                        alpha = 0.94f
                                    }
                                },
                            onClick = {
                                if (suppressClick.value == entry.source.id) suppressClick.value = null
                                else onCourseClick(entry.source, week)
                            },
                        )
                    }
                }

                if (timeline != null) {
                    CurrentTimeLine(timeline, periods.size, todayIndex, columnWidth, rowHeight)
                }
            }
            }
        }

        dragging?.let { (entry, _) ->
            DropHint(entry, drop, displayWeek, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
        }
    }
}

@Composable
private fun PeriodGutter(periods: List<PeriodTime>, gridHeight: Dp, rowHeight: Dp, activePeriod: State<Int?>) {
    // 正在上的那一节，节次号和时间线同色；只在节次变了时重组这一列。
    val active = activePeriod.value
    val activeColor = MaterialTheme.colorScheme.error
    Column(modifier = Modifier.width(GUTTER_WIDTH).height(gridHeight)) {
        for (period in periods) {
            Box(
                modifier = Modifier.fillMaxWidth().height(rowHeight),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${period.period}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (period.period == active) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (period.period == active) activeColor else Color.Unspecified,
                    )
                    // 上课时间、下课时间竖着排，跟常见课表 App 的观感一致
                    Text(
                        text = period.start,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Text(
                        text = period.end,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun GridBackground(days: Int, periodCount: Int, columnWidth: Dp, rowHeight: Dp) {
    val line = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    // 网格线不需要独立布局/点击节点，合并为一张绘制层。
    Canvas(Modifier.fillMaxSize()) {
        val columnPx = columnWidth.toPx()
        val rowPx = rowHeight.toPx()
        val stroke = 1.dp.toPx()
        for (i in 1 until days) {
            drawRect(line, Offset(columnPx * i, 0f), Size(stroke, rowPx * periodCount))
        }
        for (p in 1 until periodCount) {
            drawRect(line, Offset(0f, rowPx * p), Size(columnPx * days, stroke))
        }
    }
}

@Composable
private fun CourseBlock(
    course: Course,
    modifier: Modifier,
    onClick: () -> Unit,
    moved: Boolean = false,
) {
    val palette = paletteFor(course.name, course.colorIndex)
    Surface(
        // 不能用带 onLongClick 的 combinedClickable：它长按触发后会吞掉后续移动，外层的拖动立刻被取消
        modifier = modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = palette.container,
    ) {
        // 不同分辨率下列宽差很多：按实际字体区域宽度选字号，窄列多放几个字，
        // 而不是让 11sp 只排两三个字、再把后半截用 maxLines 截掉。
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val contentWidth = (maxWidth.value - 10f).coerceAtLeast(1f)
            val nameBase = if (course.span <= 1) {
                minOf(8.5f, (contentWidth / 4.2f).coerceIn(7f, 8.5f))
            } else {
                when {
                    contentWidth >= 34f -> 11f
                    contentWidth >= 27f -> 10f
                    contentWidth >= 22f -> 9f
                    else -> 8f
                }
            }
            // 地点比课名小一档，但不要小到难读；单节块再收一点。
            val locationBase = minOf(
                nameBase - 0.5f,
                (nameBase * if (course.span <= 1) 0.8f else 0.82f).coerceAtLeast(5f),
            )
            // 系统字体放大时反向缩放，避免格子里的实际字号把 5-8 行挤爆。
            val nameFontSize = nameBase / fontScale
            val locationFontSize = locationBase / fontScale
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 3.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                val nameLines = when {
                    course.span >= 3 -> 8
                    course.span == 2 -> 6
                    else -> 5
                }
                // 长名字 / 长地点在窄列里要允许换行，不能一行截断。
                val locationLines = when {
                    course.span >= 3 -> 5
                    course.span == 2 -> 4
                    else -> 3
                }
                val hasLocation = course.location.isNotBlank()
                BasicText(
                    text = course.name,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = palette.content,
                        fontSize = nameFontSize.sp,
                        lineHeight = (nameFontSize * 1.25f).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = nameLines,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = (nameFontSize * 0.6f).sp,
                        maxFontSize = nameFontSize.sp,
                        stepSize = 0.5.sp,
                    ),
                )
                if (hasLocation) {
                    BasicText(
                        // 「文昌校区 主楼-513」在窄列里按空格换行，别从词中间断。
                        text = course.location.replace(" ", "\n"),
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = palette.content.copy(alpha = 0.75f),
                            fontSize = locationFontSize.sp,
                            lineHeight = (locationFontSize * 1.2f).sp,
                        ),
                        maxLines = locationLines,
                        overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(
                            minFontSize = (locationFontSize * 0.55f).sp,
                            maxFontSize = locationFontSize.sp,
                            stepSize = 0.25.sp,
                        ),
                    )
                }
            }
            // 放右下角：课名从左上角排起，右上角会压住名字
            if (moved) MovedBadge(course, Modifier.align(Alignment.BottomEnd).padding(3.dp))
        }
    }
}

/**
 * 「今天」。**不能 remember 一次就不管**：App 常驻后台过夜（手机上很常见），第二天回来还停在昨天——
 * 今天那列的底色、星期栏高亮和时间线都留在前一天那列，今天那列什么都没有
 * （用户反馈「周二不显示」，2026-10-28 模拟器复现：周一打开、周二回到前台，横杠还在周一）。
 * 回到前台立刻重算；在前台时每分钟对一次，日期没变不会触发重组。
 */
@Composable
private fun rememberToday(): LocalDate {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val today by produceState(currentDate(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = currentDate()
                delay(60_000L)
            }
        }
    }
    return today
}

/**
 * 时间线的位置，独立按分钟更新，保持周页面缓存时也不会冻结；不触发整张网格重组。
 * 只在前台走，回到前台立刻对一次——锁屏一会儿再打开，横杠不该停在旧位置等下一分钟。
 */
@Composable
private fun rememberTimeline(semester: Semester): State<TimelinePosition?> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(semester.timelinePositionOf(currentTime()), semester, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = semester.timelinePositionOf(currentTime())
                delay(60_000L)
            }
        }
    }
}

/**
 * 上课时实线；课间（含午休）停在下一节上沿、换成稍淡的虚线，表示「现在不在上课」。
 * 试过左端加圆点，用户觉得突兀，只留线（2026-10-28）。只在绘制阶段读位置。
 */
@Composable
private fun CurrentTimeLine(timeline: State<TimelinePosition?>, periodCount: Int, todayIndex: Int, columnWidth: Dp, rowHeight: Dp) {
    val color = MaterialTheme.colorScheme.error
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.fillMaxSize()) {
        val at = timeline.value ?: return@Canvas
        if (at.position >= periodCount) return@Canvas
        val columnPx = columnWidth.toPx()
        val left = if (rtl) size.width - columnPx * todayIndex else columnPx * (todayIndex - 1)
        val right = left + columnPx
        val y = rowHeight.toPx() * at.position
        if (at.inClass) {
            drawLine(color, Offset(left, y), Offset(right, y), strokeWidth = 2.dp.toPx())
        } else {
            drawLine(color.copy(alpha = 0.75f), Offset(left, y), Offset(right, y), strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
        }
    }
}

/** 同一个创建入口：触屏用一个热区；需要节点导航时仍提供逐格焦点/点击语义。 */
@Composable
private fun EmptyCellTargets(
    days: Int,
    periods: List<PeriodTime>,
    columnWidth: Dp,
    rowHeight: Dp,
    onEmptyClick: (Int, Int) -> Unit,
) {
    val context = LocalContext.current
    val accessibility = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var servicesEnabled by remember(accessibility) { mutableStateOf(accessibility?.isEnabled == true) }
    DisposableEffect(accessibility) {
        val listener = AccessibilityManager.AccessibilityStateChangeListener { servicesEnabled = it }
        accessibility?.addAccessibilityStateChangeListener(listener)
        servicesEnabled = accessibility?.isEnabled == true
        onDispose { accessibility?.removeAccessibilityStateChangeListener(listener) }
    }
    val keyboardNavigation = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val click by rememberUpdatedState(onEmptyClick)
    if (servicesEnabled || keyboardNavigation) {
        // 保留独立点击节点，读屏、Switch Access、键盘导航均可逐格创建课程。
        periods.forEachIndexed { row, period ->
            for (day in 1..days) {
                Box(Modifier.offset(x = columnWidth * (day - 1), y = rowHeight * row)
                    .width(columnWidth).height(rowHeight).clip(RoundedCornerShape(6.dp))
                    .clickable { click(day, period.period) })
            }
        }
    } else {
        val numbers = remember(periods) { periods.map { it.period } }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Box(Modifier.width(columnWidth * days).height(rowHeight * periods.size)
            .pointerInput(days, numbers, rtl) {
                detectTapGestures { point ->
                    TimetableCellHitTest.cellAt(point.x, point.y, size.width.toFloat(), size.height.toFloat(), days, numbers, rtl)
                        ?.let { click(it.weekday, it.period) }
                }
            })
    }
}

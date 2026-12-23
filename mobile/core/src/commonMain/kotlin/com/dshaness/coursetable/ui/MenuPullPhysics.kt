package com.dshaness.coursetable.ui

import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * 「下拉划出顶部菜单」的**物理层**：弹簧积分、速度跟踪、橡皮筋、松手吸附。
 *
 * 这里一行平台代码都没有，Android（Compose）和 iOS（SwiftUI）跑的是同一份实现——
 * 手感这种东西一旦两边各写一份，迟早会飘。界面那边只负责三件事：
 * 把手指位移喂给 [dragBy]、松手时调 [settle]、每帧调一次 [integrate]。
 *
 * 时间是通过 [nowMillis] 注入的单调毫秒（**不能用墙上时钟**，用户改系统时间会把它搞乱）。
 */

/**
 * 甩动速度超过这个值（px/s）就按方向吸附，不再看「拖过没过一半」。
 * 参考：慢慢拖大概 300-800px/s，真手指甩一下一般 2000px/s 以上，取中间偏保守的值。
 */
const val FLING_PX_PER_SECOND = 1500f

/** 松手前这么久没有新的位移，就当作「手指停住了」，甩动速度清零 */
const val VELOCITY_STALE_MS = 80L

/** 菜单完全展开时的高度。Android 是 148.dp，iOS 是 148pt——两边都用这个数，免得菜单高度不一致。 */
const val MENU_HEIGHT_DP = 148f

/**
 * 跟手弹簧：阻尼 1（不过冲）、角频率 50 rad/s。它负责把事件流里的抖动滤掉，
 * 让位移缓入缓出（速度是曲线）；跟手的「滞后」由 [LEAD_TIME] 预测补掉。
 */
private const val FOLLOW_OMEGA = 50.0
private const val FOLLOW_ZETA = 1.0

/**
 * 速度预测：目标位置 = 手指位置 + 手指速度 × [LEAD_TIME]。
 *
 * 弹簧跟随匀速目标时，稳态滞后正好是「速度 ÷ 角频率」= 1/50 = 20ms，
 * 拉快了内容就会明显落在手指后面（就是「不跟手」）。预测项把这段滞后补平，
 * 于是：慢拖快拖都贴着手指，而抖动仍然被弹簧滤掉——两个都要，靠的就是这一项。
 */
private const val LEAD_TIME = 1f / FOLLOW_OMEGA.toFloat()

/** 预测量的上限，免得猛甩时目标飞太远 */
private const val MAX_LEAD_PX = 40f

/**
 * 松手吸附用的弹簧：欠阻尼一点（收尾有一下轻微回弹，就是那口「惯性」），
 * 角频率比跟手弹簧低——慢一点收住更好看。初始速度沿用当前弹簧速度，
 * 所以快甩时会顺着惯性多走一段再收住。
 */
private const val SETTLE_OMEGA = 22.8
private const val SETTLE_ZETA = 0.82

/** 积分步长：帧间隔再大也拆成这个粒度算，免得数值发散 */
private const val INTEGRATION_STEP = 1.0 / 240.0

/** 一帧最长算多久（后台切回来可能拿一个很大的 dt） */
private const val MAX_FRAME_STEP = 0.05

/** 全开之后再往下拉还能拉出的余量（占满开高度的比例）与阻尼——橡皮筋手感 */
private const val OVERDRAG_ROOM = 0.18f
private const val OVERDRAG_DAMP = 0.22f

/** 吸附时初始速度的上限，免得甩太狠直接冲过头 */
private const val MAX_SETTLE_VELOCITY = 3200f

/** 手指累计位移最多拉到哪（超出满开 [OVERDRAG_ROOM] 的那部分） */
fun maxRawPullPx(fullHeightPx: Float): Float = fullHeightPx * (1f + OVERDRAG_ROOM)

/**
 * 手指累计位移 → 弹簧的目标位移。
 *
 * - 没到满开就一比一；满开之后再往下拉，只按 [OVERDRAG_DAMP] 的比例走——
 *   越拉越沉，松手会弹回去，就是那种「橡皮筋」的手感。
 * - 再加上按速度算的预测项 [velocityLeadPx]，把弹簧的滞后补平，做到「跟手」。
 */
fun menuPullTargetPx(
    rawPx: Float,
    fullHeightPx: Float,
    velocityY: Float = 0f,
): Float {
    val base = when {
        rawPx <= 0f -> 0f
        rawPx <= fullHeightPx -> rawPx
        else -> fullHeightPx + (rawPx - fullHeightPx) * OVERDRAG_DAMP
    }
    return (base + velocityLeadPx(velocityY)).coerceIn(0f, maxRawPullPx(fullHeightPx))
}

/** 手指速度越快，目标就往前预判一点，用来抵消弹簧跟随时的那点滞后。 */
fun velocityLeadPx(velocityY: Float): Float =
    (velocityY * LEAD_TIME).coerceIn(-MAX_LEAD_PX, MAX_LEAD_PX)

/** 松手时该开还是该合：快甩看方向，慢放看拖过没过一半。 */
fun shouldOpenAfterDrag(progress: Float, velocityY: Float): Boolean = when {
    velocityY > FLING_PX_PER_SECOND -> true
    velocityY < -FLING_PX_PER_SECOND -> false
    else -> progress >= 0.5f
}

/**
 * 自己跟踪甩动速度。
 *
 * 为什么不直接用系统给的 fling 速度：内容已经在顶部时列表没有惯性可甩，
 * Android 那边实测 `onPreFling` 报上来的速度恒为 0（不管是慢拖还是 60ms 的快甩），
 * 拿它判断「快速下滑」永远不成立。iOS 那边的 pan 速度同样不可靠，
 * 所以两边都用这个自己算的。
 */
class PullVelocityTracker {
    private var velocity = 0f
    private var lastAt = 0L

    fun addDelta(deltaY: Float, atMillis: Long) {
        if (lastAt != 0L) {
            val dt = (atMillis - lastAt).coerceIn(1L, 64L)
            // 指数滑动平均，最近几次位移权重更大
            velocity = velocity * 0.55f + (deltaY / dt * 1000f) * 0.45f
        }
        lastAt = atMillis
    }

    /** 正数是往下甩。停手太久（按住不动再松开）不算甩，返回 0。 */
    fun velocityAt(nowMillis: Long): Float =
        if (lastAt == 0L || nowMillis - lastAt > VELOCITY_STALE_MS) 0f else velocity

    fun reset() {
        velocity = 0f
        lastAt = 0L
    }
}

/**
 * 下拉菜单的状态机：手指位移 → 弹簧目标 → 逐帧积分出显示位移。
 *
 * 用法（两个平台一样）：
 * ```
 * 手指动了      -> dragBy(deltaY)            // 只改目标，不碰显示值
 * 松手          -> settle()                  // 按位置 + 速度吸附到开或合
 * 点提示 / 切页 -> animateTo(true/false)
 * 每帧          -> if (integrate(dt)) 停掉帧循环
 * ```
 */
class MenuPullPhysics(
    /** 菜单满开高度（px / pt）。 */
    val fullHeightPx: Float,
    /** 单调毫秒。Android 传 uptimeMillis，iOS 用共享的单调时钟。 */
    private val nowMillis: () -> Long,
) {
    /**
     * 用共享的单调时钟。
     *
     * 显式写一个单参数构造器是为了 Swift：Kotlin 的**默认参数不会生成 Swift 重载**，
     * 不给这个的话 Swift 侧必须自己造一个 `nowMillis` 闭包传进来。
     */
    constructor(fullHeightPx: Float) : this(fullHeightPx, ::monotonicMillis)

    private val tracker = PullVelocityTracker()

    /** 手指累计拉了多少（没做橡皮筋阻尼），开合判断用它 */
    var rawPx = 0f
        private set

    /** 弹簧的目标位置（手指位置 + 橡皮筋阻尼 + 速度预测） */
    private var targetPx = 0f

    /** 弹簧当前速度（px/s）：吸附时带着它走，就是那口惯性 */
    private var velocityPx = 0f

    /** 手指是不是还按着——决定用跟手参数还是吸附参数 */
    private var dragging = false

    /**
     * 真正显示出来的位移：由 [integrate] 算出来，不是「手指到哪儿就是哪儿」。
     * 事件流里的抖动会被滤掉、速度自然成曲线；松手时带着当时的速度继续走，就是惯性。
     */
    var offsetPx = 0f
        private set

    /** 逻辑上的开合状态，也就是松手后吸附的目标。文案、箭头看它。 */
    var isOpen = false
        private set

    /**
     * 手指拉出的进度，0f..1f。判断「拖过没过一半」用它，不用 [offsetPx]——
     * 弹簧有几十毫秒滞后，拿滞后值判断会慢半拍。
     */
    val progress: Float
        get() = if (fullHeightPx <= 0f) 0f else (rawPx / fullHeightPx).coerceIn(0f, 1f)

    /**
     * 手指动了：只改目标位置，剩下的交给帧积分。
     *
     * 这里**不能**每个事件起一次动画（Android 早前用 `Animatable.animateTo` 就是那么干的）：
     * 每次都得等上一个动画取消、交还互斥锁才能跑，事件一密集（15-40ms 一个）
     * 就永远轮不到渲染，表现就是「动一下、卡很久、再动一下」。
     */
    fun dragBy(deltaY: Float) {
        dragging = true
        tracker.addDelta(deltaY, nowMillis())
        rawPx = (rawPx + deltaY).coerceIn(0f, maxRawPullPx(fullHeightPx))
        // 橡皮筋阻尼 + 速度预测（预测那一项就是「跟手」的来源）
        targetPx = menuPullTargetPx(
            rawPx = rawPx,
            fullHeightPx = fullHeightPx,
            velocityY = tracker.velocityAt(nowMillis()),
        )
        // 拖到一半以上就算「开着」，文案和箭头才跟得上手
        isOpen = progress >= 0.5f
    }

    /**
     * 松手吸附。[velocityY] 传 null 就用自己跟踪的速度。
     * 正数是往下（展开方向）。
     */
    fun settle(velocityY: Float? = null) {
        val v = velocityY ?: tracker.velocityAt(nowMillis())
        tracker.reset()
        val clamped = v.coerceIn(-MAX_SETTLE_VELOCITY, MAX_SETTLE_VELOCITY)
        animateTo(shouldOpenAfterDrag(progress, clamped))
    }

    /** 展开 / 收起。点提示条、切页、松手吸附都走这里。 */
    fun animateTo(open: Boolean) {
        isOpen = open
        dragging = false
        rawPx = if (open) fullHeightPx else 0f
        targetPx = rawPx
    }

    /**
     * 减少动态效果：直接跳到开/合状态，不跑弹簧。
     *
     * 只影响**程序性**开合（松手吸附 / 点图标 / 点内容区收起）；
     * 跟手拖动仍然走 [dragBy]，因为那是用户自己手指的运动。
     */
    fun snapTo(open: Boolean) {
        animateTo(open)
        offsetPx = targetPx
        velocityPx = 0f
    }

    /**
     * 推进一帧，返回 true 表示已经静止（调用方可以停掉帧循环，静止时不占帧回调）。
     *
     * 半隐式欧拉积分；按 [INTEGRATION_STEP] 拆步，帧间隔再大也不会发散。
     */
    fun integrate(dtSeconds: Double): Boolean {
        val omega = if (dragging) FOLLOW_OMEGA else SETTLE_OMEGA
        val zeta = if (dragging) FOLLOW_ZETA else SETTLE_ZETA
        var position = offsetPx.toDouble()
        var velocity = velocityPx.toDouble()
        var remain = dtSeconds.coerceIn(0.0, MAX_FRAME_STEP)
        while (remain > 0.0) {
            val step = minOf(remain, INTEGRATION_STEP)
            val accel = omega * omega * (targetPx - position) - 2.0 * zeta * omega * velocity
            velocity += accel * step
            position += velocity * step
            remain -= step
        }
        offsetPx = position.toFloat()
        velocityPx = velocity.toFloat()

        val settled = abs(targetPx - offsetPx) < 0.5f && abs(velocityPx) < 10f
        if (settled) {
            offsetPx = targetPx
            velocityPx = 0f
        }
        return settled
    }
}

private val clockOrigin = TimeSource.Monotonic.markNow()

/** 单调毫秒，两个平台的默认时钟。 */
fun monotonicMillis(): Long = clockOrigin.elapsedNow().inWholeMilliseconds

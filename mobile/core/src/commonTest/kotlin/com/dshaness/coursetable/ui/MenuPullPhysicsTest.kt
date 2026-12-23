package com.dshaness.coursetable.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 下拉菜单的物理层：速度跟踪、橡皮筋、预判、松手吸附。
 *
 * 这块用手势在设备上验不了——`adb input swipe` 和 XCUITest 的 `swipeDown` 都是
 * 「成串一次性塞进来」的位移，事件间隔和真手指完全不同，所以甩动速度只能靠单测盯着。
 *
 * 放在 commonTest：JVM 和 iOS 模拟器都会跑它，物理层在两边就是同一份代码。
 */
class MenuPullPhysicsTest {

    private fun trackerAfter(steps: Int, delta: Float, stepMs: Long): Pair<PullVelocityTracker, Long> {
        val tracker = PullVelocityTracker()
        var t = 1_000L
        repeat(steps) {
            tracker.addDelta(delta, t)
            t += stepMs
        }
        return tracker to t
    }

    @Test
    fun `往下快滑报正速度`() {
        val (tracker, t) = trackerAfter(steps = 6, delta = 16f, stepMs = 8)
        val v = tracker.velocityAt(t)
        assertTrue(v > 1000f, "应该是明显的正速度，实际 $v")
    }

    @Test
    fun `往上快滑报负速度`() {
        val (tracker, t) = trackerAfter(steps = 6, delta = -16f, stepMs = 8)
        val v = tracker.velocityAt(t)
        assertTrue(v < -1000f, "应该是明显的负速度，实际 $v")
    }

    @Test
    fun `慢慢拖速度很小`() {
        val (tracker, t) = trackerAfter(steps = 8, delta = 4f, stepMs = 50)
        val v = tracker.velocityAt(t)
        assertTrue(v < 400f, "慢慢拖不该被当成甩动，实际 $v")
    }

    @Test
    fun `停手一会儿再松开不算甩动`() {
        val (tracker, t) = trackerAfter(steps = 6, delta = 16f, stepMs = 8)
        // 停在半空中按住不动，再松手
        assertEquals(0f, tracker.velocityAt(t + 200), 0.001f)
    }

    @Test
    fun `拖过一半就开`() {
        assertTrue(shouldOpenAfterDrag(progress = 0.6f, velocityY = 0f))
        assertTrue(shouldOpenAfterDrag(progress = 0.5f, velocityY = 0f))
    }

    @Test
    fun `没拖到一半就合上`() {
        assertFalse(shouldOpenAfterDrag(progress = 0.49f, velocityY = 0f))
        assertFalse(shouldOpenAfterDrag(progress = 0.05f, velocityY = 0f))
    }

    @Test
    fun `只拖了一点点但往下快甩也开`() {
        assertTrue(shouldOpenAfterDrag(progress = 0.08f, velocityY = 2000f))
    }

    @Test
    fun `已经拖过半但往上快甩就合`() {
        assertFalse(shouldOpenAfterDrag(progress = 0.9f, velocityY = -2000f))
    }

    @Test
    fun `刚过阈值的速度仍然按位置判断`() {
        assertTrue(shouldOpenAfterDrag(progress = 0.7f, velocityY = 1499f))
        assertFalse(shouldOpenAfterDrag(progress = 0.3f, velocityY = -1499f))
    }

    @Test
    fun `没拉到满开时一比一跟手`() {
        assertEquals(0f, menuPullTargetPx(rawPx = 0f, fullHeightPx = 400f), 0.001f)
        assertEquals(120f, menuPullTargetPx(rawPx = 120f, fullHeightPx = 400f), 0.001f)
        assertEquals(400f, menuPullTargetPx(rawPx = 400f, fullHeightPx = 400f), 0.001f)
    }

    @Test
    fun `满开之后往下拉只剩橡皮筋的阻尼`() {
        // 多拉了 100px，实际只多走 22px
        assertEquals(422f, menuPullTargetPx(rawPx = 500f, fullHeightPx = 400f), 0.001f)
        // 而且阻尼后永远到不了「多拉的全部」
        val damped = menuPullTargetPx(maxRawPullPx(400f), 400f)
        assertTrue(damped < 400f + 40f, "阻尼后应该明显小于原始位移，实际 $damped")
    }

    @Test
    fun `往上拖过头也不会露出负位移`() {
        assertEquals(0f, menuPullTargetPx(rawPx = -80f, fullHeightPx = 400f), 0.001f)
    }

    @Test
    fun `手指累计位移有上限`() {
        assertEquals(400f * 1.18f, maxRawPullPx(400f), 0.01f)
    }

    @Test
    fun `慢拖没有预判，目标就是手指位置`() {
        assertEquals(0f, velocityLeadPx(0f), 0.001f)
        assertEquals(180f, menuPullTargetPx(rawPx = 180f, fullHeightPx = 400f, velocityY = 0f), 0.001f)
    }

    @Test
    fun `拉得快时目标往前预判，用来补弹簧的滞后`() {
        // 1000px/s × 20ms = 20px
        assertEquals(20f, velocityLeadPx(1000f), 0.001f)
        val target = menuPullTargetPx(rawPx = 180f, fullHeightPx = 400f, velocityY = 1000f)
        assertEquals(200f, target, 0.001f)
    }

    @Test
    fun `预判有上限，猛甩也不会飞出去`() {
        assertEquals(40f, velocityLeadPx(10_000f), 0.001f)
        assertEquals(-40f, velocityLeadPx(-10_000f), 0.001f)
    }

    @Test
    fun `往上甩时目标不会被预判推到负数`() {
        assertEquals(
            0f,
            menuPullTargetPx(rawPx = 10f, fullHeightPx = 400f, velocityY = -3000f),
            0.001f,
        )
    }

    // ---------------------------------------------------------------- 状态机
    // 上面盯的是数学，下面这几条盯「拖 → 松手 → 逐帧积分」这条链路，
    // 它是两个平台共用的那部分，出问题两边的菜单会一起坏。

    /** 用假时钟，测试里不依赖真实时间。 */
    private class FakeClock {
        var now = 1_000L
        fun advance(ms: Long) { now += ms }
    }

    private fun physics(clock: FakeClock, fullHeightPx: Float = 400f) =
        MenuPullPhysics(fullHeightPx = fullHeightPx, nowMillis = { clock.now })

    /** 一直积分到静止，返回跑了多少帧（上限防死循环）。 */
    private fun MenuPullPhysics.settleFrames(dt: Double = 1.0 / 60.0, limit: Int = 600): Int {
        var frames = 0
        while (frames < limit) {
            frames++
            if (integrate(dt)) return frames
        }
        return frames
    }

    @Test
    fun `拖到一半以上松手会保持展开`() {
        val clock = FakeClock()
        val pull = physics(clock)
        // 慢慢拖到 60%：每 16ms 走 4px，属于「慢慢拖」，不会触发甩动
        repeat(60) {
            pull.dragBy(4f)
            clock.advance(16)
        }
        assertTrue(pull.progress > 0.5f, "应该拖过一半了，实际 ${pull.progress}")
        pull.settle()
        assertTrue(pull.isOpen, "拖过一半松手应该开")
        pull.settleFrames()
        assertEquals(400f, pull.offsetPx, 0.5f)
    }

    @Test
    fun `只拖一点点松手会自己合上`() {
        val clock = FakeClock()
        val pull = physics(clock)
        repeat(10) {
            pull.dragBy(4f)
            clock.advance(16)
        }
        assertFalse(pull.isOpen)
        pull.settle()
        assertFalse(pull.isOpen)
        pull.settleFrames()
        assertEquals(0f, pull.offsetPx, 0.5f)
    }

    @Test
    fun `往下快甩时位移很短也会打开`() {
        val clock = FakeClock()
        val pull = physics(clock)
        // 每 8ms 走 16px ≈ 2000px/s
        repeat(6) {
            pull.dragBy(16f)
            clock.advance(8)
        }
        assertTrue(pull.progress < 0.5f, "位移不该过半，实际 ${pull.progress}")
        pull.settle()
        assertTrue(pull.isOpen, "快甩应该按方向开")
    }

    @Test
    fun `弹簧不会一步跳到位，是逐帧推进的`() {
        val clock = FakeClock()
        val pull = physics(clock)
        pull.animateTo(true)
        // 第一帧只走一点点，不是直接 400
        pull.integrate(1.0 / 60.0)
        assertTrue(pull.offsetPx in 0.1f..380f, "一帧不该直接到位，实际 ${pull.offsetPx}")
        // 最终必须收敛到目标
        pull.settleFrames()
        assertEquals(400f, pull.offsetPx, 0.5f)
    }

    @Test
    fun `静止之后再积分还是静止，不会自己抖`() {
        val clock = FakeClock()
        val pull = physics(clock)
        pull.animateTo(true)
        pull.settleFrames()
        assertTrue(pull.integrate(1.0 / 60.0), "已经静止了就该返回静止")
        assertEquals(400f, pull.offsetPx, 0.001f)
    }

    @Test
    fun `橡皮筋拉过头之后会弹回满开`() {
        val clock = FakeClock()
        val pull = physics(clock)
        // 一路拖到超过满开（手指累计位移有上限，橡皮筋把它压住）
        repeat(150) {
            pull.dragBy(4f)
            clock.advance(16)
        }
        assertTrue(pull.rawPx > 400f, "手指位移应该超过满开，实际 ${pull.rawPx}")
        assertTrue(pull.isOpen, "都拖过满开了，当然算开着")

        // 拖住不放时弹簧也在跟手：显示位移会超过满开一点（橡皮筋），
        // 但被阻尼压住，追不上手指的原始位移
        var frames = 0
        while (!pull.integrate(1.0 / 60.0) && frames < 600) frames++
        assertTrue(pull.offsetPx > 400f, "拉过头时应该露出一点点余量，实际 ${pull.offsetPx}")
        assertTrue(pull.offsetPx < 460f, "但阻尼压着，不该追上手指位移，实际 ${pull.offsetPx}")

        // 松手：弹回满开高度，而不是停在拉过头的位置
        pull.settle()
        assertTrue(pull.isOpen)
        pull.settleFrames()
        assertEquals(400f, pull.offsetPx, 0.5f)
    }
}

package com.dshaness.coursetable.ui

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrimaryTabPagerStateTest {
    @Test fun scrubbingDoesNotActivateIntermediatePages() = runBlocking {
        val pager = PrimaryTabPagerState(3, 4)
        pager.beginDrag()
        pager.dragTo(1.25f)
        assertEquals(1.25f, pager.position, 0.001f)
        assertEquals(3, pager.settledPage)
        pager.dragTo(-10f)
        assertEquals(0f, pager.position, 0f)
        pager.dragTo(10f)
        assertEquals(3f, pager.position, 0f)
        pager.select(1, animate = false)
        assertEquals(1, pager.settledPage)
        assertEquals(1f, pager.position, 0f)
    }

    @Test fun interruptedAnimationCanContinueFromItsVisiblePosition() {
        val frames = Channel<Long>()
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(frames.receive())
        }
        runBlocking(clock) {
            val pager = PrimaryTabPagerState(0, 4)
            val job = launch(start = CoroutineStart.UNDISPATCHED) { pager.select(3, animate = true) }
            frames.send(0)
            frames.send(80_000_000)
            frames.send(160_000_000)
            yield()
            val visiblePosition = pager.position
            assertTrue(visiblePosition > 0f && visiblePosition < 3f)
            assertEquals(0, pager.settledPage)
            job.cancelAndJoin()
            pager.beginDrag()
            assertEquals(visiblePosition, pager.position, 0.001f)
            pager.dragTo(1.4f)
            pager.select(1, animate = false)
            assertEquals(1f, pager.position, 0f)
            assertEquals(1, pager.settledPage)
        }
    }
}

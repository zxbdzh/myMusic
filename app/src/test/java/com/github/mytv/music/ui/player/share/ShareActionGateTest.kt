package com.github.mytv.music.ui.player.share

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回归：#638 里「一次分享操作疑似触发了两次」。分享页只有三个外部动作（打开系统面板、写相册、
 * 写剪贴板），这一层锁住其中两个会重复落地的动作：
 *
 * - 同一个动作还没跑完时的第二下必须被挡掉（否则存出两张图）；
 * - 动作结束后系统面板还没弹出来的那几百毫秒里的连点也必须算同一次（否则弹出两个面板）；
 * - 冷却过后按钮必须照常可用，不能把用户锁死。
 */
class ShareActionGateTest {

    /** 可推进的假时钟：冷却靠注入时间验证，不靠 sleep 等真实时间。 */
    private class FakeClock(var now: Long = 1_000_000L) : () -> Long {
        override fun invoke(): Long = now
    }

    private fun gate(clock: FakeClock) = ShareActionGate(cooldownMs = 800, clock = clock)

    @Test
    fun secondTapDuringTheSameGestureIsDropped() {
        val clock = FakeClock()
        val gate = gate(clock)

        assertTrue(gate.tryEnter())
        // 动作还没结束：连点的第二下必须被挡掉
        assertFalse(gate.tryEnter())
        assertFalse(gate.tryEnter())

        gate.leave()
        // 动作结束后的下一次点击照常生效（冷却过后）
        clock.now += 800
        assertTrue(gate.tryEnter())
        gate.leave()
    }

    /**
     * 复现：只靠「动作在跑」这个标记挡不住系统面板重复弹出。
     *
     * 打开系统分享面板是异步的：startActivity 返回时面板还没出来，动作已经结束。
     * 用户下意识再点一下（这里模拟 200ms 后），如果实现只在动作结束时放开标记，
     * 两次点击都会通过，最终弹出两个面板。冷却期内必须只放行一次。
     */
    @Test
    fun tapBeforeThePanelAppearsIsTreatedAsTheSameGesture() {
        val clock = FakeClock()
        val gate = gate(clock)
        var panelsOpened = 0

        fun tap() {
            if (!gate.tryEnter()) return
            panelsOpened++
            // 打开面板后动作立即结束（面板由系统异步绘制）
            gate.leave()
        }

        tap()
        clock.now += 200
        tap()
        clock.now += 300
        tap()
        assertEquals("一次操作只应该弹出一个系统面板", 1, panelsOpened)

        // 冷却结束后是另一次操作，必须能正常再分享
        clock.now += 1_000
        tap()
        assertEquals(2, panelsOpened)
    }

    @Test
    fun concurrentTapsNeverRunTwoActionsAtOnce() {
        val gate = ShareActionGate(cooldownMs = 0, clock = { 0L })
        val start = CountDownLatch(1)
        val running = AtomicInteger()
        val maxConcurrent = AtomicInteger()
        val threads = (1..8).map {
            thread {
                start.await()
                if (gate.tryEnter()) {
                    maxConcurrent.accumulateAndGet(running.incrementAndGet()) { a, b -> maxOf(a, b) }
                    Thread.sleep(5)
                    running.decrementAndGet()
                    gate.leave()
                }
            }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, maxConcurrent.get())
        assertEquals(0, running.get())
    }

    @Test
    fun clockGoingBackwardsNeverLocksTheButton() {
        val clock = FakeClock()
        val gate = gate(clock)
        assertTrue(gate.tryEnter())
        gate.leave()

        // 用户把系统时间往回拨：冷却不能变成永久禁用
        clock.now -= 60_000
        assertTrue(gate.tryEnter())
    }
}

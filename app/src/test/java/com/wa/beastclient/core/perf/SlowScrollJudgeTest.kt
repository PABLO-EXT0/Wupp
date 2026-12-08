package com.wa.beastclient.core.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SlowScrollJudgeTest {

    private val deadline = 11_111_111L // 90 Hz

    private fun feed(judge: SlowScrollJudge, frames: Int, frameNs: Long): Int =
        (0 until frames).count { judge.record(frameNs, deadline) }

    @Test
    fun under20FpsFiresOnceAfterTwoWindows() {
        val judge = SlowScrollJudge(windowFrames = 240)
        assertEquals(0, feed(judge, 239, 55_000_000L))
        assertEquals(0, feed(judge, 240, 55_000_000L))
        // The 480th frame closes the second slow window.
        assertEquals(1, feed(judge, 1, 55_000_000L))
        // Never again.
        assertEquals(0, feed(judge, 2_000, 55_000_000L))
    }

    @Test
    fun aSmoothPhoneNeverFires() {
        val judge = SlowScrollJudge(windowFrames = 240)
        assertEquals(0, feed(judge, 5_000, 9_000_000L))
    }

    @Test
    fun aFewHitchesDoNotCount() {
        val judge = SlowScrollJudge(windowFrames = 240)
        repeat(10) {
            feed(judge, 220, 9_000_000L)
            feed(judge, 20, 40_000_000L) // about 8% slow
        }
        assertFalse(judge.record(9_000_000L, deadline))
    }

    @Test
    fun oneSlowBurstBetweenSmoothStretchesDoesNotCount() {
        val judge = SlowScrollJudge(windowFrames = 240)
        assertEquals(0, feed(judge, 240, 55_000_000L))
        assertEquals(0, feed(judge, 240, 9_000_000L))
        assertEquals(0, feed(judge, 240, 55_000_000L))
    }
}

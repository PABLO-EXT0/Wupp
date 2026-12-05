package com.wa.beastclient.core.service

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewOnceLinkGuardTest {
    private val pause = ViewOnceLinkGuard.PAUSE_MS

    @Test
    fun noRefusalMeansNoPause() {
        assertEquals(0L, ViewOnceLinkGuard.pausedUntil(refusedAtMs = 0L, nowMs = 1_000L))
    }

    @Test
    fun pausedForSixHoursAfterARefusal() {
        val at = 10_000_000L
        assertEquals(at + pause, ViewOnceLinkGuard.pausedUntil(at, at + 1))
        assertEquals(at + pause, ViewOnceLinkGuard.pausedUntil(at, at + pause - 1))
        assertEquals(0L, ViewOnceLinkGuard.pausedUntil(at, at + pause))
    }

    @Test
    fun aClockSetBackwardsDoesNotStretchThePause() {
        val at = 10_000_000L
        val now = at - 50_000L
        assertEquals(now + pause, ViewOnceLinkGuard.pausedUntil(at, now))
    }
}

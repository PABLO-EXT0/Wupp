package com.wa.beastclient.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WuppMotionTest {

    @Test
    fun newScreenComesFromTheTrailingEdge() {
        // Left-to-right: from the right. Arabic: from the left.
        assertEquals(1080, WuppMotion.pushEnterOffset(1080, isRtl = false))
        assertEquals(-1080, WuppMotion.pushEnterOffset(1080, isRtl = true))
    }

    @Test
    fun oldScreenShiftsBackAQuarterTheOtherWay() {
        assertEquals(-270, WuppMotion.pushExitOffset(1080, isRtl = false))
        assertEquals(270, WuppMotion.pushExitOffset(1080, isRtl = true))
    }

    @Test
    fun backGestureNeverRunsAheadOfTheFinger() {
        // #573: with the screen easing, a third of the way in the chat was most of the way gone.
        assertTrue(WuppMotion.ScreenEasing.transform(0.33f) > 0.6f)
        var t = 0f
        while (t <= 1f) {
            assertEquals(t, WuppMotion.GestureEasing.transform(t), 0.0001f)
            t += 0.05f
        }
    }

    @Test
    fun screenChangeIsShortAndDoesNotOvershoot() {
        assertTrue(WuppMotion.SCREEN_MS in 200..350)
        // The easing never goes past the end value (no bounce).
        var t = 0f
        while (t <= 1f) {
            val v = WuppMotion.ScreenEasing.transform(t)
            assertTrue("eased value $v at $t", v in 0f..1.0001f)
            t += 0.05f
        }
    }
}

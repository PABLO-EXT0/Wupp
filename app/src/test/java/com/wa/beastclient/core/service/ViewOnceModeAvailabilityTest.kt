package com.wa.beastclient.core.service

import com.wa.beastclient.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewOnceModeAvailabilityTest {

    @Test
    fun onlyTestBuildsOfferViewOnceMode() {
        // Debug (test) builds have it, release builds don't. Runs for both variants.
        assertEquals(BuildConfig.DEBUG, WaRealtimeService.isAndroidCompanionModeAvailable)
    }

    @Test
    fun releaseBuildsHideTheSwitchUnlessItIsAlreadyOn() {
        assertFalse(WaRealtimeService.shouldShowViewOnceModeToggle(available = false, currentlyOn = false))
        // Someone already using it must still be able to switch back.
        assertTrue(WaRealtimeService.shouldShowViewOnceModeToggle(available = false, currentlyOn = true))
        assertTrue(WaRealtimeService.shouldShowViewOnceModeToggle(available = true, currentlyOn = false))
    }

    @Test
    fun releaseBuildsCannotTurnItOn() {
        assertFalse(WaRealtimeService.canTurnOnViewOnceMode(available = false))
        assertTrue(WaRealtimeService.canTurnOnViewOnceMode(available = true))
    }

    @Test
    fun testBuildsLinkAsAndroidOnly() {
        assertEquals(BuildConfig.DEBUG, WaRealtimeService.isAndroidLinkOnly)
    }

    @Test
    fun androidOnlyBuildsShowTheSwitchOnlyToMoveAStandardAccount() {
        assertTrue(WaRealtimeService.shouldShowViewOnceModeToggle(available = true, currentlyOn = false, androidLinkOnly = true))
        assertFalse(WaRealtimeService.shouldShowViewOnceModeToggle(available = true, currentlyOn = true, androidLinkOnly = true))
    }

    @Test
    fun onlyUnlinkedStandardSessionsMoveToAndroid() {
        assertTrue(WaRealtimeService.shouldSwitchUnlinkedToAndroid(androidLinkOnly = true, loggedIn = false, androidMode = false, migrationPending = false))
        assertFalse(WaRealtimeService.shouldSwitchUnlinkedToAndroid(androidLinkOnly = false, loggedIn = false, androidMode = false, migrationPending = false))
        // A linked account is never switched or wiped on its own.
        assertFalse(WaRealtimeService.shouldSwitchUnlinkedToAndroid(androidLinkOnly = true, loggedIn = true, androidMode = false, migrationPending = false))
        assertFalse(WaRealtimeService.shouldSwitchUnlinkedToAndroid(androidLinkOnly = true, loggedIn = false, androidMode = true, migrationPending = false))
        assertFalse(WaRealtimeService.shouldSwitchUnlinkedToAndroid(androidLinkOnly = true, loggedIn = false, androidMode = false, migrationPending = true))
    }
}

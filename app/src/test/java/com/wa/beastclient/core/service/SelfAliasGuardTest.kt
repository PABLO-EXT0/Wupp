package com.wa.beastclient.core.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Someone who hides their number behind a username must never be filed under "You". */
class SelfAliasGuardTest {

    private val ownPn = "15550001111@s.whatsapp.net"
    private val ownLid = "99900011122233@lid"
    private val theirLid = "77700011122233@lid"
    private val theirPn = "15552223333@s.whatsapp.net"

    @Test
    fun theirLidWithYourNumberIsRejected() {
        assertTrue(WaRealtimeService.isMixedSelfAlias(theirLid, ownPn, ownPn, ownLid))
    }

    @Test
    fun yourLidWithTheirNumberIsRejected() {
        assertTrue(WaRealtimeService.isMixedSelfAlias(ownLid, theirPn, ownPn, ownLid))
    }

    @Test
    fun yourOwnPairAndOtherPeoplesPairsAreKept() {
        assertFalse(WaRealtimeService.isMixedSelfAlias(ownLid, ownPn, ownPn, ownLid))
        assertFalse(WaRealtimeService.isMixedSelfAlias(theirLid, theirPn, ownPn, ownLid))
    }

    @Test
    fun beforeWuppKnowsWhoYouAreNothingIsRejected() {
        assertFalse(WaRealtimeService.isMixedSelfAlias(theirLid, ownPn, "", ""))
    }

    @Test
    fun onlyLinksToYourNumberFromSomeoneElseAreDropped() {
        val saved = mapOf(
            ownLid to ownPn,
            theirLid to ownPn,
            "55500011122233@lid" to theirPn
        )
        assertEquals(listOf(theirLid), WaRealtimeService.mixedSelfAliasLids(saved, ownPn, ownLid))
    }
}

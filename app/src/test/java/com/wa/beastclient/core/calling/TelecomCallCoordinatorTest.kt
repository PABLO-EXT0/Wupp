package com.wa.beastclient.core.calling

import android.telecom.DisconnectCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TelecomCallCoordinatorTest {

    @Test
    fun endpointTypeMapsCleanlyToCallAudioRouteAndBack() {
        val pairs = listOf(
            TelecomEndpointType.EARPIECE to CallAudioRoute.EARPIECE,
            TelecomEndpointType.SPEAKER to CallAudioRoute.SPEAKER,
            TelecomEndpointType.BLUETOOTH to CallAudioRoute.BLUETOOTH,
            TelecomEndpointType.WIRED_HEADSET to CallAudioRoute.WIRED_HEADSET
        )
        for ((endpointType, route) in pairs) {
            assertEquals(route, mapTelecomEndpointTypeToRoute(endpointType))
            assertEquals(endpointType, mapRouteToTelecomEndpointType(route))
        }
        assertNull(mapTelecomEndpointTypeToRoute(TelecomEndpointType.UNKNOWN))
        assertNull(mapTelecomEndpointTypeToRoute(TelecomEndpointType.STREAMING))
    }

    @Test
    fun buildTelecomAddressUsesTelForDigitsAndSipForJidFallback() {
        assertEquals(
            "tel:+15551234567",
            buildTelecomAddressString(phoneDigits = "+1 (555) 123-4567", peerJid = "15551234567@s.whatsapp.net")
        )
        assertEquals(
            "sip:120363012345678901@wupp.local",
            buildTelecomAddressString(phoneDigits = "", peerJid = "120363012345678901@g.us")
        )
        assertEquals(
            "sip:peer@wupp.local",
            buildTelecomAddressString(phoneDigits = "", peerJid = "@s.whatsapp.net")
        )
    }

    @Test
    fun resolveDisconnectCauseMapsLocalAndRemoteReasonsAccurately() {
        assertEquals(
            DisconnectCause.REJECTED,
            resolveTelecomDisconnectCause(reason = "local", wasAnswered = false, wasIncoming = true)
        )
        assertEquals(
            DisconnectCause.LOCAL,
            resolveTelecomDisconnectCause(reason = "local", wasAnswered = true, wasIncoming = true)
        )
        assertEquals(
            DisconnectCause.LOCAL,
            resolveTelecomDisconnectCause(reason = "local", wasAnswered = false, wasIncoming = false)
        )
        assertEquals(
            DisconnectCause.REJECTED,
            resolveTelecomDisconnectCause(reason = "declined", wasAnswered = false, wasIncoming = false)
        )
        assertEquals(
            DisconnectCause.BUSY,
            resolveTelecomDisconnectCause(reason = "busy", wasAnswered = false, wasIncoming = false)
        )
        assertEquals(
            DisconnectCause.MISSED,
            resolveTelecomDisconnectCause(reason = "timeout", wasAnswered = false, wasIncoming = true)
        )
        assertEquals(
            DisconnectCause.ANSWERED_ELSEWHERE,
            resolveTelecomDisconnectCause(reason = "answered_elsewhere", wasAnswered = false, wasIncoming = true)
        )
        assertEquals(
            DisconnectCause.ERROR,
            resolveTelecomDisconnectCause(reason = "error", wasAnswered = false, wasIncoming = false)
        )
        assertEquals(
            DisconnectCause.REMOTE,
            resolveTelecomDisconnectCause(reason = "terminated", wasAnswered = true, wasIncoming = true)
        )
    }
}

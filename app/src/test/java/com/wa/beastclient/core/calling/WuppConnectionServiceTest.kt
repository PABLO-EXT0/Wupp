package com.wa.beastclient.core.calling

import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.telecom.CallAudioState
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Wupp's own call service: volume or power silences a ringing call, like in WhatsApp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WuppConnectionServiceTest {

    private var silenced = 0
    private val answers = mutableListOf<Boolean>()
    private var remoteEnds = 0
    private val sessionStates = mutableListOf<Boolean>()

    private val coordinator = TelecomCallCoordinator(
        context = RuntimeEnvironment.getApplication(),
        onRemoteAnswer = { answers += it },
        onRemoteDisconnect = { remoteEnds++ },
        onEndpointsChanged = { _, _ -> },
        onSessionActiveChanged = { sessionStates += it },
        onSilenceRequested = { silenced++ }
    )

    private fun ringing(id: Long = 7L, video: Boolean = false): WuppConnection {
        coordinator.track(
            TelecomCallCoordinator.PendingCall(id, "Essa", Uri.parse("tel:+15551234567"), incoming = true, isVideo = video)
        )
        return coordinator.createConnection(id) as WuppConnection
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun volumeOrPowerWhileRingingSilencesTheRing() {
        val conn = ringing()
        assertEquals(Connection.STATE_RINGING, conn.state)
        assertEquals(listOf(true), sessionStates)
        conn.onSilence()
        assertEquals(1, silenced)
        // The call keeps ringing on screen: still not answered or ended.
        assertEquals(0, remoteEnds)
        assertEquals(Connection.STATE_RINGING, conn.state)
    }

    @Test
    fun aSilenceAfterTheCallEndedIsIgnored() {
        val conn = ringing()
        coordinator.disconnect(android.telecom.DisconnectCause.REMOTE)
        idleMain()
        assertEquals(Connection.STATE_DISCONNECTED, conn.state)
        conn.onSilence()
        assertEquals(0, silenced)
    }

    @Test
    fun aHeadsetOrWatchCanAnswerAndHangUp() {
        val conn = ringing()
        conn.onAnswer(VideoProfile.STATE_AUDIO_ONLY)
        assertEquals(listOf(false), answers)
        conn.onDisconnect()
        assertEquals(1, remoteEnds)
        assertEquals(Connection.STATE_DISCONNECTED, conn.state)
        assertEquals(listOf(true, false), sessionStates)
        // Wupp ending its side afterwards changes nothing more.
        coordinator.disconnect(android.telecom.DisconnectCause.LOCAL)
        assertEquals(listOf(true, false), sessionStates)
    }

    @Test
    fun answeredInWuppBeforeAndroidWasReady() {
        coordinator.track(
            TelecomCallCoordinator.PendingCall(9L, "Essa", Uri.parse("tel:+15551234567"), incoming = true, isVideo = true)
        )
        coordinator.markAnswered(isVideo = true)
        val conn = coordinator.createConnection(9L) as WuppConnection
        idleMain()
        assertEquals(Connection.STATE_ACTIVE, conn.state)
        assertEquals(VideoProfile.STATE_BIDIRECTIONAL, conn.videoState)
    }

    @Test
    fun aCallThatAlreadyEndedGetsNoConnection() {
        coordinator.track(
            TelecomCallCoordinator.PendingCall(11L, "Essa", Uri.parse("tel:+1555"), incoming = true, isVideo = false)
        )
        coordinator.disconnect(android.telecom.DisconnectCause.REMOTE)
        assertNull(coordinator.createConnection(11L))
    }

    @Test
    fun onlyTheCurrentCallGetsAConnection() {
        coordinator.track(
            TelecomCallCoordinator.PendingCall(12L, "Essa", Uri.parse("tel:+1555"), incoming = false, isVideo = false)
        )
        assertNull(coordinator.createConnection(5L))
        // A phone that dropped the id still gets the current call.
        val conn = coordinator.createConnection(-1L)
        assertNotNull(conn)
        assertEquals(Connection.STATE_DIALING, conn!!.state)
        // Never two connections for one call.
        assertNull(coordinator.createConnection(12L))
    }

    @Test
    fun theCallIdIsFoundWhereverThePhonePutIt() {
        val handle = TelecomCallCoordinator.phoneAccountHandle(RuntimeEnvironment.getApplication())
        val uri = Uri.parse("tel:+1555")
        val top = Bundle().apply { putLong(TelecomCallCoordinator.EXTRA_SESSION_ID, 3L) }
        assertEquals(3L, callSessionIdOf(ConnectionRequest(handle, uri, top)))
        val nested = Bundle().apply {
            putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, Bundle().apply { putLong(TelecomCallCoordinator.EXTRA_SESSION_ID, 4L) })
        }
        assertEquals(4L, callSessionIdOf(ConnectionRequest(handle, uri, nested)))
        assertEquals(-1L, callSessionIdOf(ConnectionRequest(handle, uri, Bundle())))
        assertEquals(-1L, callSessionIdOf(null))
    }

    @Test
    fun olderAndroidAudioRoutesMapBothWays() {
        val mask = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER or CallAudioState.ROUTE_BLUETOOTH
        assertEquals(
            setOf(CallAudioRoute.EARPIECE, CallAudioRoute.SPEAKER, CallAudioRoute.BLUETOOTH),
            routesFromMask(mask)
        )
        for (route in CallAudioRoute.entries) {
            assertSame(route, routeFromAudioState(audioStateRouteFor(route)))
        }
        assertNull(routeFromAudioState(0))
    }
}

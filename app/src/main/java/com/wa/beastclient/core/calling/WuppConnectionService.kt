package com.wa.beastclient.core.calling

import android.os.Build
import android.os.OutcomeReceiver
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.concurrent.Executor

/**
 * Wupp's own call service: Android asks it for the connection of each Wupp call that
 * [TelecomCallCoordinator] registers. A self-managed service like WhatsApp's, so Wupp hears
 * Android's "silence" request when volume or power is pressed while a call rings.
 */
class WuppConnectionService : ConnectionService() {

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection = create(request)

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection = create(request)

    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        TelecomCallCoordinator.instance?.onConnectionFailed(callSessionIdOf(request))
    }

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        TelecomCallCoordinator.instance?.onConnectionFailed(callSessionIdOf(request))
    }

    private fun create(request: ConnectionRequest?): Connection {
        val connection = runCatching {
            TelecomCallCoordinator.instance?.createConnection(callSessionIdOf(request))
        }.onFailure { Log.w(TAG, "Couldn't build the call connection: ${it.message}") }.getOrNull()
        // A call that already ended (or isn't Wupp's current one) is turned down right away.
        return connection ?: Connection.createFailedConnection(DisconnectCause(DisconnectCause.LOCAL))
    }

    private companion object {
        const val TAG = "WuppConnectionService"
    }
}

/** The Wupp call id sent with the call, wherever this phone put it; -1 when it's missing. */
internal fun callSessionIdOf(request: ConnectionRequest?): Long {
    val extras = request?.extras ?: return -1L
    extras.getLong(TelecomCallCoordinator.EXTRA_SESSION_ID, -1L).takeIf { it > 0L }?.let { return it }
    for (key in listOf(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS)) {
        extras.getBundle(key)?.getLong(TelecomCallCoordinator.EXTRA_SESSION_ID, -1L)
            ?.takeIf { it > 0L }
            ?.let { return it }
    }
    return -1L
}

/** One Wupp call as Android sees it. Its events go to [TelecomCallCoordinator]. */
internal class WuppConnection(
    private val coordinator: TelecomCallCoordinator,
    private val sessionId: Long
) : Connection() {

    /** Audio routes Android offers for this call right now. */
    @Volatile
    var availableRoutes: Set<CallAudioRoute> = emptySet()
        private set

    /** Android 14+: the endpoints behind [availableRoutes]. Kept untyped for older Android. */
    @Volatile
    private var endpoints: List<Any> = emptyList()

    private var finished = false

    // ---- From Android: headsets, watches, cars, the system ----

    override fun onAnswer(videoState: Int) {
        coordinator.onConnectionAnswered(sessionId, VideoProfile.isVideo(videoState))
    }

    override fun onAnswer() {
        onAnswer(VideoProfile.STATE_AUDIO_ONLY)
    }

    override fun onReject() {
        coordinator.onConnectionEnded(sessionId, this, DisconnectCause.REJECTED)
    }

    override fun onReject(rejectReason: Int) {
        onReject()
    }

    override fun onReject(replyMessage: String?) {
        onReject()
    }

    override fun onDisconnect() {
        coordinator.onConnectionEnded(sessionId, this, DisconnectCause.LOCAL)
    }

    override fun onAbort() {
        coordinator.onConnectionEnded(sessionId, this, DisconnectCause.LOCAL)
    }

    /** Volume or power pressed while the call rings: stop the ringtone, keep the call. */
    override fun onSilence() {
        coordinator.onConnectionSilence(sessionId)
    }

    /** A phone call came in on top: Wupp's call waits, like WhatsApp's does. */
    override fun onHold() {
        setOnHold()
    }

    override fun onUnhold() {
        setActive()
    }

    @Deprecated("Android 14+ uses onCallEndpointChanged")
    override fun onCallAudioStateChanged(state: CallAudioState?) {
        if (state == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val routes = routesFromMask(state.supportedRouteMask)
        availableRoutes = routes
        coordinator.onConnectionRoutes(sessionId, routes, routeFromAudioState(state.route))
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        endpoints = availableEndpoints
        val routes = availableEndpoints.mapNotNull { mapTelecomEndpointTypeToRoute(it.endpointType) }.toSet()
        availableRoutes = routes
        coordinator.onConnectionRoutes(sessionId, routes, currentRoute)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        currentRoute = mapTelecomEndpointTypeToRoute(callEndpoint.endpointType)
        coordinator.onConnectionRoutes(sessionId, availableRoutes, currentRoute)
    }

    @Volatile
    private var currentRoute: CallAudioRoute? = null

    // ---- From Wupp (main thread) ----

    fun answerLocally(isVideo: Boolean) {
        if (finished) return
        videoState = if (isVideo) VideoProfile.STATE_BIDIRECTIONAL else VideoProfile.STATE_AUDIO_ONLY
        setActive()
    }

    fun markActive() {
        if (finished) return
        setActive()
    }

    fun requestRoute(route: CallAudioRoute) {
        if (finished) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            EndpointRequests.request(this, endpoints, route)
        } else {
            @Suppress("DEPRECATION")
            setAudioRoute(audioStateRouteFor(route))
        }
    }

    fun finish(cause: DisconnectCause) {
        if (finished) return
        finished = true
        runCatching {
            setDisconnected(cause)
            destroy()
        }
    }
}

/** Android 14+ endpoint switching, kept apart so older phones never load these classes. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private object EndpointRequests {
    private val direct = Executor { it.run() }

    fun request(connection: Connection, endpoints: List<Any>, route: CallAudioRoute) {
        val wanted = mapRouteToTelecomEndpointType(route)
        val target = endpoints.filterIsInstance<CallEndpoint>().firstOrNull { it.endpointType == wanted } ?: return
        connection.requestCallEndpointChange(
            target,
            direct,
            object : OutcomeReceiver<Void, CallEndpointException> {
                override fun onResult(result: Void?) = Unit
                override fun onError(error: CallEndpointException) {
                    Log.w("WuppConnection", "Audio route change to $route failed: ${error.code}")
                }
            }
        )
    }
}

/** Routes in an older Android `CallAudioState` route mask. */
internal fun routesFromMask(mask: Int): Set<CallAudioRoute> = buildSet {
    if (mask and CallAudioState.ROUTE_EARPIECE != 0) add(CallAudioRoute.EARPIECE)
    if (mask and CallAudioState.ROUTE_SPEAKER != 0) add(CallAudioRoute.SPEAKER)
    if (mask and CallAudioState.ROUTE_BLUETOOTH != 0) add(CallAudioRoute.BLUETOOTH)
    if (mask and CallAudioState.ROUTE_WIRED_HEADSET != 0) add(CallAudioRoute.WIRED_HEADSET)
}

internal fun routeFromAudioState(route: Int): CallAudioRoute? = when (route) {
    CallAudioState.ROUTE_EARPIECE -> CallAudioRoute.EARPIECE
    CallAudioState.ROUTE_SPEAKER -> CallAudioRoute.SPEAKER
    CallAudioState.ROUTE_BLUETOOTH -> CallAudioRoute.BLUETOOTH
    CallAudioState.ROUTE_WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
    else -> null
}

internal fun audioStateRouteFor(route: CallAudioRoute): Int = when (route) {
    CallAudioRoute.EARPIECE -> CallAudioState.ROUTE_EARPIECE
    CallAudioRoute.SPEAKER -> CallAudioState.ROUTE_SPEAKER
    CallAudioRoute.BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
    CallAudioRoute.WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
}

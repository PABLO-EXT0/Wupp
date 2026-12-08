package com.wa.beastclient.data.media

import com.wa.beastclient.core.i18n.appString

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.wa.beastclient.MainActivity
import com.wa.beastclient.R
import com.wa.beastclient.core.calling.CallPhase
import com.wa.beastclient.core.calling.CallStateManager
import com.wa.beastclient.core.service.NotificationActionReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max

data class VoiceNotePlaybackState(
    val activeMessageId: String? = null,
    val chatJid: String? = null,
    val senderLabel: String = "",
    val filePath: String? = null,
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speedIndex: Int = 0,
    val isEarpieceActive: Boolean = false
)

/**
 * Application-scoped voice note playback controller so audio survives LazyColumn item disposal
 * while scrolling, screen navigation, and app backgrounding.
 */
object VoiceNotePlaybackManager {
    private const val VOICE_CHANNEL_ID = "wa_voice_playback_channel"
    private const val VOICE_NOTIF_ID = 1049
    private const val EARPIECE_REWIND_MS = 500L
    private const val PROXIMITY_WAKE_LOCK_TIMEOUT_MS = 10L * 60L * 1000L
    internal val PLAYBACK_SPEEDS = listOf(1.0f, 1.5f, 2.0f)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(VoiceNotePlaybackState())
    val state: StateFlow<VoiceNotePlaybackState> = _state.asStateFlow()

    private var appContext: Context? = null
    private var exoPlayer: ExoPlayer? = null
    private var tickerJob: Job? = null
    private var channelCreated = false

    private var proximityRegistered = false
    private var isNearEar = false
    private var isEarpieceRouted = false
    private var proximityWakeLock: PowerManager.WakeLock? = null
    private var proximitySensorListener: SensorEventListener? = null

    private fun mediaAudioAttributes(): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

    private fun earpieceAudioAttributes(): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(C.USAGE_VOICE_COMMUNICATION)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val player = exoPlayer ?: return
            val dur = resolveDurationMs(player)
            val pos = player.currentPosition.coerceAtLeast(0L)
            _state.value = _state.value.copy(
                isPlaying = isPlaying,
                isEnded = if (isPlaying) false else _state.value.isEnded,
                currentPositionMs = pos,
                durationMs = dur
            )
            if (isPlaying) {
                startTicker()
                appContext?.let { startProximityMonitoring(it) }
            } else {
                stopTicker()
                // A short buffering stop (the rewind when the phone reaches your ear) is not a
                // pause. Ending the ear mode there looped: speaker, sensor again, rewind again, so
                // a note held to the ear never really played. Only a real pause or end ends it.
                if (!keepsEarMode(player.playWhenReady, player.playbackState)) {
                    appContext?.let { stopProximityMonitoringAndRestoreAudio(it) }
                }
            }
            appContext?.let { updatePlaybackNotification(it) }
        }

        /**
         * #561: switching to the earpiece's call stream can fail on some phones. Without this the
         * player sat stopped with an error and every later tap on play did nothing until Wupp was
         * restarted. Go back to the loudspeaker stream and stay paused where it was; the next tap
         * on play prepares the player again (see [resume]). Not here, so a broken file can't loop.
         */
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val player = exoPlayer ?: return
            val pos = player.currentPosition.coerceAtLeast(0L)
            stopTicker()
            appContext?.let { stopProximityMonitoringAndRestoreAudio(it) }
            runCatching { player.playWhenReady = false }
            _state.value = _state.value.copy(
                isPlaying = false,
                currentPositionMs = pos,
                isEarpieceActive = false
            )
            appContext?.let { updatePlaybackNotification(it) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer ?: return
            if (playbackState == Player.STATE_READY) {
                val dur = resolveDurationMs(player)
                _state.value = _state.value.copy(durationMs = dur)
            } else if (playbackState == Player.STATE_ENDED) {
                stopTicker()
                appContext?.let { stopProximityMonitoringAndRestoreAudio(it) }
                player.playWhenReady = false
                player.seekTo(0L)
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isEnded = true,
                    currentPositionMs = 0L,
                    durationMs = resolveDurationMs(player),
                    isEarpieceActive = false
                )
                appContext?.let { cancelPlaybackNotification(it) }
            }
        }
    }

    private fun ensurePlayer(context: Context): ExoPlayer {
        val ctx = context.applicationContext
        appContext = ctx
        exoPlayer?.let { return it }
        return ExoPlayer.Builder(ctx)
            .setAudioAttributes(mediaAudioAttributes(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also { player ->
                player.addListener(playerListener)
                exoPlayer = player
            }
    }

    private fun resolveDurationMs(player: ExoPlayer): Long {
        val playerDur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        return max(_state.value.durationMs, playerDur)
    }

    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (true) {
                val player = exoPlayer ?: break
                if (!player.isPlaying) break
                val dur = resolveDurationMs(player)
                val pos = player.currentPosition.coerceAtLeast(0L)
                _state.value = _state.value.copy(
                    currentPositionMs = pos,
                    durationMs = dur
                )
                delay(40L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    /**
     * Toggles play/pause for [messageId], or switches playback to [filePath] if another note was active.
     * Returns true when playback started/resumed, false when paused or file missing.
     */
    fun togglePlayPause(
        context: Context,
        messageId: String,
        chatJid: String,
        senderLabel: String,
        filePath: String,
        durationHintSec: Int = 0,
        initialSeekFraction: Float = 0f,
        onStartedPlaying: (() -> Unit)? = null
    ) {
        val file = File(filePath)
        if (!file.exists() || file.length() <= 0L) return
        val ctx = context.applicationContext
        scope.launch {
            val player = ensurePlayer(ctx)
            val current = _state.value
            if (current.activeMessageId == messageId && current.filePath == filePath) {
                if (player.isPlaying) {
                    player.pause()
                } else {
                    resume(player, current.speedIndex)
                    onStartedPlaying?.invoke()
                }
            } else {
                startNewTrack(
                    ctx = ctx,
                    player = player,
                    messageId = messageId,
                    chatJid = chatJid,
                    senderLabel = senderLabel,
                    file = file,
                    durationHintSec = durationHintSec,
                    initialSeekFraction = initialSeekFraction
                )
                onStartedPlaying?.invoke()
            }
        }
    }

    fun play(
        context: Context,
        messageId: String,
        chatJid: String,
        senderLabel: String,
        filePath: String,
        durationHintSec: Int = 0,
        initialSeekFraction: Float = 0f
    ) {
        val file = File(filePath)
        if (!file.exists() || file.length() <= 0L) return
        val ctx = context.applicationContext
        scope.launch {
            val player = ensurePlayer(ctx)
            val current = _state.value
            if (current.activeMessageId == messageId && current.filePath == filePath) {
                if (!player.isPlaying) {
                    resume(player, current.speedIndex)
                }
            } else {
                startNewTrack(
                    ctx = ctx,
                    player = player,
                    messageId = messageId,
                    chatJid = chatJid,
                    senderLabel = senderLabel,
                    file = file,
                    durationHintSec = durationHintSec,
                    initialSeekFraction = initialSeekFraction
                )
            }
        }
    }

    private fun startNewTrack(
        ctx: Context,
        player: ExoPlayer,
        messageId: String,
        chatJid: String,
        senderLabel: String,
        file: File,
        durationHintSec: Int,
        initialSeekFraction: Float
    ) {
        val hintMs = durationHintSec.coerceAtLeast(0) * 1000L
        val speedIdx = _state.value.speedIndex
        val startPosMs = computeSeekPositionMs(initialSeekFraction, hintMs)
        _state.value = VoiceNotePlaybackState(
            activeMessageId = messageId,
            chatJid = chatJid,
            senderLabel = senderLabel,
            filePath = file.absolutePath,
            isPlaying = true,
            isEnded = false,
            currentPositionMs = startPosMs,
            durationMs = hintMs,
            speedIndex = speedIdx
        )
        player.stop()
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.playbackParameters = PlaybackParameters(speedForIndex(speedIdx))
        player.prepare()
        if (startPosMs > 0L) {
            player.seekTo(startPosMs)
        }
        player.play()
        updatePlaybackNotification(ctx)
    }

    fun seekToFraction(messageId: String, fraction: Float) {
        scope.launch {
            val player = exoPlayer ?: return@launch
            if (_state.value.activeMessageId != messageId) return@launch
            val dur = resolveDurationMs(player)
            if (dur <= 0L) return@launch
            val targetMs = computeSeekPositionMs(fraction, dur)
            player.seekTo(targetMs)
            _state.value = _state.value.copy(
                currentPositionMs = targetMs,
                durationMs = dur,
                isEnded = false
            )
        }
    }

    fun cycleSpeed() {
        scope.launch {
            val nextIdx = nextSpeedIndex(_state.value.speedIndex)
            _state.value = _state.value.copy(speedIndex = nextIdx)
            exoPlayer?.playbackParameters = PlaybackParameters(speedForIndex(nextIdx))
            appContext?.let {
                if (_state.value.activeMessageId != null) {
                    updatePlaybackNotification(it)
                }
            }
        }
    }

    fun toggleCurrentPlayPause(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        scope.launch {
            val player = exoPlayer ?: return@launch
            val current = _state.value
            if (current.activeMessageId == null) return@launch
            if (player.isPlaying) {
                player.pause()
            } else {
                resume(player, current.speedIndex)
            }
        }
    }

    /**
     * Plays the current note again. Recovers from the states that used to make the play button
     * do nothing (#561): a player stopped by an error needs prepare(), and one that still wants to
     * play but is held back (lost audio focus while on the earpiece) needs a fresh start.
     */
    private fun resume(player: ExoPlayer, speedIndex: Int) {
        if (player.playWhenReady && !player.isPlaying) {
            player.pause()
            appContext?.let { stopProximityMonitoringAndRestoreAudio(it) }
        }
        when (player.playbackState) {
            Player.STATE_IDLE -> if (player.mediaItemCount > 0) player.prepare()
            Player.STATE_ENDED -> player.seekTo(0L)
        }
        player.playbackParameters = PlaybackParameters(speedForIndex(speedIndex))
        player.play()
    }

    fun stop(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        scope.launch {
            stopTicker()
            stopProximityMonitoringAndRestoreAudio(ctx)
            exoPlayer?.stop()
            _state.value = VoiceNotePlaybackState(speedIndex = _state.value.speedIndex)
            cancelPlaybackNotification(ctx)
        }
    }

    private fun isVoipCallActive(): Boolean =
        runCatching { CallStateManager.uiState.value.phase != CallPhase.IDLE }.getOrDefault(false)

    private fun hasExternalAudioOutput(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val types = IntArray(outputs.size) { outputs[it].type }
        return hasExternalAudioOutputDeviceTypes(types)
    }

    private fun startProximityMonitoring(context: Context) {
        if (proximityRegistered || isVoipCallActive()) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return
        val maxRange = sensor.maximumRange

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type != Sensor.TYPE_PROXIMITY) return
                val dist = event.values.firstOrNull() ?: return
                val near = isProximityNear(dist, maxRange)
                scope.launch {
                    handleProximityChanged(context, near)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val registered = runCatching {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }.getOrDefault(false)
        if (registered) {
            proximitySensorListener = listener
            proximityRegistered = true
            isNearEar = false
        }
    }

    private fun handleProximityChanged(context: Context, near: Boolean) {
        val player = exoPlayer ?: return
        // playWhenReady, not isPlaying: a note still buffering after a rewind is playing too.
        if (!keepsEarMode(player.playWhenReady, player.playbackState) || isVoipCallActive()) return
        if (hasExternalAudioOutput(context)) {
            if (isEarpieceRouted) {
                restoreSpeakerAudioRouting(context)
            }
            return
        }
        if (near == isNearEar) return
        isNearEar = near

        if (near) {
            routeToEarpiece(context, player)
        } else if (isEarpieceRouted) {
            // Pause on lowering the phone so private voice notes never blast from loudspeaker.
            player.pause()
        }
    }

    @Suppress("DEPRECATION")
    private fun routeToEarpiece(context: Context, player: ExoPlayer) {
        if (isEarpieceRouted || isVoipCallActive()) return
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        // Off the main thread: the audio service can take seconds to answer (#459).
        com.wa.beastclient.core.audio.AudioServiceThread.post {
            runCatching {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val earpiece = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                    if (earpiece != null) {
                        am.setCommunicationDevice(earpiece)
                    } else {
                        am.isSpeakerphoneOn = false
                    }
                } else {
                    am.isSpeakerphoneOn = false
                }
            }
        }
        runCatching {
            // Keep the focus we already hold. Asking again for a call-type stream can be refused
            // while the phone is in communication mode, which silently held playback back (#561).
            player.setAudioAttributes(earpieceAudioAttributes(), false)
            val rewindMs = computeEarpieceRewindPositionMs(player.currentPosition, EARPIECE_REWIND_MS)
            player.seekTo(rewindMs)
        }
        acquireProximityWakeLock(context)
        isEarpieceRouted = true
        _state.value = _state.value.copy(isEarpieceActive = true)
    }

    @Suppress("DEPRECATION")
    private fun restoreSpeakerAudioRouting(context: Context) {
        releaseProximityWakeLock()
        if (!isEarpieceRouted) return
        isEarpieceRouted = false
        if (!isVoipCallActive()) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null) {
                com.wa.beastclient.core.audio.AudioServiceThread.post {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            am.clearCommunicationDevice()
                        }
                        am.isSpeakerphoneOn = false
                        am.mode = AudioManager.MODE_NORMAL
                    }
                }
            }
        }
        runCatching {
            exoPlayer?.setAudioAttributes(mediaAudioAttributes(), true)
        }
        _state.value = _state.value.copy(isEarpieceActive = false)
    }

    private fun stopProximityMonitoringAndRestoreAudio(context: Context) {
        if (proximityRegistered) {
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val listener = proximitySensorListener
            if (sm != null && listener != null) {
                runCatching { sm.unregisterListener(listener) }
            }
            proximitySensorListener = null
            proximityRegistered = false
        }
        isNearEar = false
        restoreSpeakerAudioRouting(context)
    }

    private fun acquireProximityWakeLock(context: Context) {
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
            val lock = proximityWakeLock ?: pm.newWakeLock(
                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                "Wupp:VoiceNoteProximityLock"
            ).apply {
                setReferenceCounted(false)
                proximityWakeLock = this
            }
            if (!lock.isHeld) {
                lock.acquire(PROXIMITY_WAKE_LOCK_TIMEOUT_MS)
            }
        }
    }

    private fun releaseProximityWakeLock() {
        runCatching {
            val lock = proximityWakeLock
            if (lock != null && lock.isHeld) {
                lock.release()
            }
        }
    }

    private fun ensureChannel(context: Context) {
        if (channelCreated || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val ch = NotificationChannel(
            VOICE_CHANNEL_ID,
            appString(R.string.voice_note_playback_voice_note_playback),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = appString(R.string.voice_note_playback_controls_for_voice_note_background_playback)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
        channelCreated = true
    }

    private fun updatePlaybackNotification(context: Context) {
        val current = _state.value
        if (current.activeMessageId == null || current.isEnded) {
            cancelPlaybackNotification(context)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            ensureChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                VOICE_NOTIF_ID,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val toggleIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_VOICE_TOGGLE_PAUSE
            }
            val togglePi = PendingIntent.getBroadcast(
                context,
                VOICE_NOTIF_ID + 1,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val stopIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_VOICE_STOP
            }
            val stopPi = PendingIntent.getBroadcast(
                context,
                VOICE_NOTIF_ID + 2,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val speedLabel = when (current.speedIndex) {
                1 -> "1.5×"
                2 -> "2×"
                else -> "1×"
            }
            val shownSec = (current.currentPositionMs / 1000L).toInt().coerceAtLeast(0)
            val totalSec = (current.durationMs / 1000L).toInt().coerceAtLeast(shownSec)
            val timeText = "%d:%02d / %d:%02d".format(
                shownSec / 60, shownSec % 60,
                totalSec / 60, totalSec % 60
            )
            val statusLine = if (current.isPlaying) {
                appString(R.string.voice_note_playback_playing, speedLabel, timeText)
            } else {
                appString(R.string.voice_note_playback_paused, timeText)
            }
            val title = if (current.senderLabel.isNotBlank()) {
                appString(R.string.voice_note_playback_voice_note_2, current.senderLabel)
            } else {
                appString(R.string.voice_note_playback_voice_note)
            }

            val notif = NotificationCompat.Builder(context, VOICE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_wupp)
                .setContentTitle(title)
                .setContentText(statusLine)
                .setContentIntent(openAppPi)
                .setOngoing(current.isPlaying)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(
                    0,
                    if (current.isPlaying) appString(R.string.full_screen_media_viewer_pause) else appString(R.string.full_screen_media_viewer_play),
                    togglePi
                )
                .addAction(0, appString(R.string.voice_note_playback_stop), stopPi)
                .build()
            nm.notify(VOICE_NOTIF_ID, notif)
        }
    }

    private fun cancelPlaybackNotification(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(VOICE_NOTIF_ID)
        }
    }

    internal fun nextSpeedIndex(currentIndex: Int): Int =
        (currentIndex + 1) % PLAYBACK_SPEEDS.size

    internal fun speedForIndex(index: Int): Float =
        PLAYBACK_SPEEDS.getOrElse(index) { 1.0f }

    internal fun computePlaybackFraction(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.coerceAtLeast(0L).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    internal fun computeSeekPositionMs(fraction: Float, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return (durationMs * fraction.coerceIn(0f, 1f)).toLong().coerceIn(0L, durationMs)
    }

    /**
     * True while the note is meant to be playing: started and not paused, stopped or finished.
     * Buffering counts, so the ear mode survives its own rewind.
     */
    internal fun keepsEarMode(playWhenReady: Boolean, playbackState: Int): Boolean =
        playWhenReady && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED

    internal fun isProximityNear(distanceCm: Float, maxRangeCm: Float): Boolean {
        if (maxRangeCm <= 0f || distanceCm < 0f) return false
        val threshold = minOf(maxRangeCm, 5.0f)
        return distanceCm < threshold && distanceCm < maxRangeCm
    }

    internal fun hasExternalAudioOutputDeviceTypes(outputDeviceTypes: IntArray): Boolean {
        for (type in outputDeviceTypes) {
            when (type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                23, // AudioDeviceInfo.TYPE_HEARING_AID (API 28+)
                26, // AudioDeviceInfo.TYPE_BLE_HEADSET (API 31+)
                27  // AudioDeviceInfo.TYPE_BLE_SPEAKER (API 31+)
                -> return true
            }
        }
        return false
    }

    internal fun computeEarpieceRewindPositionMs(
        currentPosMs: Long,
        rewindMs: Long = EARPIECE_REWIND_MS
    ): Long = (currentPosMs - rewindMs.coerceAtLeast(0L)).coerceAtLeast(0L)
}

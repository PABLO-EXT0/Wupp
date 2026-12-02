package com.wa.beastclient.data.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Plays the sound attached to a sticker (#403). One sticker at a time, once per tap, like the
 * official app. It takes audio focus, so a playing voice note or other media pauses, and it
 * stops if something else takes focus. Plays only files already on the phone.
 *
 * Call from the main thread (Compose click handlers and effects).
 */
object StickerSoundPlayer {
    private val _playingId = MutableStateFlow<String?>(null)

    /** The sticker message id whose sound is playing, or null. */
    val playingId: StateFlow<String?> = _playingId.asStateFlow()

    private var player: ExoPlayer? = null

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) stop()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Lost audio focus or was paused by the system.
            val p = player ?: return
            if (!isPlaying && !p.playWhenReady) stop()
        }

        override fun onPlayerError(error: PlaybackException) {
            stop()
        }
    }

    private fun ensurePlayer(context: Context): ExoPlayer =
        player ?: ExoPlayer.Builder(context.applicationContext)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SONIFICATION)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .build()
            .also {
                it.addListener(listener)
                player = it
            }

    /** Plays [path] for [stickerId], replacing any sticker sound already playing. */
    fun play(context: Context, stickerId: String, path: String): Boolean {
        val file = File(path)
        if (stickerId.isBlank() || !file.exists() || file.length() <= 0L) return false
        val p = ensurePlayer(context)
        p.stop()
        p.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        p.prepare()
        p.playWhenReady = true
        _playingId.value = stickerId
        return true
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Stops playback and frees the player. Safe to call at any time, including from the
     * player's own callbacks: the release happens on the next main-thread turn.
     */
    fun stop() {
        _playingId.value = null
        val p = player ?: return
        player = null
        p.removeListener(listener)
        p.playWhenReady = false
        mainHandler.post { p.release() }
    }

    /** Stops only if [stickerId] is the one playing (for example when its bubble leaves the screen). */
    fun stopIfPlaying(stickerId: String) {
        if (_playingId.value == stickerId) stop()
    }
}

package com.wa.beastclient.ui.camera

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.wa.beastclient.R
import com.wa.beastclient.core.i18n.appString
import com.wa.beastclient.domain.security.AppLockManager
import com.wa.beastclient.domain.stealth.StealthMatrixManager
import java.io.File

/** Open request for the in-app camera: -1 closed, 0 photo first, 1 video first. */
private const val CLOSED = -1

/**
 * One way to open the camera from anywhere in the app. Uses Wupp's own camera unless the user
 * turned that off, in which case the phone's camera app opens like before.
 *
 * Put [WuppCameraHost] for the same launcher somewhere in the screen so the in-app camera can show.
 */
@Stable
class WuppCameraLauncher internal constructor(
    internal val allowVideo: Boolean,
    internal val maxPickItems: Int,
    private val openState: MutableIntState,
    private val openImpl: (video: Boolean) -> Unit,
    internal val launchSystemCamera: (video: Boolean) -> Unit,
    internal val deliver: (List<CapturedMedia>) -> Unit
) {
    internal val openRequest: Int get() = openState.intValue

    internal fun close() {
        openState.intValue = CLOSED
    }

    /** Opens the camera. With [startWithVideo] it starts in video mode (hold-to-record shortcut). */
    fun open(startWithVideo: Boolean = false) = openImpl(startWithVideo && allowVideo)
}

/**
 * @param allowVideo offer video recording (hold the shutter, or the Video tab).
 * @param maxPickItems how many items the gallery button and the recent strip may return.
 * @param onCaptured gets the photos and videos, as content URIs with their MIME types.
 */
@Composable
fun rememberWuppCameraLauncher(
    allowVideo: Boolean = true,
    maxPickItems: Int = 10,
    onCaptured: (List<CapturedMedia>) -> Unit
): WuppCameraLauncher {
    val context = LocalContext.current
    val latestOnCaptured by rememberUpdatedState(onCaptured)
    // Survives activity recreation (language or theme change while the camera is open).
    val openState = rememberSaveable { mutableIntStateOf(CLOSED) }
    // The phone's camera app can push Wupp out of memory, so remember where its file goes.
    var pendingSystemUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSystemFile by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingVideo by rememberSaveable { mutableStateOf(false) }

    val systemPhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingSystemUri?.let(Uri::parse)
        val file = pendingSystemFile?.let(::File)
        pendingSystemUri = null
        pendingSystemFile = null
        if (saved && uri != null) {
            latestOnCaptured(listOf(CapturedMedia(uri, "image/jpeg")))
        } else {
            runCatching { file?.takeIf { it.length() == 0L }?.delete() }
        }
    }
    val systemVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { saved ->
        val uri = pendingSystemUri?.let(Uri::parse)
        val file = pendingSystemFile?.let(::File)
        pendingSystemUri = null
        pendingSystemFile = null
        // Some camera apps save the clip but report "cancelled", so trust a non-empty file too.
        val hasClip = saved || (file != null && file.exists() && file.length() > 0L)
        if (hasClip && uri != null) {
            latestOnCaptured(listOf(CapturedMedia(uri, "video/mp4")))
        } else {
            runCatching { file?.delete() }
        }
    }

    val launchSystemCamera: (Boolean) -> Unit = remember(context) {
        { video ->
            runCatching {
                val file = if (video) CameraCaptureFiles.newVideoFile(context) else CameraCaptureFiles.newPhotoFile(context)
                val uri = CameraCaptureFiles.uriFor(context, file)
                pendingSystemUri = uri.toString()
                pendingSystemFile = file.absolutePath
                AppLockManager.suspendNextBackgroundLock()
                if (video) systemVideo.launch(uri) else systemPhoto.launch(uri)
            }.onFailure {
                pendingSystemUri = null
                pendingSystemFile = null
                Toast.makeText(context, appString(R.string.chat_unable_to_open_camera_on_this), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openAfterPermission(video: Boolean) {
        if (StealthMatrixManager.config.value.useInAppCamera) {
            openState.intValue = if (video) 1 else 0
        } else {
            launchSystemCamera(video)
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            openAfterPermission(pendingVideo)
        } else {
            Toast.makeText(context, appString(R.string.chat_camera_permission_required_to_take_photos), Toast.LENGTH_SHORT).show()
        }
    }

    return remember(context, allowVideo, maxPickItems) {
        WuppCameraLauncher(
            allowVideo = allowVideo,
            maxPickItems = maxPickItems,
            openState = openState,
            openImpl = { video ->
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) {
                    openAfterPermission(video)
                } else {
                    pendingVideo = video
                    cameraPermission.launch(Manifest.permission.CAMERA)
                }
            },
            launchSystemCamera = launchSystemCamera,
            deliver = { media -> latestOnCaptured(media) }
        )
    }
}

/** Shows the in-app camera while [launcher] is open. Place it once per screen. */
@Composable
fun WuppCameraHost(launcher: WuppCameraLauncher) {
    val request = launcher.openRequest
    if (request == CLOSED) return
    InAppCameraDialog(
        startInVideo = request == 1,
        allowVideo = launcher.allowVideo,
        maxPickItems = launcher.maxPickItems,
        onCaptured = { media ->
            launcher.close()
            launcher.deliver(media)
        },
        onUseSystemCamera = { video ->
            launcher.close()
            launcher.launchSystemCamera(video && launcher.allowVideo)
        },
        onDismiss = { launcher.close() }
    )
}

package com.wa.beastclient.ui.camera

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Flash choice shown on the camera's flash button. */
enum class CameraFlashSetting { OFF, AUTO, ON }

/** Photo is the default; Video makes a tap on the shutter start and stop a recording. */
enum class CameraCaptureMode { PHOTO, VIDEO }

/**
 * Small pure rules behind the in-app camera, kept free of Android types so they can be unit tested.
 * Flash and torch values match CameraX's ImageCapture constants.
 */
object CameraUiLogic {
    // Same values as androidx.camera.core.ImageCapture.FLASH_MODE_*.
    const val FLASH_MODE_AUTO = 0
    const val FLASH_MODE_ON = 1
    const val FLASH_MODE_OFF = 2
    const val FLASH_MODE_SCREEN = 3

    /**
     * Auto only makes sense for the back camera in photo mode. The front camera (screen flash) and
     * the video torch are simply on or off.
     */
    fun supportsAuto(isFront: Boolean, mode: CameraCaptureMode): Boolean =
        !isFront && mode == CameraCaptureMode.PHOTO

    /** What the button shows for the current camera and mode. */
    fun effectiveFlash(setting: CameraFlashSetting, isFront: Boolean, mode: CameraCaptureMode): CameraFlashSetting =
        if (setting == CameraFlashSetting.AUTO && !supportsAuto(isFront, mode)) CameraFlashSetting.OFF else setting

    /** Next value when the flash button is tapped. */
    fun nextFlash(current: CameraFlashSetting, isFront: Boolean, mode: CameraCaptureMode): CameraFlashSetting {
        val shown = effectiveFlash(current, isFront, mode)
        return if (supportsAuto(isFront, mode)) {
            when (shown) {
                CameraFlashSetting.OFF -> CameraFlashSetting.AUTO
                CameraFlashSetting.AUTO -> CameraFlashSetting.ON
                CameraFlashSetting.ON -> CameraFlashSetting.OFF
            }
        } else {
            if (shown == CameraFlashSetting.ON) CameraFlashSetting.OFF else CameraFlashSetting.ON
        }
    }

    /** Whether the flash button should be shown at all. */
    fun flashAvailable(isFront: Boolean, hasFlashUnit: Boolean, screenFlashAvailable: Boolean, mode: CameraCaptureMode): Boolean =
        if (isFront) mode == CameraCaptureMode.PHOTO && screenFlashAvailable else hasFlashUnit

    /** The ImageCapture flash mode for a photo. The front camera lights the screen instead. */
    fun imageCaptureFlashMode(
        setting: CameraFlashSetting,
        isFront: Boolean,
        hasFlashUnit: Boolean,
        screenFlashAvailable: Boolean
    ): Int {
        val shown = effectiveFlash(setting, isFront, CameraCaptureMode.PHOTO)
        if (shown == CameraFlashSetting.OFF) return FLASH_MODE_OFF
        return if (isFront) {
            if (screenFlashAvailable) FLASH_MODE_SCREEN else FLASH_MODE_OFF
        } else if (!hasFlashUnit) {
            FLASH_MODE_OFF
        } else if (shown == CameraFlashSetting.AUTO) {
            FLASH_MODE_AUTO
        } else {
            FLASH_MODE_ON
        }
    }

    /**
     * The torch lights the scene in video mode (so you can frame the shot) and while recording.
     * A photo uses the real flash instead, so the torch stays off in photo mode.
     */
    fun torchWanted(
        setting: CameraFlashSetting,
        isFront: Boolean,
        hasFlashUnit: Boolean,
        mode: CameraCaptureMode,
        isRecording: Boolean
    ): Boolean {
        if (isFront || !hasFlashUnit) return false
        if (mode != CameraCaptureMode.VIDEO && !isRecording) return false
        return setting == CameraFlashSetting.ON
    }

    /** Recording timer text: 0:07, 12:45, 1:02:03. */
    fun formatRecordingDuration(nanos: Long): String {
        val totalSeconds = (nanos.coerceAtLeast(0L) / 1_000_000_000L)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
        }
    }

    // Same values as androidx.camera.video.VideoRecordEvent.Finalize.ERROR_*.
    const val FINALIZE_ERROR_NONE = 0
    const val FINALIZE_ERROR_FILE_SIZE_LIMIT_REACHED = 2
    const val FINALIZE_ERROR_INSUFFICIENT_STORAGE = 3
    const val FINALIZE_ERROR_SOURCE_INACTIVE = 4
    const val FINALIZE_ERROR_NO_VALID_DATA = 8
    const val FINALIZE_ERROR_DURATION_LIMIT_REACHED = 9

    /**
     * Some "errors" still leave a complete, playable file: hitting the size or time limit, running
     * low on storage, or the camera closing because the app went to the background.
     */
    fun isUsableRecording(errorCode: Int, fileLength: Long): Boolean {
        if (fileLength <= 0L) return false
        return errorCode == FINALIZE_ERROR_NONE ||
            errorCode == FINALIZE_ERROR_FILE_SIZE_LIMIT_REACHED ||
            errorCode == FINALIZE_ERROR_INSUFFICIENT_STORAGE ||
            errorCode == FINALIZE_ERROR_SOURCE_INACTIVE ||
            errorCode == FINALIZE_ERROR_DURATION_LIMIT_REACHED
    }

    /** A recording shorter than this is treated as a slip of the finger and thrown away. */
    const val MIN_RECORDING_NANOS = 600_000_000L

    /**
     * Quick zoom buttons: the wide lens when the phone has one (below 1x), 1x, and 2x when the
     * camera can zoom that far.
     */
    fun zoomPresets(minRatio: Float, maxRatio: Float): List<Float> {
        if (maxRatio <= minRatio + 0.01f) return emptyList()
        val presets = mutableListOf<Float>()
        if (minRatio < 0.95f) presets += roundZoom(minRatio)
        presets += 1f
        if (maxRatio >= 2f) presets += 2f
        return if (presets.size < 2) emptyList() else presets
    }

    /** Rounds a ratio for display: 0.6, 1, 2.5, 10. */
    fun roundZoom(ratio: Float): Float =
        if (ratio < 10f) (ratio * 10f).roundToInt() / 10f else ratio.roundToInt().toFloat()

    /** Zoom button text, e.g. 0.6×, 1×, 2.5×. */
    fun formatZoom(ratio: Float): String {
        val r = roundZoom(ratio)
        val text = if (abs(r - r.roundToInt()) < 0.05f) r.roundToInt().toString() else String.format(Locale.ROOT, "%.1f", r)
        return "$text×"
    }

    /** Which quick zoom button matches the current ratio, or -1 when none does. */
    fun activePresetIndex(presets: List<Float>, current: Float): Int {
        if (presets.isEmpty()) return -1
        var best = -1
        var bestDistance = Float.MAX_VALUE
        presets.forEachIndexed { index, preset ->
            val distance = abs(preset - current)
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return if (bestDistance <= 0.08f) best else -1
    }

    /**
     * Sliding the finger up while holding the shutter zooms in, sliding back down zooms out.
     * [travelPx] is the distance that goes from no zoom to full zoom.
     */
    fun linearZoomFromDrag(startLinear: Float, dragUpPx: Float, travelPx: Float): Float {
        if (travelPx <= 0f) return startLinear.coerceIn(0f, 1f)
        return (startLinear + dragUpPx / travelPx).coerceIn(0f, 1f)
    }

    /**
     * Turns the raw sensor angle into 0, 90, 180 or 270, and only changes once the phone is clearly
     * past a corner, so the icons don't flicker at 45°.
     */
    fun snapDeviceRotation(rawDegrees: Int, previous: Int): Int {
        if (rawDegrees < 0) return previous // flat on a table: keep what we had
        val raw = ((rawDegrees % 360) + 360) % 360
        val distanceToPrevious = angularDistance(raw, previous)
        if (distanceToPrevious <= 55) return previous
        return when (raw) {
            in 45 until 135 -> 90
            in 135 until 225 -> 180
            in 225 until 315 -> 270
            else -> 0
        }
    }

    /**
     * Icon rotation for a device rotation: icons turn the opposite way so they stay upright.
     * Returns the target closest to [currentDegrees] so the animation never spins the long way.
     */
    fun iconRotationTarget(deviceRotation: Int, currentDegrees: Float): Float {
        val base = -deviceRotation.toFloat()
        var best = base
        var bestDistance = Float.MAX_VALUE
        for (turns in -2..2) {
            val candidate = base + turns * 360f
            val distance = abs(candidate - currentDegrees)
            if (distance < bestDistance) {
                bestDistance = distance
                best = candidate
            }
        }
        return best
    }

    private fun angularDistance(a: Int, b: Int): Int {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /** Camera files are copied before sending, so ones older than this are safe to delete. */
    const val STALE_CAPTURE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

    fun isStaleCapture(lastModifiedMs: Long, nowMs: Long, maxAgeMs: Long = STALE_CAPTURE_MAX_AGE_MS): Boolean =
        lastModifiedMs in 1 until nowMs && nowMs - lastModifiedMs > maxAgeMs
}

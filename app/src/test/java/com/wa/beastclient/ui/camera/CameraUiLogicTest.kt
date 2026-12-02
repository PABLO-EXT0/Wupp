package com.wa.beastclient.ui.camera

import com.wa.beastclient.ui.camera.CameraCaptureMode.PHOTO
import com.wa.beastclient.ui.camera.CameraCaptureMode.VIDEO
import com.wa.beastclient.ui.camera.CameraFlashSetting.AUTO
import com.wa.beastclient.ui.camera.CameraFlashSetting.OFF
import com.wa.beastclient.ui.camera.CameraFlashSetting.ON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraUiLogicTest {

    @Test
    fun backCameraPhotoCyclesOffAutoOn() {
        assertEquals(AUTO, CameraUiLogic.nextFlash(OFF, isFront = false, mode = PHOTO))
        assertEquals(ON, CameraUiLogic.nextFlash(AUTO, isFront = false, mode = PHOTO))
        assertEquals(OFF, CameraUiLogic.nextFlash(ON, isFront = false, mode = PHOTO))
    }

    @Test
    fun frontCameraAndVideoOnlyToggleOnAndOff() {
        assertEquals(ON, CameraUiLogic.nextFlash(OFF, isFront = true, mode = PHOTO))
        assertEquals(OFF, CameraUiLogic.nextFlash(ON, isFront = true, mode = PHOTO))
        assertEquals(ON, CameraUiLogic.nextFlash(OFF, isFront = false, mode = VIDEO))
        // Auto left over from photo mode shows as off in video mode, so one tap turns it on.
        assertEquals(OFF, CameraUiLogic.effectiveFlash(AUTO, isFront = false, mode = VIDEO))
        assertEquals(ON, CameraUiLogic.nextFlash(AUTO, isFront = false, mode = VIDEO))
    }

    @Test
    fun photoFlashModeMatchesCameraX() {
        assertEquals(CameraUiLogic.FLASH_MODE_OFF, CameraUiLogic.imageCaptureFlashMode(OFF, false, true, true))
        assertEquals(CameraUiLogic.FLASH_MODE_AUTO, CameraUiLogic.imageCaptureFlashMode(AUTO, false, true, true))
        assertEquals(CameraUiLogic.FLASH_MODE_ON, CameraUiLogic.imageCaptureFlashMode(ON, false, true, true))
        // No flash unit: never ask CameraX for a flash it can't fire.
        assertEquals(CameraUiLogic.FLASH_MODE_OFF, CameraUiLogic.imageCaptureFlashMode(ON, false, false, true))
        // Front camera lights the screen, and only when a window is available for it.
        assertEquals(CameraUiLogic.FLASH_MODE_SCREEN, CameraUiLogic.imageCaptureFlashMode(ON, true, false, true))
        assertEquals(CameraUiLogic.FLASH_MODE_OFF, CameraUiLogic.imageCaptureFlashMode(ON, true, false, false))
        assertEquals(CameraUiLogic.FLASH_MODE_OFF, CameraUiLogic.imageCaptureFlashMode(AUTO, true, false, true))
    }

    @Test
    fun torchOnlyLightsForVideo() {
        assertFalse(CameraUiLogic.torchWanted(ON, isFront = false, hasFlashUnit = true, mode = PHOTO, isRecording = false))
        assertTrue(CameraUiLogic.torchWanted(ON, isFront = false, hasFlashUnit = true, mode = VIDEO, isRecording = false))
        // Hold-to-record from photo mode still lights the clip.
        assertTrue(CameraUiLogic.torchWanted(ON, isFront = false, hasFlashUnit = true, mode = PHOTO, isRecording = true))
        assertFalse(CameraUiLogic.torchWanted(AUTO, isFront = false, hasFlashUnit = true, mode = PHOTO, isRecording = true))
        assertFalse(CameraUiLogic.torchWanted(ON, isFront = true, hasFlashUnit = false, mode = VIDEO, isRecording = true))
        assertFalse(CameraUiLogic.torchWanted(ON, isFront = false, hasFlashUnit = false, mode = VIDEO, isRecording = true))
    }

    @Test
    fun flashButtonVisibility() {
        assertTrue(CameraUiLogic.flashAvailable(isFront = false, hasFlashUnit = true, screenFlashAvailable = false, mode = VIDEO))
        assertFalse(CameraUiLogic.flashAvailable(isFront = false, hasFlashUnit = false, screenFlashAvailable = true, mode = PHOTO))
        assertTrue(CameraUiLogic.flashAvailable(isFront = true, hasFlashUnit = false, screenFlashAvailable = true, mode = PHOTO))
        assertFalse(CameraUiLogic.flashAvailable(isFront = true, hasFlashUnit = false, screenFlashAvailable = true, mode = VIDEO))
    }

    @Test
    fun recordingTimerFormat() {
        assertEquals("0:00", CameraUiLogic.formatRecordingDuration(0))
        assertEquals("0:07", CameraUiLogic.formatRecordingDuration(7_400_000_000L))
        assertEquals("12:45", CameraUiLogic.formatRecordingDuration(765_000_000_000L))
        assertEquals("1:02:03", CameraUiLogic.formatRecordingDuration(3_723_000_000_000L))
        assertEquals("0:00", CameraUiLogic.formatRecordingDuration(-5))
    }

    @Test
    fun finishedRecordingsThatAreStillPlayable() {
        assertTrue(CameraUiLogic.isUsableRecording(CameraUiLogic.FINALIZE_ERROR_NONE, 10))
        assertTrue(CameraUiLogic.isUsableRecording(CameraUiLogic.FINALIZE_ERROR_SOURCE_INACTIVE, 10))
        assertTrue(CameraUiLogic.isUsableRecording(CameraUiLogic.FINALIZE_ERROR_FILE_SIZE_LIMIT_REACHED, 10))
        assertTrue(CameraUiLogic.isUsableRecording(CameraUiLogic.FINALIZE_ERROR_DURATION_LIMIT_REACHED, 10))
        assertFalse(CameraUiLogic.isUsableRecording(CameraUiLogic.FINALIZE_ERROR_NO_VALID_DATA, 10))
        assertFalse(CameraUiLogic.isUsableRecording(CameraUiLogic.FINALIZE_ERROR_NONE, 0))
        assertFalse(CameraUiLogic.isUsableRecording(6, 1000)) // encoding failed
    }

    @Test
    fun zoomPresetsFollowTheLenses() {
        assertEquals(listOf(0.6f, 1f, 2f), CameraUiLogic.zoomPresets(0.6f, 10f))
        assertEquals(listOf(1f, 2f), CameraUiLogic.zoomPresets(1f, 8f))
        assertEquals(emptyList<Float>(), CameraUiLogic.zoomPresets(1f, 1.5f))
        assertEquals(emptyList<Float>(), CameraUiLogic.zoomPresets(1f, 1f))
        assertEquals(listOf(0.5f, 1f), CameraUiLogic.zoomPresets(0.5f, 1.8f))
    }

    @Test
    fun zoomLabelsAndActivePreset() {
        assertEquals("1×", CameraUiLogic.formatZoom(1f))
        assertEquals("0.6×", CameraUiLogic.formatZoom(0.6f))
        assertEquals("2.5×", CameraUiLogic.formatZoom(2.46f))
        assertEquals("10×", CameraUiLogic.formatZoom(10.2f))
        val presets = listOf(0.6f, 1f, 2f)
        assertEquals(1, CameraUiLogic.activePresetIndex(presets, 1.03f))
        assertEquals(2, CameraUiLogic.activePresetIndex(presets, 2f))
        assertEquals(-1, CameraUiLogic.activePresetIndex(presets, 1.5f))
        assertEquals(-1, CameraUiLogic.activePresetIndex(emptyList(), 1f))
    }

    @Test
    fun slideUpZoomStaysInRange() {
        assertEquals(0.5f, CameraUiLogic.linearZoomFromDrag(0f, 300f, 600f), 0.0001f)
        assertEquals(1f, CameraUiLogic.linearZoomFromDrag(0.5f, 900f, 600f), 0.0001f)
        assertEquals(0f, CameraUiLogic.linearZoomFromDrag(0.2f, -900f, 600f), 0.0001f)
        assertEquals(0.3f, CameraUiLogic.linearZoomFromDrag(0.3f, 50f, 0f), 0.0001f)
    }

    @Test
    fun deviceRotationSnapsWithHysteresis() {
        assertEquals(0, CameraUiLogic.snapDeviceRotation(30, 0))
        assertEquals(0, CameraUiLogic.snapDeviceRotation(50, 0)) // near the corner: keep
        assertEquals(90, CameraUiLogic.snapDeviceRotation(80, 0))
        assertEquals(90, CameraUiLogic.snapDeviceRotation(50, 90))
        assertEquals(270, CameraUiLogic.snapDeviceRotation(280, 0))
        assertEquals(0, CameraUiLogic.snapDeviceRotation(350, 0))
        assertEquals(180, CameraUiLogic.snapDeviceRotation(-1, 180)) // flat: unchanged
    }

    @Test
    fun iconRotationTakesTheShortWay() {
        assertEquals(-90f, CameraUiLogic.iconRotationTarget(90, 0f), 0.001f)
        // From -270 (same as 90° phone turn), going back to upright picks -360, not 0.
        assertEquals(-360f, CameraUiLogic.iconRotationTarget(0, -270f), 0.001f)
        assertEquals(90f, CameraUiLogic.iconRotationTarget(270, 0f), 0.001f)
    }

    @Test
    fun staleCaptureCleanup() {
        val now = 10L * 24 * 60 * 60 * 1000
        assertTrue(CameraUiLogic.isStaleCapture(now - CameraUiLogic.STALE_CAPTURE_MAX_AGE_MS - 1, now))
        assertFalse(CameraUiLogic.isStaleCapture(now - 1000, now))
        assertFalse(CameraUiLogic.isStaleCapture(0, now)) // unknown time: keep
        assertFalse(CameraUiLogic.isStaleCapture(now + 5000, now)) // clock skew: keep
    }
}

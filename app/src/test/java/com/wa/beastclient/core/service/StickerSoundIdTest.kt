package com.wa.beastclient.core.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerSoundIdTest {

    @Test
    fun soundIdMatchesTheBridgeSuffix() {
        // Must stay in sync with STICKER_SOUND_SUFFIX in rustbridge/src/messaging.rs.
        assertEquals("__sound", WaRealtimeService.STICKER_SOUND_SUFFIX)
        assertEquals("ABC__sound", WaRealtimeService.stickerSoundId("ABC"))
    }

    @Test
    fun onlySuffixedIdsCountAsStickerSounds() {
        assertTrue(WaRealtimeService.isStickerSoundId("ABC__sound"))
        assertFalse(WaRealtimeService.isStickerSoundId("ABC"))
        assertFalse(WaRealtimeService.isStickerSoundId("__sound"))
    }
}

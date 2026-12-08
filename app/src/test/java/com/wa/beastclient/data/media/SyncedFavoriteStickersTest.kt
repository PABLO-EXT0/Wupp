package com.wa.beastclient.data.media

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Stickers starred or unstarred in the official app land in Wupp's favorites. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SyncedFavoriteStickersTest {

    private val shaA = "ab".repeat(32)
    private val shaB = "cd".repeat(32)

    private fun change(sha: String, fav: Boolean, ts: Long = 5L) =
        SyncedFavoriteSticker("favsync_$sha", sha, fav, ts)

    private fun localRecord(sha: String) = FavoriteStickerRecord(
        key = sha, sha256 = sha, filePath = "/f/$sha.webp", originalPath = "", messageId = "MSG1", addedAt = 1L
    )

    @Test
    fun theBridgeEventIsReadAndBadItemsSkipped() {
        val json = JSONObject(
            """{"items":[
                {"id":"favsync_$shaA","sha256":"${shaA.uppercase()}","isFavorite":true,"timestamp":9},
                {"id":"other_$shaB","sha256":"$shaB","isFavorite":true},
                {"id":"favsync_x","sha256":"short","isFavorite":true}
            ]}"""
        )
        assertEquals(listOf(SyncedFavoriteSticker("favsync_$shaA", shaA, true, 9L)), parseSyncedFavoriteStickers(json))
    }

    @Test
    fun aStickerStarredOnThePhoneWaitsForItsPicture() {
        val (records, removed) = applySyncedFavorites(emptyList(), listOf(change(shaA, true)), now = 100L)
        assertEquals(1, records.size)
        assertEquals("favsync_$shaA", records[0].messageId)
        assertEquals("", records[0].filePath)
        assertEquals(5L, records[0].addedAt)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun aStickerAlreadyFavoritedHereIsNotAddedTwice() {
        val mine = listOf(localRecord(shaA))
        val (records, _) = applySyncedFavorites(mine, listOf(change(shaA, true)), now = 100L)
        assertEquals(mine, records)
    }

    @Test
    fun unstarringOnThePhoneRemovesItHereToo() {
        val start = listOf(localRecord(shaA), localRecord(shaB))
        val (records, removed) = applySyncedFavorites(start, listOf(change(shaA, false)), now = 100L)
        assertEquals(listOf(localRecord(shaB)), records)
        assertEquals(setOf(shaA), removed)
    }

    @Test
    fun unstarringSomethingUnknownChangesNothing() {
        val start = listOf(localRecord(shaB))
        val (records, removed) = applySyncedFavorites(start, listOf(change(shaA, false)), now = 100L)
        assertEquals(start, records)
        assertTrue(removed.isEmpty())
    }
}

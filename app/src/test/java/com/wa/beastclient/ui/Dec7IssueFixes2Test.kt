package com.wa.beastclient.ui

import com.wa.beastclient.data.db.StatusEntity
import com.wa.beastclient.domain.stealth.StealthMatrixManager
import com.wa.beastclient.ui.components.READ_MORE_LINES
import com.wa.beastclient.ui.components.partitionOwnAndContactStatuses
import com.wa.beastclient.ui.components.readMoreCut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Dec7IssueFixes2Test {

    // #558, #581: tall messages of short lines fold by line count, whoever sent them
    @Test
    fun readMore_foldsManyShortLines() {
        val tall = (1..READ_MORE_LINES + 5).joinToString("\n") { "item $it" }
        val cut = readMoreCut(tall)
        assertNotNull(cut)
        assertEquals(READ_MORE_LINES, cut!!.lines().size)
        assertTrue(tall.startsWith(cut))
    }

    @Test
    fun readMore_keepsShortLineListsWhole() {
        // Two lines more than the first part is too little to hide.
        val list = (1..READ_MORE_LINES + 2).joinToString("\n") { "item $it" }
        assertNull(readMoreCut(list))
    }

    // #574: other people's statuses stay for the keep window, yours go after 24 hours
    @Test
    fun statusKeep_appliesToOthersOnly() {
        val now = 10L * 86_400_000L
        val own = StatusEntity(id = "o", senderJid = "111@s.whatsapp.net", timestamp = now - 2 * 86_400_000L)
        val friendOld = StatusEntity(id = "f", senderJid = "222@s.whatsapp.net", timestamp = now - 2 * 86_400_000L)
        val week = StealthMatrixManager.statusKeepWindowMs(168)
        val (ownKept, othersKept) = partitionOwnAndContactStatuses(
            listOf(own, friendOld), "111@s.whatsapp.net", filterExpired = true, now = now, keepWindowMs = week
        )
        assertTrue(ownKept.isEmpty())
        assertEquals(listOf("f"), othersKept.map { it.id })

        val (_, othersDefault) = partitionOwnAndContactStatuses(
            listOf(own, friendOld), "111@s.whatsapp.net", filterExpired = true, now = now
        )
        assertTrue(othersDefault.isEmpty())
    }

    @Test
    fun statusKeep_windowIsClamped() {
        assertEquals(24 * 3_600_000L, StealthMatrixManager.statusKeepWindowMs(1))
        assertEquals(720 * 3_600_000L, StealthMatrixManager.statusKeepWindowMs(10_000))
    }

    // #456: emojis added to the reaction grid
    @Test
    fun savedReactions_newestFirstNoDuplicatesCapped() {
        var list = emptyList<String>()
        list = StealthMatrixManager.withSavedReactionEmoji(list, "🫠")
        list = StealthMatrixManager.withSavedReactionEmoji(list, "🦆")
        list = StealthMatrixManager.withSavedReactionEmoji(list, "🫠")
        assertEquals(listOf("🫠", "🦆"), list)
        repeat(60) { list = StealthMatrixManager.withSavedReactionEmoji(list, "x$it") }
        assertEquals(StealthMatrixManager.MAX_SAVED_REACTION_EMOJIS, list.size)
        assertEquals(list, StealthMatrixManager.withSavedReactionEmoji(list, "  "))
        assertTrue(StealthMatrixManager.decodeSavedReactionEmojis(null).isEmpty())
    }
}

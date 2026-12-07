package com.wa.beastclient.ui

import com.wa.beastclient.core.service.KeptChatMutes
import com.wa.beastclient.core.service.LocallySeenStatuses
import com.wa.beastclient.data.db.ChatEntity
import com.wa.beastclient.data.db.StatusEntity
import com.wa.beastclient.ui.components.buildContactStatusSummaries
import com.wa.beastclient.ui.screens.resolveHomeMetaAiChatJid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Dec7IssueFixesTest {

    // #569: a mute kept from a deleted chat
    @Test
    fun keptMute_foreverOrFutureIsActive_pastIsNot() {
        assertTrue(KeptChatMutes.isActive(muteEnd = 0L, now = 1_000L))
        assertTrue(KeptChatMutes.isActive(muteEnd = 5_000L, now = 1_000L))
        assertTrue(KeptChatMutes.isActive(muteEnd = -1_000L, now = 1_000L))
        val now = 1_765_000_000_000L
        // History sync can hold seconds; live mute changes are milliseconds.
        assertTrue(KeptChatMutes.isActive(muteEnd = now / 1000 + 3600, now = now))
        assertFalse(KeptChatMutes.isActive(muteEnd = now / 1000 - 3600, now = now))
        assertFalse(KeptChatMutes.isActive(muteEnd = now - 1, now = now))
    }

    // #537: which chip the Chats tab opens on
    @Test
    fun defaultFilter_knownChipsAndLists() {
        assertEquals(HomeFilterChip.UNREAD to null, resolveDefaultHomeFilter("UNREAD", emptyList()))
        assertEquals(HomeFilterChip.FAVORITES to null, resolveDefaultHomeFilter("FAVORITES", emptyList()))
        assertEquals(HomeFilterChip.ALL to "work", resolveDefaultHomeFilter("list:work", listOf("work", "fam")))
    }

    @Test
    fun defaultFilter_deletedListOrUnknownKeyFallsBackToAll() {
        assertEquals(HomeFilterChip.ALL to null, resolveDefaultHomeFilter("list:gone", listOf("work")))
        assertEquals(HomeFilterChip.ALL to null, resolveDefaultHomeFilter("nonsense", emptyList()))
        // Locked needs a tap behind the lock, so it can never be the start chip.
        assertEquals(HomeFilterChip.ALL to null, resolveDefaultHomeFilter("LOCKED", emptyList()))
    }

    // #568: statuses watched in Wupp turn the ring grey without a receipt
    @Test
    fun locallySeenStatuses_countAsSeen() {
        val a = StatusEntity(id = "a1", senderJid = "111@s.whatsapp.net", timestamp = 1L)
        val b = StatusEntity(id = "b1", senderJid = "222@s.whatsapp.net", timestamp = 2L)
        val before = buildContactStatusSummaries(listOf(a, b))
        assertTrue(before.all { it.hasUnviewed })

        val after = buildContactStatusSummaries(listOf(a, b), locallySeen = setOf("b1"))
        assertTrue(after.first { it.representativeStatus.id == "a1" }.hasUnviewed)
        assertFalse(after.first { it.representativeStatus.id == "b1" }.hasUnviewed)
        // Unwatched people still come first.
        assertEquals("a1", after.first().representativeStatus.id)
    }

    @Test
    fun locallySeenStore_dropsOldestPastTheCapAndRoundTrips() {
        var ids: Set<String> = emptySet()
        listOf("x", "y", "z").forEach { ids = LocallySeenStatuses.withAdded(ids, it, max = 2) }
        assertEquals(listOf("y", "z"), ids.toList())
        assertEquals(ids, LocallySeenStatuses.decode(LocallySeenStatuses.encode(ids)))
        assertTrue(LocallySeenStatuses.decode("").isEmpty())
    }

    // #560: the Meta AI button opens the Meta AI chat Wupp already talks to
    @Test
    fun metaAiButton_picksTheWorkingChat() {
        val legacy = ChatEntity(jid = "13135550002@s.whatsapp.net", name = "Meta AI")
        val otherBot = ChatEntity(jid = "555@bot", name = "Some shop bot")
        val fresh = ChatEntity(jid = "867051314767696@bot", name = "Meta AI")
        // The saved working address wins.
        assertEquals("777@bot", resolveHomeMetaAiChatJid(listOf(fresh), "777@bot"))
        // Then a working @bot chat named Meta AI, never a shop bot.
        assertEquals("867051314767696@bot", resolveHomeMetaAiChatJid(listOf(legacy, otherBot, fresh), null))
        // Then the old Meta AI chat, then a new one.
        assertEquals("13135550002@s.whatsapp.net", resolveHomeMetaAiChatJid(listOf(legacy, otherBot), null))
        assertEquals("13135550002@bot", resolveHomeMetaAiChatJid(listOf(otherBot), null))
    }
}

package com.wa.beastclient.ui.screens

import com.wa.beastclient.data.db.ChatEntity
import com.wa.beastclient.domain.stealth.GlobalStealthConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MutedStatusFilterTest {
    @Test
    fun globalStealthConfigHidesMutedStatusesByDefault() {
        assertTrue(GlobalStealthConfig().hideMutedStatuses)
    }

    @Test
    fun isStatusSenderMutedReturnsTrueForDirectMutedChat() {
        val jid = "923001112233@s.whatsapp.net"
        val chat = ChatEntity(jid = jid, name = "Alice", isMuted = true)

        assertTrue(
            isStatusSenderMuted(
                senderJid = jid,
                chatsByJid = mapOf(jid to chat),
                chatsByUser = mapOf("923001112233" to chat)
            )
        )
    }

    @Test
    fun isStatusSenderMutedResolvesLidSenderToMutedPhoneChat() {
        val lid = "12345678901234@lid"
        val lidWithDevice = "12345678901234:0@lid"
        val pn = "923009876543@s.whatsapp.net"
        val chat = ChatEntity(jid = pn, name = "Bob", isMuted = true)

        assertTrue(
            isStatusSenderMuted(
                senderJid = lidWithDevice,
                chatsByJid = mapOf(pn to chat),
                chatsByUser = mapOf("923009876543" to chat),
                lidToPn = mapOf(lid to pn)
            )
        )
    }

    @Test
    fun isStatusSenderMutedReturnsFalseForUnmutedContactAndMissingChat() {
        val unmutedJid = "923005556677@s.whatsapp.net"
        val unmutedChat = ChatEntity(jid = unmutedJid, name = "Carol", isMuted = false)

        assertFalse(
            isStatusSenderMuted(
                senderJid = unmutedJid,
                chatsByJid = mapOf(unmutedJid to unmutedChat),
                chatsByUser = mapOf("923005556677" to unmutedChat)
            )
        )
        assertFalse(
            isStatusSenderMuted(
                senderJid = "923000000000@s.whatsapp.net",
                chatsByJid = mapOf(unmutedJid to unmutedChat),
                chatsByUser = mapOf("923005556677" to unmutedChat)
            )
        )
    }

    @Test
    fun isStatusSenderMutedRespectsExplicitMutedStatusJids() {
        val unmutedChatJid = "923005556677@s.whatsapp.net"
        val unmutedChat = ChatEntity(jid = unmutedChatJid, name = "Carol", isMuted = false)

        assertTrue(
            isStatusSenderMuted(
                senderJid = unmutedChatJid,
                chatsByJid = mapOf(unmutedChatJid to unmutedChat),
                chatsByUser = mapOf("923005556677" to unmutedChat),
                mutedStatusJids = setOf(unmutedChatJid)
            )
        )
    }
}

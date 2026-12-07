package com.wa.beastclient.domain.contacts

import com.wa.beastclient.data.db.ChatEntity
import com.wa.beastclient.data.db.ContactEntity
import com.wa.beastclient.ui.screens.chatListTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DisplayNameResolverTest {

    @Test
    fun resolveDisplayName_prefersSavedNameOverChatAndPushname() {
        val pnJid = "12025550199@s.whatsapp.net"
        val contacts = mapOf(
            pnJid to ContactEntity(jid = pnJid, name = "Mom", isSaved = true)
        )
        val chats = mapOf(
            pnJid to ChatEntity(jid = pnJid, name = "Mom Push")
        )
        val resolved = ParticipantDisplayResolver.resolveDisplayName(
            jid = pnJid,
            explicitName = "Some Push",
            chatsByJid = chats,
            contactsByJid = contacts
        )
        assertEquals("Mom", resolved)
    }

    @Test
    fun resolveDisplayName_mapsLidAndNormalizesCusWithoutRawJidLeak() {
        val lidJid = "98765432101234@lid"
        val pnJid = "923001234567@s.whatsapp.net"
        val lidToPn = mapOf(lidJid to pnJid)
        val contacts = mapOf(
            pnJid to ContactEntity(jid = pnJid, name = "Ayesha", isSaved = true)
        )

        assertEquals(
            "Ayesha",
            ParticipantDisplayResolver.resolveDisplayName(
                jid = lidJid,
                contactsByJid = contacts,
                lidToPn = lidToPn
            )
        )
        assertEquals(
            "Ayesha",
            chatListTitle(
                chat = ChatEntity(jid = lidJid, name = ""),
                contactsByJid = contacts,
                lidToPn = lidToPn
            )
        )

        val cusFormatted = ParticipantDisplayResolver.resolveDisplayName(jid = "923001234567@c.us")
        assertEquals("+92 300 1234567", cusFormatted)
        assertFalse(cusFormatted.contains("@c.us"))
        assertFalse(cusFormatted.contains("@s.whatsapp.net"))

        val unmappedLid = ParticipantDisplayResolver.resolveDisplayName(jid = lidJid)
        assertEquals("~ User · …1234", unmappedLid)
        assertFalse(unmappedLid.contains("@lid"))
    }

    @Test
    fun resolveDisplayName_groupNeverReturnsRawGusJid() {
        val groupJid = "120363022222222222@g.us"
        assertEquals(
            "Family",
            ParticipantDisplayResolver.resolveDisplayName(
                jid = groupJid,
                chatsByJid = mapOf(groupJid to ChatEntity(jid = groupJid, name = "Family", isGroup = true)),
                isGroup = true
            )
        )
        val unnamed = ParticipantDisplayResolver.resolveDisplayName(jid = groupJid, isGroup = true)
        assertEquals("Group", unnamed)
        assertFalse(unnamed.contains("@g.us"))
    }
}

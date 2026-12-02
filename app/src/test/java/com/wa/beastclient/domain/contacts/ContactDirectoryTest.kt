package com.wa.beastclient.domain.contacts

import com.wa.beastclient.data.db.ChatEntity
import com.wa.beastclient.data.db.ContactEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactDirectoryTest {

    private val lid = "26123456789092@lid"
    private val pn = "923001234567@s.whatsapp.net"

    @Test
    fun build_joinsHiddenIdChatWithSavedPhoneContact() {
        val people = ContactDirectory.build(
            contacts = listOf(ContactEntity(jid = pn, name = "Ali Khan", isSaved = true)),
            chats = listOf(chat(lid, name = "26123456789092", ts = 50L)),
            ownJid = "",
            lidToPn = mapOf(lid to pn)
        )

        assertEquals(1, people.size)
        val ali = people.single()
        assertEquals("Ali Khan", ali.name)
        assertEquals("+923001234567", ali.phone)
        assertEquals(lid, ali.jid) // opens the existing chat
        assertTrue(ali.isSaved)
        assertTrue(ali.hasChat)
    }

    @Test
    fun build_strangerFromGroupIsNotKnown() {
        val people = ContactDirectory.build(
            contacts = listOf(ContactEntity(jid = "923339998877@s.whatsapp.net", name = "", isSaved = false)),
            chats = emptyList(),
            ownJid = "",
            lidToPn = emptyMap()
        )

        val stranger = people.single()
        assertFalse(stranger.isKnown)
        assertEquals("", stranger.name)
        assertEquals("+923339998877", stranger.displayName)
    }

    @Test
    fun build_placeholderChatDoesNotCountAsChat() {
        val people = ContactDirectory.build(
            contacts = emptyList(),
            chats = listOf(chat(pn, name = "Sara", ts = 0L, preview = "")),
            ownJid = "",
            lidToPn = emptyMap()
        )

        val sara = people.single()
        assertFalse(sara.hasChat)
        assertFalse(sara.isKnown)
        assertEquals("Sara", sara.name)
    }

    @Test
    fun build_hidesPersonWhenAnyRecordIsSkipped() {
        val people = ContactDirectory.build(
            contacts = listOf(ContactEntity(jid = pn, name = "Ali Khan", isSaved = true)),
            chats = listOf(chat(lid, name = "Ali", ts = 50L)),
            ownJid = "",
            lidToPn = mapOf(lid to pn),
            skipJid = { it == lid }
        )

        assertTrue(people.isEmpty())
    }

    @Test
    fun build_leavesOutGroupsChannelsAndOwnChat() {
        val own = "923001112223@s.whatsapp.net"
        val people = ContactDirectory.build(
            contacts = listOf(
                ContactEntity(jid = "120363000000000000@g.us", name = "Family"),
                ContactEntity(jid = "120363000000000001@newsletter", name = "News"),
                ContactEntity(jid = own, name = "Me", isSaved = true)
            ),
            chats = listOf(chat("status@broadcast", name = "Status", ts = 10L)),
            ownJid = own,
            lidToPn = emptyMap()
        )

        assertTrue(people.isEmpty())
    }

    @Test
    fun looksLikeNumber_onlyForBareNumbers() {
        assertTrue(ContactDirectory.looksLikeNumber("+92 300-1234567"))
        assertTrue(ContactDirectory.looksLikeNumber(""))
        assertFalse(ContactDirectory.looksLikeNumber("1st Floor Office"))
        assertFalse(ContactDirectory.looksLikeNumber("Ali"))
    }

    private fun chat(jid: String, name: String, ts: Long, preview: String = "hi") = ChatEntity(
        jid = jid,
        name = name,
        lastMessageTimestamp = ts,
        lastMessagePreview = preview,
        lastMessageId = if (preview.isBlank()) null else "msg-$jid"
    )
}

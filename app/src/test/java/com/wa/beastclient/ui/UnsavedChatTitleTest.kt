package com.wa.beastclient.ui

import com.wa.beastclient.data.db.ChatEntity
import com.wa.beastclient.ui.screens.chatListTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unsaved people show as "~ Name" in the chat list, like WhatsApp. */
class UnsavedChatTitleTest {

    @Test
    fun unsavedNameGetsTheMark() {
        val chat = ChatEntity(jid = "966500000001@s.whatsapp.net", name = "Essa")
        assertEquals("~ Essa", chatListTitle(chat, unsaved = true))
        assertEquals("Essa", chatListTitle(chat, unsaved = false))
    }

    @Test
    fun aBareNumberOrAGroupNeverGetsTheMark() {
        val number = ChatEntity(jid = "923001234567@s.whatsapp.net", name = "923001234567")
        assertEquals("+92 300 1234567", chatListTitle(number, unsaved = true))
        val group = ChatEntity(jid = "120363@g.us", name = "Family", isGroup = true)
        assertEquals("Family", chatListTitle(group, unsaved = true))
    }

    @Test
    fun anUnsavedLidChatWithANameGetsTheMark() {
        val chat = ChatEntity(jid = "1234567890@lid", name = "Reito")
        assertEquals("~ Reito", chatListTitle(chat, unsaved = true))
    }

    @Test
    fun savedPeopleAndTheirOtherIdAreNotMarked() {
        val saved = setOf("966500000001@s.whatsapp.net")
        val aliases = mapOf("555@lid" to "966500000001@s.whatsapp.net")
        val out = unsavedPersonChats(
            listOf("966500000001@s.whatsapp.net", "555@lid", "966500000002@s.whatsapp.net", "966500000003:5@s.whatsapp.net"),
            saved,
            aliases
        )
        assertEquals(setOf("966500000002@s.whatsapp.net", "966500000003@s.whatsapp.net"), out)
    }

    @Test
    fun withNoSavedContactsEveryPersonChatIsUnsaved() {
        assertEquals(
            setOf("966500000002@s.whatsapp.net"),
            unsavedPersonChats(listOf("966500000002@s.whatsapp.net"), emptySet(), emptyMap())
        )
    }

    @Test
    fun onlyPersonChatsCount() {
        assertTrue(isPersonChatJid("966500000002@s.whatsapp.net"))
        assertTrue(isPersonChatJid("555@lid"))
        assertFalse(isPersonChatJid("120363@g.us"))
        assertFalse(isPersonChatJid("status@broadcast"))
        assertFalse(isPersonChatJid("123@newsletter"))
    }
}

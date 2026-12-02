package com.wa.beastclient.domain.contacts

import com.wa.beastclient.data.db.ChatEntity
import com.wa.beastclient.data.db.ContactEntity
import com.wa.beastclient.domain.stealth.StealthMatrixManager

/**
 * One person in a contact picker, after the different records Wupp keeps about them are merged.
 *
 * WhatsApp now addresses many people by a hidden-number id (`…@lid`) as well as their phone id
 * (`…@s.whatsapp.net`). Wupp can end up with a contact row, a chat, or both for each id, with the
 * saved name on one and the number on the other.
 */
data class DirectoryPerson(
    /** Id to open or call: the existing chat's id when there is one, else the phone id when known. */
    val jid: String,
    /** Phone id (`…@s.whatsapp.net`) when known. */
    val phoneJid: String?,
    /** Best real name we have, or "" when we only know a number. */
    val name: String,
    val avatarPath: String?,
    val aboutText: String,
    /** Saved in the user's address book. */
    val isSaved: Boolean,
    /** The user has a 1:1 chat with this person. */
    val hasChat: Boolean,
    val lastMessageTimestamp: Long
) {
    /** `+<digits>` when the phone id is known, else "". */
    val phone: String get() = phoneJid?.let { "+" + it.substringBefore("@") }.orEmpty()

    /** Someone the user actually knows, as opposed to a stranger seen in a group. */
    val isKnown: Boolean get() = isSaved || hasChat

    /** Name, else number, else the bare id. Never blank. */
    val displayName: String get() = name.ifBlank { phone.ifBlank { jid.substringBefore("@") } }
}

object ContactDirectory {

    /**
     * Merges [contacts] and the 1:1 [chats] into one entry per person.
     *
     * Records for the same person are joined through [lidToPn] (hidden id → phone id), so a saved
     * name on the phone record and a chat on the hidden-id record become one entry with both.
     * Groups, channels, broadcasts and the user's own chat are left out. [skipJid] lets a caller
     * drop more, such as locked chats.
     *
     * The result is unsorted; each picker orders it for its own purpose.
     */
    fun build(
        contacts: List<ContactEntity>,
        chats: List<ChatEntity>,
        ownJid: String,
        lidToPn: Map<String, String>,
        skipJid: (String) -> Boolean = { false }
    ): List<DirectoryPerson> {
        val byKey = LinkedHashMap<String, Builder>(contacts.size + chats.size)
        // A person is hidden when any of their records is skipped (e.g. their chat is locked
        // under the hidden id while the saved contact sits under the phone id).
        val skippedKeys = HashSet<String>()

        for (c in contacts) {
            val jid = cleanJid(c.jid)
            if (isExcluded(jid, ownJid)) continue
            val key = canonicalJid(jid, lidToPn)
            if (skipJid(jid) || skipJid(key)) {
                skippedKeys.add(key)
                continue
            }
            val b = byKey.getOrPut(key) { Builder(key) }
            val name = realName(c.name, jid, b.key)
            if (c.isSaved) {
                b.isSaved = true
                if (name != null && b.savedName == null) b.savedName = name
            } else if (name != null && b.otherName == null) {
                b.otherName = name
            }
            if (b.avatarPath == null) b.avatarPath = c.avatarPath?.takeIf { it.isNotBlank() }
            if (b.aboutText.isBlank()) b.aboutText = c.aboutText
        }

        for (ch in chats) {
            if (ch.isGroup || ch.isCommunityParent) continue
            val jid = cleanJid(ch.jid)
            if (isExcluded(jid, ownJid)) continue
            val key = canonicalJid(jid, lidToPn)
            if (skipJid(jid) || skipJid(key)) {
                skippedKeys.add(key)
                continue
            }
            val b = byKey.getOrPut(key) { Builder(key) }
            // Empty placeholder chats (never messaged, e.g. a group member whose profile was
            // opened) don't make someone a person the user knows.
            if (!ch.isPhantomEmptyDm()) {
                b.hasChat = true
                // Keep the most recent chat's id, so picking this person opens the chat they're in.
                if (b.chatJid == null || ch.lastMessageTimestamp > b.lastMessageTimestamp) b.chatJid = ch.jid
                b.lastMessageTimestamp = maxOf(b.lastMessageTimestamp, ch.lastMessageTimestamp)
            }
            val name = realName(ch.name, jid, key)
            if (name != null && b.chatName == null) b.chatName = name
            // The chat's picture and bio are usually fresher than the contact row's.
            ch.avatarPath?.takeIf { it.isNotBlank() }?.let { b.avatarPath = it }
            if (ch.aboutText.isNotBlank()) b.aboutText = ch.aboutText
        }

        return byKey.values.filter { it.key !in skippedKeys }.map { it.build() }
    }

    /**
     * Phone id for [jid]: itself when it already is one, its mapped phone id for a hidden id,
     * else the cleaned [jid] unchanged.
     */
    fun canonicalJid(jid: String, lidToPn: Map<String, String>): String {
        val clean = cleanJid(jid)
        if (!clean.endsWith("@lid")) return clean
        val mapped = lidToPn[clean] ?: lidToPn[clean.substringBefore("@")]
        return mapped?.let(::cleanJid)?.takeIf { it.endsWith("@s.whatsapp.net") } ?: clean
    }

    /**
     * True when [name] is blank or is just a phone number ("+92 300-1234567"). A real name that
     * happens to start with a digit ("1st Floor Office") is not a number.
     */
    fun looksLikeNumber(name: String): Boolean {
        val t = name.trim()
        return t.isBlank() || t.all { it.isDigit() || it == '+' || it == '-' || it == ' ' || it == '(' || it == ')' || it == '.' }
    }

    private fun cleanJid(jid: String): String {
        val t = jid.trim()
        val at = t.indexOf('@')
        if (at < 0) return t
        // Drop a device suffix: "123:4@s.whatsapp.net" -> "123@s.whatsapp.net".
        return t.substring(0, at).substringBefore(":") + t.substring(at)
    }

    private fun isExcluded(jid: String, ownJid: String): Boolean =
        jid.isBlank() ||
            jid.endsWith("@g.us") ||
            jid.endsWith("@newsletter") ||
            jid.endsWith("@broadcast") ||
            StealthMatrixManager.isSelfChatJid(jid, ownJid)

    /** [raw] when it's a real name, null when blank or only an id or number. */
    private fun realName(raw: String, jid: String, key: String): String? {
        val t = raw.trim()
        if (t.isBlank() || looksLikeNumber(t)) return null
        if (t == jid || t == key || t == jid.substringBefore("@") || t == key.substringBefore("@")) return null
        return t
    }

    private class Builder(val key: String) {
        var savedName: String? = null
        var chatName: String? = null
        var otherName: String? = null
        var avatarPath: String? = null
        var aboutText: String = ""
        var isSaved = false
        var hasChat = false
        var chatJid: String? = null
        var lastMessageTimestamp = 0L

        fun build(): DirectoryPerson {
            val phoneJid = key.takeIf { it.endsWith("@s.whatsapp.net") }
            return DirectoryPerson(
                jid = chatJid ?: key,
                phoneJid = phoneJid,
                // Address-book name first, then the name on the chat, then a profile (push) name.
                name = savedName ?: chatName ?: otherName ?: "",
                avatarPath = avatarPath,
                aboutText = aboutText,
                isSaved = isSaved,
                hasChat = hasChat,
                lastMessageTimestamp = lastMessageTimestamp
            )
        }
    }
}

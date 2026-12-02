package com.wa.beastclient.domain.contacts

import android.content.Context
import android.content.SharedPreferences
import com.wa.beastclient.domain.accounts.AccountManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Group member labels (the short tag a member sets under their name in a group, #403).
 *
 * WhatsApp delivers a label three ways: on group messages that carry it, as a label-change
 * message when a member sets or removes it, and in the group member list of a history sync
 * (how a new link learns labels the official app already shows). Each update carries a time,
 * and the newest one wins, so history arriving out of order never undoes a newer change.
 *
 * Messages that carry no label say nothing about it and are ignored. They used to clear the
 * stored label, which wiped it as soon as that member sent plain text.
 *
 * Kept per account on this phone only; nothing is fetched for it.
 */
object MemberLabelStore {
    private const val PREFS_BASE = "wupp_member_labels"
    private const val MAX_LABELS = 3000
    private const val SEP = '\u001F'

    internal data class Entry(val label: String, val tsMs: Long)

    private val labels = ConcurrentHashMap<String, Entry>()
    @Volatile private var loadedFor: String? = null

    /** Bumped on every change so screens redraw. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun key(groupJid: String, memberJid: String) = "${groupJid.trim()}|${memberJid.trim()}"

    private fun prefs(context: Context): SharedPreferences =
        AccountManager.getScopedPreferences(context.applicationContext, PREFS_BASE)

    internal fun encode(entry: Entry): String = "${entry.tsMs}$SEP${entry.label}"

    /** Older builds stored the bare label; treat those as time 0 so any real update wins. */
    internal fun decode(raw: String): Entry {
        val i = raw.indexOf(SEP)
        if (i < 0) return Entry(raw, 0L)
        val ts = raw.substring(0, i).toLongOrNull() ?: return Entry(raw, 0L)
        return Entry(raw.substring(i + 1), ts)
    }

    /**
     * Whether an incoming label update should replace what is stored. A newer or equally new
     * update wins. An update with no known time (0) only fills a gap and never overrides.
     */
    internal fun shouldApply(stored: Entry?, incomingLabel: String, incomingTsMs: Long): Boolean {
        if (stored == null) return incomingLabel.isNotEmpty()
        if (stored.label == incomingLabel) return incomingTsMs > stored.tsMs
        if (incomingTsMs <= 0L) return stored.label.isEmpty() && stored.tsMs <= 0L && incomingLabel.isNotEmpty()
        return incomingTsMs >= stored.tsMs
    }

    internal fun cleanLabel(raw: String): String =
        raw.trim().filter { !it.isISOControl() }.take(60)

    private fun ensureLoaded(context: Context) {
        val account = AccountManager.activeAccountId.value
        if (loadedFor == account) return
        synchronized(this) {
            if (loadedFor == account) return
            labels.clear()
            prefs(context).all.forEach { (k, v) -> (v as? String)?.let { labels[k] = decode(it) } }
            loadedFor = account
        }
    }

    /**
     * Applies one label update for a member (all of their ids: phone number and @lid).
     * An empty [label] means the member removed it. It is kept as an empty entry with its time,
     * so an older label from history can't bring it back.
     */
    fun record(context: Context, groupJid: String, memberJids: List<String>, label: String, labelTsMs: Long) {
        if (!groupJid.endsWith("@g.us")) return
        val clean = cleanLabel(label)
        val ts = labelTsMs.coerceAtLeast(0L)
        ensureLoaded(context)
        val editor = prefs(context).edit()
        var changed = false
        var visibleChange = false
        for (member in memberJids.map { it.trim() }.filter { it.isNotBlank() }.distinct()) {
            val k = key(groupJid, member)
            val stored = labels[k]
            if (!shouldApply(stored, clean, ts)) continue
            if (stored == null && labels.size >= MAX_LABELS) continue
            val next = Entry(clean, maxOf(ts, stored?.tsMs ?: 0L))
            labels[k] = next
            editor.putString(k, encode(next))
            changed = true
            if (stored?.label != clean) visibleChange = true
        }
        if (changed) {
            editor.apply()
            if (visibleChange) _version.value = _version.value + 1
        }
    }

    /** The label for a member, trying each of their ids (phone number and @lid). */
    fun labelFor(context: Context, groupJid: String, memberJids: List<String>): String {
        if (!groupJid.endsWith("@g.us")) return ""
        ensureLoaded(context)
        var best: Entry? = null
        for (member in memberJids) {
            if (member.isBlank()) continue
            val e = labels[key(groupJid, member)] ?: continue
            if (best == null || e.tsMs > best.tsMs) best = e
        }
        return best?.label.orEmpty()
    }
}

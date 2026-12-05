package com.wa.beastclient.core.service

import android.content.Context

/**
 * Pauses View Once (native Android) linking for a while after WhatsApp refuses it with 516.
 *
 * Each refused link is a signal on the account, and the old message told people to retry after
 * a minute. While paused, Wupp doesn't open a new View Once pairing connection; standard
 * linking stays available. Only local state: nothing here talks to WhatsApp.
 */
internal object ViewOnceLinkGuard {
    const val PAUSE_MS = 6L * 60L * 60L * 1000L

    private const val PREFS = "view_once_link_guard"
    private const val KEY_REFUSED_AT = "refused_at_ms"

    /** When linking may start again, or 0 when it isn't paused. */
    fun pausedUntil(refusedAtMs: Long, nowMs: Long): Long {
        if (refusedAtMs <= 0L) return 0L
        // A clock set backwards shouldn't stretch the pause past its length.
        if (nowMs < refusedAtMs) return nowMs + PAUSE_MS
        val until = refusedAtMs + PAUSE_MS
        return if (nowMs < until) until else 0L
    }

    fun pausedUntil(context: Context, nowMs: Long = System.currentTimeMillis()): Long =
        pausedUntil(prefs(context).getLong(KEY_REFUSED_AT, 0L), nowMs)

    fun recordRefusal(context: Context, nowMs: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_REFUSED_AT, nowMs).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_REFUSED_AT).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

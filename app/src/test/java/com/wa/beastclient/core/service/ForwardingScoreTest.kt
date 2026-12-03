package com.wa.beastclient.core.service

import com.wa.beastclient.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ForwardingScoreTest {

    private fun msg(isFromMe: Boolean, isForwarded: Boolean = false, score: Int = 0) = MessageEntity(
        id = "m1",
        chatJid = "111@s.whatsapp.net",
        senderJid = "111@s.whatsapp.net",
        senderName = "Alice",
        timestamp = 1000L,
        body = "hi",
        isFromMe = isFromMe,
        isForwarded = isForwarded,
        forwardingScore = score
    )

    @Test
    fun someoneElsesMessageStartsAtOne() {
        assertEquals(1, WaRealtimeService.nextForwardingScore(msg(isFromMe = false)))
    }

    @Test
    fun ownNewMessageIsNotMarked() {
        assertEquals(0, WaRealtimeService.nextForwardingScore(msg(isFromMe = true)))
    }

    @Test
    fun alreadyForwardedMessageAddsOne() {
        assertEquals(5, WaRealtimeService.nextForwardingScore(msg(isFromMe = false, isForwarded = true, score = 4)))
        assertEquals(3, WaRealtimeService.nextForwardingScore(msg(isFromMe = true, isForwarded = true, score = 2)))
        assertEquals(2, WaRealtimeService.nextForwardingScore(msg(isFromMe = false, isForwarded = true, score = 0)))
    }
}

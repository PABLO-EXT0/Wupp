package com.wa.beastclient.core.service

import com.wa.beastclient.data.db.MessageEntity
import com.wa.bridge.whatsbridge.Whatsbridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Forwards get WhatsApp's label and count, and the same one-chat limit for viral messages. */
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
    fun someoneElsesMessageIsAFirstForward() {
        assertEquals(0, WaRealtimeService.nextForwardingScore(msg(isFromMe = false)))
    }

    @Test
    fun yourOwnMessageGoesOutWithoutTheLabel() {
        assertEquals(Whatsbridge.NOT_FORWARDED, WaRealtimeService.nextForwardingScore(msg(isFromMe = true)))
    }

    @Test
    fun forwardingAForwardAddsOneThenJumpsToManyTimes() {
        assertEquals(1, WaRealtimeService.nextForwardingScore(msg(isFromMe = false, isForwarded = true, score = 0)))
        assertEquals(3, WaRealtimeService.nextForwardingScore(msg(isFromMe = true, isForwarded = true, score = 2)))
        assertEquals(127, WaRealtimeService.nextForwardingScore(msg(isFromMe = false, isForwarded = true, score = 4)))
        assertEquals(127, WaRealtimeService.nextForwardingScore(msg(isFromMe = false, isForwarded = true, score = 127)))
    }

    @Test
    fun manyTimesForwardedMessagesShareRaisedForwardLimit() {
        val plain = msg(isFromMe = false)
        val forwarded = msg(isFromMe = false, isForwarded = true, score = 4)
        val viral = msg(isFromMe = false, isForwarded = true, score = 127)
        assertFalse(WaRealtimeService.isFrequentlyForwarded(forwarded))
        assertTrue(WaRealtimeService.isFrequentlyForwarded(viral))
        assertEquals(WaRealtimeService.MAX_FORWARD_RECIPIENTS, WaRealtimeService.forwardRecipientLimit(listOf(plain, forwarded)))
        assertEquals(WaRealtimeService.MAX_FORWARD_RECIPIENTS, WaRealtimeService.forwardRecipientLimit(listOf(plain, viral)))
    }
}

package com.wa.beastclient.core.service

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** Messages written offline wait in the outbox and go out under the id they were shown with. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MessageOutboxTest {

    @Test
    fun everyKindOfQueuedSendSurvivesTheDatabaseRoundTrip() {
        val sends = listOf(
            OutboxSend.Text(
                chatJid = "123@s.whatsapp.net",
                text = "hi \"there\"\nnew line",
                quotedId = "3EB0Q",
                quotedSender = "456@s.whatsapp.net",
                quotedBody = "earlier",
                mentionsCsv = "789@s.whatsapp.net",
                ghostTyping = true,
                linkPreviewJson = """{"url":"https://example.com"}"""
            ),
            OutboxSend.Contact("g@g.us", "Ana", "BEGIN:VCARD\nFN:Ana\nEND:VCARD", "q", "s", "b"),
            OutboxSend.Location("123@s.whatsapp.net", 33.6844, 73.0479, "Park", "Main road", "https://maps", "", "", ""),
            OutboxSend.Media(
                chatJid = "123@s.whatsapp.net",
                filePath = "/data/media/a.jpg",
                mimeType = "image/jpeg",
                caption = "look",
                wireMode = "standard:viewonce",
                isVoiceNote = false,
                durationSec = 0,
                waveformCsv = "",
                width = 1080,
                height = 1920,
                thumbnailPath = "/cache/t.jpg"
            ),
            OutboxSend.Media(
                chatJid = "123@s.whatsapp.net",
                filePath = "/data/media/v.ogg",
                mimeType = "audio/ogg; codecs=opus",
                caption = "",
                wireMode = "original",
                isVoiceNote = true,
                durationSec = 7,
                waveformCsv = "1,2,3"
            ),
            // Forwards keep their forward count and the message whose server copy they reuse.
            OutboxSend.Text(chatJid = "123@s.whatsapp.net", text = "fwd", forwardingScore = 0),
            OutboxSend.Contact("g@g.us", "Ana", "BEGIN:VCARD", forwardingScore = 3),
            OutboxSend.Media(
                chatJid = "123@s.whatsapp.net",
                filePath = "/data/media/b.jpg",
                mimeType = "image/jpeg",
                caption = "",
                wireMode = "original",
                isVoiceNote = false,
                durationSec = 0,
                waveformCsv = "",
                forwardingScore = 127,
                reuseMediaFromId = "3EB0SOURCE"
            )
        )
        for (send in sends) {
            assertEquals(send, OutboxSend.fromJson(send.kind, send.toJson()))
        }
    }

    @Test
    fun rowsQueuedBeforeForwardMarksAreNotForwards() {
        val old = OutboxSend.fromJson(OutboxSend.KIND_TEXT, """{"chatJid":"x","text":"hi"}""") as OutboxSend.Text
        assertEquals(com.wa.bridge.whatsbridge.Whatsbridge.NOT_FORWARDED, old.forwardingScore)
        val media = OutboxSend.fromJson(
            OutboxSend.KIND_MEDIA,
            """{"chatJid":"x","filePath":"/a.jpg"}"""
        ) as OutboxSend.Media
        assertEquals("", media.reuseMediaFromId)
    }

    @Test
    fun unreadableRowsComeBackAsNull() {
        assertNull(OutboxSend.fromJson("STICKER_PACK", """{"chatJid":"x"}"""))
        assertNull(OutboxSend.fromJson(OutboxSend.KIND_TEXT, "not json"))
        assertNull(OutboxSend.fromJson(OutboxSend.KIND_TEXT, """{"chatJid":"x"}"""))
    }

    @Test
    fun offlineIdsLookLikeTheEnginesOwn() {
        val id = MessageOutbox.fallbackMessageId(Random(7))
        assertEquals(22, id.length)
        assertTrue(id.startsWith("3EB0"))
        assertTrue(id.all { it in "0123456789ABCDEF" })
    }

    @Test
    fun aDroppedConnectionNeverCountsAsATry() {
        assertEquals(SendFailure.ConnectionLost, classifySendFailure(previousAttempts = 2, stillConnected = false))
    }

    @Test
    fun turnedDownWhileConnectedGivesUpOnTheThirdTry() {
        assertEquals(SendFailure.Rejected(1, giveUp = false), classifySendFailure(0, stillConnected = true))
        assertEquals(SendFailure.Rejected(2, giveUp = false), classifySendFailure(1, stillConnected = true))
        assertEquals(SendFailure.Rejected(3, giveUp = true), classifySendFailure(2, stillConnected = true))
    }

    @Test
    fun rowsAreDroppedOnceTheirMessageIsGoneOrAlreadyDelivered() {
        assertEquals(QueuedRowAction.DROP, resolveQueuedRowAction(null))
        assertEquals(QueuedRowAction.DROP, resolveQueuedRowAction("SENT"))
        assertEquals(QueuedRowAction.DROP, resolveQueuedRowAction("DELIVERED"))
        assertEquals(QueuedRowAction.DROP, resolveQueuedRowAction("READ"))
        assertEquals(QueuedRowAction.SEND, resolveQueuedRowAction(OutboxStatus.PENDING))
        assertEquals(QueuedRowAction.WAIT_FOR_RETRY, resolveQueuedRowAction(OutboxStatus.FAILED))
    }

    @Test
    fun retriesAndBacklogArePacedNotBurst() {
        assertEquals(5_000L, retryDelayMs(1))
        assertEquals(15_000L, retryDelayMs(2))
        val random = Random(1)
        repeat(200) {
            val gap = backlogGapMs(random)
            assertTrue("gap $gap", gap in 400L..899L)
        }
    }

    @Test
    fun callNetworkEventsTravelOnTheCallChannel() {
        assertEquals(RealtimeEventRoute.CALL, resolveEventChannelRoute("CALL_NETWORK"))
    }
}

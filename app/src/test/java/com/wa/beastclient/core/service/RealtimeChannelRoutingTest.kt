package com.wa.beastclient.core.service

import org.junit.Assert.assertEquals
import org.junit.Test

class RealtimeChannelRoutingTest {

    @Test
    fun lidPnMappingsRouteOffRealtimeChannel() {
        assertEquals(RealtimeEventRoute.SYNC, resolveEventChannelRoute("LID_PN_MAPPINGS"))
        assertEquals(RealtimeEventRoute.SYNC, resolveEventChannelRoute("HISTORY_SYNC_BATCH"))
        assertEquals(RealtimeEventRoute.SYNC, resolveEventChannelRoute("CONTACTS_SYNC_BATCH"))
        assertEquals(RealtimeEventRoute.SYNC, resolveEventChannelRoute("MEMBER_LABELS_SYNC"))
    }

    @Test
    fun liveMessagesAndReceiptsStayOnRealtimeChannel() {
        assertEquals(RealtimeEventRoute.REALTIME, resolveEventChannelRoute("CONNECTION_STATE"))
        assertEquals(RealtimeEventRoute.REALTIME, resolveEventChannelRoute("MESSAGE_UPSERT"))
        assertEquals(RealtimeEventRoute.REALTIME, resolveEventChannelRoute("RECEIPT"))
        assertEquals(RealtimeEventRoute.REALTIME, resolveEventChannelRoute("CHAT_PRESENCE"))
        assertEquals(RealtimeEventRoute.REALTIME, resolveEventChannelRoute("MEMBER_LABEL_UPDATE"))
    }

    @Test
    fun callAndMediaEventsUseDedicatedChannels() {
        assertEquals(RealtimeEventRoute.CALL, resolveEventChannelRoute("CALL_INCOMING"))
        assertEquals(RealtimeEventRoute.CALL, resolveEventChannelRoute("CALL_STATE_UPDATE"))
        assertEquals(RealtimeEventRoute.MEDIA, resolveEventChannelRoute("MEDIA_DOWNLOADED"))
        assertEquals(RealtimeEventRoute.MEDIA, resolveEventChannelRoute("MEDIA_DOWNLOAD_STATUS"))
    }
}

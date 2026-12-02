package com.wa.beastclient.domain.contacts

import com.wa.beastclient.domain.contacts.MemberLabelStore.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemberLabelStoreTest {

    @Test
    fun firstLabelIsStoredButNothingToRemoveIsIgnored() {
        assertTrue(MemberLabelStore.shouldApply(null, "Moderator", 1_000L))
        assertFalse(MemberLabelStore.shouldApply(null, "", 1_000L))
    }

    @Test
    fun newerUpdateWinsAndOlderOneIsIgnored() {
        val stored = Entry("Moderator", 2_000L)
        assertTrue(MemberLabelStore.shouldApply(stored, "Admin", 3_000L))
        assertFalse(MemberLabelStore.shouldApply(stored, "Old label", 1_000L))
    }

    @Test
    fun removalSticksAgainstOlderHistory() {
        // The member removed their label at 5s. A history member list from before must not
        // bring it back.
        val removed = Entry("", 5_000L)
        assertFalse(MemberLabelStore.shouldApply(removed, "Moderator", 4_000L))
        assertTrue(MemberLabelStore.shouldApply(removed, "Moderator", 6_000L))
    }

    @Test
    fun updateWithUnknownTimeOnlyFillsAGap() {
        assertFalse(MemberLabelStore.shouldApply(Entry("Moderator", 2_000L), "Other", 0L))
        assertTrue(MemberLabelStore.shouldApply(Entry("", 0L), "Moderator", 0L))
    }

    @Test
    fun sameLabelOnlyRefreshesItsTime() {
        val stored = Entry("Moderator", 2_000L)
        assertTrue(MemberLabelStore.shouldApply(stored, "Moderator", 3_000L))
        assertFalse(MemberLabelStore.shouldApply(stored, "Moderator", 2_000L))
    }

    @Test
    fun storedValuesRoundTripAndOldFormatStillReads() {
        val entry = Entry("Credit card abuser", 1_700_000_000_000L)
        assertEquals(entry, MemberLabelStore.decode(MemberLabelStore.encode(entry)))
        // Labels saved by older builds were just the text.
        assertEquals(Entry("Moderator", 0L), MemberLabelStore.decode("Moderator"))
    }

    @Test
    fun labelsAreCleanedAndCapped() {
        assertEquals("ab", MemberLabelStore.cleanLabel("  a\u0007b\n "))
        assertEquals(60, MemberLabelStore.cleanLabel("x".repeat(100)).length)
    }
}

package com.wa.beastclient.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shared and picked documents go out under the name they had, like in WhatsApp. */
class OutboundFileNameTest {

    @Test
    fun theRealNameIsKept() {
        assertEquals("Invoice March.pdf", outboundDocumentName("Invoice March.pdf", "pdf", "file_1"))
        assertEquals("archive.tar.gz", outboundDocumentName("archive.tar.gz", "gz", "file_1"))
    }

    @Test
    fun aMissingExtensionComesFromTheType() {
        assertEquals("Invoice.pdf", outboundDocumentName("Invoice", "pdf", "file_1"))
        assertEquals("notes", outboundDocumentName("notes", "bin", "file_1"))
        assertEquals("notes", outboundDocumentName("notes", null, "file_1"))
    }

    @Test
    fun noNameFallsBack() {
        assertEquals("file_1.pdf", outboundDocumentName(null, "pdf", "file_1"))
        assertEquals("file_1.pdf", outboundDocumentName("   ", "pdf", "file_1"))
        assertEquals("file_1", outboundDocumentName("", "bin", "file_1"))
    }

    @Test
    fun foldersAndBadCharactersAreRemoved() {
        assertEquals("a.pdf", outboundDocumentName("../../etc/a.pdf", "pdf", "f"))
        assertEquals("a.pdf", outboundDocumentName("C:\\docs\\a.pdf", "pdf", "f"))
        assertEquals("Q1 report.pdf", outboundDocumentName("Q1 <report>?.pdf", "pdf", "f"))
        assertEquals("line.pdf", outboundDocumentName("li\nne.pdf", "pdf", "f"))
        assertEquals("f.pdf", outboundDocumentName("...", "pdf", "f"))
    }

    @Test
    fun longNamesAreShortenedButKeepTheExtension() {
        val name = outboundDocumentName("x".repeat(300) + ".docx", "docx", "f")
        assertTrue(name.length <= 120)
        assertTrue(name.endsWith(".docx"))
    }

    @Test
    fun theExtensionIsReadFromAName() {
        assertEquals("docx", extensionOfName("Report.DOCX"))
        assertNull(extensionOfName("Report"))
        assertNull(extensionOfName(null))
        assertNull(extensionOfName("my file.has spaces"))
    }
}

package com.wa.beastclient.core.links

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Files and text shared from other apps reach Wupp, however the other app packs them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IncomingShareTest {

    private val pdf = Uri.parse("content://files.example/doc/Invoice.pdf")
    private val photo = Uri.parse("content://files.example/img/1.jpg")

    private fun send(type: String = "application/pdf") = Intent(Intent.ACTION_SEND).setType(type)

    @Test
    fun theUsualStreamExtraIsRead() {
        val share = readIncomingShare(send().putExtra(Intent.EXTRA_STREAM, pdf))!!
        assertEquals(listOf(pdf), share.uris)
        assertEquals("application/pdf", share.mimeType)
    }

    @Test
    fun severalFilesAreRead() {
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(pdf, photo))
        assertEquals(listOf(pdf, photo), readIncomingShare(intent)!!.uris)
    }

    @Test
    fun aPathSentAsTextIsRead() {
        val share = readIncomingShare(send().putExtra(Intent.EXTRA_STREAM, pdf.toString()))!!
        assertEquals(listOf(pdf), share.uris)
    }

    @Test
    fun pathsSentAsATextListAreRead() {
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .putStringArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(pdf.toString(), photo.toString()))
        assertEquals(listOf(pdf, photo), readIncomingShare(intent)!!.uris)
    }

    @Test
    fun aFileOnlyInTheClipDataIsRead() {
        val intent = send().apply { clipData = ClipData.newRawUri("", pdf) }
        assertEquals(listOf(pdf), readIncomingShare(intent)!!.uris)
    }

    @Test
    fun aFileOnlyInTheIntentDataIsRead() {
        val intent = Intent(Intent.ACTION_SEND).setDataAndType(pdf, "application/pdf")
        assertEquals(listOf(pdf), readIncomingShare(intent)!!.uris)
    }

    @Test
    fun webLinksAreNotTreatedAsFiles() {
        val share = readIncomingShare(send().putExtra(Intent.EXTRA_STREAM, Uri.parse("https://example.com/a.pdf")))!!
        assertTrue(share.uris.isEmpty())
        assertTrue(share.isEmpty)
    }

    @Test
    fun rawFilePathsAreNeverRead() {
        val fileUri = Uri.parse("file:///data/data/com.wa.beastclient/databases/session.db")
        assertTrue(readIncomingShare(send().putExtra(Intent.EXTRA_STREAM, fileUri))!!.isEmpty)
        assertTrue(readIncomingShare(send().putExtra(Intent.EXTRA_STREAM, "/data/data/com.wa.beastclient/x"))!!.isEmpty)
    }

    @Test
    fun linksToWuppsOwnFilesAreNeverRead() {
        val own = Uri.parse("content://com.wa.beastclient.fileprovider/wupp_internal_files/session.db")
        val share = readIncomingShare(
            send().putExtra(Intent.EXTRA_STREAM, own),
            ownPackage = "com.wa.beastclient"
        )!!
        assertTrue(share.isEmpty)
        // Another app whose name only starts the same way is still fine.
        val other = Uri.parse("content://com.wa.beastclientextra.files/doc.pdf")
        assertEquals(
            listOf(other),
            readIncomingShare(send().putExtra(Intent.EXTRA_STREAM, other), ownPackage = "com.wa.beastclient")!!.uris
        )
    }

    @Test
    fun textIsKeptAlongsideFiles() {
        val share = readIncomingShare(
            send().putExtra(Intent.EXTRA_STREAM, pdf).putExtra(Intent.EXTRA_TEXT, "The invoice")
        )!!
        assertEquals("The invoice", share.text)
        assertEquals(listOf(pdf), share.uris)
    }

    @Test
    fun textOnlyInTheClipDataIsRead() {
        val intent = send("text/plain").apply { clipData = ClipData.newPlainText("", "hello") }
        assertEquals("hello", readIncomingShare(intent)!!.text)
    }

    @Test
    fun anEmptyShareIsFlagged() {
        assertTrue(readIncomingShare(send())!!.isEmpty)
    }

    @Test
    fun otherIntentsAreNotShares() {
        assertNull(readIncomingShare(Intent(Intent.ACTION_VIEW, pdf)))
        assertNull(readIncomingShare(null))
    }
}

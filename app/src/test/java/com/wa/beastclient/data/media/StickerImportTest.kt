package com.wa.beastclient.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StickerImportTest {

    @Test
    fun importsWebpStickersRawAndDeduplicatesExisting() {
        val tempDir = Files.createTempDirectory("sticker_import_test").toFile()
        try {
            val destDir = File(tempDir, "custom")
            val srcWebp1 = File(tempDir, "anim1.webp").apply { writeBytes("RIFF1234WEBPanim".toByteArray()) }
            val srcWebp2 = File(tempDir, "static2.webp").apply { writeBytes("RIFF5678WEBPstatic".toByteArray()) }
            val nonWebp = File(tempDir, "ignored.png").apply { writeBytes("PNGDATA".toByteArray()) }

            val (firstList, summary1) = CustomStickerStore.importWebpFilesToDir(
                stickersDir = destDir,
                sourceFiles = listOf(srcWebp1, nonWebp),
                existingItems = emptyList()
            )
            assertEquals(1, summary1.importedCount)
            assertEquals(0, summary1.skippedCount)
            assertEquals(1, firstList.size)
            assertTrue(File(firstList.first().filePath).readBytes().contentEquals(srcWebp1.readBytes()))

            // Second import with one duplicate and one new webp
            val (secondList, summary2) = CustomStickerStore.importWebpFilesToDir(
                stickersDir = destDir,
                sourceFiles = listOf(srcWebp1, srcWebp2),
                existingItems = firstList
            )
            assertEquals(1, summary2.importedCount)
            assertEquals(1, summary2.skippedCount)
            assertEquals(2, secondList.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

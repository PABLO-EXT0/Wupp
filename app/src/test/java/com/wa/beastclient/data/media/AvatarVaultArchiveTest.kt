package com.wa.beastclient.data.media

import com.wa.beastclient.core.service.WaRealtimeService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AvatarVaultArchiveTest {

    @Test
    fun archivingIdenticalAvatarDeduplicatesAndChangedAvatarKeepsBoth() {
        val tempDir = Files.createTempDirectory("avatar_vault_test").toFile()
        try {
            val vaultDir = File(tempDir, "vault/avatars")
            val oldSrc = File(tempDir, "old.jpg").apply { writeBytes("avatar-bytes-v1".toByteArray()) }
            val newSrc = File(tempDir, "new.jpg").apply { writeBytes("avatar-bytes-v2".toByteArray()) }

            val first = EagerMediaVault.archiveAvatarFileToDir(
                vaultDir = vaultDir,
                sourceFile = oldSrc,
                jid = "15551234567@s.whatsapp.net",
                displayName = "Alice Doe",
                timestampMs = 1_700_000_000_000L
            )
            assertNotNull(first)
            assertEquals("Alice Doe", EagerMediaVault.parseAvatarVaultDisplayTitle(first!!))

            // Identical bytes re-archived should reuse the existing file (no duplicate).
            val dup = EagerMediaVault.archiveAvatarFileToDir(
                vaultDir = vaultDir,
                sourceFile = oldSrc,
                jid = "15551234567@s.whatsapp.net",
                displayName = "Alice Doe",
                timestampMs = 1_700_000_050_000L
            )
            assertEquals(first.absolutePath, dup?.absolutePath)
            assertEquals(1, vaultDir.listFiles()?.size)

            // Changed picture keeps BOTH old and new files in vault/avatars.
            val changed = EagerMediaVault.archiveAvatarFileToDir(
                vaultDir = vaultDir,
                sourceFile = newSrc,
                jid = "15551234567@s.whatsapp.net",
                displayName = "Alice Doe",
                timestampMs = 1_700_000_100_000L
            )
            assertNotNull(changed)
            assertNotEquals(first.absolutePath, changed!!.absolutePath)
            val archived = vaultDir.listFiles()?.toList().orEmpty()
            assertEquals(2, archived.size)
            assertTrue(archived.any { it.readText() == "avatar-bytes-v1" })
            assertTrue(archived.any { it.readText() == "avatar-bytes-v2" })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun lowResPreviewIsSkippedAndReplacedOnceHdArrives() {
        val tempDir = Files.createTempDirectory("avatar_hd_test").toFile()
        try {
            val vaultDir = File(tempDir, "vault/avatars")
            val lowRes = File(tempDir, "thumb_96.jpg").apply { writeBytes("low-res-preview".toByteArray()) }
            val hdNew = File(tempDir, "hd_640.jpg").apply { writeBytes("hd-full-photo".toByteArray()) }
            val dims: (File) -> Int = { file ->
                when {
                    file.readText() == "low-res-preview" -> 96
                    file.readText() == "hd-full-photo" -> 640
                    else -> 0
                }
            }

            // Default HD-first mode skips pixelated <300px thumbnails
            val skipped = EagerMediaVault.archiveAvatarFileToDir(
                vaultDir = vaultDir,
                sourceFile = lowRes,
                jid = "15551234567@s.whatsapp.net",
                displayName = "Alice Doe",
                timestampMs = 1_700_000_000_000L,
                allowLowRes = false,
                measureMaxDim = dims
            )
            assertEquals(null, skipped)

            // Even if a legacy low-res preview existed, archiving HD deletes the low-res copy
            val legacyLow = EagerMediaVault.archiveAvatarFileToDir(
                vaultDir = vaultDir,
                sourceFile = lowRes,
                jid = "15551234567@s.whatsapp.net",
                displayName = "Alice Doe",
                timestampMs = 1_700_000_010_000L,
                allowLowRes = true,
                measureMaxDim = dims
            )
            assertNotNull(legacyLow)
            assertEquals(1, vaultDir.listFiles()?.size)

            val savedHd = EagerMediaVault.archiveAvatarFileToDir(
                vaultDir = vaultDir,
                sourceFile = hdNew,
                jid = "15551234567@s.whatsapp.net",
                displayName = "Alice Doe",
                timestampMs = 1_700_000_020_000L,
                allowLowRes = false,
                measureMaxDim = dims
            )
            assertNotNull(savedHd)
            val remaining = vaultDir.listFiles()?.toList().orEmpty()
            assertEquals(1, remaining.size)
            assertEquals("hd-full-photo", remaining.first().readText())

            // Direct prune helper also cleans up any lingering low-res copy when HD exists
            EagerMediaVault.archiveAvatarFileToDir(
                vaultDir = vaultDir,
                sourceFile = lowRes,
                jid = "15551234567@s.whatsapp.net",
                displayName = "Alice Doe",
                timestampMs = 1_700_000_030_000L,
                allowLowRes = true,
                measureMaxDim = dims
            )
            assertEquals(2, vaultDir.listFiles()?.size)
            val deletedCount = EagerMediaVault.pruneLowResAvatarsInDir(vaultDir, dims)
            assertEquals(1, deletedCount)
            assertEquals(1, vaultDir.listFiles()?.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun excludedContactsAreSkippedInBothAllAndSelectedModes() {
        val alice = "15551111111@s.whatsapp.net"
        val bob = "15552222222@s.whatsapp.net"
        val group = "120363000000000000@g.us"

        assertTrue(WaRealtimeService.isAvatarVaultTargetEligible(alice, false, emptySet(), emptySet()))
        assertFalse(WaRealtimeService.isAvatarVaultTargetEligible(alice, false, emptySet(), setOf(alice)))
        assertFalse(WaRealtimeService.isAvatarVaultTargetEligible(alice, true, setOf(alice, bob), setOf(alice)))
        assertTrue(WaRealtimeService.isAvatarVaultTargetEligible(bob, true, setOf(alice, bob), setOf(alice)))
        assertFalse(WaRealtimeService.isAvatarVaultTargetEligible(group, false, emptySet(), emptySet()))
    }
}

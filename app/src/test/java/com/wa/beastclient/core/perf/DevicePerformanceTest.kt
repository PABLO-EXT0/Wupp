package com.wa.beastclient.core.perf

import com.wa.beastclient.core.perf.DevicePerformance.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePerformanceTest {

    private fun classify(
        sdk: Int = 34,
        lowRam: Boolean = false,
        mpc: Int = 0,
        ramMb: Long = 8_000,
        cores: Int = 8
    ) = DevicePerformance.classify(sdk, lowRam, mpc, ramMb, cores)

    @Test
    fun lowRamFlagIsAlwaysLow() {
        assertEquals(Tier.LOW, classify(lowRam = true, mpc = 34, ramMb = 12_000))
    }

    @Test
    fun fourGigPhonesAreLow() {
        // A "4 GB" phone reports ~3.6 GB of total memory.
        assertEquals(Tier.LOW, classify(ramMb = 3_600))
        assertEquals(Tier.LOW, classify(ramMb = 2_800))
    }

    @Test
    fun phonesBeforeAndroid12AreLow() {
        // No RenderEffect blur there anyway.
        assertEquals(Tier.LOW, classify(sdk = 30, ramMb = 12_000))
    }

    @Test
    fun declaredPerformanceClassIsTrusted() {
        assertEquals(Tier.HIGH, classify(mpc = 33, ramMb = 6_000, cores = 8))
        assertEquals(Tier.HIGH, classify(mpc = 34, ramMb = 6_000, cores = 8))
        assertEquals(Tier.MID, classify(mpc = 31, ramMb = 6_000, cores = 8))
        // A declared class lifts a 5 GB phone out of LOW.
        assertEquals(Tier.MID, classify(mpc = 31, ramMb = 5_000))
    }

    @Test
    fun undeclaredPhonesGoByRamAndCores() {
        assertEquals(Tier.LOW, classify(ramMb = 5_400))
        assertEquals(Tier.MID, classify(ramMb = 5_800, cores = 8))
        assertEquals(Tier.MID, classify(ramMb = 7_600, cores = 6))
        assertEquals(Tier.HIGH, classify(ramMb = 7_600, cores = 8))
        assertEquals(Tier.HIGH, classify(ramMb = 11_500, cores = 8))
    }

    @Test
    fun unknownRamDoesNotForceLow() {
        // totalMem of 0 means we couldn't read it; don't punish the phone for that.
        assertEquals(Tier.MID, classify(ramMb = 0, cores = 8))
    }

    @Test
    fun smoothModeAutoFollowsTier() {
        assertTrue(DevicePerformance.resolveSmoothMode("auto", Tier.LOW))
        assertFalse(DevicePerformance.resolveSmoothMode("auto", Tier.MID))
        assertFalse(DevicePerformance.resolveSmoothMode("auto", Tier.HIGH))
        // Anything unexpected behaves like auto.
        assertTrue(DevicePerformance.resolveSmoothMode("", Tier.LOW))
    }

    @Test
    fun smoothModeUserChoiceWins() {
        assertTrue(DevicePerformance.resolveSmoothMode("on", Tier.HIGH))
        assertFalse(DevicePerformance.resolveSmoothMode("off", Tier.LOW))
    }

    @Test
    fun budgetChipsAreLowWhateverTheirRam() {
        // Redmi 13 4G (#571): Helio G91 Ultra with 8 GB used to count as HIGH.
        assertEquals(Tier.LOW, DevicePerformance.classify(36, false, 0, 7_600, 8, "Mediatek", "MT6769Z"))
        assertEquals(Tier.LOW, DevicePerformance.classify(34, false, 0, 5_800, 8, "Spreadtrum", "T606"))
        assertEquals(Tier.LOW, DevicePerformance.classify(34, false, 0, 7_600, 8, "QTI", "SM6225"))
        // A declared performance class still wins over the chip list.
        assertEquals(Tier.HIGH, DevicePerformance.classify(34, false, 33, 7_600, 8, "Mediatek", "MT6789"))
        // Strong chips keep going by RAM.
        assertEquals(Tier.HIGH, DevicePerformance.classify(34, false, 0, 7_600, 8, "QTI", "SM8550"))
        assertEquals(Tier.HIGH, DevicePerformance.classify(34, false, 0, 7_600, 8, "Mediatek", "MT6983"))
    }

    @Test
    fun budgetChipFamilies() {
        assertTrue(DevicePerformance.isBudgetChip("Mediatek", "MT6789"))
        assertTrue(DevicePerformance.isBudgetChip("Mediatek", "MT6833V"))
        assertTrue(DevicePerformance.isBudgetChip("Unisoc", "ums9230"))
        assertTrue(DevicePerformance.isBudgetChip("QTI", "SM4350"))
        assertTrue(DevicePerformance.isBudgetChip("QTI", "SDM450"))
        assertTrue(DevicePerformance.isBudgetChip("Samsung", "s5e3830"))
        assertFalse(DevicePerformance.isBudgetChip("QTI", "SM6375"))
        assertFalse(DevicePerformance.isBudgetChip("Google", "Tensor G3"))
        assertFalse(DevicePerformance.isBudgetChip("", ""))
    }

    @Test
    fun seenSlowScrollingTurnsAutoOn() {
        assertTrue(DevicePerformance.resolveSmoothMode("auto", Tier.HIGH, seenSlowScrolling = true))
        assertFalse(DevicePerformance.resolveSmoothMode("off", Tier.HIGH, seenSlowScrolling = true))
    }

    @Test
    fun onlyAutoAndOffGetWatched() {
        assertTrue(DevicePerformance.shouldWatchForSlowScrolling("auto", active = false))
        assertFalse(DevicePerformance.shouldWatchForSlowScrolling("auto", active = true))
        assertFalse(DevicePerformance.shouldWatchForSlowScrolling("off", active = false))
        assertFalse(DevicePerformance.shouldWatchForSlowScrolling("on", active = true))
    }
}

package com.wa.beastclient.core.perf

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.mutableIntStateOf

/**
 * Rough idea of how much drawing work this phone can take without dropping frames.
 *
 * Used to decide whether Smooth mode is on when the user leaves it on "auto": live glass blur
 * re-renders the content under the bars on every scroll frame, which mid and low-end GPUs can't
 * keep up with.
 */
object DevicePerformance {

    enum class Tier { LOW, MID, HIGH }

    const val SMOOTH_AUTO = "auto"
    const val SMOOTH_ON = "on"
    const val SMOOTH_OFF = "off"

    @Volatile
    private var cachedTier: Tier? = null

    /** This phone's tier. Worked out once per process; the hardware doesn't change. */
    fun tier(context: Context): Tier {
        cachedTier?.let { return it }
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(memInfo) }
        val tier = classify(
            sdkInt = Build.VERSION.SDK_INT,
            isLowRamDevice = am?.isLowRamDevice == true,
            mediaPerformanceClass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.VERSION.MEDIA_PERFORMANCE_CLASS
            } else {
                0
            },
            totalRamMb = memInfo.totalMem / (1024L * 1024L),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            socManufacturer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER.orEmpty() else "",
            socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else ""
        )
        cachedTier = tier
        return tier
    }

    /**
     * Pure rules behind [tier], kept separate so they can be unit tested.
     *
     * - Android's own low-RAM flag, or under ~4 GB, is always LOW.
     * - Phones that declare a media performance class (Android 12+ certified mid/high-end) are
     *   trusted: class 13+ is HIGH, class 12 is MID.
     * - A budget chip ([isBudgetChip]) is LOW whatever its RAM: an 8 GB Redmi 13 still has a
     *   small Helio GPU that drops to under 20 fps with live blur (#571).
     * - Otherwise RAM and cores decide. Most phones don't declare a class, so a 4–6 GB phone
     *   without one counts as LOW: that's where live blur drops frames.
     */
    fun classify(
        sdkInt: Int,
        isLowRamDevice: Boolean,
        mediaPerformanceClass: Int,
        totalRamMb: Long,
        cpuCores: Int,
        socManufacturer: String = "",
        socModel: String = ""
    ): Tier {
        if (isLowRamDevice) return Tier.LOW
        // totalMem reports a bit less than the marketed size (a "4 GB" phone shows ~3.6 GB).
        if (totalRamMb in 1 until 3_500) return Tier.LOW
        // Live RenderEffect blur needs Android 12 anyway; older phones get the frosted look.
        if (sdkInt < Build.VERSION_CODES.S) return Tier.LOW
        if (mediaPerformanceClass >= Build.VERSION_CODES.TIRAMISU) return Tier.HIGH
        if (mediaPerformanceClass >= Build.VERSION_CODES.S) return Tier.MID
        if (isBudgetChip(socManufacturer, socModel)) return Tier.LOW
        if (totalRamMb in 1 until 5_500) return Tier.LOW
        if (totalRamMb >= 7_500 && cpuCores >= 8) return Tier.HIGH
        return Tier.MID
    }

    /**
     * Chips whose GPU can't keep up with live blur, from the name Android 12+ reports
     * (`Build.SOC_MODEL`). Our own short list of families, not a per-model table:
     * - MediaTek Helio and older (MT67xx), plus the entry Dimensity chips (MT6833, MT6835, MT6853)
     * - every Unisoc (Spreadtrum) chip
     * - Snapdragon 4-series, and the 662/665/680 (SM6115, SM6125, SM6225)
     * - Exynos 850 and 1330
     * Phones this misses still get Smooth mode once Wupp sees them scroll slowly ([rememberSlowPhone]).
     */
    fun isBudgetChip(manufacturer: String, model: String): Boolean {
        val maker = manufacturer.trim().lowercase()
        val soc = model.trim().uppercase()
        if (soc.isEmpty() && maker.isEmpty()) return false
        if ("unisoc" in maker || "spreadtrum" in maker) return true
        if (soc.startsWith("MT67")) return true
        if (soc.startsWith("MT6833") || soc.startsWith("MT6835") || soc.startsWith("MT6853")) return true
        if (soc.startsWith("SM4") || soc.startsWith("SDM4") || soc.startsWith("MSM89")) return true
        if (soc.startsWith("SM6115") || soc.startsWith("SM6125") || soc.startsWith("SM6225")) return true
        if (soc.startsWith("S5E3830") || soc.startsWith("S5E8535")) return true
        return false
    }

    private const val PREFS = "wupp_perf"
    private const val KEY_SLOW_PHONE = "seen_slow_scrolling"

    /** What Wupp learned on this phone: scrolling was slow with the blur on. Device-wide, not per account. */
    @Volatile
    private var seenSlow: Boolean? = null

    /** Bumped when [seenSlow] changes, so screens reading Smooth mode redraw. */
    private val seenSlowVersion = mutableIntStateOf(0)

    private fun seenSlowScrolling(context: Context): Boolean {
        seenSlowVersion.intValue
        return seenSlow ?: context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SLOW_PHONE, false)
            .also { seenSlow = it }
    }

    /**
     * Scrolling stayed slow while Smooth mode was on "auto" and off: turn it on from now on.
     * Main thread only. Returns false if it was already learned.
     */
    fun rememberSlowPhone(context: Context): Boolean {
        if (seenSlowScrolling(context)) return false
        seenSlow = true
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SLOW_PHONE, true).apply()
        seenSlowVersion.intValue++
        return true
    }

    /** Whether Smooth mode is on for this phone with the user's [pref] ("auto", "on" or "off"). */
    fun smoothModeActive(context: Context, pref: String): Boolean =
        resolveSmoothMode(pref, tier(context), seenSlowScrolling(context))

    /** True when Wupp should watch scrolling to decide for itself: "auto" and still off. */
    fun shouldWatchForSlowScrolling(pref: String, active: Boolean): Boolean =
        pref != SMOOTH_ON && pref != SMOOTH_OFF && !active

    /**
     * Pure rule behind [smoothModeActive]: "auto" turns it on for LOW phones, and for any phone
     * Wupp has seen scroll slowly. An explicit "on" or "off" always wins.
     */
    fun resolveSmoothMode(pref: String, tier: Tier, seenSlowScrolling: Boolean = false): Boolean = when (pref) {
        SMOOTH_ON -> true
        SMOOTH_OFF -> false
        else -> tier == Tier.LOW || seenSlowScrolling
    }
}

package com.wa.beastclient.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

/** "Follow phone theme": light when the phone is light, dark when it's dark. */
class FollowSystemThemeTest {

    @Test
    fun switchOffKeepsThePickedTheme() {
        assertEquals(WuppThemeMode.SYNTHWAVE, resolveFollowSystemTheme(WuppThemeMode.SYNTHWAVE, follow = false, systemDark = false))
        assertEquals(WuppThemeMode.LIGHT, resolveFollowSystemTheme(WuppThemeMode.LIGHT, follow = false, systemDark = true))
    }

    @Test
    fun aPickedThemeThatMatchesThePhoneIsKept() {
        assertEquals(WuppThemeMode.EMBER, resolveFollowSystemTheme(WuppThemeMode.EMBER, follow = true, systemDark = true))
        assertEquals(WuppThemeMode.SAKURA, resolveFollowSystemTheme(WuppThemeMode.SAKURA, follow = true, systemDark = false))
    }

    @Test
    fun aDarkPickInLightModeTurnsLight() {
        assertEquals(WuppThemeMode.LIGHT, resolveFollowSystemTheme(WuppThemeMode.GLACIER, follow = true, systemDark = false))
    }

    @Test
    fun aLightPickInDarkModeTurnsDark() {
        assertEquals(WuppThemeMode.AMOLED, resolveFollowSystemTheme(WuppThemeMode.PAPER_INK, follow = true, systemDark = true))
    }
}

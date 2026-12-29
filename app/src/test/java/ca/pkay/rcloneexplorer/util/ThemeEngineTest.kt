package ca.pkay.rcloneexplorer.util

import androidx.appcompat.app.AppCompatDelegate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeEngineTest {

    @Test
    fun standardModes_resolveLightDarkAmoledAndFollowSystem() {
        val light = ThemeEngine.resolveConfig("2", false, false, null, "ocean_blue", true, true)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, light.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.LIGHT, light.effectiveMode)
        assertFalse(light.isDark)
        assertFalse(light.isAmoled)
        assertFalse(light.useMaterialYou)
        assertEquals(ThemeEngine.AccentPalette.OCEAN_BLUE, light.accent)

        val dark = ThemeEngine.resolveConfig("1", false, false, null, "emerald", false, true)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, dark.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.DARK, dark.effectiveMode)
        assertTrue(dark.isDark)
        assertFalse(dark.isAmoled)
        assertEquals(ThemeEngine.AccentPalette.EMERALD, dark.accent)

        val amoled = ThemeEngine.resolveConfig("3", false, false, null, "rose", false, true)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, amoled.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.AMOLED, amoled.effectiveMode)
        assertTrue(amoled.isDark)
        assertTrue(amoled.isAmoled)
        assertEquals(ThemeEngine.AccentPalette.ROSE, amoled.accent)

        val autoLight = ThemeEngine.resolveConfig("0", true, false, null, "slate_teal", false, true)
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, autoLight.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.LIGHT, autoLight.effectiveMode)
        assertFalse(autoLight.isAmoled)

        val autoDark = ThemeEngine.resolveConfig("0", false, false, null, "slate_teal", true, true)
        assertEquals(ThemeEngine.EffectiveMode.DARK, autoDark.effectiveMode)

        val autoAmoled = ThemeEngine.resolveConfig("0", true, false, null, "amber", true, true)
        assertEquals(ThemeEngine.EffectiveMode.AMOLED, autoAmoled.effectiveMode)
        assertTrue(autoAmoled.isAmoled)
        assertEquals(ThemeEngine.AccentPalette.AMBER, autoAmoled.accent)
    }

    @Test
    fun materialYou_isIsolatedFromAccentAndHasThreeModesOnly() {
        val myLight = ThemeEngine.resolveConfig("3", true, true, "light", "rose", true, true)
        assertTrue(myLight.useMaterialYou)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, myLight.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.LIGHT, myLight.effectiveMode)
        assertEquals(ThemeEngine.AccentPalette.DEFAULT, myLight.accent)

        val myDark = ThemeEngine.resolveConfig("2", false, true, "dark", "violet", false, true)
        assertTrue(myDark.useMaterialYou)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, myDark.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.DARK, myDark.effectiveMode)
        assertEquals(ThemeEngine.AccentPalette.DEFAULT, myDark.accent)

        val myAmoled = ThemeEngine.resolveConfig("2", false, true, "amoled", "coral", false, true)
        assertTrue(myAmoled.useMaterialYou)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, myAmoled.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.AMOLED, myAmoled.effectiveMode)
        assertTrue(myAmoled.isAmoled)
        assertEquals(ThemeEngine.AccentPalette.DEFAULT, myAmoled.accent)

        // Invalid Material You mode falls back safely to DARK (never FOLLOW_SYSTEM).
        val invalidMy = ThemeEngine.resolveConfig("0", false, true, "follow_system", "indigo", false, true)
        assertEquals(ThemeEngine.EffectiveMode.DARK, invalidMy.effectiveMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, invalidMy.nightMode)
        assertEquals(listOf("light", "dark", "amoled"), ThemeEngine.MaterialYouMode.entries.map { it.prefValue })
    }

    @Test
    fun unsupportedDynamicColors_fallsBackToStandardAccentTheme() {
        val fallback = ThemeEngine.resolveConfig(
            themeModeRaw = "3",
            amoledInAuto = false,
            useMaterialYouPref = true,
            materialYouModeRaw = "light",
            accentPref = "sky",
            systemIsDark = false,
            dynamicColorSupported = false
        )
        assertFalse(fallback.useMaterialYou)
        assertEquals(ThemeEngine.EffectiveMode.AMOLED, fallback.effectiveMode)
        assertEquals(ThemeEngine.AccentPalette.SKY, fallback.accent)
    }

    @Test
    fun invalidThemeAndAccentPrefs_fallBackSafely() {
        val config = ThemeEngine.resolveConfig("invalid", false, false, null, "unknown", true, true)
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, config.nightMode)
        assertEquals(ThemeEngine.EffectiveMode.DARK, config.effectiveMode)
        assertEquals(ThemeEngine.AccentPalette.SLATE_TEAL, config.accent)
        assertEquals(10, ThemeEngine.AccentPalette.entries.size)
        assertEquals(10, ThemeEngine.AccentPalette.entries.map { it.prefValue }.toSet().size)
    }
}

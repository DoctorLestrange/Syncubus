package ca.pkay.rcloneexplorer.util

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.util.TypedValue
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowInsetsControllerCompat
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import com.google.android.material.color.DynamicColors

object ThemeEngine {

    const val MODE_FOLLOW_SYSTEM = 0
    const val MODE_DARK = 1
    const val MODE_LIGHT = 2
    const val MODE_AMOLED = 3

    const val PREF_DYNAMIC_COLORS = "pref_dynamic_colors"
    const val PREF_MATERIAL_YOU_MODE = "pref_material_you_mode"
    const val PREF_AMOLED_IN_AUTO = "pref_amoled_in_auto"
    const val PREF_ACCENT_COLOR = "pref_accent_color"

    enum class EffectiveMode {
        LIGHT,
        DARK,
        AMOLED
    }

    enum class MaterialYouMode(val prefValue: String) {
        LIGHT("light"),
        DARK("dark"),
        AMOLED("amoled");

        companion object {
            fun fromPref(value: String?): MaterialYouMode =
                entries.firstOrNull { it.prefValue == value } ?: DARK
        }
    }

    enum class AccentPalette(
        val prefValue: String,
        @StringRes val labelRes: Int,
        @StyleRes val overlayStyleRes: Int,
        @ColorInt val lightPreviewColor: Int,
        @ColorInt val darkPreviewColor: Int
    ) {
        SLATE_TEAL("slate_teal", R.string.accent_slate_teal, R.style.ThemeOverlay_Syncubus_Accent_SlateTeal, 0xFF0E7490.toInt(), 0xFF67C7D6.toInt()),
        OCEAN_BLUE("ocean_blue", R.string.accent_ocean_blue, R.style.ThemeOverlay_Syncubus_Accent_OceanBlue, 0xFF1D4ED8.toInt(), 0xFF8AB4F8.toInt()),
        EMERALD("emerald", R.string.accent_emerald, R.style.ThemeOverlay_Syncubus_Accent_Emerald, 0xFF047857.toInt(), 0xFF6EE7B7.toInt()),
        INDIGO("indigo", R.string.accent_indigo, R.style.ThemeOverlay_Syncubus_Accent_Indigo, 0xFF4338CA.toInt(), 0xFFA5B4FC.toInt()),
        VIOLET("violet", R.string.accent_violet, R.style.ThemeOverlay_Syncubus_Accent_Violet, 0xFF7C3AED.toInt(), 0xFFC4B5FD.toInt()),
        ROSE("rose", R.string.accent_rose, R.style.ThemeOverlay_Syncubus_Accent_Rose, 0xFFBE123C.toInt(), 0xFFFDA4AF.toInt()),
        AMBER("amber", R.string.accent_amber, R.style.ThemeOverlay_Syncubus_Accent_Amber, 0xFFB45309.toInt(), 0xFFFCD34D.toInt()),
        CORAL("coral", R.string.accent_coral, R.style.ThemeOverlay_Syncubus_Accent_Coral, 0xFFC2410C.toInt(), 0xFFFDBA74.toInt()),
        SKY("sky", R.string.accent_sky, R.style.ThemeOverlay_Syncubus_Accent_Sky, 0xFF0369A1.toInt(), 0xFF7DD3FC.toInt()),
        GRAPHITE("graphite", R.string.accent_graphite, R.style.ThemeOverlay_Syncubus_Accent_Graphite, 0xFF334155.toInt(), 0xFFCBD5E1.toInt());

        companion object {
            val DEFAULT: AccentPalette = SLATE_TEAL

            fun fromPref(value: String?): AccentPalette =
                entries.firstOrNull { it.prefValue == value } ?: DEFAULT
        }
    }

    data class ThemeConfig(
        val nightMode: Int,
        val effectiveMode: EffectiveMode,
        val useMaterialYou: Boolean,
        val accent: AccentPalette
    ) {
        val isDark: Boolean get() = effectiveMode != EffectiveMode.LIGHT
        val isAmoled: Boolean get() = effectiveMode == EffectiveMode.AMOLED
    }

    /**
     * Pure resolution logic (JVM unit-testable).
     * Guarantees Material You and Accent Colors are completely isolated, and Material You
     * strictly exposes Light, Dark, and AMOLED modes.
     */
    fun resolveConfig(
        themeModeRaw: String?,
        amoledInAuto: Boolean,
        useMaterialYouPref: Boolean,
        materialYouModeRaw: String?,
        accentPref: String?,
        systemIsDark: Boolean,
        dynamicColorSupported: Boolean
    ): ThemeConfig {
        val useMaterialYou = dynamicColorSupported && useMaterialYouPref
        if (useMaterialYou) {
            return when (MaterialYouMode.fromPref(materialYouModeRaw)) {
                MaterialYouMode.LIGHT -> ThemeConfig(
                    nightMode = AppCompatDelegate.MODE_NIGHT_NO,
                    effectiveMode = EffectiveMode.LIGHT,
                    useMaterialYou = true,
                    accent = AccentPalette.DEFAULT
                )
                MaterialYouMode.DARK -> ThemeConfig(
                    nightMode = AppCompatDelegate.MODE_NIGHT_YES,
                    effectiveMode = EffectiveMode.DARK,
                    useMaterialYou = true,
                    accent = AccentPalette.DEFAULT
                )
                MaterialYouMode.AMOLED -> ThemeConfig(
                    nightMode = AppCompatDelegate.MODE_NIGHT_YES,
                    effectiveMode = EffectiveMode.AMOLED,
                    useMaterialYou = true,
                    accent = AccentPalette.DEFAULT
                )
            }
        }

        val parsedMode = themeModeRaw?.toIntOrNull() ?: MODE_FOLLOW_SYSTEM
        val accent = AccentPalette.fromPref(accentPref)
        return when (parsedMode) {
            MODE_LIGHT -> ThemeConfig(
                nightMode = AppCompatDelegate.MODE_NIGHT_NO,
                effectiveMode = EffectiveMode.LIGHT,
                useMaterialYou = false,
                accent = accent
            )
            MODE_DARK -> ThemeConfig(
                nightMode = AppCompatDelegate.MODE_NIGHT_YES,
                effectiveMode = EffectiveMode.DARK,
                useMaterialYou = false,
                accent = accent
            )
            MODE_AMOLED -> ThemeConfig(
                nightMode = AppCompatDelegate.MODE_NIGHT_YES,
                effectiveMode = EffectiveMode.AMOLED,
                useMaterialYou = false,
                accent = accent
            )
            else -> {
                val effective = if (systemIsDark) {
                    if (amoledInAuto) EffectiveMode.AMOLED else EffectiveMode.DARK
                } else {
                    EffectiveMode.LIGHT
                }
                ThemeConfig(
                    nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                    effectiveMode = effective,
                    useMaterialYou = false,
                    accent = accent
                )
            }
        }
    }

    fun isDynamicColorSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && DynamicColors.isDynamicColorAvailable()

    fun isSystemDark(context: Context): Boolean {
        val uiMode = context.applicationContext.resources.configuration.uiMode
        return (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun resolveCurrentConfig(context: Context): ThemeConfig {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val themeKey = context.getString(R.string.pref_key_theme)
        return resolveConfig(
            themeModeRaw = prefs.getString(themeKey, MODE_FOLLOW_SYSTEM.toString()),
            amoledInAuto = prefs.getBoolean(PREF_AMOLED_IN_AUTO, false),
            useMaterialYouPref = prefs.getBoolean(PREF_DYNAMIC_COLORS, false),
            materialYouModeRaw = prefs.getString(PREF_MATERIAL_YOU_MODE, null),
            accentPref = prefs.getString(PREF_ACCENT_COLOR, AccentPalette.DEFAULT.prefValue),
            systemIsDark = isSystemDark(context),
            dynamicColorSupported = isDynamicColorSupported()
        )
    }

    fun seedMaterialYouModeIfMissing(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (prefs.contains(PREF_MATERIAL_YOU_MODE)) return
        val themeKey = context.getString(R.string.pref_key_theme)
        val currentStandard = resolveConfig(
            themeModeRaw = prefs.getString(themeKey, MODE_FOLLOW_SYSTEM.toString()),
            amoledInAuto = prefs.getBoolean(PREF_AMOLED_IN_AUTO, false),
            useMaterialYouPref = false,
            materialYouModeRaw = null,
            accentPref = null,
            systemIsDark = isSystemDark(context),
            dynamicColorSupported = false
        )
        val initial = when (currentStandard.effectiveMode) {
            EffectiveMode.LIGHT -> MaterialYouMode.LIGHT
            EffectiveMode.DARK -> MaterialYouMode.DARK
            EffectiveMode.AMOLED -> MaterialYouMode.AMOLED
        }
        prefs.edit().putString(PREF_MATERIAL_YOU_MODE, initial.prefValue).apply()
    }

    /**
     * Applies AppCompat night mode and returns `true` if the night mode value changed.
     */
    fun applyNightMode(context: Context): Boolean {
        val config = resolveCurrentConfig(context)
        val previous = AppCompatDelegate.getDefaultNightMode()
        AppCompatDelegate.setDefaultNightMode(config.nightMode)
        return previous != config.nightMode
    }

    /**
     * Applies night mode and theme overlays. Safe to call BEFORE `super.onCreate()` so
     * AppCompatDelegate and restored fragments inherit the final theme immediately.
     */
    fun applyThemeOverlays(activity: Activity): ThemeConfig {
        val config = resolveCurrentConfig(activity)
        AppCompatDelegate.setDefaultNightMode(config.nightMode)

        if (config.useMaterialYou) {
            // Material You is strictly isolated from custom accent colors.
            DynamicColors.applyToActivityIfAvailable(activity)
            if (config.isAmoled) {
                // Override only neutral surfaces/backgrounds to pure black while keeping wallpaper accents.
                activity.theme.applyStyle(R.style.ThemeOverlay_Syncubus_Amoled, true)
            }
        } else {
            if (config.isAmoled) {
                activity.theme.applyStyle(R.style.ThemeOverlay_Syncubus_Amoled, true)
            }
            // Light or Dark/AMOLED tonal variants are picked automatically from values/ vs values-night/.
            activity.theme.applyStyle(config.accent.overlayStyleRes, true)
        }
        return config
    }

    fun applyTheme(activity: Activity) {
        val config = applyThemeOverlays(activity)
        applySystemBars(activity, config)
    }

    @ColorInt
    fun resolveOpaqueBackgroundColor(
        context: Context,
        config: ThemeConfig = resolveCurrentConfig(context)
    ): Int {
        if (config.isAmoled) {
            return Color.BLACK
        }
        val tv = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.colorBackground, tv, true)) {
            if (tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
                return ColorUtils.setAlphaComponent(tv.data, 0xFF)
            }
            if (tv.resourceId != 0) {
                try {
                    return ColorUtils.setAlphaComponent(ContextCompat.getColor(context, tv.resourceId), 0xFF)
                } catch (_: Resources.NotFoundException) {
                    // Fall through to theme default.
                }
            }
        }
        return if (config.isDark) 0xFF0F1115.toInt() else 0xFFF8F9FA.toInt()
    }

    @Suppress("DEPRECATION")
    fun applySystemBars(activity: Activity, config: ThemeConfig = resolveCurrentConfig(activity)) {
        val window = activity.window ?: return
        val bgColor = resolveOpaqueBackgroundColor(activity, config)
        window.setBackgroundDrawable(ColorDrawable(bgColor))
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor

        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        val lightBars = !config.isDark
        insetsController.isAppearanceLightStatusBars = lightBars
        insetsController.isAppearanceLightNavigationBars = lightBars
    }

    fun isDarkTheme(context: Context): Boolean = resolveCurrentConfig(context).isDark
}

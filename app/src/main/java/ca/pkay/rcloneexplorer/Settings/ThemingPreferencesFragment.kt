package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.ColorUtils
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreference
import ca.pkay.rcloneexplorer.Activities.SettingsActivity
import ca.pkay.rcloneexplorer.Dialogs.AccentColorPickerDialog
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.ThemeEngine

class ThemePreviewPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : Preference(context, attrs) {

    var badgeText: CharSequence = ""
        set(value) {
            field = value
            notifyChanged()
        }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        (holder.findViewById(R.id.theme_preview_badge) as? TextView)?.text = badgeText
    }
}

class AccentSwatchPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : Preference(context, attrs) {

    var swatchColor: Int = Color.TRANSPARENT
        set(value) {
            field = value
            notifyChanged()
        }
    var isDarkMode: Boolean = false
        set(value) {
            field = value
            notifyChanged()
        }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val swatch = holder.findViewById(R.id.accent_pref_swatch) as? View ?: return
        val strokeColor = ColorUtils.setAlphaComponent(if (isDarkMode) Color.WHITE else Color.BLACK, 60)
        val strokePx = (1.5f * context.resources.displayMetrics.density).toInt()
        swatch.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(swatchColor)
            setStroke(strokePx, strokeColor)
        }
    }
}

class ThemingPreferencesFragment : PreferenceFragmentCompat(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var sharedPreferences: SharedPreferences
    private var isUpdatingPrefs = false
    private var lastIsDark = false

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_theming_preferences, rootKey)
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        requireActivity().title = getString(R.string.look_and_feel)

        val themeKey = getString(R.string.pref_key_theme)
        val oldKey = getString(R.string.pref_key_theme_old)

        if (sharedPreferences.contains(oldKey)) {
            val migrated = try {
                sharedPreferences.getInt(oldKey, ThemeEngine.MODE_FOLLOW_SYSTEM).toString()
            } catch (_: ClassCastException) {
                sharedPreferences.getString(oldKey, "0") ?: "0"
            }
            sharedPreferences.edit()
                .putString(themeKey, migrated)
                .remove(oldKey)
                .apply()
        }

        lastIsDark = ThemeEngine.resolveCurrentConfig(requireContext()).isDark

        findPreference<Preference>(ThemeEngine.PREF_ACCENT_COLOR)?.setOnPreferenceClickListener {
            if (isAdded && !childFragmentManager.isStateSaved) {
                AccentColorPickerDialog().show(childFragmentManager, "accent_color_picker")
            }
            true
        }

        updatePreferenceVisibilityAndSummary()
        sharedPreferences.registerOnSharedPreferenceChangeListener(this)
    }

    private fun updatePreferenceVisibilityAndSummary() {
        val ctx = context ?: return
        val config = ThemeEngine.resolveCurrentConfig(ctx)
        val dynamicSupported = ThemeEngine.isDynamicColorSupported()
        val themeKey = getString(R.string.pref_key_theme)
        val themeModeRaw = sharedPreferences.getString(themeKey, ThemeEngine.MODE_FOLLOW_SYSTEM.toString())

        val modeLabel = when (config.effectiveMode) {
            ThemeEngine.EffectiveMode.LIGHT -> getString(R.string.light_theme)
            ThemeEngine.EffectiveMode.DARK -> getString(R.string.dark_theme)
            ThemeEngine.EffectiveMode.AMOLED -> getString(R.string.amoled_theme)
        }
        val effectiveLabel = if (!config.useMaterialYou && themeModeRaw == ThemeEngine.MODE_FOLLOW_SYSTEM.toString()) {
            getString(R.string.theme_preview_auto_suffix, modeLabel)
        } else {
            modeLabel
        }
        findPreference<ThemePreviewPreference>("pref_theme_preview")?.badgeText = if (config.useMaterialYou) {
            getString(R.string.theme_preview_mode_material_you, effectiveLabel)
        } else {
            getString(
                R.string.theme_preview_mode_accent,
                effectiveLabel,
                getString(config.accent.labelRes)
            )
        }

        findPreference<SwitchPreference>(ThemeEngine.PREF_DYNAMIC_COLORS)?.apply {
            isVisible = dynamicSupported
            summary = getString(
                if (config.useMaterialYou) {
                    R.string.pref_dynamic_colors_summary_on
                } else {
                    R.string.pref_dynamic_colors_summary
                }
            )
        }

        // Material You and Accent Color modes are strictly separated.
        findPreference<ListPreference>(ThemeEngine.PREF_MATERIAL_YOU_MODE)?.isVisible = config.useMaterialYou
        findPreference<ListPreference>(themeKey)?.isVisible = !config.useMaterialYou
        findPreference<SwitchPreference>(ThemeEngine.PREF_AMOLED_IN_AUTO)?.isVisible =
            !config.useMaterialYou && themeModeRaw == ThemeEngine.MODE_FOLLOW_SYSTEM.toString()

        findPreference<AccentSwatchPreference>(ThemeEngine.PREF_ACCENT_COLOR)?.apply {
            isVisible = !config.useMaterialYou
            summary = getString(config.accent.labelRes)
            isDarkMode = config.isDark
            swatchColor = if (config.isDark) {
                config.accent.darkPreviewColor
            } else {
                config.accent.lightPreviewColor
            }
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (isUpdatingPrefs) return
        val ctx = activity ?: return
        val themeKey = ctx.getString(R.string.pref_key_theme)
        val relevant = key == themeKey ||
            key == ThemeEngine.PREF_AMOLED_IN_AUTO ||
            key == ThemeEngine.PREF_ACCENT_COLOR ||
            key == ThemeEngine.PREF_DYNAMIC_COLORS ||
            key == ThemeEngine.PREF_MATERIAL_YOU_MODE

        if (!relevant) return

        if (key == ThemeEngine.PREF_DYNAMIC_COLORS &&
            sharedPreferences?.getBoolean(ThemeEngine.PREF_DYNAMIC_COLORS, false) == true
        ) {
            isUpdatingPrefs = true
            try {
                ThemeEngine.seedMaterialYouModeIfMissing(ctx)
            } finally {
                isUpdatingPrefs = false
            }
        }

        (ctx as? SettingsActivity)?.markThemeChanged()
        val newConfig = ThemeEngine.resolveCurrentConfig(ctx)
        val nightChanged = ThemeEngine.applyNightMode(ctx)
        val effectiveLightnessChanged = lastIsDark != newConfig.isDark
        lastIsDark = newConfig.isDark

        // AppCompatDelegate already recreates live Activities when night mode switches light<->dark.
        if (!nightChanged || !effectiveLightnessChanged) {
            ctx.recreate()
        }
    }

    override fun onDestroy() {
        if (::sharedPreferences.isInitialized) {
            sharedPreferences.unregisterOnSharedPreferenceChangeListener(this)
        }
        super.onDestroy()
    }
}


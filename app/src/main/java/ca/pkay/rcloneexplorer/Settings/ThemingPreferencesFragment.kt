package ca.pkay.rcloneexplorer.Settings

import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreference
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.ActivityHelper

class ThemingPreferencesFragment : PreferenceFragmentCompat(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var sharedPreferences: SharedPreferences

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_theming_preferences, rootKey)
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        requireActivity().title = getString(R.string.look_and_feel)

        val newKey = getString(R.string.pref_key_theme)
        val oldKey = getString(R.string.pref_key_theme_old)

        if (sharedPreferences.contains(oldKey)) {
            val migrated = try {
                sharedPreferences.getInt(oldKey, ActivityHelper.FOLLOW_SYSTEM).toString()
            } catch (_: ClassCastException) {
                sharedPreferences.getString(oldKey, "0") ?: "0"
            }
            sharedPreferences.edit()
                .putString(newKey, migrated)
                .remove(oldKey)
                .apply()
        }

        findPreference<SwitchPreference>(ActivityHelper.PREF_DYNAMIC_COLORS)?.isVisible =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        sharedPreferences.registerOnSharedPreferenceChangeListener(this)
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        val ctx = activity ?: return
        if (key == ctx.getString(R.string.pref_key_theme) || key == ActivityHelper.PREF_DYNAMIC_COLORS) {
            (ctx as? ca.pkay.rcloneexplorer.Activities.SettingsActivity)?.markThemeChanged()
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

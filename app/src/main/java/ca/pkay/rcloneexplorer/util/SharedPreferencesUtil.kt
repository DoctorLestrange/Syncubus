package ca.pkay.rcloneexplorer.util

import android.content.Context
import androidx.preference.PreferenceManager

class SharedPreferencesUtil {

    companion object {
        const val KEY_LAST_OPEN_TAB = "last_open_tab"
        private const val KEY_LAST_OPEN_FRAGMENT_LEGACY = "last_open_fragment"

        const val TAB_REMOTES = "remotes"
        const val TAB_FAVORITES = "favorites"
        const val TAB_AUTOMATION = "automation"
        const val TAB_LOGS = "logs"

        fun setLastOpenFragment(context: Context, lastFragmentId: Int) {
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context).edit()
            sharedPreferences.putInt(KEY_LAST_OPEN_FRAGMENT_LEGACY, lastFragmentId)
            sharedPreferences.apply()
        }

        fun getLastOpenFragment(context: Context, defaultSelection: Int): Int {
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
            return sharedPreferences.getInt(KEY_LAST_OPEN_FRAGMENT_LEGACY, defaultSelection)
        }

        fun setLastOpenTab(context: Context, tabKey: String) {
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString(KEY_LAST_OPEN_TAB, normalizeTabKey(tabKey))
                .apply()
        }

        fun getLastOpenTab(context: Context, defaultTab: String = TAB_REMOTES): String {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val saved = prefs.getString(KEY_LAST_OPEN_TAB, null)
            return normalizeTabKey(saved ?: defaultTab)
        }

        fun normalizeTabKey(raw: String?): String = when (raw) {
            TAB_REMOTES, TAB_FAVORITES, TAB_AUTOMATION, TAB_LOGS -> raw
            else -> TAB_REMOTES
        }
    }
}

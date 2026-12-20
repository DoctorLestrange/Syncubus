package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.Settings.FileAccessSettingsFragment
import ca.pkay.rcloneexplorer.Settings.GeneralPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.LogPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.NotificationPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.SecurityPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.SettingsFragment
import ca.pkay.rcloneexplorer.Settings.ThemingPreferencesFragment
import ca.pkay.rcloneexplorer.util.ActivityHelper

class SettingsActivity : AppCompatActivity(), SettingsFragment.OnSettingCategorySelectedListener {
    private var themeHasChanged: Boolean = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        setContentView(R.layout.activity_settings)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
        }

        val fragmentManager = supportFragmentManager
        repeat(fragmentManager.backStackEntryCount) {
            fragmentManager.popBackStack()
        }

        startSettingsFragment()

        if (savedInstanceState != null) {
            supportFragmentManager.findFragmentByTag(SAVED_FRAGMENT)?.let { restoreFragment(it) }
        }

        themeHasChanged = savedInstanceState?.getBoolean(SAVED_THEME_CHANGE, false) ?: false
        val returnData = Intent().apply { putExtra(THEME_CHANGED, themeHasChanged) }
        setResult(RESULT_OK, returnData)
    }

    fun markThemeChanged() {
        themeHasChanged = true
        setResult(RESULT_OK, Intent().apply { putExtra(THEME_CHANGED, true) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SAVED_THEME_CHANGE, themeHasChanged)
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun restoreFragment(fragment: Fragment) {
        when (fragment) {
            is GeneralPreferencesFragment -> openCategoryFragment(GeneralPreferencesFragment())
            is FileAccessSettingsFragment -> openCategoryFragment(FileAccessSettingsFragment.newInstance())
            is ThemingPreferencesFragment -> openCategoryFragment(ThemingPreferencesFragment())
            is NotificationPreferencesFragment -> openCategoryFragment(NotificationPreferencesFragment())
            is LogPreferencesFragment -> openCategoryFragment(LogPreferencesFragment())
            is SecurityPreferencesFragment -> openCategoryFragment(SecurityPreferencesFragment())
        }
    }

    private fun startSettingsFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.flFragment, SettingsFragment.newInstance())
            .commit()
    }

    private fun openCategoryFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.flFragment, fragment, SAVED_FRAGMENT)
            .addToBackStack(null)
            .commit()
    }

    override fun onSettingCategoryClicked(category: Int) {
        when (category) {
            SettingsFragment.GENERAL_SETTINGS -> openCategoryFragment(GeneralPreferencesFragment())
            SettingsFragment.FILE_ACCESS_SETTINGS -> openCategoryFragment(FileAccessSettingsFragment.newInstance())
            SettingsFragment.LOOK_AND_FEEL_SETTINGS -> openCategoryFragment(ThemingPreferencesFragment())
            SettingsFragment.LOGGING_SETTINGS -> openCategoryFragment(LogPreferencesFragment())
            SettingsFragment.NOTIFICATION_SETTINGS -> openCategoryFragment(NotificationPreferencesFragment())
            SettingsFragment.SECURITY_SETTINGS -> openCategoryFragment(SecurityPreferencesFragment())
        }
    }

    companion object {
        const val THEME_CHANGED = "ca.pkay.rcexplorer.SettingsActivity.THEME_CHANGED"
        private const val SAVED_THEME_CHANGE = "ca.pkay.rcexplorer.SettingsActivity.OUTSTATE_THEME_CHANGED"
        private const val SAVED_FRAGMENT = "ca.pkay.rcexplorer.SettingsActivity.RESTORE_FRAGMENT"
    }
}

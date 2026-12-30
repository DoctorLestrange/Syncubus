package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import ca.pkay.rcloneexplorer.util.ThemeEngine
import com.google.android.material.transition.MaterialSharedAxis

class SettingsActivity : AppCompatActivity(), SettingsFragment.OnSettingCategorySelectedListener {
    private var themeHasChanged: Boolean = false
    private var isRestartingForTheme: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingThemeRestart: Runnable? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val appliedConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        if (ca.pkay.rcloneexplorer.security.VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            finish()
            return
        }
        ThemeEngine.applySystemBars(this, appliedConfig)
        setContentView(R.layout.activity_settings)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
        }

        val isInternalLaunch = ca.pkay.rcloneexplorer.security.InternalIntentGuard.isInternal(intent)
        if (savedInstanceState == null) {
            startSettingsFragment()
            val initialCategory = if (isInternalLaunch && intent?.action != Intent.ACTION_APPLICATION_PREFERENCES) {
                try {
                    intent?.getIntExtra(EXTRA_INITIAL_CATEGORY, 0) ?: 0
                } catch (_: RuntimeException) {
                    0
                }
            } else {
                0
            }
            if (initialCategory != 0) {
                createCategoryFragment(initialCategory)?.let {
                    openCategoryFragment(it, animate = false)
                }
            }
        }

        themeHasChanged = savedInstanceState?.getBoolean(SAVED_THEME_CHANGE, false)
            ?: (isInternalLaunch && ca.pkay.rcloneexplorer.security.InternalIntentGuard.getBooleanExtraSafe(intent, EXTRA_THEME_CHANGED, false))
        val returnData = Intent().apply { putExtra(THEME_CHANGED, themeHasChanged) }
        setResult(RESULT_OK, returnData)
    }

    fun markThemeChanged() {
        themeHasChanged = true
        setResult(RESULT_OK, Intent().apply { putExtra(THEME_CHANGED, true) })
    }

    /**
     * Restarts SettingsActivity cleanly on the next main-loop frame after a theme preference
     * change so dialogs/switches finish closing and neither AppCompatDelegate nor FragmentManager
     * race on a live instance (avoiding overlaid/duplicated fragment views).
     */
    fun scheduleThemeRestart(categoryToReopen: Int = SettingsFragment.LOOK_AND_FEEL_SETTINGS) {
        if (isRestartingForTheme || isFinishing || isDestroyed) return
        markThemeChanged()
        pendingThemeRestart?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            pendingThemeRestart = null
            if (isRestartingForTheme || isFinishing || isDestroyed) return@Runnable
            isRestartingForTheme = true
            val restartIntent = Intent(this, SettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_INITIAL_CATEGORY, categoryToReopen)
                putExtra(EXTRA_THEME_CHANGED, true)
                ca.pkay.rcloneexplorer.security.InternalIntentGuard.attach(this)
            }
            startActivity(restartIntent)
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
            // Update global night mode after finishing this instance so the new SettingsActivity
            // starts directly in the target uiMode without a double recreate().
            ThemeEngine.applyNightMode(applicationContext)
        }
        pendingThemeRestart = task
        mainHandler.post(task)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SAVED_THEME_CHANGE, themeHasChanged)
    }

    override fun onDestroy() {
        pendingThemeRestart?.let { mainHandler.removeCallbacks(it) }
        pendingThemeRestart = null
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun startSettingsFragment() {
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.flFragment, SettingsFragment.newInstance())
            .commit()
    }

    private fun openCategoryFragment(fragment: Fragment, animate: Boolean = true) {
        if (animate) {
            fragment.enterTransition = MaterialSharedAxis(MaterialSharedAxis.X, true).setDuration(220)
            fragment.returnTransition = MaterialSharedAxis(MaterialSharedAxis.X, false).setDuration(180)
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.flFragment, fragment, SAVED_FRAGMENT)
            .addToBackStack(null)
            .commit()
    }

    private fun createCategoryFragment(category: Int): Fragment? = when (category) {
        SettingsFragment.GENERAL_SETTINGS -> GeneralPreferencesFragment()
        SettingsFragment.FILE_ACCESS_SETTINGS -> FileAccessSettingsFragment.newInstance()
        SettingsFragment.LOOK_AND_FEEL_SETTINGS -> ThemingPreferencesFragment()
        SettingsFragment.LOGGING_SETTINGS -> LogPreferencesFragment()
        SettingsFragment.NOTIFICATION_SETTINGS -> NotificationPreferencesFragment()
        SettingsFragment.SECURITY_SETTINGS -> SecurityPreferencesFragment()
        else -> null
    }

    override fun onSettingCategoryClicked(category: Int) {
        createCategoryFragment(category)?.let { openCategoryFragment(it) }
    }

    companion object {
        const val THEME_CHANGED = "ca.pkay.rcexplorer.SettingsActivity.THEME_CHANGED"
        private const val EXTRA_INITIAL_CATEGORY = "ca.pkay.rcexplorer.SettingsActivity.INITIAL_CATEGORY"
        private const val EXTRA_THEME_CHANGED = "ca.pkay.rcexplorer.SettingsActivity.EXTRA_THEME_CHANGED"
        private const val SAVED_THEME_CHANGE = "ca.pkay.rcexplorer.SettingsActivity.OUTSTATE_THEME_CHANGED"
        private const val SAVED_FRAGMENT = "ca.pkay.rcexplorer.SettingsActivity.RESTORE_FRAGMENT"
    }
}

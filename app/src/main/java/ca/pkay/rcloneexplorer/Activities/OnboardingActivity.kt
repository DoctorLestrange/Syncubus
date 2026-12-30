package ca.pkay.rcloneexplorer.Activities

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.util.ThemeEngine
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import de.felixnuesse.extract.updates.UpdateChecker
import es.dmoral.toasty.Toasty

/**
 * Single-screen Material 3 welcome and permission setup shown on first launch
 * or when essential storage permission is missing.
 */
class OnboardingActivity : AppCompatActivity() {

    companion object {
        private const val intro_v1_12_0_completed = "intro_v1_12_0_completed"
        private const val intro_v2_5_2_completed = "intro_v2_5_2_completed"
        private const val latest_intro = intro_v2_5_2_completed

        private const val SAVED_STORAGE_REQUESTED = "saved_storage_requested"
        private const val SAVED_NOTIF_REQUESTED = "saved_notif_requested"
        private const val SAVED_NOTIF_DENIED = "saved_notif_denied"

        fun completedIntro(context: Context): Boolean {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            return prefs.getBoolean(latest_intro, UpdateChecker(context).isManagedInstallation())
        }
    }

    private lateinit var permissions: PermissionManager
    private lateinit var preferences: SharedPreferences

    private lateinit var cbStorage: MaterialCheckBox
    private lateinit var cbNotifications: MaterialCheckBox
    private lateinit var cbAlarms: MaterialCheckBox
    private lateinit var cbBattery: MaterialCheckBox
    private lateinit var cbUpdates: MaterialCheckBox
    private lateinit var notificationSummary: TextView
    private lateinit var requiredWarning: View

    private var requestedStorageOnce = false
    private var requestedNotifOnce = false
    private var notificationsDeniedOnce = false

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            requiredWarning.visibility = View.VISIBLE
            if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                showOpenSettingsDialog()
            }
        }
        refreshStates()
    }

    private val settingsResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshStates()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsDeniedOnce = !granted
        if (!granted) {
            notificationSummary.setText(R.string.onboarding_notifications_denied_hint)
        }
        refreshStates()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        setContentView(R.layout.activity_onboarding)

        permissions = PermissionManager(this)
        preferences = PreferenceManager.getDefaultSharedPreferences(this)

        if (savedInstanceState != null) {
            requestedStorageOnce = savedInstanceState.getBoolean(SAVED_STORAGE_REQUESTED, false)
            requestedNotifOnce = savedInstanceState.getBoolean(SAVED_NOTIF_REQUESTED, false)
            notificationsDeniedOnce = savedInstanceState.getBoolean(SAVED_NOTIF_DENIED, false)
        }

        cbStorage = findViewById(R.id.onboarding_cb_storage)
        cbNotifications = findViewById(R.id.onboarding_cb_notifications)
        cbAlarms = findViewById(R.id.onboarding_cb_alarms)
        cbBattery = findViewById(R.id.onboarding_cb_battery)
        cbUpdates = findViewById(R.id.onboarding_cb_updates)
        notificationSummary = findViewById(R.id.onboarding_summary_notifications)
        requiredWarning = findViewById(R.id.onboarding_required_warning)

        // Hide Exact Alarms row on Android < 12 where the special permission does not exist.
        val alarmsVisible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        findViewById<View>(R.id.onboarding_row_alarms).visibility = if (alarmsVisible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.onboarding_div_alarms).visibility = if (alarmsVisible) View.VISIBLE else View.GONE

        // Hide Update check card for store/managed installations.
        val showUpdatesCard = !UpdateChecker(applicationContext).isManagedInstallation()
        findViewById<View>(R.id.onboarding_card_updates).visibility = if (showUpdatesCard) View.VISIBLE else View.GONE

        findViewById<View>(R.id.onboarding_row_storage).setOnClickListener {
            onStorageRowClicked()
        }
        findViewById<View>(R.id.onboarding_row_notifications).setOnClickListener {
            onNotificationsRowClicked()
        }
        findViewById<View>(R.id.onboarding_row_alarms).setOnClickListener {
            onAlarmsRowClicked()
        }
        findViewById<View>(R.id.onboarding_row_battery).setOnClickListener {
            onBatteryRowClicked()
        }
        findViewById<View>(R.id.onboarding_row_updates).setOnClickListener {
            val key = getString(R.string.pref_key_app_updates)
            val next = !preferences.getBoolean(key, false)
            preferences.edit().putBoolean(key, next).apply()
            cbUpdates.isChecked = next
        }
        findViewById<MaterialButton>(R.id.onboarding_continue).setOnClickListener {
            onContinueClicked()
        }

        refreshStates()
    }

    override fun onResume() {
        super.onResume()
        refreshStates()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SAVED_STORAGE_REQUESTED, requestedStorageOnce)
        outState.putBoolean(SAVED_NOTIF_REQUESTED, requestedNotifOnce)
        outState.putBoolean(SAVED_NOTIF_DENIED, notificationsDeniedOnce)
    }

    private fun refreshStates() {
        val storageGranted = permissions.grantedStorage()
        val notifGranted = permissions.grantedNotifications()
        val alarmsGranted = permissions.grantedAlarms()
        val batteryGranted = permissions.grantedBatteryOptimizationExemption()

        cbStorage.isChecked = storageGranted
        cbNotifications.isChecked = notifGranted
        cbAlarms.isChecked = alarmsGranted
        cbBattery.isChecked = batteryGranted
        cbUpdates.isChecked = preferences.getBoolean(getString(R.string.pref_key_app_updates), false)

        if (storageGranted) {
            requiredWarning.visibility = View.GONE
        }
        if (notifGranted) {
            notificationsDeniedOnce = false
            notificationSummary.setText(R.string.onboarding_notifications_summary)
        } else if (!notificationsDeniedOnce) {
            notificationSummary.setText(R.string.onboarding_notifications_summary)
        }
    }

    private fun onStorageRowClicked() {
        if (permissions.grantedStorage()) {
            Toasty.info(this, getString(R.string.onboarding_permission_already_granted), Toast.LENGTH_SHORT, true).show()
            return
        }
        requestStoragePermission()
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            if (!tryLaunchSettings(appIntent)) {
                val genericIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                if (!tryLaunchSettings(genericIntent)) {
                    openAppDetailsSettings()
                }
            }
        } else {
            val perm = Manifest.permission.WRITE_EXTERNAL_STORAGE
            if (requestedStorageOnce && !ActivityCompat.shouldShowRequestPermissionRationale(this, perm)) {
                showOpenSettingsDialog()
            } else {
                requestedStorageOnce = true
                storagePermissionLauncher.launch(perm)
            }
        }
    }

    private fun onNotificationsRowClicked() {
        if (permissions.grantedNotifications()) {
            Toasty.info(this, getString(R.string.onboarding_permission_already_granted), Toast.LENGTH_SHORT, true).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val perm = Manifest.permission.POST_NOTIFICATIONS
            if (requestedNotifOnce && !ActivityCompat.shouldShowRequestPermissionRationale(this, perm)) {
                tryLaunchSettings(PermissionManager.getNotificationSettingsIntent(this))
            } else {
                requestedNotifOnce = true
                notificationPermissionLauncher.launch(perm)
            }
        } else {
            tryLaunchSettings(PermissionManager.getNotificationSettingsIntent(this))
        }
    }

    private fun onAlarmsRowClicked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (permissions.grantedAlarms()) {
            Toasty.info(this, getString(R.string.onboarding_permission_already_granted), Toast.LENGTH_SHORT, true).show()
            return
        }
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.parse("package:$packageName")
        }
        if (!tryLaunchSettings(intent)) {
            openAppDetailsSettings()
        }
    }

    private fun onBatteryRowClicked() {
        if (permissions.grantedBatteryOptimizationExemption()) {
            Toasty.info(this, getString(R.string.onboarding_permission_already_granted), Toast.LENGTH_SHORT, true).show()
            return
        }
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        if (!tryLaunchSettings(intent)) {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            if (!tryLaunchSettings(fallback)) {
                openAppDetailsSettings()
            }
        }
    }

    private fun onContinueClicked() {
        if (!permissions.grantedStorage()) {
            requiredWarning.visibility = View.VISIBLE
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.onboarding_storage_required_dialog_title)
                .setMessage(R.string.onboarding_storage_required_dialog_message)
                .setPositiveButton(R.string.onboarding_grant_permission) { _, _ ->
                    requestStoragePermission()
                }
                .setNegativeButton(R.string.onboarding_close_app) { _, _ ->
                    finishAffinity()
                }
                .show()
            return
        }

        val updatesEnabled = preferences.getBoolean(getString(R.string.pref_key_app_updates), false)
        preferences.edit()
            .putBoolean(intro_v1_12_0_completed, true)
            .putBoolean(intro_v2_5_2_completed, true)
            .apply()

        if (updatesEnabled && !UpdateChecker(applicationContext).isManagedInstallation()) {
            try {
                UpdateChecker(applicationContext).schedule()
            } catch (_: Exception) {
            }
        }

        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun showOpenSettingsDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.onboarding_permission_denied_settings_title)
            .setMessage(R.string.onboarding_permission_denied_settings_message)
            .setPositiveButton(R.string.onboarding_open_settings) { _, _ ->
                openAppDetailsSettings()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun tryLaunchSettings(intent: Intent): Boolean {
        return try {
            settingsResultLauncher.launch(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        tryLaunchSettings(intent)
    }
}

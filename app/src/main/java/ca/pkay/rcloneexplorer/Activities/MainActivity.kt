package ca.pkay.rcloneexplorer.Activities

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.text.InputType
import android.text.TextUtils
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Database.json.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Fragments.AutomationFragment
import ca.pkay.rcloneexplorer.Fragments.FavoritesFragment
import ca.pkay.rcloneexplorer.Fragments.FileExplorerFragment
import ca.pkay.rcloneexplorer.Fragments.LogFragment
import ca.pkay.rcloneexplorer.Fragments.PermissionFragment
import ca.pkay.rcloneexplorer.Fragments.RemotesFragment
import ca.pkay.rcloneexplorer.Fragments.TasksFragment
import ca.pkay.rcloneexplorer.Fragments.TriggerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivityForResult
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.util.SharedPreferencesUtil
import ca.pkay.rcloneexplorer.util.ThemeEngine
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.transition.MaterialSharedAxis
import de.felixnuesse.extract.updates.UpdateChecker
import es.dmoral.toasty.Toasty
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(),
    RemotesFragment.OnRemoteClickListener,
    InputDialog.OnPositive {

    companion object {
        private const val TAG = "MainActivity"
        const val MAIN_ACTIVITY_START_LOG = "MAIN_ACTIVITY_START_LOG"
        const val MAIN_ACTIVITY_START_IMPORT = "MAIN_ACTIVITY_START_IMPORT"
        const val MAIN_ACTIVITY_START_EXPORT = "MAIN_ACTIVITY_START_EXPORT"
        private const val READ_REQUEST_CODE = 42 // code when opening rclone config file
        private const val REQUEST_PERMISSION_CODE = 62 // code when requesting permissions
        private const val REQUEST_PERMISSION_CODE_POST_NOTIFICATIONS = 63
        private const val SETTINGS_CODE = 71 // code when coming back from settings
        private const val WRITE_REQUEST_CODE = 81 // code when exporting config
        private const val SAVED_PENDING_IMPORT_URI = "syncubus_pending_import_uri"
        private const val SAVED_CURRENT_TAB = "syncubus_current_tab"
        private const val SAVED_PENDING_EXPORT_ENCRYPTED = "syncubus_pending_export_encrypted"
        private const val SAVED_PENDING_EXPORT_REQ_ID = "syncubus_pending_export_req_id"
        private const val SAVED_IMPORT_FLOW_TOKEN = "syncubus_import_flow_token"
        private const val SAVED_EXPORT_FLOW_TOKEN = "syncubus_export_flow_token"
        private val pendingExportPasswords = java.util.concurrent.ConcurrentHashMap<String, CharArray>()

        private fun takeExportPassword(reqId: String?): CharArray? {
            if (reqId.isNullOrEmpty()) return null
            return pendingExportPasswords.remove(reqId)
        }
    }

    private val fileExplorerFragmentTag = "ca.pkay.rcexplorer.MAIN_ACTIVITY_FILE_EXPLORER_TAG"
    private var navBar: NavigationBarView? = null
    private var lastChromeState: Int = -1
    private var searchButtonView: View? = null
    private var searchBarView: View? = null
    private var breadcrumbViewRef: View? = null
    private var toolbarView: View? = null
    private var searchToolbarView: View? = null
    private var navDivider: View? = null
    private var isPhoneBottomNav = false
    private var isProgrammaticNavSelection = false
    private var currentTabKey: String = SharedPreferencesUtil.TAB_REMOTES
    private lateinit var rclone: Rclone
    private var fragment: Fragment? = null
    private lateinit var context: Context
    private var pendingVaultInit = false
    private var savedInstanceStateForVault: Bundle? = null
    private var pendingImportUri: Uri? = null
    private var importFlowToken: Long = 0L
    private var exportFlowToken: Long = 0L
    private var pendingExportRequestId: String? = null
    private var pendingExportEncrypted: Boolean = true

    private fun endImportFlow() {
        val tok = importFlowToken
        importFlowToken = 0L
        if (tok > 0L) VaultManager.endExternalFlow(tok)
    }

    private fun endExportFlow() {
        val tok = exportFlowToken
        exportFlowToken = 0L
        if (tok > 0L) VaultManager.endExternalFlow(tok)
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val backgroundExecutor = Executors.newSingleThreadExecutor()
    private lateinit var backPressedCallback: OnBackPressedCallback
    private var appliedThemeConfig: ThemeEngine.ThemeConfig? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, initialConfig)
        appliedThemeConfig = initialConfig

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        val allPermissionsGranted = PermissionManager(this).hasAllRequiredPermissions()
        val completedIntroOnce = OnboardingActivity.completedIntro(this)
        if (!allPermissionsGranted || !completedIntroOnce) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        context = this
        currentTabKey = savedInstanceState?.getString(SAVED_CURRENT_TAB)
            ?: SharedPreferencesUtil.TAB_REMOTES
        setContentView(R.layout.activity_main)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(false)

        val bottomNav = findViewById<NavigationBarView>(R.id.bottom_nav)
        val railNav = findViewById<NavigationBarView>(R.id.nav_rail)
        isPhoneBottomNav = bottomNav != null
        navBar = bottomNav ?: railNav
        navDivider = findViewById(R.id.bottom_nav_divider)
        searchButtonView = findViewById(R.id.searchButton)
        searchBarView = findViewById(R.id.search_bar)
        breadcrumbViewRef = findViewById(R.id.breadcrumb_view)
        toolbarView = toolbar
        searchToolbarView = findViewById(R.id.search_toolbar)
        navBar?.setOnItemSelectedListener { item ->
            if (isProgrammaticNavSelection) return@setOnItemSelectedListener true
            when (item.itemId) {
                R.id.nav_remotes -> switchToTab(SharedPreferencesUtil.TAB_REMOTES)
                R.id.nav_favorites -> switchToTab(SharedPreferencesUtil.TAB_FAVORITES)
                R.id.nav_automation -> switchToTab(SharedPreferencesUtil.TAB_AUTOMATION)
                R.id.nav_logs -> switchToTab(SharedPreferencesUtil.TAB_LOGS)
                else -> return@setOnItemSelectedListener false
            }
            true
        }
        navBar?.setOnItemReselectedListener { item ->
            if (item.itemId == R.id.nav_remotes && fragment is FileExplorerFragment) {
                switchToTab(SharedPreferencesUtil.TAB_REMOTES)
            }
        }

        setupBackPressedCallback()
        supportFragmentManager.addOnBackStackChangedListener {
            fragment = supportFragmentManager.fragments
                .lastOrNull { it.id == R.id.flFragment && it.isAdded && !it.isHidden }
                ?: supportFragmentManager.findFragmentById(R.id.flFragment)
            syncChromeForCurrentFragment()
        }

        rclone = Rclone(this)

        findViewById<View>(R.id.locked_config_btn).setOnClickListener { askForConfigPassword() }

        val intent = intent

        if (savedInstanceState != null) {
            if (savedInstanceState.containsKey(SAVED_PENDING_IMPORT_URI)) {
                savedInstanceState.getString(SAVED_PENDING_IMPORT_URI)?.let { pendingImportUri = Uri.parse(it) }
            }
            pendingExportEncrypted = savedInstanceState.getBoolean(SAVED_PENDING_EXPORT_ENCRYPTED, true)
            pendingExportRequestId = savedInstanceState.getString(SAVED_PENDING_EXPORT_REQ_ID)
            importFlowToken = savedInstanceState.getLong(SAVED_IMPORT_FLOW_TOKEN, 0L)
            exportFlowToken = savedInstanceState.getLong(SAVED_EXPORT_FLOW_TOKEN, 0L)
        }

        if (VaultManager.isLocked(this)) {
            pendingVaultInit = true
            savedInstanceStateForVault = savedInstanceState
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            return
        }

        completeUnlockedInit(sharedPreferences, intent, savedInstanceState)
    }

    fun openSettings() {
        val settingsIntent = Intent(this, SettingsActivity::class.java)
        tryStartActivityForResult(this, settingsIntent, SETTINGS_CODE)
    }

    fun openAbout() {
        startActivity(Intent(this, AboutActivity::class.java))
    }

    fun openPermissionScreen() {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        val fm = supportFragmentManager
        val perm = PermissionFragment.newInstance()
        perm.enterTransition = MaterialSharedAxis(MaterialSharedAxis.X, true).setDuration(120)
        perm.returnTransition = MaterialSharedAxis(MaterialSharedAxis.X, false).setDuration(100)
        val current = fragment
        fragment = perm
        val tx = fm.beginTransaction().setReorderingAllowed(true)
        if (current != null && current.isAdded && !current.isHidden) {
            tx.hide(current)
        }
        tx.add(R.id.flFragment, perm, "subpage_permissions")
            .addToBackStack(null)
            .commitAllowingStateLoss()
        syncChromeForCurrentFragment()
    }

    private fun syncChromeForCurrentFragment(animate: Boolean = true) {
        val current = fragment
        val inExplorer = current is FileExplorerFragment
        val inPermission = current is PermissionFragment
        val newState = when {
            inExplorer -> 1
            inPermission -> 2
            else -> 0
        }
        if (newState == lastChromeState) {
            return
        }
        lastChromeState = newState
        val showSubpageBack = inExplorer || inPermission
        toolbarView?.visibility = if (showSubpageBack) View.VISIBLE else View.GONE
        supportActionBar?.setDisplayHomeAsUpEnabled(showSubpageBack)
        if (!inExplorer) {
            searchButtonView?.visibility = View.GONE
            searchBarView?.visibility = View.GONE
            breadcrumbViewRef?.visibility = View.GONE
            searchToolbarView?.visibility = View.GONE
        }
        setBottomNavVisible(!showSubpageBack, animate = false)
        invalidateOptionsMenu()
    }

    fun setBottomNavVisible(visible: Boolean, animate: Boolean = false) {
        if (!isPhoneBottomNav) return
        val bar = navBar ?: return
        val divider = navDivider
        val targetVis = if (visible) View.VISIBLE else View.GONE
        if (bar.visibility == targetVis && (divider == null || divider.visibility == targetVis)) {
            return
        }
        bar.animate().cancel()
        bar.translationY = 0f
        bar.visibility = targetVis
        divider?.visibility = targetVis
    }

    private fun selectNavItem(tabKey: String) {
        val bar = navBar ?: return
        val itemId = when (tabKey) {
            SharedPreferencesUtil.TAB_FAVORITES -> R.id.nav_favorites
            SharedPreferencesUtil.TAB_AUTOMATION -> R.id.nav_automation
            SharedPreferencesUtil.TAB_LOGS -> R.id.nav_logs
            else -> R.id.nav_remotes
        }
        if (bar.selectedItemId == itemId) return
        isProgrammaticNavSelection = true
        bar.selectedItemId = itemId
        isProgrammaticNavSelection = false
    }

    private fun setupBackPressedCallback() {
        backPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val current = fragment
                var shouldDelegateToSuper = true

                if (current != null) {
                    when (current) {
                        is FileExplorerFragment -> {
                            if (current.onBackButtonPressed()) {
                                return
                            } else {
                                findViewById<View>(R.id.searchButton)?.visibility = View.GONE
                                fragment = null
                            }
                        }
                        is PermissionFragment -> {
                            fragment = null
                        }
                        is AutomationFragment, is TasksFragment, is TriggerFragment, is FavoritesFragment, is LogFragment -> {
                            findViewById<View>(R.id.searchButton)?.visibility = View.GONE
                            switchToTab(SharedPreferencesUtil.TAB_REMOTES)
                            shouldDelegateToSuper = false
                        }
                        else -> {
                            findViewById<View>(R.id.searchButton)?.visibility = View.GONE
                        }
                    }
                } else {
                    findViewById<View>(R.id.searchButton)?.visibility = View.GONE
                }
                if (shouldDelegateToSuper) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backPressedCallback)
    }

    private fun completeUnlockedInit(
        sharedPreferences: SharedPreferences,
        intent: Intent?,
        savedInstanceState: Bundle?
    ) {
        val bundle = intent?.extras
        val lastVersionCode = sharedPreferences.getInt(getString(R.string.pref_key_version_code), -1)
        val lastVersionName = sharedPreferences.getString(getString(R.string.pref_key_version_name), "") ?: ""
        val currentVersionCode = BuildConfig.VERSION_CODE / 10 // drop ABI flag digit
        val currentVersionName = BuildConfig.VERSION_NAME

        if (lastVersionCode < currentVersionCode || lastVersionName != currentVersionName) {
            if (lastVersionCode == 9 && !backgroundExecutor.isShutdown) {
                val appCtx = applicationContext
                backgroundExecutor.execute {
                    AppShortcutsHelper.removeAllAppShortcuts(appCtx)
                    AppShortcutsHelper.populateAppShortcuts(appCtx, rclone.getRemotes().toMutableList())
                }
            }

            startRemotesFragment()

            sharedPreferences.edit()
                .putInt(getString(R.string.pref_key_version_code), currentVersionCode)
                .putString(getString(R.string.pref_key_version_name), currentVersionName)
                .apply()
        } else if (rclone.isConfigEncrypted()) {
            askForConfigPassword()
        } else if (savedInstanceState != null) {
            val restored = supportFragmentManager.fragments
                .lastOrNull { it.id == R.id.flFragment && it.isAdded && !it.isHidden }
                ?: supportFragmentManager.findFragmentById(R.id.flFragment)
            fragment = restored
            if (restored == null) {
                startRemotesFragment()
            } else {
                selectNavItem(currentTabKey)
                syncChromeForCurrentFragment(animate = false)
            }
        } else if (ca.pkay.rcloneexplorer.security.InternalIntentGuard.hasExtraSafe(intent, AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME)) {
            val remoteName = ca.pkay.rcloneexplorer.security.InternalIntentGuard.getStringExtraSafe(
                intent,
                AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME
            )
            val remoteItem = if (remoteName != null && ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remoteName)) {
                rclone.getRemoteItemFromName(remoteName)
            } else {
                null
            }
            if (remoteItem != null) {
                AppShortcutsHelper.reportAppShortcutUsage(this, remoteItem.name)
                startRemote(remoteItem, false)
            } else {
                Toasty.error(this, getString(R.string.remote_not_found), Toast.LENGTH_SHORT, true).show()
                finish()
                return
            }
        } else {
            startRemotesFragment()
        }

        if (intent != null) {
            dispatchInternalIntent(intent)
        }

        val appContext = applicationContext
        if (!backgroundExecutor.isShutdown) {
            backgroundExecutor.execute {
                TriggerService(appContext).queueTrigger()
                UpdateChecker(appContext).schedule()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (VaultManager.isLocked(this)) {
            return
        }
        dispatchInternalIntent(intent)
    }

    private fun dispatchInternalIntent(intent: Intent) {
        val isInternal = ca.pkay.rcloneexplorer.security.InternalIntentGuard.isInternal(intent)
        if (!isInternal) return
        if (ca.pkay.rcloneexplorer.security.InternalIntentGuard.hasExtraSafe(intent, GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME)) {
            handleOpenRemoteFromSearch(intent)
            intent.removeExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME)
            intent.removeExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_PATH)
            intent.removeExtra(GlobalSearchActivity.EXTRA_MOVE_FILE_ITEM)
        }
        when (intent.action) {
            MAIN_ACTIVITY_START_LOG -> {
                switchToTab(SharedPreferencesUtil.TAB_LOGS)
                intent.action = null
            }
            MAIN_ACTIVITY_START_IMPORT -> {
                switchToTab(SharedPreferencesUtil.TAB_REMOTES)
                startConfigImportFlow()
                intent.action = null
            }
            MAIN_ACTIVITY_START_EXPORT -> {
                switchToTab(SharedPreferencesUtil.TAB_REMOTES)
                startConfigExportFlow()
                intent.action = null
            }
        }
    }

    private fun handleOpenRemoteFromSearch(intent: Intent) {
        val targetRemote = ca.pkay.rcloneexplorer.security.InternalIntentGuard.getStringExtraSafe(
            intent,
            GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME
        ) ?: return
        val targetPath = ca.pkay.rcloneexplorer.security.InternalIntentGuard.getStringExtraSafe(
            intent,
            GlobalSearchActivity.EXTRA_OPEN_REMOTE_PATH
        )
        val moveItem = ca.pkay.rcloneexplorer.security.InternalIntentGuard.getParcelableExtraSafe(
            intent,
            GlobalSearchActivity.EXTRA_MOVE_FILE_ITEM,
            ca.pkay.rcloneexplorer.Items.FileItem::class.java
        )
        openRemoteLocation(targetRemote, targetPath, addToBackStack = false, moveItem = moveItem)
    }

    fun openRemoteLocation(
        remoteName: String,
        targetPath: String?,
        addToBackStack: Boolean = false,
        moveItem: ca.pkay.rcloneexplorer.Items.FileItem? = null
    ) {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        val remoteItem = rclone.getRemoteItemFromName(remoteName)
        if (remoteItem == null) {
            Toasty.error(this, getString(R.string.remote_not_found), Toast.LENGTH_SHORT, true).show()
            return
        }
        val explorerFragment = FileExplorerFragment.newInstance(remoteItem, targetPath, moveItem)
        explorerFragment.enterTransition = MaterialSharedAxis(MaterialSharedAxis.X, true).setDuration(120)
        explorerFragment.returnTransition = MaterialSharedAxis(MaterialSharedAxis.X, false).setDuration(100)
        val prev = fragment
        fragment = explorerFragment
        val tx = supportFragmentManager.beginTransaction().setReorderingAllowed(true)
        if (addToBackStack) {
            if (prev != null && prev.isAdded && !prev.isHidden) {
                tx.hide(prev)
            }
            tx.add(R.id.flFragment, explorerFragment, fileExplorerFragmentTag)
            tx.addToBackStack(null)
        } else {
            tx.replace(R.id.flFragment, explorerFragment, fileExplorerFragmentTag)
        }
        tx.commitAllowingStateLoss()
        syncChromeForCurrentFragment()
        AppShortcutsHelper.reportAppShortcutUsage(this, remoteItem.name)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || navBar == null) {
            return
        }
        if (VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            return
        }
        if (pendingVaultInit) {
            pendingVaultInit = false
            val saved = savedInstanceStateForVault
            savedInstanceStateForVault = null
            completeUnlockedInit(PreferenceManager.getDefaultSharedPreferences(this), intent, saved)
            requestPermissions()
            pendingImportUri?.let { uriToImport ->
                pendingImportUri = null
                runCopyConfigFile(uriToImport)
            }
            return
        }
        pendingImportUri?.let { uriToImport ->
            pendingImportUri = null
            runCopyConfigFile(uriToImport)
        }
        intent?.let { dispatchInternalIntent(it) }
        syncChromeForCurrentFragment()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_CURRENT_TAB, currentTabKey)
        outState.putBoolean(SAVED_PENDING_EXPORT_ENCRYPTED, pendingExportEncrypted)
        pendingExportRequestId?.let { outState.putString(SAVED_PENDING_EXPORT_REQ_ID, it) }
        if (importFlowToken > 0L) outState.putLong(SAVED_IMPORT_FLOW_TOKEN, importFlowToken)
        if (exportFlowToken > 0L) outState.putLong(SAVED_EXPORT_FLOW_TOKEN, exportFlowToken)
        pendingImportUri?.let {
            outState.putString(SAVED_PENDING_IMPORT_URI, it.toString())
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (!isFinishing && ::context.isInitialized && !VaultManager.isLocked(this)) {
            requestPermissions()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // Top-level tabs place Settings and overflow actions inline beside their topmost row control.
        return false
    }

    fun handleCommonMenuAction(itemId: Int): Boolean = when (itemId) {
        R.id.action_settings -> {
            openSettings()
            true
        }
        R.id.action_import_config -> {
            startConfigImportFlow()
            true
        }
        R.id.action_export_config -> {
            startConfigExportFlow()
            true
        }
        R.id.action_about -> {
            openAbout()
            true
        }
        else -> false
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                if (fragment is FileExplorerFragment || fragment is PermissionFragment) {
                    onBackPressedDispatcher.onBackPressed()
                    true
                } else {
                    super.onOptionsItemSelected(item)
                }
            }
            else -> if (handleCommonMenuAction(item.itemId)) true else super.onOptionsItemSelected(item)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        when (requestCode) {
            READ_REQUEST_CODE -> {
                if (resultCode == Activity.RESULT_OK) {
                    val uri = data?.data
                    if (uri == null) {
                        endImportFlow()
                        return
                    }
                    // If vault auto-locked while the file picker was open, wait until after unlock
                    // so unlock() cannot overwrite the freshly imported rclone.conf.
                    if (VaultManager.isLocked(this)) {
                        endImportFlow()
                        pendingImportUri = uri
                    } else {
                        runCopyConfigFile(uri)
                    }
                } else {
                    endImportFlow()
                }
            }
            SETTINGS_CODE -> if (resultCode == RESULT_OK) {
                val themeChanged = data?.getBooleanExtra(SettingsActivity.THEME_CHANGED, false) ?: false
                if (themeChanged && ca.pkay.rcloneexplorer.util.ThemeEngine.resolveCurrentConfig(this) != appliedThemeConfig) {
                    recreate()
                }
            }
            WRITE_REQUEST_CODE -> {
                val exportPass = takeExportPassword(pendingExportRequestId)
                val encrypted = pendingExportEncrypted
                pendingExportRequestId = null
                if (resultCode == Activity.RESULT_OK) {
                    val uri = data?.data
                    if (uri == null) {
                        ca.pkay.rcloneexplorer.security.VaultCrypto.zero(exportPass)
                        endExportFlow()
                        return
                    }
                    val appCtx = applicationContext
                    Thread {
                        try {
                            if (VaultManager.isLocked(appCtx)) {
                                runOnUiThread {
                                    if (!isFinishing) {
                                        Toasty.error(appCtx, getString(R.string.error_exporting_config_file), Toast.LENGTH_SHORT, true).show()
                                    }
                                }
                                return@Thread
                            }
                            if (encrypted) {
                                if (exportPass == null || exportPass.isEmpty()) {
                                    runOnUiThread {
                                        if (!isFinishing) {
                                            Toasty.error(appCtx, getString(R.string.error_exporting_config_file), Toast.LENGTH_SHORT, true).show()
                                        }
                                    }
                                    return@Thread
                                }
                                rclone.exportEncryptedConfigFile(uri, exportPass)
                            } else {
                                rclone.exportConfigFile(uri)
                            }
                            runOnUiThread {
                                if (!isFinishing) {
                                    Toasty.success(appCtx, getString(R.string.config_exported_success), Toast.LENGTH_SHORT, true).show()
                                }
                            }
                        } catch (e: IOException) {
                            FLog.e(TAG, "Could not export config file", e)
                            runOnUiThread {
                                if (!isFinishing) {
                                    Toasty.error(appCtx, getString(R.string.error_exporting_config_file), Toast.LENGTH_SHORT, true).show()
                                }
                            }
                        } catch (_: OutOfMemoryError) {
                            runOnUiThread {
                                if (!isFinishing) {
                                    Toasty.error(appCtx, getString(R.string.error_exporting_config_file), Toast.LENGTH_SHORT, true).show()
                                }
                            }
                        } finally {
                            ca.pkay.rcloneexplorer.security.VaultCrypto.zero(exportPass)
                            endExportFlow()
                        }
                    }.start()
                } else {
                    ca.pkay.rcloneexplorer.security.VaultCrypto.zero(exportPass)
                    endExportFlow()
                }
            }
            FileExplorerFragment.STREAMING_INTENT_RESULT -> {
                ca.pkay.rcloneexplorer.util.RemoteFileActions.stopStreaming(this)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (VaultManager.isLocked(this)) {
            return
        }
        for (permission in permissions) {
            if (permission == Manifest.permission.WRITE_EXTERNAL_STORAGE) {
                // add/remove path aliases, depending on availability
                val refresh = RefreshLocalAliases()
                if (refresh.isRequired()) {
                    refresh.execute()
                }
            }
        }
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            ca.pkay.rcloneexplorer.security.VaultCrypto.zero(takeExportPassword(pendingExportRequestId))
            pendingExportRequestId = null
            endImportFlow()
            endExportFlow()
        }
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
        backgroundExecutor.shutdown()
    }

    private fun tabTagFor(tabKey: String): String = when (tabKey) {
        SharedPreferencesUtil.TAB_FAVORITES -> "tab_favorites"
        SharedPreferencesUtil.TAB_AUTOMATION -> "tab_automation"
        SharedPreferencesUtil.TAB_LOGS -> "tab_logs"
        else -> "tab_remotes"
    }

    fun switchToTab(tabKey: String) {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        val normalized = SharedPreferencesUtil.normalizeTabKey(tabKey)
        val fm = supportFragmentManager
        val onSubpage = fragment is FileExplorerFragment || fragment is PermissionFragment
        if (normalized == currentTabKey && !onSubpage && fm.findFragmentByTag(tabTagFor(normalized)) != null) {
            return
        }
        currentTabKey = normalized
        SharedPreferencesUtil.setLastOpenTab(this, normalized)
        selectNavItem(normalized)

        if (fm.backStackEntryCount > 0) {
            fm.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }

        val targetTag = tabTagFor(normalized)
        var target = fm.findFragmentByTag(targetTag)
        val tx = fm.beginTransaction().setReorderingAllowed(true)

        for (existing in fm.fragments) {
            if (existing.id == R.id.flFragment && existing.tag != targetTag) {
                if (existing.tag?.startsWith("tab_") == true) {
                    if (!existing.isHidden) {
                        tx.hide(existing)
                    }
                } else {
                    tx.remove(existing)
                }
            }
        }

        if (target == null) {
            target = when (normalized) {
                SharedPreferencesUtil.TAB_FAVORITES -> FavoritesFragment.newInstance()
                SharedPreferencesUtil.TAB_AUTOMATION -> AutomationFragment.newInstance()
                SharedPreferencesUtil.TAB_LOGS -> LogFragment.newInstance()
                else -> RemotesFragment.newInstance()
            }
            tx.add(R.id.flFragment, target, targetTag)
        } else if (target.isHidden) {
            tx.show(target)
        }

        fragment = target
        tx.commitAllowingStateLoss()
        syncChromeForCurrentFragment()
    }

    fun startConfigExportFlow() {
        if (!rclone.isConfigFileCreated()) {
            Toasty.info(this, getString(R.string.no_config_found), Toast.LENGTH_SHORT, true).show()
            return
        }
        val options = arrayOf(
            getString(R.string.backup_export_encrypted),
            getString(R.string.backup_export_plaintext)
        )
        MaterialAlertDialogBuilder(context, R.style.RoundedCornersDialog)
            .setTitle(R.string.backup_export_dialog_title)
            .setItems(options) { _, which ->
                if (which == 0) {
                    promptEncryptedBackupPassword()
                } else {
                    MaterialAlertDialogBuilder(context, R.style.RoundedCornersDialog)
                        .setTitle(R.string.backup_export_plaintext)
                        .setMessage(R.string.backup_export_plaintext_warning)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.continue_statement) { _, _ ->
                            ca.pkay.rcloneexplorer.security.VaultCrypto.zero(takeExportPassword(pendingExportRequestId))
                            pendingExportRequestId = null
                            pendingExportEncrypted = false
                            exportConfigFile(encrypted = false)
                        }
                        .show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptEncryptedBackupPassword() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val passInput = android.widget.EditText(this).apply {
            hint = getString(R.string.backup_password_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        val confirmInput = android.widget.EditText(this).apply {
            hint = getString(R.string.backup_password_confirm_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        container.addView(passInput)
        container.addView(confirmInput)
        val dialog = MaterialAlertDialogBuilder(context, R.style.RoundedCornersDialog)
            .setTitle(R.string.backup_password_title)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val e1 = passInput.text
                val e2 = confirmInput.text
                val p1 = CharArray(e1?.length ?: 0).also { e1?.getChars(0, it.size, it, 0); e1?.clear() }
                val p2 = CharArray(e2?.length ?: 0).also { e2?.getChars(0, it.size, it, 0); e2?.clear() }
                when {
                    p1.size < 8 -> {
                        ca.pkay.rcloneexplorer.security.VaultCrypto.zero(p1)
                        ca.pkay.rcloneexplorer.security.VaultCrypto.zero(p2)
                        Toasty.error(context, getString(R.string.vault_password_too_short), Toast.LENGTH_SHORT, true).show()
                    }
                    !p1.contentEquals(p2) -> {
                        ca.pkay.rcloneexplorer.security.VaultCrypto.zero(p1)
                        ca.pkay.rcloneexplorer.security.VaultCrypto.zero(p2)
                        Toasty.error(context, getString(R.string.vault_password_mismatch), Toast.LENGTH_SHORT, true).show()
                    }
                    else -> {
                        ca.pkay.rcloneexplorer.security.VaultCrypto.zero(p2)
                        ca.pkay.rcloneexplorer.security.VaultCrypto.zero(takeExportPassword(pendingExportRequestId))
                        val reqId = UUID.randomUUID().toString()
                        pendingExportPasswords[reqId] = p1
                        pendingExportRequestId = reqId
                        pendingExportEncrypted = true
                        exportConfigFile(encrypted = true)
                    }
                }
            }
            .create()
        dialog.setOnShowListener {
            ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(dialog.window, dialog.window?.decorView)
        }
        dialog.setOnDismissListener {
            passInput.text?.clear()
            confirmInput.text?.clear()
        }
        dialog.show()
    }

    fun startConfigImportFlow() {
        val configUri = rclone.searchExternalConfig()
        if (rclone.isConfigFileCreated()) {
            warnUserAboutOverwritingConfiguration()
        } else if (configUri != null) {
            askUseExternalConfig(configUri)
        } else {
            importConfigFile()
        }
    }

    private fun startFragment(fragmentToStart: Fragment) {
        fragment = fragmentToStart
        val fragmentManager = supportFragmentManager

        if (!fragmentManager.isStateSaved && !isDestroyed) {
            repeat(fragmentManager.backStackEntryCount) {
                fragmentManager.popBackStack()
            }
        }

        if (!isFinishing && !isDestroyed) {
            fragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.flFragment, fragmentToStart)
                .commitAllowingStateLoss()
        }
        syncChromeForCurrentFragment()
    }

    fun startRemotesFragment() {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        val fm = supportFragmentManager
        currentTabKey = SharedPreferencesUtil.TAB_REMOTES
        SharedPreferencesUtil.setLastOpenTab(this, currentTabKey)
        selectNavItem(currentTabKey)
        if (fm.backStackEntryCount > 0) {
            fm.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        val remotesFragment = RemotesFragment.newInstance()
        val tx = fm.beginTransaction().setReorderingAllowed(true)
        for (existing in fm.fragments) {
            if (existing.id == R.id.flFragment) {
                tx.remove(existing)
            }
        }
        tx.add(R.id.flFragment, remotesFragment, tabTagFor(SharedPreferencesUtil.TAB_REMOTES))
            .commitAllowingStateLoss()
        fragment = remotesFragment
        lastChromeState = -1
        syncChromeForCurrentFragment()
    }

    private fun warnUserAboutOverwritingConfiguration() {
        MaterialAlertDialogBuilder(context, R.style.RoundedCornersDialog)
            .setTitle(R.string.replace_config_file_question)
            .setMessage(R.string.config_file_lost_statement)
            .setPositiveButton(R.string.continue_statement) { dialogInterface, _ ->
                dialogInterface.cancel()
                val configUri = rclone.searchExternalConfig()
                if (configUri != null) {
                    askUseExternalConfig(configUri)
                } else {
                    importConfigFile()
                }
            }
            .setNegativeButton(R.string.cancel) { dialogInterface, _ -> dialogInterface.cancel() }
            .show()
    }

    fun askUseExternalConfig(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle(R.string.config_use_external_question)
            .setMessage(context.getString(R.string.config_import_external_explain, uri.toString()))
            .setPositiveButton(R.string.continue_statement) { dialogInterface, _ ->
                dialogInterface.cancel()
                runCopyConfigFile(uri)
            }
            .setNegativeButton(R.string.cancel) { dialogInterface, _ ->
                dialogInterface.cancel()
                importConfigFile()
            }
            .show()
    }

    private fun askForConfigPassword() {
        findViewById<View>(R.id.locked_config).visibility = View.VISIBLE
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
            return
        }
        if (supportFragmentManager.findFragmentByTag("input dialog") != null) {
            return
        }
        InputDialog()
            .setTitle(R.string.config_password_protected)
            .setMessage(R.string.please_enter_password)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            .show(supportFragmentManager, "input dialog")
    }

    /*
     * Input Dialog callback
     */
    override fun onPositive(tag: String?, input: String) {
        runDecryptConfig(input)
    }

    fun importConfigFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        importFlowToken = VaultManager.beginExternalFlow()
        if (!tryStartActivityForResult(this, intent, READ_REQUEST_CODE)) {
            endImportFlow()
        }
    }

    fun exportConfigFile(encrypted: Boolean = false) {
        val date = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US)
        val localTime = date.format(Calendar.getInstance().time)
        val ext = if (encrypted) "sbk" else "zip"
        val mime = if (encrypted) "application/octet-stream" else "application/zip"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, "${getString(R.string.app_name)}-backup-$localTime.$ext")
        }
        exportFlowToken = VaultManager.beginExternalFlow()
        if (!tryStartActivityForResult(this, intent, WRITE_REQUEST_CODE)) {
            ca.pkay.rcloneexplorer.security.VaultCrypto.zero(takeExportPassword(pendingExportRequestId))
            pendingExportRequestId = null
            endExportFlow()
        }
    }

    fun requestPermissions() {
        if (VaultManager.isLocked(this)) {
            return
        }
        val refreshLocalAliases = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(getString(R.string.pref_key_refresh_local_aliases), true)
        if (refreshLocalAliases) {
            FLog.d(TAG, "Reloading local path aliases")
            val refresh = RefreshLocalAliases()
            if (refresh.isRequired()) {
                refresh.execute()
            }
        }
    }

    override fun onRemoteClick(remote: RemoteItem) {
        startRemote(remote, true)
    }

    private fun startRemote(remote: RemoteItem, addToBackStack: Boolean) {
        if (isFinishing || isDestroyed) {
            return
        }
        val explorerFragment = FileExplorerFragment.newInstance(remote)
        explorerFragment.enterTransition = MaterialSharedAxis(MaterialSharedAxis.X, true).setDuration(120)
        explorerFragment.returnTransition = MaterialSharedAxis(MaterialSharedAxis.X, false).setDuration(100)
        val prev = fragment
        fragment = explorerFragment
        val transaction = supportFragmentManager.beginTransaction().setReorderingAllowed(true)
        if (addToBackStack) {
            if (prev != null && prev.isAdded && !prev.isHidden) {
                transaction.hide(prev)
            }
            transaction.add(R.id.flFragment, explorerFragment, fileExplorerFragmentTag)
            transaction.addToBackStack(null)
        } else {
            transaction.replace(R.id.flFragment, explorerFragment, fileExplorerFragmentTag)
        }
        transaction.commitAllowingStateLoss()
        syncChromeForCurrentFragment()

        AppShortcutsHelper.reportAppShortcutUsage(this, remote.name)
    }

    private fun runCopyConfigFile(uri: Uri, decryptPassword: CharArray? = null) {
        val failureUnspecified = 1
        val failureRcloneConfNotValid = 2
        val failureZipNoJson = 3
        val failureZipInvalidJson = 4
        val failureZipInvalidConf = 5
        val failureZipMissingConf = 6
        val failureEncryptedDecrypt = 7
        val successImport = 0
        if (backgroundExecutor.isShutdown) {
            ca.pkay.rcloneexplorer.security.VaultCrypto.zero(decryptPassword)
            return
        }

        findViewById<View>(R.id.locked_config).visibility = View.GONE
        val loadingDialog = LoadingDialog()
            .setTitle(R.string.copying_rclone_config)
            .setCanCancel(false)
        if (!isFinishing && !isDestroyed && !supportFragmentManager.isStateSaved) {
            loadingDialog.show(supportFragmentManager, "loading dialog")
        }

        backgroundExecutor.execute {
            try {
            var statusCode = failureUnspecified
            val resolver = context.contentResolver
            val header = ByteArray(4)
            val headerLen = try {
                resolver.openInputStream(uri)?.use { ins ->
                    var readTotal = 0
                    while (readTotal < 4) {
                        val r = ins.read(header, readTotal, 4 - readTotal)
                        if (r <= 0) break
                        readTotal += r
                    }
                    readTotal
                } ?: 0
            } catch (_: Exception) {
                0
            }
            val isEncryptedSbk = headerLen == 4 && ca.pkay.rcloneexplorer.security.VaultCrypto.isEncryptedBackup(header)
            val hasZipMagic = headerLen == 4 &&
                header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
                ((header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                    (header[2] == 0x05.toByte() && header[3] == 0x06.toByte()))
            if (isEncryptedSbk && decryptPassword == null) {
                mainHandler.post {
                    Dialogs.dismissSilently(loadingDialog)
                    if (!isFinishing && !isDestroyed) {
                        if (rclone.isConfigEncrypted()) {
                            findViewById<View>(R.id.locked_config)?.visibility = View.VISIBLE
                        }
                        askForEncryptedBackupPassword(uri)
                    }
                }
                return@execute
            }

            val importUri: Uri
            var decryptedZipTemp: File? = null
            if (isEncryptedSbk && decryptPassword != null) {
                val maxEncryptedBytes = 32 * 1024 * 1024L
                val decryptedBytes = try {
                    val encBytes = resolver.openInputStream(uri)?.use { ins ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8 * 1024)
                        var total = 0L
                        while (true) {
                            val r = ins.read(buf)
                            if (r == -1) break
                            total += r
                            if (total > maxEncryptedBytes) throw IOException("Encrypted backup too large")
                            out.write(buf, 0, r)
                        }
                        out.toByteArray()
                    } ?: throw IOException("Cannot open backup")
                    ca.pkay.rcloneexplorer.security.VaultCrypto.decryptWithPassword(encBytes, decryptPassword)
                } catch (_: Throwable) {
                    statusCode = failureEncryptedDecrypt
                    null
                } finally {
                    ca.pkay.rcloneexplorer.security.VaultCrypto.zero(decryptPassword)
                }
                if (decryptedBytes == null) {
                    mainHandler.post {
                        Dialogs.dismissSilently(loadingDialog)
                        if (!isFinishing && !isDestroyed) {
                            Toasty.error(context, getString(R.string.backup_decrypt_failed), Toast.LENGTH_LONG, true).show()
                        }
                    }
                    return@execute
                }
                val temp = File.createTempFile("sbk_import_", ".zip", context.filesDir)
                try {
                    ca.pkay.rcloneexplorer.security.VaultCrypto.writeAtomic(temp, decryptedBytes)
                } finally {
                    ca.pkay.rcloneexplorer.security.VaultCrypto.zero(decryptedBytes)
                }
                decryptedZipTemp = temp
                importUri = Uri.fromFile(temp)
            } else {
                ca.pkay.rcloneexplorer.security.VaultCrypto.zero(decryptPassword)
                importUri = uri
            }

            try {
            val mime = if (decryptedZipTemp != null) "application/zip" else resolver.getType(importUri)

            val isZip = decryptedZipTemp != null ||
                hasZipMagic ||
                mime == "application/zip" ||
                mime == "application/x-zip-compressed" ||
                (importUri.lastPathSegment?.lowercase(Locale.ROOT)?.endsWith(".zip") == true)

            if (VaultManager.isLocked(context)) {
                mainHandler.post {
                    Dialogs.dismissSilently(loadingDialog)
                    if (!isFinishing && !isDestroyed) {
                        pendingImportUri = uri
                        startActivity(Intent(this, VaultUnlockActivity::class.java))
                    }
                }
                return@execute
            }

            val success = if (isZip) {
                // Validate database JSON & prefs BEFORE overwriting rclone.conf so corrupt ZIPs
                // cannot leave half-imported state.
                val dbJson: String?
                val prefsJson: String?
                val confFile = File(context.filesDir, "rclone.conf")
                val backupConf = File(context.filesDir, "rclone.conf.import.bak")
                var hadPriorConf = false
                try {
                    dbJson = rclone.readDatabaseJson(importUri)
                    prefsJson = rclone.readSharedPrefs(importUri)
                    // Fully parse/validate DB triggers, tasks, favorites, and prefs JSON BEFORE overwriting rclone.conf.
                    Importer.createTriggerlist(dbJson)
                    Importer.createTasklist(dbJson)
                    Importer.createFavoritesList(dbJson)
                    JSONObject(prefsJson)
                    VaultManager.runIfUnlocked(context) {
                        if (confFile.exists()) {
                            hadPriorConf = confFile.copyTo(backupConf, overwrite = true).exists()
                        }
                        val validRclone = try {
                            rclone.copyConfigFileFromZip(importUri)
                        } catch (e: Exception) {
                            statusCode = failureZipMissingConf
                            false
                        }
                        if (statusCode == failureZipMissingConf) {
                            false
                        } else if (!validRclone) {
                            statusCode = failureZipInvalidConf
                            false
                        } else {
                            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                            val prevDbJson = try {
                                ca.pkay.rcloneexplorer.Database.json.Exporter.create(context)
                            } catch (_: Exception) {
                                null
                            }
                            val prevPrefsJson = try {
                                SharedPreferencesBackup.export(context)
                            } catch (_: Exception) {
                                null
                            }
                            try {
                                prefs.edit()
                                    .remove(getString(R.string.shared_preferences_pinned_remotes))
                                    .remove(getString(R.string.shared_preferences_drawer_pinned_remotes))
                                    .remove(getString(R.string.shared_preferences_hidden_remotes))
                                    .remove(getString(R.string.pref_key_accessible_storage_locations))
                                    .apply()
                                Importer.importJson(dbJson, context, fromExternalBackup = !isEncryptedSbk)
                                SharedPreferencesBackup.importJson(prefsJson, context, fromExternalBackup = !isEncryptedSbk)
                                Rclone.invalidateConfigCache()
                                VaultManager.syncRcloneConfToVault(context)
                                VaultManager.syncTasksToVault(context)
                                VaultManager.syncPrefsToVault(context)
                                statusCode = successImport
                                true
                            } catch (e: Exception) {
                                if (hadPriorConf && backupConf.exists()) {
                                    try {
                                        backupConf.copyTo(confFile, overwrite = true)
                                        Rclone.invalidateConfigCache()
                                        VaultManager.syncRcloneConfToVault(context)
                                    } catch (_: Exception) {
                                    }
                                }
                                if (prevDbJson != null) {
                                    try {
                                        Importer.importJson(prevDbJson, context)
                                        VaultManager.syncTasksToVault(context)
                                    } catch (_: Exception) {
                                    }
                                }
                                if (prevPrefsJson != null) {
                                    try {
                                        SharedPreferencesBackup.importJson(prevPrefsJson, context)
                                        VaultManager.syncPrefsToVault(context)
                                    } catch (_: Exception) {
                                    }
                                }
                                statusCode = failureZipInvalidJson
                                false
                            }
                        }
                    }
                } catch (e: JSONException) {
                    statusCode = failureZipInvalidJson
                    false
                } catch (_: OutOfMemoryError) {
                    statusCode = failureZipInvalidJson
                    false
                } catch (e: Exception) {
                    statusCode = failureZipNoJson
                    false
                } finally {
                    if (backupConf.exists()) {
                        ca.pkay.rcloneexplorer.security.VaultCrypto.secureDelete(backupConf)
                    }
                }
            } else {
                try {
                    VaultManager.runIfUnlocked(context) {
                        if (rclone.copyConfigFile(importUri)) {
                            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                            prefs.edit()
                                .remove(getString(R.string.shared_preferences_pinned_remotes))
                                .remove(getString(R.string.shared_preferences_drawer_pinned_remotes))
                                .remove(getString(R.string.shared_preferences_hidden_remotes))
                                .remove(getString(R.string.pref_key_accessible_storage_locations))
                                .apply()
                            Rclone.invalidateConfigCache()
                            VaultManager.syncRcloneConfToVault(context)
                            statusCode = successImport
                            true
                        } else {
                            statusCode = failureRcloneConfNotValid
                            false
                        }
                    }
                } catch (e: IOException) {
                    statusCode = failureRcloneConfNotValid
                    false
                } catch (_: OutOfMemoryError) {
                    statusCode = failureRcloneConfNotValid
                    false
                }
            }

            var importedIsEncrypted = false
            var importedRemotes: List<RemoteItem> = emptyList()
            if (success) {
                importedIsEncrypted = rclone.isConfigEncrypted()
                if (!importedIsEncrypted) {
                    importedRemotes = rclone.getRemotes()
                    AppShortcutsHelper.removeAllAppShortcuts(context)
                    AppShortcutsHelper.populateAppShortcuts(context, importedRemotes.toMutableList())
                }
            }

            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                if (isFinishing || isDestroyed) {
                    return@post
                }
                if (!success) {
                    if (rclone.isConfigEncrypted()) {
                        findViewById<View>(R.id.locked_config)?.visibility = View.VISIBLE
                    }
                    val errorMessage = when (statusCode) {
                        failureRcloneConfNotValid, failureZipInvalidConf -> getString(R.string.import_configuration_fail_rclone)
                        failureZipMissingConf -> getString(R.string.import_configuration_fail_zip_conf_missing)
                        failureZipNoJson, failureZipInvalidJson -> getString(R.string.import_configuration_fail_zip_json_missing)
                        failureEncryptedDecrypt -> getString(R.string.backup_decrypt_failed)
                        else -> getString(R.string.copying_rclone_config_fail)
                    }
                    Toasty.error(context, errorMessage, Toast.LENGTH_LONG, true).show()
                    return@post
                }
                val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
                if (sharedPreferences.getBoolean(getString(R.string.pref_key_enable_saf), false)) {
                    val appCtx = context.applicationContext
                    Thread { RemoteConfigHelper.enableSaf(appCtx) }.start()
                }

                if (importedIsEncrypted) {
                    askForConfigPassword()
                } else {
                    startRemotesFragment()
                    if (importedRemotes.isEmpty()) {
                        Toasty.warning(context, getString(R.string.import_config_empty_warning), Toast.LENGTH_LONG, true).show()
                    } else {
                        Toasty.success(context, getString(R.string.import_config_success_count, importedRemotes.size), Toast.LENGTH_SHORT, true).show()
                    }
                }
            }
            } finally {
                decryptedZipTemp?.let { ca.pkay.rcloneexplorer.security.VaultCrypto.secureDelete(it) }
            }
            } finally {
                endImportFlow()
            }
        }
    }

    private fun askForEncryptedBackupPassword(uri: Uri) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val passInput = android.widget.EditText(this).apply {
            hint = getString(R.string.backup_decrypt_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        container.addView(passInput)
        val dialog = MaterialAlertDialogBuilder(context, R.style.RoundedCornersDialog)
            .setTitle(R.string.backup_decrypt_title)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val e = passInput.text
                val chars = CharArray(e?.length ?: 0).also { e?.getChars(0, it.size, it, 0); e?.clear() }
                if (chars.isEmpty()) {
                    Toasty.error(context, getString(R.string.backup_decrypt_failed), Toast.LENGTH_SHORT, true).show()
                    return@setPositiveButton
                }
                runCopyConfigFile(uri, chars)
            }
            .create()
        dialog.setOnShowListener {
            ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(dialog.window, dialog.window?.decorView)
        }
        dialog.setOnDismissListener { passInput.text?.clear() }
        dialog.show()
    }

    private inner class RefreshLocalAliases {

        private val emulatedId = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"
        private var loadingDialog: LoadingDialog? = null

        private fun isPermissable(file: File): Boolean {
            return when {
                Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> Environment.isExternalStorageLegacy(file)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Environment.isExternalStorageManager(file)
                else -> true
            }
        }

        fun isRequired(): Boolean {
            val persisted = PreferenceManager.getDefaultSharedPreferences(context)
                .getString(getString(R.string.pref_key_accessible_storage_locations), null)
            val externalVolumes = persisted?.split("|")?.toTypedArray()

            val current = (context.getExternalFilesDirs(null) ?: emptyArray())
                .filterNotNull()
                .map { getRootOrSelf(it) }
                .filter { isPermissable(it) }
                .map { it.absolutePath }
                .toTypedArray()

            return if (Arrays.deepEquals(externalVolumes, current)) {
                FLog.d(TAG, "Storage volumes not changed, no refresh required")
                false
            } else {
                FLog.d(TAG, "Storage volumnes changed, refresh required")
                val joined = TextUtils.join("|", current)
                PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .putString(getString(R.string.pref_key_accessible_storage_locations), joined)
                    .apply()
                true
            }
        }

        fun execute() {
            if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved || backgroundExecutor.isShutdown) {
                FLog.w(TAG, "Invalid state, stopping drive refresh")
                return
            }
            findViewById<View>(R.id.locked_config)?.visibility = View.GONE
            loadingDialog = LoadingDialog()
                .setTitle(R.string.refreshing_local_alias_remotes)
                .setCanCancel(false)
            loadingDialog?.show(supportFragmentManager, "loading dialog")

            backgroundExecutor.execute {
                val pref = PreferenceManager.getDefaultSharedPreferences(context)
                val generated = HashSet(pref.getStringSet(getString(R.string.pref_key_local_alias_remotes), emptySet()) ?: emptySet())
                val renamed = HashSet(pref.getStringSet(getString(R.string.pref_key_renamed_remotes), emptySet()) ?: emptySet())
                val editor = pref.edit()
                for (remote in generated) {
                    rclone.deleteRemote(remote)
                    ca.pkay.rcloneexplorer.util.FavoritesRepository.handleRemoteDeleted(context.applicationContext, remote)
                    renamed.remove(remote)
                    editor.remove(getString(R.string.pref_key_renamed_remote_prefix, remote))
                }
                editor.putStringSet(getString(R.string.pref_key_renamed_remotes), renamed)
                editor.apply()

                val dirs = context.getExternalFilesDirs(null) ?: emptyArray()
                for (file in dirs) {
                    if (file == null) continue
                    if (file.path.contains(BuildConfig.APPLICATION_ID)) {
                        try {
                            val root = getVolumeRoot(file)
                            if (root.canRead()) {
                                addLocalRemote(root)
                            } else if (file.canRead()) {
                                addLocalRemote(file)
                            }
                        } catch (e: NullPointerException) {
                            FLog.w(TAG, "doInBackground: could not read file", e)
                        } catch (e: IOException) {
                            FLog.w(TAG, "doInBackground: could not read file", e)
                        }
                    }
                }

                val refreshedRemotes = rclone.getRemotes()
                AppShortcutsHelper.removeAllAppShortcuts(context)
                AppShortcutsHelper.populateAppShortcuts(context, refreshedRemotes.toMutableList())

                mainHandler.post {
                    Dialogs.dismissSilently(loadingDialog)
                    if (isFinishing || isDestroyed) {
                        return@post
                    }
                    if (fragment is RemotesFragment) {
                        startRemotesFragment()
                    }
                }
            }
        }

        private fun getRootOrSelf(file: File): File {
            val root = getVolumeRoot(file)
            return if (root.canRead()) root else file
        }

        private fun getVolumeRoot(file: File): File {
            val path = file.absolutePath
            var levelsUp = 0
            var index = path.length
            while (levelsUp++ <= 3) {
                val next = path.lastIndexOf('/', index - 1)
                if (next <= 0) {
                    return file
                }
                index = next
            }
            return File(path.substring(0, index))
        }

        @Throws(IOException::class)
        private fun addLocalRemote(root: File) {
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            var name = root.canonicalPath
            var id = UUID.randomUUID().toString()
            try {
                if (Environment.isExternalStorageEmulated(root)) {
                    id = emulatedId
                }
            } catch (e: IllegalArgumentException) {
                FLog.e(TAG, "RefreshLocalAliases/addLocalRemote: %s is not a valid path", e, name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val storageManager = getSystemService(Context.STORAGE_SERVICE) as StorageManager
                val storageVolume = storageManager.getStorageVolume(root)
                if (storageVolume != null) {
                    name = storageVolume.getDescription(context)
                    storageVolume.uuid?.let { id = it }
                }
            }

            val path = root.absolutePath
            val options = arrayListOf(id, "alias", "remote", path)
            FLog.d(TAG, "Adding local remote [%s] remote = %s", id, path)
            val process = rclone.configCreate(options) ?: return
            val stdoutDrainer = Thread {
                try {
                    process.inputStream.bufferedReader().use { it.readText() }
                } catch (_: Exception) {
                }
            }
            val stderrDrainer = Thread {
                try {
                    process.errorStream.bufferedReader().use { it.readText() }
                } catch (_: Exception) {
                }
            }
            stdoutDrainer.start()
            stderrDrainer.start()
            try {
                process.waitFor()
                if (process.exitValue() != 0) {
                    FLog.w(TAG, "addLocalRemote: process error")
                    return
                }
            } catch (e: InterruptedException) {
                process.destroy()
                Thread.currentThread().interrupt()
                FLog.e(TAG, "addLocalRemote: process error", e)
                return
            } finally {
                try { stdoutDrainer.join(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
                try { stderrDrainer.join(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            }
            val written = VaultManager.runIfUnlocked(context) {
                val renamedRemotes = HashSet(pref.getStringSet(getString(R.string.pref_key_renamed_remotes), emptySet()) ?: emptySet())
                val pinnedRemotes = HashSet(pref.getStringSet(getString(R.string.shared_preferences_pinned_remotes), emptySet()) ?: emptySet())
                val generatedRemotes = HashSet(pref.getStringSet(getString(R.string.pref_key_local_alias_remotes), emptySet()) ?: emptySet())
                renamedRemotes.add(id)
                pinnedRemotes.add(id)
                generatedRemotes.add(id)
                pref.edit()
                    .putStringSet(getString(R.string.pref_key_renamed_remotes), renamedRemotes)
                    .putString(getString(R.string.pref_key_renamed_remote_prefix, id), name)
                    .putStringSet(getString(R.string.shared_preferences_pinned_remotes), pinnedRemotes)
                    .putStringSet(getString(R.string.pref_key_local_alias_remotes), generatedRemotes)
                    .apply()
                Rclone.invalidateConfigCache()
                VaultManager.syncRcloneConfToVault(context)
                true
            }
            if (!written) {
                FLog.w(TAG, "addLocalRemote: vault locked before saving alias remote")
            }
        }
    }

    private fun runDecryptConfig(password: String) {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved || backgroundExecutor.isShutdown) return
        val loadingDialog = LoadingDialog()
            .setTitle(R.string.working)
            .setCanCancel(false)
        loadingDialog.show(supportFragmentManager, "loading dialog")

        backgroundExecutor.execute {
            val success = rclone.decryptConfig(password)
            val decryptedRemotes = if (success) {
                VaultManager.syncRcloneConfToVault(context)
                val list = rclone.getRemotes()
                AppShortcutsHelper.removeAllAppShortcuts(context)
                AppShortcutsHelper.populateAppShortcuts(context, list.toMutableList())
                list
            } else {
                emptyList()
            }
            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                if (isFinishing || isDestroyed) {
                    return@post
                }
                if (!success) {
                    Toasty.error(context, getString(R.string.error_unlocking_config), Toast.LENGTH_LONG, true).show()
                    askForConfigPassword()
                } else {
                    findViewById<View>(R.id.locked_config).visibility = View.GONE
                    startRemotesFragment()
                }
            }
        }
    }
}

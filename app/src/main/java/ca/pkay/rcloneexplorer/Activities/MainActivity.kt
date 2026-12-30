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
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Database.json.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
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
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivityForResult
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.util.SharedPreferencesUtil
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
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
    NavigationView.OnNavigationItemSelectedListener,
    RemotesFragment.OnRemoteClickListener,
    RemotesFragment.AddRemoteToNavDrawer,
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
    }

    private val fileExplorerFragmentTag = "ca.pkay.rcexplorer.MAIN_ACTIVITY_FILE_EXPLORER_TAG"
    private lateinit var navigationView: NavigationView
    private lateinit var drawer: DrawerLayout
    private lateinit var rclone: Rclone
    private var fragment: Fragment? = null
    private lateinit var context: Context
    private lateinit var drawerPinnedRemoteIds: HashMap<Int, RemoteItem>
    private var availableDrawerPinnedRemoteId = 2
    private var pendingVaultInit = false
    private var savedInstanceStateForVault: Bundle? = null
    private var pendingImportUri: Uri? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val backgroundExecutor = Executors.newSingleThreadExecutor()
    private lateinit var backPressedCallback: OnBackPressedCallback
    private var appliedThemeConfig: ca.pkay.rcloneexplorer.util.ThemeEngine.ThemeConfig? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ActivityHelper.applyTheme(this)
        appliedThemeConfig = ca.pkay.rcloneexplorer.util.ThemeEngine.resolveCurrentConfig(this)

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        val allPermissionsGranted = PermissionManager(this).hasAllRequiredPermissions()
        val completedIntroOnce = OnboardingActivity.completedIntro(this)
        if (!allPermissionsGranted || !completedIntroOnce) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        context = this
        drawerPinnedRemoteIds = HashMap()
        availableDrawerPinnedRemoteId = 2
        setContentView(R.layout.activity_main)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_menu)
        }

        drawer = findViewById(R.id.drawer_layout)
        navigationView = findViewById(R.id.nav_view)
        navigationView.setNavigationItemSelectedListener(this)

        setupBackPressedCallback()
        supportFragmentManager.addOnBackStackChangedListener {
            fragment = supportFragmentManager.findFragmentById(R.id.flFragment)
        }

        rclone = Rclone(this)

        findViewById<View>(R.id.locked_config_btn).setOnClickListener { askForConfigPassword() }

        val intent = intent

        if (savedInstanceState != null && savedInstanceState.containsKey(SAVED_PENDING_IMPORT_URI)) {
            val rawUri = savedInstanceState.getString(SAVED_PENDING_IMPORT_URI)
            if (rawUri != null) {
                pendingImportUri = Uri.parse(rawUri)
            }
        }

        if (VaultManager.isLocked(this)) {
            pendingVaultInit = true
            savedInstanceStateForVault = savedInstanceState
            setupDrawerFooterListeners()
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            return
        }

        setupDrawerFooterListeners()
        completeUnlockedInit(sharedPreferences, intent, savedInstanceState)
    }

    private fun setupDrawerFooterListeners() {
        findViewById<View>(R.id.navAbout).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        findViewById<View>(R.id.navSettings).setOnClickListener {
            val settingsIntent = Intent(this, SettingsActivity::class.java)
            tryStartActivityForResult(this, settingsIntent, SETTINGS_CODE)
        }
    }

    private fun setupBackPressedCallback() {
        backPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val drawerLayout = findViewById<DrawerLayout>(R.id.drawer_layout)
                var shouldDelegateToSuper = true

                if (drawerLayout != null && drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                    shouldDelegateToSuper = false
                } else {
                    val current = fragment
                    if (current != null) {
                        when (current) {
                            is FileExplorerFragment -> {
                                if (current.onBackButtonPressed()) {
                                    return
                                } else {
                                    findViewById<View>(R.id.searchButton)?.visibility = View.INVISIBLE
                                    fragment = null
                                }
                            }
                            is TasksFragment, is TriggerFragment, is FavoritesFragment -> {
                                findViewById<View>(R.id.searchButton)?.visibility = View.INVISIBLE
                                startRemotesFragment()
                                shouldDelegateToSuper = false
                            }
                            else -> {
                                findViewById<View>(R.id.searchButton)?.visibility = View.INVISIBLE
                            }
                        }
                    } else {
                        findViewById<View>(R.id.searchButton)?.visibility = View.INVISIBLE
                    }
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
            val restored = supportFragmentManager.findFragmentById(R.id.flFragment)
            fragment = restored
            if (restored == null) {
                startRemotesFragment()
            }
        } else if (bundle != null && bundle.containsKey(AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME)) {
            val remoteName = bundle.getString(AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME)
            val remoteItem = if (remoteName != null) rclone.getRemoteItemFromName(remoteName) else null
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
            if (bundle != null && bundle.containsKey(GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME)) {
                handleOpenRemoteFromSearch(intent)
                intent.removeExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME)
                intent.removeExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_PATH)
                intent.removeExtra(GlobalSearchActivity.EXTRA_MOVE_FILE_ITEM)
            }
            if (MAIN_ACTIVITY_START_LOG == intent.action) {
                startLogFragment()
                intent.action = null
            }
            if (MAIN_ACTIVITY_START_IMPORT == intent.action) {
                startConfigImportFlow()
                intent.action = null
            }
            if (MAIN_ACTIVITY_START_EXPORT == intent.action) {
                startConfigExportFlow()
                intent.action = null
            }
        }

        pinRemotesToDrawer()
        updatePermissionFragmentVisibility()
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
        if (intent.hasExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME)) {
            handleOpenRemoteFromSearch(intent)
            intent.removeExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME)
            intent.removeExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_PATH)
            intent.removeExtra(GlobalSearchActivity.EXTRA_MOVE_FILE_ITEM)
        }
        when (intent.action) {
            MAIN_ACTIVITY_START_LOG -> {
                startLogFragment()
                navigationView.setCheckedItem(R.id.nav_logs)
                intent.action = null
            }
            MAIN_ACTIVITY_START_IMPORT -> {
                startConfigImportFlow()
                intent.action = null
            }
            MAIN_ACTIVITY_START_EXPORT -> {
                startConfigExportFlow()
                intent.action = null
            }
        }
    }

    private fun handleOpenRemoteFromSearch(intent: Intent) {
        val targetRemote = intent.getStringExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_NAME) ?: return
        val targetPath = intent.getStringExtra(GlobalSearchActivity.EXTRA_OPEN_REMOTE_PATH)
        @Suppress("DEPRECATION")
        val moveItem = intent.getParcelableExtra<ca.pkay.rcloneexplorer.Items.FileItem>(
            GlobalSearchActivity.EXTRA_MOVE_FILE_ITEM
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
        fragment = explorerFragment
        val tx = supportFragmentManager.beginTransaction()
            .replace(R.id.flFragment, explorerFragment, fileExplorerFragmentTag)
        if (addToBackStack) {
            tx.addToBackStack(null)
        }
        tx.commitAllowingStateLoss()
        AppShortcutsHelper.reportAppShortcutUsage(this, remoteItem.name)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || !::navigationView.isInitialized) {
            return
        }
        if (VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            return
        }
        if (pendingVaultInit) {
            pendingVaultInit = false
            setupDrawerFooterListeners()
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
        updatePermissionFragmentVisibility()
        if (MAIN_ACTIVITY_START_LOG == intent?.action) {
            startLogFragment()
            navigationView.setCheckedItem(R.id.nav_logs)
            intent.action = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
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

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return if (item.itemId == android.R.id.home && fragment !is FileExplorerFragment) {
            drawer.openDrawer(GravityCompat.START)
            true
        } else {
            super.onOptionsItemSelected(item)
        }
    }

    fun openNavigationDrawer() {
        drawer.openDrawer(GravityCompat.START)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        when (requestCode) {
            READ_REQUEST_CODE -> {
                VaultManager.isExternalFlowActive = false
                if (resultCode == Activity.RESULT_OK) {
                    val uri = data?.data ?: return
                    // If vault auto-locked while the file picker was open, wait until after unlock
                    // so unlock() cannot overwrite the freshly imported rclone.conf.
                    if (VaultManager.isLocked(this)) {
                        pendingImportUri = uri
                    } else {
                        runCopyConfigFile(uri)
                    }
                }
            }
            SETTINGS_CODE -> if (resultCode == RESULT_OK) {
                val themeChanged = data?.getBooleanExtra(SettingsActivity.THEME_CHANGED, false) ?: false
                if (themeChanged && ca.pkay.rcloneexplorer.util.ThemeEngine.resolveCurrentConfig(this) != appliedThemeConfig) {
                    recreate()
                }
            }
            WRITE_REQUEST_CODE -> {
                VaultManager.isExternalFlowActive = false
                if (resultCode == RESULT_OK) {
                    val uri = data?.data ?: return
                    val appCtx = applicationContext
                    Thread {
                        try {
                            rclone.exportConfigFile(uri)
                        } catch (e: IOException) {
                            FLog.e(TAG, "Could not export config file to %s", e, uri)
                            runOnUiThread {
                                if (!isFinishing) {
                                    Toasty.error(appCtx, getString(R.string.error_exporting_config_file), Toast.LENGTH_SHORT, true).show()
                                }
                            }
                        }
                    }.start()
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
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
        backgroundExecutor.shutdown()
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        val id = item.itemId
        navigationView.setCheckedItem(id)
        if (drawerPinnedRemoteIds.containsKey(id)) {
            drawerPinnedRemoteIds[id]?.let { startPinnedRemote(it) }
            return true
        }

        // Hide search icon when navigating away from the file explorer
        findViewById<View>(R.id.searchButton)?.visibility = View.INVISIBLE

        // set the last used fragment on each call.
        when (id) {
            R.id.nav_remotes,
            R.id.nav_favorites,
            R.id.nav_tasks,
            R.id.nav_trigger,
            R.id.nav_logs,
            R.id.nav_permissions -> SharedPreferencesUtil.setLastOpenFragment(this, id)
            R.id.nav_import,
            R.id.nav_export -> SharedPreferencesUtil.setLastOpenFragment(this, R.id.nav_remotes)
        }
        startFragmentById(id)

        findViewById<DrawerLayout>(R.id.drawer_layout).closeDrawer(GravityCompat.START)
        return true
    }

    private fun startFragmentById(id: Int) {
        when (id) {
            R.id.nav_remotes -> startRemotesFragment()
            R.id.nav_favorites -> startFavoritesFragment()
            R.id.nav_tasks -> startTasksFragment()
            R.id.nav_trigger -> startTriggerFragment()
            R.id.nav_logs -> startLogFragment()
            R.id.nav_permissions -> startPermissionFragment()
        }
    }

    private fun startConfigExportFlow() {
        if (rclone.isConfigFileCreated()) {
            exportConfigFile()
        } else {
            Toasty.info(this, getString(R.string.no_config_found), Toast.LENGTH_SHORT, true).show()
        }
    }

    private fun startConfigImportFlow() {
        val configUri = rclone.searchExternalConfig()
        if (rclone.isConfigFileCreated()) {
            warnUserAboutOverwritingConfiguration()
        } else if (configUri != null) {
            askUseExternalConfig(configUri)
        } else {
            importConfigFile()
        }
    }

    private fun startFavoritesFragment() {
        startFragment(FavoritesFragment.newInstance())
    }

    private fun startTasksFragment() {
        startFragment(TasksFragment.newInstance())
    }

    private fun startTriggerFragment() {
        startFragment(TriggerFragment.newInstance())
    }

    private fun startLogFragment() {
        startFragment(LogFragment.newInstance())
    }

    private fun startPermissionFragment() {
        startFragment(PermissionFragment.newInstance())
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
            fragmentManager.beginTransaction().replace(R.id.flFragment, fragmentToStart).commitAllowingStateLoss()
        }
    }

    private fun pinRemotesToDrawer(preloadedRemotes: List<RemoteItem>? = null) {
        val menu = navigationView.menu
        if (menu.findItem(1) != null) {
            return
        }

        val subMenu = menu.addSubMenu(R.id.drawer_pinned_header, 1, Menu.NONE, R.string.nav_drawer_pinned_header)

        val remoteItems = (preloadedRemotes ?: rclone.getRemotes()).sorted().toMutableList()
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val renamedRemotes = sharedPreferences.getStringSet(getString(R.string.pref_key_renamed_remotes), emptySet()) ?: emptySet()
        for (item in remoteItems) {
            if (renamedRemotes.contains(item.name)) {
                val displayName = sharedPreferences.getString(
                    getString(R.string.pref_key_renamed_remote_prefix, item.name),
                    item.name
                )
                item.displayName = displayName ?: item.name
            }
        }
        for (remoteItem in remoteItems) {
            if (remoteItem.isDrawerPinned) {
                val menuItem = subMenu.add(R.id.nav_pinned, availableDrawerPinnedRemoteId, Menu.NONE, remoteItem.displayName)
                drawerPinnedRemoteIds[availableDrawerPinnedRemoteId] = remoteItem
                availableDrawerPinnedRemoteId++
                menuItem.setIcon(remoteItem.remoteIcon)
            }
        }
    }

    fun startRemotesFragment() {
        val remotesFragment = RemotesFragment.newInstance()
        fragment = remotesFragment
        val fragmentManager = supportFragmentManager

        if (!fragmentManager.isStateSaved && !isDestroyed) {
            repeat(fragmentManager.backStackEntryCount) {
                fragmentManager.popBackStack()
            }
        }

        if (!isFinishing && !isDestroyed) {
            fragmentManager.beginTransaction().replace(R.id.flFragment, remotesFragment).commitAllowingStateLoss()
        }
        navigationView.setCheckedItem(R.id.nav_remotes)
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
        VaultManager.isExternalFlowActive = true
        if (!tryStartActivityForResult(this, intent, READ_REQUEST_CODE)) {
            VaultManager.isExternalFlowActive = false
        }
    }

    fun exportConfigFile() {
        val date = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US)
        val localTime = date.format(Calendar.getInstance().time)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "${getString(R.string.app_name)}-backup-$localTime.zip")
        }
        VaultManager.isExternalFlowActive = true
        if (!tryStartActivityForResult(this, intent, WRITE_REQUEST_CODE)) {
            VaultManager.isExternalFlowActive = false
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

    private fun updatePermissionFragmentVisibility() {
        val navMenu = navigationView.menu
        navMenu.findItem(R.id.nav_permissions)?.isVisible = !PermissionManager(this).hasAllPermissions()
    }

    override fun onRemoteClick(remote: RemoteItem) {
        startRemote(remote, true)
    }

    private fun startRemote(remote: RemoteItem, addToBackStack: Boolean) {
        if (isFinishing || isDestroyed) {
            return
        }
        val explorerFragment = FileExplorerFragment.newInstance(remote)
        fragment = explorerFragment
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.flFragment, explorerFragment, fileExplorerFragmentTag)
        if (addToBackStack) {
            transaction.addToBackStack(null)
        }
        transaction.commitAllowingStateLoss()

        AppShortcutsHelper.reportAppShortcutUsage(this, remote.name)
    }

    private fun startPinnedRemote(remoteItem: RemoteItem) {
        if (fragment is FileExplorerFragment) {
            val fragmentManager = supportFragmentManager
            // this is the case when remote gets started from a shortcut
            // therefore back should exit the app, and not go into remotes screen
            if (fragmentManager.backStackEntryCount == 0) {
                startRemote(remoteItem, false)
            } else {
                if (!fragmentManager.isStateSaved && !isDestroyed) {
                    repeat(fragmentManager.backStackEntryCount) {
                        fragmentManager.popBackStack()
                    }
                }
                startRemote(remoteItem, true)
            }
        } else {
            startRemote(remoteItem, true)
        }

        findViewById<DrawerLayout>(R.id.drawer_layout).closeDrawer(GravityCompat.START)
    }

    override fun addRemoteToNavDrawer() {
        refreshPinnedDrawer()
    }

    override fun removeRemoteFromNavDrawer() {
        refreshPinnedDrawer()
    }

    private fun refreshPinnedDrawer(preloadedRemotes: List<RemoteItem>? = null) {
        val menu = navigationView.menu
        menu.removeItem(1)
        drawerPinnedRemoteIds.clear()
        availableDrawerPinnedRemoteId = 2
        pinRemotesToDrawer(preloadedRemotes)
    }

    private fun runCopyConfigFile(uri: Uri) {
        val failureUnspecified = 1
        val failureRcloneConfNotValid = 2
        val failureZipNoJson = 3
        val failureZipInvalidJson = 4
        val failureZipInvalidConf = 5
        val failureZipMissingConf = 6
        val successImport = 0
        if (backgroundExecutor.isShutdown) return

        findViewById<View>(R.id.locked_config).visibility = View.GONE
        val loadingDialog = LoadingDialog()
            .setTitle(R.string.copying_rclone_config)
            .setCanCancel(false)
        if (!isFinishing && !isDestroyed && !supportFragmentManager.isStateSaved) {
            loadingDialog.show(supportFragmentManager, "loading dialog")
        }

        backgroundExecutor.execute {
            var statusCode = failureUnspecified
            val resolver = context.contentResolver
            val mime = resolver.getType(uri)

            val isZip = mime == "application/zip" ||
                mime == "application/x-zip-compressed" ||
                (uri.lastPathSegment?.lowercase(Locale.ROOT)?.endsWith(".zip") == true)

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
                    dbJson = rclone.readDatabaseJson(uri)
                    prefsJson = rclone.readSharedPrefs(uri)
                    // Fully parse/validate DB triggers, tasks, favorites, and prefs JSON BEFORE overwriting rclone.conf.
                    Importer.createTriggerlist(dbJson)
                    Importer.createTasklist(dbJson)
                    Importer.createFavoritesList(dbJson)
                    JSONObject(prefsJson)
                    if (VaultManager.isLocked(context)) {
                        statusCode = failureUnspecified
                        false
                    } else {
                        if (confFile.exists()) {
                            hadPriorConf = confFile.copyTo(backupConf, overwrite = true).exists()
                        }
                        val validRclone = try {
                            rclone.copyConfigFileFromZip(uri)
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
                            try {
                                val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                                prefs.edit()
                                    .remove(getString(R.string.shared_preferences_pinned_remotes))
                                    .remove(getString(R.string.shared_preferences_drawer_pinned_remotes))
                                    .remove(getString(R.string.shared_preferences_hidden_remotes))
                                    .remove(getString(R.string.pref_key_accessible_storage_locations))
                                    .apply()
                                Importer.importJson(dbJson, context)
                                SharedPreferencesBackup.importJson(prefsJson, context)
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
                                statusCode = failureZipInvalidJson
                                false
                            }
                        }
                    }
                } catch (e: JSONException) {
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
                    if (rclone.copyConfigFile(uri)) {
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
                } catch (e: IOException) {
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
                    val errorMessage = when (statusCode) {
                        failureRcloneConfNotValid, failureZipInvalidConf -> getString(R.string.import_configuration_fail_rclone)
                        failureZipMissingConf -> getString(R.string.import_configuration_fail_zip_conf_missing)
                        failureZipNoJson, failureZipInvalidJson -> getString(R.string.import_configuration_fail_zip_json_missing)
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
                    refreshPinnedDrawer(emptyList())
                    askForConfigPassword()
                } else {
                    refreshPinnedDrawer(importedRemotes)
                    startRemotesFragment()
                    if (importedRemotes.isEmpty()) {
                        Toasty.warning(context, getString(R.string.import_config_empty_warning), Toast.LENGTH_LONG, true).show()
                    } else {
                        Toasty.success(context, getString(R.string.import_config_success_count, importedRemotes.size), Toast.LENGTH_SHORT, true).show()
                    }
                }
            }
        }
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
                    refreshPinnedDrawer(refreshedRemotes)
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
            try {
                process.waitFor()
                if (process.exitValue() != 0) {
                    FLog.w(TAG, "addLocalRemote: process error")
                    return
                }
            } catch (e: InterruptedException) {
                FLog.e(TAG, "addLocalRemote: process error", e)
                return
            }
            val renamedRemotes = HashSet(pref.getStringSet(getString(R.string.pref_key_renamed_remotes), emptySet()) ?: emptySet())
            val pinnedRemotes = HashSet(pref.getStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), emptySet()) ?: emptySet())
            val generatedRemotes = HashSet(pref.getStringSet(getString(R.string.pref_key_local_alias_remotes), emptySet()) ?: emptySet())
            renamedRemotes.add(id)
            pinnedRemotes.add(id)
            generatedRemotes.add(id)
            pref.edit()
                .putStringSet(getString(R.string.pref_key_renamed_remotes), renamedRemotes)
                .putString(getString(R.string.pref_key_renamed_remote_prefix, id), name)
                .putStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), pinnedRemotes)
                .putStringSet(getString(R.string.pref_key_local_alias_remotes), generatedRemotes)
                .apply()
            Rclone.invalidateConfigCache()
            VaultManager.syncRcloneConfToVault(context)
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
                    refreshPinnedDrawer(decryptedRemotes)
                    startRemotesFragment()
                }
            }
        }
    }
}

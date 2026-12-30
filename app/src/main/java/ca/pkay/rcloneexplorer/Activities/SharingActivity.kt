package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Fragments.ShareRemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.ThemeEngine
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import es.dmoral.toasty.Toasty
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max

class SharingActivity :
    AppCompatActivity(),
    ShareRemotesFragment.OnRemoteClickListener,
    ShareFragment.OnShareDestinationSelected {

    private var fragment: Fragment? = null
    private val uploadList = ArrayList<String>()

    @Volatile
    private var dataReadyLatch = CountDownLatch(1)
    @Volatile
    private var copySucceeded: Boolean = false
    private var pendingShareIntent: Intent? = null
    private var copyStarted: Boolean = false
    private var uploadQueued: Boolean = false
    private var uploadFuture: Future<*>? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(window)
        setContentView(R.layout.activity_sharing)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(window, findViewById(android.R.id.content))

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val current = fragment
                if (current is ShareFragment && current.onBackButtonPressed()) {
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })

        val rclone = Rclone(this)
        val incoming = intent
        val action = incoming?.action
        val type = incoming?.type

        if ((action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) || type == null) {
            finish()
            return
        }

        if (savedInstanceState != null) {
            copyStarted = savedInstanceState.getBoolean(SAVED_COPY_STARTED, false)
            savedInstanceState.getStringArrayList(SAVED_UPLOAD_LIST)?.let {
                synchronized(uploadList) {
                    uploadList.clear()
                    uploadList.addAll(it)
                }
                if (copyStarted && it.isNotEmpty()) {
                    copySucceeded = true
                    dataReadyLatch.countDown()
                }
            }
            fragment = supportFragmentManager.findFragmentById(R.id.flFragment)
        }

        // Never copy shared files into unencrypted cache before the vault is unlocked.
        if (VaultManager.isLocked(this)) {
            pendingShareIntent = incoming
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            return
        }

        if (finishIfUnconfigured(rclone)) {
            return
        }
        if (!copyStarted) {
            startCopyFromIntent(incoming)
        }
        if (fragment == null) {
            startRemotesFragment()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SAVED_COPY_STARTED, copyStarted)
        synchronized(uploadList) {
            if (uploadList.isNotEmpty()) {
                outState.putStringArrayList(SAVED_UPLOAD_LIST, ArrayList(uploadList))
            }
        }
    }

    private fun finishIfUnconfigured(rclone: Rclone): Boolean {
        if (rclone.isConfigEncrypted() || !rclone.isConfigFileCreated() || rclone.getRemotes().isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.app_not_configured)
                .setMessage(R.string.open_app_to_configure)
                .setPositiveButton(R.string.ok) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
            return true
        }
        return false
    }

    private fun startCopyFromIntent(incoming: Intent?) {
        if (copyStarted || incoming == null) return
        copyStarted = true
        val action = incoming.action
        val type = incoming.type ?: return
        if (action == Intent.ACTION_SEND) {
            copyFile(incoming)
        } else if (action == Intent.ACTION_SEND_MULTIPLE) {
            copyFiles(incoming)
        }
    }

    override fun onResume() {
        super.onResume()
        if (VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            return
        }
        val toCopy = pendingShareIntent
        if (toCopy != null && !copyStarted) {
            pendingShareIntent = null
            val rclone = Rclone(this)
            if (finishIfUnconfigured(rclone)) {
                return
            }
            startCopyFromIntent(toCopy)
        }
        if (fragment == null && !isFinishing) {
            val rclone = Rclone(this)
            if (!finishIfUnconfigured(rclone)) {
                startRemotesFragment()
            }
        }
    }

    private fun startRemotesFragment() {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        val remotesFragment = ShareRemotesFragment.newInstance()
        fragment = remotesFragment
        val fm = supportFragmentManager
        repeat(fm.backStackEntryCount) { fm.popBackStack() }
        fm.beginTransaction().replace(R.id.flFragment, remotesFragment).commit()
    }

    override fun onRemoteClick(remote: RemoteItem) {
        val shareFragment = ShareFragment.newInstance(remote)
        fragment = shareFragment
        supportFragmentManager.beginTransaction()
            .replace(R.id.flFragment, shareFragment)
            .addToBackStack(null)
            .commit()
    }

    override fun onShareDestinationSelected(remote: RemoteItem, path: String) {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val loadingDialog = LoadingDialog()
            .setTitle(R.string.loading)
            .setNegativeButton(R.string.cancel)
            .setOnNegativeListener(object : LoadingDialog.OnNegative {
                override fun onNegative() {
                    cancelled.set(true)
                    uploadFuture?.cancel(true)
                }
            })
        loadingDialog.show(supportFragmentManager, "loading dialog")

        uploadFuture = executor.submit {
            val latch = dataReadyLatch
            try {
                latch.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@submit
            }
            if (cancelled.get() || !copySucceeded || Thread.currentThread().isInterrupted) {
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@submit
            }
            val filesSnapshot = synchronized(uploadList) { ArrayList(uploadList) }
            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                if (cancelled.get() || isFinishing || isDestroyed) return@post
                uploadQueued = true
                for (uploadFile in filesSnapshot) {
                    EphemeralTaskManager.queueUpload(this, remote, uploadFile, path)
                }
                finish()
            }
        }
    }

    private fun copyFile(incoming: Intent) {
        @Suppress("DEPRECATION")
        val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: run {
            finish()
            return
        }
        copySucceeded = false
        dataReadyLatch = CountDownLatch(1)
        copyUris(listOf(uri))
    }

    private fun copyFiles(incoming: Intent) {
        @Suppress("DEPRECATION")
        val uris = incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: run {
            finish()
            return
        }
        copySucceeded = false
        dataReadyLatch = CountDownLatch(1)
        copyUris(uris)
    }

    private fun copyUris(uris: List<Uri?>) {
        val latch = dataReadyLatch
        executor.execute {
            var success = true
            try {
                for (uri in uris) {
                    if (uri == null || uri.scheme == null || uri.path == null || !isAllowedShareUri(uri)) {
                        FLog.w(TAG, "Blocked unsafe or invalid shared uri")
                        success = false
                        continue
                    }

                    val fileName = try {
                        resolveName(uri)
                    } catch (e: SecurityException) {
                        success = false
                        continue
                    }

                    // Stage in a private non-FileProvider directory so external apps cannot be granted it.
                    val cacheDir = File(cacheDir, "share_staging").apply { mkdirs() }
                    val baseSafeName = sanitizeFileName(fileName)
                    var outFile = File(cacheDir, baseSafeName)
                    var suffix = 1
                    while (outFile.exists()) {
                        val dot = baseSafeName.lastIndexOf('.')
                        val uniqueName = if (dot > 0) {
                            "${baseSafeName.substring(0, dot)} (${suffix++})${baseSafeName.substring(dot)}"
                        } else {
                            "$baseSafeName (${suffix++})"
                        }
                        outFile = File(cacheDir, uniqueName)
                    }
                    try {
                        val canonicalDir = cacheDir.canonicalPath + File.separator
                        if (!outFile.canonicalPath.startsWith(canonicalDir)) {
                            FLog.w(TAG, "Blocked unsafe shared filename: %s", fileName)
                            success = false
                            continue
                        }
                    } catch (e: IOException) {
                        success = false
                        continue
                    }

                    try {
                        val input = contentResolver.openInputStream(uri)
                        if (input == null) {
                            success = false
                            continue
                        }
                        var copied = false
                        input.use { ins ->
                            FileOutputStream(outFile).use { out ->
                                val buf = ByteArray(64 * 1024)
                                var len: Int
                                while (ins.read(buf).also { len = it } > 0) {
                                    if (Thread.currentThread().isInterrupted) {
                                        throw IOException("Share copy cancelled")
                                    }
                                    out.write(buf, 0, len)
                                }
                                out.flush()
                                copied = true
                            }
                        }
                        if (copied) {
                            synchronized(uploadList) {
                                uploadList.add(outFile.absolutePath)
                            }
                        }
                    } catch (e: SecurityException) {
                        outFile.delete()
                        FLog.e(TAG, "Copy security error: ", e)
                        success = false
                    } catch (e: IOException) {
                        outFile.delete()
                        FLog.e(TAG, "Copy error: ", e)
                        success = false
                    }
                }
            } finally {
                copySucceeded = success
                if (!success) {
                    synchronized(uploadList) {
                        for (path in uploadList) {
                            File(path).delete()
                        }
                        uploadList.clear()
                    }
                }
                latch.countDown()
            }

            if (!success) {
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    Toasty.error(this, getString(R.string.error_retrieving_files), Toast.LENGTH_LONG, true).show()
                    finish()
                }
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        uploadFuture?.cancel(true)
        if (!isChangingConfigurations) {
            executor.shutdownNow()
            if (isFinishing && !uploadQueued) {
                val toDelete = synchronized(uploadList) { ArrayList(uploadList).also { uploadList.clear() } }
                for (path in toDelete) {
                    try {
                        File(path).delete()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        super.onDestroy()
    }

    private fun isAllowedShareUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(java.util.Locale.ROOT) ?: return false
        return when (scheme) {
            "content" -> {
                val authority = uri.authority?.lowercase(java.util.Locale.ROOT) ?: return false
                val ownFileProvider = "${ca.pkay.rcloneexplorer.BuildConfig.APPLICATION_ID}.fileprovider".lowercase(java.util.Locale.ROOT)
                val ownVcp = ca.pkay.rcloneexplorer.BuildConfig.VCP_AUTHORITY.lowercase(java.util.Locale.ROOT)
                authority != ownFileProvider && authority != ownVcp
            }
            "file" -> {
                // Reject file:// URIs on Android 7.0+ (senders use content://) and block app-private
                // directories on all API levels to prevent confused-deputy exfiltration of secrets.
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    return false
                }
                val rawPath = uri.path ?: return false
                val candidate = File(rawPath)
                val privateDirs = listOfNotNull(
                    filesDir,
                    cacheDir,
                    noBackupFilesDir,
                    File(applicationInfo.dataDir)
                )
                privateDirs.none { dir -> ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(candidate, dir) }
            }
            else -> false
        }
    }

    private fun sanitizeFileName(rawName: String): String {
        var cleaned = ca.pkay.rcloneexplorer.security.SecurityUtils.stripControlAndBidiChars(rawName)
            .replace('\u0000', '_')
        val slash = max(cleaned.lastIndexOf('/'), cleaned.lastIndexOf('\\'))
        if (slash >= 0) {
            cleaned = cleaned.substring(slash + 1)
        }
        cleaned = cleaned.trim()
        if (cleaned.length > 200) {
            cleaned = cleaned.substring(0, 200)
        }
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "unnamed" else cleaned
    }

    private fun resolveName(uri: Uri): String {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    cursor.getString(index)?.let { return it }
                }
            }
        }
        val segments = uri.pathSegments
        return if (segments.isNotEmpty()) segments.last() else "unnamed"
    }

    companion object {
        private const val TAG = "SharingActivity"
        private const val SAVED_COPY_STARTED = "saved_share_copy_started"
        private const val SAVED_UPLOAD_LIST = "saved_share_upload_list"
    }
}

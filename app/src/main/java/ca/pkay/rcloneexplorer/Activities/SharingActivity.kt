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
    private var shareSessionId: String = ""
    private var stagingState: ShareStagingState = ShareStagingState()
    private var pendingShareIntent: Intent? = null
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
            shareSessionId = savedInstanceState.getString(SAVED_SESSION_ID).orEmpty()
            val existing = stagingSessions[shareSessionId]
            if (existing != null) {
                stagingState = existing
            }
            fragment = supportFragmentManager.findFragmentById(R.id.flFragment)
        }
        if (shareSessionId.isEmpty()) {
            shareSessionId = java.util.UUID.randomUUID().toString()
        }
        stagingSessions[shareSessionId] = stagingState

        // Never copy shared files into unencrypted cache before the vault is unlocked.
        if (VaultManager.isLocked(this)) {
            pendingShareIntent = incoming
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            return
        }

        if (finishIfUnconfigured(rclone)) {
            return
        }
        if (!stagingState.copyStarted) {
            startCopyFromIntent(incoming)
        }
        if (fragment == null) {
            startRemotesFragment()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_SESSION_ID, shareSessionId)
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
        val state = stagingState
        if (state.copyStarted || incoming == null) return
        state.copyStarted = true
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
        if (toCopy != null && !stagingState.copyStarted) {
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

        val state = stagingState
        uploadFuture = executor.submit {
            try {
                state.dataReadyLatch.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@submit
            }
            if (cancelled.get() || !state.copySucceeded || Thread.currentThread().isInterrupted) {
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@submit
            }
            val filesSnapshot = synchronized(state.uploadList) { ArrayList(state.uploadList) }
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
        val uri = ca.pkay.rcloneexplorer.security.InternalIntentGuard.getParcelableExtraSafe(
            incoming,
            Intent.EXTRA_STREAM,
            Uri::class.java
        ) ?: run {
            finish()
            return
        }
        stagingState.copySucceeded = false
        copyUris(listOf(uri))
    }

    private fun copyFiles(incoming: Intent) {
        val uris: ArrayList<Uri>? = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
        } catch (_: RuntimeException) {
            null
        }
        if (uris == null) {
            finish()
            return
        }
        stagingState.copySucceeded = false
        copyUris(uris)
    }

    private fun copyUris(uris: List<Uri?>) {
        val state = stagingState
        val appCtx = applicationContext
        val stagingRoot = File(appCtx.cacheDir, "share_staging")
        val resolver = appCtx.contentResolver
        executor.execute {
            var success = true
            try {
                for (uri in uris) {
                    if (state.cancelled) {
                        success = false
                        break
                    }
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

                    // Stage each file in a unique subdirectory so concurrent/duplicate filenames never collide.
                    val itemDir = File(stagingRoot, java.util.UUID.randomUUID().toString()).apply { mkdirs() }
                    val safeName = sanitizeFileName(fileName)
                    val outFile = File(itemDir, safeName)
                    try {
                        val canonicalDir = itemDir.canonicalPath + File.separator
                        if (!outFile.canonicalPath.startsWith(canonicalDir)) {
                            FLog.w(TAG, "Blocked unsafe shared filename")
                            itemDir.deleteRecursively()
                            success = false
                            continue
                        }
                    } catch (e: IOException) {
                        itemDir.deleteRecursively()
                        success = false
                        continue
                    }

                    try {
                        val input = resolver.openInputStream(uri)
                        if (input == null) {
                            itemDir.deleteRecursively()
                            success = false
                            continue
                        }
                        var copied = false
                        input.use { ins ->
                            FileOutputStream(outFile).use { out ->
                                val buf = ByteArray(64 * 1024)
                                var len: Int
                                while (ins.read(buf).also { len = it } > 0) {
                                    if (state.cancelled || Thread.currentThread().isInterrupted) {
                                        throw IOException("Share copy cancelled")
                                    }
                                    out.write(buf, 0, len)
                                }
                                out.flush()
                                copied = true
                            }
                        }
                        if (copied) {
                            synchronized(state.uploadList) {
                                state.uploadList.add(outFile.absolutePath)
                            }
                        }
                    } catch (e: SecurityException) {
                        itemDir.deleteRecursively()
                        FLog.e(TAG, "Copy security error: ", e)
                        success = false
                    } catch (e: IOException) {
                        itemDir.deleteRecursively()
                        FLog.e(TAG, "Copy error: ", e)
                        success = false
                    }
                }
            } finally {
                state.copySucceeded = success && !state.cancelled
                if (!state.copySucceeded) {
                    cleanupStateFiles(state)
                }
                state.dataReadyLatch.countDown()
            }

            if (!success && !state.cancelled) {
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
            stagingSessions.remove(shareSessionId)
            if (isFinishing && !uploadQueued) {
                stagingState.cancelled = true
                cleanupStateFiles(stagingState)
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
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return "unnamed"
        val maxUtf8Bytes = 200
        if (cleaned.toByteArray(Charsets.UTF_8).size <= maxUtf8Bytes) return cleaned
        val dot = cleaned.lastIndexOf('.')
        val ext = if (dot > 0 && cleaned.length - dot <= 16) cleaned.substring(dot) else ""
        val extBytes = ext.toByteArray(Charsets.UTF_8).size
        val stemBudget = (maxUtf8Bytes - extBytes).coerceAtLeast(1)
        val stem = cleaned.substring(0, cleaned.length - ext.length)
        val truncatedStem = StringBuilder()
        var usedBytes = 0
        var i = 0
        while (i < stem.length) {
            val cp = Character.codePointAt(stem, i)
            val chStr = String(Character.toChars(cp))
            val bLen = chStr.toByteArray(Charsets.UTF_8).size
            if (usedBytes + bLen > stemBudget) break
            truncatedStem.append(chStr)
            usedBytes += bLen
            i += Character.charCount(cp)
        }
        val result = truncatedStem.toString().trimEnd() + ext
        return if (result.isEmpty() || result == "." || result == "..") "unnamed" else result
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

    private class ShareStagingState {
        val uploadList = ArrayList<String>()
        val dataReadyLatch = CountDownLatch(1)
        @Volatile var copyStarted: Boolean = false
        @Volatile var copySucceeded: Boolean = false
        @Volatile var cancelled: Boolean = false
    }

    companion object {
        private const val TAG = "SharingActivity"
        private const val SAVED_SESSION_ID = "saved_share_session_id"
        private val stagingSessions = java.util.concurrent.ConcurrentHashMap<String, ShareStagingState>()

        private fun cleanupStateFiles(state: ShareStagingState) {
            val toDelete = synchronized(state.uploadList) { ArrayList(state.uploadList).also { state.uploadList.clear() } }
            for (path in toDelete) {
                try {
                    val f = File(path)
                    val parent = f.parentFile
                    if (parent != null && parent.parentFile?.name == "share_staging") {
                        parent.deleteRecursively()
                    } else {
                        f.delete()
                    }
                } catch (_: Exception) {
                }
            }
        }
    }
}

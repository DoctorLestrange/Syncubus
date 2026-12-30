package ca.pkay.rcloneexplorer.RemoteConfig

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import ca.pkay.rcloneexplorer.InteractiveRunner
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * Provides utility methods for authorization and renewal of OAuth remotes.
 */
object OauthHelper {
    private const val TAG = "OAuthHelper"
    private const val REGEX = "go to the following link:\\s*(https?://[^\\s]+)"
    private const val FALLBACK_LOOPBACK_REGEX = "(https?://127\\.0\\.0\\.1:\\d+/auth[^\\s]*)"
    private val authUrlPattern: Pattern = Pattern.compile(REGEX, Pattern.CASE_INSENSITIVE)
    private val loopbackUrlPattern: Pattern = Pattern.compile(FALLBACK_LOOPBACK_REGEX, Pattern.CASE_INSENSITIVE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val oauthProcessToken = OauthProcessToken()

    interface ReconnectCallback {
        fun onAuthUrl(url: String)
        fun onComplete(success: Boolean, errorMessage: String?)
    }

    internal class OauthProcessToken {
        @Volatile
        private var threadAuthThread: WeakReference<UrlAuthThread>? = null

        @Volatile
        private var runner: WeakReference<InteractiveRunner>? = null

        @Volatile
        private var activeProcess: WeakReference<Process>? = null

        @Synchronized
        fun acquire(controlThread: UrlAuthThread): Boolean {
            val oldAttemptStopped = forceRelease()
            threadAuthThread = WeakReference(controlThread)
            return oldAttemptStopped
        }

        @Synchronized
        fun acquire(runner: InteractiveRunner): Boolean {
            val oldAttemptStopped = forceRelease()
            this.runner = WeakReference(runner)
            return oldAttemptStopped
        }

        @Synchronized
        fun acquire(process: Process): Boolean {
            val oldAttemptStopped = forceRelease()
            activeProcess = WeakReference(process)
            return oldAttemptStopped
        }

        @Volatile
        private var cancelGeneration: Long = 0L

        @Synchronized
        fun currentCancelGeneration(): Long = cancelGeneration

        @Synchronized
        fun acquireIfNotCancelled(expectedGen: Long, controlThread: UrlAuthThread): Boolean {
            if (cancelGeneration != expectedGen) return false
            forceReleaseLocked()
            threadAuthThread = WeakReference(controlThread)
            return true
        }

        @Synchronized
        fun acquireIfNotCancelled(expectedGen: Long, process: Process): Boolean {
            if (cancelGeneration != expectedGen) return false
            forceReleaseLocked()
            activeProcess = WeakReference(process)
            return true
        }

        @Synchronized
        fun forceRelease(): Boolean {
            cancelGeneration++
            return forceReleaseLocked()
        }

        private fun forceReleaseLocked(): Boolean {
            val oldThread = threadAuthThread?.get()
            val oldRunner = runner?.get()
            val oldProcess = activeProcess?.get()
            var killed = false

            if (oldThread != null && !oldThread.isStopped) {
                FLog.d(TAG, "Removing old auth attempt")
                oldThread.forceStop()
                killed = true
            }
            threadAuthThread = null

            if (oldRunner != null) {
                FLog.d(TAG, "Removing old re-auth attempt")
                oldRunner.forceStop()
                killed = true
            }
            runner = null

            if (oldProcess != null) {
                FLog.d(TAG, "Stopping old reconnect process")
                try {
                    oldProcess.destroy()
                } catch (_: Exception) {
                }
                killed = true
            }
            activeProcess = null

            return killed
        }
    }

    @JvmStatic
    fun registerRunner(runner: InteractiveRunner) {
        oauthProcessToken.acquire(runner)
    }

    private val activeExternalFlows = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val localFlowSeq = java.util.concurrent.atomic.AtomicInteger(0)

    private fun enterExternalFlow(): Int {
        val id = localFlowSeq.incrementAndGet()
        activeExternalFlows[id] = VaultManager.beginExternalFlow()
        return id
    }

    private fun leaveExternalFlow(flowId: Int) {
        activeExternalFlows.remove(flowId)?.let { VaultManager.endExternalFlow(it) }
    }

    @JvmStatic
    fun cancelPending() {
        oauthProcessToken.forceRelease()
        val it = activeExternalFlows.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            it.remove()
            VaultManager.endExternalFlow(entry.value)
        }
    }

    @JvmStatic
    fun extractAuthUrl(line: String): String? {
        val trimmed = line.trim()
        val m1 = authUrlPattern.matcher(trimmed)
        if (m1.find()) {
            val candidate = m1.group(1) ?: return null
            if (isSafeAuthUrl(candidate)) {
                return candidate
            }
        }
        val m2 = loopbackUrlPattern.matcher(trimmed)
        if (m2.find()) {
            val candidate = m2.group(1) ?: return null
            if (isSafeAuthUrl(candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun isSafeAuthUrl(rawUrl: String): Boolean {
        val uri = try {
            Uri.parse(rawUrl.trim())
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return if (host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1") {
            (scheme == "http" || scheme == "https") &&
                (uri.path?.startsWith("/auth") == true) &&
                !uri.getQueryParameter("state").isNullOrBlank()
        } else {
            // Non-loopback auth links must strictly use HTTPS.
            scheme == "https"
        }
    }

    @JvmStatic
    fun createOptionsWithOauth(options: ArrayList<String>, rclone: Rclone, context: Context): Boolean {
        oauthProcessToken.forceRelease()
        val myGen = oauthProcessToken.currentCancelGeneration()
        val flowId = enterExternalFlow()

        return try {
            val process = rclone.configCreate(options) ?: return false
            val currentAuth = UrlAuthThread(process, context)
            if (!oauthProcessToken.acquireIfNotCancelled(myGen, currentAuth)) {
                process.destroy()
                return false
            }
            currentAuth.start()
            try {
                process.waitFor()
            } catch (e: InterruptedException) {
                FLog.d(TAG, "Auth stopped by process interrupt")
                currentAuth.forceStop()
                return false
            } finally {
                try { process.outputStream.close() } catch (_: IOException) {}
                try { currentAuth.join(500L) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            }
            val ok = process.exitValue() == 0
            if (ok) {
                VaultManager.runIfUnlocked(context) {
                    Rclone.invalidateConfigCache()
                    VaultManager.syncRcloneConfToVault(context)
                    true
                }
            }
            ok
        } finally {
            leaveExternalFlow(flowId)
        }
    }

    /**
     * Renews authorization for [remoteItem] using `rclone config reconnect <remote>:`.
     * Reads stdout and stderr concurrently with zero circular-buffer truncation.
     */
    @JvmStatic
    fun reconnectWithOauth(
        rclone: Rclone,
        remoteItem: RemoteItem,
        context: Context,
        useBrowser: Boolean,
        manualToken: String? = null,
        callback: ReconnectCallback
    ) {
        val appCtx = context.applicationContext
        oauthProcessToken.forceRelease()
        val myGen = oauthProcessToken.currentCancelGeneration()
        val flowId = enterExternalFlow()

        val process = try {
            rclone.reconnectRemoteOauth(remoteItem, useBrowser, manualToken)
        } catch (e: Exception) {
            FLog.e(TAG, "reconnectWithOauth: failed to spawn rclone", e)
            null
        }
        if (process == null) {
            leaveExternalFlow(flowId)
            callback.onComplete(false, "Could not start rclone reconnect")
            return
        }

        if (!oauthProcessToken.acquireIfNotCancelled(myGen, process)) {
            process.destroy()
            leaveExternalFlow(flowId)
            callback.onComplete(false, "Authorization cancelled")
            return
        }
        val stdinLock = Any()
        val stdin = PrintWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8), true)
        val urlLaunched = AtomicBoolean(false)
        val answeredRefresh = AtomicBoolean(false)
        val answeredAutoConfig = AtomicBoolean(false)
        val answeredToken = AtomicBoolean(false)
        val answeredTeamDrive = AtomicBoolean(false)
        val answeredKeep = AtomicBoolean(false)
        val answeredOneDriveType = AtomicBoolean(false)
        val answeredOneDriveDrive = AtomicBoolean(false)
        val promptLock = Any()
        val errorLock = Any()
        val lastErrorLine = StringBuilder()

        fun sendLine(value: String, logLabel: String, promptBuffer: StringBuilder) {
            synchronized(stdinLock) {
                try {
                    FLog.d(TAG, "reconnect[%s] -> %s", remoteItem.name, logLabel)
                    promptBuffer.setLength(0)
                    stdin.print(value)
                    stdin.print('\n')
                    stdin.flush()
                } catch (e: Exception) {
                    FLog.w(TAG, "reconnect: failed writing response for %s", logLabel, e)
                }
            }
        }

        fun handlePrompt(promptBuffer: StringBuilder, lineText: String) {
            synchronized(promptLock) {
                val rawBuf = promptBuffer.toString()
                val lower = (if (rawBuf.length > 2048) rawBuf.substring(rawBuf.length - 2048) else rawBuf).lowercase()
                val lowerLine = lineText.lowercase().trim()
                // On non-TTY pipes, rclone v1.76.1 suppresses "y/n>" and prints "n) No" or "n) No (default)".
                val atConfirmPrompt = lowerLine == "n) no" ||
                    lowerLine == "n) no (default)" ||
                    lowerLine.endsWith("y/n>") ||
                    lower.contains("y/n>")
                when {
                    atConfirmPrompt &&
                        (lower.contains("shared client_id") || lower.contains("shared client id")) -> {
                        sendLine("y", "shared_client_id=y", promptBuffer)
                    }

                    atConfirmPrompt &&
                        (lower.contains("token already configured") ||
                            lower.contains("already have a token") ||
                            lower.contains("replace it?") ||
                            lower.contains("refresh?")) &&
                        answeredRefresh.compareAndSet(false, true) -> {
                        sendLine("y", "refresh_token=y", promptBuffer)
                    }

                    atConfirmPrompt &&
                        (lower.contains("use web browser") || lower.contains("use auto config")) &&
                        answeredAutoConfig.compareAndSet(false, true) -> {
                        val answer = if (useBrowser) "y" else "n"
                        sendLine(answer, "auto_config=$answer", promptBuffer)
                    }

                    !useBrowser &&
                        (lowerLine.contains("config_token>") ||
                            lowerLine.contains("config_verification_code>") ||
                            lowerLine.contains("then paste the result") ||
                            lowerLine.contains("paste the code here")) &&
                        answeredToken.compareAndSet(false, true) -> {
                        val token = manualToken?.trim().orEmpty()
                        if (token.isNotEmpty()) {
                            sendLine(token, "config_token=<redacted>", promptBuffer)
                        } else {
                            sendLine("", "config_token=<empty>", promptBuffer)
                        }
                    }

                    (lowerLine.contains("onedrive personal or business") || lower.contains("onedrive personal or business")) &&
                        (lowerLine.startsWith("your choice") || lowerLine.startsWith("config_type>") || lowerLine.startsWith("config_driveid>") || lowerLine.startsWith("5)") || lowerLine.startsWith("6)")) &&
                        answeredOneDriveType.compareAndSet(false, true) -> {
                        sendLine("onedrive", "onedrive_type=onedrive", promptBuffer)
                    }

                    (lower.contains("chose drive to use") ||
                        lower.contains("choose drive to use") ||
                        lower.contains("select drive you want to use") ||
                        lowerLine.startsWith("config_driveid>")) &&
                        answeredOneDriveDrive.compareAndSet(false, true) -> {
                        // rclone fs/config/ui.go Choose() is 1-indexed.
                        sendLine("1", "onedrive_drive=1", promptBuffer)
                    }

                    atConfirmPrompt &&
                        (lower.contains("shared drive") || lower.contains("team drive")) &&
                        answeredTeamDrive.compareAndSet(false, true) -> {
                        sendLine("n", "team_drive=n", promptBuffer)
                    }

                    atConfirmPrompt &&
                        (lower.contains("keep this") || lower.contains("found drive") || lower.contains("is that okay")) &&
                        answeredKeep.compareAndSet(false, true) -> {
                        sendLine("y", "keep=y", promptBuffer)
                    }
                }
            }
        }

        fun consumeStream(stream: InputStream, isStderr: Boolean) {
            val recent = StringBuilder()
            val lineBuf = StringBuilder()
            val charBuf = CharArray(256)
            try {
                InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
                    while (true) {
                        val read = reader.read(charBuf)
                        if (read == -1) break
                        for (i in 0 until read) {
                            val ch = charBuf[i]
                            synchronized(promptLock) {
                                recent.append(ch)
                                if (recent.length > 2048) {
                                    recent.delete(0, recent.length - 1024)
                                }
                            }
                            if (ch == '\n') {
                                val line = lineBuf.toString().trim()
                                lineBuf.setLength(0)
                                if (line.isNotEmpty()) {
                                    FLog.d(
                                        TAG,
                                        "rclone[%s]: %s",
                                        if (isStderr) "err" else "out",
                                        ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(line)
                                    )
                                    val isBenignBrowserMsg =
                                        line.contains("go to the following link", ignoreCase = true) ||
                                            line.contains("Failed to open browser automatically", ignoreCase = true) ||
                                            line.contains("NOTICE:", ignoreCase = true) ||
                                            line.contains("INFO  :", ignoreCase = true) ||
                                            line.contains("DEBUG :", ignoreCase = true)
                                    if (!isBenignBrowserMsg && (
                                            (isStderr && !line.contains("http://")) ||
                                                line.contains("ERROR", ignoreCase = true) ||
                                                line.contains("Failed", ignoreCase = true)
                                            )
                                    ) {
                                        synchronized(errorLock) {
                                            lastErrorLine.setLength(0)
                                            lastErrorLine.append(line)
                                        }
                                    }
                                    if (useBrowser) {
                                        extractAuthUrl(line)?.let { url ->
                                            if (urlLaunched.compareAndSet(false, true)) {
                                                callback.onAuthUrl(url)
                                                launchBrowser(context, url)
                                            }
                                        }
                                    }
                                    handlePrompt(recent, line)
                                }
                            } else if (ch != '\r') {
                                lineBuf.append(ch)
                                if (ch == '>') {
                                    handlePrompt(recent, lineBuf.toString())
                                }
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                FLog.d(TAG, "reconnect stream closed (%s): %s", if (isStderr) "err" else "out", e.message ?: "")
            }
        }

        val stdoutThread = Thread({ consumeStream(process.inputStream, isStderr = false) }, "rclone-reauth-out").apply {
            isDaemon = true
            start()
        }
        val stderrThread = Thread({ consumeStream(process.errorStream, isStderr = true) }, "rclone-reauth-err").apply {
            isDaemon = true
            start()
        }

        var success = false
        try {
            process.waitFor()
            stdoutThread.join(1000)
            stderrThread.join(1000)
            success = process.exitValue() == 0
            if (success) {
                VaultManager.runIfUnlocked(appCtx) {
                    Rclone.invalidateConfigCache()
                    VaultManager.syncRcloneConfToVault(appCtx)
                    true
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            FLog.d(TAG, "reconnectWithOauth interrupted")
            try {
                process.destroy()
            } catch (_: Exception) {
            }
            stdoutThread.join(500)
            stderrThread.join(500)
        } finally {
            try {
                stdin.close()
            } catch (_: Exception) {
            }
            leaveExternalFlow(flowId)
        }

        val errMsg = synchronized(errorLock) {
            if (!success && lastErrorLine.isNotEmpty()) lastErrorLine.toString() else null
        }
        callback.onComplete(success, errMsg)
    }

    /**
     * Monitor an rclone process for an authentication url and launch a browser
     * tab for the user while draining both stdout and stderr.
     */
    class UrlAuthThread(
        private val process: Process,
        private val context: Context
    ) : Thread("rclone-oauth-url") {
        @Volatile
        var isStopped: Boolean = false
            private set

        private val urlLaunched = AtomicBoolean(false)

        override fun run() {
            val stdoutDrainer = Thread({
                try {
                    BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { br ->
                        var line: String?
                        while (br.readLine().also { line = it } != null) {
                            val text = line ?: continue
                            extractAuthUrl(text)?.let { url ->
                                if (urlLaunched.compareAndSet(false, true)) {
                                    launchBrowser(context, url)
                                }
                            }
                        }
                    }
                } catch (_: IOException) {
                }
            }, "rclone-oauth-stdout").apply {
                isDaemon = true
                start()
            }

            try {
                BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { br ->
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        val text = line ?: continue
                        extractAuthUrl(text)?.let { url ->
                            if (urlLaunched.compareAndSet(false, true)) {
                                launchBrowser(context, url)
                            }
                            // Do NOT break here, or the stream will be closed and rclone gets SIGPIPE.
                        }
                    }
                }
            } catch (e: IOException) {
                if (isStopped) {
                    FLog.v(TAG, "Authentication attempt stopped")
                    return
                }
                isStopped = true
                FLog.e(TAG, "UrlAuthThread: could not read auth url", e)
                process.destroy()
            } finally {
                try {
                    stdoutDrainer.join(500)
                } catch (_: InterruptedException) {
                }
            }
        }

        fun forceStop() {
            isStopped = true
            try {
                process.destroy()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Opens [url] in a Custom Tab, falling back to a standard browser Intent, and
     * finally copying the link to the clipboard with a clear toast if no browser is available.
     */
    @JvmStatic
    internal fun launchBrowser(context: Context, url: String) {
        val trimmed = url.trim()
        if (!isSafeAuthUrl(trimmed)) {
            FLog.e(TAG, "launchBrowser: refusing unsafe or unsupported OAuth URL")
            return
        }
        val uri = Uri.parse(trimmed)

        mainHandler.post {
            val isActivity = context is Activity && !context.isFinishing && !context.isDestroyed
            val launchCtx = if (isActivity) context else context.applicationContext

            // 1. Try Custom Tabs first
            try {
                val customTabsIntent = CustomTabsIntent.Builder().build()
                if (!isActivity) {
                    customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                customTabsIntent.launchUrl(launchCtx, uri)
                return@post
            } catch (e: Exception) {
                FLog.w(TAG, "Custom Tabs unavailable, falling back to ACTION_VIEW: %s", e.message ?: "")
            }

            // 2. Fallback to standard ACTION_VIEW browser intent
            try {
                val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    if (!isActivity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                launchCtx.startActivity(browserIntent)
                return@post
            } catch (e: ActivityNotFoundException) {
                FLog.e(TAG, "No browser found for OAuth URL", e)
            } catch (e: SecurityException) {
                FLog.e(TAG, "SecurityException launching browser for OAuth URL", e)
            } catch (e: Exception) {
                FLog.e(TAG, "Failed launching browser for OAuth URL", e)
            }

            // 3. Final fallback: copy link to clipboard and inform user
            copyAuthUrlToClipboard(launchCtx, trimmed, R.string.remote_auth_no_browser_copied)
        }
    }

    @JvmStatic
    fun copyAuthUrlToClipboard(
        context: Context,
        url: String,
        toastResId: Int = R.string.remote_auth_link_copied
    ) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText("rclone auth URL", url)
        ca.pkay.rcloneexplorer.security.SecurityUtils.markClipSensitive(clip)
        clipboard?.setPrimaryClip(clip)
        Toasty.info(context.applicationContext, context.getString(toastResId), Toast.LENGTH_LONG, true).show()
    }

    private class OauthAction(private val context: Context) : InteractiveRunner.Action {
        override fun onTrigger(cliBuffer: String) {
            val url = extractAuthUrl(cliBuffer)
            if (url != null) {
                launchBrowser(context, url)
            } else {
                FLog.w(TAG, "onTrigger: could not extract auth URL from buffer (length=%d)", cliBuffer.length)
            }
        }

        override fun getInput(): String = ""
    }

    class InitOauthStep(context: Context) :
        InteractiveRunner.Step(TRIGGER, OauthAction(context)) {
        companion object {
            private const val TRIGGER = "Log in and authorize rclone for access"
        }
    }

    class OauthFinishStep :
        InteractiveRunner.Step(
            TRIGGER,
            ENDS_WITH,
            STDOUT,
            InteractiveRunner.StringAction("")
        ) {
        override fun getTimeout(): Long = 5 * 60 * 1000L

        companion object {
            private const val TRIGGER = "Got code\n"
        }
    }
}

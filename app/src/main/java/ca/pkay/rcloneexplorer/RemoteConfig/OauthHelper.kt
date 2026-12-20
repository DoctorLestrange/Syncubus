package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import ca.pkay.rcloneexplorer.InteractiveRunner
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.lang.ref.WeakReference
import java.util.regex.Pattern

/**
 * Provides utility methods for authorization of OAuth remotes
 */
object OauthHelper {
    private const val TAG = "OAuthHelper"
    private const val REGEX = "go to the following link: ([^\\s]+)"
    private val oauthProcessToken = OauthProcessToken()

    internal class OauthProcessToken {
        @Volatile
        private var threadAuthThread: WeakReference<UrlAuthThread>? = null

        @Volatile
        private var runner: WeakReference<InteractiveRunner>? = null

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
        fun forceRelease(): Boolean {
            val oldThread = threadAuthThread?.get()
            val oldRunner = runner?.get()
            var killed = false

            if (oldThread != null && !oldThread.isStopped) {
                FLog.d(TAG, "Removing old auth attempt")
                oldThread.forceStop()
                killed = true
            }

            if (oldRunner != null) {
                FLog.d(TAG, "Removing old re-auth attempt")
                oldRunner.forceStop()
                killed = true
            }

            return killed
        }
    }

    /**
     * Ensure that an OAuth attempt can be made.
     */
    @JvmStatic
    fun registerRunner(runner: InteractiveRunner) {
        oauthProcessToken.forceRelease()
        oauthProcessToken.acquire(runner)
    }

    @JvmStatic
    fun cancelPending() {
        oauthProcessToken.forceRelease()
        VaultManager.isExternalFlowActive = false
    }

    @JvmStatic
    fun createOptionsWithOauth(options: ArrayList<String>, rclone: Rclone, context: Context): Boolean {
        oauthProcessToken.forceRelease()
        VaultManager.isExternalFlowActive = true

        return try {
            val process = rclone.configCreate(options) ?: return false
            val currentAuth = UrlAuthThread(process, context)
            oauthProcessToken.acquire(currentAuth)
            currentAuth.start()
            try {
                process.waitFor()
            } catch (e: InterruptedException) {
                FLog.d(TAG, "Auth stopped by process interrupt")
                currentAuth.forceStop()
                return false
            }
            val ok = process.exitValue() == 0
            if (ok) {
                VaultManager.syncRcloneConfToVault(context)
            }
            ok
        } finally {
            VaultManager.isExternalFlowActive = false
        }
    }

    /**
     * Monitor an rclone process for an authentication url and launch a browser
     * tab for the user.
     */
    class UrlAuthThread(
        private val process: Process,
        private val context: Context
    ) : Thread() {
        @Volatile
        var isStopped: Boolean = false
            private set

        override fun run() {
            try {
                BufferedReader(InputStreamReader(process.errorStream)).use { br ->
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        val matcher = pattern.matcher(line ?: "")
                        if (matcher.find()) {
                            matcher.group(1)?.let { launchBrowser(context, it) }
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
                FLog.e(TAG, "doInBackground: could not read auth url", e)
                process.destroy()
            }
        }

        fun forceStop() {
            isStopped = true
            process.destroy()
        }

        companion object {
            private const val TAG = "UrlAuthThread"
            private val pattern: Pattern = Pattern.compile(REGEX, 0)
        }
    }

    @JvmStatic
    internal fun launchBrowser(context: Context, url: String) {
        val customTabsIntent = CustomTabsIntent.Builder().build()
        try {
            customTabsIntent.launchUrl(context, Uri.parse(url))
        } catch (e: SecurityException) {
            FLog.e(TAG, "Could not launch browser", e)
        } catch (e: ActivityNotFoundException) {
            FLog.e(TAG, "Could not launch browser", e)
        }
    }

    private class OauthAction(private val context: Context) : InteractiveRunner.Action {
        override fun onTrigger(cliBuffer: String) {
            val matcher = pattern.matcher(cliBuffer)
            if (matcher.find()) {
                matcher.group(1)?.let { launchBrowser(context, it) }
            } else {
                FLog.w(TAG, "onTrigger: could not extract auth URL from buffer: %s", cliBuffer)
            }
        }

        override fun getInput(): String = ""

        companion object {
            private val pattern: Pattern = Pattern.compile(REGEX, 0)
        }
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

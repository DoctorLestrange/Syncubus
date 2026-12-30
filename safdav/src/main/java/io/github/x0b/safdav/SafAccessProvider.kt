package io.github.x0b.safdav

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import androidx.preference.PreferenceManager
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom

/**
 * Saf Emulation Server
 */
object SafAccessProvider {
    private const val PREF_KEY_SAF_USER = "io.github.x0b.safdav.safDavUser"
    private const val PREF_KEY_SAF_PASS = "io.github.x0b.safdav.safDavPass"

    @Volatile
    private var davServer: SafDAVServer? = null
    @Volatile
    private var directServer: SafDirectServer? = null
    @Volatile
    private var user: String? = null
    @Volatile
    private var password: String? = null
    @Volatile
    private var activePort: Int = -1
    @Volatile
    var isLockedPredicate: (() -> Boolean)? = null

    @JvmStatic
    @Synchronized
    @Throws(IOException::class)
    fun getServer(context: Context): SafDAVServer {
        val appCtx = context.applicationContext
        var server = davServer
        if (server == null || !server.isAlive) {
            rotateEphemeralAuth(appCtx)
            val u = user ?: "dav"
            val p = password ?: throw IOException("Failed to initialize ephemeral SAF password")
            server = SafDAVServer(0, u, p, appCtx) {
                isLockedPredicate?.invoke() == true
            }
            server.setAsyncRunner(BoundedAsyncRunner())
            server.start(60_000, true)
            davServer = server
            activePort = server.listeningPort
        }
        return server
    }

    private class BoundedAsyncRunner : fi.iki.elonen.NanoHTTPD.AsyncRunner {
        private val executor = java.util.concurrent.ThreadPoolExecutor(
            8,
            16,
            30L,
            java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(32),
            { runnable ->
                Thread(runnable, "safdav-req").apply { isDaemon = true }
            },
            java.util.concurrent.ThreadPoolExecutor.AbortPolicy()
        ).apply { allowCoreThreadTimeOut(true) }
        private val running = java.util.Collections.synchronizedList(ArrayList<fi.iki.elonen.NanoHTTPD.ClientHandler>())

        override fun closeAll() {
            val snapshot = synchronized(running) { ArrayList(running) }
            for (handler in snapshot) {
                try { handler.close() } catch (_: Exception) {}
            }
            executor.shutdownNow()
        }

        override fun closed(clientHandler: fi.iki.elonen.NanoHTTPD.ClientHandler) {
            running.remove(clientHandler)
        }

        override fun exec(code: fi.iki.elonen.NanoHTTPD.ClientHandler) {
            running.add(code)
            try {
                executor.execute(code)
            } catch (_: Exception) {
                running.remove(code)
                try { code.close() } catch (_: Exception) {}
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun stopServer() {
        val server = davServer
        davServer = null
        activePort = -1
        user = null
        password = null
        try {
            server?.stop()
        } catch (_: Exception) {
        }
    }

    @JvmStatic
    @Synchronized
    fun isServerRunning(): Boolean = davServer?.isAlive == true && activePort > 0 && !password.isNullOrEmpty()

    @JvmStatic
    @Synchronized
    fun getActiveUrl(): String? {
        return if (isServerRunning()) "http://127.0.0.1:$activePort/" else null
    }

    data class ActiveCredentials(val url: String, val user: String, val password: String)

    @JvmStatic
    @Synchronized
    fun getActiveCredentials(): ActiveCredentials? {
        if (!isServerRunning()) return null
        val u = user ?: return null
        val p = password ?: return null
        return ActiveCredentials("http://127.0.0.1:$activePort/", u, p)
    }

    @JvmStatic
    @Synchronized
    fun getActivePort(): Int = if (isServerRunning()) activePort else -1

    @SuppressLint("ApplySharedPref")
    @JvmStatic
    fun clearLegacyPersistedAuth(context: Context) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        if (preferences.contains(PREF_KEY_SAF_PASS) || preferences.contains(PREF_KEY_SAF_USER)) {
            preferences.edit()
                .remove(PREF_KEY_SAF_PASS)
                .remove(PREF_KEY_SAF_USER)
                .commit()
        }
    }

    @Synchronized
    private fun rotateEphemeralAuth(context: Context) {
        clearLegacyPersistedAuth(context)
        val random = SecureRandom()
        val values = ByteArray(24)
        random.nextBytes(values)
        password = Base64.encodeToString(values, Base64.NO_WRAP or Base64.URL_SAFE)
        user = "dav"
    }

    private fun allocateLoopbackPort(): Int {
        ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("127.0.0.1", 0), 1)
            return socket.localPort
        }
    }

    @JvmStatic
    @Synchronized
    fun getDirectServer(context: Context): SafDirectServer {
        val appCtx = context.applicationContext
        var server = directServer
        if (server == null) {
            server = SafDirectServer(appCtx)
            directServer = server
        }
        return server
    }

    @JvmStatic
    @Synchronized
    fun getUser(context: Context): String? {
        if (user == null) {
            rotateEphemeralAuth(context.applicationContext)
        }
        return user
    }

    @JvmStatic
    @Synchronized
    fun getPassword(context: Context): String? {
        if (password == null) {
            rotateEphemeralAuth(context.applicationContext)
        }
        return password
    }
}

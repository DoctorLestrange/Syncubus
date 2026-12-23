package io.github.x0b.safdav

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import androidx.preference.PreferenceManager
import io.github.x0b.safdav.file.SafConstants
import java.io.IOException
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

    @JvmStatic
    @Synchronized
    @Throws(IOException::class)
    fun getServer(context: Context): SafDAVServer {
        val appCtx = context.applicationContext
        var server = davServer
        if (server == null || !server.isAlive) {
            initAuth(appCtx)
            server = SafDAVServer(SafConstants.SAF_REMOTE_PORT, user ?: "dav", password ?: "", appCtx)
            server.start(60_000, true)
            davServer = server
        }
        return server
    }

    @SuppressLint("ApplySharedPref")
    @Synchronized
    private fun initAuth(context: Context) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        if (preferences.contains(PREF_KEY_SAF_PASS) && preferences.contains(PREF_KEY_SAF_USER)) {
            password = preferences.getString(PREF_KEY_SAF_PASS, "")
            user = preferences.getString(PREF_KEY_SAF_USER, "dav")
        } else {
            val random = SecureRandom()
            val values = ByteArray(16)
            random.nextBytes(values)
            val generatedPassword = Base64.encodeToString(values, Base64.NO_WRAP)
            password = generatedPassword
            user = "dav"
            preferences.edit()
                .putString(PREF_KEY_SAF_PASS, generatedPassword)
                .putString(PREF_KEY_SAF_USER, "dav")
                .commit()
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
        initAuth(context)
        return user
    }

    @JvmStatic
    @Synchronized
    fun getPassword(context: Context): String? {
        initAuth(context)
        return password
    }
}

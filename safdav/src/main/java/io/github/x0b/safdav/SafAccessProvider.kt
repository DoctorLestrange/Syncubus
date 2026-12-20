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

    private var davServer: SafDAVServer? = null
    private var directServer: SafDirectServer? = null
    private var user: String? = null
    private var password: String? = null

    @JvmStatic
    @Synchronized
    @Throws(IOException::class)
    fun getServer(context: Context): SafDAVServer {
        var server = davServer
        if (server == null) {
            initAuth(context)
            server = SafDAVServer(SafConstants.SAF_REMOTE_PORT, user ?: "dav", password ?: "", context)
            server.start()
            davServer = server
        }
        return server
    }

    @SuppressLint("ApplySharedPref")
    private fun initAuth(context: Context) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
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
    fun getDirectServer(context: Context): SafDirectServer {
        var server = directServer
        if (server == null) {
            server = SafDirectServer(context)
            directServer = server
        }
        return server
    }

    @JvmStatic
    fun getUser(context: Context): String? {
        initAuth(context)
        return user
    }

    @JvmStatic
    fun getPassword(context: Context): String? {
        initAuth(context)
        return password
    }
}

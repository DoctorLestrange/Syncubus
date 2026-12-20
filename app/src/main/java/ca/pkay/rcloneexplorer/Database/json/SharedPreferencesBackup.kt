package ca.pkay.rcloneexplorer.Database.json

import android.content.Context
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.ActivityHelper.DARK
import ca.pkay.rcloneexplorer.util.ActivityHelper.FOLLOW_SYSTEM
import ca.pkay.rcloneexplorer.util.ActivityHelper.LIGHT
import org.json.JSONException
import org.json.JSONObject

object SharedPreferencesBackup {
    @JvmStatic
    @Throws(JSONException::class)
    fun export(context: Context): String {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val showThumbnails = sharedPreferences.getBoolean(context.getString(R.string.pref_key_show_thumbnails), false)
        val isWifiOnly = sharedPreferences.getBoolean(context.getString(R.string.pref_key_wifi_only_transfers), false)
        val allowWhileIdle = sharedPreferences.getBoolean(
            context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
            false
        )
        val useProxy = sharedPreferences.getBoolean(context.getString(R.string.pref_key_use_proxy), false)
        val proxyProtocol = sharedPreferences.getString(context.getString(R.string.pref_key_proxy_protocol), "http")
        val proxyHost = sharedPreferences.getString(context.getString(R.string.pref_key_proxy_host), "localhost")
        val proxyPort = sharedPreferences.getInt(context.getString(R.string.pref_key_proxy_port), 8080)

        val safEnabled = sharedPreferences.getBoolean(context.getString(R.string.pref_key_enable_saf), false)
        val refreshLaEnabled = sharedPreferences.getBoolean(
            context.getString(R.string.pref_key_refresh_local_aliases),
            true
        )
        val vcpEnabled = sharedPreferences.getBoolean(context.getString(R.string.pref_key_enable_vcp), false)
        val vcpDeclareLocal = sharedPreferences.getBoolean(context.getString(R.string.pref_key_vcp_declare_local), true)
        val vcpGrantAll = sharedPreferences.getBoolean(context.getString(R.string.pref_key_vcp_grant_all), false)

        val oldTheme = try {
            sharedPreferences.getInt(context.getString(R.string.pref_key_theme_old), FOLLOW_SYSTEM)
        } catch (ignored: ClassCastException) {
            FOLLOW_SYSTEM
        }
        val newTheme = sharedPreferences.getString(
            context.getString(R.string.pref_key_theme),
            oldTheme.toString()
        )
        val isWrapFilenames = sharedPreferences.getBoolean(context.getString(R.string.pref_key_wrap_filenames), true)
        val appUpdates = sharedPreferences.getBoolean(context.getString(R.string.pref_key_app_updates), false)
        val useLogs = sharedPreferences.getBoolean(context.getString(R.string.pref_key_logs), false)

        return JSONObject().apply {
            put("showThumbnails", showThumbnails)
            put("isWifiOnly", isWifiOnly)
            put("allowWhileIdle", allowWhileIdle)
            put("useProxy", useProxy)
            put("proxyProtocol", proxyProtocol)
            put("proxyHost", proxyHost)
            put("proxyPort", proxyPort)
            put("safEnabled", safEnabled)
            put("refreshLaEnabled", refreshLaEnabled)
            put("vcpEnabled", vcpEnabled)
            put("vcpDeclareLocal", vcpDeclareLocal)
            put("vcpGrantAll", vcpGrantAll)
            put("isDarkTheme", newTheme)
            put("isWrapFilenames", isWrapFilenames)
            put("appUpdates", appUpdates)
            put("useLogs", useLogs)
        }.toString()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(json: String, context: Context) {
        val jsonObject = JSONObject(json)
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = sharedPreferences.edit()

        if (jsonObject.has("showThumbnails")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_show_thumbnails),
                jsonObject.optBoolean("showThumbnails", false)
            )
        }
        if (jsonObject.has("isWifiOnly")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_wifi_only_transfers),
                jsonObject.optBoolean("isWifiOnly", false)
            )
        }
        if (jsonObject.has("useProxy")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_use_proxy),
                jsonObject.optBoolean("useProxy", false)
            )
        }
        if (jsonObject.has("allowWhileIdle")) {
            editor.putBoolean(
                context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
                jsonObject.optBoolean("allowWhileIdle", false)
            )
        }
        if (jsonObject.has("proxyProtocol")) {
            editor.putString(
                context.getString(R.string.pref_key_proxy_protocol),
                jsonObject.optString("proxyProtocol", "http")
            )
        }
        if (jsonObject.has("proxyHost")) {
            editor.putString(
                context.getString(R.string.pref_key_proxy_host),
                jsonObject.optString("proxyHost", "localhost")
            )
        }
        if (jsonObject.has("proxyPort")) {
            editor.putInt(
                context.getString(R.string.pref_key_proxy_port),
                jsonObject.optInt("proxyPort", 8080)
            )
        }

        if (jsonObject.has("safEnabled")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_enable_saf),
                jsonObject.optBoolean("safEnabled", false)
            )
        }
        if (jsonObject.has("refreshLaEnabled")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_refresh_local_aliases),
                jsonObject.optBoolean("refreshLaEnabled", true)
            )
        }
        if (jsonObject.has("vcpEnabled")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_enable_vcp),
                jsonObject.optBoolean("vcpEnabled", false)
            )
        }
        if (jsonObject.has("vcpDeclareLocal")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_vcp_declare_local),
                jsonObject.optBoolean("vcpDeclareLocal", true)
            )
        }
        if (jsonObject.has("vcpGrantAll")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_vcp_grant_all),
                jsonObject.optBoolean("vcpGrantAll", false)
            )
        }

        if (jsonObject.has("isDarkTheme")) {
            val valueForTheme = when (val darkTheme = jsonObject.opt("isDarkTheme")) {
                is String -> darkTheme.toIntOrNull() ?: FOLLOW_SYSTEM
                is Boolean -> if (darkTheme) DARK else LIGHT
                is Number -> darkTheme.toInt()
                else -> FOLLOW_SYSTEM
            }
            editor.putString(context.getString(R.string.pref_key_theme), valueForTheme.toString())
        }

        if (jsonObject.has("isWrapFilenames")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_wrap_filenames),
                jsonObject.optBoolean("isWrapFilenames", true)
            )
        }
        if (jsonObject.has("appUpdates")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_app_updates),
                jsonObject.optBoolean("appUpdates", false)
            )
        }
        if (jsonObject.has("useLogs")) {
            editor.putBoolean(
                context.getString(R.string.pref_key_logs),
                jsonObject.optBoolean("useLogs", false)
            )
        }

        editor.apply()
    }
}

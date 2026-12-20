package ca.pkay.rcloneexplorer.Database.json;

import static ca.pkay.rcloneexplorer.util.ActivityHelper.DARK;
import static ca.pkay.rcloneexplorer.util.ActivityHelper.FOLLOW_SYSTEM;
import static ca.pkay.rcloneexplorer.util.ActivityHelper.LIGHT;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import org.json.JSONException;
import org.json.JSONObject;

import ca.pkay.rcloneexplorer.R;

public class SharedPreferencesBackup {

    public static String export(Context context) throws JSONException {

        //General Settings
        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
        boolean showThumbnails = sharedPreferences.getBoolean(context.getString(R.string.pref_key_show_thumbnails), false);
        boolean isWifiOnly = sharedPreferences.getBoolean(context.getString(R.string.pref_key_wifi_only_transfers), false);
        boolean allowWhileIdle = sharedPreferences.getBoolean(context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle), false);
        boolean useProxy = sharedPreferences.getBoolean(context.getString(R.string.pref_key_use_proxy), false);
        String proxyProtocol = sharedPreferences.getString(context.getString(R.string.pref_key_proxy_protocol), "http");
        String proxyHost = sharedPreferences.getString(context.getString(R.string.pref_key_proxy_host), "localhost");
        int proxyPort = sharedPreferences.getInt(context.getString(R.string.pref_key_proxy_port), 8080);

        // File Access
        boolean safEnabled = sharedPreferences.getBoolean(context.getString(R.string.pref_key_enable_saf), false);
        boolean refreshLaEnabled = sharedPreferences.getBoolean(context.getString(R.string.pref_key_refresh_local_aliases), true);
        boolean vcpEnabled = sharedPreferences.getBoolean(context.getString(R.string.pref_key_enable_vcp), false);
        boolean vcpDeclareLocal = sharedPreferences.getBoolean(context.getString(R.string.pref_key_vcp_declare_local), true);
        boolean vcpGrantAll = sharedPreferences.getBoolean(context.getString(R.string.pref_key_vcp_grant_all), false);

        // Look and Feel
        int oldTheme = FOLLOW_SYSTEM;
        try {
            oldTheme = sharedPreferences.getInt(context.getString(R.string.pref_key_theme_old), FOLLOW_SYSTEM);
        } catch (ClassCastException ignored) {
            oldTheme = FOLLOW_SYSTEM;
        }
        String newTheme = sharedPreferences.getString(context.getString(R.string.pref_key_theme), String.valueOf(oldTheme));
        boolean isWrapFilenames = sharedPreferences.getBoolean(context.getString(R.string.pref_key_wrap_filenames), true);

        // Notifications
        boolean appUpdates = sharedPreferences.getBoolean(context.getString(R.string.pref_key_app_updates), false);

        // Logging
        boolean useLogs = sharedPreferences.getBoolean(context.getString(R.string.pref_key_logs), false);


        JSONObject main = new JSONObject();

        main.put("showThumbnails", showThumbnails);
        main.put("isWifiOnly", isWifiOnly);
        main.put("allowWhileIdle", allowWhileIdle);
        main.put("useProxy", useProxy);
        main.put("proxyProtocol", proxyProtocol);
        main.put("proxyHost", proxyHost);
        main.put("proxyPort", proxyPort);
        main.put("safEnabled", safEnabled);
        main.put("refreshLaEnabled", refreshLaEnabled);
        main.put("vcpEnabled", vcpEnabled);
        main.put("vcpDeclareLocal", vcpDeclareLocal);
        main.put("vcpGrantAll", vcpGrantAll);
        main.put("isDarkTheme", newTheme);
        main.put("isWrapFilenames", isWrapFilenames);
        main.put("appUpdates", appUpdates);
        main.put("useLogs", useLogs);

        return main.toString();
    }

    public static void importJson(String json, Context context) throws JSONException {
        JSONObject jsonObject = new JSONObject(json);

        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor editor = sharedPreferences.edit();

        //General Settings
        if (jsonObject.has("showThumbnails")) {
            editor.putBoolean(context.getString(R.string.pref_key_show_thumbnails), jsonObject.optBoolean("showThumbnails", false));
        }
        if (jsonObject.has("isWifiOnly")) {
            editor.putBoolean(context.getString(R.string.pref_key_wifi_only_transfers), jsonObject.optBoolean("isWifiOnly", false));
        }
        if (jsonObject.has("useProxy")) {
            editor.putBoolean(context.getString(R.string.pref_key_use_proxy), jsonObject.optBoolean("useProxy", false));
        }
        if (jsonObject.has("allowWhileIdle")) {
            editor.putBoolean(context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle), jsonObject.optBoolean("allowWhileIdle", false));
        }
        if (jsonObject.has("proxyProtocol")) {
            editor.putString(context.getString(R.string.pref_key_proxy_protocol), jsonObject.optString("proxyProtocol", "http"));
        }
        if (jsonObject.has("proxyHost")) {
            editor.putString(context.getString(R.string.pref_key_proxy_host), jsonObject.optString("proxyHost", "localhost"));
        }
        if (jsonObject.has("proxyPort")) {
            editor.putInt(context.getString(R.string.pref_key_proxy_port), jsonObject.optInt("proxyPort", 8080));
        }

        // File Access
        if (jsonObject.has("safEnabled")) {
            editor.putBoolean(context.getString(R.string.pref_key_enable_saf), jsonObject.optBoolean("safEnabled", false));
        }
        if (jsonObject.has("refreshLaEnabled")) {
            editor.putBoolean(context.getString(R.string.pref_key_refresh_local_aliases), jsonObject.optBoolean("refreshLaEnabled", true));
        }
        if (jsonObject.has("vcpEnabled")) {
            editor.putBoolean(context.getString(R.string.pref_key_enable_vcp), jsonObject.optBoolean("vcpEnabled", false));
        }
        if (jsonObject.has("vcpDeclareLocal")) {
            editor.putBoolean(context.getString(R.string.pref_key_vcp_declare_local), jsonObject.optBoolean("vcpDeclareLocal", true));
        }
        if (jsonObject.has("vcpGrantAll")) {
            editor.putBoolean(context.getString(R.string.pref_key_vcp_grant_all), jsonObject.optBoolean("vcpGrantAll", false));
        }

        // Look and Feel
        // The type changed across versions; handle String, Boolean, or Number safely
        if (jsonObject.has("isDarkTheme")) {
            Object darkTheme = jsonObject.opt("isDarkTheme");
            int valueForTheme = FOLLOW_SYSTEM;
            if (darkTheme instanceof String) {
                try {
                    valueForTheme = Integer.parseInt((String) darkTheme);
                } catch (NumberFormatException ignored) {
                    valueForTheme = FOLLOW_SYSTEM;
                }
            } else if (darkTheme instanceof Boolean) {
                valueForTheme = ((Boolean) darkTheme) ? DARK : LIGHT;
            } else if (darkTheme instanceof Number) {
                valueForTheme = ((Number) darkTheme).intValue();
            }
            editor.putString(context.getString(R.string.pref_key_theme), String.valueOf(valueForTheme));
        }

        if (jsonObject.has("isWrapFilenames")) {
            editor.putBoolean(context.getString(R.string.pref_key_wrap_filenames), jsonObject.optBoolean("isWrapFilenames", true));
        }

        // Notifications
        if (jsonObject.has("appUpdates")) {
            editor.putBoolean(context.getString(R.string.pref_key_app_updates), jsonObject.optBoolean("appUpdates", false));
        }

        // Logging
        if (jsonObject.has("useLogs")) {
            editor.putBoolean(context.getString(R.string.pref_key_logs), jsonObject.optBoolean("useLogs", false));
        }

        editor.apply();
    }

}

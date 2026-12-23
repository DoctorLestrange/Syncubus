package ca.pkay.rcloneexplorer.util

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import com.google.android.material.color.DynamicColors
import es.dmoral.toasty.Toasty

object ActivityHelper {
    private const val TAG = "ActivityHelper"

    const val FOLLOW_SYSTEM = 0
    const val DARK = 1
    const val LIGHT = 2
    const val PREF_DYNAMIC_COLORS = "pref_dynamic_colors"

    @JvmStatic
    @SuppressLint("CheckResult")
    fun tryStartActivity(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            showErrorToast(context, intent)
        }
    }

    @JvmStatic
    @SuppressLint("CheckResult")
    @Suppress("DEPRECATION")
    fun tryStartActivityForResult(fragment: Fragment, intent: Intent, requestCode: Int): Boolean {
        return try {
            if (!fragment.isAdded) {
                FLog.w(TAG, "tryStartActivityForResult: fragment is not attached, can't start")
                return false
            }
            fragment.startActivityForResult(intent, requestCode)
            true
        } catch (e: ActivityNotFoundException) {
            fragment.context?.let { showErrorToast(it, intent) }
            false
        }
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun tryStartActivityForResult(activity: Activity, intent: Intent, requestCode: Int): Boolean {
        return try {
            activity.startActivityForResult(intent, requestCode)
            true
        } catch (e: ActivityNotFoundException) {
            showErrorToast(activity, intent)
            false
        }
    }

    private fun requiresDocumentsUI(intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        return when (action) {
            Intent.ACTION_GET_CONTENT,
            Intent.ACTION_CREATE_DOCUMENT,
            Intent.ACTION_OPEN_DOCUMENT,
            Intent.ACTION_OPEN_DOCUMENT_TREE -> true
            else -> false
        }
    }

    private fun showErrorToast(context: Context, intent: Intent) {
        val main = Looper.getMainLooper()
        val errorMessage = if (requiresDocumentsUI(intent)) {
            context.getString(R.string.documentsui_missing)
        } else {
            context.getString(R.string.no_app_found_for_this_link)
        }
        if (main == Looper.myLooper()) {
            Toasty.error(context, errorMessage, Toast.LENGTH_LONG, true).show()
        } else {
            Handler(main).post {
                Toasty.error(context.applicationContext, errorMessage, Toast.LENGTH_LONG, true).show()
            }
        }
    }

    @JvmStatic
    fun tryStartService(context: Context, intent: Intent) {
        try {
            context.startService(intent)
        } catch (e: IllegalStateException) {
            FLog.e(TAG, "Host context state is invalid, not starting service", e)
        }
    }

    @JvmStatic
    fun applyTheme(activity: Activity) {
        applyDarkMode(activity)
        if (PreferenceManager.getDefaultSharedPreferences(activity).getBoolean(PREF_DYNAMIC_COLORS, false)) {
            DynamicColors.applyToActivityIfAvailable(activity)
        }
    }

    @JvmStatic
    fun isDarkTheme(context: Context): Boolean {
        val mode = PreferenceManager.getDefaultSharedPreferences(context)
            .getString(context.getString(R.string.pref_key_theme), FOLLOW_SYSTEM.toString())
        return when (mode) {
            LIGHT.toString() -> false
            DARK.toString() -> true
            else -> {
                val config = context.applicationContext.resources.configuration
                when (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) {
                    Configuration.UI_MODE_NIGHT_YES -> true
                    else -> false
                }
            }
        }
    }

    @JvmStatic
    fun applyDarkMode(activity: Activity) {
        val mode = PreferenceManager.getDefaultSharedPreferences(activity)
            .getString(activity.getString(R.string.pref_key_theme), FOLLOW_SYSTEM.toString())
        when (mode) {
            LIGHT.toString() -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
            DARK.toString() -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
            else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
    }
}

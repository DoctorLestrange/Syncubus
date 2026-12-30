package ca.pkay.rcloneexplorer.util

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.R
import es.dmoral.toasty.Toasty

object ActivityHelper {
    private const val TAG = "ActivityHelper"

    const val FOLLOW_SYSTEM = ThemeEngine.MODE_FOLLOW_SYSTEM
    const val DARK = ThemeEngine.MODE_DARK
    const val LIGHT = ThemeEngine.MODE_LIGHT
    const val AMOLED = ThemeEngine.MODE_AMOLED
    const val PREF_DYNAMIC_COLORS = ThemeEngine.PREF_DYNAMIC_COLORS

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
    fun tryStartService(context: Context, intent: Intent): Boolean {
        return try {
            context.startService(intent) != null
        } catch (e: IllegalStateException) {
            FLog.e(TAG, "Host context state is invalid, not starting service", e)
            false
        }
    }

    @JvmStatic
    fun applyTheme(activity: Activity) {
        ThemeEngine.applyTheme(activity)
    }

    @JvmStatic
    fun isDarkTheme(context: Context): Boolean = ThemeEngine.isDarkTheme(context)

    @JvmStatic
    fun applyDarkMode(activity: Activity) {
        ThemeEngine.applyNightMode(activity)
    }
}

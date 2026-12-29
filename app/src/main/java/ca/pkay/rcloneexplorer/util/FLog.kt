package ca.pkay.rcloneexplorer.util

import android.util.Log
import ca.pkay.rcloneexplorer.BuildConfig
import java.util.IllegalFormatException

/**
 * A simple wrapper around [Log] to enable easier debugging without
 * slowing down all app functions.
 */
object FLog {
    const val LOGGING_MIN_LEVEL_TAG = "APP_MIN"

    @JvmStatic
    fun v(tag: String, message: String, vararg args: Any?) {
        if (!BuildConfig.DEBUG) return
        if (isLoggable(tag, Log.VERBOSE)) {
            Log.v(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun d(tag: String, message: String, vararg args: Any?) {
        if (!BuildConfig.DEBUG) return
        if (isLoggable(tag, Log.DEBUG)) {
            Log.d(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun i(tag: String, message: String, vararg args: Any?) {
        if (isLoggable(tag, Log.INFO)) {
            Log.i(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun w(tag: String, message: String, vararg args: Any?) {
        if (isLoggable(tag, Log.WARN)) {
            Log.w(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun w(tag: String, message: String, e: Exception?, vararg args: Any?) {
        if (isLoggable(tag, Log.WARN)) {
            Log.w(tag, applyFormatting(message, args), e)
        }
    }

    @JvmStatic
    fun e(tag: String, message: String, vararg args: Any?) {
        if (isLoggable(tag, Log.ERROR)) {
            Log.e(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun e(tag: String, message: String, e: Throwable?, vararg args: Any?) {
        if (isLoggable(tag, Log.ERROR)) {
            Log.e(tag, applyFormatting(message, args), e)
        }
    }

    private fun applyFormatting(message: String, args: Array<out Any?>): String =
        if (args.isEmpty()) {
            message
        } else {
            try {
                String.format(message, *args)
            } catch (e: IllegalFormatException) {
                message
            }
        }

    private fun isLoggable(tag: String, level: Int): Boolean {
        val safeTag = if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N && tag.length > 23) {
            tag.substring(0, 23)
        } else {
            tag
        }
        return if (BuildConfig.DEBUG) {
            Log.isLoggable(safeTag, level) || (level != Log.INFO && Log.isLoggable(LOGGING_MIN_LEVEL_TAG, level))
        } else {
            Log.isLoggable(safeTag, level)
        }
    }
}

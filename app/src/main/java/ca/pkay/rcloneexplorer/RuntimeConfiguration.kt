package ca.pkay.rcloneexplorer

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.view.ContextThemeWrapper
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import java.util.Locale

/**
 * Design goal: Manage runtime resource configuration (locale, theme)
 */
object RuntimeConfiguration {

    @JvmStatic
    fun attach(host: Activity?, context: Context): Context {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        var locale = Locale.getDefault()
        if (preferences.contains(context.getString(R.string.pref_key_locale))) {
            val localeTag = preferences.getString(context.getString(R.string.pref_key_locale), "en-US") ?: "en-US"
            locale = Locale.forLanguageTag(localeTag)
        }

        val localizedContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            applyLocale(context, locale, host)
        } else {
            applyLocalePre24(context, locale)
        }
        return ContextThemeWrapper(localizedContext, R.style.AppTheme)
    }

    @JvmStatic
    fun attach(context: Context): Context = attach(null, context)

    @JvmStatic
    @RequiresApi(api = Build.VERSION_CODES.N)
    fun applyLocale(context: Context, locale: Locale, host: Activity?): Context {
        val conf = Configuration(context.resources.configuration)
        val localeList = LocaleList(locale)
        Locale.setDefault(locale)
        LocaleList.setDefault(localeList)
        conf.setLocale(locale)
        conf.setLocales(localeList)
        if (host != null && shouldOverride()) {
            host.applyOverrideConfiguration(conf)
        }
        return context.createConfigurationContext(conf)
    }

    private fun shouldOverride(): Boolean =
        Build.VERSION.SDK_INT in Build.VERSION_CODES.LOLLIPOP..Build.VERSION_CODES.N_MR1

    @JvmStatic
    @Suppress("DEPRECATION")
    fun applyLocalePre24(context: Context, locale: Locale): Context {
        val res = context.resources
        val conf = res.configuration
        Locale.setDefault(locale)
        conf.locale = locale
        res.updateConfiguration(conf, res.displayMetrics)
        return context
    }

    @JvmStatic
    fun applyTheme(context: Context, @Suppress("UNUSED_PARAMETER") darkTheme: Boolean): Context =
        ContextThemeWrapper(context, R.style.AppTheme)

    @VisibleForTesting
    internal object ContextConfigurationWrapper {
        @JvmStatic
        fun wrap(context: Context, themeResId: Int, locale: Locale): ContextThemeWrapper {
            val conf = context.resources.configuration
            conf.setLocale(locale)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val localeList = LocaleList(locale)
                LocaleList.setDefault(localeList)
                conf.setLocales(localeList)
            }
            val localized = context.createConfigurationContext(conf)
            return ContextThemeWrapper(localized, themeResId)
        }
    }
}

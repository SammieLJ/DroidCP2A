package io.github.ezn24.droidcar.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/** The preference is persisted by the app and AppCompat syncs all Activities; Service/Application Contexts use the same language. */
object AppLanguage {
    private const val PREFS_NAME = "settings"
    private const val KEY_APP_LANGUAGE = "appLanguage"
    private const val DEFAULT_LANGUAGE = "en"

    fun current(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_APP_LANGUAGE, null)
        if (saved != null) return saved.trim()
        if (Build.VERSION.SDK_INT >= 33) {
            val appLocales =
                context
                    .getSystemService(LocaleManager::class.java)
                    .applicationLocales
            if (!appLocales.isEmpty) return appLocales.toLanguageTags()
        }
        return DEFAULT_LANGUAGE
    }

    fun set(
        context: Context,
        tag: String,
    ) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_LANGUAGE, tag)
            .apply()
        applyApplicationLocale(context, tag)
    }

    fun restore(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_APP_LANGUAGE, null)
        val initial = saved?.trim() ?: DEFAULT_LANGUAGE
        if (saved == null) {
            prefs.edit().putString(KEY_APP_LANGUAGE, initial).apply()
        }
        applyApplicationLocale(context, initial)
    }

    fun localized(context: Context): Context {
        val tag = current(context)
        if (tag.isEmpty()) return context
        val config = Configuration(context.resources.configuration)
        config.setLocales(LocaleList.forLanguageTags(tag))
        return context.createConfigurationContext(config)
    }

    private fun applyApplicationLocale(
        context: Context,
        tag: String,
    ) {
        if (Build.VERSION.SDK_INT >= 33) {
            context
                .getSystemService(LocaleManager::class.java)
                .applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            AppCompatDelegate.setApplicationLocales(
                if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag),
            )
        }
    }
}

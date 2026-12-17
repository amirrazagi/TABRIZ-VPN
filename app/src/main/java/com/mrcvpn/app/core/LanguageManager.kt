package com.mrcvpn.app.core

import android.content.Context
import android.content.res.Configuration
import com.mrcvpn.app.data.settings.SettingsRepository
import java.util.Locale

/**
 * Per-app language (fa/en) without AppCompat: `attachBaseContext` wraps the
 * configuration with the chosen locale, which also flips the layout
 * direction for Persian (RTL). Empty tag = follow the device, Persian when
 * the device itself is Persian, English otherwise.
 */
object LanguageManager {

    fun wrap(context: Context): Context {
        val tag = SettingsRepository.mirroredLanguage(context)
        val locale = resolve(tag)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return context.createConfigurationContext(config)
    }

    fun resolve(tag: String): Locale = when (tag.lowercase()) {
        "fa" -> Locale("fa")
        "en" -> Locale.ENGLISH
        else -> if (Locale.getDefault().language == "fa") Locale("fa") else Locale.ENGLISH
    }

    fun isPersian(tag: String): Boolean = resolve(tag).language == "fa"
}

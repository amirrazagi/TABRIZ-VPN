package com.mrcvpn.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mrcvpn.app.core.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mrc_settings"
)

/**
 * Settings backed by DataStore Preferences. Language / boot / selected
 * server are additionally mirrored into a plain SharedPreferences file so
 * they can be read synchronously from `attachBaseContext` and the boot
 * receiver (10 s window, no coroutine plumbing needed there).
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME = stringPreferencesKey("theme")
        val DNS_PRESET = stringPreferencesKey("dns_preset")
        val DNS_CUSTOM = stringPreferencesKey("dns_custom")
        val DNS_STRATEGY = stringPreferencesKey("dns_strategy")
        val IPV6 = booleanPreferencesKey("ipv6")
        val MTU = intPreferencesKey("mtu")
        val KILL_SWITCH = booleanPreferencesKey("kill_switch")
        val AUTO_BOOT = booleanPreferencesKey("auto_boot")
        val SCREEN_OFF = booleanPreferencesKey("screen_off")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val SPLIT_MODE = stringPreferencesKey("split_mode")
        val SPLIT_PACKAGES = stringSetPreferencesKey("split_packages")
        val AUTO_UPDATE_SUBS = booleanPreferencesKey("auto_update_subs")
        val UPDATE_INTERVAL_HOURS = intPreferencesKey("update_interval_hours")
        val LOG_LEVEL = stringPreferencesKey("log_level")
        val SELECTED_SERVER = stringPreferencesKey("selected_server_id")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            languageTag = prefs[Keys.LANGUAGE] ?: "",
            themeMode = prefs[Keys.THEME] ?: "dark",
            dnsPreset = prefs[Keys.DNS_PRESET] ?: "cloudflare",
            dnsCustom = prefs[Keys.DNS_CUSTOM] ?: "",
            dnsStrategy = prefs[Keys.DNS_STRATEGY] ?: "prefer_ipv4",
            enableIpv6 = prefs[Keys.IPV6] ?: true,
            mtu = prefs[Keys.MTU] ?: 1400,
            killSwitch = prefs[Keys.KILL_SWITCH] ?: false,
            autoConnectOnBoot = prefs[Keys.AUTO_BOOT] ?: false,
            disconnectOnScreenOff = prefs[Keys.SCREEN_OFF] ?: false,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            splitMode = prefs[Keys.SPLIT_MODE] ?: "off",
            splitPackages = prefs[Keys.SPLIT_PACKAGES] ?: emptySet(),
            autoUpdateSubscriptions = prefs[Keys.AUTO_UPDATE_SUBS] ?: true,
            updateIntervalHours = prefs[Keys.UPDATE_INTERVAL_HOURS] ?: 12,
            logLevel = prefs[Keys.LOG_LEVEL] ?: "info",
            selectedServerId = prefs[Keys.SELECTED_SERVER]?.toLongOrNull(),
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        var newSettings: AppSettings? = null
        context.settingsDataStore.edit { prefs ->
            val current = AppSettings(
                languageTag = prefs[Keys.LANGUAGE] ?: "",
                themeMode = prefs[Keys.THEME] ?: "dark",
                dnsPreset = prefs[Keys.DNS_PRESET] ?: "cloudflare",
                dnsCustom = prefs[Keys.DNS_CUSTOM] ?: "",
                dnsStrategy = prefs[Keys.DNS_STRATEGY] ?: "prefer_ipv4",
                enableIpv6 = prefs[Keys.IPV6] ?: true,
                mtu = prefs[Keys.MTU] ?: 1400,
                killSwitch = prefs[Keys.KILL_SWITCH] ?: false,
                autoConnectOnBoot = prefs[Keys.AUTO_BOOT] ?: false,
                disconnectOnScreenOff = prefs[Keys.SCREEN_OFF] ?: false,
                autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
                splitMode = prefs[Keys.SPLIT_MODE] ?: "off",
                splitPackages = prefs[Keys.SPLIT_PACKAGES] ?: emptySet(),
                autoUpdateSubscriptions = prefs[Keys.AUTO_UPDATE_SUBS] ?: true,
                updateIntervalHours = prefs[Keys.UPDATE_INTERVAL_HOURS] ?: 12,
                logLevel = prefs[Keys.LOG_LEVEL] ?: "info",
                selectedServerId = prefs[Keys.SELECTED_SERVER]?.toLongOrNull(),
            )
            val updated = transform(current)
            newSettings = updated
            prefs[Keys.LANGUAGE] = updated.languageTag
            prefs[Keys.THEME] = updated.themeMode
            prefs[Keys.DNS_PRESET] = updated.dnsPreset
            prefs[Keys.DNS_CUSTOM] = updated.dnsCustom
            prefs[Keys.DNS_STRATEGY] = updated.dnsStrategy
            prefs[Keys.IPV6] = updated.enableIpv6
            prefs[Keys.MTU] = updated.mtu
            prefs[Keys.KILL_SWITCH] = updated.killSwitch
            prefs[Keys.AUTO_BOOT] = updated.autoConnectOnBoot
            prefs[Keys.SCREEN_OFF] = updated.disconnectOnScreenOff
            prefs[Keys.AUTO_RECONNECT] = updated.autoReconnect
            prefs[Keys.SPLIT_MODE] = updated.splitMode
            prefs[Keys.SPLIT_PACKAGES] = updated.splitPackages
            prefs[Keys.AUTO_UPDATE_SUBS] = updated.autoUpdateSubscriptions
            prefs[Keys.UPDATE_INTERVAL_HOURS] = updated.updateIntervalHours
            prefs[Keys.LOG_LEVEL] = updated.logLevel
            if (updated.selectedServerId != null) {
                prefs[Keys.SELECTED_SERVER] = updated.selectedServerId.toString()
            } else {
                prefs.remove(Keys.SELECTED_SERVER)
            }
        }
        newSettings?.let { mirror(it) }
    }

    suspend fun setSelectedServer(id: Long?) = update { it.copy(selectedServerId = id) }

    suspend fun resetToDefaults() {
        context.settingsDataStore.edit { it.clear() }
        context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun mirror(settings: AppSettings) {
        context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE).edit()
            .putString("language", settings.languageTag)
            .putString("selected_server_id", settings.selectedServerId?.toString())
            .putBoolean("auto_boot", settings.autoConnectOnBoot)
            .putBoolean("screen_off", settings.disconnectOnScreenOff)
            .putBoolean("auto_reconnect", settings.autoReconnect)
            .apply()
    }

    companion object {
        const val MIRROR_PREFS = "mrc_prefs"

        fun mirroredLanguage(context: Context): String =
            context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
                .getString("language", "") ?: ""

        fun mirroredSelectedServerId(context: Context): Long? =
            context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
                .getString("selected_server_id", null)?.toLongOrNull()

        fun mirroredAutoBoot(context: Context): Boolean =
            context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
                .getBoolean("auto_boot", false)
    }
}

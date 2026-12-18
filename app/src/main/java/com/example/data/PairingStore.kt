package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.protocol.ProtocolCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "phonelink_prefs")

enum class ThemePreference {
    DARK,
    LIGHT,
    SYSTEM
}

data class PairingConfig(
    val ips: List<String> = emptyList(),
    val lastWorkingIp: String = "",
    val port: Int = 8080,
    val pairToken: String = "",
    val macName: String = ""
) {
    val primaryIp: String
        get() = lastWorkingIp.takeIf { it.isNotBlank() && it in ips }
            ?: ips.firstOrNull().orEmpty()

    val isPaired: Boolean
        get() = ips.isNotEmpty()

    fun wsUrlFor(ip: String): String = "ws://${ip.trim()}:$port/"

    val wsUrl: String
        get() = if (primaryIp.isNotBlank()) wsUrlFor(primaryIp) else ""
}

data class AppSettings(
    val onboardingCompleted: Boolean = false,
    val autoReconnect: Boolean = true,
    val autoClipboardInApp: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val batterySyncEnabled: Boolean = true,
    val autoAcceptFiles: Boolean = true,
    val warnMacBatteryLow: Boolean = false,
    val demoMode: Boolean = false,
    val disabledNotificationPackages: Set<String> = emptySet(),
    val themePreference: ThemePreference = ThemePreference.DARK
)

class PairingStore(private val context: Context) {

    private object Keys {
        val IPS = stringPreferencesKey("mac_ips")
        val LEGACY_IP = stringPreferencesKey("mac_ip")
        val LAST_WORKING_IP = stringPreferencesKey("last_working_ip")
        val PORT = intPreferencesKey("mac_port")
        val TOKEN = stringPreferencesKey("pair_token")
        val MAC_NAME = stringPreferencesKey("mac_name")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val AUTO_CLIPBOARD = booleanPreferencesKey("auto_clipboard_in_app")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val BATTERY_SYNC_ENABLED = booleanPreferencesKey("battery_sync_enabled")
        val AUTO_ACCEPT_FILES = booleanPreferencesKey("auto_accept_files")
        val WARN_MAC_BATTERY_LOW = booleanPreferencesKey("warn_mac_battery_low")
        val DEMO_MODE = booleanPreferencesKey("demo_mode")
        val DISABLED_PACKAGES = stringSetPreferencesKey("disabled_notification_packages")
        val THEME_PREF = stringPreferencesKey("theme_preference")
    }

    val pairingConfig: Flow<PairingConfig> = context.dataStore.data.map { prefs ->
        val storedIps = prefs[Keys.IPS]
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { ProtocolCodec.isUsableMacIp(it) }
            ?.distinct()
            .orEmpty()
        val legacyIp = prefs[Keys.LEGACY_IP]?.trim()?.takeIf { ProtocolCodec.isUsableMacIp(it) }
        val resolvedIps = if (storedIps.isNotEmpty()) storedIps else listOfNotNull(legacyIp)

        PairingConfig(
            ips = resolvedIps,
            lastWorkingIp = prefs[Keys.LAST_WORKING_IP]?.trim().orEmpty(),
            port = prefs[Keys.PORT] ?: 8080,
            pairToken = prefs[Keys.TOKEN] ?: "",
            macName = prefs[Keys.MAC_NAME] ?: ""
        )
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val themeStr = prefs[Keys.THEME_PREF] ?: ThemePreference.DARK.name
        val theme = runCatching { ThemePreference.valueOf(themeStr) }.getOrDefault(ThemePreference.DARK)
        AppSettings(
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            autoClipboardInApp = prefs[Keys.AUTO_CLIPBOARD] ?: true,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            batterySyncEnabled = prefs[Keys.BATTERY_SYNC_ENABLED] ?: true,
            autoAcceptFiles = prefs[Keys.AUTO_ACCEPT_FILES] ?: true,
            warnMacBatteryLow = prefs[Keys.WARN_MAC_BATTERY_LOW] ?: false,
            demoMode = prefs[Keys.DEMO_MODE] ?: false,
            disabledNotificationPackages = prefs[Keys.DISABLED_PACKAGES] ?: emptySet(),
            themePreference = theme
        )
    }

    suspend fun savePairing(ips: List<String>, port: Int, pairToken: String, macName: String) {
        val cleanIps = ips.map { it.trim() }.filter { ProtocolCodec.isUsableMacIp(it) }.distinct()
        context.dataStore.edit { prefs ->
            prefs[Keys.IPS] = cleanIps.joinToString(",")
            prefs.remove(Keys.LEGACY_IP)
            prefs.remove(Keys.LAST_WORKING_IP)
            prefs[Keys.PORT] = if (port in 1..65535) port else 8080
            prefs[Keys.TOKEN] = pairToken
            prefs[Keys.MAC_NAME] = macName.ifBlank { cleanIps.firstOrNull().orEmpty() }
        }
    }

    suspend fun updateLastWorkingIp(ip: String) {
        if (!ProtocolCodec.isUsableMacIp(ip)) return
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_WORKING_IP] = ip.trim()
        }
    }

    suspend fun updateMacName(macName: String) {
        if (macName.isBlank()) return
        context.dataStore.edit { prefs ->
            prefs[Keys.MAC_NAME] = macName
        }
    }

    suspend fun clearPairing() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.IPS)
            prefs.remove(Keys.LEGACY_IP)
            prefs.remove(Keys.LAST_WORKING_IP)
            prefs.remove(Keys.PORT)
            prefs.remove(Keys.TOKEN)
            prefs.remove(Keys.MAC_NAME)
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_RECONNECT] = enabled
        }
    }

    suspend fun setAutoClipboardInApp(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_CLIPBOARD] = enabled
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun setBatterySyncEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BATTERY_SYNC_ENABLED] = enabled
        }
    }

    suspend fun setAutoAcceptFiles(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_ACCEPT_FILES] = enabled
        }
    }

    suspend fun setWarnMacBatteryLow(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.WARN_MAC_BATTERY_LOW] = enabled
        }
    }

    suspend fun setDemoMode(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEMO_MODE] = enabled
        }
    }

    suspend fun setPackageNotificationEnabled(packageName: String, enabled: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.DISABLED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (enabled) {
                current.remove(packageName)
            } else {
                current.add(packageName)
            }
            prefs[Keys.DISABLED_PACKAGES] = current
        }
    }

    suspend fun setThemePreference(preference: ThemePreference) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_PREF] = preference.name
        }
    }
}

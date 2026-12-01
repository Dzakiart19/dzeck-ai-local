package com.dzeck.ailocal.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores the user-entered Tavily / Brave API keys in
 * EncryptedSharedPreferences (Android Keystore backed, AES-256-GCM).
 *
 * Keys are NEVER hardcoded in the app source and are excluded from cloud
 * backups (see res/xml/backup_rules.xml). If the Android Keystore is
 * temporarily unavailable the store degrades to a session-only in-memory
 * map rather than silently falling back to plaintext persistence.
 */
class SecureApiKeyStore(context: Context) {

    private val fallbackStore = mutableMapOf<String, String>()

    val isSecureStorageAvailable: Boolean

    private val prefs: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (exception: Exception) {
        null
    }

    init {
        isSecureStorageAvailable = prefs != null
    }

    var tavilyKey: String
        get() = read(KEY_TAVILY)
        set(value) = write(KEY_TAVILY, value)

    var braveKey: String
        get() = read(KEY_BRAVE)
        set(value) = write(KEY_BRAVE, value)

    private fun read(key: String): String {
        prefs?.getString(key, null)?.let { return it }
        return fallbackStore[key] ?: ""
    }

    private fun write(key: String, value: String) {
        val trimmed = value.trim()
        val secure = prefs
        if (secure != null) {
            try {
                secure.edit().putString(key, trimmed).apply()
                fallbackStore.remove(key)
                return
            } catch (exception: Exception) {
                // Keystore write failed; keep the value in memory only.
            }
        }
        if (trimmed.isEmpty()) fallbackStore.remove(key) else fallbackStore[key] = trimmed
    }

    fun clearAll() {
        prefs?.edit()?.clear()?.apply()
        fallbackStore.clear()
    }

    companion object {
        private const val FILE_NAME = "dzeck_secure_keys"
        private const val KEY_TAVILY = "tavily_api_key"
        private const val KEY_BRAVE = "brave_api_key"
    }
}

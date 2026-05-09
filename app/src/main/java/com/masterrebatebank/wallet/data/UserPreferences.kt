/**
 * @file UserPreferences.kt
 * @brief DataStore-backed user preference storage.
 *
 * Stores biometric lock and language choices that affect app startup,
 * authentication, and localization behavior.
 */
package com.masterrebatebank.wallet.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

/** @brief Shared DataStore instance for general app settings. */
val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * @brief Supported application languages.
 *
 * @param code IETF language tag (e.g., "zh-CN", "en-US")
 */
enum class AppLanguage(val code: String) {
    SYSTEM(""),
    CHINESE("zh-CN"),
    ENGLISH("en-US");

    companion object {
        /** Set of supported language codes (excluding SYSTEM) */
        val SUPPORTED_CODES = entries.filter { it.code.isNotEmpty() }.map { it.code }.toSet()

        /**
         * @brief Resolve an AppLanguage from a stored language code.
         * @param code Stored IETF language tag.
         * @return Matching AppLanguage, or SYSTEM when the code is unknown.
         */
        fun fromCode(code: String): AppLanguage {
            val normalized = normalizeLanguageTag(code)
            return entries.find { it.code == normalized } ?: SYSTEM
        }

        /**
         * @brief Check if a language tag is an explicitly supported app language.
         *
         * Only Simplified Chinese (zh-CN) and US English (en-US) are supported.
         *
         * @param languageTag IETF language tag to check.
         * @return True when the language is supported.
         */
        fun isSupported(languageTag: String): Boolean {
            return SUPPORTED_CODES.contains(normalizeLanguageTag(languageTag))
        }

        /**
         * @brief Check whether a system locale should be followed directly.
         * @param locale System locale to inspect.
         * @return True when the locale is exactly one of the app-supported locales.
         */
        fun isSupportedSystemLocale(locale: Locale): Boolean {
            return when {
                locale.language.equals("zh", ignoreCase = true) &&
                        locale.country.equals("CN", ignoreCase = true) -> true
                locale.language.equals("en", ignoreCase = true) &&
                        locale.country.equals("US", ignoreCase = true) -> true
                else -> false
            }
        }

        /**
         * @brief Normalize stored and incoming language tags.
         * @param code Raw language tag.
         * @return Canonical app language tag when recognized.
         */
        fun normalizeLanguageTag(code: String): String {
            return when (code.trim().replace('_', '-').lowercase()) {
                "zh", "zh-cn", "zh-hans", "zh-hans-cn" -> CHINESE.code
                "en", "en-us" -> ENGLISH.code
                else -> code.trim()
            }
        }
    }
}

/**
 * @brief Manages user preferences including biometric lock and language settings.
 *
 * @param context Android context used to access DataStore.
 */
class UserPreferences(private val context: Context) {

    companion object {
        private val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        private val LANGUAGE_CODE = stringPreferencesKey("language_code")
    }

    /** @brief Whether biometric authentication is enabled. */
    val isBiometricEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[BIOMETRIC_ENABLED] ?: false
    }

    /** @brief Current language code, where an empty string means follow system. */
    val languageCode: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[LANGUAGE_CODE] ?: ""
    }

    /**
     * @brief Set biometric lock on or off.
     * @param enabled Whether biometric lock should be enabled.
     */
    suspend fun setBiometricEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[BIOMETRIC_ENABLED] = enabled
        }
    }

    /**
     * @brief Store the selected application language.
     * @param language Language option selected by the user.
     */
    suspend fun setLanguage(language: AppLanguage) {
        context.dataStore.edit { preferences ->
            preferences[LANGUAGE_CODE] = language.code
        }
    }
}

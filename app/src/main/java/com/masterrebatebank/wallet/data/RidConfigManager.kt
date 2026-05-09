/**
 * @file RidConfigManager.kt
 * @brief Loads and provides RID-to-brand configuration from assets.
 *
 * Reads rid_config.json at startup to resolve RIDs to brand names
 * and default colors. Supports i18n via Android string resources.
 */
package com.masterrebatebank.wallet.data

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * @brief Manages RID-to-brand configuration loaded from assets.
 *
 * The configuration is loaded once at startup and provides
 * brand names (with i18n support) and default colors for known RIDs.
 */
object RidConfigManager {
    private const val TAG = "RidConfigManager"
    private const val ASSET_FILE = "rid_config.json"

    /**
     * @brief A single RID configuration entry.
     *
     * @param nameRes String resource ID for the brand name
     * @param color Default hex color for this brand
     * @param name Fallback brand name (used if nameRes is not found)
     */
    data class RidEntry(
        val nameRes: String,
        val color: String,
        val name: String = ""
    )

    /**
     * @brief Root structure of rid_config.json.
     *
     * @param rids Map of RID string to RidEntry
     */
    data class RidConfigFile(val rids: Map<String, RidEntry>)

    private var config: Map<String, RidEntry> = emptyMap()
    private var context: Context? = null

    /**
     * @brief Load RID configuration from assets.
     *
     * @param context Android context for accessing assets and string resources
     */
    suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        try {
            this@RidConfigManager.context = context
            val json = context.assets.open(ASSET_FILE).bufferedReader().use { it.readText() }
            config = Gson().fromJson(json, RidConfigFile::class.java).rids
            Log.d(TAG, "Loaded ${config.size} RID entries")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load RID config", e)
        }
    }

    /**
     * @brief Get the localized brand name for a RID.
     * Resolves string resource IDs for i18n support.
     *
     * @param rid RID string (10 hex characters)
     * @return Localized brand name, or null if not found
     */
    fun getName(rid: String): String? {
        val entry = config[rid.uppercase()] ?: return null
        // Always use current context to get fresh locale
        val ctx = context ?: return entry.name.ifBlank { null }

        return getStringResource(entry.nameRes) ?: entry.name.ifBlank { null }
    }

    /**
     * @brief Resolve a string resource by name using the current locale.
     * @param nameRes String resource entry name.
     * @return Localized string, or null when the resource is unavailable.
     */
    fun getStringResource(nameRes: String): String? {
        val ctx = context ?: return null
        val resId = ctx.resources.getIdentifier(nameRes, "string", ctx.packageName)
        return if (resId != 0) ctx.getString(resId) else null
    }

    /**
     * @brief Refresh the cached context after locale changes.
     *
     * @param newContext Updated context with new locale
     */
    fun refreshContext(newContext: Context) {
        this.context = newContext
    }

    /**
     * @brief Get the default color for a RID.
     *
     * @param rid RID string (10 hex characters)
     * @return Hex color string, or null if not found
     */
    fun getColor(rid: String): String? = config[rid.uppercase()]?.color

    /**
     * @brief Get the full configuration entry for a RID.
     *
     * @param rid RID string (10 hex characters)
     * @return RidEntry or null if not found
     */
    fun getEntry(rid: String): RidEntry? = config[rid.uppercase()]

    /**
     * @brief Get all configured RIDs.
     *
     * @return Set of RID strings
     */
    fun getAllRids(): Set<String> = config.keys
}

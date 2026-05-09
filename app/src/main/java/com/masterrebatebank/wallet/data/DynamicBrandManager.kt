/**
 * @file DynamicBrandManager.kt
 * @brief Manages dynamically discovered payment brands (unknown RIDs).
 *
 * When an unknown RID with a valid AID is encountered during card reading,
 * it is automatically registered as a new brand with a generated color
 * and the application label as the brand name.
 */
package com.masterrebatebank.wallet.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** @brief DataStore instance for dynamically discovered brand metadata. */
private val Context.dynamicBrandDataStore by preferencesDataStore(name = "dynamic_brands")

/**
 * @brief Manages dynamically discovered payment brands.
 *
 * Brands are automatically registered when an unknown RID with a valid
 * AID is encountered during NFC card reading.
 *
 * @param context Android context for DataStore access
 */
class DynamicBrandManager(private val context: Context) {

    companion object {
        private const val TAG = "DynamicBrandManager"

        private val DYNAMIC_RIDS_KEY = stringSetPreferencesKey("dynamic_rids")
        /** @brief Build the DataStore key for a dynamic brand name. */
        private fun nameKey(rid: String) = stringPreferencesKey("dynamic_name_$rid")
        /** @brief Build the DataStore key for a dynamic brand color. */
        private fun colorKey(rid: String) = stringPreferencesKey("dynamic_color_$rid")
        /** @brief Build the DataStore key for a dynamic brand source label. */
        private fun labelKey(rid: String) = stringPreferencesKey("dynamic_label_$rid")

        /**
         * @brief Extract the RID (first 5 bytes) from an AID string.
         *
         * @param aid Full AID string
         * @return RID string (10 hex characters)
         */
        fun extractRid(aid: String): String = aid.uppercase().take(10)
    }

    /**
     * @brief Represents a dynamically discovered brand.
     *
     * @param rid RID string (10 hex characters)
     * @param name Brand display name
     * @param color Hex color string
     * @param discoveredLabel Original label read from the card
     */
    data class DynamicBrand(
        val rid: String,
        val name: String,
        val color: String,
        val discoveredLabel: String
    )

    /**
     * @brief Register a newly discovered brand.
     *
     * @param rid Brand RID (first 5 bytes of AID)
     * @param discoveredLabel Application label read from card (e.g., "MOT_T_EP")
     * @return Newly created DynamicBrand
     */
    suspend fun registerBrand(rid: String, discoveredLabel: String): DynamicBrand {
        val normalizedRid = rid.uppercase()
        val brandName = discoveredLabel.ifBlank { "Unknown ($normalizedRid)" }
        val color = BrandColorManager.generateRandomColor()

        context.dynamicBrandDataStore.edit { prefs ->
            val known = prefs[DYNAMIC_RIDS_KEY]?.toMutableSet() ?: mutableSetOf()
            known.add(normalizedRid)
            prefs[DYNAMIC_RIDS_KEY] = known
            prefs[nameKey(normalizedRid)] = brandName
            prefs[colorKey(normalizedRid)] = color
            if (discoveredLabel.isNotBlank()) {
                prefs[labelKey(normalizedRid)] = discoveredLabel
            }
        }

        Log.d(TAG, "Registered new brand: RID=$normalizedRid, name=$brandName, color=$color")
        return DynamicBrand(normalizedRid, brandName, color, discoveredLabel)
    }

    /**
     * @brief Check if a RID is already known (static or dynamic).
     *
     * @param rid RID string
     * @return true if the RID is registered
     */
    suspend fun isKnownRid(rid: String): Boolean {
        val normalizedRid = rid.uppercase()
        if (RidConfigManager.getEntry(normalizedRid) != null) return true
        val prefs = context.dynamicBrandDataStore.data.first()
        return prefs[DYNAMIC_RIDS_KEY]?.contains(normalizedRid) == true
    }

    /**
     * @brief Get the brand name for a RID.
     *
     * @param rid RID string
     * @return Brand name or null if not found
     */
    suspend fun getBrandName(rid: String): String? {
        val normalizedRid = rid.uppercase()
        RidConfigManager.getName(normalizedRid)?.let { return it }
        val prefs = context.dynamicBrandDataStore.data.first()
        return prefs[nameKey(normalizedRid)]
    }

    /**
     * @brief Get the brand color for a RID.
     *
     * @param rid RID string
     * @return Hex color string or null if not found
     */
    suspend fun getBrandColor(rid: String): String? {
        val normalizedRid = rid.uppercase()
        RidConfigManager.getColor(normalizedRid)?.let { return it }
        val prefs = context.dynamicBrandDataStore.data.first()
        return prefs[colorKey(normalizedRid)]
    }

    /**
     * @brief Set a custom color for a dynamically discovered brand.
     *
     * @param rid RID string
     * @param color Hex color string
     */
    suspend fun setCustomColor(rid: String, color: String) {
        val normalizedRid = rid.uppercase()
        context.dynamicBrandDataStore.edit { prefs ->
            prefs[colorKey(normalizedRid)] = color
        }
    }

    /**
     * @brief Get all dynamically discovered brands.
     *
     * @return Flow emitting list of DynamicBrand objects
     */
    fun getAllDynamicBrands(): Flow<List<DynamicBrand>> {
        return context.dynamicBrandDataStore.data.map { prefs ->
            val rids = prefs[DYNAMIC_RIDS_KEY] ?: emptySet()
            rids.sorted().map { rid ->
                DynamicBrand(
                    rid = rid,
                    name = prefs[nameKey(rid)] ?: "Unknown ($rid)",
                    color = prefs[colorKey(rid)] ?: "#607D8B",
                    discoveredLabel = prefs[labelKey(rid)] ?: ""
                )
            }
        }
    }

    /**
     * @brief Get all known RIDs (static and dynamic).
     *
     * @return Flow emitting sorted list of RID strings
     */
    fun getAllKnownRids(): Flow<List<String>> {
        return context.dynamicBrandDataStore.data.map { prefs ->
            val dynamicRids = prefs[DYNAMIC_RIDS_KEY] ?: emptySet()
            val staticRids = RidConfigManager.getAllRids()
            (staticRids + dynamicRids).sorted()
        }
    }

    /**
     * @brief Reset a brand's color to the default value.
     *
     * @param rid RID string
     */
    suspend fun resetColor(rid: String) {
        val normalizedRid = rid.uppercase()
        context.dynamicBrandDataStore.edit { prefs ->
            prefs.remove(colorKey(normalizedRid))
        }
    }

    /**
     * @brief Check if a brand is using its default non-customized color.
     *
     * @param rid RID string
     * @return true if using default color
     */
    suspend fun isDefaultColor(rid: String): Boolean {
        val normalizedRid = rid.uppercase()
        val prefs = context.dynamicBrandDataStore.data.first()
        return prefs[colorKey(normalizedRid)] == null
    }
}

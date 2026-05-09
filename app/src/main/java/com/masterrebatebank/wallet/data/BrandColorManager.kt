/**
 * @file BrandColorManager.kt
 * @brief Manages brand colors for payment network identification.
 *
 * Provides per-RID color management with user customization support.
 * Colors are stored in DataStore and can be overridden by the user.
 * Also provides brand name resolution via AID or RID lookup.
 */
package com.masterrebatebank.wallet.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.masterrebatebank.wallet.data.AppCategory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * @brief Manages brand colors for payment network identification.
 *
 * Colors are resolved in this priority order:
 * 1. User-customized color (DataStore)
 * 2. Default color from rid_config.json
 * 3. Random generated color (persisted)
 *
 * @param context Android context for DataStore access
 */
class BrandColorManager(private val context: Context) {

    companion object {
        /**
         * @brief Build the DataStore key for a brand color override.
         * @param rid Registered Application Provider Identifier.
         * @return Preferences key for the RID color.
         */
        private fun colorKey(rid: String) = stringPreferencesKey("brand_color_$rid")
        private val KNOWN_RIDS_KEY = stringSetPreferencesKey("known_rids")

        /**
         * @brief Extract the RID (first 5 bytes) from an AID string.
         *
         * @param aid Full AID string
         * @return RID string (10 hex characters)
         */
        fun extractRid(aid: String): String = aid.uppercase().take(10)

        /**
         * @brief Get brand name by RID lookup.
         *
         * @param rid RID string (10 hex characters)
         * @return Brand name or "Unknown (RID)" if not found
         */
        fun getBrandName(rid: String): String =
            RidConfigManager.getName(rid) ?: "Unknown ($rid)"

        /**
         * @brief Get brand name using AID for more accurate detection.
         * Uses AidDatabase for brand detection, but prefers localized name
         * from RidConfigManager for display.
         *
         * @param aid Full AID string
         * @return Localized brand name
         */
        fun getBrandNameByAid(aid: String): String {
            val rid = extractRid(aid)

            // First try AidDatabase for exact AID or aidPrefix match
            val brand = com.masterrebatebank.wallet.nfc.AidDatabase.lookupByAid(aid)

            if (brand != null && brand.category == AppCategory.NON_EMV) {
                brand.nameRes?.let { nameRes ->
                    RidConfigManager.getStringResource(nameRes)?.let { return it }
                }
                return brand.name
            }

            if (brand != null) {
                // Brand found in database - try to get localized name from RidConfigManager
                val localizedName = RidConfigManager.getName(rid)
                if (localizedName != null) return localizedName
                // Fallback to AidDatabase name
                return brand.name
            }

            // No brand in AidDatabase - try RidConfigManager
            return getBrandName(rid)
        }

        /**
         * @brief Check if the brand for this RID has a fixed color.
         *
         * @param rid RID string (10 hex characters)
         * @return true if the brand color is fixed
         */
        fun isFixedColor(rid: String): Boolean {
            val brand = com.masterrebatebank.wallet.nfc.AidDatabase.lookupByRid(rid)
            return brand?.fixedColor == true
        }

        /**
         * @brief Generate a random visually distinct color.
         *
         * @return Hex color string (e.g., "#4A7FB5")
         */
        fun generateRandomColor(): String {
            val hue = kotlin.random.Random.nextInt(360)
            val saturation = 55 + kotlin.random.Random.nextInt(25)
            val lightness = 35 + kotlin.random.Random.nextInt(15)
            return hslToHex(hue, saturation, lightness)
        }

        /**
         * @brief Convert HSL color values to hex string.
         *
         * @param h Hue (0-360)
         * @param s Saturation (0-100)
         * @param l Lightness (0-100)
         * @return Hex color string
         */
        private fun hslToHex(h: Int, s: Int, l: Int): String {
            val sFloat = s / 100f
            val lFloat = l / 100f
            val c = (1 - Math.abs(2 * lFloat - 1)) * sFloat
            val x = c * (1 - Math.abs((h / 60f) % 2 - 1))
            val m = lFloat - c / 2
            val (r1, g1, b1) = when {
                h < 60 -> Triple(c, x, 0f)
                h < 120 -> Triple(x, c, 0f)
                h < 180 -> Triple(0f, c, x)
                h < 240 -> Triple(0f, x, c)
                h < 300 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            val r = ((r1 + m) * 255).toInt().coerceIn(0, 255)
            val g = ((g1 + m) * 255).toInt().coerceIn(0, 255)
            val b = ((b1 + m) * 255).toInt().coerceIn(0, 255)
            return "#%02X%02X%02X".format(r, g, b)
        }
    }

    /**
     * @brief Get the color for a brand by RID.
     * Returns user-customized color, default color, or generates a new one.
     *
     * @param rid RID string
     * @return Hex color string
     */
    suspend fun getColor(rid: String): String {
        val normalizedRid = rid.uppercase()
        val customColor = context.dataStore.data.first()[colorKey(normalizedRid)]
        if (customColor != null) return customColor
        RidConfigManager.getColor(normalizedRid)?.let { return it }
        val randomColor = generateRandomColor()
        registerRid(normalizedRid, randomColor)
        return randomColor
    }

    /**
     * @brief Get a reactive Flow of color for a brand by RID.
     *
     * @param rid RID string
     * @return Flow emitting the current color
     */
    fun getColorFlow(rid: String): Flow<String> {
        val normalizedRid = rid.uppercase()
        return context.dataStore.data.map { prefs ->
            prefs[colorKey(normalizedRid)]
                ?: RidConfigManager.getColor(normalizedRid)
                ?: generateRandomColor()
        }
    }

    /**
     * @brief Set a custom color for a brand.
     *
     * @param rid RID string
     * @param color Hex color string
     */
    suspend fun setCustomColor(rid: String, color: String) {
        val normalizedRid = rid.uppercase()
        context.dataStore.edit { prefs ->
            prefs[colorKey(normalizedRid)] = color
        }
        registerRid(normalizedRid)
    }

    /**
     * @brief Reset a brand's color to the default value.
     *
     * @param rid RID string
     */
    suspend fun resetColor(rid: String) {
        val normalizedRid = rid.uppercase()
        context.dataStore.edit { prefs ->
            prefs.remove(colorKey(normalizedRid))
        }
    }

    /**
     * @brief Register a RID in the known RIDs set.
     *
     * @param rid RID string
     * @param color Optional initial color to set
     */
    suspend fun registerRid(rid: String, color: String? = null) {
        val normalizedRid = rid.uppercase()
        context.dataStore.edit { prefs ->
            val known = prefs[KNOWN_RIDS_KEY]?.toMutableSet() ?: mutableSetOf()
            known.add(normalizedRid)
            prefs[KNOWN_RIDS_KEY] = known
            if (color != null && colorKey(normalizedRid) !in prefs) {
                prefs[colorKey(normalizedRid)] = color
            }
        }
    }

    /**
     * @brief Get all known RIDs (static, dynamic, and user-registered).
     *
     * @return Flow emitting sorted list of RID strings
     */
    fun getAllKnownRids(): Flow<List<String>> {
        return context.dataStore.data.map { prefs ->
            val known = prefs[KNOWN_RIDS_KEY]?.toMutableSet() ?: mutableSetOf()
            known.addAll(RidConfigManager.getAllRids())
            known.sorted()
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
        val custom = context.dataStore.data.first()[colorKey(normalizedRid)]
        return custom == null && RidConfigManager.getColor(normalizedRid) != null
    }
}

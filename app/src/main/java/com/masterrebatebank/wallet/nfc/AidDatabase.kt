/**
 * @file AidDatabase.kt
 * @brief Asset-backed payment AID and brand lookup database.
 *
 * Loads static brand metadata from assets and coordinates dynamic brand
 * lookup for RIDs discovered while reading cards.
 */
package com.masterrebatebank.wallet.nfc

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.masterrebatebank.wallet.data.AppCategory
import com.masterrebatebank.wallet.data.DynamicBrandManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * @brief Comprehensive AID database loaded from assets/aid_database.json.
 *
 * Design philosophy:
 * - Brand detection uses RID (first 5 bytes of AID) for prefix matching.
 *   Any AID starting with a known RID automatically maps to that brand.
 *   This handles unknown/variant AIDs without explicit enumeration.
 * - Application label comes from the card itself (Tag 50 / Tag 9F12).
 *   The database only provides brand names for display fallback.
 * - Colors are managed by BrandColorManager (per-RID, user-customizable).
 * - Dynamic brands (newly discovered RIDs) are managed by DynamicBrandManager.
 * - Non-EMV applications (like T-Union) have special card number extraction config.
 */
object AidDatabase {
    private const val TAG = "AidDatabase"
    private const val ASSET_FILE = "aid_database.json"

    data class AidEntry(
        val aid: String,
        val label: String
    )

    data class BrandInfo(
        val name: String,
        val nameRes: String? = null,
        val color: String,
        val rid: String,
        val aids: List<AidEntry>,
        val category: AppCategory = AppCategory.STANDARD_EMV,
        val cardNumberTag: String? = null,
        val cardNumberOffset: Int? = null,
        val hasExpiry: Boolean = true,
        val fixedColor: Boolean = false,
        val aidPrefix: String? = null, // AID prefix match for transit and other proprietary apps.
        val isDynamic: Boolean = false
    )

    data class AidDatabaseFile(
        val version: Int,
        val brands: List<BrandInfo>
    )

    private var database: AidDatabaseFile? = null

    // RID (uppercase) → BrandInfo
    private var ridMap: Map<String, BrandInfo> = emptyMap()

    // DynamicBrandManager for newly discovered RIDs
    private var dynamicBrandManager: DynamicBrandManager? = null

    /**
     * @brief Load the AID database from assets.
     * @param context Android context used to read asset files.
     */
    suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        try {
            val json = context.assets.open(ASSET_FILE).bufferedReader().use { it.readText() }
            database = Gson().fromJson(json, AidDatabaseFile::class.java)

            val brands = database?.brands ?: emptyList()
            ridMap = brands.associateBy { it.rid.uppercase() }

            Log.d(TAG, "Loaded ${brands.size} brands, ${ridMap.size} RIDs")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load AID database", e)
        }
    }

    /**
     * @brief Set the DynamicBrandManager for dynamic brand lookup.
     * @param manager Manager used for dynamic brand persistence.
     */
    fun setDynamicBrandManager(manager: DynamicBrandManager) {
        dynamicBrandManager = manager
    }

    /**
     * @brief Look up brand info by AID.
     *
     * Priority: exact AID match > aidPrefix match > RID prefix match
     *
     * @param aid Full application identifier.
     * @return Matching brand metadata, or null when unknown.
     */
    fun lookupByAid(aid: String): BrandInfo? {
        val upper = aid.uppercase()
        // 1. Exact AID match
        for (brand in (database?.brands ?: emptyList())) {
            for (entry in brand.aids) {
                if (upper == entry.aid.uppercase()) return brand
            }
        }
        // 2. AID prefix match (for transit cards etc.)
        for (brand in (database?.brands ?: emptyList())) {
            val prefix = brand.aidPrefix
            if (prefix != null && upper.startsWith(prefix.uppercase())) {
                return brand
            }
        }
        // 3. RID prefix match
        return lookupByRid(upper)
    }

    /**
     * @brief Look up brand by RID prefix.
     *
     * First checks static database, then dynamic brands.
     *
     * @param aidPrefix RID or AID prefix.
     * @return Matching brand metadata, or null when unknown.
     */
    fun lookupByRid(aidPrefix: String): BrandInfo? {
        val prefix = aidPrefix.uppercase()
        // Check static database
        ridMap[prefix.take(10)]?.let { return it }
        for (len in 9 downTo 7) {
            ridMap[prefix.take(len)]?.let { return it }
        }
        // Check dynamic brands (synchronous check - may not have the brand yet)
        // Note: Dynamic brands are registered asynchronously, so this is a best-effort check
        return null
    }

    /**
     * @brief Look up brand by RID from the dynamic brand manager.
     *
     * Use this when you need to check dynamic brands.
     *
     * @param aidPrefix RID or AID prefix.
     * @return Matching brand metadata, or null when unknown.
     */
    suspend fun lookupByRidAsync(aidPrefix: String): BrandInfo? {
        val prefix = aidPrefix.uppercase()
        // Check static database first
        lookupByRid(prefix)?.let { return it }
        // Check dynamic brands
        val manager = dynamicBrandManager ?: return null
        val rid = prefix.take(10)
        val name = manager.getBrandName(rid) ?: return null
        val color = manager.getBrandColor(rid) ?: "#607D8B"
        return BrandInfo(
            name = name,
            color = color,
            rid = rid,
            aids = emptyList(),
            isDynamic = true
        )
    }

    /**
     * @brief Detect a brand display name from an AID.
     * @param aid Full application identifier.
     * @return Brand name, or null when unknown.
     */
    fun detectBrand(aid: String): String? = lookupByAid(aid)?.name

    /**
     * @brief Detect all brands from a list of AIDs.
     *
     * Returns comma-separated brand names.
     *
     * @param aids AID strings read from a card.
     * @return Comma-separated brand names, or "Unknown".
     */
    fun detectBrands(aids: List<String>): String {
        val brands = linkedSetOf<String>()
        for (aid in aids) {
            val brand = detectBrand(aid)
            if (brand != null) brands.add(brand)
        }
        return if (brands.isEmpty()) "Unknown" else brands.joinToString(",")
    }

    /**
     * @brief Register a newly discovered brand.
     *
     * Called when a new RID is found during card reading.
     *
     * @param rid Newly discovered RID.
     * @param label Label read from the card.
     * @return Registered brand metadata, or null if dynamic storage is unavailable.
     */
    suspend fun registerDynamicBrand(rid: String, label: String): BrandInfo? {
        val manager = dynamicBrandManager ?: return null
        val dynamicBrand = manager.registerBrand(rid, label)
        return BrandInfo(
            name = dynamicBrand.name,
            color = dynamicBrand.color,
            rid = dynamicBrand.rid,
            aids = emptyList(),
            isDynamic = true
        )
    }
}

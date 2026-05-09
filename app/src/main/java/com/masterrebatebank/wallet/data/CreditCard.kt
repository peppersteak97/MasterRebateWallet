/**
 * @file CreditCard.kt
 * @brief Room entity and converters for saved payment card records.
 *
 * Defines the database schema for card storage, including card number,
 * expiry date, brand, and associated payment applications (AIDs).
 */
package com.masterrebatebank.wallet.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.masterrebatebank.wallet.nfc.AidDatabase

/**
 * @brief Room entity representing a credit or debit card.
 *
 * @param id Auto-generated primary key
 * @param cardNumber Primary card number (PAN)
 * @param expiryDate Expiry date in MMYY format
 * @param cardBrand Card brand/network (e.g., "Visa", "UnionPay/T-Union")
 * @param aidList List of payment applications supported by this card
 * @param holderName Cardholder name (if available)
 * @param cardName User-defined card name, defaults to cardBrand if empty.
 * @param isCustomName Whether cardName was explicitly set by the user.
 * @param pinned Whether this card is pinned to the top
 * @param timestamp Timestamp when the card was added/updated
 */
@Entity(tableName = "credit_cards")
@TypeConverters(AidInfoListConverter::class)
data class CreditCard(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val cardNumber: String,
    val expiryDate: String,
    val cardBrand: String,
    val aidList: List<AidInfo>,
    val holderName: String = "",
    val cardName: String = "",
    val isCustomName: Boolean = false,
    val pinned: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
) {
    /**
     * @brief Get a masked card number showing only first 6 and last 4 digits.
     *
     * @return Masked card number (e.g., "625953****4602")
     */
    fun getMaskedCardNumber(): String {
        if (cardNumber.length < 10) return cardNumber
        val prefix = cardNumber.take(6)
        val suffix = cardNumber.takeLast(4)
        val middle = "*".repeat(cardNumber.length - 10)
        return "$prefix $middle $suffix"
    }

    /**
     * @brief Get formatted expiry date in MM/YY format.
     *
     * @return Formatted expiry string
     */
    fun getFormattedExpiry(): String {
        return formatExpiryToMMYY(expiryDate)
    }

    companion object {
        /**
         * @brief Format expiry dates from different sources into MM/YY.
         *
         * Accepts inputs like "12/26", "1226", "YYMM", etc.
         *
         * @param raw Raw expiry date string
         * @return Formatted MM/YY string
         */
        fun formatExpiryToMMYY(raw: String): String {
            if (raw.isBlank()) return ""

            val digits = raw.filter { it.isDigit() }

            // Already MM/YY or M/YY
            if (raw.contains('/')) {
                val parts = raw.split('/')
                if (parts.size == 2) {
                    val month = parts[0].trim().padStart(2, '0')
                    val yearPart = parts[1].trim()
                    val yy = if (yearPart.length >= 2) yearPart.takeLast(2) else yearPart.padStart(2, '0')
                    return "$month/$yy"
                }
            }

            return when (digits.length) {
                // YYMM or YYMMDD (from EMV tag 5F24) -> MM/YY
                4 -> "${digits.substring(2, 4)}/${digits.substring(0, 2)}"
                6 -> "${digits.substring(2, 4)}/${digits.substring(0, 2)}"
                else -> digits
            }
        }

        /**
         * @brief Detect card brand from a list of AIDs.
         *
         * @param aids List of AID info objects
         * @return Comma-separated brand names
         */
        fun detectCardBrand(aids: List<AidInfo>): String {
            return AidDatabase.detectBrands(aids.map { it.aid })
        }
    }
}

/**
 * @brief Room TypeConverter for List<AidInfo> serialization.
 */
class AidInfoListConverter {
    /**
     * @brief Serialize AID metadata into JSON.
     * @param value AID metadata list.
     * @return JSON string stored by Room.
     */
    @TypeConverter
    fun fromAidInfoList(value: List<AidInfo>): String {
        return Gson().toJson(value)
    }

    /**
     * @brief Deserialize AID metadata from JSON.
     * @param value JSON string read from Room.
     * @return Parsed AID metadata list.
     */
    @TypeConverter
    fun toAidInfoList(value: String): List<AidInfo> {
        val type = object : TypeToken<List<AidInfo>>() {}.type
        return Gson().fromJson(value, type)
    }
}

/**
 * @file PaymentApplication.kt
 * @brief Type hierarchy for payment applications read from NFC cards.
 *
 * Defines a sealed class hierarchy to represent different types of
 * payment applications: standard EMV apps (Visa, Mastercard, etc.)
 * and non-EMV apps (transit cards, etc.).
 */
package com.masterrebatebank.wallet.data

/**
 * @brief Category of payment application.
 */
enum class AppCategory {
    /** Standard EMV application (Visa, Mastercard, UnionPay, etc.) */
    STANDARD_EMV,
    /** Non-EMV application that still uses ISO-DEP commands. */
    NON_EMV
}

/**
 * @brief Base class for all payment applications.
 *
 * All payment applications (standard EMV and non-EMV) inherit from
 * this class. The brand is identified by the RID (first 5 bytes of AID).
 */
sealed class PaymentApplication {
    /** Application Identifier (AID) */
    abstract val aid: String

    /** Application label read from the card (Tag 50 or Tag 9F12) */
    abstract val label: String

    /** Application priority from Tag 87 (lower value = higher priority, 0 = not set) */
    abstract val priority: Int

    /** Application category */
    abstract val category: AppCategory

    /** RID (first 5 bytes of AID) */
    val rid: String get() = aid.take(10)
}

/**
 * @brief Standard EMV application.
 *
 * Applications that support the standard EMV flow:
 * SELECT → GPO → READ RECORD.
 * Examples: Visa, Mastercard, UnionPay, American Express.
 *
 * @param aid Application Identifier
 * @param label Application label from card
 * @param priority Application priority from Tag 87
 * @param cardNumber Primary Account Number (PAN)
 * @param expiryDate Expiry date (MM/YY)
 * @param transactionCount Application Transaction Counter (ATC), -1 if not available
 * @param rawData Raw TLV data collected during reading
 */
data class StandardEmvApp(
    override val aid: String,
    override val label: String,
    override val priority: Int,
    val cardNumber: String,
    val expiryDate: String,
    val transactionCount: Int,
    val rawData: Map<String, String> = emptyMap()
) : PaymentApplication() {
    override val category = AppCategory.STANDARD_EMV
}

/**
 * @brief Non-EMV application.
 *
 * Applications that do not support the standard EMV flow,
 * such as transit cards. Card number may be stored in
 * non-EMV-specific locations (e.g., Tag 9F0C).
 *
 * @param aid Application Identifier
 * @param label Application label from card
 * @param priority Application priority from Tag 87
 * @param cardNumber Card number (may be empty)
 * @param hasExpiry Whether this application has an expiry date
 * @param rawData Raw TLV data collected during reading
 */
data class NonEmvApp(
    override val aid: String,
    override val label: String,
    override val priority: Int,
    val cardNumber: String = "",
    val hasExpiry: Boolean = true,
    val rawData: Map<String, String> = emptyMap()
) : PaymentApplication() {
    override val category = AppCategory.NON_EMV
}

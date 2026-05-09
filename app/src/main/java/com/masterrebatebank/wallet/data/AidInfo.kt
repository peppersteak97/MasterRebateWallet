/**
 * @file AidInfo.kt
 * @brief Data class for stored AID metadata.
 *
 * Stores metadata about a payment application read from an NFC card,
 * including the AID, label, priority, and optional card number.
 */
package com.masterrebatebank.wallet.data

/**
 * @brief AID (Application Identifier) information.
 *
 * All fields are read from the card itself, not hardcoded:
 * - label: From Tag 9F12 (Preferred Name) or Tag 50 (Application Label)
 * - priority: From Tag 87 (Application Priority Indicator)
 * - transactionCount: From Tag 9F36 (ATC) via GET DATA command
 * - cardNumber: PAN from this specific application
 * - hasExpiry: Whether this application type has an expiry date
 *
 * @param aid AID string, e.g. "A0000000031010"
 * @param label Application label from card, e.g. "VISA CREDIT"
 * @param priority Application priority (lower = higher priority, 0 = not set)
 * @param transactionCount Application Transaction Counter, -1 if not read
 * @param cardNumber PAN of this application, if different from main card number
 * @param hasExpiry Whether this application has an expiry date
 */
data class AidInfo(
    val aid: String,
    val label: String = "",
    val priority: Int = 0,
    val transactionCount: Int = -1,
    val cardNumber: String = "",
    val hasExpiry: Boolean = true,
)

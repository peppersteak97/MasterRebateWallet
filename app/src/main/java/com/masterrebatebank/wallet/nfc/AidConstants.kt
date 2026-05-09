/**
 * @file AidConstants.kt
 * @brief EMV payment system protocol constants and known RID registry.
 *
 * Contains protocol-level constants (PPSE/PSE AIDs) and a list of known
 * Registered Application Provider Identifiers (RIDs) used for fallback
 * application discovery when PPSE/PSE methods fail.
 */
package com.masterrebatebank.wallet.nfc

/**
 * EMV payment system constants.
 *
 * Only contains protocol-level constants and known RIDs.
 * No hardcoded AID lists — AIDs are discovered dynamically from the card.
 */
object AidConstants {

    /**
     * Known RIDs (Registered Application Provider Identifiers) — 5 bytes each.
     *
     * Used as fallback: SELECT each RID, and the card responds with the
     * default application under that RID. This discovers any AID that
     * was not returned by PPSE or PSE.
     */
    val KNOWN_RIDS = listOf(
        "A000000003",   // Visa
        "A000000004",   // Mastercard
        "A000000010",   // Mastercard China
        "A000000025",   // American Express
        "A000000790",   // AMEX China (LianTong)
        "A000000333",   // UnionPay
        "A000000371",   // UnionPay International
        "A000000065",   // JCB
        "A000000324",   // Discover
        "A000000152",   // Diners Club
        "A000000277",   // Interac
        "A000000359",   // Girocard
        "A000000384",   // EFTPOS
        "A000000421",   // Cartes Bancaires
        "A000000466",   // Bancontact
        "A000000524",   // RuPay
        "A000000632",   // T-Union (MOT_T_EP)
        "A000000658",   // Mir
        "A000000672",   // Troy
        "A000000771",   // UPI International
        "A000000860",   // T-Union
    )

    /** PPSE AID: "2PAY.SYS.DDF01" in ASCII */
    val PPSE_AID = "325041592E5359532E4444463031".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** PSE AID: "1PAY.SYS.DDF01" in ASCII */
    val PSE_AID = "315041592E5359532E4444463031".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

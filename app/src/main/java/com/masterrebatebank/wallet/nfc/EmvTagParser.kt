/**
 * @file EmvTagParser.kt
 * @brief Utility parser for EMV BER-TLV data and common card fields.
 */
package com.masterrebatebank.wallet.nfc

import android.util.Log

/**
 * @brief Parser for EMV TLV (Tag-Length-Value) data.
 */
object EmvTagParser {
    private const val TAG = "EmvTagParser"

    // Common EMV Tags
    const val TAG_TRACK2_EQUIVALENT_DATA = "57"
    const val TAG_APPLICATION_PAN = "5A"
    const val TAG_CARDHOLDER_NAME = "5F20"
    const val TAG_EXPIRY_DATE = "5F24"
    const val TAG_EFFECTIVE_DATE = "5F25"
    const val TAG_SERVICE_CODE = "5F30"
    const val TAG_AID = "4F"
    const val TAG_APPLICATION_LABEL = "50"
    const val TAG_APPLICATION_PRIORITY = "87"
    const val TAG_FCI_TEMPLATE = "6F"
    const val TAG_FCI_PROPRIETARY = "A5"
    const val TAG_FCI_ISSUER_DATA = "BF0C"  // FCI Issuer Discretionary Data
    const val TAG_DIRECTORY_ENTRY = "61"
    const val TAG_PROCESSING_OPTIONS = "80"
    const val TAG_AFL = "94"
    const val TAG_ATC = "9F36"              // Application Transaction Counter
    const val TAG_PDOL = "9F38"           // Processing Options Data Object List
    const val TAG_APPLICATION_PREFERRED_NAME = "9F12" // Application Preferred Name (e.g. "VISA CREDIT")
    const val TAG_DF_NAME = "84"              // DF Name — the actual AID selected by the card
    const val TAG_LOG_ENTRY = "9F4D"         // Log Entry (SFI + number of records)

    data class TlvEntry(
        val tag: String,
        val length: Int,
        val value: ByteArray
    ) {
        val valueHex: String
            get() = value.joinToString("") { "%02X".format(it) }
    }

    /**
     * @brief Parse TLV data from response bytes.
     * @param data Raw BER-TLV bytes.
     * @return Parsed top-level TLV entries.
     */
    fun parseTlv(data: ByteArray): List<TlvEntry> {
        val entries = mutableListOf<TlvEntry>()
        var offset = 0

        while (offset < data.size) {
            try {
                // Parse tag (1-3 bytes)
                val tag = parseTag(data, offset)
                offset += tag.length / 2  // tag hex length / 2 = byte length

                if (offset >= data.size) break

                // Parse length
                val lengthResult = parseLength(data, offset)
                val length = lengthResult.first
                offset += lengthResult.second

                if (offset + length > data.size) break

                // Parse value
                val value = data.copyOfRange(offset, offset + length)
                offset += length

                entries.add(TlvEntry(tag, length, value))
                Log.d(TAG, "Parsed TLV: Tag=$tag, Length=$length, Value=${value.joinToString("") { "%02X".format(it) }}")
            } catch (e: Exception) {
                Log.e(TAG, "Error parsing TLV at offset $offset", e)
                break
            }
        }

        return entries
    }

    /**
     * @brief Parse a BER-TLV tag at the given offset.
     * @param data Raw TLV bytes.
     * @param offset Offset of the tag byte.
     * @return Uppercase hexadecimal tag string.
     */
    private fun parseTag(data: ByteArray, offset: Int): String {
        val firstByte = data[offset].toInt() and 0xFF
        val sb = StringBuilder()
        sb.append("%02X".format(firstByte))

        // Check if tag is multi-byte (bit 5 of first byte is set)
        if (firstByte and 0x1F == 0x1F) {
            var i = offset + 1
            while (i < data.size) {
                val nextByte = data[i].toInt() and 0xFF
                sb.append("%02X".format(nextByte))
                i++
                // If bit 8 is not set, this is the last byte of the tag
                if (nextByte and 0x80 == 0) break
            }
        }

        return sb.toString()
    }

    /**
     * @brief Parse a BER-TLV length field at the given offset.
     * @param data Raw TLV bytes.
     * @param offset Offset of the length byte.
     * @return Pair of parsed length and number of bytes consumed.
     */
    private fun parseLength(data: ByteArray, offset: Int): Pair<Int, Int> {
        val firstByte = data[offset].toInt() and 0xFF

        return when {
            firstByte <= 0x7F -> Pair(firstByte, 1)
            firstByte == 0x81 -> Pair(data[offset + 1].toInt() and 0xFF, 2)
            firstByte == 0x82 -> {
                val length = ((data[offset + 1].toInt() and 0xFF) shl 8) or
                        (data[offset + 2].toInt() and 0xFF)
                Pair(length, 3)
            }
            else -> Pair(firstByte, 1)
        }
    }

    /**
     * @brief Find a direct child tag in parsed TLV entries.
     * @param entries Parsed TLV entries.
     * @param tag Hexadecimal tag string to find.
     * @return Matching entry, or null when absent.
     */
    fun findTag(entries: List<TlvEntry>, tag: String): TlvEntry? {
        return entries.find { it.tag.equals(tag, ignoreCase = true) }
    }

    /**
     * @brief Recursively search for a tag in nested TLV structures.
     * @param entries Parsed TLV entries.
     * @param tag Hexadecimal tag string to find.
     * @return Matching entry, or null when absent.
     */
    fun findTagRecursive(entries: List<TlvEntry>, tag: String): TlvEntry? {
        for (entry in entries) {
            if (entry.tag.equals(tag, ignoreCase = true)) {
                return entry
            }
            // If this is a constructed tag, try parsing its value as TLV
            if (isConstructedTag(entry.tag)) {
                val nested = parseTlv(entry.value)
                val found = findTagRecursive(nested, tag)
                if (found != null) return found
            }
        }
        return null
    }

    /**
     * @brief Determine whether a TLV tag is constructed.
     * @param tag Hexadecimal tag string.
     * @return True when the tag can contain nested TLV entries.
     */
    private fun isConstructedTag(tag: String): Boolean {
        val firstByte = tag.substring(0, 2).toInt(16)
        return firstByte and 0x20 != 0
    }

    /**
     * @brief Extract PAN from Track 2 Equivalent Data.
     * @param track2Data Raw Track 2 equivalent data.
     * @return PAN string, or null when parsing fails.
     */
    fun extractPanFromTrack2(track2Data: ByteArray): String? {
        val hex = track2Data.joinToString("") { "%02X".format(it) }
        // Track 2 format: PAN (up to 19 digits) + 'D' + expiry + service code + ...
        val dIndex = hex.indexOf('D', ignoreCase = true)
        if (dIndex < 0) return null

        val panHex = hex.substring(0, dIndex)
        // Convert hex to ASCII digits (each nibble is one digit)
        val pan = StringBuilder()
        for (c in panHex) {
            pan.append(c)
        }
        return pan.toString()
    }

    /**
     * @brief Extract PAN from EMV tag 5A.
     * @param data Raw tag 5A value.
     * @return PAN string with padding removed.
     */
    fun extractPanFromTag5A(data: ByteArray): String? {
        val hex = data.joinToString("") { "%02X".format(it) }
        // Remove trailing 'F' padding
        return hex.replace("F", "").replace("f", "")
    }

    /**
     * @brief Extract expiry date from Track 2 data.
     *
     * Returns MM/YY format
     *
     * @param track2Data Raw Track 2 equivalent data.
     * @return Expiry in MM/YY format, or null when unavailable.
     */
    fun extractExpiryFromTrack2(track2Data: ByteArray): String? {
        val hex = track2Data.joinToString("") { "%02X".format(it) }
        val dIndex = hex.indexOf('D', ignoreCase = true)
        if (dIndex < 0 || dIndex + 4 > hex.length) return null
        val yy = hex.substring(dIndex + 1, dIndex + 3)
        val mm = hex.substring(dIndex + 3, dIndex + 5)
        return "$mm/$yy"
    }

    /**
     * @brief Extract cardholder name from ASCII-encoded tag 5F20.
     * @param data Raw tag 5F20 value.
     * @return Trimmed cardholder name.
     */
    fun extractCardholderName(data: ByteArray): String {
        return data.toString(Charsets.US_ASCII).trim()
    }

    /**
     * @brief Extract priority from Tag 87 (Application Priority Indicator).
     *
     * EMV spec: bits 8-5 = priority, but many real-world cards use the lower nibble.
     * Try upper nibble first, fallback to lower nibble.
     * Returns 0 if not set.
     *
     * @param data Raw Tag 87 value.
     * @return Application priority, or 0 when not set.
     */
    fun extractPriority(data: ByteArray): Int {
        if (data.isEmpty()) return 0
        val upper = (data[0].toInt() and 0xF0) shr 4
        val lower = data[0].toInt() and 0x0F
        return when {
            upper in 1..15 -> upper  // EMV spec: upper nibble
            lower in 1..15 -> lower  // Real-world fallback: lower nibble
            else -> 0
        }
    }
}

/**
 * @file NfcCardReader.kt
 * @brief NFC ISO-DEP card reader for EMV and configured non-EMV applications.
 *
 * Discovers payment applications through PPSE/PSE and RID probing, reads
 * standard EMV data with SELECT/GPO/READ RECORD, and extracts configured
 * fields for proprietary applications.
 */
package com.masterrebatebank.wallet.nfc

import android.content.Context
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.SystemClock
import android.util.Log
import com.masterrebatebank.wallet.R
import com.masterrebatebank.wallet.data.AppCategory
import com.masterrebatebank.wallet.data.NonEmvApp
import com.masterrebatebank.wallet.data.PaymentApplication
import com.masterrebatebank.wallet.data.StandardEmvApp

/**
 * @brief Reads payment card applications from Android NFC tags.
 */
class NfcCardReader {
    companion object {
        private const val TAG = "NfcCardReader"
        private const val SW_SUCCESS = 0x9000
    }

    // Track last status words for error diagnosis.
    private var lastSelectSw: Int = 0
    private var lastGpoSw: Int = 0
    private var lastReadRecordSw: Int = 0

    /**
     * @brief Result of an NFC read operation.
     * @param success Whether any application data was read.
     * @param apps Payment applications read from the card.
     * @param error Localized error message when reading failed.
     */
    data class ReadResult(
        val success: Boolean,
        val apps: List<PaymentApplication> = emptyList(),
        val error: String? = null
    )

    /**
     * @brief Read all supported payment applications from an NFC tag.
     * @param tag Android NFC tag discovered by the foreground dispatch flow.
     * @param context Context used for localized error messages.
     * @return ReadResult containing applications or a failure message.
     */
    fun readCard(tag: Tag, context: Context): ReadResult {
        val readStartMs = SystemClock.elapsedRealtime()
        lastSelectSw = 0
        lastGpoSw = 0
        lastReadRecordSw = 0
        Log.d(TAG, "=== readCard START ===")
        Log.d(TAG, "Tag ID: ${tag.id.joinToString("") { "%02X".format(it) }}")
        Log.d(TAG, "Tag technologies: ${tag.techList.joinToString()}")

        val isoDep = IsoDep.get(tag)
        if (isoDep == null) {
            Log.e(TAG, "Failed to get IsoDep instance - card does not support ISO-DEP")
            return ReadResult(false, error = context.getString(R.string.reader_error_no_iso_dep))
        }

        try {
            Log.d(TAG, "Connecting to card via IsoDep...")
            isoDep.connect()
            isoDep.timeout = 10000
            Log.d(TAG, "Connected. Timeout set to ${isoDep.timeout}ms")
            Log.d(TAG, "Max transceive length: ${isoDep.maxTransceiveLength} bytes")

            Log.d(TAG, "Starting application discovery...")
            val discoveryStartMs = SystemClock.elapsedRealtime()
            val discovered = discoverApps(isoDep)
            val discoveryDurationMs = SystemClock.elapsedRealtime() - discoveryStartMs
            Log.d(TAG, "Discovery complete in ${discoveryDurationMs}ms. Found ${discovered.size} application(s):")
            discovered.forEachIndexed { i, app ->
                Log.d(TAG, "  [$i] AID=${app.aid}, label=\"${app.label}\", priority=${app.priority}, isNewRid=${app.isNewRid}")
            }

            if (discovered.isEmpty()) {
                Log.w(TAG, "No applications discovered on this card")
                isoDep.close()
                return ReadResult(false, error = context.getString(R.string.reader_error_no_apps))
            }

            Log.d(TAG, "Reading data from ${discovered.size} discovered application(s)...")
            val apps = mutableListOf<PaymentApplication>()
            var hasConditionsNotMet = false
            for ((index, info) in discovered.withIndex()) {
                val appReadStartMs = SystemClock.elapsedRealtime()
                Log.d(TAG, "--- Reading app [$index/${discovered.size}]: AID=${info.aid}, label=\"${info.label}\" ---")
                val app = readAppData(isoDep, info)
                val appReadDurationMs = SystemClock.elapsedRealtime() - appReadStartMs
                if (app != null) {
                    apps.add(app)
                    Log.d(TAG, "Successfully read app in ${appReadDurationMs}ms: AID=${app.aid}, category=${app.category}")
                    when (app) {
                        is StandardEmvApp -> {
                            Log.d(TAG, "  PAN=${app.cardNumber.take(6)}****${app.cardNumber.takeLast(4)}")
                            Log.d(TAG, "  Expiry=${app.expiryDate}")
                            Log.d(TAG, "  ATC=${app.transactionCount}")
                        }
                        is NonEmvApp -> {
                            if (app.cardNumber.isNotBlank()) {
                                Log.d(TAG, "  PAN=${app.cardNumber.take(6)}****${app.cardNumber.takeLast(4)}")
                            } else {
                                Log.d(TAG, "  PAN=N/A (non-EMV app)")
                            }
                        }
                    }
                    Log.d(TAG, "  Label=\"${app.label}\"")
                    Log.d(TAG, "  Priority=${app.priority}")
                } else {
                    Log.w(
                        TAG,
                        "Failed to read app data in ${appReadDurationMs}ms for AID=${info.aid}; lastSelectSw=${lastSelectSw.toStatusWord()}, lastGpoSw=${lastGpoSw.toStatusWord()}, lastReadRecordSw=${lastReadRecordSw.toStatusWord()}"
                    )
                    // Check whether the failure was caused by SW=6985.
                    if (lastSelectSw == 0x6985 || lastGpoSw == 0x6985 || lastReadRecordSw == 0x6985) {
                        hasConditionsNotMet = true
                    }
                }
            }

            Log.d(TAG, "Closing IsoDep connection...")
            isoDep.close()

            return if (apps.isNotEmpty()) {
                val totalDurationMs = SystemClock.elapsedRealtime() - readStartMs
                Log.d(TAG, "=== readCard SUCCESS: ${apps.size} app(s) read in ${totalDurationMs}ms ===")
                ReadResult(true, apps = apps)
            } else if (hasConditionsNotMet) {
                val totalDurationMs = SystemClock.elapsedRealtime() - readStartMs
                Log.w(TAG, "=== readCard FAILED in ${totalDurationMs}ms: Conditions of use not satisfied (SW=6985) ===")
                ReadResult(false, error = context.getString(R.string.reader_error_conditions_not_met))
            } else {
                val totalDurationMs = SystemClock.elapsedRealtime() - readStartMs
                Log.w(
                    TAG,
                    "=== readCard FAILED in ${totalDurationMs}ms: No valid applications; lastSelectSw=${lastSelectSw.toStatusWord()}, lastGpoSw=${lastGpoSw.toStatusWord()}, lastReadRecordSw=${lastReadRecordSw.toStatusWord()} ==="
                )
                ReadResult(false, error = context.getString(R.string.reader_error_no_valid_apps))
            }
        } catch (e: Exception) {
            val totalDurationMs = SystemClock.elapsedRealtime() - readStartMs
            Log.e(TAG, "=== readCard ERROR after ${totalDurationMs}ms: ${e.javaClass.simpleName}: ${e.message} ===", e)
            try { isoDep.close() } catch (_: Exception) {}
            return ReadResult(false, error = context.getString(R.string.reader_error_generic, e.message ?: ""))
        }
    }

    /**
     * @brief Application metadata discovered before reading full app data.
     * @param aid Application identifier selected from PPSE/PSE or RID probing.
     * @param label Application label from card metadata.
     * @param priority Application priority from Tag 87.
     * @param isNewRid Whether the RID was not in the static database.
     * @param discoveredLabel Label used for dynamic brand registration.
     */
    private data class DiscoveredApp(
        val aid: String,
        val label: String,
        val priority: Int,
        val isNewRid: Boolean = false,
        val discoveredLabel: String = ""
    )

    /**
     * @brief Discover applications using PPSE, PSE, then known RID probing.
     * @param isoDep Connected IsoDep technology.
     * @return Ordered list of discovered payment applications.
     */
    private fun discoverApps(isoDep: IsoDep): List<DiscoveredApp> {
        Log.d(TAG, "[discoverApps] Starting application discovery...")

        Log.d(TAG, "[discoverApps] Method 1: Trying PPSE (2PAY.SYS.DDF01)...")
        var apps = selectPpse(isoDep)
        if (apps.isNotEmpty()) {
            Log.d(TAG, "[discoverApps] PPSE returned ${apps.size} app(s)")
            return apps
        }
        Log.d(TAG, "[discoverApps] PPSE returned no apps")

        Log.d(TAG, "[discoverApps] Method 2: Trying PSE (1PAY.SYS.DDF01)...")
        apps = selectPse(isoDep)
        if (apps.isNotEmpty()) {
            Log.d(TAG, "[discoverApps] PSE returned ${apps.size} app(s)")
            return apps
        }
        Log.d(TAG, "[discoverApps] PSE returned no apps")

        Log.d(TAG, "[discoverApps] Method 3: Probing ${AidConstants.KNOWN_RIDS.size} known RIDs...")
        apps = probeRids(isoDep)
        Log.d(TAG, "[discoverApps] RID probing returned ${apps.size} app(s)")
        return apps
    }

    /**
     * @brief Select PPSE and parse its directory entries.
     * @param isoDep Connected IsoDep technology.
     * @return Applications advertised by the contactless payment environment.
     */
    private fun selectPpse(isoDep: IsoDep): List<DiscoveredApp> {
        val apps = mutableListOf<DiscoveredApp>()
        try {
            val cmd = buildApdu(0x00, 0xA4, 0x04, 0x00, AidConstants.PPSE_AID)
            Log.d(TAG, "[PPSE] Sending SELECT command: ${cmd.joinToString("") { "%02X".format(it) }}")
            val resp = isoDep.transceive(cmd)
            Log.d(TAG, "[PPSE] Response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")

            if (!isSuccess(resp)) {
                val sw = if (resp.size >= 2) "%04X".format(((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF)) else "N/A"
                Log.w(TAG, "[PPSE] SELECT failed with SW=$sw")
                return apps
            }
            Log.d(TAG, "[PPSE] SELECT successful (SW=9000)")

            val fciData = resp.dropLast(2).toByteArray()
            Log.d(TAG, "[PPSE] Parsing FCI data (${fciData.size} bytes)...")
            val fci = parseTlv(fciData)
            Log.d(TAG, "[PPSE] FCI contains ${fci.size} top-level TLV entries: ${fci.map { it.tag }}")

            val fciTemplate = findTag(fci, "6F")
            if (fciTemplate == null) {
                Log.w(TAG, "[PPSE] No FCI Template (Tag 6F) found")
                return apps
            }
            Log.d(TAG, "[PPSE] Found FCI Template (Tag 6F)")

            val fciContent = parseTlv(fciTemplate.value)
            Log.d(TAG, "[PPSE] FCI Template contains ${fciContent.size} entries: ${fciContent.map { it.tag }}")

            val proprietary = findTag(fciContent, "A5")
            if (proprietary == null) {
                Log.w(TAG, "[PPSE] No Proprietary data (Tag A5) found")
                return apps
            }
            Log.d(TAG, "[PPSE] Found Proprietary data (Tag A5)")

            val dirEntries = extractDirectoryEntries(parseTlv(proprietary.value))
            Log.d(TAG, "[PPSE] Found ${dirEntries.size} directory entry(ies)")

            for ((index, entry) in dirEntries.withIndex()) {
                val dir = parseTlv(entry.value)
                Log.d(TAG, "[PPSE] Entry [$index] contains ${dir.size} tags: ${dir.map { it.tag }}")

                val aidTag = findTag(dir, "4F")
                if (aidTag == null) {
                    Log.w(TAG, "[PPSE] Entry [$index]: No AID (Tag 4F) found, skipping")
                    continue
                }
                val aid = aidTag.valueHex
                Log.d(TAG, "[PPSE] Entry [$index]: AID=$aid")

                if (!isValidAid(aid)) {
                    Log.w(TAG, "[PPSE] Entry [$index]: AID=$aid is not valid, skipping")
                    continue
                }

                val labelTag = findTag(dir, "50")
                val label = labelTag?.value?.toString(Charsets.UTF_8)?.trim() ?: ""
                val priTag = findTag(dir, "87")
                val priority = if (priTag != null && priTag.value.isNotEmpty()) extractPriority(priTag.value) else 0

                apps.add(DiscoveredApp(aid, label, priority))
                Log.d(TAG, "[PPSE] Entry [$index]: AID=$aid, label=\"$label\", priority=$priority")
            }
        } catch (e: Exception) {
            Log.e(TAG, "[PPSE] Error: ${e.javaClass.simpleName}: ${e.message}", e)
        }
        apps.sortBy { if (it.priority == 0) Int.MAX_VALUE else it.priority }
        Log.d(TAG, "[PPSE] Returning ${apps.size} app(s)")
        return apps
    }

    /**
     * @brief Select PSE and parse its directory entries.
     * @param isoDep Connected IsoDep technology.
     * @return Applications advertised by the payment system environment.
     */
    private fun selectPse(isoDep: IsoDep): List<DiscoveredApp> {
        val apps = mutableListOf<DiscoveredApp>()
        try {
            val cmd = buildApdu(0x00, 0xA4, 0x04, 0x00, AidConstants.PSE_AID)
            Log.d(TAG, "[PSE] Sending SELECT command: ${cmd.joinToString("") { "%02X".format(it) }}")
            val resp = isoDep.transceive(cmd)
            Log.d(TAG, "[PSE] Response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")

            if (!isSuccess(resp)) {
                val sw = if (resp.size >= 2) "%04X".format(((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF)) else "N/A"
                Log.w(TAG, "[PSE] SELECT failed with SW=$sw")
                return apps
            }
            Log.d(TAG, "[PSE] SELECT successful (SW=9000)")

            val fciData = resp.dropLast(2).toByteArray()
            Log.d(TAG, "[PSE] Parsing FCI data (${fciData.size} bytes)...")
            val fci = parseTlv(fciData)
            Log.d(TAG, "[PSE] FCI contains ${fci.size} top-level TLV entries: ${fci.map { it.tag }}")

            val fciTemplate = findTag(fci, "6F")
            if (fciTemplate == null) {
                Log.w(TAG, "[PSE] No FCI Template (Tag 6F) found")
                return apps
            }
            Log.d(TAG, "[PSE] Found FCI Template (Tag 6F)")

            val fciContent = parseTlv(fciTemplate.value)
            Log.d(TAG, "[PSE] FCI Template contains ${fciContent.size} entries: ${fciContent.map { it.tag }}")

            val proprietary = findTag(fciContent, "A5")
            if (proprietary == null) {
                Log.w(TAG, "[PSE] No Proprietary data (Tag A5) found")
                return apps
            }
            Log.d(TAG, "[PSE] Found Proprietary data (Tag A5)")

            val dirEntries = extractDirectoryEntries(parseTlv(proprietary.value))
            Log.d(TAG, "[PSE] Found ${dirEntries.size} directory entry(ies)")

            for ((index, entry) in dirEntries.withIndex()) {
                val dir = parseTlv(entry.value)
                val aidTag = findTag(dir, "4F")
                if (aidTag == null) {
                    Log.w(TAG, "[PSE] Entry [$index]: No AID (Tag 4F) found, skipping")
                    continue
                }
                val aid = aidTag.valueHex
                if (!isValidAid(aid)) {
                    Log.w(TAG, "[PSE] Entry [$index]: AID=$aid is not valid, skipping")
                    continue
                }

                val labelTag = findTag(dir, "50")
                val label = labelTag?.value?.toString(Charsets.UTF_8)?.trim() ?: ""
                val priTag = findTag(dir, "87")
                val priority = if (priTag != null && priTag.value.isNotEmpty()) extractPriority(priTag.value) else 0

                apps.add(DiscoveredApp(aid, label, priority))
                Log.d(TAG, "[PSE] Entry [$index]: AID=$aid, label=\"$label\", priority=$priority")
            }
        } catch (e: Exception) {
            Log.e(TAG, "[PSE] Error: ${e.javaClass.simpleName}: ${e.message}", e)
        }
        apps.sortBy { if (it.priority == 0) Int.MAX_VALUE else it.priority }
        Log.d(TAG, "[PSE] Returning ${apps.size} app(s)")
        return apps
    }

    /**
     * @brief Probe known RIDs when PPSE and PSE discovery do not return apps.
     * @param isoDep Connected IsoDep technology.
     * @return Applications discovered by RID selection.
     */
    private fun probeRids(isoDep: IsoDep): List<DiscoveredApp> {
        Log.d(TAG, "[probeRids] Starting RID probing for ${AidConstants.KNOWN_RIDS.size} known RIDs...")
        val apps = mutableListOf<DiscoveredApp>()
        val seen = mutableSetOf<String>()
        var successCount = 0
        var failCount = 0

        for ((index, rid) in AidConstants.KNOWN_RIDS.withIndex()) {
            Log.d(TAG, "[probeRids] Probing RID [$index/${AidConstants.KNOWN_RIDS.size}]: $rid")
            val discovered = probeSingleRid(isoDep, rid, seen)
            if (discovered != null) {
                apps.add(discovered)
                successCount++
                Log.d(TAG, "[probeRids] RID $rid: SUCCESS - AID=${discovered.aid}, label=\"${discovered.label}\"")
            } else {
                failCount++
                Log.d(TAG, "[probeRids] RID $rid: No app found")
            }
        }

        apps.sortBy { if (it.priority == 0) Int.MAX_VALUE else it.priority }
        Log.d(TAG, "[probeRids] Complete: $successCount success, $failCount failed, ${apps.size} app(s) found")
        return apps
    }

    /**
     * @brief Probe a single RID and return a discovered app when present.
     * @param isoDep Connected IsoDep technology.
     * @param rid RID to select.
     * @param seen Mutable set of AIDs already discovered.
     * @return Discovered application, or null when the RID is unavailable.
     */
    private fun probeSingleRid(isoDep: IsoDep, rid: String, seen: MutableSet<String>): DiscoveredApp? {
        try {
            val ridBytes = rid.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val cmd = buildApdu(0x00, 0xA4, 0x04, 0x00, ridBytes)
            Log.d(TAG, "[probeSingleRid] SELECT RID=$rid: ${cmd.joinToString("") { "%02X".format(it) }}")
            val resp = isoDep.transceive(cmd)
            Log.d(TAG, "[probeSingleRid] Response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")

            if (!isSuccess(resp)) {
                val sw = if (resp.size >= 2) "%04X".format(((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF)) else "N/A"
                Log.d(TAG, "[probeSingleRid] SELECT failed with SW=$sw")
                return null
            }
            Log.d(TAG, "[probeSingleRid] SELECT successful (SW=9000)")

            val fciData = resp.dropLast(2).toByteArray()
            Log.d(TAG, "[probeSingleRid] Parsing FCI data (${fciData.size} bytes)...")
            val aid = extractDfName(fciData)
            if (aid == null) {
                Log.w(TAG, "[probeSingleRid] No DF Name (Tag 84) found in FCI")
                return null
            }
            Log.d(TAG, "[probeSingleRid] DF Name (AID): $aid")

            if (!isValidAid(aid)) {
                Log.w(TAG, "[probeSingleRid] AID $aid is not valid")
                return null
            }
            if (aid in seen) {
                Log.d(TAG, "[probeSingleRid] AID $aid already seen, skipping")
                return null
            }
            seen.add(aid)
            Log.d(TAG, "[probeSingleRid] AID $aid is valid and new")

            val fci = parseTlv(fciData)
            Log.d(TAG, "[probeSingleRid] FCI contains ${fci.size} top-level TLV entries: ${fci.map { it.tag }}")

            var label = ""
            val labelTag = findTagRecursive(fci, "9F12")
                ?: findTagRecursive(fci, "50")
            if (labelTag != null && labelTag.value.isNotEmpty() && !labelTag.value.all { it == 0.toByte() }) {
                label = labelTag.value.toString(Charsets.UTF_8).trim()
                Log.d(TAG, "[probeSingleRid] Found label: \"$label\" (Tag ${labelTag.tag})")
            } else {
                Log.d(TAG, "[probeSingleRid] No label found in FCI")
            }

            val priTag = findTagRecursive(fci, "87")
            val priority = if (priTag != null && priTag.value.isNotEmpty()) extractPriority(priTag.value) else 0
            Log.d(TAG, "[probeSingleRid] Priority: $priority")

            // Check if this is a known RID
            val knownBrand = AidDatabase.lookupByRid(rid)
            val isNewRid = knownBrand == null
            Log.d(TAG, "[probeSingleRid] RID=$rid known=${knownBrand != null}, isNewRid=$isNewRid")

            if (isNewRid) {
                // Use the application label as the brand name for newly discovered RIDs.
                val discoveredLabel = label.ifBlank { "Unknown" }
                Log.d(TAG, "[probeSingleRid] NEW RID DISCOVERED: RID=$rid, AID=$aid, label=\"$discoveredLabel\"")
                return DiscoveredApp(aid, discoveredLabel, priority, isNewRid = true, discoveredLabel = discoveredLabel)
            } else {
                // Known RID.
                if (label.isBlank()) {
                    label = knownBrand.name
                    Log.d(TAG, "[probeSingleRid] Using brand name as label: \"$label\"")
                }
                Log.d(TAG, "[probeSingleRid] Known RID: RID=$rid, AID=$aid, label=\"$label\"")
                return DiscoveredApp(aid, label, priority)
            }
        } catch (e: Exception) {
            Log.e(TAG, "[probeSingleRid] Error probing RID=$rid: ${e.javaClass.simpleName}: ${e.message}")
            return null
        }
    }

    /**
     * @brief Read full application data using the correct app-specific flow.
     * @param isoDep Connected IsoDep technology.
     * @param app Application metadata discovered earlier.
     * @return Parsed payment application, or null when reading fails.
     */
    private fun readAppData(isoDep: IsoDep, app: DiscoveredApp): PaymentApplication? {
        Log.d(TAG, "[readAppData] === Reading app data for AID=${app.aid} ===")
        
        // Check whether this is a non-EMV application.
        // Use lookupByAid for accurate detection with aidPrefix matching.
        val brandInfo = AidDatabase.lookupByAid(app.aid)
        val isNonEmv = brandInfo?.category == AppCategory.NON_EMV
        
        if (isNonEmv) {
            Log.d(TAG, "[readAppData] Non-EMV application detected (brand: ${brandInfo.name}), using specialized reader")
            return readNonEmvApp(isoDep, app, brandInfo)
        }
        
        // Standard EMV flow.
        return readStandardEmvApp(isoDep, app)
    }

    /**
     * @brief Read a configured non-EMV payment or transit application.
     * @param isoDep Connected IsoDep technology.
     * @param app Application metadata discovered earlier.
     * @param brandInfo Static or dynamic metadata describing extraction rules.
     * @return Parsed non-EMV application, or null when reading fails.
     */
    private fun readNonEmvApp(isoDep: IsoDep, app: DiscoveredApp, brandInfo: AidDatabase.BrandInfo): NonEmvApp? {
        Log.d(TAG, "[readNonEmvApp] === Reading non-EMV app: AID=${app.aid} ===")
        try {
            // Step 1: SELECT the application.
            val aidBytes = app.aid.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            Log.d(TAG, "[readNonEmvApp] Step 1: SELECT AID=${app.aid}")
            val selectCmd = buildApdu(0x00, 0xA4, 0x04, 0x00, aidBytes)
            Log.d(TAG, "[readNonEmvApp] SELECT command: ${selectCmd.joinToString("") { "%02X".format(it) }}")
            val selectResp = isoDep.transceive(selectCmd)
            Log.d(TAG, "[readNonEmvApp] SELECT response (${selectResp.size} bytes): ${selectResp.joinToString("") { "%02X".format(it) }}")

            if (!isSuccess(selectResp)) {
                val sw = if (selectResp.size >= 2) "%04X".format(((selectResp[selectResp.size-2].toInt() and 0xFF) shl 8) or (selectResp[selectResp.size-1].toInt() and 0xFF)) else "N/A"
                Log.w(TAG, "[readNonEmvApp] SELECT failed with SW=$sw")
                return null
            }
            Log.d(TAG, "[readNonEmvApp] SELECT successful (SW=9000)")

            val fciData = selectResp.dropLast(2).toByteArray()
            val fci = parseTlv(fciData)
            
            // Step 2: Extract label.
            var label = app.label
            val prefName = findTagRecursive(fci, "9F12")
            if (prefName != null && prefName.value.isNotEmpty()) {
                val l = prefName.value.toString(Charsets.UTF_8).trim()
                if (l.isNotBlank()) label = l
            } else {
                val labTag = findTagRecursive(fci, "50")
                if (labTag != null && labTag.value.isNotEmpty() && !labTag.value.all { it == 0.toByte() }) {
                    val l = labTag.value.toString(Charsets.UTF_8).trim()
                    if (l.isNotBlank()) label = l
                }
            }
            Log.d(TAG, "[readNonEmvApp] Label: \"$label\"")

            // Step 3: Extract priority.
            var priority = app.priority
            if (priority == 0) {
                val priTag = findTagRecursive(fci, "87")
                if (priTag != null && priTag.value.isNotEmpty()) {
                    priority = extractPriority(priTag.value)
                }
            }

            // Step 4: Try to extract card number from the configured tag.
            var cardNumber = ""
            val cardNumberTag = brandInfo.cardNumberTag
            if (cardNumberTag != null) {
                Log.d(TAG, "[readNonEmvApp] Trying to extract card number from Tag $cardNumberTag")
                val tagData = findTagRecursive(fci, cardNumberTag)
                if (tagData != null && tagData.value.size >= 10) {
                    Log.d(TAG, "[readNonEmvApp] Tag $cardNumberTag found (${tagData.value.size} bytes): ${tagData.valueHex}")
                    val offset = brandInfo.cardNumberOffset ?: 0
                    cardNumber = panFromTag9F0C(tagData.value, offset) ?: ""
                    if (cardNumber.isNotBlank()) {
                        Log.d(TAG, "[readNonEmvApp] Card number extracted: ${cardNumber.take(6)}****${cardNumber.takeLast(4)}")
                    } else {
                        Log.d(TAG, "[readNonEmvApp] Could not extract card number")
                    }
                } else {
                    Log.d(TAG, "[readNonEmvApp] Tag $cardNumberTag not found or too short")
                }
            }

            // Step 5: Collect raw data.
            val rawData = mutableMapOf<String, String>()
            for (entry in fci) {
                rawData[entry.tag] = entry.valueHex
            }
            Log.d(TAG, "[readNonEmvApp] Collected ${rawData.size} raw data entries")

            // Step 6: Get the hasExpiry configuration.
            val hasExpiry = brandInfo.hasExpiry
            Log.d(TAG, "[readNonEmvApp] hasExpiry: $hasExpiry")

            Log.d(TAG, "[readNonEmvApp] === SUCCESS: AID=${app.aid} ===")
            return NonEmvApp(
                aid = app.aid,
                label = label,
                priority = priority,
                cardNumber = cardNumber,
                hasExpiry = hasExpiry,
                rawData = rawData
            )
        } catch (e: Exception) {
            Log.e(TAG, "[readNonEmvApp] ERROR for AID=${app.aid}: ${e.javaClass.simpleName}: ${e.message}", e)
            return null
        }
    }

    /**
     * @brief Read a standard EMV application with SELECT, GPO, and records.
     * @param isoDep Connected IsoDep technology.
     * @param app Application metadata discovered earlier.
     * @return Parsed standard EMV application, or null when reading fails.
     */
    private fun readStandardEmvApp(isoDep: IsoDep, app: DiscoveredApp): StandardEmvApp? {
        Log.d(TAG, "[readStandardEmvApp] ========================================")
        Log.d(TAG, "[readStandardEmvApp] === Reading standard EMV app ===")
        Log.d(TAG, "[readStandardEmvApp] AID: ${app.aid}")
        Log.d(TAG, "[readStandardEmvApp] Label: ${app.label}")
        Log.d(TAG, "[readStandardEmvApp] Priority: ${app.priority}")
        Log.d(TAG, "[readStandardEmvApp] isNewRid: ${app.isNewRid}")
        Log.d(TAG, "[readStandardEmvApp] ========================================")
        try {
            // Step 1: SELECT the application
            // Try different SELECT modes, AID lengths, CLA values, and with/without Le
            var selectResp: ByteArray? = null
            var selectedAid = app.aid
            
            // Build list of AID variants to try
            val aidToTry = mutableListOf<String>()
            var currentAid = app.aid
            while (currentAid.length >= 10) { // At least 5 bytes (RID)
                aidToTry.add(currentAid)
                currentAid = currentAid.dropLast(2) // Remove last byte
            }
            
            // SELECT modes to try: P1=0x04 (by DF name), P1=0x00 (by file ID), P1=0x08 (by DF name with FCI)
            val selectModes = listOf(0x04, 0x00, 0x08)
            // CLA values to try
            val claValues = listOf(0x00, 0x80)
            // With and without Le
            val leOptions = listOf(false, true)
            
            Log.d(TAG, "[readStandardEmvApp] Will try ${aidToTry.size} AID variants, ${selectModes.size} SELECT modes, ${claValues.size} CLA values, ${leOptions.size} Le options")
            
            for (cla in claValues) {
                if (selectResp != null) break
                for (p1 in selectModes) {
                    if (selectResp != null) break
                    for (withLe in leOptions) {
                        if (selectResp != null) break
                        for ((index, aid) in aidToTry.withIndex()) {
                            val aidBytes = aid.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                            Log.d(TAG, "[readStandardEmvApp] Step 1: SELECT AID=$aid (${aidBytes.size} bytes), CLA=0x${"%02X".format(cla)}, P1=0x${"%02X".format(p1)}, Le=${if (withLe) "00" else "none"}")
                            
                            // Build APDU with or without Le
                            val selectCmd = if (withLe) {
                                buildApduWithLe(cla, 0xA4, p1, 0x00, aidBytes)
                            } else {
                                buildApdu(cla, 0xA4, p1, 0x00, aidBytes)
                            }
                            
                            Log.d(TAG, "[readStandardEmvApp] SELECT command: ${selectCmd.joinToString("") { "%02X".format(it) }}")
                            val resp = isoDep.transceive(selectCmd)
                            Log.d(TAG, "[readStandardEmvApp] SELECT response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")
                            
                            if (isSuccess(resp)) {
                                selectResp = resp
                                selectedAid = aid
                                lastSelectSw = 0x9000
                                Log.d(TAG, "[readStandardEmvApp] SELECT successful with AID=$aid, CLA=0x${"%02X".format(cla)}, P1=0x${"%02X".format(p1)}, Le=${if (withLe) "00" else "none"}")
                                break
                            } else {
                                val sw = if (resp.size >= 2) ((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF) else 0
                                lastSelectSw = sw
                                Log.d(TAG, "[readStandardEmvApp] SELECT failed with SW=${"%04X".format(sw)}")
                            }
                        }
                    }
                }
            }
            
            if (selectResp == null) {
                Log.w(TAG, "[readStandardEmvApp] All SELECT attempts failed, trying direct GPO without SELECT...")
                
                // Some cards (like certain Mastercard) require GPO before SELECT works
                // Try sending GPO directly with the AID from PPSE
                val aidBytes = app.aid.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val pdolData = byteArrayOf(0x00) // Minimal PDOL data
                val gpoCmdData = byteArrayOf(0x83.toByte(), pdolData.size.toByte()) + pdolData
                val gpoCmd = buildApdu(0x80, 0xA8, 0x00, 0x00, gpoCmdData)
                Log.d(TAG, "[readStandardEmvApp] Direct GPO command: ${gpoCmd.joinToString("") { "%02X".format(it) }}")
                val gpoResp = isoDep.transceive(gpoCmd)
                Log.d(TAG, "[readStandardEmvApp] Direct GPO response (${gpoResp.size} bytes): ${gpoResp.joinToString("") { "%02X".format(it) }}")
                
                if (isSuccess(gpoResp)) {
                    Log.d(TAG, "[readStandardEmvApp] Direct GPO successful, trying SELECT again...")
                    // Try SELECT again after GPO
                    for (withLe in leOptions) {
                        if (selectResp != null) break
                        val selectCmd = if (withLe) {
                            buildApduWithLe(0x00, 0xA4, 0x04, 0x00, aidBytes)
                        } else {
                            buildApdu(0x00, 0xA4, 0x04, 0x00, aidBytes)
                        }
                        Log.d(TAG, "[readStandardEmvApp] SELECT command: ${selectCmd.joinToString("") { "%02X".format(it) }}")
                        val resp = isoDep.transceive(selectCmd)
                        Log.d(TAG, "[readStandardEmvApp] SELECT response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")
                        if (isSuccess(resp)) {
                            selectResp = resp
                            selectedAid = app.aid
                            Log.d(TAG, "[readStandardEmvApp] SELECT successful after GPO")
                        }
                    }
                } else {
                    val sw = if (gpoResp.size >= 2) "%04X".format(((gpoResp[gpoResp.size-2].toInt() and 0xFF) shl 8) or (gpoResp[gpoResp.size-1].toInt() and 0xFF)) else "N/A"
                    Log.d(TAG, "[readStandardEmvApp] Direct GPO failed with SW=$sw")
                }
            }
            
            // If still no SELECT response, try to read records directly without SELECT
            if (selectResp == null) {
                Log.w(TAG, "[readStandardEmvApp] All SELECT and GPO attempts failed, trying direct READ RECORD...")
                
                // Try to read records directly (some cards allow this)
                val rec = readRecords(isoDep)
                if (rec.first != null) {
                    Log.d(TAG, "[readStandardEmvApp] Direct READ RECORD successful!")
                    
                    // Create a minimal StandardEmvApp with the data we got
                    return StandardEmvApp(
                        aid = app.aid,
                        label = app.label,
                        priority = app.priority,
                        cardNumber = rec.first ?: "",
                        expiryDate = rec.second ?: "0000",
                        transactionCount = -1,
                        rawData = emptyMap()
                    )
                }
                
                Log.w(TAG, "[readStandardEmvApp] FAILED: All attempts failed")
                return null
            }
            
            val fciData = selectResp.dropLast(2).toByteArray()
            Log.d(TAG, "[readStandardEmvApp] FCI data (${fciData.size} bytes): ${fciData.joinToString("") { "%02X".format(it) }}")

            // Step 2: Extract label from SELECT response (Tag 9F12 > Tag 50)
            Log.d(TAG, "[readStandardEmvApp] Step 2: Extracting label from FCI...")
            var label = app.label
            val fci = parseTlv(fciData)
            Log.d(TAG, "[readStandardEmvApp] FCI contains ${fci.size} TLV entries: ${fci.map { "${it.tag}(${it.length}B)" }}")

            val prefName = findTagRecursive(fci, "9F12")
            if (prefName != null && prefName.value.isNotEmpty()) {
                val l = prefName.value.toString(Charsets.UTF_8).trim()
                if (l.isNotBlank()) {
                    label = l
                    Log.d(TAG, "[readStandardEmvApp] Found Preferred Name (Tag 9F12): \"$label\"")
                }
            } else {
                val labTag = findTagRecursive(fci, "50")
                if (labTag != null && labTag.value.isNotEmpty() && !labTag.value.all { it == 0.toByte() }) {
                    val l = labTag.value.toString(Charsets.UTF_8).trim()
                    if (l.isNotBlank()) {
                        label = l
                        Log.d(TAG, "[readStandardEmvApp] Found Application Label (Tag 50): \"$label\"")
                    }
                } else {
                    Log.d(TAG, "[readStandardEmvApp] No label found in SELECT response, using: \"$label\"")
                }
            }

            // Step 3: Try GPO (GET PROCESSING OPTIONS)
            Log.d(TAG, "[readStandardEmvApp] Step 3: Extracting PDOL and sending GPO...")
            val pdol = extractPdol(fciData)
            if (pdol != null) {
                Log.d(TAG, "[readStandardEmvApp] PDOL found (${pdol.size} bytes): ${pdol.joinToString("") { "%02X".format(it) }}")
                // Parse PDOL tags
                var pdolOffset = 0
                while (pdolOffset < pdol.size) {
                    val tagSize = if ((pdol[pdolOffset].toInt() and 0x1F) == 0x1F) 2 else 1
                    if (pdolOffset + tagSize >= pdol.size) break
                    val tag = pdol.sliceArray(pdolOffset until pdolOffset + tagSize).joinToString("") { "%02X".format(it) }
                    val length = pdol[pdolOffset + tagSize].toInt() and 0xFF
                    Log.d(TAG, "[readStandardEmvApp] PDOL tag: $tag, length: $length")
                    pdolOffset += tagSize + 1
                }
            } else {
                Log.d(TAG, "[readStandardEmvApp] No PDOL found")
            }

            Log.d(TAG, "[readStandardEmvApp] Sending GPO (format 1 - P1=0x00)...")
            var gpoData = gpo(isoDep, pdol)
            if (gpoData != null) {
                Log.d(TAG, "[readStandardEmvApp] GPO successful (${gpoData.size} bytes): ${gpoData.joinToString("") { "%02X".format(it) }}")
                // Parse GPO response
                val gpoEntries = parseTlv(gpoData)
                Log.d(TAG, "[readStandardEmvApp] GPO response contains ${gpoEntries.size} TLV entries: ${gpoEntries.map { "${it.tag}(${it.length}B)" }}")
            } else {
                Log.d(TAG, "[readStandardEmvApp] GPO (format 1) failed, trying GPO (format 2 - P1=0x02)...")
                gpoData = gpoPartial(isoDep, pdol)
                if (gpoData != null) {
                    Log.d(TAG, "[readStandardEmvApp] GPO (format 2) successful (${gpoData.size} bytes): ${gpoData.joinToString("") { "%02X".format(it) }}")
                } else {
                    Log.w(TAG, "[readStandardEmvApp] Both GPO formats failed")
                }
            }

            // Step 4: Try to extract PAN from GPO response
            Log.d(TAG, "[readStandardEmvApp] Step 4: Extracting PAN from GPO response...")
            var cardNumber: String? = null
            var expiryDate: String? = null

            if (gpoData != null) {
                val gpoEntries = parseTlv(gpoData)
                Log.d(TAG, "[readStandardEmvApp] GPO response contains ${gpoEntries.size} TLV entries")

                // Parse AFL (Application File Locator) from GPO response
                val aflTag = findTagRecursive(gpoEntries, "94")
                if (aflTag != null) {
                    Log.d(TAG, "[readStandardEmvApp] Found AFL (Tag 94): ${aflTag.valueHex}")
                    val aflEntries = parseAfl(aflTag.value)
                    Log.d(TAG, "[readStandardEmvApp] AFL contains ${aflEntries.size} entry/entries")
                    
                    // Read records based on AFL
                    for (entry in aflEntries) {
                        Log.d(TAG, "[readStandardEmvApp] Reading AFL entry: SFI=${entry.sfi}, records ${entry.firstRecord}-${entry.lastRecord}")
                        for (record in entry.firstRecord..entry.lastRecord) {
                            val p2 = (entry.sfi shl 3) or 0x04
                            val readCmd = buildApdu(0x00, 0xB2, record, p2, byteArrayOf())
                            Log.d(TAG, "[readStandardEmvApp] READ RECORD SFI=${entry.sfi}, record=$record: ${readCmd.joinToString("") { "%02X".format(it) }}")
                            try {
                                val readResp = isoDep.transceive(readCmd)
                                Log.d(TAG, "[readStandardEmvApp] READ RECORD response (${readResp.size} bytes): ${readResp.joinToString("") { "%02X".format(it) }}")
                                
                                if (isSuccess(readResp)) {
                                    val recordData = parseTlv(readResp.dropLast(2).toByteArray())
                                    
                                    // Try to find PAN in record
                                    if (cardNumber == null) {
                                        val track2 = findTagRecursive(recordData, "57")
                                        if (track2 != null) {
                                            Log.d(TAG, "[readStandardEmvApp] Found Track 2 Data (Tag 57): ${track2.valueHex}")
                                            cardNumber = panFromTrack2(track2.value)
                                            expiryDate = expiryFromTrack2(track2.value)
                                            if (cardNumber != null) {
                                                Log.d(TAG, "[readStandardEmvApp] PAN from Track 2: ${cardNumber.take(6)}****${cardNumber.takeLast(4)}")
                                            }
                                        }
                                    }
                                    if (cardNumber == null) {
                                        val panTag = findTagRecursive(recordData, "5A")
                                        if (panTag != null) {
                                            Log.d(TAG, "[readStandardEmvApp] Found PAN (Tag 5A): ${panTag.valueHex}")
                                            cardNumber = panFromTag5A(panTag.value)
                                            if (cardNumber != null) {
                                                Log.d(TAG, "[readStandardEmvApp] PAN from Tag 5A: ${cardNumber.take(6)}****${cardNumber.takeLast(4)}")
                                            }
                                        }
                                    }
                                    if (expiryDate == null) {
                                        val expTag = findTagRecursive(recordData, "5F24")
                                        if (expTag != null) {
                                            expiryDate = expTag.valueHex
                                            Log.d(TAG, "[readStandardEmvApp] Found expiry (Tag 5F24): $expiryDate")
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "[readStandardEmvApp] Error reading record: ${e.message}")
                            }
                        }
                    }
                } else {
                    Log.d(TAG, "[readStandardEmvApp] No AFL found in GPO response")
                    
                    // Try to find Track 2 directly in GPO response
                    val track2 = findTagRecursive(gpoEntries, "57")
                    if (track2 != null) {
                        Log.d(TAG, "[readStandardEmvApp] Found Track 2 Data (Tag 57): ${track2.valueHex}")
                        cardNumber = panFromTrack2(track2.value)
                        expiryDate = expiryFromTrack2(track2.value)
                        if (cardNumber != null) {
                            Log.d(TAG, "[readStandardEmvApp] PAN from Track 2: ${cardNumber.take(6)}****${cardNumber.takeLast(4)}")
                        }
                    }
                }
            } else {
                Log.d(TAG, "[readStandardEmvApp] No GPO data available for PAN extraction")
            }

            // Step 5: Fallback - READ RECORD
            if (cardNumber == null) {
                Log.d(TAG, "[readStandardEmvApp] Step 5: PAN not found in GPO, trying READ RECORD fallback...")
                val rec = readRecords(isoDep)
                cardNumber = rec.first
                expiryDate = rec.second
                if (cardNumber != null) {
                    Log.d(TAG, "[readStandardEmvApp] PAN from READ RECORD: ${cardNumber.take(6)}****${cardNumber.takeLast(4)}")
                } else {
                    Log.w(TAG, "[readStandardEmvApp] No PAN found in READ RECORD either")
                }
            }

            // Step 6: Get ATC (Application Transaction Counter)
            Log.d(TAG, "[readStandardEmvApp] Step 6: Reading ATC...")
            val atc = readAtc(isoDep)
            Log.d(TAG, "[readStandardEmvApp] ATC: $atc")

            // Step 7: Get priority from SELECT response if not yet set
            var priority = app.priority
            if (priority == 0) {
                val priTag = findTagRecursive(fci, "87")
                if (priTag != null && priTag.value.isNotEmpty()) {
                    priority = extractPriority(priTag.value)
                    Log.d(TAG, "[readStandardEmvApp] Priority from SELECT response: $priority")
                }
            }

            // Step 8: Collect raw data
            val rawData = mutableMapOf<String, String>()
            for (entry in fci) {
                rawData[entry.tag] = entry.valueHex
            }
            if (gpoData != null) {
                val gpoEntries = parseTlv(gpoData)
                for (entry in gpoEntries) {
                    rawData["GPO_${entry.tag}"] = entry.valueHex
                }
            }
            Log.d(TAG, "[readStandardEmvApp] Collected ${rawData.size} raw data entries")

            Log.d(TAG, "[readStandardEmvApp] ========================================")
            Log.d(TAG, "[readStandardEmvApp] === SUCCESS: AID=$selectedAid ===")
            Log.d(TAG, "[readStandardEmvApp] Selected AID: $selectedAid")
            Log.d(TAG, "[readStandardEmvApp] Label: \"$label\"")
            Log.d(TAG, "[readStandardEmvApp] Priority: $priority")
            if (cardNumber != null) {
                Log.d(TAG, "[readStandardEmvApp] PAN: ${cardNumber.take(6)}****${cardNumber.takeLast(4)}")
            } else {
                Log.d(TAG, "[readStandardEmvApp] PAN: N/A (app exists but no card data)")
            }
            Log.d(TAG, "[readStandardEmvApp] Expiry: $expiryDate")
            Log.d(TAG, "[readStandardEmvApp] ATC: $atc")
            Log.d(TAG, "[readStandardEmvApp] Raw data entries: ${rawData.size}")
            Log.d(TAG, "[readStandardEmvApp] ========================================")

            return StandardEmvApp(
                aid = selectedAid,
                label = label,
                priority = priority,
                cardNumber = cardNumber ?: "",
                expiryDate = expiryDate ?: "0000",
                transactionCount = atc,
                rawData = rawData
            )
        } catch (e: Exception) {
            Log.e(TAG, "[readStandardEmvApp] ERROR for AID=${app.aid}: ${e.javaClass.simpleName}: ${e.message}", e)
            return null
        }
    }

    /**
     * @brief Read the Application Transaction Counter with GET DATA.
     * @param isoDep Connected IsoDep technology.
     * @return ATC value, or -1 when unavailable.
     */
    private fun readAtc(isoDep: IsoDep): Int {
        Log.d(TAG, "[readAtc] Reading Application Transaction Counter (Tag 9F36)...")
        return try {
            val cmd = buildApdu(0x80, 0xCA, 0x9F, 0x36, byteArrayOf())
            Log.d(TAG, "[readAtc] GET DATA command: ${cmd.joinToString("") { "%02X".format(it) }}")
            val resp = isoDep.transceive(cmd)
            Log.d(TAG, "[readAtc] Response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")

            if (isSuccess(resp) && resp.size >= 4) {
                val entries = parseTlv(resp.dropLast(2).toByteArray())
                val atcEntry = findTag(entries, "9F36")
                if (atcEntry != null && atcEntry.value.size >= 2) {
                    val atc = ((atcEntry.value[0].toInt() and 0xFF) shl 8) or (atcEntry.value[1].toInt() and 0xFF)
                    Log.d(TAG, "[readAtc] ATC value: $atc")
                    atc
                } else {
                    Log.w(TAG, "[readAtc] Tag 9F36 not found or invalid in response")
                    -1
                }
            } else {
                val sw = if (resp.size >= 2) "%04X".format(((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF)) else "N/A"
                Log.w(TAG, "[readAtc] GET DATA failed with SW=$sw")
                -1
            }
        } catch (e: Exception) {
            Log.e(TAG, "[readAtc] Error: ${e.javaClass.simpleName}: ${e.message}")
            -1
        }
    }

    /**
     * @brief Send a standard GET PROCESSING OPTIONS command.
     * @param isoDep Connected IsoDep technology.
     * @param pdolTemplate Optional PDOL template from the SELECT response.
     * @return GPO response data without status word, or null on failure.
     */
    private fun gpo(isoDep: IsoDep, pdolTemplate: ByteArray?): ByteArray? {
        Log.d(TAG, "[gpo] Sending GPO (format 1 - P1=0x00)...")
        val pdolData = if (pdolTemplate != null && pdolTemplate.isNotEmpty()) buildPdolData(pdolTemplate) else byteArrayOf()
        Log.d(TAG, "[gpo] PDOL data (${pdolData.size} bytes): ${pdolData.joinToString("") { "%02X".format(it) }}")
        val cmdData = byteArrayOf(0x83.toByte(), pdolData.size.toByte()) + pdolData
        Log.d(TAG, "[gpo] GPO command data: ${cmdData.joinToString("") { "%02X".format(it) }}")

        return try {
            val cmd = buildApdu(0x80, 0xA8, 0x00, 0x00, cmdData)
            Log.d(TAG, "[gpo] Full GPO command: ${cmd.joinToString("") { "%02X".format(it) }}")
            val resp = isoDep.transceive(cmd)
            Log.d(TAG, "[gpo] GPO response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")

            if (isSuccess(resp)) {
                val data = resp.dropLast(2).toByteArray()
                lastGpoSw = 0x9000
                Log.d(TAG, "[gpo] GPO successful, data (${data.size} bytes)")
                data
            } else {
                val sw = if (resp.size >= 2) ((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF) else 0
                lastGpoSw = sw
                Log.w(TAG, "[gpo] GPO failed with SW=${"%04X".format(sw)}")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "[gpo] Error: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    /**
     * @brief Send alternate partial GET PROCESSING OPTIONS command.
     * @param isoDep Connected IsoDep technology.
     * @param pdolTemplate Optional PDOL template from the SELECT response.
     * @return GPO response data without status word, or null on failure.
     */
    private fun gpoPartial(isoDep: IsoDep, pdolTemplate: ByteArray?): ByteArray? {
        Log.d(TAG, "[gpoPartial] Sending GPO (format 2 - P1=0x02, partial)...")
        val pdolData = if (pdolTemplate != null && pdolTemplate.isNotEmpty()) buildPdolData(pdolTemplate) else byteArrayOf()
        Log.d(TAG, "[gpoPartial] PDOL data (${pdolData.size} bytes): ${pdolData.joinToString("") { "%02X".format(it) }}")
        val cmdData = byteArrayOf(0x83.toByte(), pdolData.size.toByte()) + pdolData
        Log.d(TAG, "[gpoPartial] GPO command data: ${cmdData.joinToString("") { "%02X".format(it) }}")

        return try {
            val cmd = buildApdu(0x80, 0xA8, 0x00, 0x02, cmdData)
            Log.d(TAG, "[gpoPartial] Full GPO command: ${cmd.joinToString("") { "%02X".format(it) }}")
            val resp = isoDep.transceive(cmd)
            Log.d(TAG, "[gpoPartial] GPO response (${resp.size} bytes): ${resp.joinToString("") { "%02X".format(it) }}")

            if (isSuccess(resp)) {
                val data = resp.dropLast(2).toByteArray()
                lastGpoSw = 0x9000
                Log.d(TAG, "[gpoPartial] GPO successful, data (${data.size} bytes)")
                data
            } else {
                val sw = if (resp.size >= 2) ((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF) else 0
                lastGpoSw = sw
                Log.w(TAG, "[gpoPartial] GPO failed with SW=${"%04X".format(sw)}")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "[gpoPartial] Error: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    /**
     * @brief Brute-force common SFI and record ranges for EMV records.
     * @param isoDep Connected IsoDep technology.
     * @return Triple of PAN, expiry date, and holder name.
     */
    private fun readRecords(isoDep: IsoDep): Triple<String?, String?, String> {
        Log.d(TAG, "[readRecords] Starting READ RECORD scan (SFI 1-4, records 1-10)...")
        var cardNumber: String? = null
        var expiryDate: String? = null
        var holderName = ""
        var recordsRead = 0
        var recordsSuccess = 0

        for (sfi in 1..4) {
            for (record in 1..10) {
                try {
                    val p2 = (sfi shl 3) or 0x04
                    val cmd = buildApdu(0x00, 0xB2, record, p2, byteArrayOf())
                    Log.v(TAG, "[readRecords] READ RECORD SFI=$sfi, record=$record: ${cmd.joinToString("") { "%02X".format(it) }}")
                    val resp = isoDep.transceive(cmd)
                    recordsRead++

                    if (!isSuccess(resp)) {
                        val sw = if (resp.size >= 2) ((resp[resp.size-2].toInt() and 0xFF) shl 8) or (resp[resp.size-1].toInt() and 0xFF) else 0
                        lastReadRecordSw = sw
                        Log.v(TAG, "[readRecords] SFI=$sfi, record=$record: Failed with SW=${"%04X".format(sw)}")
                        continue
                    }
                    lastReadRecordSw = 0x9000
                    recordsSuccess++
                    Log.d(TAG, "[readRecords] SFI=$sfi, record=$record: Success (${resp.size} bytes)")

                    val entries = parseTlv(resp.dropLast(2).toByteArray())
                    Log.d(TAG, "[readRecords] SFI=$sfi, record=$record: Contains ${entries.size} TLV entries: ${entries.map { it.tag }}")

                    if (cardNumber == null) {
                        val pan = findTagRecursive(entries, "5A")
                        if (pan != null) {
                            cardNumber = panFromTag5A(pan.value)
                            Log.d(TAG, "[readRecords] Found PAN (Tag 5A): ${cardNumber?.take(6)}****${cardNumber?.takeLast(4)}")
                        }
                    }
                    if (cardNumber == null) {
                        val track2 = findTagRecursive(entries, "57")
                        if (track2 != null) {
                            cardNumber = panFromTrack2(track2.value)
                            Log.d(TAG, "[readRecords] Found PAN from Track 2 (Tag 57): ${cardNumber?.take(6)}****${cardNumber?.takeLast(4)}")
                            if (expiryDate == null) {
                                expiryDate = expiryFromTrack2(track2.value)
                                Log.d(TAG, "[readRecords] Found expiry from Track 2: $expiryDate")
                            }
                        }
                    }
                    if (expiryDate == null) {
                        val exp = findTagRecursive(entries, "5F24")
                        if (exp != null) {
                            expiryDate = exp.valueHex
                            Log.d(TAG, "[readRecords] Found expiry (Tag 5F24): $expiryDate")
                        }
                    }
                    if (holderName.isEmpty()) {
                        val name = findTagRecursive(entries, "5F20")
                        if (name != null) {
                            holderName = name.value.toString(Charsets.US_ASCII).trim()
                            Log.d(TAG, "[readRecords] Found holder name (Tag 5F20): \"$holderName\"")
                        }
                    }
                    if (cardNumber != null) {
                        Log.d(TAG, "[readRecords] PAN found, stopping scan")
                        break
                    }
                } catch (e: Exception) {
                    Log.v(TAG, "[readRecords] SFI=$sfi, record=$record: Exception: ${e.message}")
                }
            }
            if (cardNumber != null) break
        }
        Log.d(TAG, "[readRecords] Complete: Read $recordsRead records, $recordsSuccess successful")
        Log.d(TAG, "[readRecords] Result: PAN=${cardNumber?.take(6)}****${cardNumber?.takeLast(4)}, expiry=$expiryDate, holder=\"$holderName\"")
        return Triple(cardNumber, expiryDate, holderName)
    }

    // Helper methods for APDUs, TLV parsing, and field extraction.

    /**
     * @brief Validate that an AID has a non-empty application suffix.
     * @param aid Hexadecimal AID string.
     * @return True when the AID looks usable for selection.
     */
    private fun isValidAid(aid: String): Boolean {
        if (aid.length < 10) return false
        val suffix = aid.substring(10)
        return suffix.isNotEmpty() && !suffix.all { it == '0' }
    }

    /**
     * @brief Extract DF Name (Tag 84) from FCI data.
     * @param fciData FCI bytes returned by SELECT.
     * @return DF Name as a hexadecimal AID string, or null.
     */
    private fun extractDfName(fciData: ByteArray): String? {
        val entries = parseTlv(fciData)
        // Try inside FCI Template (6F).
        val fciTemplate = findTag(entries, "6F")
        if (fciTemplate != null) {
            val fciContent = parseTlv(fciTemplate.value)
            val df = findTag(fciContent, "84")
            if (df != null && df.value.isNotEmpty()) return df.valueHex
        }
        // Try the top level.
        val df = findTag(entries, "84")
        if (df != null && df.value.isNotEmpty()) return df.valueHex
        return null
    }

    /**
     * @brief Extract PDOL (Tag 9F38) from FCI data.
     * @param fciData FCI bytes returned by SELECT.
     * @return PDOL template bytes, or null when absent.
     */
    private fun extractPdol(fciData: ByteArray): ByteArray? {
        val entries = parseTlv(fciData)
        val fciTemplate = findTag(entries, "6F")
        if (fciTemplate != null) {
            val fciContent = parseTlv(fciTemplate.value)
            val proprietary = findTag(fciContent, "A5")
            val search = if (proprietary != null) parseTlv(proprietary.value) else fciContent
            val pdol = findTag(search, "9F38")
            if (pdol != null) return pdol.value
        }
        val pdol = findTag(entries, "9F38")
        return pdol?.value
    }

    /**
     * @brief Build zero-filled PDOL data matching a PDOL template.
     * @param pdolTemplate PDOL template bytes.
     * @return PDOL command data payload.
     */
    private fun buildPdolData(pdolTemplate: ByteArray): ByteArray {
        val data = mutableListOf<Byte>()
        var offset = 0
        while (offset < pdolTemplate.size) {
            val tagSize = if ((pdolTemplate[offset].toInt() and 0x1F) == 0x1F) 2 else 1
            if (offset + tagSize >= pdolTemplate.size) break
            val length = pdolTemplate[offset + tagSize].toInt() and 0xFF
            repeat(length) { data.add(0x00.toByte()) }
            offset += tagSize + 1
        }
        return data.toByteArray()
    }

    /**
     * @brief Extract recursive directory entries (Tag 61) from TLV data.
     * @param entries Parsed TLV entries.
     * @return All directory entries found.
     */
    private fun extractDirectoryEntries(entries: List<TlvEntry>): List<TlvEntry> {
        val result = mutableListOf<TlvEntry>()
        for (entry in entries) {
            if (entry.tag == "61") {
                result.add(entry)
            }
            val firstByte = entry.tag.substring(0, 2).toInt(16)
            if (firstByte and 0x20 != 0) {
                try {
                    result.addAll(extractDirectoryEntries(parseTlv(entry.value)))
                } catch (_: Exception) {}
            }
        }
        return result
    }

    /**
     * @brief Extract PAN from Track 2 equivalent data.
     * @param data Raw Track 2 equivalent bytes.
     * @return PAN string, or null when unavailable.
     */
    private fun panFromTrack2(data: ByteArray): String? {
        val hex = data.joinToString("") { "%02X".format(it) }
        val dIndex = hex.indexOf('D', ignoreCase = true)
        if (dIndex < 0) return null
        return hex.substring(0, dIndex)
    }

    /**
     * @brief Extract expiry from Track 2 equivalent data.
     * @param data Raw Track 2 equivalent bytes.
     * @return Expiry in MM/YY format, or null when unavailable.
     */
    private fun expiryFromTrack2(data: ByteArray): String? {
        val hex = data.joinToString("") { "%02X".format(it) }
        val dIndex = hex.indexOf('D', ignoreCase = true)
        if (dIndex < 0 || dIndex + 4 > hex.length) return null
        val yy = hex.substring(dIndex + 1, dIndex + 3)
        val mm = hex.substring(dIndex + 3, dIndex + 5)
        return "$mm/$yy"
    }

    /**
     * @brief Extract PAN from tag 5A bytes.
     * @param data Raw tag 5A value.
     * @return PAN string with F padding removed.
     */
    private fun panFromTag5A(data: ByteArray): String? {
        return data.joinToString("") { "%02X".format(it) }.replace("F", "").replace("f", "")
    }

    /**
     * @brief Extract PAN from Tag 9F0C for non-EMV apps like T-Union.
     * 
     * Tag 9F0C format for T-Union (example):
     * 02 00 29 00 FF FF FF FF 02 01 03 10 47 70 03 08 85 39 61 34 20 21 01 21 20 40 12 31 01 14
     *                                         ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
     *                                         BCD encoded PAN starting at offset 10
     *                                         03104770030885396134 -> 3104770030885396134 (remove leading 0)
     *
     * @param data Raw tag 9F0C value.
     * @param defaultOffset Preferred BCD PAN offset.
     * @return PAN string, or null when no valid PAN is found.
     */
    private fun panFromTag9F0C(data: ByteArray, defaultOffset: Int = 10): String? {
        if (data.size < 20) {
            Log.w(TAG, "[panFromTag9F0C] Data too short: ${data.size} bytes, need at least 20")
            return null
        }
        
        Log.d(TAG, "[panFromTag9F0C] Parsing ${data.size} bytes: ${data.joinToString("") { "%02X".format(it) }}")
        
        // Try the default offset first, then other common offsets.
        val offsetsToTry = mutableListOf(defaultOffset)
        for (offset in listOf(10, 8, 9, 11, 12)) {
            if (offset != defaultOffset) {
                offsetsToTry.add(offset)
            }
        }
        
        for (panStart in offsetsToTry) {
            if (panStart + 10 > data.size) continue
            
            val panBytes = data.sliceArray(panStart until panStart + 10)
            Log.d(TAG, "[panFromTag9F0C] Trying offset $panStart: ${panBytes.joinToString("") { "%02X".format(it) }}")
            
            // Convert BCD bytes to a decimal string.
            val panBuilder = StringBuilder()
            for (b in panBytes) {
                val high = (b.toInt() and 0xF0) shr 4
                val low = b.toInt() and 0x0F
                if (high in 0..9) panBuilder.append(high)
                if (low in 0..9) panBuilder.append(low)
            }
            
            var pan = panBuilder.toString()
            Log.d(TAG, "[panFromTag9F0C] Decoded PAN at offset $panStart: $pan (length=${pan.length})")
            
            // Remove leading zeros because BCD may produce one for a 19-digit PAN.
            while (pan.length > 13 && pan.startsWith("0")) {
                pan = pan.substring(1)
                Log.d(TAG, "[panFromTag9F0C] Removed leading zero: $pan (length=${pan.length})")
            }
            
            // Validate PAN length and digit content.
            if (pan.length in 13..19 && pan.all { it.isDigit() }) {
                Log.d(TAG, "[panFromTag9F0C] Valid PAN found at offset $panStart: ${pan.take(6)}****${pan.takeLast(4)}")
                return pan
            }
        }
        
        Log.w(TAG, "[panFromTag9F0C] Could not find valid PAN in data")
        return null
    }

    /**
     * @brief Parse AFL (Application File Locator) from GPO response.
     *
     * AFL format: 4 bytes per entry
     * - Byte 1: SFI (bits 7-3) | Record range indicator (bits 2-1)
     * - Byte 2: First record number
     * - Byte 3: Last record number
     * - Byte 4: Number of records for offline data authentication
     */
    private data class AflEntry(
        val sfi: Int,
        val firstRecord: Int,
        val lastRecord: Int,
        val offlineAuthRecords: Int
    )

    /**
     * @brief Parse AFL entries from raw AFL bytes.
     * @param data Raw AFL value.
     * @return Valid AFL entries.
     */
    private fun parseAfl(data: ByteArray): List<AflEntry> {
        val entries = mutableListOf<AflEntry>()
        var offset = 0
        while (offset + 3 < data.size) {
            val sfi = (data[offset].toInt() and 0xFF) shr 3
            val firstRecord = data[offset + 1].toInt() and 0xFF
            val lastRecord = data[offset + 2].toInt() and 0xFF
            val offlineAuthRecords = data[offset + 3].toInt() and 0xFF
            
            if (sfi in 1..31 && firstRecord in 1..255 && lastRecord >= firstRecord) {
                entries.add(AflEntry(sfi, firstRecord, lastRecord, offlineAuthRecords))
                Log.d(TAG, "[parseAfl] Entry: SFI=$sfi, records=$firstRecord-$lastRecord, offlineAuth=$offlineAuthRecords")
            }
            offset += 4
        }
        return entries
    }

    /**
     * @brief Extract application priority from Tag 87 bytes.
     * @param data Raw Tag 87 value.
     * @return Priority value, or 0 when not set.
     */
    private fun extractPriority(data: ByteArray): Int {
        if (data.isEmpty()) return 0
        val upper = (data[0].toInt() and 0xF0) shr 4
        val lower = data[0].toInt() and 0x0F
        return when {
            upper in 1..15 -> upper
            lower in 1..15 -> lower
            else -> 0
        }
    }

    /**
     * @brief Build a command APDU without Le.
     * @param cla CLA byte.
     * @param ins INS byte.
     * @param p1 P1 byte.
     * @param p2 P2 byte.
     * @param data Command data.
     * @return Encoded APDU bytes.
     */
    private fun buildApdu(cla: Int, ins: Int, p1: Int, p2: Int, data: ByteArray): ByteArray {
        val apdu = ByteArray(5 + data.size)
        apdu[0] = cla.toByte(); apdu[1] = ins.toByte()
        apdu[2] = p1.toByte(); apdu[3] = p2.toByte()
        apdu[4] = data.size.toByte()
        data.copyInto(apdu, 5)
        return apdu
    }

    /**
     * @brief Build a command APDU with Le set to 0x00.
     * @param cla CLA byte.
     * @param ins INS byte.
     * @param p1 P1 byte.
     * @param p2 P2 byte.
     * @param data Command data.
     * @return Encoded APDU bytes.
     */
    private fun buildApduWithLe(cla: Int, ins: Int, p1: Int, p2: Int, data: ByteArray): ByteArray {
        val apdu = ByteArray(6 + data.size)
        apdu[0] = cla.toByte(); apdu[1] = ins.toByte()
        apdu[2] = p1.toByte(); apdu[3] = p2.toByte()
        apdu[4] = data.size.toByte()
        data.copyInto(apdu, 5)
        apdu[5 + data.size] = 0x00.toByte() // Le is 0x00.
        return apdu
    }

    /**
     * @brief Check whether an APDU response ends with SW=9000.
     * @param resp Response APDU bytes.
     * @return True when the response status word indicates success.
     */
    private fun isSuccess(resp: ByteArray): Boolean {
        if (resp.size < 2) return false
        val sw = ((resp[resp.size - 2].toInt() and 0xFF) shl 8) or (resp[resp.size - 1].toInt() and 0xFF)
        return sw == SW_SUCCESS
    }

    /**
     * @brief Format an APDU status word for logs.
     * @return Four-digit hex status word, or N/A when unset.
     */
    private fun Int.toStatusWord(): String {
        return if (this == 0) "N/A" else "%04X".format(this)
    }

    // Inline TLV parser, kept local to avoid an external dependency.

    /**
     * @brief Parsed TLV entry used by the reader.
     * @param tag Hexadecimal tag.
     * @param length Value length in bytes.
     * @param value Raw value bytes.
     */
    data class TlvEntry(val tag: String, val length: Int, val value: ByteArray) {
        val valueHex: String get() = value.joinToString("") { "%02X".format(it) }
    }

    /**
     * @brief Parse BER-TLV bytes into top-level entries.
     * @param data Raw TLV bytes.
     * @return Parsed TLV entries.
     */
    private fun parseTlv(data: ByteArray): List<TlvEntry> {
        val entries = mutableListOf<TlvEntry>()
        var offset = 0
        while (offset < data.size) {
            try {
                val tag = parseTag(data, offset)
                offset += tag.length / 2
                if (offset >= data.size) break
                val (length, lenBytes) = parseLength(data, offset)
                offset += lenBytes
                if (offset + length > data.size) break
                val value = data.copyOfRange(offset, offset + length)
                offset += length
                entries.add(TlvEntry(tag, length, value))
            } catch (_: Exception) { break }
        }
        return entries
    }

    /**
     * @brief Parse a BER-TLV tag at the given offset.
     * @param data Raw TLV bytes.
     * @param offset Offset of the tag.
     * @return Uppercase hexadecimal tag string.
     */
    private fun parseTag(data: ByteArray, offset: Int): String {
        val first = data[offset].toInt() and 0xFF
        val sb = StringBuilder("%02X".format(first))
        if (first and 0x1F == 0x1F) {
            var i = offset + 1
            while (i < data.size) {
                val b = data[i].toInt() and 0xFF
                sb.append("%02X".format(b))
                i++
                if (b and 0x80 == 0) break
            }
        }
        return sb.toString()
    }

    /**
     * @brief Parse a BER-TLV length field at the given offset.
     * @param data Raw TLV bytes.
     * @param offset Offset of the length field.
     * @return Pair of value length and consumed length bytes.
     */
    private fun parseLength(data: ByteArray, offset: Int): Pair<Int, Int> {
        val first = data[offset].toInt() and 0xFF
        return when {
            first <= 0x7F -> Pair(first, 1)
            first == 0x81 -> Pair(data[offset + 1].toInt() and 0xFF, 2)
            first == 0x82 -> Pair(((data[offset + 1].toInt() and 0xFF) shl 8) or (data[offset + 2].toInt() and 0xFF), 3)
            else -> Pair(first, 1)
        }
    }

    /**
     * @brief Find a direct TLV child by tag.
     * @param entries Parsed TLV entries.
     * @param tag Tag to find.
     * @return Matching entry, or null.
     */
    private fun findTag(entries: List<TlvEntry>, tag: String): TlvEntry? {
        return entries.find { it.tag.equals(tag, ignoreCase = true) }
    }

    /**
     * @brief Recursively find a TLV entry by tag.
     * @param entries Parsed TLV entries.
     * @param tag Tag to find.
     * @return Matching entry, or null.
     */
    private fun findTagRecursive(entries: List<TlvEntry>, tag: String): TlvEntry? {
        for (entry in entries) {
            if (entry.tag.equals(tag, ignoreCase = true)) return entry
            val first = entry.tag.substring(0, 2).toInt(16)
            if (first and 0x20 != 0) {
                try {
                    val found = findTagRecursive(parseTlv(entry.value), tag)
                    if (found != null) return found
                } catch (_: Exception) {}
            }
        }
        return null
    }
}

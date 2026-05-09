/**
 * @file CardViewModel.kt
 * @brief ViewModel coordinating card reading, persistence, and UI state.
 *
 * Bridges NFC reader results, Room persistence, user preferences, brand
 * color settings, authentication state, and selected card UI state.
 */
package com.masterrebatebank.wallet.viewmodel

import android.app.Application
import android.content.Context
import android.nfc.Tag
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.masterrebatebank.wallet.R
import com.masterrebatebank.wallet.data.AppLanguage
import com.masterrebatebank.wallet.data.CreditCard
import com.masterrebatebank.wallet.data.BrandColorManager
import com.masterrebatebank.wallet.data.CreditCardDatabase
import com.masterrebatebank.wallet.data.DynamicBrandManager
import com.masterrebatebank.wallet.data.NonEmvApp
import com.masterrebatebank.wallet.data.PaymentApplication
import com.masterrebatebank.wallet.data.RidConfigManager
import com.masterrebatebank.wallet.data.StandardEmvApp
import com.masterrebatebank.wallet.data.UserPreferences
import com.masterrebatebank.wallet.nfc.AidDatabase
import com.masterrebatebank.wallet.nfc.NfcCardReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @brief UI state for an in-progress or completed NFC read.
 *
 * @param isReading Whether a card read is currently active.
 * @param error Error message to display when reading failed.
 * @param lastReadCard Card saved by the most recent successful read.
 */
data class NfcReadState(
    val isReading: Boolean = false,
    val error: String? = null,
    val lastReadCard: CreditCard? = null
)

/**
 * @brief Main ViewModel for card storage, NFC reads, and settings state.
 *
 * @param application Android application context supplied by the framework.
 */
class CardViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        private const val TAG = "CardViewModel"
    }

    private val database = CreditCardDatabase.getDatabase(application)
    private val cardDao = database.creditCardDao()
    private val nfcReader = NfcCardReader()
    private val userPreferences = UserPreferences(application)
    val brandColorManager = BrandColorManager(application)
    val dynamicBrandManager = DynamicBrandManager(application)

    val allKnownRids = brandColorManager.getAllKnownRids()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allDynamicBrands = dynamicBrandManager.getAllDynamicBrands()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            RidConfigManager.load(application)
            AidDatabase.load(application)
            AidDatabase.setDynamicBrandManager(dynamicBrandManager)
        }
    }

    val allCards = cardDao.getAllCards()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** @brief Whether biometric lock is enabled. */
    val isBiometricEnabled = userPreferences.isBiometricEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** @brief Currently selected app language code. */
    val languageCode = userPreferences.languageCode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    /**
     * @brief Set the application language and refresh localized brand resources.
     * @param language Language option selected by the user.
     */
    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            userPreferences.setLanguage(language)
        }
    }

    /**
     * @brief Refresh stored default card names for the active locale.
     * @param context Locale-aware context used for localized resources.
     */
    fun refreshDefaultCardNames(context: Context) {
        viewModelScope.launch {
            RidConfigManager.load(context)
            RidConfigManager.refreshContext(context)
            val cards = cardDao.getAllCardsSnapshot()
            cards.forEach { card ->
                val localizedDefaultName = buildDefaultCardName(card.aidList, context)
                if (card.cardBrand != localizedDefaultName) {
                    val updatedCard = card.copy(cardBrand = localizedDefaultName)
                    cardDao.updateCard(updatedCard)
                    _selectedCard.value?.let { selected ->
                        if (selected.id == card.id) {
                            _selectedCard.value = updatedCard
                        }
                    }
                }
            }
        }
    }

    private val _nfcReadState = MutableStateFlow(NfcReadState())
    val nfcReadState: StateFlow<NfcReadState> = _nfcReadState.asStateFlow()

    private val _selectedCard = MutableStateFlow<CreditCard?>(null)
    val selectedCard: StateFlow<CreditCard?> = _selectedCard.asStateFlow()

    private val _isAuthenticated = MutableStateFlow(false)
    val isAuthenticated: StateFlow<Boolean> = _isAuthenticated.asStateFlow()

    /**
     * @brief Enable or disable biometric lock.
     * @param enabled Whether biometric lock should be enabled.
     */
    fun setBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            userPreferences.setBiometricEnabled(enabled)
            // Unlock automatically when biometric protection is disabled.
            if (!enabled) {
                _isAuthenticated.value = true
            }
        }
    }

    /**
     * @brief Read an NFC tag and persist any payment applications found on it.
     * @param tag NFC tag discovered by Android foreground dispatch.
     */
    fun onNfcTagDiscovered(tag: Tag) {
        viewModelScope.launch {
            val readStartMs = SystemClock.elapsedRealtime()
            Log.i(TAG, "NFC tag discovered: techs=${tag.techList.joinToString()}, id=${tag.id.toHexString()}")
            _nfcReadState.value = NfcReadState(isReading = true)

            val result = withContext(Dispatchers.IO) {
                nfcReader.readCard(tag, getApplication())
            }
            val readDurationMs = SystemClock.elapsedRealtime() - readStartMs
            Log.i(
                TAG,
                "NFC reader finished: success=${result.success}, apps=${result.apps.size}, duration=${readDurationMs}ms, error=${result.error.orEmpty()}"
            )

            if (result.success && result.apps.isNotEmpty()) {
                result.apps.forEachIndexed { index, app ->
                    Log.i(TAG, "Read app[$index]: ${app.toLogSummary()}")
                }
                // Use one primary card number for all applications on the same physical card.
                // Prefer a standard EMV PAN, then fall back to the first available app PAN.
                val primaryCardNumber = findPrimaryCardNumber(result.apps)
                Log.i(TAG, "Primary card number selected: ${primaryCardNumber.maskPan()}")
                
                // Assign the primary card number to every application before grouping.
                val appsWithPrimaryCard = result.apps.map { app ->
                    AppWithPrimaryCard(
                        app = app,
                        primaryCardNumber = primaryCardNumber
                    )
                }

                // Group apps by primary card number into one CreditCard per physical card.
                val appsByPan = appsWithPrimaryCard.groupBy { it.primaryCardNumber }
                Log.i(TAG, "Grouped payment applications into ${appsByPan.size} physical card record(s)")

                val savedCards = mutableListOf<CreditCard>()
                for ((pan, apps) in appsByPan) {
                    Log.i(TAG, "Preparing card group: pan=${pan.maskPan()}, appCount=${apps.size}")
                    val aidList = apps.map { app ->
                        com.masterrebatebank.wallet.data.AidInfo(
                            aid = app.app.aid,
                            label = app.app.label,
                            priority = app.app.priority,
                            transactionCount = when (app.app) {
                                is StandardEmvApp -> app.app.transactionCount
                                is NonEmvApp -> -1
                            },
                            cardNumber = when (app.app) {
                                is StandardEmvApp -> app.app.cardNumber
                                is NonEmvApp -> app.app.cardNumber
                            },
                            hasExpiry = when (app.app) {
                                is StandardEmvApp -> true
                                is NonEmvApp -> app.app.hasExpiry
                            }
                        )
                    }
                    val appContext = getApplication<Application>()
                    val cardBrand = buildDefaultCardName(aidList, appContext)
                    Log.i(TAG, "Localized default card name for ${pan.maskPan()}: \"$cardBrand\"")
                    val card = CreditCard(
                        cardNumber = pan,
                        expiryDate = apps.first().expiryDate,
                        cardBrand = cardBrand,
                        aidList = aidList
                    )
                    val existing = cardDao.getCardByNumber(pan)
                    val savedCard = if (existing != null) {
                        Log.i(
                            TAG,
                            "Updating existing card: id=${existing.id}, pan=${pan.maskPan()}, customName=${existing.isCustomName}, pinned=${existing.pinned}"
                        )
                        val updated = card.copy(
                            id = existing.id,
                            cardName = existing.cardName,
                            isCustomName = existing.isCustomName,
                            pinned = existing.pinned,
                            timestamp = System.currentTimeMillis()
                        )
                        cardDao.updateCard(updated)
                        Log.i(TAG, "Card updated: id=${updated.id}, aidCount=${updated.aidList.size}")
                        updated
                    } else {
                        Log.i(TAG, "Inserting new card: pan=${pan.maskPan()}, aidCount=${aidList.size}")
                        val cardId = cardDao.insertCard(card)
                        Log.i(TAG, "Card inserted: id=$cardId")
                        card.copy(id = cardId)
                    }
                    savedCards.add(savedCard)
                }
                Log.i(TAG, "NFC read persisted ${savedCards.size} card record(s)")
                _nfcReadState.value = NfcReadState(
                    isReading = false,
                    lastReadCard = savedCards.last()
                )
            } else {
                Log.w(TAG, "NFC read failed or returned no apps: ${result.error.orEmpty()}")
                _nfcReadState.value = NfcReadState(
                    isReading = false,
                    error = result.error ?: getApplication<Application>().getString(R.string.vm_error_unknown)
                )
            }
        }
    }

    /**
     * @brief Find the primary PAN for applications on the same physical card.
     *
     * Standard EMV app PANs are preferred, followed by the first non-empty
     * card number found on any application.
     *
     * @param apps Payment applications read from the same tag.
     * @return Primary PAN, or an empty string when no card number is available.
     */
    private fun findPrimaryCardNumber(apps: List<PaymentApplication>): String {
        // Prefer card numbers from standard EMV applications.
        val standardApp = apps.filterIsInstance<StandardEmvApp>()
            .firstOrNull { it.cardNumber.isNotBlank() }
        if (standardApp != null) return standardApp.cardNumber
        
        // If no standard EMV app has a card number, use the first app with one.
        return apps.firstOrNull { getCardNumber(it).isNotBlank() }
            ?.let { getCardNumber(it) } ?: ""
    }

    /**
     * @brief Merge applications that belong to the same physical card.
     *
     * Dual-application cards are treated as a single card even when their
     * application-level card numbers differ. Applications without a card
     * number are grouped with applications that do have one.
     *
     * @param apps Payment applications read from one tag.
     * @return Applications paired with their grouping card number.
     */
    private fun mergeAppsForSameCard(apps: List<PaymentApplication>): List<AppWithPrimaryCard> {
        if (apps.size <= 1) {
            return apps.map { AppWithPrimaryCard(it, getCardNumber(it)) }
        }

        // Find applications that expose a card number.
        val appsWithCardNumber = apps.filter { getCardNumber(it).isNotBlank() }
        val appsWithoutCardNumber = apps.filter { getCardNumber(it).isBlank() }

        // If no app exposes a card number, group all apps under an empty PAN.
        if (appsWithCardNumber.isEmpty()) {
            return apps.map { AppWithPrimaryCard(it, "") }
        }

        // Use the most common PAN as the primary card number.
        val cardNumberCounts = appsWithCardNumber.groupBy { getCardNumber(it) }.mapValues { it.value.size }
        val primaryCardNumber = cardNumberCounts.maxByOrNull { it.value }?.key ?: getCardNumber(appsWithCardNumber.first())

        // Use one primary card number for applications that do not expose their own PAN.
        return apps.map { app ->
            AppWithPrimaryCard(
                app = app,
                primaryCardNumber = if (getCardNumber(app).isBlank()) primaryCardNumber else getCardNumber(app)
            )
        }
    }

    /**
     * @brief Extract the card number from a payment application subtype.
     * @param app Payment application read from the card.
     * @return Application card number, or an empty string.
     */
    private fun getCardNumber(app: PaymentApplication): String {
        return when (app) {
            is StandardEmvApp -> app.cardNumber
            is NonEmvApp -> app.cardNumber
        }
    }

    /**
     * @brief Build a masked representation of a PAN for logs.
     * @return Masked PAN safe for debug logs.
     */
    private fun String.maskPan(): String {
        if (isBlank()) return "<empty>"
        if (length < 10) return this
        return "${take(6)}****${takeLast(4)}"
    }

    /**
     * @brief Convert bytes into an uppercase hexadecimal string.
     * @return Hexadecimal string.
     */
    private fun ByteArray.toHexString(): String {
        return joinToString("") { "%02X".format(it) }
    }

    /**
     * @brief Build a concise payment application summary for logs.
     * @return Log-safe application summary.
     */
    private fun PaymentApplication.toLogSummary(): String {
        return when (this) {
            is StandardEmvApp -> "type=standard, aid=$aid, label=\"$label\", priority=$priority, pan=${cardNumber.maskPan()}, expiry=$expiryDate, atc=$transactionCount"
            is NonEmvApp -> "type=nonEmv, aid=$aid, label=\"$label\", priority=$priority, pan=${cardNumber.maskPan()}, hasExpiry=$hasExpiry"
        }
    }

    /**
     * @brief Build a localized default card name from the card's AID list.
     * @param aidList Payment applications stored for the card.
     * @param context Locale-aware context used for localized suffixes.
     * @return Localized default card name.
     */
    private fun buildDefaultCardName(aidList: List<com.masterrebatebank.wallet.data.AidInfo>, context: Context): String {
        val brandNames = aidList.map { aidInfo ->
            BrandColorManager.getBrandNameByAid(aidInfo.aid)
        }.distinct()
        return when (brandNames.size) {
            1 -> context.getString(R.string.vm_single_card_name_format, brandNames[0])
            2 -> context.getString(R.string.vm_dual_card_name_format, brandNames[0], brandNames[1])
            else -> context.getString(R.string.vm_multi_card_name)
        }
    }

    /**
     * @brief Payment application paired with the primary card number.
     */
    private data class AppWithPrimaryCard(
        val app: PaymentApplication,
        val primaryCardNumber: String
    ) {
        val expiryDate: String
            get() = when (app) {
                is StandardEmvApp -> app.expiryDate
                is NonEmvApp -> "0000"
            }
    }

    /**
     * @brief Clear any transient NFC read result or error state.
     */
    fun clearNfcState() {
        _nfcReadState.value = NfcReadState()
    }

    /**
     * @brief Set the card currently selected for detail display.
     * @param card Card to select, or null to clear selection.
     */
    fun selectCard(card: CreditCard?) {
        _selectedCard.value = card
    }

    /**
     * @brief Delete a saved card.
     * @param card Card entity to remove from the database.
     */
    fun deleteCard(card: CreditCard) {
        viewModelScope.launch {
            cardDao.deleteCard(card)
        }
    }

    /**
     * @brief Delete all cards from the database and clear selection.
     */
    fun deleteAllCards() {
        viewModelScope.launch {
            cardDao.deleteAllCards()
            _selectedCard.value = null
        }
    }

    /**
     * @brief Toggle a card's pinned state.
     * @param card Card whose pinned state should change.
     */
    fun togglePin(card: CreditCard) {
        viewModelScope.launch {
            cardDao.togglePinned(card.id)
        }
    }

    /**
     * @brief Rename a saved card and refresh the selected card snapshot.
     * @param cardId Database id of the card.
     * @param name New user-visible card name.
     */
    fun renameCard(cardId: Long, name: String) {
        viewModelScope.launch {
            cardDao.updateCardName(cardId, name)
            // Refresh the currently selected card snapshot.
            _selectedCard.value?.let { current ->
                if (current.id == cardId) {
                    _selectedCard.value = current.copy(cardName = name, isCustomName = true)
                }
            }
        }
    }

    /**
     * @brief Set whether the user is authenticated for the current session.
     * @param authenticated True when the user has passed authentication.
     */
    fun setAuthenticated(authenticated: Boolean) {
        _isAuthenticated.value = authenticated
    }

    /**
     * @brief Store a custom brand color for a RID.
     * @param rid Registered Application Provider Identifier.
     * @param color Hex color string.
     */
    fun setBrandColor(rid: String, color: String) {
        viewModelScope.launch { brandColorManager.setCustomColor(rid, color) }
    }

    /**
     * @brief Reset a brand color to its configured default.
     * @param rid Registered Application Provider Identifier.
     */
    fun resetBrandColor(rid: String) {
        viewModelScope.launch { brandColorManager.resetColor(rid) }
    }
}

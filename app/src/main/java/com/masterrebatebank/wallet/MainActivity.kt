/**
 * @file MainActivity.kt
 * @brief Main Android activity for UI startup, localization, and NFC dispatch.
 *
 * Owns foreground NFC routing, applies saved locale preferences before UI
 * inflation, and connects discovered NFC tags to CardViewModel.
 */
package com.masterrebatebank.wallet

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.masterrebatebank.wallet.data.AppLanguage
import com.masterrebatebank.wallet.data.UserPreferences
import com.masterrebatebank.wallet.ui.screens.HomeScreen
import com.masterrebatebank.wallet.ui.theme.MasterRebateWalletTheme
import com.masterrebatebank.wallet.viewmodel.CardViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var nfcAdapter: NfcAdapter? = null
    private lateinit var viewModel: CardViewModel

    /**
     * @brief Resolve the locale list to apply based on user preference.
     *
     * @param langCode User's language preference (empty = follow system)
     * @return LocaleListCompat to apply via AppCompatDelegate
     */
    private fun resolveLocaleList(langCode: String): LocaleListCompat {
        val normalizedLanguageCode = AppLanguage.normalizeLanguageTag(langCode)
        if (normalizedLanguageCode.isNotBlank()) {
            // User selected a specific language
            return LocaleListCompat.forLanguageTags(normalizedLanguageCode)
        }
        // Follow system: check if system language is supported
        val systemLocale = Locale.getDefault()
        if (AppLanguage.isSupportedSystemLocale(systemLocale)) {
            // System language is supported, use it (empty list = follow system)
            return LocaleListCompat.getEmptyLocaleList()
        }
        // System language not supported, fall back to English
        return LocaleListCompat.forLanguageTags(AppLanguage.ENGLISH.code)
    }

    /**
     * @brief Apply saved localization before Activity view inflation.
     * @param newBase Base context provided by the Android framework.
     */
    override fun attachBaseContext(newBase: Context) {
        // Apply saved language before inflating any views
        val prefs = UserPreferences(newBase)
        val langCode = runBlocking { prefs.languageCode.first() }
        AppCompatDelegate.setApplicationLocales(resolveLocaleList(langCode))
        super.attachBaseContext(newBase)
    }

    /**
     * @brief Initialize ViewModel, NFC adapter, localization observers, and Compose UI.
     * @param savedInstanceState Previously saved Activity state.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        viewModel = ViewModelProvider(this)[CardViewModel::class.java]
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)

        // Observe language changes and apply them
        lifecycleScope.launch {
            viewModel.languageCode.collect { langCode ->
                val localeList = resolveLocaleList(langCode)
                val current = AppCompatDelegate.getApplicationLocales()
                if (current.toLanguageTags() != localeList.toLanguageTags()) {
                    AppCompatDelegate.setApplicationLocales(localeList)
                } else {
                    viewModel.refreshDefaultCardNames(this@MainActivity)
                }
            }
        }

        setContent {
            MasterRebateWalletTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    HomeScreen(
                        viewModel = viewModel
                    )
                }
            }
        }

        // Handle NFC intent from launch
        handleNfcIntent(intent)
    }

    /**
     * @brief Enable NFC foreground dispatch while the Activity is visible.
     */
    override fun onResume() {
        super.onResume()
        enableForegroundDispatch()
    }

    /**
     * @brief Disable NFC foreground dispatch before the Activity pauses.
     */
    override fun onPause() {
        super.onPause()
        disableForegroundDispatch()
    }

    /**
     * @brief Handle replacement intents delivered to the singleTop Activity.
     * @param intent New intent, usually carrying NFC tag data.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNfcIntent(intent)
    }

    /**
     * @brief Register foreground dispatch for ISO-DEP NFC tags.
     */
    private fun enableForegroundDispatch() {
        val adapter = nfcAdapter ?: return

        val intent = Intent(this, javaClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_MUTABLE
        )

        val filters = arrayOf(
            IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED).apply {
                try {
                    addDataType("*/*")
                } catch (e: IntentFilter.MalformedMimeTypeException) {
                    // MIME filter setup is best-effort for NFC dispatch.
                }
            },
            IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED)
        )

        val techLists = arrayOf(
            arrayOf(IsoDep::class.java.name)
        )

        adapter.enableForegroundDispatch(this, pendingIntent, filters, techLists)
    }

    /**
     * @brief Remove foreground dispatch registration when inactive.
     */
    private fun disableForegroundDispatch() {
        nfcAdapter?.disableForegroundDispatch(this)
    }

    /**
     * @brief Extract an NFC tag from an intent and pass it to the ViewModel.
     * @param intent Intent potentially containing NfcAdapter.EXTRA_TAG.
     */
    private fun handleNfcIntent(intent: Intent) {
        if (NfcAdapter.ACTION_TECH_DISCOVERED == intent.action ||
            NfcAdapter.ACTION_TAG_DISCOVERED == intent.action
        ) {
            val tag: Tag? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
            }
            if (tag != null) {
                viewModel.onNfcTagDiscovered(tag)
            }
        }
    }
}

package uk.co.jacksonsoftware.dosh.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How the payment request is presented to phones reading the emulated NFC tag. */
enum class NfcRecordMode(val label: String) {
    URI_AND_TEXT("URI + Text records"),
    TEXT("Text record only (Numo)"),
    URI("URI record only"),
}

data class PosSettings(
    val merchantName: String = "My Shop",
    val merchantAddress: String = "",
    val receiptFooter: String = "Thank you!",
    val fiatCurrencies: List<String> = listOf("GBP"),
    val enterInFiat: Boolean = true,
    val acceptArk: Boolean = true,
    val acceptOnchain: Boolean = true,
    val onchainRequireConfirmation: Boolean = false,
    val cashuEnabled: Boolean = true,
    val cashuMints: List<String> = emptyList(),
    val cashuLightningFallback: Boolean = true,
    val cashuAutoSweep: Boolean = true,
    val cashuSweepThresholdSat: Long = 10_000,
    val nfcEnabled: Boolean = true,
    val nfcRecordMode: NfcRecordMode = NfcRecordMode.URI_AND_TEXT,
    val autoPrint: Boolean = false,
    val paymentSound: Boolean = true,
    val setupComplete: Boolean = false,
    val awaitingTillOpen: Boolean = false,
) {
    val fiatCurrency: String get() = fiatCurrencies.firstOrNull() ?: "GBP"
}

class SettingsStore(context: Context, defaultMints: List<String>, existingWallet: Boolean = false) {
    private val prefs = context.getSharedPreferences("pos_settings", Context.MODE_PRIVATE)
    private val defaults = PosSettings(cashuMints = defaultMints)
    private val _state = MutableStateFlow(read(existingWallet))
    val state: StateFlow<PosSettings> = _state.asStateFlow()

    val current: PosSettings get() = _state.value

    @Synchronized
    fun update(transform: (PosSettings) -> PosSettings) {
        val next = transform(_state.value)
        write(next)
        _state.value = next
    }

    private fun read(existingWallet: Boolean): PosSettings {
        val savedCurrencies = prefs.getString("fiatCurrencies", null)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
        val legacyCurrency = prefs.getString("fiatCurrency", null)?.takeIf { it.isNotBlank() }
        // Installs upgraded from before the setup flow already configured their wallet.
        val setupComplete = if (prefs.contains("setupComplete")) {
            prefs.getBoolean("setupComplete", false)
        } else {
            existingWallet
        }
        return PosSettings(
            merchantName = prefs.getString("merchantName", null) ?: defaults.merchantName,
            merchantAddress = prefs.getString("merchantAddress", null) ?: defaults.merchantAddress,
            receiptFooter = prefs.getString("receiptFooter", null) ?: defaults.receiptFooter,
            fiatCurrencies = savedCurrencies ?: legacyCurrency?.let(::listOf) ?: defaults.fiatCurrencies,
            enterInFiat = prefs.getBoolean("enterInFiat", defaults.enterInFiat),
            acceptArk = prefs.getBoolean("acceptArk", defaults.acceptArk),
            acceptOnchain = prefs.getBoolean("acceptOnchain", defaults.acceptOnchain),
            onchainRequireConfirmation = prefs.getBoolean("onchainRequireConfirmation", defaults.onchainRequireConfirmation),
            cashuEnabled = prefs.getBoolean("cashuEnabled", defaults.cashuEnabled),
            cashuMints = prefs.getString("cashuMints", null)?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
                ?: defaults.cashuMints,
            cashuLightningFallback = prefs.getBoolean("cashuLightningFallback", defaults.cashuLightningFallback),
            cashuAutoSweep = prefs.getBoolean("cashuAutoSweep", defaults.cashuAutoSweep),
            cashuSweepThresholdSat = prefs.getLong("cashuSweepThresholdSat", defaults.cashuSweepThresholdSat),
            nfcEnabled = prefs.getBoolean("nfcEnabled", defaults.nfcEnabled),
            nfcRecordMode = prefs.getString("nfcRecordMode", null)
                ?.let { runCatching { NfcRecordMode.valueOf(it) }.getOrNull() } ?: defaults.nfcRecordMode,
            autoPrint = prefs.getBoolean("autoPrint", defaults.autoPrint),
            paymentSound = prefs.getBoolean("paymentSound", defaults.paymentSound),
            setupComplete = setupComplete,
            awaitingTillOpen = prefs.getBoolean("awaitingTillOpen", false),
        )
    }

    private fun write(s: PosSettings) {
        prefs.edit()
            .putString("merchantName", s.merchantName)
            .putString("merchantAddress", s.merchantAddress)
            .putString("receiptFooter", s.receiptFooter)
            .putString("fiatCurrency", s.fiatCurrency)
            .putString("fiatCurrencies", s.fiatCurrencies.joinToString(","))
            .putBoolean("enterInFiat", s.enterInFiat)
            .putBoolean("acceptArk", s.acceptArk)
            .putBoolean("acceptOnchain", s.acceptOnchain)
            .putBoolean("onchainRequireConfirmation", s.onchainRequireConfirmation)
            .putBoolean("cashuEnabled", s.cashuEnabled)
            .putString("cashuMints", s.cashuMints.joinToString("\n"))
            .putBoolean("cashuLightningFallback", s.cashuLightningFallback)
            .putBoolean("cashuAutoSweep", s.cashuAutoSweep)
            .putLong("cashuSweepThresholdSat", s.cashuSweepThresholdSat)
            .putBoolean("nfcEnabled", s.nfcEnabled)
            .putString("nfcRecordMode", s.nfcRecordMode.name)
            .putBoolean("autoPrint", s.autoPrint)
            .putBoolean("paymentSound", s.paymentSound)
            .putBoolean("setupComplete", s.setupComplete)
            .putBoolean("awaitingTillOpen", s.awaitingTillOpen)
            .apply()
    }
}

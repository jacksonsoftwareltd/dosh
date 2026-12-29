package uk.co.jacksonsoftware.dosh

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import tech.second.bark.barkAttachAndroidLogger
import uk.co.jacksonsoftware.dosh.config.NetworkConfig
import uk.co.jacksonsoftware.dosh.core.Money
import uk.co.jacksonsoftware.dosh.payment.EsploraClient
import uk.co.jacksonsoftware.dosh.payment.LnurlWithdrawClient
import uk.co.jacksonsoftware.dosh.payment.PaymentCoordinator
import uk.co.jacksonsoftware.dosh.payment.PaymentHistory
import uk.co.jacksonsoftware.dosh.payment.PaymentRecord
import uk.co.jacksonsoftware.dosh.price.PriceService
import uk.co.jacksonsoftware.dosh.print.ReceiptFormatter
import uk.co.jacksonsoftware.dosh.print.ReceiptHeader
import uk.co.jacksonsoftware.dosh.print.ReceiptLine
import uk.co.jacksonsoftware.dosh.print.SunmiPrinter
import uk.co.jacksonsoftware.dosh.security.PinStore
import uk.co.jacksonsoftware.dosh.security.SeedStore
import uk.co.jacksonsoftware.dosh.settings.SettingsStore
import uk.co.jacksonsoftware.dosh.sound.PaymentSound
import uk.co.jacksonsoftware.dosh.wallet.BarkService
import uk.co.jacksonsoftware.dosh.wallet.CashuService
import uk.co.jacksonsoftware.dosh.wallet.CashuSweeper
import uniffi.bark.LightningSendStatus
import uniffi.bark.LogLevel
import java.util.concurrent.TimeUnit

sealed interface WalletState {
    data object NoWallet : WalletState
    data object Opening : WalletState
    data class Ready(val barkReady: Boolean, val cashuReady: Boolean) : WalletState
}

/** Application-wide services. */
class AppGraph(private val app: Application) {
    val network = NetworkConfig.current
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "Background task failed", e) },
    )
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val seeds = SeedStore(app)
    val pins = PinStore(app)
    val settings = SettingsStore(app, network.defaultMints, existingWallet = seeds.exists())
    val bark = BarkService(app, network, appScope)
    val cashu = CashuService(app)
    val sweeper = CashuSweeper(bark, cashu)
    val prices = PriceService(http, appScope)
    val history = PaymentHistory(app)
    val esplora = EsploraClient(network.esplora, http)
    val lnurl = LnurlWithdrawClient(http)
    val printer = SunmiPrinter(app)
    val paymentSound = PaymentSound(app)
    val payments = PaymentCoordinator(this)

    private val _walletState = MutableStateFlow<WalletState>(
        if (seeds.exists()) WalletState.Opening else WalletState.NoWallet,
    )
    val walletState: StateFlow<WalletState> = _walletState.asStateFlow()
    private var openJob: Job? = null

    fun start() {
        runCatching { barkAttachAndroidLogger(LogLevel.INFO) }
        printer.bind()
        prices.start()
        if (seeds.exists()) openWallets(restore = false)
        appScope.launch { housekeeping() }
    }

    fun generateMnemonic(): String = uniffi.bark.generateMnemonic()

    fun isValidMnemonic(words: String): Boolean =
        runCatching { uniffi.bark.validateMnemonic(normalizeMnemonic(words)) }.getOrDefault(false)

    /** Saves the seed and opens Bark (and Cashu). [restore] scans for existing funds. */
    fun initialiseWallet(mnemonic: String, restore: Boolean) {
        seeds.save(normalizeMnemonic(mnemonic))
        openWallets(restore)
    }

    fun revealMnemonic(): String? = seeds.load()

    fun receiptLines(record: PaymentRecord): List<ReceiptLine> {
        val s = settings.current
        val header = ReceiptHeader(s.merchantName, s.merchantAddress, s.receiptFooter, network.name, network.isTestnet)
        return ReceiptFormatter.format(record, header)
    }

    suspend fun printReceipt(record: PaymentRecord) = printer.print(receiptLines(record))

    /**
     * Pays out from the Bark wallet to a Lightning invoice, Lightning address, Ark address or
     * on-chain address. Without an amount, an on-chain destination receives the whole Ark balance.
     */
    suspend fun withdraw(destination: String, amountSat: Long?): String {
        val dest = destination.trim().removePrefix("lightning:").removePrefix("LIGHTNING:")
        val lower = dest.lowercase()
        return when {
            lower.startsWith("lnbc") || lower.startsWith("lntb") || lower.startsWith("lnbcrt") -> {
                when (val status = bark.payInvoice(dest, amountSat)) {
                    is LightningSendStatus.Paid -> "Lightning payment sent"
                    is LightningSendStatus.InProgress -> "Lightning payment of ${Money.formatSats(status.send.amountSats.toLong())} in progress"
                    LightningSendStatus.Unknown -> "Lightning payment submitted"
                }
            }
            dest.contains('@') -> {
                requireNotNull(amountSat) { "Enter an amount for a Lightning address" }
                bark.payLightningAddress(dest, amountSat)
                "Sent ${Money.formatSats(amountSat)} to $dest"
            }
            bark.isArkAddress(dest) -> {
                requireNotNull(amountSat) { "Enter an amount for an Ark payment" }
                bark.sendArk(dest, amountSat)
                "Sent ${Money.formatSats(amountSat)} via Ark"
            }
            else -> {
                val address = dest.removePrefix("bitcoin:").removePrefix("BITCOIN:").substringBefore('?')
                if (amountSat == null) {
                    "Offboarding the Ark balance on-chain (tx ${bark.offboardAll(address).txid.take(16)}…)"
                } else {
                    "Sent on-chain (tx ${bark.sendOnchain(address, amountSat).txid.take(16)}…)"
                }
            }
        }.also { bark.refreshBalances() }
    }

    fun retryBark() {
        if (!bark.isOpen) openWallets(restore = false)
    }

    /** Opens Cashu after it is enabled or its mint list changes. */
    fun refreshCashu() {
        appScope.launch {
            val ready = openCashu(seeds.load())
            _walletState.update { if (it is WalletState.Ready) it.copy(cashuReady = ready) else it }
        }
    }

    private fun openWallets(restore: Boolean) {
        openJob?.cancel()
        _walletState.value = WalletState.Opening
        openJob = appScope.launch {
            val mnemonic = seeds.load() ?: run {
                _walletState.value = WalletState.NoWallet
                return@launch
            }
            val cashuReady = openCashu(mnemonic)
            var attempt = 0
            while (isActive) {
                val result = runCatching { bark.open(mnemonic, restore) }
                val error = result.exceptionOrNull()
                _walletState.value = WalletState.Ready(result.isSuccess, cashuReady)
                if (error == null) break
                Log.w(TAG, "Opening Bark failed", error)
                delay(minOf(60_000L, 5_000L shl minOf(attempt++, 4)))
            }
        }
    }

    private suspend fun openCashu(mnemonic: String?): Boolean {
        val current = settings.current
        if (!current.cashuEnabled || mnemonic == null) return false
        return runCatching { cashu.open(mnemonic, current.cashuMints) }
            .onFailure { Log.w(TAG, "Opening Cashu failed", it) }
            .isSuccess
    }

    private suspend fun housekeeping() {
        var minutes = 0
        while (true) {
            delay(60_000)
            minutes++
            if (bark.isOpen) {
                runCatching { bark.syncOnchain() }.onFailure { Log.d(TAG, "On-chain sync: ${it.message}") }
                // Keep received VTXOs fresh; delegated refresh lets the server run the round for us.
                if (minutes % 30 == 1) {
                    runCatching { bark.maintenance() }.onFailure { Log.d(TAG, "Maintenance: ${it.message}") }
                }
            }
            if (cashu.isOpen) cashu.refreshBalances()
        }
    }

    private fun normalizeMnemonic(words: String) = words.trim().lowercase().split(Regex("\\s+")).joinToString(" ")

    private companion object {
        const val TAG = "AppGraph"
    }
}

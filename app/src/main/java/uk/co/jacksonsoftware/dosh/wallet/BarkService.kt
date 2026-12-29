package uk.co.jacksonsoftware.dosh.wallet

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.second.bark.notificationsFlow
import uk.co.jacksonsoftware.dosh.BuildConfig
import uk.co.jacksonsoftware.dosh.config.NetworkConfig
import uniffi.bark.AutoRefreshStrategy
import uniffi.bark.Config
import uniffi.bark.LightningInvoice
import uniffi.bark.LightningReceive
import uniffi.bark.MaintenanceRefresh
import uniffi.bark.LightningSendStatus
import uniffi.bark.Movement
import uniffi.bark.OffboardResult
import uniffi.bark.RoundStatus
import uniffi.bark.OnchainWallet
import uniffi.bark.PendingBoard
import uniffi.bark.Wallet
import uniffi.bark.WalletNotification
import uniffi.bark.WalletOpenArgs
import java.io.File

data class BarkBalances(
    val spendableSat: Long,
    val needsRefreshSat: Long,
    val pendingInRoundSat: Long,
    val pendingArkoorSendSat: Long,
    val pendingOffboardSat: Long,
    val pendingLightningSendSat: Long,
    val claimableLightningReceiveSat: Long,
    val pendingBoardSat: Long,
    val pendingExitSat: Long,
    val onchainConfirmedSat: Long,
    val onchainPendingSat: Long,
)

/** Self-custodial Ark wallet (Bark SDK) holding the merchant's sales proceeds. */
class BarkService(
    context: Context,
    private val network: NetworkConfig,
    private val scope: CoroutineScope,
) {
    private val datadir = File(context.filesDir, "bark")
    private val openLock = Mutex()

    @Volatile private var wallet: Wallet? = null
    @Volatile private var onchain: OnchainWallet? = null
    private var notificationJob: Job? = null

    private val _balances = MutableStateFlow<BarkBalances?>(null)
    val balances: StateFlow<BarkBalances?> = _balances.asStateFlow()

    private val _movements = MutableSharedFlow<Movement>(extraBufferCapacity = 64)
    /** Movements created or updated by the wallet (incoming Ark payments, Lightning receives, ...). */
    val movements: SharedFlow<Movement> = _movements.asSharedFlow()

    val isOpen: Boolean get() = wallet != null

    private fun config() = Config(
        serverAddress = network.arkServer,
        esploraAddress = network.esplora,
        bitcoindAddress = null,
        bitcoindCookiefile = null,
        bitcoindUser = null,
        bitcoindPass = null,
        vtxoRefreshExpiryThreshold = null,
        vtxoRefreshScheduleMargin = null,
        vtxoRefreshParticipationDelta = null,
        vtxoRefreshScheduleGrace = null,
        vtxoExitMargin = null,
        autoRefreshStrategy = AutoRefreshStrategy.DELEGATED,
        boardLifetime = null,
        htlcRecvClaimDelta = null,
        fallbackFeeRate = null,
        roundTxRequiredConfirmations = null,
        daemonSyncIntervalSecs = null,
        offboardRequiredConfirmations = null,
        daemonManualSync = null,
        lightningReceiveClaimRetries = null,
        // The Ark server only accepts lowercase `name/version` user agents.
        userAgent = "dosh-${network.name}-android/${BuildConfig.VERSION_NAME.substringBefore('-')}",
        vtxoKeyGapLimit = null,
    )

    /** Opens (or on first use creates) the wallet; [restore] runs the seed recovery scan. */
    suspend fun open(mnemonic: String, restore: Boolean) = openLock.withLock {
        if (wallet != null) return@withLock
        datadir.mkdirs()
        val config = config()
        val onchainWallet = OnchainWallet.default(network.barkNetwork, mnemonic, config, datadir.absolutePath)
        val opened = Wallet.open(
            network.barkNetwork,
            mnemonic,
            config,
            WalletOpenArgs(
                runDaemon = true,
                datadir = datadir.absolutePath,
                onchain = onchainWallet,
                createIfNotExists = true,
                createWithoutServer = false,
                skipRecovery = !restore,
            ),
        )
        onchain = onchainWallet
        wallet = opened
        Log.i(TAG, "Bark wallet ${opened.fingerprint()} open on ${network.name}")
        if (restore) runCatching { onchainWallet.initialScan(null) }
        startNotifications(opened)
        scope.launch { refreshBalances() }
    }

    private fun startNotifications(opened: Wallet) {
        notificationJob?.cancel()
        notificationJob = scope.launch {
            while (isActive) {
                try {
                    opened.notificationsFlow().collect { notification ->
                        when (notification) {
                            is WalletNotification.MovementCreated -> _movements.emit(notification.movement)
                            is WalletNotification.MovementUpdated -> _movements.emit(notification.movement)
                            WalletNotification.ChannelLagging -> Log.w(TAG, "Wallet notifications lagging")
                        }
                        refreshBalances()
                    }
                } catch (e: Exception) {
                    if (!isActive) break
                    Log.w(TAG, "Notification stream ended: ${e.message}")
                }
                delay(2_000)
            }
        }
    }

    private fun requireWallet(): Wallet = wallet ?: throw IllegalStateException("Bark wallet is not open")
    private fun requireOnchain(): OnchainWallet = onchain ?: throw IllegalStateException("Bark wallet is not open")

    suspend fun refreshBalances() {
        val w = wallet ?: return
        try {
            val b = w.balance()
            val o = onchain?.let { runCatching { it.balance() }.getOrNull() }
            _balances.value = BarkBalances(
                spendableSat = b.spendableSats.toLong(),
                needsRefreshSat = b.needsRefreshSats.toLong(),
                pendingInRoundSat = b.pendingInRoundSats.toLong(),
                pendingArkoorSendSat = b.pendingArkoorSendSats.toLong(),
                pendingOffboardSat = b.pendingOffboardSats.toLong(),
                pendingLightningSendSat = b.pendingLightningSendSats.toLong(),
                claimableLightningReceiveSat = b.claimableLightningReceiveSats.toLong(),
                pendingBoardSat = b.pendingBoardSats.toLong(),
                pendingExitSat = b.pendingExitSats.toLong(),
                onchainConfirmedSat = o?.confirmedSats?.toLong() ?: 0,
                onchainPendingSat = o?.pendingSats?.toLong() ?: 0,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Balance refresh failed: ${e.message}")
        }
    }

    suspend fun createInvoice(amountSat: Long, description: String?): LightningInvoice =
        requireWallet().bolt11Invoice(amountSat.toULong(), description, null)

    suspend fun lightningReceiveState(paymentHash: String): LightningReceive =
        requireWallet().lightningReceiveState(paymentHash)

    suspend fun claimLightningReceive(paymentHash: String, wait: Boolean): LightningReceive =
        requireWallet().tryClaimLightningReceive(paymentHash, wait)

    suspend fun cancelLightningReceive(paymentHash: String) {
        runCatching { requireWallet().cancelLightningReceive(paymentHash) }
            .onFailure { Log.d(TAG, "Cancel receive $paymentHash: ${it.message}") }
    }

    suspend fun newArkAddress(): String = requireWallet().newAddress()

    suspend fun newOnchainAddress(): String = requireOnchain().newAddress()

    suspend fun history(): List<Movement> = requireWallet().history()

    suspend fun sync() {
        requireWallet().sync()
        refreshBalances()
    }

    suspend fun syncOnchain() {
        requireOnchain().sync()
        refreshBalances()
    }

    suspend fun maintenance() = requireWallet().maintenance()

    suspend fun maintenanceRefresh(): String = when (val refresh = requireWallet().maintenanceRefresh()) {
        null -> "No VTXOs need refreshing"
        is MaintenanceRefresh.Delegated -> "VTXO refresh queued for the next round"
        is MaintenanceRefresh.SelfSigned -> when (val status = refresh.status) {
            is RoundStatus.Confirmed -> "VTXO refresh confirmed"
            is RoundStatus.Unconfirmed -> "VTXO refresh awaiting confirmation"
            RoundStatus.Pending -> "VTXO refresh pending"
            RoundStatus.Canceled -> "VTXO refresh cancelled"
            is RoundStatus.Failed -> error(status.error)
        }
    }

    suspend fun wakeDaemon() {
        wallet?.let { runCatching { it.wakeDaemon() }.onFailure { e -> Log.d(TAG, "Wake daemon: ${e.message}") } }
    }

    suspend fun isArkAddress(address: String): Boolean =
        runCatching { requireWallet().validateArkoorAddress(address) }.getOrDefault(false)

    suspend fun payInvoice(invoice: String, amountSat: Long?): LightningSendStatus =
        requireWallet().payLightningInvoice(invoice, amountSat?.toULong(), false)

    suspend fun payLightningAddress(address: String, amountSat: Long): LightningSendStatus =
        requireWallet().payLightningAddress(address, amountSat.toULong(), null, false)

    suspend fun sendArk(address: String, amountSat: Long) {
        requireWallet().sendArkoorPayment(address, amountSat.toULong())
    }

    suspend fun sendOnchain(address: String, amountSat: Long): OffboardResult =
        requireWallet().sendOnchain(address, amountSat.toULong())

    suspend fun offboardAll(address: String): OffboardResult = requireWallet().offboardAll(address)

    suspend fun boardAll(): PendingBoard = requireWallet().boardAll()

    suspend fun minBoardAmountSat(): Long? =
        runCatching { requireWallet().arkInfo()?.minBoardAmountSats?.toLong() }.getOrNull()

    private companion object {
        const val TAG = "BarkService"
    }
}

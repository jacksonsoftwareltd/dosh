package uk.co.jacksonsoftware.dosh.payment

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.AppGraph
import uk.co.jacksonsoftware.dosh.core.Money
import uk.co.jacksonsoftware.dosh.nfc.Ndef
import uk.co.jacksonsoftware.dosh.nfc.NfcBridge
import uk.co.jacksonsoftware.dosh.settings.NfcRecordMode
import uk.co.jacksonsoftware.dosh.wallet.CashuService
import uniffi.bark.LightningReceive
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class FiatSnapshot(val code: String, val minor: Long, val btcPrice: Double)

data class PaymentRequests(
    val amountSat: Long,
    val bolt11: String?,
    /** Set when the invoice was issued by a Cashu mint (custodial fallback) rather than Bark. */
    val lightningMint: String?,
    val arkAddress: String?,
    val onchainAddress: String?,
    val creq: String?,
    /** For QR codes. Omits `creq`: without a transport, ecash can only be returned over NFC. */
    val qrUnified: String,
    /** For the NFC tag, where Cashu wallets write their ecash back. */
    val nfcUnified: String,
    val notices: List<String>,
)

sealed interface PaymentState {
    data object Preparing : PaymentState
    data class Awaiting(
        val requests: PaymentRequests,
        val status: String? = null,
        val payerNearby: Boolean = false,
    ) : PaymentState
    data class Paid(val record: PaymentRecord) : PaymentState
    data class Failed(val message: String) : PaymentState
}

/** One charge: issues a request on every enabled rail and settles on whichever is paid first. */
class PaymentSession(
    private val graph: AppGraph,
    val amountSat: Long,
    val fiat: FiatSnapshot?,
) {
    val id: String = UUID.randomUUID().toString().replace("-", "").take(8)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val completed = AtomicBoolean(false)
    private val _state = MutableStateFlow<PaymentState>(PaymentState.Preparing)
    val state: StateFlow<PaymentState> = _state.asStateFlow()

    @Volatile private var requests: PaymentRequests? = null
    @Volatile private var barkPaymentHash: String? = null
    @Volatile private var paidByCard = false
    @Volatile private var preexistingMovements: Set<UInt> = emptySet()

    fun start() {
        scope.launch {
            try {
                prepare()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Could not prepare payment", e)
                _state.value = PaymentState.Failed(e.message ?: "Could not prepare payment")
            }
        }
    }

    fun cancel() {
        scope.cancel()
        NfcBridge.publish(null)
        val hash = barkPaymentHash
        if (!completed.get() && hash != null) graph.appScope.launch { graph.bark.cancelLightningReceive(hash) }
    }

    private suspend fun prepare() {
        val settings = graph.settings.current
        val bark = graph.bark
        val cashu = graph.cashu
        val notices = mutableListOf<String>()
        val description = settings.merchantName.take(60)
        val trustedMints = settings.cashuMints.map(CashuService::normalize)
        val cashuActive = settings.cashuEnabled && cashu.isOpen && trustedMints.isNotEmpty()

        val barkInvoice = if (bark.isOpen) {
            runCatching { bark.createInvoice(amountSat, description) }
                .onFailure {
                    Log.w(TAG, "Bark invoice failed", it)
                    notices += "Lightning via Ark unavailable"
                }
                .getOrNull()
        } else {
            null
        }
        barkPaymentHash = barkInvoice?.paymentHash

        val fallbackMint = trustedMints.firstOrNull()
        val mintQuote = if (barkInvoice == null && cashuActive && settings.cashuLightningFallback && fallbackMint != null) {
            runCatching { cashu.createMintQuote(fallbackMint, amountSat, description) }
                .onSuccess { notices += "Lightning is custodial via ${host(fallbackMint)} until Ark is reachable" }
                .onFailure {
                    Log.w(TAG, "Mint quote failed", it)
                    notices += "Lightning via mint unavailable"
                }
                .getOrNull()
        } else {
            null
        }

        val ark = if (bark.isOpen && settings.acceptArk) runCatching { bark.newArkAddress() }.getOrNull() else null
        val onchain = if (bark.isOpen && settings.acceptOnchain) runCatching { bark.newOnchainAddress() }.getOrNull() else null
        val creq = if (cashuActive && settings.nfcEnabled) cashu.toBech32Request(Nut18.encode(id, amountSat, trustedMints, description)) else null
        val bolt11 = barkInvoice?.invoice ?: mintQuote?.request

        if (bolt11 == null && ark == null && onchain == null && creq == null) {
            _state.value = PaymentState.Failed(notices.firstOrNull() ?: "No payment method is available")
            return
        }

        val mainnet = !graph.network.isTestnet
        val prepared = PaymentRequests(
            amountSat = amountSat,
            bolt11 = bolt11,
            lightningMint = if (mintQuote != null) fallbackMint else null,
            arkAddress = ark,
            onchainAddress = onchain,
            creq = creq,
            qrUnified = Bip321.build(onchain, amountSat, bolt11, ark, mainnet = mainnet),
            nfcUnified = Bip321.build(onchain, amountSat, bolt11, ark, creq, mainnet),
            notices = notices,
        )
        requests = prepared
        if (bark.isOpen) preexistingMovements = runCatching { bark.history().map { it.id }.toSet() }.getOrDefault(emptySet())

        NfcBridge.publish(if (settings.nfcEnabled) nfcRecords(prepared.nfcUnified, settings.nfcRecordMode) else null)
        Log.i(TAG, "Charge $id for $amountSat sats: ${prepared.qrUnified}")
        _state.value = PaymentState.Awaiting(prepared)

        barkInvoice?.let { invoice -> scope.launch { watchBarkLightning(invoice.paymentHash) } }
        if (mintQuote != null && fallbackMint != null) scope.launch { watchMintQuote(fallbackMint, mintQuote.id) }
        if (ark != null) {
            scope.launch { watchArkMovements(ark) }
            scope.launch { pollArk(ark) }
        }
        if (onchain != null) scope.launch { watchOnchain(onchain, settings.onchainRequireConfirmation) }
        if (settings.nfcEnabled) scope.launch { watchNfc() }
    }

    // --- Lightning (Bark) ---

    // Non-blocking: a waiting claim would hold Bark's receive lock and block cancelling unused invoices.
    private suspend fun watchBarkLightning(paymentHash: String) {
        while (currentCoroutineContext().isActive) {
            delay(1_000)
            val receive = runCatching { graph.bark.lightningReceiveState(paymentHash) }.getOrNull() ?: continue
            when (receive.state) {
                SETTLED -> return onLightningSettled(receive)
                "htlcs-ready" -> {
                    updateStatus("Lightning payment arriving…")
                    runCatching { graph.bark.claimLightningReceive(paymentHash, wait = false) }
                }
                "preimage-revealed", "delivering" -> updateStatus("Lightning payment arriving…")
            }
        }
    }

    private suspend fun onLightningSettled(receive: LightningReceive) = complete(
        rail = Rail.LIGHTNING,
        receivedSat = receive.amountSats?.toLong() ?: amountSat,
        reference = receive.paymentHash,
        confirmed = true,
        note = if (paidByCard) "Paid with NFC card (LNURL-withdraw)" else null,
    )

    // --- Lightning (Cashu mint fallback) ---

    private suspend fun watchMintQuote(mint: String, quoteId: String) {
        while (currentCoroutineContext().isActive) {
            delay(2_000)
            val minted = runCatching { graph.cashu.mintIfPaid(mint, quoteId) }
                .onFailure { Log.d(TAG, "Mint quote check: ${it.message}") }
                .getOrNull() ?: continue
            return complete(Rail.CASHU_LIGHTNING, minted, mint, confirmed = true, note = "Held by mint ${host(mint)}")
        }
    }

    // --- Ark ---

    private suspend fun watchArkMovements(address: String) {
        graph.bark.movements.collect { movement ->
            Log.d(
                TAG,
                "Movement ${movement.id} ${movement.subsystemName}/${movement.subsystemKind} " +
                    "status=${movement.status} received=${movement.receivedOnAddresses} " +
                    "effective=${movement.effectiveBalanceSats}",
            )
            if (movement.receivedOnAddresses.any { it.contains(address) }) checkArk(address)
        }
    }

    private suspend fun pollArk(address: String) {
        var tick = 0
        while (currentCoroutineContext().isActive) {
            delay(3_000)
            // The daemon processes the mailbox on its own schedule; nudge it during a sale.
            if (++tick % 4 == 0) runCatching { graph.bark.sync() }
            checkArk(address)
        }
    }

    private suspend fun checkArk(address: String) {
        val movements = runCatching { graph.bark.history() }.getOrNull() ?: return
        val matching = movements
            .filter { it.id !in preexistingMovements }
            .filter { m -> m.receivedOnAddresses.any { it.contains(address) } }
        // Bark 0.9.1 marks incoming arkoors pending until the server registers their VTXOs.
        val received = matching
            .filter { it.status == SUCCESSFUL }
            .sumOf { it.effectiveBalanceSats.coerceAtLeast(0) }
        when {
            received >= amountSat -> complete(Rail.ARK, received, address, confirmed = true, note = null)
            received > 0 -> updateStatus("Received ${Money.formatSats(received)} of ${Money.formatSats(amountSat)} via Ark")
            matching.any { it.status == PENDING } -> updateStatus("Ark payment arriving…")
        }
    }

    // --- On-chain ---

    private suspend fun watchOnchain(address: String, requireConfirmation: Boolean) {
        while (currentCoroutineContext().isActive) {
            delay(5_000)
            val funding = runCatching { graph.esplora.fundingTo(address) }
                .onFailure { Log.d(TAG, "Esplora: ${it.message}") }
                .getOrNull() ?: continue
            val total = funding.sumOf { it.valueSat }
            if (total == 0L) continue
            val confirmed = funding.all { it.confirmed }
            if (total >= amountSat && (confirmed || !requireConfirmation)) {
                return complete(
                    rail = Rail.ONCHAIN,
                    receivedSat = total,
                    reference = funding.first().txid,
                    confirmed = confirmed,
                    note = if (!confirmed && funding.any { it.signalsRbf }) "Unconfirmed and replaceable (RBF)" else null,
                )
            }
            updateStatus(
                if (total >= amountSat) "On-chain payment seen, waiting for a confirmation…"
                else "Received ${Money.formatSats(total)} of ${Money.formatSats(amountSat)} on-chain",
            )
        }
    }

    // --- NFC: ecash write-back and tapped cards ---

    private suspend fun watchNfc() {
        NfcBridge.events.collect { event ->
            when (event) {
                NfcBridge.Event.PayerConnected -> setPayerNearby(true)
                NfcBridge.Event.PayerDisconnected -> setPayerNearby(false)
                is NfcBridge.Event.MessageWritten -> handleEcash(event.records)
                is NfcBridge.Event.TagRead -> handleCard(event.records)
            }
        }
    }

    private suspend fun handleEcash(records: List<Ndef.Record>) {
        val settings = graph.settings.current
        val cashu = graph.cashu
        val token = records.firstNotNullOfOrNull { record ->
            when (record) {
                is Ndef.Record.Mime -> runCatching { cashu.encodeRawToken(record.payload) }.getOrNull()
                is Ndef.Record.Text -> CashuTokens.extract(record.text)
                is Ndef.Record.Uri -> CashuTokens.extract(record.uri)
                is Ndef.Record.Unknown -> null
            }
        } ?: return updateStatus("NFC data received, but it held no Cashu token")

        if (!settings.cashuEnabled || !cashu.isOpen) return updateStatus("Cashu payments are turned off")
        val info = runCatching { cashu.inspect(token) }.getOrElse { return updateStatus("Unreadable Cashu token") }
        if (info.mintUrl !in settings.cashuMints.map(CashuService::normalize)) {
            return updateStatus("Ecash from untrusted mint ${host(info.mintUrl)} refused")
        }
        if (!info.isSat) return updateStatus("Ecash is not denominated in sats")
        if (info.amountSat < amountSat) {
            return updateStatus("Ecash is ${Money.formatSats(info.amountSat)}, ${Money.formatSats(amountSat)} required")
        }
        updateStatus("Redeeming ecash with the mint…")
        runCatching { cashu.receive(token) }
            .onSuccess { received ->
                complete(Rail.CASHU, received, info.mintUrl, confirmed = true, note = "Held by mint ${host(info.mintUrl)}")
            }
            .onFailure { updateStatus("Ecash rejected: ${it.message}") }
    }

    private suspend fun handleCard(records: List<Ndef.Record>) {
        val serviceUrl = Ndef.texts(records).firstNotNullOfOrNull(Lnurl::toServiceUrl)
            ?: return updateStatus("Tag is not a Bitcoin payment card")
        val invoice = requests?.bolt11 ?: return updateStatus("Lightning is unavailable for card payments")
        updateStatus("Card detected, requesting payment…")
        try {
            val withdraw = graph.lnurl.fetch(serviceUrl)
            val amountMsat = amountSat * 1_000
            if (amountMsat > withdraw.maxWithdrawableMsat) {
                return updateStatus("Card limit is ${Money.formatSats(withdraw.maxWithdrawableMsat / 1_000)}")
            }
            if (amountMsat < withdraw.minWithdrawableMsat) return updateStatus("Amount is below the card minimum")
            paidByCard = true
            graph.lnurl.submit(withdraw, invoice)
            updateStatus("Card accepted, waiting for the Lightning payment…")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            paidByCard = false
            updateStatus("Card payment failed: ${e.message}")
        }
    }

    // --- Completion ---

    private suspend fun complete(rail: Rail, receivedSat: Long, reference: String?, confirmed: Boolean, note: String?) {
        if (!completed.compareAndSet(false, true)) return
        val record = PaymentRecord(
            id = id,
            createdAt = System.currentTimeMillis(),
            amountSat = amountSat,
            receivedSat = receivedSat,
            fiatCode = fiat?.code,
            fiatMinor = fiat?.minor,
            btcPrice = fiat?.btcPrice,
            rail = rail,
            confirmed = confirmed,
            reference = reference,
            note = note,
        )
        graph.history.add(record)
        NfcBridge.publish(null)
        _state.value = PaymentState.Paid(record)
        if (graph.settings.current.paymentSound) graph.paymentSound.play()
        // Stop the watchers first; nothing below suspends in this coroutine.
        scope.cancel()

        val unusedInvoice = barkPaymentHash.takeIf { rail != Rail.LIGHTNING }
        graph.appScope.launch {
            unusedInvoice?.let { graph.bark.cancelLightningReceive(it) }
            graph.bark.refreshBalances()
            val settings = graph.settings.current
            if (rail.custodial && settings.cashuAutoSweep && graph.bark.isOpen) {
                Log.i(TAG, "Auto-sweep: ${graph.sweeper.sweepAbove(settings.cashuSweepThresholdSat)}")
            }
        }
    }

    private fun updateStatus(status: String) {
        _state.update { if (it is PaymentState.Awaiting) it.copy(status = status) else it }
    }

    private fun setPayerNearby(nearby: Boolean) {
        _state.update { if (it is PaymentState.Awaiting) it.copy(payerNearby = nearby) else it }
    }

    private fun nfcRecords(payload: String, mode: NfcRecordMode): List<Ndef.Record> = when (mode) {
        NfcRecordMode.URI_AND_TEXT -> listOf(Ndef.Record.Uri(payload), Ndef.Record.Text(payload))
        NfcRecordMode.TEXT -> listOf(Ndef.Record.Text(payload))
        NfcRecordMode.URI -> listOf(Ndef.Record.Uri(payload))
    }

    companion object {
        private const val TAG = "PaymentSession"
        private const val SETTLED = "settled"
        private const val SUCCESSFUL = "successful"
        private const val PENDING = "pending"

        fun host(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url
    }
}

/** Holds the charge currently shown on screen. */
class PaymentCoordinator(private val graph: AppGraph) {
    private val _active = MutableStateFlow<PaymentSession?>(null)
    val active: StateFlow<PaymentSession?> = _active.asStateFlow()

    fun start(amountSat: Long, fiat: FiatSnapshot?) {
        _active.value?.cancel()
        _active.value = PaymentSession(graph, amountSat, fiat).also { it.start() }
    }

    fun cancel() {
        _active.value?.cancel()
        _active.value = null
    }

    /** Clears a finished (paid or failed) session. */
    fun dismiss() {
        _active.value?.cancel()
        _active.value = null
    }
}

package uk.co.jacksonsoftware.dosh.wallet

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.cashudevkit.Amount
import org.cashudevkit.CurrencyUnit
import org.cashudevkit.FinalizedMelt
import org.cashudevkit.MeltQuote
import org.cashudevkit.MintQuote
import org.cashudevkit.MintUrl
import org.cashudevkit.PaymentMethod
import org.cashudevkit.PaymentRequest
import org.cashudevkit.Proof
import org.cashudevkit.ProofState
import org.cashudevkit.QuoteState
import org.cashudevkit.ReceiveOptions
import org.cashudevkit.SplitTarget
import org.cashudevkit.Token
import org.cashudevkit.WalletRepository
import org.cashudevkit.WalletStore
import java.io.File
import org.cashudevkit.Wallet as CashuMintWallet

/** Custodial Cashu ecash (CDK). Used only when enabled, and swept to Bark regularly. */
class CashuService(context: Context) {
    data class TokenInfo(val mintUrl: String, val amountSat: Long, val isSat: Boolean)

    /** Unspent ecash at one mint and the input fee the mint charges to spend all of it. */
    data class Spendable(val proofs: List<Proof>, val totalSat: Long, val inputFeeSat: Long)

    private val dbFile = File(context.filesDir, "cashu/wallet.sqlite")
    private val lock = Mutex()
    @Volatile private var repository: WalletRepository? = null

    private val _balances = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Sat balance per mint URL. */
    val balances: StateFlow<Map<String, Long>> = _balances.asStateFlow()

    val isOpen: Boolean get() = repository != null

    suspend fun open(mnemonic: String, mints: List<String>) = lock.withLock {
        val repo = repository ?: withContext(Dispatchers.IO) {
            dbFile.parentFile?.mkdirs()
            WalletRepository(mnemonic, WalletStore.Sqlite(dbFile.absolutePath))
        }.also { repository = it }
        for (mint in mints) {
            runCatching { repo.getOrCreateWallet(MintUrl(normalize(mint)), CurrencyUnit.Sat, null) }
                .onFailure { Log.w(TAG, "Could not add mint $mint: ${it.message}") }
        }
        refreshBalances()
    }

    suspend fun refreshBalances() {
        val repo = repository ?: return
        runCatching { repo.getBalances() }
            .onSuccess { all ->
                _balances.value = all.filterKeys { it.unit is CurrencyUnit.Sat }
                    .entries.associate { normalize(it.key.mintUrl.url) to it.value.value.toLong() }
            }
            .onFailure { Log.w(TAG, "Balance refresh failed: ${it.message}") }
    }

    private suspend fun wallet(mint: String): CashuMintWallet {
        val repo = repository ?: throw IllegalStateException("Cashu wallet is not open")
        return repo.getOrCreateWallet(MintUrl(normalize(mint)), CurrencyUnit.Sat, null)
    }

    fun inspect(encodedToken: String): TokenInfo {
        val token = Token.decode(encodedToken)
        val unit = token.unit()
        return TokenInfo(
            mintUrl = normalize(token.mintUrl().url),
            amountSat = token.value().value.toLong(),
            isSat = unit == null || unit is CurrencyUnit.Sat,
        )
    }

    /** Raw-bytes tokens (`crawB`) written as binary NDEF records. */
    fun encodeRawToken(bytes: ByteArray): String = Token.fromRawBytes(bytes).encode()

    suspend fun receive(encodedToken: String): Long {
        val token = Token.decode(encodedToken)
        val received = wallet(token.mintUrl().url).receive(
            token,
            ReceiveOptions(SplitTarget.None, emptyList(), emptyList(), emptyMap()),
        )
        refreshBalances()
        return received.value.toLong()
    }

    suspend fun createMintQuote(mint: String, amountSat: Long, description: String?): MintQuote =
        wallet(mint).mintQuote(PaymentMethod.Bolt11, Amount(amountSat.toULong()), description, null)

    /** Mints ecash once the quote's invoice is paid; returns the amount, or null while unpaid. */
    suspend fun mintIfPaid(mint: String, quoteId: String): Long? {
        val w = wallet(mint)
        val quote = w.checkMintQuote(quoteId)
        return when (quote.state) {
            QuoteState.PAID -> {
                val proofs = w.mint(quoteId, SplitTarget.None, null)
                refreshBalances()
                proofs.sumOf { it.amount.value.toLong() }
            }
            QuoteState.ISSUED -> quote.amountIssued.value.toLong()
            else -> null
        }
    }

    suspend fun meltQuote(mint: String, invoice: String): MeltQuote =
        wallet(mint).meltQuote(PaymentMethod.Bolt11, invoice, null, null)

    suspend fun spendable(mint: String): Spendable {
        val w = wallet(mint)
        val proofs = w.getProofsByStates(listOf(ProofState.UNSPENT))
        val inputFee = proofs.groupBy { it.keysetId }.entries.sumOf { (keysetId, group) ->
            w.calculateFee(group.size.toUInt(), keysetId).value.toLong()
        }
        return Spendable(proofs, proofs.sumOf { it.amount.value.toLong() }, inputFee)
    }

    /** Melts exactly [proofs] (no pre-melt swap); the unused fee reserve returns as change. */
    suspend fun meltProofs(mint: String, quoteId: String, proofs: List<Proof>): FinalizedMelt {
        try {
            return wallet(mint).prepareMeltProofs(quoteId, proofs).confirm()
        } finally {
            refreshBalances()
        }
    }

    /** NUT-18 request in bech32 form when CDK can convert it, else the original `creqA`. */
    fun toBech32Request(creqA: String): String =
        runCatching { PaymentRequest.fromString(creqA).toBech32String() }.getOrDefault(creqA)

    companion object {
        private const val TAG = "CashuService"

        fun normalize(url: String): String = url.trim().trimEnd('/')
    }
}

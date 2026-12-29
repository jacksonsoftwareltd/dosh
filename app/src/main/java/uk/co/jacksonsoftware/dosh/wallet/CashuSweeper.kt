package uk.co.jacksonsoftware.dosh.wallet

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.cashudevkit.QuoteState

/** Moves Cashu ecash out of the mint into the self-custodial Bark wallet over Lightning. */
class CashuSweeper(
    private val bark: BarkService,
    private val cashu: CashuService,
) {
    sealed interface Result {
        /** Bark received the Lightning payment: [amountSat] credited, after [feeSat] of mint and Ark fees. */
        data class Swept(val mint: String, val amountSat: Long, val feeSat: Long) : Result
        /** The mint reports the payment as sent, but Bark has not received it. */
        data class Unconfirmed(val mint: String, val amountSat: Long) : Result
        data class Skipped(val reason: String) : Result
    }

    private val lock = Mutex()

    suspend fun sweep(mint: String): Result = lock.withLock {
        check(bark.isOpen) { "Bark wallet is not open" }
        val spendable = cashu.spendable(mint)
        // Spending ecash costs a per-proof input fee on top of the invoice's fee reserve.
        val available = spendable.totalSat - spendable.inputFeeSat
        if (available < MIN_SWEEP_SAT) return Result.Skipped("Balance below $MIN_SWEEP_SAT sats after mint fees")

        var amount = available - maxOf(MIN_RESERVE_SAT, available / 50)
        repeat(3) {
            if (amount < MIN_SWEEP_SAT) return Result.Skipped("Mint fees exceed the balance")
            val invoice = bark.createInvoice(amount, "Cashu sweep")
            try {
                val quote = cashu.meltQuote(mint, invoice.invoice)
                val shortfall = quote.amount.value.toLong() + quote.feeReserve.value.toLong() - available
                if (shortfall > 0) {
                    bark.cancelLightningReceive(invoice.paymentHash)
                    amount -= shortfall
                    return@repeat
                }
                val melt = cashu.meltProofs(mint, quote.id, spendable.proofs)
                if (melt.state == QuoteState.UNPAID) {
                    bark.cancelLightningReceive(invoice.paymentHash)
                    throw IllegalStateException("The mint could not pay the invoice")
                }
                val settled = awaitSettled(invoice.paymentHash)
                bark.refreshBalances()
                return if (settled) {
                    // The Ark server deducts its Lightning receive fee from what Bark is credited.
                    val credited = runCatching { bark.history().firstOrNull { it.paymentHash == invoice.paymentHash } }
                        .getOrNull()?.effectiveBalanceSats ?: amount
                    Result.Swept(mint, credited, melt.feePaid.value.toLong() + amount - credited)
                } else {
                    Result.Unconfirmed(mint, amount)
                }
            } catch (e: Exception) {
                bark.cancelLightningReceive(invoice.paymentHash)
                throw e
            }
        }
        Result.Skipped("Could not fit the mint's fee reserve")
    }

    /** Sweeps every mint whose balance reached [thresholdSat]. */
    suspend fun sweepAbove(thresholdSat: Long): List<Result> =
        cashu.balances.value.filterValues { it >= thresholdSat }.keys.map { mint ->
            runCatching { sweep(mint) }.getOrElse { Result.Skipped(it.message ?: "Sweep failed") }
        }

    private suspend fun awaitSettled(paymentHash: String): Boolean =
        withTimeoutOrNull(SETTLE_TIMEOUT_MS) {
            while (runCatching { bark.lightningReceiveState(paymentHash).state }.getOrNull() != SETTLED) {
                runCatching { bark.claimLightningReceive(paymentHash, wait = false) }
                delay(2_000)
            }
            true
        } ?: false

    private companion object {
        const val MIN_SWEEP_SAT = 500L
        const val MIN_RESERVE_SAT = 4L
        const val SETTLE_TIMEOUT_MS = 45_000L
        const val SETTLED = "settled"
    }
}

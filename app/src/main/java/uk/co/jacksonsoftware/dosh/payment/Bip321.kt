package uk.co.jacksonsoftware.dosh.payment

import uk.co.jacksonsoftware.dosh.core.Money
import java.math.BigDecimal
import java.net.URLDecoder

/** A payment destination read from a QR code, with the amount the code requests (if any). */
data class ScannedDestination(val destination: String, val amountSat: Long?) {
    /** Lightning invoices carry their own amount. */
    val isInvoice: Boolean get() = destination.startsWith("lnbc") || destination.startsWith("lntb")
}

/** Builds BIP-321 `bitcoin:` URIs bundling every way a customer can pay one charge. */
object Bip321 {
    /**
     * BIP-321 only allows a mainnet address in the URI path, so test-network addresses go in a
     * `tb=` parameter. Use [legacyOnchain] for plain BIP-21 wallets.
     */
    fun build(
        onchainAddress: String? = null,
        amountSat: Long? = null,
        lightning: String? = null,
        ark: String? = null,
        creq: String? = null,
        mainnet: Boolean = true,
    ): String {
        val params = buildList {
            if (amountSat != null && amountSat > 0) add("amount=" + Money.satsToBtc(amountSat))
            lightning?.let { add("lightning=$it") }
            ark?.let { add("ark=$it") }
            creq?.let { add("creq=$it") }
            if (!mainnet) onchainAddress?.let { add("tb=$it") }
        }
        val path = if (mainnet) onchainAddress.orEmpty() else ""
        val query = if (params.isEmpty()) "" else params.joinToString("&", prefix = "?")
        return "bitcoin:$path$query"
    }

    /** Classic BIP-21 on-chain request (address in the path on every network). */
    fun legacyOnchain(address: String, amountSat: Long): String =
        "bitcoin:$address?amount=" + Money.satsToBtc(amountSat)

    /**
     * Picks one destination from a scanned QR code: from a `bitcoin:` URI its Ark address, else its
     * Lightning invoice, else its on-chain address. Other text is returned without a `lightning:` prefix.
     */
    fun parseScan(text: String): ScannedDestination {
        val trimmed = text.trim()
        val scheme = trimmed.substringBefore(':', "").lowercase()
        if (scheme != "bitcoin") {
            return ScannedDestination(singleCase(if (scheme == "lightning") trimmed.substringAfter(':') else trimmed), null)
        }
        val params = trimmed.substringAfter('?', "").split('&').mapNotNull { pair ->
            val key = pair.substringBefore('=', "").lowercase()
            val value = pair.substringAfter('=')
            if (key.isEmpty()) null else key to runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }.toMap()
        val amount = params["amount"]
            ?.let { runCatching { BigDecimal(it).movePointRight(8).longValueExact() }.getOrNull() }
            ?.takeIf { it > 0 }
        params["ark"]?.let { return ScannedDestination(singleCase(it), amount) }
        params["lightning"]?.let { return ScannedDestination(singleCase(it), null) }
        val address = trimmed.substringAfter(':').substringBefore('?').ifEmpty { params["bc"] ?: params["tb"].orEmpty() }
        return ScannedDestination(singleCase(address), amount)
    }

    // QR codes often upper-case bech32 strings; base58 addresses are mixed case.
    private fun singleCase(s: String) = if (s == s.uppercase()) s.lowercase() else s
}

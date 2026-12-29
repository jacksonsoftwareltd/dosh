package uk.co.jacksonsoftware.dosh.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

data class Fiat(val code: String, val symbol: String, val decimals: Int)

object Money {
    const val SATS_PER_BTC = 100_000_000L

    /** Currencies offered by the mempool.space price feed. */
    val FIATS = listOf(
        Fiat("GBP", "£", 2),
        Fiat("USD", "$", 2),
        Fiat("EUR", "€", 2),
        Fiat("CAD", "CA$", 2),
        Fiat("AUD", "A$", 2),
        Fiat("CHF", "CHF ", 2),
        Fiat("JPY", "¥", 0),
    )

    fun fiat(code: String): Fiat = FIATS.firstOrNull { it.code == code } ?: FIATS.first()

    /** Converts minor fiat units (e.g. pence) to sats at [btcPrice] (fiat per BTC). */
    fun fiatMinorToSats(minor: Long, fiat: Fiat, btcPrice: Double): Long {
        if (btcPrice <= 0.0 || minor <= 0) return 0
        return BigDecimal(minor).movePointLeft(fiat.decimals)
            .multiply(BigDecimal(SATS_PER_BTC))
            .divide(BigDecimal.valueOf(btcPrice), 0, RoundingMode.HALF_UP)
            .toLong()
    }

    fun satsToFiatMinor(sats: Long, fiat: Fiat, btcPrice: Double): Long {
        if (btcPrice <= 0.0) return 0
        return BigDecimal(sats).multiply(BigDecimal.valueOf(btcPrice))
            .movePointRight(fiat.decimals)
            .divide(BigDecimal(SATS_PER_BTC), 0, RoundingMode.HALF_UP)
            .toLong()
    }

    fun formatSats(sats: Long): String =
        NumberFormat.getIntegerInstance(Locale.UK).format(sats) + " sats"

    fun formatFiat(minor: Long, fiat: Fiat): String {
        val format = NumberFormat.getNumberInstance(Locale.UK).apply {
            minimumFractionDigits = fiat.decimals
            maximumFractionDigits = fiat.decimals
        }
        return fiat.symbol + format.format(BigDecimal(minor).movePointLeft(fiat.decimals))
    }

    /** Decimal BTC for BIP-321 `amount`, without trailing zeros. */
    fun satsToBtc(sats: Long): String =
        BigDecimal(sats).movePointLeft(8).stripTrailingZeros().toPlainString()
}

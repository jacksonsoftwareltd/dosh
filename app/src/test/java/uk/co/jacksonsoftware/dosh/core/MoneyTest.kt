package uk.co.jacksonsoftware.dosh.core

import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyTest {
    private val gbp = Money.fiat("GBP")

    @Test
    fun `fiat converts to sats at the given price`() {
        // £61,955 per BTC: £12.34 ≈ 19,918 sats
        assertEquals(19_918, Money.fiatMinorToSats(1_234, gbp, 61_955.0))
        assertEquals(0, Money.fiatMinorToSats(1_234, gbp, 0.0))
    }

    @Test
    fun `sats convert back to fiat minor units`() {
        assertEquals(1_234, Money.satsToFiatMinor(19_918, gbp, 61_955.0))
        assertEquals(13_052, Money.satsToFiatMinor(100_000, Money.fiat("JPY"), 13_051_922.0))
    }

    @Test
    fun `amounts are formatted for display`() {
        assertEquals("£1,234.50", Money.formatFiat(123_450, gbp))
        assertEquals("12,345 sats", Money.formatSats(12_345))
        assertEquals("¥500", Money.formatFiat(500, Money.fiat("JPY")))
    }

    @Test
    fun `btc amounts drop trailing zeros`() {
        assertEquals("0.0001", Money.satsToBtc(10_000))
        assertEquals("1", Money.satsToBtc(100_000_000))
        assertEquals("0.00000001", Money.satsToBtc(1))
    }
}

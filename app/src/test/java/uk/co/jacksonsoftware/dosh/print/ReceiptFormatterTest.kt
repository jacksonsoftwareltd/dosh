package uk.co.jacksonsoftware.dosh.print

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jacksonsoftware.dosh.payment.PaymentRecord
import uk.co.jacksonsoftware.dosh.payment.Rail

class ReceiptFormatterTest {
    private val header = ReceiptHeader("Corner Cafe", "1 High St\nLeeds", "Thank you!", "signet", isTestnet = true)

    private fun record(rail: Rail = Rail.LIGHTNING, confirmed: Boolean = true) = PaymentRecord(
        id = "a1b2c3d4",
        createdAt = 1_792_412_711_000,
        amountSat = 19_918,
        receivedSat = 19_918,
        fiatCode = "GBP",
        fiatMinor = 1_234,
        btcPrice = 61_955.0,
        rail = rail,
        confirmed = confirmed,
        reference = "3f2a" + "0".repeat(56) + "9c1d",
        note = null,
    )

    @Test
    fun `rows are padded to the paper width`() {
        val row = ReceiptFormatter.row("TOTAL", "£12.34")
        assertEquals(ReceiptFormatter.WIDTH, row.length)
        assertTrue(row.startsWith("TOTAL") && row.endsWith("£12.34"))
    }

    @Test
    fun `receipt number survives reload without exposing session id, payment references or notes`() {
        for (rail in Rail.entries) {
            val sale = record(rail).copy(note = "Held by mint private.example")
            val reloaded = PaymentRecord.fromJson(sale.toJson())
            val number = requireNotNull(sale.receiptId)
            val lines = ReceiptFormatter.format(reloaded, header).map { it.text }
            assertTrue(lines.contains(ReceiptFormatter.row("Receipt", number.uppercase())))
            assertTrue(lines.none { it.startsWith("Ref ") || it.contains("private.example") })
            assertEquals(ReceiptFormatter.format(sale.copy(reference = null, note = null, id = "another"), header),
                ReceiptFormatter.format(reloaded, header))
        }
    }

    @Test
    fun `legacy reprints omit shared ids but preserve replaceability warnings`() {
        val legacy = record(Rail.ONCHAIN, false).copy(note = "Unconfirmed and replaceable (RBF)").toJson()
        legacy.remove("receiptId")
        val lines = ReceiptFormatter.format(PaymentRecord.fromJson(legacy), header).map { it.text }
        assertTrue(lines.none { it.startsWith("Receipt") || it.startsWith("Ref ") })
        assertTrue(lines.contains(ReceiptFormatter.row("Status", "Unconfirmed (RBF)")))
    }

    @Test
    fun `receipt shows totals, rail and test network warning`() {
        val receipt = ReceiptFormatter.format(record(), header)
        val lines = receipt.map { it.text }
        assertEquals("Corner Cafe", lines.first())
        assertTrue(lines.contains("SIGNET - NOT REAL BITCOIN"))
        val total = lines.indexOf("TOTAL")
        assertEquals(ReceiptLine("£12.34", ReceiptLine.Align.CENTER, bold = true, large = true), receipt[total + 1])
        assertEquals(ReceiptLine("19,918 sats", ReceiptLine.Align.CENTER), receipt[total + 2])
        assertTrue(lines.contains(ReceiptFormatter.row("Paid with", "Lightning")))
        assertTrue(lines.all { it.length <= ReceiptFormatter.WIDTH })
    }

    @Test
    fun `sats only receipt has a single prominent total and preserves overpayment`() {
        val sale = record(Rail.ARK).copy(fiatCode = null, fiatMinor = null, btcPrice = null, receivedSat = 20_000)
        val receipt = ReceiptFormatter.format(sale, header.copy(isTestnet = false))
        val total = receipt.single { it.text == "19,918 sats" }
        assertTrue(total.large && total.bold && total.align == ReceiptLine.Align.CENTER)
        assertTrue(receipt.any { it.text == ReceiptFormatter.row("Received", "20,000 sats") })
        assertTrue(receipt.none { it.text.contains("NOT REAL BITCOIN") })
    }

    @Test
    fun `unconfirmed on-chain payments are flagged`() {
        val receipt = ReceiptFormatter.format(record(Rail.ONCHAIN, confirmed = false), header)
        val payment = receipt.indexOfFirst { it.text == ReceiptFormatter.row("Paid with", "On-chain") }
        assertEquals(ReceiptLine(ReceiptFormatter.row("Status", "Unconfirmed"), bold = true), receipt[payment + 1])
    }
}

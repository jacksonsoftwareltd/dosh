package uk.co.jacksonsoftware.dosh.print

import uk.co.jacksonsoftware.dosh.core.Money
import uk.co.jacksonsoftware.dosh.payment.PaymentRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReceiptLine(
    val text: String,
    val align: Align = Align.LEFT,
    val bold: Boolean = false,
    val large: Boolean = false,
) {
    enum class Align { LEFT, CENTER, RIGHT }
}

data class ReceiptHeader(
    val merchantName: String,
    val merchantAddress: String,
    val footer: String,
    val networkName: String,
    val isTestnet: Boolean,
)

/** Lays out a sale receipt for a 58 mm (32 column) thermal printer. */
object ReceiptFormatter {
    const val WIDTH = 32

    fun format(record: PaymentRecord, header: ReceiptHeader, locale: Locale = Locale.UK): List<ReceiptLine> {
        val lines = mutableListOf<ReceiptLine>()
        lines += ReceiptLine(header.merchantName, ReceiptLine.Align.CENTER, bold = true, large = header.merchantName.length <= 24)
        header.merchantAddress.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { lines += ReceiptLine(it, ReceiptLine.Align.CENTER) }
        if (header.isTestnet) {
            lines += ReceiptLine("${header.networkName.uppercase()} - NOT REAL BITCOIN", ReceiptLine.Align.CENTER, bold = true)
        }
        lines += divider()
        val fiat = record.fiatCode?.let(Money::fiat)
        val sats = Money.formatSats(record.amountSat)
        val total = if (fiat != null && record.fiatMinor != null) {
            Money.formatFiat(record.fiatMinor, fiat)
        } else {
            sats
        }
        lines += ReceiptLine("TOTAL", ReceiptLine.Align.CENTER)
        lines += ReceiptLine(total, ReceiptLine.Align.CENTER, bold = true, large = true)
        if (fiat != null && record.fiatMinor != null) lines += ReceiptLine(sats, ReceiptLine.Align.CENTER)
        lines += divider()
        lines += ReceiptLine(row("Paid with", record.rail.label), bold = true)
        if (!record.confirmed) {
            val status = if (record.note == "Unconfirmed and replaceable (RBF)") "Unconfirmed (RBF)" else "Unconfirmed"
            lines += ReceiptLine(row("Status", status), bold = true)
        }
        if (record.receivedSat != record.amountSat) {
            lines += ReceiptLine(row("Received", Money.formatSats(record.receivedSat)))
        }
        if (fiat != null && record.btcPrice != null) {
            val rate = Money.formatFiat(Math.round(record.btcPrice * Math.pow(10.0, fiat.decimals.toDouble())), fiat)
            lines += ReceiptLine(row("Rate", "$rate/BTC"))
        }
        lines += divider()
        val date = SimpleDateFormat("dd/MM/yyyy HH:mm", locale).format(Date(record.createdAt))
        lines += ReceiptLine(row("Date", date))
        record.receiptId?.let { lines += ReceiptLine(row("Receipt", it.uppercase(locale))) }
        lines += divider()
        header.footer.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { lines += ReceiptLine(it, ReceiptLine.Align.CENTER) }
        return lines
    }

    fun row(left: String, right: String, width: Int = WIDTH): String {
        val space = width - left.length - right.length
        return if (space >= 1) left + " ".repeat(space) + right else "$left $right"
    }

    private fun divider() = ReceiptLine("-".repeat(WIDTH))
}

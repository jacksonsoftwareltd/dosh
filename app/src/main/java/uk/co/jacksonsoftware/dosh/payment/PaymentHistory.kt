package uk.co.jacksonsoftware.dosh.payment

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class Rail(val label: String, val custodial: Boolean) {
    LIGHTNING("Lightning", false),
    ARK("Ark", false),
    ONCHAIN("On-chain", false),
    CASHU("Cashu ecash", true),
    CASHU_LIGHTNING("Lightning via mint", true),
}

data class PaymentRecord(
    val id: String,
    val createdAt: Long,
    val amountSat: Long,
    val receivedSat: Long,
    val fiatCode: String?,
    val fiatMinor: Long?,
    val btcPrice: Double?,
    val rail: Rail,
    val confirmed: Boolean,
    val reference: String?,
    val note: String?,
    val receiptId: String? = UUID.randomUUID().toString().substringBefore('-'),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("receiptId", receiptId)
        .put("createdAt", createdAt)
        .put("amountSat", amountSat)
        .put("receivedSat", receivedSat)
        .put("fiatCode", fiatCode)
        .put("fiatMinor", fiatMinor)
        .put("btcPrice", btcPrice)
        .put("rail", rail.name)
        .put("confirmed", confirmed)
        .put("reference", reference)
        .put("note", note)

    companion object {
        fun fromJson(o: JSONObject) = PaymentRecord(
            id = o.getString("id"),
            receiptId = o.optString("receiptId").takeIf { it.isNotEmpty() },
            createdAt = o.getLong("createdAt"),
            amountSat = o.getLong("amountSat"),
            receivedSat = o.optLong("receivedSat", o.getLong("amountSat")),
            fiatCode = o.optString("fiatCode").takeIf { o.has("fiatCode") && it.isNotEmpty() },
            fiatMinor = if (o.has("fiatMinor")) o.getLong("fiatMinor") else null,
            btcPrice = if (o.has("btcPrice")) o.getDouble("btcPrice") else null,
            rail = Rail.valueOf(o.getString("rail")),
            confirmed = o.optBoolean("confirmed", true),
            reference = o.optString("reference").takeIf { o.has("reference") && it.isNotEmpty() },
            note = o.optString("note").takeIf { o.has("note") && it.isNotEmpty() },
        )
    }
}

/** Sales ledger kept on device (newest first). */
class PaymentHistory(context: Context) {
    private val file = File(context.filesDir, "payments.json")
    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<PaymentRecord>> = _records.asStateFlow()

    @Synchronized
    fun add(record: PaymentRecord) {
        val next = listOf(record) + _records.value
        persist(next)
        _records.value = next
    }

    private fun load(): List<PaymentRecord> = runCatching {
        if (!file.exists()) return emptyList()
        val array = JSONArray(file.readText())
        (0 until array.length()).map { PaymentRecord.fromJson(array.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun persist(records: List<PaymentRecord>) {
        val array = JSONArray()
        records.forEach { array.put(it.toJson()) }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(array.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(array.toString())
            tmp.delete()
        }
    }
}

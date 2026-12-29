package uk.co.jacksonsoftware.dosh.payment

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException

/** Watches a single on-chain receive address through an Esplora REST API (mempool + chain). */
class EsploraClient(private val baseUrl: String, private val http: OkHttpClient) {
    data class Funding(val txid: String, val valueSat: Long, val confirmed: Boolean, val signalsRbf: Boolean)

    suspend fun fundingTo(address: String): List<Funding> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$baseUrl/address/$address/txs").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Esplora HTTP ${response.code}")
            parseFunding(response.body.string(), address)
        }
    }

    companion object {
        fun parseFunding(json: String, address: String): List<Funding> {
            val txs = JSONArray(json)
            return (0 until txs.length()).mapNotNull { i ->
                val tx = txs.getJSONObject(i)
                val outputs = tx.getJSONArray("vout")
                var value = 0L
                for (j in 0 until outputs.length()) {
                    val output = outputs.getJSONObject(j)
                    if (output.optString("scriptpubkey_address") == address) value += output.getLong("value")
                }
                if (value == 0L) return@mapNotNull null
                val inputs = tx.getJSONArray("vin")
                val rbf = (0 until inputs.length()).any {
                    inputs.getJSONObject(it).optLong("sequence", 0xffffffffL) < 0xfffffffeL
                }
                Funding(
                    txid = tx.getString("txid"),
                    valueSat = value,
                    confirmed = tx.optJSONObject("status")?.optBoolean("confirmed") == true,
                    signalsRbf = rbf,
                )
            }
        }
    }
}

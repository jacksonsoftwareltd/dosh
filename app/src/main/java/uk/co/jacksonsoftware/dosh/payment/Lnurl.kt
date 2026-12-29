package uk.co.jacksonsoftware.dosh.payment

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import uk.co.jacksonsoftware.dosh.core.Bech32
import java.net.URLEncoder

class LnurlException(message: String) : Exception(message)

/** LNURL helpers (LUD-01/03/17) used for Bolt Card style LNURL-withdraw tap payments. */
object Lnurl {
    data class WithdrawRequest(
        val callback: String,
        val k1: String,
        val minWithdrawableMsat: Long,
        val maxWithdrawableMsat: Long,
        val defaultDescription: String,
    )

    /** Resolves `lnurlw://`, `lightning:LNURL1…` and bech32 LNURLs to the service URL, or null. */
    fun toServiceUrl(raw: String): String? {
        var s = raw.trim()
        if (s.startsWith("lightning:", ignoreCase = true)) s = s.substring("lightning:".length)
        val lower = s.lowercase()
        return when {
            LUD17_SCHEMES.any { lower.startsWith(it) } -> {
                val rest = s.substringAfter("://")
                val host = rest.substringBefore('/').substringBefore('?')
                (if (host.endsWith(".onion")) "http://" else "https://") + rest
            }
            lower.startsWith("lnurl1") -> runCatching {
                val (hrp, data) = Bech32.decode(lower)
                if (hrp == "lnurl") String(data, Charsets.UTF_8) else null
            }.getOrNull()
            else -> null
        }
    }

    fun parseWithdrawRequest(json: JSONObject): WithdrawRequest {
        if (json.optString("status").equals("ERROR", ignoreCase = true)) {
            throw LnurlException(json.optString("reason", "LNURL service error"))
        }
        val tag = json.optString("tag")
        if (tag != "withdrawRequest") throw LnurlException("Not an LNURL-withdraw tag ($tag)")
        return WithdrawRequest(
            callback = json.getString("callback"),
            k1 = json.getString("k1"),
            minWithdrawableMsat = json.optLong("minWithdrawable", 0),
            maxWithdrawableMsat = json.getLong("maxWithdrawable"),
            defaultDescription = json.optString("defaultDescription", ""),
        )
    }

    fun callbackUrl(request: WithdrawRequest, invoice: String): String {
        val separator = if (request.callback.contains('?')) '&' else '?'
        return request.callback + separator + "k1=" + encode(request.k1) + "&pr=" + encode(invoice)
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private val LUD17_SCHEMES = listOf("lnurlw://", "lnurlp://", "lnurlc://", "keyauth://")
}

class LnurlWithdrawClient(private val http: OkHttpClient) {
    suspend fun fetch(serviceUrl: String): Lnurl.WithdrawRequest =
        withContext(Dispatchers.IO) { Lnurl.parseWithdrawRequest(getJson(serviceUrl)) }

    suspend fun submit(request: Lnurl.WithdrawRequest, invoice: String) = withContext(Dispatchers.IO) {
        val json = getJson(Lnurl.callbackUrl(request, invoice))
        if (!json.optString("status").equals("OK", ignoreCase = true)) {
            throw LnurlException(json.optString("reason", "Withdraw rejected"))
        }
    }

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        http.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (body.isBlank()) throw LnurlException("HTTP ${response.code} from card service")
            return runCatching { JSONObject(body) }
                .getOrElse { throw LnurlException("Invalid response from card service (HTTP ${response.code})") }
        }
    }
}

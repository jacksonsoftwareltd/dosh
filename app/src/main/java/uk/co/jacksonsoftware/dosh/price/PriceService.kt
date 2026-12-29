package uk.co.jacksonsoftware.dosh.price

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/** BTC exchange rates from mempool.space, refreshed every few minutes. */
class PriceService(private val http: OkHttpClient, private val scope: CoroutineScope) {
    data class Prices(val perBtc: Map<String, Double>, val fetchedAt: Long)

    private val _prices = MutableStateFlow<Prices?>(null)
    val prices: StateFlow<Prices?> = _prices.asStateFlow()

    fun start() {
        scope.launch {
            while (isActive) {
                try {
                    refresh()
                } catch (e: Exception) {
                    Log.w(TAG, "Price refresh failed: ${e.message}")
                }
                delay(if (_prices.value == null) 30_000 else 5 * 60_000)
            }
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(URL).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val json = JSONObject(response.body.string())
            val rates = json.keys().asSequence()
                .filter { it != "time" }
                .associateWith { json.getDouble(it) }
                .filterValues { it > 0 }
            _prices.value = Prices(rates, System.currentTimeMillis())
        }
    }

    private companion object {
        const val TAG = "PriceService"
        const val URL = "https://mempool.space/api/v1/prices"
    }
}

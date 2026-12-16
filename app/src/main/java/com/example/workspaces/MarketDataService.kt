package com.example.workspaces

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class CryptoTicker(
    val id: String,
    val symbol: String,
    val priceUsd: Double,
    val change24h: Double
)

data class MarketSnapshot(
    val tickers: List<CryptoTicker>,
    val fetchedAtMillis: Long,
    val sourceNotice: String,
    val isDelayedOrUnavailable: Boolean
)

object MarketDataService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun fetchCryptoMarketSnapshot(): MarketSnapshot = withContext(Dispatchers.IO) {
        val url = "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum,solana,binancecoin,ripple&vs_currencies=usd&include_24hr_change=true"
        try {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext MarketSnapshot(
                        tickers = emptyList(),
                        fetchedAtMillis = System.currentTimeMillis(),
                        sourceNotice = "Market feed unavailable (HTTP ${resp.code}). Live quotes delayed.",
                        isDelayedOrUnavailable = true
                    )
                }
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                val defs = listOf(
                    "bitcoin" to "BTC",
                    "ethereum" to "ETH",
                    "solana" to "SOL",
                    "binancecoin" to "BNB",
                    "ripple" to "XRP"
                )
                val list = defs.mapNotNull { (id, sym) ->
                    if (!json.has(id)) return@mapNotNull null
                    val obj = json.getJSONObject(id)
                    CryptoTicker(
                        id = id,
                        symbol = sym,
                        priceUsd = obj.optDouble("usd", 0.0),
                        change24h = obj.optDouble("usd_24h_change", 0.0)
                    )
                }
                MarketSnapshot(
                    tickers = list,
                    fetchedAtMillis = System.currentTimeMillis(),
                    sourceNotice = "Public CoinGecko spot feed (delayed 1–5 min • not financial advice).",
                    isDelayedOrUnavailable = true
                )
            }
        } catch (e: Exception) {
            MarketSnapshot(
                tickers = emptyList(),
                fetchedAtMillis = System.currentTimeMillis(),
                sourceNotice = "Live market feed unreachable: ${e.localizedMessage ?: "Offline"}.",
                isDelayedOrUnavailable = true
            )
        }
    }

    suspend fun fetchBriefWeather(city: String): String = withContext(Dispatchers.IO) {
        try {
            val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=${java.net.URLEncoder.encode(city, "UTF-8")}&count=1"
            val geoReq = Request.Builder().url(geoUrl).get().build()
            val geoJson = client.newCall(geoReq).execute().use { r ->
                if (!r.isSuccessful) return@withContext "Weather unavailable for $city (HTTP ${r.code})."
                JSONObject(r.body?.string().orEmpty())
            }
            val first = geoJson.optJSONArray("results")?.optJSONObject(0)
                ?: return@withContext "City \"$city\" not found in weather geocoder."
            val lat = first.getDouble("latitude")
            val lon = first.getDouble("longitude")
            val resolvedName = first.optString("name", city)

            val wxUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
            val wxJson = client.newCall(Request.Builder().url(wxUrl).get().build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext "Weather feed unavailable."
                JSONObject(r.body?.string().orEmpty())
            }
            val cw = wxJson.optJSONObject("current_weather")
                ?: return@withContext "No current weather readings available."
            val temp = cw.optDouble("temperature", 0.0)
            val wind = cw.optDouble("windspeed", 0.0)
            "$resolvedName: ${temp}°C, Wind ${wind} km/h"
        } catch (_: Exception) {
            "Weather unavailable (offline or network restricted)."
        }
    }
}

package com.mrcvpn.app.core.network

import com.mrcvpn.app.core.model.IpInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches the public IP (and coarse country/city/ISP) seen by a public
 * resolver, so the user can verify traffic really exits via the VPN.
 * Any failure is surfaced to the UI as an error — nothing is faked.
 */
object IpInfoClient {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetch(): IpInfo = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        for (url in listOf("https://ipapi.co/json/", "https://ip-api.com/json/?fields=status,message,country,countryCode,city,query,isp")) {
            try {
                return@withContext parse(fetchText(url))
            } catch (e: Exception) {
                errors += e.message ?: e.javaClass.simpleName
            }
        }
        throw IllegalStateException(errors.joinToString("; ").ifBlank { "IP lookup failed" })
    }

    private fun fetchText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "MRCVPN/1.0")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            return response.body?.string() ?: throw IllegalStateException("Empty response")
        }
    }

    private fun parse(text: String): IpInfo {
        val json = JSONObject(text)
        if (json.optString("status") == "fail") {
            throw IllegalStateException(json.optString("message", "IP lookup failed"))
        }
        // ipapi.co: ip/country_name/country_code/city/org
        // ip-api.com: query/country/countryCode/city/isp
        val ip = json.optString("ip").ifBlank { json.optString("query") }
        if (ip.isBlank()) throw IllegalStateException("IP lookup returned no address")
        return IpInfo(
            ip = ip,
            country = json.optString("country_name").ifBlank { json.optString("country") }.ifBlank { null },
            countryCode = json.optString("country_code").ifBlank { json.optString("countryCode") }.ifBlank { null },
            city = json.optString("city").ifBlank { null },
            isp = json.optString("org").ifBlank { json.optString("isp") }.ifBlank { null },
        )
    }
}

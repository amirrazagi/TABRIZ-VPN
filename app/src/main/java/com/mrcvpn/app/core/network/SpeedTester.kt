package com.mrcvpn.app.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.util.concurrent.TimeUnit

data class SpeedResult(val pingMs: Int, val downloadMbps: Double, val uploadMbps: Double)

/**
 * Real download/upload measurement against Cloudflare's public speed
 * endpoints. When the VPN tunnel is up this traffic goes through it (the
 * app's own sockets are excluded from split-tunneling bypass by the VPN
 * service only for the core itself; measurement sockets follow the normal
 * routing and the UI states which path was measured).
 */
object SpeedTester {

    enum class Phase { PING, DOWNLOAD, UPLOAD }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun run(
        downloadBytes: Int = 5_000_000,
        uploadBytes: Int = 2_000_000,
        onPhase: (Phase) -> Unit = {},
    ): SpeedResult = withContext(Dispatchers.IO) {
        onPhase(Phase.PING)
        val pingMs = measurePing()

        onPhase(Phase.DOWNLOAD)
        val downloadMbps = measureDownload(downloadBytes)

        onPhase(Phase.UPLOAD)
        val uploadMbps = measureUpload(uploadBytes)

        SpeedResult(pingMs, downloadMbps, uploadMbps)
    }

    private fun measurePing(): Int {
        val urls = listOf(
            "https://www.gstatic.com/generate_204",
            "https://speed.cloudflare.com/__down?bytes=0",
            "https://www.google.com/generate_204"
        )
        var lastError: Exception? = null
        for (url in urls) {
            try {
                val start = System.nanoTime()
                val request = Request.Builder().url(url).head().build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful && response.code != 204) {
                        lastError = IllegalStateException("HTTP ${response.code}")
                        return@use
                    }
                }
                if (lastError == null) {
                    return ((System.nanoTime() - start) / 1_000_000).toInt()
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Ping failed")
    }

    private fun measureDownload(bytes: Int): Double {
        val url = "https://speed.cloudflare.com/__down?bytes=$bytes"
        val request = Request.Builder().url(url).build()
        var received = 0L
        val start = System.nanoTime()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("Empty response")
            val input = body.byteStream()
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                received += read
            }
        }
        val seconds = (System.nanoTime() - start) / 1_000_000_000.0
        if (received == 0L || seconds <= 0) throw IllegalStateException("No data received")
        return received * 8.0 / seconds / 1_000_000.0
    }

    private fun measureUpload(bytes: Int): Double {
        val payload = ByteArray(bytes) { (it % 251).toByte() }
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = payload.size.toLong()
            override fun writeTo(sink: BufferedSink) {
                sink.write(payload)
                sink.flush()
            }
        }
        val request = Request.Builder()
            .url("https://speed.cloudflare.com/__up")
            .post(body)
            .build()
        val start = System.nanoTime()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
        }
        val seconds = (System.nanoTime() - start) / 1_000_000_000.0
        if (seconds <= 0) throw IllegalStateException("Upload timed out")
        return bytes * 8.0 / seconds / 1_000_000.0
    }
}

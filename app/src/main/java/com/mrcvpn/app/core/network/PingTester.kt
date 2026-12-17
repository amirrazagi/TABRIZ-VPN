package com.mrcvpn.app.core.network

import com.mrcvpn.app.core.model.ServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.system.measureTimeMillis

/**
 * Measures real TCP connect latency to each server (DNS resolution + TCP
 * handshake). Android cannot send ICMP echo without root/system privileges,
 * so this is the honest latency signal available off-device — while the VPN
 * is connected the app instead uses the core's own HTTP URL-test through the
 * tunnel (libbox `urlTest`), which measures the full proxy path.
 */
object PingTester {

    suspend fun testOne(config: ServerConfig, timeoutMs: Int = 3500): Int? =
        withContext(Dispatchers.IO) {
            if (config.server.isBlank()) return@withContext null
            try {
                var result: Int? = null
                val elapsed = measureTimeMillis {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(config.server, config.port), timeoutMs)
                        result = 0 // replaced below via outer measurement
                    }
                }
                @Suppress("UNUSED_EXPRESSION")
                result
                elapsed.toInt().takeIf { it >= 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    suspend fun testMany(
        configs: List<ServerConfig>,
        timeoutMs: Int = 3500,
        concurrency: Int = 12,
    ): Map<Long, Int> = coroutineScope {
        val chunks = configs.chunked(concurrency.coerceAtLeast(1))
        val results = mutableMapOf<Long, Int>()
        for (chunk in chunks) {
            val deferred = chunk.map { config ->
                async(Dispatchers.IO) { config.id to testOne(config, timeoutMs) }
            }
            for ((id, ping) in deferred.awaitAll()) {
                if (ping != null) results[id] = ping
            }
        }
        results
    }
}

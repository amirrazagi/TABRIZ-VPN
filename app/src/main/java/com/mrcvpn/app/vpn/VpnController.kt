package com.mrcvpn.app.vpn

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.VpnStatus
import com.mrcvpn.app.core.network.PingTester
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Tiny facade used by the UI layer to talk to [MrcVpnService]. The actual
 * `VpnService.prepare()` permission flow must be driven by an Activity —
 * callers check it first and only call [start] once permission is granted.
 */
object VpnController {

    fun start(context: Context, serverId: Long?) {
        val intent = Intent(context, MrcVpnService::class.java).apply {
            action = MrcVpnService.ACTION_START
            serverId?.let { putExtra(MrcVpnService.EXTRA_SERVER_ID, it) }
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context, MrcVpnService::class.java).apply {
            action = MrcVpnService.ACTION_STOP
        }
        // stopService path is enough here; the command also works via
        // startService on already-running services, but we prefer the
        // explicit stop so a not-running service never gets created.
        context.stopService(intent)
        MrcVpnService.activeService?.requestStop()
    }

    /**
     * Selects a different server. When the tunnel is up this switches the
     * sing-box selector group in place (no reconnect); otherwise it just
     * records the choice for the next connect (handled by the caller via
     * settings).
     */
    fun switchServer(context: Context, serverId: Long): Boolean {
        val service = MrcVpnService.activeService
        return if (service != null && VpnStateBus.state.value.status == VpnStatus.CONNECTED) {
            service.switchServer(serverId)
        } else {
            false
        }
    }

    fun urlTest(callback: (Map<Long, Int>) -> Unit) {
        val service = MrcVpnService.activeService
        if (service == null) {
            callback(emptyMap())
        } else {
            service.runUrlTest(callback)
        }
    }

    fun isConnected(): Boolean =
        VpnStateBus.state.value.status == VpnStatus.CONNECTED

    /**
     * Finds the fastest connectable server. While connected this uses the
     * core's URL-test through the tunnel; otherwise real TCP-connect timing.
     * Returns the server plus its measured latency, or null when nothing
     * answered.
     */
    suspend fun findFastest(servers: List<ServerConfig>): Pair<ServerConfig, Int>? {
        val candidates = servers.filter { it.isConnectable }
        if (candidates.isEmpty()) return null
        val delays: Map<Long, Int> = if (isConnected()) {
            suspendCancellableCoroutine { cont ->
                urlTest { result ->
                    if (cont.isActive) cont.resume(result)
                }
            }
        } else {
            PingTester.testMany(candidates)
        }
        if (delays.isEmpty()) return null
        val best = delays.entries.minByOrNull { it.value } ?: return null
        val server = candidates.firstOrNull { it.id == best.key } ?: return null
        return server to best.value
    }
}

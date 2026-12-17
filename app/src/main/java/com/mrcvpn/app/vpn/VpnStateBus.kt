package com.mrcvpn.app.vpn

import com.mrcvpn.app.core.model.VpnStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LogLine(
    val timeMs: Long,
    val source: String,
    val message: String,
)

/**
 * Shared, observable VPN state. The [MrcVpnService] publishes here and the
 * Compose UI collects. Same-process by design (the service and UI live in
 * one app process), which keeps server switching and URL-tests simple and
 * avoids any IPC surface.
 *
 * Log lines are sanitised: anything that looks like a credential, token or
 * URL userinfo is redacted before it is stored or shown.
 */
object VpnStateBus {

    data class UiState(
        val status: VpnStatus = VpnStatus.DISCONNECTED,
        val serverId: Long? = null,
        val serverName: String? = null,
        val connectedAtMs: Long? = null,
        val upSpeedBps: Long = 0,
        val downSpeedBps: Long = 0,
        val sessionUpBytes: Long = 0,
        val sessionDownBytes: Long = 0,
        val connections: Int = 0,
        val errorMessage: String? = null,
        val retryAttempt: Int = 0,
        /** Per-server latency from the most recent connected URL-test. */
        val urlTestDelays: Map<Long, Int> = emptyMap(),
        val isUrlTesting: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _logs = MutableStateFlow<List<LogLine>>(emptyList())
    val logs: StateFlow<List<LogLine>> = _logs.asStateFlow()

    @Volatile
    var serviceRunning: Boolean = false
        private set

    fun update(transform: (UiState) -> UiState) {
        _state.update(transform)
    }

    fun setRunning(running: Boolean) {
        serviceRunning = running
    }

    fun resetTraffic() {
        _state.update {
            it.copy(upSpeedBps = 0, downSpeedBps = 0, sessionUpBytes = 0, sessionDownBytes = 0)
        }
    }

    fun log(source: String, message: String) {
        val line = LogLine(
            timeMs = System.currentTimeMillis(),
            source = source,
            message = sanitize(message),
        )
        _logs.update { current ->
            val next = if (current.size >= MAX_LOG_LINES) {
                current.drop(current.size - MAX_LOG_LINES + 1)
            } else {
                current
            }
            next + line
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    /**
     * Redacts URL userinfo (`scheme://user:pass@host`), long credential-looking
     * tokens, and `password=…`/`uuid=…`-style assignments. Subscription URLs
     * must never end up in logs or bug reports.
     */
    fun sanitize(message: String): String {
        var out = message
        out = Regex("([a-zA-Z][a-zA-Z0-9+.-]*://)[^\\s/@]+@").replace(out, "$1***@")
        out = Regex(
            "(?i)(password|passwd|pwd|uuid|token|secret|psk|private[-_]?key|public[-_]?key|preshared[-_]?key)" +
                "(\\s*[:=]\\s*)([^\\s,;]+)"
        ).replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}***"
        }
        return out
    }

    private const val MAX_LOG_LINES = 600
}

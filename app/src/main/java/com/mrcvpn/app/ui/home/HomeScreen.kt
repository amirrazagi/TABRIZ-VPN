package com.mrcvpn.app.ui.home

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.AppSettings
import com.mrcvpn.app.core.model.IpInfo
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.VpnStatus
import com.mrcvpn.app.core.network.IpInfoClient
import com.mrcvpn.app.core.network.PingTester
import com.mrcvpn.app.core.parser.CountryDetector
import com.mrcvpn.app.core.util.FormatUtils
import com.mrcvpn.app.data.repository.ServerRepository
import com.mrcvpn.app.data.settings.SettingsRepository
import com.mrcvpn.app.ui.components.ConnectButton
import com.mrcvpn.app.ui.components.CountryBadge
import com.mrcvpn.app.ui.components.GlassCard
import com.mrcvpn.app.ui.components.ProtocolTag
import com.mrcvpn.app.ui.components.StatCell
import com.mrcvpn.app.ui.components.rememberConnectWithPermission
import com.mrcvpn.app.ui.theme.ConnectedGreen
import com.mrcvpn.app.ui.theme.Gold
import com.mrcvpn.app.ui.theme.SkyAccent
import com.mrcvpn.app.vpn.VpnController
import com.mrcvpn.app.vpn.VpnStateBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

sealed interface IpUiState {
    data object Idle : IpUiState
    data object Loading : IpUiState
    data class Success(val info: IpInfo) : IpUiState
    data class Failure(val message: String) : IpUiState
}

class HomeViewModel(
    private val serverRepository: ServerRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val servers = serverRepository.servers
    val settings = settingsRepository.settings
    val vpnState = VpnStateBus.state

    private val _ipState = mutableStateOf<IpUiState>(IpUiState.Idle)
    val ipState: androidx.compose.runtime.State<IpUiState> = _ipState

    private val _busyAction = mutableStateOf(false)
    val busyAction: androidx.compose.runtime.State<Boolean> = _busyAction

    fun toggleConnection(context: Context, selectedServerId: Long?) {
        when (vpnState.value.status) {
            VpnStatus.CONNECTED, VpnStatus.CONNECTING -> VpnController.stop(context)
            else -> VpnController.start(context, selectedServerId)
        }
    }

    fun clearError() {
        VpnStateBus.update { it.copy(errorMessage = null) }
    }

    fun checkIp() {
        viewModelScope.launch {
            _ipState.value = IpUiState.Loading
            _ipState.value = try {
                IpUiState.Success(IpInfoClient.fetch())
            } catch (e: Exception) {
                IpUiState.Failure(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Tests every connectable server, then connects the fastest. */
    fun connectFastest(
        context: Context,
        servers: List<ServerConfig>,
        onResult: (String?) -> Unit,
    ) {
        if (_busyAction.value) return
        viewModelScope.launch {
            _busyAction.value = true
            try {
                val found = VpnController.findFastest(servers)
                if (found == null) {
                    withContext(Dispatchers.Main) {
                        onResult(context.getString(R.string.toast_fastest_none))
                    }
                    return@launch
                }
                val (server, ping) = found
                settingsRepository.setSelectedServer(server.id)
                serverRepository.updatePing(server.id, ping)
                when (vpnState.value.status) {
                    VpnStatus.CONNECTED -> VpnController.switchServer(context, server.id)
                    VpnStatus.DISCONNECTED, VpnStatus.ERROR -> {
                        VpnController.start(context, server.id)
                    }
                    else -> Unit
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(e.message ?: e.javaClass.simpleName)
                }
            } finally {
                _busyAction.value = false
            }
        }
    }

    /** TCP latency test for all servers (used from Home quick action). */
    fun testAll(servers: List<ServerConfig>, onDone: (Int) -> Unit) {
        if (_busyAction.value) return
        viewModelScope.launch {
            _busyAction.value = true
            try {
                val candidates = servers.filter { it.isConnectable }
                val results = PingTester.testMany(candidates)
                serverRepository.updatePingBatch(results)
                onDone(results.size)
            } finally {
                _busyAction.value = false
            }
        }
    }

    companion object {
        fun factory(
            serverRepository: ServerRepository,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { HomeViewModel(serverRepository, settingsRepository) }
        }
    }
}

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenServers: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val context = LocalContext.current
    val servers by viewModel.servers.collectAsState(emptyList())
    val settings by viewModel.settings.collectAsState(AppSettings())
    val vpnState by viewModel.vpnState.collectAsState()
    val ipState by viewModel.ipState
    val busy by viewModel.busyAction
    val scope = rememberCoroutineScope()

    val selected = servers.firstOrNull { it.id == settings.selectedServerId }
        ?: servers.maxByOrNull { it.lastUsedAt }
        ?: servers.firstOrNull()

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vpnState.status) {
        while (vpnState.status == VpnStatus.CONNECTED) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }

    val connectWithPermission = rememberConnectWithPermission(
        onStart = {
            viewModel.toggleConnection(context, selected?.id)
        },
        onDenied = {
            Toast.makeText(context, R.string.toast_permission_denied, Toast.LENGTH_SHORT).show()
        },
    )

    val fastestWithPermission = rememberConnectWithPermission(
        onStart = {
            viewModel.connectFastest(context, servers) { message ->
                if (message != null) {
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        },
        onDenied = {
            Toast.makeText(context, R.string.toast_permission_denied, Toast.LENGTH_SHORT).show()
        },
    )

    val statusText = when (vpnState.status) {
        VpnStatus.CONNECTED -> stringResource(R.string.home_connected)
        VpnStatus.CONNECTING -> if (vpnState.retryAttempt > 0) {
            stringResource(R.string.home_retrying, vpnState.retryAttempt, 3)
        } else {
            stringResource(R.string.home_connecting)
        }
        VpnStatus.DISCONNECTING -> stringResource(R.string.home_disconnecting)
        VpnStatus.ERROR -> stringResource(R.string.home_error)
        VpnStatus.DISCONNECTED -> stringResource(R.string.home_disconnected)
    }
    val statusColor = when (vpnState.status) {
        VpnStatus.CONNECTED -> ConnectedGreen
        VpnStatus.CONNECTING, VpnStatus.DISCONNECTING -> Gold
        VpnStatus.ERROR -> MaterialTheme.colorScheme.error
        VpnStatus.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            // Header
            Row(
                Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    color = Gold.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, Gold.copy(alpha = 0.5f)),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Bolt,
                            contentDescription = null,
                            tint = Gold,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onOpenLogs) {
                    Icon(
                        Icons.Filled.BugReport,
                        contentDescription = stringResource(R.string.logs_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            Text(
                text = statusText,
                style = MaterialTheme.typography.headlineMedium,
                color = statusColor,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = when (vpnState.status) {
                    VpnStatus.CONNECTED, VpnStatus.CONNECTING ->
                        stringResource(R.string.home_tap_to_disconnect)
                    else -> stringResource(R.string.home_tap_to_connect)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(22.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                ConnectButton(
                    status = vpnState.status,
                    enabled = true,
                    onClick = { connectWithPermission() },
                )
            }

            if (vpnState.errorMessage != null) {
                Spacer(Modifier.height(16.dp))
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            text = vpnState.errorMessage!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.common_retry),
                            color = Gold,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickableRetry { viewModel.clearError() },
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Selected server
            GlassCard(Modifier.fillMaxWidth(), onClick = onOpenServers) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CountryBadge(selected?.countryCode)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.home_selected_server),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = selected?.name ?: stringResource(R.string.home_no_server),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        if (selected != null) {
                            Text(
                                text = "${selected.server}:${selected.port}" +
                                    countryNameSuffix(selected.countryCode),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    if (selected != null) {
                        ProtocolTag(selected.protocol.displayName)
                    }
                }
                if (selected == null) {
                    Text(
                        text = stringResource(R.string.home_no_server_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Traffic / uptime
            GlassCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    val connectedAt = vpnState.connectedAtMs
                    StatCell(
                        label = stringResource(R.string.home_uptime),
                        value = if (connectedAt != null &&
                            vpnState.status == VpnStatus.CONNECTED
                        ) {
                            FormatUtils.durationHms(nowMs - connectedAt)
                        } else {
                            "00:00"
                        },
                    )
                    StatCell(
                        label = stringResource(R.string.home_download),
                        value = FormatUtils.speed(vpnState.downSpeedBps),
                        valueColor = SkyAccent,
                    )
                    StatCell(
                        label = stringResource(R.string.home_upload),
                        value = FormatUtils.speed(vpnState.upSpeedBps),
                        valueColor = Gold,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "${stringResource(R.string.home_session_traffic)}:  " +
                            "↓ ${FormatUtils.bytes(vpnState.sessionDownBytes)}   " +
                            "↑ ${FormatUtils.bytes(vpnState.sessionUpBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Public IP
            GlassCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Public,
                        contentDescription = null,
                        tint = SkyAccent,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.home_current_ip),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        when (val state = ipState) {
                            IpUiState.Idle -> Text(
                                stringResource(R.string.home_no_ip),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            IpUiState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.home_checking_ip))
                            }
                            is IpUiState.Success -> {
                                Text(
                                    state.info.ip,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                val place = listOfNotNull(
                                    state.info.city,
                                    state.info.country,
                                ).joinToString(", ")
                                if (place.isNotBlank()) {
                                    Text(
                                        place,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            is IpUiState.Failure -> Text(
                                state.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.checkIp() },
                        enabled = ipState !is IpUiState.Loading,
                    ) {
                        Text(stringResource(R.string.home_check_ip), fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Quick actions
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { fastestWithPermission() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Gold,
                        contentColor = androidx.compose.ui.graphics.Color(0xFF1A1405),
                    ),
                    enabled = !busy,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = androidx.compose.ui.graphics.Color(0xFF1A1405),
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Filled.Bolt, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.home_fastest), fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onOpenSpeed,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Speed, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.nav_speed), fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    if (servers.isEmpty()) {
                        Toast.makeText(context, R.string.home_no_server_hint, Toast.LENGTH_SHORT).show()
                    } else if (busy) {
                        // already working
                    } else {
                        scope.launch {
                            viewModel.testAll(servers) { count ->
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.toast_test_done, count),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && servers.isNotEmpty(),
            ) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.home_test_all))
            }

            Spacer(Modifier.height(24.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Dns, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.servers_count, servers.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (selected?.pingMs != null) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "· ${selected.pingMs} ms",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

private fun Modifier.clickableRetry(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)

private fun countryNameSuffix(code: String?): String {
    if (code.isNullOrBlank()) return ""
    val name = CountryDetector.localizedName(code, Locale.getDefault())
    return if (name.isBlank()) "" else " · $name"
}

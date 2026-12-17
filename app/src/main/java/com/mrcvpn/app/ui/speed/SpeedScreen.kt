package com.mrcvpn.app.ui.speed

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.VpnStatus
import com.mrcvpn.app.core.network.SpeedResult
import com.mrcvpn.app.core.network.SpeedTester
import com.mrcvpn.app.ui.components.GlassCard
import com.mrcvpn.app.ui.theme.Gold
import com.mrcvpn.app.ui.theme.SkyAccent
import com.mrcvpn.app.vpn.VpnStateBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

sealed interface SpeedUiState {
    data object Idle : SpeedUiState
    data class Running(val phase: SpeedTester.Phase) : SpeedUiState
    data class Done(val result: SpeedResult) : SpeedUiState
    data class Failed(val message: String) : SpeedUiState
}

class SpeedViewModel : ViewModel() {

    private val _state = MutableStateFlow<SpeedUiState>(SpeedUiState.Idle)
    val state: StateFlow<SpeedUiState> = _state

    val vpnState = VpnStateBus.state

    fun start() {
        if (_state.value is SpeedUiState.Running) return
        viewModelScope.launch {
            _state.value = SpeedUiState.Running(SpeedTester.Phase.PING)
            try {
                val result = SpeedTester.run { phase ->
                    _state.value = SpeedUiState.Running(phase)
                }
                _state.value = SpeedUiState.Done(result)
            } catch (e: Exception) {
                _state.value = SpeedUiState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    companion object {
        fun factory(): ViewModelProvider.Factory = viewModelFactory {
            initializer { SpeedViewModel() }
        }
    }
}

@Composable
fun SpeedScreen(
    viewModel: SpeedViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val vpnState by viewModel.vpnState.collectAsState()
    val connected = vpnState.status == VpnStatus.CONNECTED
    val locale = Locale.getDefault()

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, stringResource(R.string.common_back))
            }
            Text(
                text = stringResource(R.string.speed_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (connected) {
                stringResource(R.string.speed_via_vpn)
            } else {
                stringResource(R.string.speed_direct)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (connected) Gold else MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(28.dp))

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(212.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                when (val current = state) {
                    SpeedUiState.Idle -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Filled.Speed,
                            null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(52.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.speed_start))
                    }
                    is SpeedUiState.Running -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(Modifier.size(52.dp), strokeWidth = 4.dp, color = Gold)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = when (current.phase) {
                                SpeedTester.Phase.PING -> stringResource(R.string.speed_ping)
                                SpeedTester.Phase.DOWNLOAD -> stringResource(R.string.speed_download)
                                SpeedTester.Phase.UPLOAD -> stringResource(R.string.speed_upload)
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(stringResource(R.string.speed_running), style = MaterialTheme.typography.bodySmall)
                    }
                    is SpeedUiState.Done -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = String.format(locale, "%.1f", current.result.downloadMbps),
                            style = MaterialTheme.typography.displayMedium,
                            color = SkyAccent,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.speed_mbps) + " · " +
                                stringResource(R.string.speed_download),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${String.format(locale, "%.1f", current.result.uploadMbps)} " +
                                stringResource(R.string.speed_mbps) + " · " +
                                stringResource(R.string.speed_upload),
                            style = MaterialTheme.typography.titleMedium,
                            color = Gold,
                        )
                        Text(
                            text = "${current.result.pingMs} ms",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    is SpeedUiState.Failed -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.speed_failed, current.message),
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (state is SpeedUiState.Done) {
            val result = (state as SpeedUiState.Done).result
            Spacer(Modifier.height(20.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.speed_ping), style = MaterialTheme.typography.labelMedium)
                        Text(
                            "${result.pingMs} ms",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.speed_download), style = MaterialTheme.typography.labelMedium)
                        Text(
                            String.format(locale, "%.2f", result.downloadMbps),
                            style = MaterialTheme.typography.titleLarge,
                            color = SkyAccent,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.speed_upload), style = MaterialTheme.typography.labelMedium)
                        Text(
                            String.format(locale, "%.2f", result.uploadMbps),
                            style = MaterialTheme.typography.titleLarge,
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Button(
            onClick = { viewModel.start() },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            enabled = state !is SpeedUiState.Running,
        ) {
            Icon(Icons.Filled.PlayArrow, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.speed_start))
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.speed_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(28.dp))
    }
}

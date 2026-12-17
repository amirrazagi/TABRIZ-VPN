package com.mrcvpn.app.ui.stats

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.Canvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.DayTraffic
import com.mrcvpn.app.core.model.SessionRecord
import com.mrcvpn.app.core.util.FormatUtils
import com.mrcvpn.app.data.repository.StatsRepository
import com.mrcvpn.app.ui.components.ConfirmDialog
import com.mrcvpn.app.ui.components.EmptyState
import com.mrcvpn.app.ui.components.GlassCard
import com.mrcvpn.app.ui.theme.Gold
import com.mrcvpn.app.ui.theme.SkyAccent
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StatsViewModel(
    private val repository: StatsRepository,
) : ViewModel() {

    val totalUpload = repository.totalUpload
    val totalDownload = repository.totalDownload
    val sessionCount = repository.sessionCount
    val totalDurationMs = repository.totalDurationMs
    val recentSessions = repository.recentSessions
    val last7Days = repository.lastDays(7)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun reset() {
        viewModelScope.launch { repository.reset() }
    }

    companion object {
        fun factory(repository: StatsRepository): ViewModelProvider.Factory =
            viewModelFactory { initializer { StatsViewModel(repository) } }
    }
}

@Composable
fun StatsScreen(
    viewModel: StatsViewModel,
    onOpenLogs: () -> Unit,
) {
    val totalUp by viewModel.totalUpload.collectAsState(0L)
    val totalDown by viewModel.totalDownload.collectAsState(0L)
    val sessions by viewModel.sessionCount.collectAsState(0)
    val duration by viewModel.totalDurationMs.collectAsState(0L)
    val recent by viewModel.recentSessions.collectAsState(emptyList())
    val days by viewModel.last7Days.collectAsState()
    var confirmReset by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        item {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.stats_title),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                IconButton(onClick = onOpenLogs) {
                    Icon(
                        Icons.Filled.BugReport,
                        contentDescription = stringResource(R.string.logs_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.stats_total_download),
                    value = FormatUtils.bytes(totalDown),
                    color = SkyAccent,
                )
                StatCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.stats_total_upload),
                    value = FormatUtils.bytes(totalUp),
                    color = Gold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.stats_total_sessions),
                    value = sessions.toString(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StatCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.stats_total_time),
                    value = FormatUtils.durationHuman(duration),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.stats_traffic_7d),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(12.dp))
                    TrafficChart(days = days)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        LegendDot(SkyAccent, stringResource(R.string.home_download))
                        Spacer(Modifier.padding(horizontal = 8.dp))
                        LegendDot(Gold, stringResource(R.string.home_upload))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        if (recent.isEmpty()) {
            item { EmptyState(stringResource(R.string.stats_no_sessions)) }
        } else {
            items(recent.take(15), key = { "sess-${it.id}" }) { session ->
                SessionRow(session)
                Spacer(Modifier.height(8.dp))
            }
        }

        item {
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = { confirmReset = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.stats_reset), color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmReset) {
        ConfirmDialog(
            title = stringResource(R.string.stats_reset),
            message = stringResource(R.string.stats_reset_confirm),
            confirmLabel = stringResource(R.string.common_delete),
            onDismiss = { confirmReset = false },
            onConfirm = { viewModel.reset() },
        )
    }
}

@Composable
private fun StatCard(modifier: Modifier, label: String, value: String, color: Color) {
    GlassCard(modifier) {
        Column(
            Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = color,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .padding(end = 6.dp)
                .size(12.dp)
                .background(color, androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
        )
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TrafficChart(days: List<DayTraffic>) {
    val locale = Locale.getDefault()
    val maxValue = days.maxOfOrNull { maxOf(it.upBytes, it.downBytes) } ?: 0L
    Column {
        Canvas(
            Modifier.fillMaxWidth().height(150.dp)
        ) {
            if (days.isEmpty() || maxValue <= 0L) return@Canvas
            val width = size.width
            val height = size.height
            val groupWidth = width / days.size
            val barWidth = (groupWidth * 0.26f).coerceAtLeast(4f)
            days.forEachIndexed { index, day ->
                val centerX = groupWidth * index + groupWidth / 2f
                val downHeight = (day.downBytes.toFloat() / maxValue) * (height - 8f)
                val upHeight = (day.upBytes.toFloat() / maxValue) * (height - 8f)
                drawRoundRect(
                    color = SkyAccent,
                    topLeft = Offset(centerX - barWidth - 2f, height - downHeight),
                    size = Size(barWidth, downHeight.coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                drawRoundRect(
                    color = Gold,
                    topLeft = Offset(centerX + 2f, height - upHeight),
                    size = Size(barWidth, upHeight.coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(6f, 6f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            days.forEach { day ->
                val todayStart = StatsRepository.dayStart(System.currentTimeMillis())
                val label = if (day.dayStartMs == todayStart) {
                    stringResource(R.string.stats_today)
                } else {
                    SimpleDateFormat("EEE", locale).format(Date(day.dayStartMs))
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (day.dayStartMs == todayStart) {
                        Gold
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (day.dayStartMs == todayStart) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
        days.maxOfOrNull { it.downBytes + it.upBytes }?.takeIf { it > 0 }?.let { total ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = FormatUtils.bytes(total, locale),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

@Composable
private fun SessionRow(session: SessionRecord) {
    val locale = Locale.getDefault()
    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = session.serverName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = FormatUtils.dateTime(session.startedAt, locale),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "↓ ${FormatUtils.bytes(session.downBytes, locale)} · " +
                        "↑ ${FormatUtils.bytes(session.upBytes, locale)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = FormatUtils.durationHuman(session.endedAt - session.startedAt, locale),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

package com.mrcvpn.app.ui.servers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.AppSettings
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.VpnStatus
import com.mrcvpn.app.core.network.PingTester
import com.mrcvpn.app.core.parser.CountryDetector
import com.mrcvpn.app.data.repository.ServerRepository
import com.mrcvpn.app.data.settings.SettingsRepository
import com.mrcvpn.app.ui.components.EmptyState
import com.mrcvpn.app.ui.components.GlassCard
import com.mrcvpn.app.ui.components.OptionPickerDialog
import com.mrcvpn.app.ui.components.PickerOption
import com.mrcvpn.app.ui.components.ServerRow
import com.mrcvpn.app.ui.components.ServerRowAction
import com.mrcvpn.app.ui.components.rememberConnectWithPermission
import com.mrcvpn.app.ui.theme.Gold
import com.mrcvpn.app.vpn.VpnController
import com.mrcvpn.app.vpn.VpnStateBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

data class ServerFilterState(
    val query: String = "",
    val protocol: String? = null,
    val countryCode: String? = null,
    val favoritesOnly: Boolean = false,
    val sortByPing: Boolean = true,
)

class ServersViewModel(
    private val serverRepository: ServerRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val servers = serverRepository.servers
    val settings = settingsRepository.settings
    val vpnState = VpnStateBus.state

    @Volatile
    private var latestSettings: AppSettings? = null

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { latestSettings = it }
        }
    }

    private val _filters = MutableStateFlow(ServerFilterState())
    val filters: StateFlow<ServerFilterState> = _filters

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing

    val visibleServers: StateFlow<List<ServerConfig>> = combine(servers, _filters) { list, f ->
        var result = list
        if (f.favoritesOnly) result = result.filter { it.isFavorite }
        f.protocol?.let { p -> result = result.filter { it.protocol.name == p } }
        f.countryCode?.let { c -> result = result.filter { it.countryCode == c } }
        if (f.query.isNotBlank()) {
            val q = f.query.trim().lowercase()
            result = result.filter {
                it.name.lowercase().contains(q) ||
                    it.server.lowercase().contains(q) ||
                    (it.countryCode?.lowercase()?.contains(q) == true)
            }
        }
        if (f.sortByPing) {
            result = result.sortedWith(
                compareBy<ServerConfig> { it.pingMs == null }
                    .thenBy { it.pingMs ?: Int.MAX_VALUE }
                    .thenBy { it.name.lowercase() }
            )
        } else {
            result = result.sortedBy { it.name.lowercase() }
        }
        result
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setQuery(q: String) { _filters.value = _filters.value.copy(query = q) }
    fun setProtocol(p: String?) { _filters.value = _filters.value.copy(protocol = p) }
    fun setCountry(c: String?) { _filters.value = _filters.value.copy(countryCode = c) }
    fun setFavoritesOnly(v: Boolean) { _filters.value = _filters.value.copy(favoritesOnly = v) }
    fun setSortByPing(v: Boolean) { _filters.value = _filters.value.copy(sortByPing = v) }

    fun selectServer(context: Context, config: ServerConfig, connect: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSelectedServer(config.id)
            if (vpnState.value.status == VpnStatus.CONNECTED) {
                VpnController.switchServer(context, config.id)
            } else if (connect) {
                VpnController.start(context, config.id)
            }
        }
    }

    fun toggleFavorite(config: ServerConfig) {
        viewModelScope.launch {
            serverRepository.setFavorite(config.id, !config.isFavorite)
        }
    }

    suspend fun shareLinkOf(config: ServerConfig): String? =
        serverRepository.getByIdOnce(config.id)?.let { serverRepository.shareLinkOf(it) }

    fun delete(config: ServerConfig) {
        viewModelScope.launch {
            serverRepository.delete(config.id)
            if (latestSettings?.selectedServerId == config.id) {
                settingsRepository.setSelectedServer(null)
            }
        }
    }

    fun testAllNow(context: Context, onDone: (Int) -> Unit) {
        if (_testing.value) return
        viewModelScope.launch {
            _testing.value = true
            try {
                val all = serverRepository.getAllOnce().filter { it.isConnectable }
                if (vpnState.value.status == VpnStatus.CONNECTED) {
                    VpnController.urlTest { delays ->
                        viewModelScope.launch {
                            if (delays.isNotEmpty()) {
                                serverRepository.updatePingBatch(delays)
                            }
                            _testing.value = false
                            onDone(delays.size)
                        }
                    }
                    return@launch
                }
                val results = PingTester.testMany(all)
                serverRepository.updatePingBatch(results)
                onDone(results.size)
            } finally {
                if (vpnState.value.status != VpnStatus.CONNECTED) {
                    _testing.value = false
                }
            }
        }
    }

    fun connectFastest(
        context: Context,
        onResult: (String?) -> Unit,
    ) {
        if (_testing.value) return
        viewModelScope.launch {
            _testing.value = true
            try {
                val all = serverRepository.getAllOnce()
                val found = VpnController.findFastest(all)
                if (found == null) {
                    onResult(context.getString(R.string.toast_fastest_none))
                    return@launch
                }
                val (server, ping) = found
                settingsRepository.setSelectedServer(server.id)
                serverRepository.updatePing(server.id, ping)
                if (vpnState.value.status == VpnStatus.CONNECTED) {
                    VpnController.switchServer(context, server.id)
                } else {
                    VpnController.start(context, server.id)
                }
            } catch (e: Exception) {
                onResult(e.message ?: e.javaClass.simpleName)
            } finally {
                _testing.value = false
            }
        }
    }

    private fun SettingsRepository.valueSnapshot(): AppSettings? = null

    companion object {
        fun factory(
            serverRepository: ServerRepository,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { ServersViewModel(serverRepository, settingsRepository) }
        }
    }
}

@Composable
fun ServersScreen(
    viewModel: ServersViewModel,
    onOpenSubscriptions: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val allServers by viewModel.servers.collectAsState(emptyList())
    val visible by viewModel.visibleServers.collectAsState()
    val filters by viewModel.filters.collectAsState()
    val settings by viewModel.settings.collectAsState(AppSettings())
    val vpnState by viewModel.vpnState.collectAsState()
    val testing by viewModel.testing.collectAsState()

    var showCountryPicker by remember { mutableStateOf(false) }
    var showOpenVpnNote by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ServerConfig?>(null) }

    // Permission-gated connect used by row actions.
    var pendingConnectId by remember { mutableStateOf<Long?>(null) }
    val connectWithPermission = rememberConnectWithPermission(
        onStart = {
            val id = pendingConnectId ?: return@rememberConnectWithPermission
            val config = allServers.firstOrNull { it.id == id } ?: return@rememberConnectWithPermission
            viewModel.selectServer(context, config, connect = true)
        },
        onDenied = {
            Toast.makeText(context, R.string.toast_permission_denied, Toast.LENGTH_SHORT).show()
        },
    )

    val fastestWithPermission = rememberConnectWithPermission(
        onStart = {
            viewModel.connectFastest(context) { message ->
                if (message != null) {
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        },
        onDenied = {
            Toast.makeText(context, R.string.toast_permission_denied, Toast.LENGTH_SHORT).show()
        },
    )

    val protocols = remember(allServers) {
        allServers.map { it.protocol }.distinct()
    }
    val countries = remember(allServers) {
        allServers.mapNotNull { it.countryCode }.distinct().sorted()
    }
    val lastUsedMax = remember(allServers) { allServers.maxOfOrNull { it.lastUsedAt } ?: 0 }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.nav_servers),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.servers_count, visible.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = filters.query,
            onValueChange = { viewModel.setQuery(it) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.servers_search_hint)) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (filters.query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.setQuery("") }) {
                        Icon(Icons.Filled.Close, null)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )

        Spacer(Modifier.height(10.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            item {
                FilterChip(
                    selected = filters.protocol == null,
                    onClick = { viewModel.setProtocol(null) },
                    label = { Text(stringResource(R.string.common_all)) },
                )
            }
            items(protocols) { protocol ->
                FilterChip(
                    selected = filters.protocol == protocol.name,
                    onClick = {
                        viewModel.setProtocol(
                            if (filters.protocol == protocol.name) null else protocol.name
                        )
                    },
                    label = { Text(protocol.displayName) },
                )
            }
            item {
                FilterChip(
                    selected = filters.favoritesOnly,
                    onClick = { viewModel.setFavoritesOnly(!filters.favoritesOnly) },
                    label = { Text(stringResource(R.string.common_favorites)) },
                )
            }
            item {
                FilterChip(
                    selected = filters.countryCode != null,
                    onClick = { showCountryPicker = true },
                    label = {
                        Text(
                            filters.countryCode?.let { code ->
                                "$code · ${CountryDetector.localizedName(code, Locale.getDefault())}"
                            } ?: stringResource(R.string.servers_country_filter)
                        )
                    },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.servers_sort_ping),
                color = if (filters.sortByPing) Gold else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { viewModel.setSortByPing(true) }.padding(6.dp),
            )
            Text(
                text = stringResource(R.string.servers_sort_name),
                color = if (!filters.sortByPing) Gold else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { viewModel.setSortByPing(false) }.padding(6.dp),
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = {
                    viewModel.testAllNow(context) { count ->
                        Toast.makeText(
                            context,
                            context.getString(R.string.toast_test_done, count),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                enabled = !testing,
            ) {
                if (testing) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                } else {
                    Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(stringResource(R.string.home_test_all))
            }
            IconButton(onClick = { fastestWithPermission() }, enabled = !testing) {
                Icon(
                    Icons.Filled.Bolt,
                    contentDescription = stringResource(R.string.home_fastest),
                    tint = Gold,
                )
            }
        }

        if (testing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.servers_testing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
        }

        if (allServers.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    EmptyState(stringResource(R.string.configs_empty))
                    OutlinedButton(
                        onClick = onOpenSubscriptions,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text(stringResource(R.string.subs_add))
                    }
                }
            }
        } else if (visible.isEmpty()) {
            EmptyState(stringResource(R.string.servers_no_match))
        } else {
            Card(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)
                ),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                ),
            ) {
                LazyColumn(Modifier.fillMaxSize()) {
                    var lastCountry: String? = "__none__"
                    // Group by country preserving the current sort order.
                    val grouped = visible.groupBy { it.countryCode }
                    grouped.entries.forEach { (code, group) ->
                        item(key = "header-${code ?: "unknown"}") {
                            val label = code?.let {
                                "${CountryDetector.emojiFlag(it)}  ${it.uppercase()} · " +
                                    CountryDetector.localizedName(it, Locale.getDefault())
                            } ?: stringResource(R.string.common_unknown)
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = Gold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        items(group, key = { "srv-${it.id}" }) { config ->
                            ServerRow(
                                config = config,
                                isSelected = config.id == settings.selectedServerId,
                                isLastUsed = config.lastUsedAt > 0 && config.lastUsedAt == lastUsedMax,
                                livePingMs = vpnState.urlTestDelays[config.id],
                                isConnectedToThis = vpnState.status == VpnStatus.CONNECTED &&
                                    config.id == vpnState.serverId,
                                onTap = {
                                    if (config.protocol == ServerProtocol.OPENVPN) {
                                        showOpenVpnNote = true
                                    } else {
                                        viewModel.selectServer(context, config, connect = false)
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.toast_server_selected, config.name),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                                onConnectTap = {
                                    if (config.protocol == ServerProtocol.OPENVPN) {
                                        showOpenVpnNote = true
                                    } else if (vpnState.status == VpnStatus.CONNECTED) {
                                        viewModel.selectServer(context, config, connect = false)
                                    } else {
                                        pendingConnectId = config.id
                                        connectWithPermission()
                                    }
                                },
                                onToggleFavorite = { viewModel.toggleFavorite(config) },
                                onAction = { action ->
                                    when (action) {
                                        ServerRowAction.DELETE -> pendingDelete = config
                                        ServerRowAction.COPY -> scope.launch {
                                            val link = viewModel.shareLinkOf(config)
                                            if (link != null) {
                                                copyToClipboard(context, link)
                                                Toast.makeText(
                                                    context,
                                                    R.string.configs_copied,
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                        ServerRowAction.SHARE -> scope.launch {
                                            val link = viewModel.shareLinkOf(config)
                                            if (link != null) shareText(context, config.name, link)
                                        }
                                        ServerRowAction.FAVORITE -> viewModel.toggleFavorite(config)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (showCountryPicker) {
        val options = listOf(PickerOption("", stringResource(R.string.common_all))) +
            countries.map { code ->
                PickerOption(
                    code,
                    "${code.uppercase()} · ${CountryDetector.localizedName(code, Locale.getDefault())} " +
                        "(${allServers.count { it.countryCode == code }})",
                )
            }
        OptionPickerDialog(
            title = stringResource(R.string.servers_country_filter),
            options = options,
            selectedValue = filters.countryCode ?: "",
            onDismiss = { showCountryPicker = false },
            onSelect = { value ->
                viewModel.setCountry(value.ifBlank { null })
            },
        )
    }

    if (showOpenVpnNote) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showOpenVpnNote = false },
            title = { Text(stringResource(R.string.servers_openvpn_note).substringBefore(".")) },
            text = { Text(stringResource(R.string.servers_openvpn_note)) },
            confirmButton = {
                TextButton(onClick = { showOpenVpnNote = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
        )
    }

    pendingDelete?.let { config ->
        com.mrcvpn.app.ui.components.ConfirmDialog(
            title = stringResource(R.string.common_delete),
            message = stringResource(R.string.configs_delete_confirm) + " (${config.name})",
            confirmLabel = stringResource(R.string.common_delete),
            onDismiss = { pendingDelete = null },
            onConfirm = { viewModel.delete(config) },
        )
    }
}

internal fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MRC VPN", text))
}

internal fun shareText(context: Context, subject: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, subject))
}

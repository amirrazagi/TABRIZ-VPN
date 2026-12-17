package com.mrcvpn.app.ui.configs

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.Subscription
import com.mrcvpn.app.core.model.VpnStatus
import com.mrcvpn.app.core.parser.ShareLinkParser
import com.mrcvpn.app.core.parser.SubscriptionBodyParser
import com.mrcvpn.app.data.repository.ServerRepository
import com.mrcvpn.app.data.repository.SubscriptionRepository
import com.mrcvpn.app.data.settings.SettingsRepository
import com.mrcvpn.app.ui.components.ConfirmDialog
import com.mrcvpn.app.ui.components.EmptyState
import com.mrcvpn.app.ui.components.GlassCard
import com.mrcvpn.app.ui.components.ServerRow
import com.mrcvpn.app.ui.components.ServerRowAction
import com.mrcvpn.app.ui.servers.copyToClipboard
import com.mrcvpn.app.ui.servers.shareText
import com.mrcvpn.app.vpn.VpnController
import com.mrcvpn.app.vpn.VpnStateBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ConfigsViewModel(
    private val serverRepository: ServerRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val servers = serverRepository.servers
    val subscriptions = subscriptionRepository.subscriptions
    val settings = settingsRepository.settings
    val vpnState = VpnStateBus.state

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** Adds configs parsed from pasted text / a file body. Returns (added, parsed). */
    suspend fun importText(text: String): Pair<Int, Int> {
        val parsed = SubscriptionBodyParser.parse(text, "Imported")
        if (parsed.configs.isEmpty()) return 0 to 0
        val before = serverRepository.getAllOnce().size
        val added = serverRepository.importNew(parsed.configs, subscriptionId = null)
        val after = serverRepository.getAllOnce().size
        return (after - before).coerceAtLeast(added) to parsed.configs.size
    }

    suspend fun addLink(link: String): ServerConfig? {
        val config = ShareLinkParser.parseOne(link.trim()) ?: return null
        val existing = serverRepository.getAllOnce()
        if (existing.any { it.dedupKey == config.dedupKey }) {
            return config.copy(id = existing.first { it.dedupKey == config.dedupKey }.id)
        }
        val id = serverRepository.addManual(config)
        return config.copy(id = id)
    }

    suspend fun shareLinkOf(config: ServerConfig): String? =
        serverRepository.getByIdOnce(config.id)?.let { serverRepository.shareLinkOf(it) }

    suspend fun allShareLinks(): String = withContext(Dispatchers.IO) {
        serverRepository.getAllOnce()
            .mapNotNull { serverRepository.shareLinkOf(it) }
            .joinToString("\n")
    }

    fun select(config: ServerConfig) {
        viewModelScope.launch {
            settingsRepository.setSelectedServer(config.id)
            if (vpnState.value.status == VpnStatus.CONNECTED) {
                // context-free switch goes through the active service directly
                serverRepository.touchLastUsed(config.id)
            }
        }
    }

    fun delete(config: ServerConfig) {
        viewModelScope.launch { serverRepository.delete(config.id) }
    }

    fun toggleFavorite(config: ServerConfig) {
        viewModelScope.launch { serverRepository.setFavorite(config.id, !config.isFavorite) }
    }

    companion object {
        fun factory(
            serverRepository: ServerRepository,
            subscriptionRepository: SubscriptionRepository,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ConfigsViewModel(serverRepository, subscriptionRepository, settingsRepository)
            }
        }
    }
}

@Composable
fun ConfigsScreen(
    viewModel: ConfigsViewModel,
    onConnectRequested: (ServerConfig) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val servers by viewModel.servers.collectAsState(emptyList())
    val subscriptions by viewModel.subscriptions.collectAsState(emptyList())
    val settings by viewModel.settings.collectAsState(com.mrcvpn.app.core.model.AppSettings())
    val vpnState by viewModel.vpnState.collectAsState()
    val busy by viewModel.busy.collectAsState()

    var linkText by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<ServerConfig?>(null) }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()
                        ?.readText()
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                Toast.makeText(context, R.string.configs_invalid_link, Toast.LENGTH_LONG).show()
                return@launch
            }
            val (added, parsed) = viewModel.importText(text)
            if (parsed == 0) {
                Toast.makeText(
                    context,
                    context.getString(R.string.configs_invalid_link, uri.lastPathSegment ?: ""),
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                Toast.makeText(
                    context,
                    context.getString(R.string.subs_update_done, added),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    fun handleRowAction(config: ServerConfig, action: ServerRowAction) {
        when (action) {
            ServerRowAction.DELETE -> pendingDelete = config
            ServerRowAction.COPY -> scope.launch {
                val link = viewModel.shareLinkOf(config)
                if (link != null) {
                    copyToClipboard(context, link)
                    Toast.makeText(context, R.string.configs_copied, Toast.LENGTH_SHORT).show()
                }
            }
            ServerRowAction.SHARE -> scope.launch {
                val link = viewModel.shareLinkOf(config)
                if (link != null) shareText(context, config.name, link)
            }
            ServerRowAction.FAVORITE -> viewModel.toggleFavorite(config)
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.configs_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.servers_count, servers.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.configs_add_manual),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = linkText,
                    onValueChange = { linkText = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.configs_paste_hint)) },
                    shape = RoundedCornerShape(14.dp),
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(Modifier.height(8.dp))
                Row {
                    Button(
                        onClick = {
                            val link = linkText.trim()
                            if (link.isEmpty()) return@Button
                            scope.launch {
                                val parsedLines = link.lineSequence().map { it.trim() }
                                    .filter { it.isNotEmpty() }.toList()
                                var addedAny = false
                                var lastError: String? = null
                                for (candidate in parsedLines) {
                                    if (ShareLinkParser.isShareLink(candidate)) {
                                        val added = viewModel.addLink(candidate)
                                        if (added != null) addedAny = true else lastError = candidate.take(30)
                                    }
                                }
                                if (addedAny) {
                                    Toast.makeText(context, R.string.configs_added, Toast.LENGTH_SHORT).show()
                                    linkText = ""
                                } else if (lastError != null) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.configs_invalid_link, lastError),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } else {
                                    // Try full subscription-style parsing as a fallback.
                                    val (addedCount, parsedCount) = viewModel.importText(link)
                                    if (parsedCount > 0) {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.subs_update_done, addedCount),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        linkText = ""
                                    } else {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.configs_invalid_link, link.take(30)),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Add, null)
                        Spacer(Modifier.padding(horizontal = 2.dp))
                        Text(stringResource(R.string.common_add))
                    }
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    OutlinedButton(
                        onClick = {
                            fileLauncher.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.FileOpen, null)
                        Spacer(Modifier.padding(horizontal = 2.dp))
                        Text(stringResource(R.string.configs_import_file))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.configs_qr_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            if (busy) {
                CircularProgressIndicator(Modifier.padding(end = 8.dp))
            }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val links = viewModel.allShareLinks()
                        if (links.isNotBlank()) {
                            shareText(context, context.getString(R.string.configs_title), links)
                        }
                    }
                },
                enabled = servers.isNotEmpty(),
            ) {
                Icon(Icons.Filled.Share, null)
                Spacer(Modifier.padding(horizontal = 2.dp))
                Text(stringResource(R.string.configs_export_selected))
            }
        }
        Spacer(Modifier.height(8.dp))

        if (servers.isEmpty()) {
            EmptyState(stringResource(R.string.configs_empty))
        } else {
            LazyColumn(Modifier.weight(1f)) {
                val groups: List<Pair<String, List<ServerConfig>>> = buildList {
                    val manual = servers.filter { it.subscriptionId == null }
                    if (manual.isNotEmpty()) {
                        add(context.getString(R.string.common_mine) to manual)
                    }
                    for (sub in subscriptions) {
                        val mine = servers.filter { it.subscriptionId == sub.id }
                        if (mine.isNotEmpty()) {
                            add("${sub.name} (${mine.size})" to mine)
                        }
                    }
                    val knownIds = subscriptions.map { it.id }.toSet()
                    val orphans = servers.filter { s ->
                        s.subscriptionId != null && s.subscriptionId !in knownIds
                    }
                    if (orphans.isNotEmpty()) {
                        add(context.getString(R.string.common_unknown) to orphans)
                    }
                }
                for ((title, group) in groups) {
                    item(key = "group-$title") {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            color = com.mrcvpn.app.ui.theme.Gold,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    items(group, key = { "cfg-${it.id}" }) { config ->
                        GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                            ServerRow(
                                config = config,
                                isSelected = config.id == settings.selectedServerId,
                                isLastUsed = false,
                                livePingMs = vpnState.urlTestDelays[config.id],
                                isConnectedToThis = vpnState.status == VpnStatus.CONNECTED &&
                                    config.id == vpnState.serverId,
                                onTap = { viewModel.select(config) },
                                onConnectTap = { onConnectRequested(config) },
                                onToggleFavorite = { viewModel.toggleFavorite(config) },
                                onAction = { action -> handleRowAction(config, action) },
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    pendingDelete?.let { config ->
        ConfirmDialog(
            title = stringResource(R.string.common_delete),
            message = stringResource(R.string.configs_delete_confirm),
            confirmLabel = stringResource(R.string.common_delete),
            onDismiss = { pendingDelete = null },
            onConfirm = { viewModel.delete(config) },
        )
    }
}

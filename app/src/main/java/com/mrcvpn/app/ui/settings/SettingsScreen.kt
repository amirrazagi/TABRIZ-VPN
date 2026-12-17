package com.mrcvpn.app.ui.settings

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.AppSettings
import com.mrcvpn.app.data.backup.BackupManager
import com.mrcvpn.app.data.settings.SettingsRepository
import com.mrcvpn.app.ui.components.ConfirmDialog
import com.mrcvpn.app.ui.components.GlassCard
import com.mrcvpn.app.ui.components.OptionPickerDialog
import com.mrcvpn.app.ui.components.PickerOption
import com.mrcvpn.app.ui.components.SectionTitle
import com.mrcvpn.app.work.SubscriptionUpdateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val backupManager: BackupManager,
) : ViewModel() {

    val settings = settingsRepository.settings

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }

    fun reset() {
        viewModelScope.launch { settingsRepository.resetToDefaults() }
    }

    suspend fun exportBackup(password: String): ByteArray = backupManager.export(password)

    suspend fun importBackup(bytes: ByteArray, password: String): Int =
        backupManager.import(bytes, password)

    fun rescheduleSubscriptionWorker(context: Context) {
        SubscriptionUpdateWorker.enqueue(context.applicationContext)
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository,
            backupManager: BackupManager,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { SettingsViewModel(settingsRepository, backupManager) }
        }
    }
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenApps: () -> Unit,
    onOpenAbout: () -> Unit,
    onLanguageChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsState(AppSettings())

    var picker by remember { mutableStateOf<String?>(null) }
    var customDnsText by remember { mutableStateOf("") }
    var exportPassword by remember { mutableStateOf("") }
    var exportPasswordRepeat by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var mtuDraft by remember(settings.mtu) { mutableFloatStateOf(settings.mtu.toFloat()) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val password = exportPassword
        scope.launch {
            runCatching {
                val bytes = viewModel.exportBackup(password)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("Could not open output stream")
                }
            }.onSuccess {
                Toast.makeText(context, R.string.settings_export_done, Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                Toast.makeText(
                    context,
                    context.getString(R.string.settings_import_failed, error.message ?: ""),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.readBytes()
                }.getOrNull()
            }
            if (bytes == null) {
                Toast.makeText(context, R.string.settings_import_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            pendingImportBytes = bytes
            picker = "importPw"
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(14.dp))

        // Language + theme
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Language, null, tint = com.mrcvpn.app.ui.theme.Gold)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(
                        stringResource(R.string.settings_language),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.languageTag == "",
                        onClick = {
                            viewModel.update { it.copy(languageTag = "") }
                            onLanguageChanged()
                        },
                        label = { Text(stringResource(R.string.settings_theme_system)) },
                    )
                    FilterChip(
                        selected = settings.languageTag == "fa",
                        onClick = {
                            viewModel.update { it.copy(languageTag = "fa") }
                            onLanguageChanged()
                        },
                        label = { Text(stringResource(R.string.settings_language_fa)) },
                    )
                    FilterChip(
                        selected = settings.languageTag == "en",
                        onClick = {
                            viewModel.update { it.copy(languageTag = "en") }
                            onLanguageChanged()
                        },
                        label = { Text(stringResource(R.string.settings_language_en)) },
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(R.string.settings_theme),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system", "dark", "light").forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.update { it.copy(themeMode = mode) } },
                            label = {
                                Text(
                                    when (mode) {
                                        "dark" -> stringResource(R.string.settings_theme_dark)
                                        "light" -> stringResource(R.string.settings_theme_light)
                                        else -> stringResource(R.string.settings_theme_system)
                                    }
                                )
                            },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(stringResource(R.string.settings_section_network))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                PickerRow(
                    label = stringResource(R.string.settings_dns),
                    value = dnsPresetLabel(settings),
                    onClick = { picker = "dns" },
                )
                PickerRow(
                    label = stringResource(R.string.settings_dns_strategy),
                    value = settings.dnsStrategy,
                    onClick = { picker = "strategy" },
                )
                SwitchRow(
                    label = stringResource(R.string.settings_ipv6),
                    hint = stringResource(R.string.settings_ipv6_hint),
                    checked = settings.enableIpv6,
                    onCheckedChange = { v -> viewModel.update { it.copy(enableIpv6 = v) } },
                )
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.settings_mtu),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            mtuDraft.toInt().toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = com.mrcvpn.app.ui.theme.Gold,
                        )
                    }
                    Slider(
                        value = mtuDraft,
                        onValueChange = { mtuDraft = it },
                        onValueChangeFinished = {
                            val v = mtuDraft.toInt().coerceIn(576, 9000)
                            viewModel.update { it.copy(mtu = v) }
                        },
                        valueRange = 576f..9000f,
                    )
                    Text(
                        stringResource(R.string.settings_mtu_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(stringResource(R.string.settings_section_connection))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SwitchRow(
                    label = stringResource(R.string.settings_kill_switch),
                    hint = stringResource(R.string.settings_kill_switch_hint),
                    checked = settings.killSwitch,
                    onCheckedChange = { v -> viewModel.update { it.copy(killSwitch = v) } },
                )
                SwitchRow(
                    label = stringResource(R.string.settings_auto_boot),
                    hint = stringResource(R.string.settings_auto_boot_hint),
                    checked = settings.autoConnectOnBoot,
                    onCheckedChange = { v -> viewModel.update { it.copy(autoConnectOnBoot = v) } },
                )
                SwitchRow(
                    label = stringResource(R.string.settings_screen_off),
                    hint = stringResource(R.string.settings_screen_off_hint),
                    checked = settings.disconnectOnScreenOff,
                    onCheckedChange = { v ->
                        viewModel.update { it.copy(disconnectOnScreenOff = v) }
                    },
                )
                SwitchRow(
                    label = stringResource(R.string.settings_auto_reconnect),
                    hint = stringResource(R.string.settings_auto_reconnect_hint),
                    checked = settings.autoReconnect,
                    onCheckedChange = { v -> viewModel.update { it.copy(autoReconnect = v) } },
                )
                PickerRow(
                    label = stringResource(R.string.settings_log_level),
                    value = settings.logLevel,
                    onClick = { picker = "loglevel" },
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(stringResource(R.string.settings_section_split))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                PickerRow(
                    label = stringResource(R.string.settings_split_mode),
                    value = splitModeLabel(settings.splitMode),
                    onClick = { if (!settings.killSwitch) picker = "split" },
                )
                if (settings.killSwitch) {
                    Text(
                        text = stringResource(R.string.settings_kill_switch_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !settings.killSwitch) { onOpenApps() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_split_apps),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            stringResource(R.string.settings_split_count, settings.splitPackages.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.Filled.ChevronRight, null)
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(stringResource(R.string.settings_section_subs))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SwitchRow(
                    label = stringResource(R.string.settings_auto_update_subs),
                    hint = null,
                    checked = settings.autoUpdateSubscriptions,
                    onCheckedChange = { v ->
                        viewModel.update { it.copy(autoUpdateSubscriptions = v) }
                        viewModel.rescheduleSubscriptionWorker(context)
                    },
                )
                PickerRow(
                    label = stringResource(R.string.settings_update_interval),
                    value = intervalLabel(settings.updateIntervalHours),
                    onClick = { if (settings.autoUpdateSubscriptions) picker = "interval" },
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(stringResource(R.string.settings_section_data))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    stringResource(R.string.settings_export),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.settings_export_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        exportPassword = ""; exportPasswordRepeat = ""; passwordError = null
                        picker = "exportPw"
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.FileUpload, null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(stringResource(R.string.settings_export))
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(R.string.settings_import),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.settings_import_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_import))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.settings_notifications_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(stringResource(R.string.settings_section_danger))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                OutlinedButton(
                    onClick = { confirmReset = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        Icons.Filled.RestartAlt, null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(
                        stringResource(R.string.settings_reset_all),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onOpenAbout, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.about_title))
        }
        Spacer(Modifier.height(28.dp))
    }

    // ---- pickers & dialogs
    when (picker) {
        "dns" -> OptionPickerDialog(
            title = stringResource(R.string.settings_dns),
            options = listOf(
                PickerOption("cloudflare", stringResource(R.string.dns_cloudflare)),
                PickerOption("google", stringResource(R.string.dns_google)),
                PickerOption("quad9", stringResource(R.string.dns_quad9)),
                PickerOption("shecan", stringResource(R.string.dns_shepan)),
                PickerOption("auto", stringResource(R.string.dns_auto)),
                PickerOption("custom", stringResource(R.string.settings_dns_custom)),
            ),
            selectedValue = settings.dnsPreset,
            onDismiss = { picker = null },
            onSelect = { value ->
                if (value == "custom") {
                    customDnsText = settings.dnsCustom
                    picker = "customDns"
                } else {
                    viewModel.update { it.copy(dnsPreset = value) }
                }
            },
        )
        "customDns" -> AlertDialog(
            onDismissRequest = { picker = null },
            title = { Text(stringResource(R.string.settings_dns_custom)) },
            text = {
                OutlinedTextField(
                    value = customDnsText,
                    onValueChange = { customDnsText = it },
                    singleLine = true,
                    placeholder = { Text("https://8.8.8.8/dns-query  /  1.1.1.1") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.update {
                        it.copy(dnsPreset = "custom", dnsCustom = customDnsText.trim())
                    }
                    picker = null
                }) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { picker = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
        "strategy" -> OptionPickerDialog(
            title = stringResource(R.string.settings_dns_strategy),
            options = listOf("ipv4_only", "prefer_ipv4", "prefer_ipv6", "ipv6_only")
                .map { PickerOption(it, it) },
            selectedValue = settings.dnsStrategy,
            onDismiss = { picker = null },
            onSelect = { viewModel.update { s -> s.copy(dnsStrategy = it) } },
        )
        "split" -> OptionPickerDialog(
            title = stringResource(R.string.settings_split_mode),
            options = listOf(
                PickerOption("off", stringResource(R.string.settings_split_off)),
                PickerOption("exclude", stringResource(R.string.settings_split_exclude)),
                PickerOption("include", stringResource(R.string.settings_split_include)),
            ),
            selectedValue = settings.splitMode,
            onDismiss = { picker = null },
            onSelect = { viewModel.update { s -> s.copy(splitMode = it) } },
        )
        "interval" -> OptionPickerDialog(
            title = stringResource(R.string.settings_update_interval),
            options = listOf(1, 6, 12, 24, 168).map { hours ->
                PickerOption(
                    hours.toString(),
                    if (hours >= 24 && hours % 24 == 0) {
                        stringResource(R.string.format_days, hours / 24)
                    } else {
                        stringResource(R.string.format_hours, hours)
                    },
                )
            },
            selectedValue = settings.updateIntervalHours.toString(),
            onDismiss = { picker = null },
            onSelect = { value ->
                viewModel.update { s -> s.copy(updateIntervalHours = value.toIntOrNull() ?: 12) }
            },
        )
        "loglevel" -> OptionPickerDialog(
            title = stringResource(R.string.settings_log_level),
            options = listOf("error", "warn", "info", "debug", "trace")
                .map { PickerOption(it, it) },
            selectedValue = settings.logLevel,
            onDismiss = { picker = null },
            onSelect = { viewModel.update { s -> s.copy(logLevel = it) } },
        )
        "exportPw" -> AlertDialog(
            onDismissRequest = { picker = null },
            title = { Text(stringResource(R.string.settings_export)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = exportPassword,
                        onValueChange = { exportPassword = it; passwordError = null },
                        label = { Text(stringResource(R.string.settings_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = exportPasswordRepeat,
                        onValueChange = { exportPasswordRepeat = it; passwordError = null },
                        label = { Text(stringResource(R.string.settings_password_repeat)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    passwordError?.let { error ->
                        Spacer(Modifier.height(8.dp))
                        Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when {
                        exportPassword.length < 6 -> passwordError =
                            context.getString(R.string.settings_password)
                        exportPassword != exportPasswordRepeat -> passwordError =
                            context.getString(R.string.settings_password_mismatch)
                        else -> {
                            picker = null
                            exportLauncher.launch("mrc-vpn-backup.mrcb")
                        }
                    }
                }) { Text(stringResource(R.string.settings_export)) }
            },
            dismissButton = {
                TextButton(onClick = { picker = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
        "importPw" -> AlertDialog(
            onDismissRequest = { picker = null; pendingImportBytes = null },
            title = { Text(stringResource(R.string.settings_import)) },
            text = {
                OutlinedTextField(
                    value = importPassword,
                    onValueChange = { importPassword = it },
                    label = { Text(stringResource(R.string.settings_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val bytes = pendingImportBytes ?: run {
                        picker = null
                        return@TextButton
                    }
                    picker = null
                    scope.launch {
                        runCatching { viewModel.importBackup(bytes, importPassword) }
                            .onSuccess { count ->
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.settings_import_done, count),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                            .onFailure { error ->
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.settings_import_failed,
                                        error.message ?: "",
                                    ),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        pendingImportBytes = null
                    }
                }) { Text(stringResource(R.string.settings_import)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    picker = null
                    pendingImportBytes = null
                }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    if (confirmReset) {
        ConfirmDialog(
            title = stringResource(R.string.settings_reset_all),
            message = stringResource(R.string.settings_reset_confirm),
            confirmLabel = stringResource(R.string.common_confirm),
            onDismiss = { confirmReset = false },
            onConfirm = {
                viewModel.reset()
                Toast.makeText(context, R.string.settings_reset_done, Toast.LENGTH_SHORT).show()
            },
        )
    }
}

@Composable
private fun dnsPresetLabel(settings: AppSettings): String = when (settings.dnsPreset) {
    "cloudflare" -> stringResource(R.string.dns_cloudflare)
    "google" -> stringResource(R.string.dns_google)
    "quad9" -> stringResource(R.string.dns_quad9)
    "shecan" -> stringResource(R.string.dns_shepan)
    "auto" -> stringResource(R.string.dns_auto)
    "custom" -> settings.dnsCustom.ifBlank { stringResource(R.string.settings_dns_custom) }
    else -> settings.dnsPreset
}

@Composable
private fun splitModeLabel(mode: String): String = when (mode) {
    "exclude" -> stringResource(R.string.settings_split_exclude)
    "include" -> stringResource(R.string.settings_split_include)
    else -> stringResource(R.string.settings_split_off)
}

@Composable
private fun intervalLabel(hours: Int): String =
    if (hours >= 24 && hours % 24 == 0) {
        stringResource(R.string.format_days, hours / 24)
    } else {
        stringResource(R.string.format_hours, hours)
    }

@Composable
private fun PickerRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = com.mrcvpn.app.ui.theme.Gold,
        )
        Icon(
            Icons.Filled.ChevronRight, null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SwitchRow(
    label: String,
    hint: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            if (!hint.isNullOrBlank()) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

package com.mrcvpn.app.ui.settings

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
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
import com.mrcvpn.app.data.settings.SettingsRepository
import com.mrcvpn.app.ui.components.EmptyState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledAppUi(
    val label: String,
    val packageName: String,
    val icon: ImageBitmap?,
    val isSystem: Boolean,
)

class AppPickerViewModel(
    context: Context,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val appContext = context.applicationContext

    val settings = settingsRepository.settings

    private val _apps = MutableStateFlow<List<InstalledAppUi>?>(null)
    val apps: StateFlow<List<InstalledAppUi>?> = _apps

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _showSystem = MutableStateFlow(false)
    val showSystem: StateFlow<Boolean> = _showSystem

    val visibleApps = combine(_apps, settingsRepository.settings, _query, _showSystem) {
        apps, settings, query, showSystem ->
        val list = apps ?: return@combine emptyList()
        list.filter { app ->
            (showSystem || !app.isSystem) &&
                (query.isBlank() ||
                    app.label.lowercase().contains(query.trim().lowercase()) ||
                    app.packageName.lowercase().contains(query.trim().lowercase()))
        }.map { app ->
            app to (app.packageName in settings.splitPackages)
        }
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            _apps.value = withContext(Dispatchers.IO) { loadInstalledApps() }
        }
    }

    fun setQuery(q: String) { _query.value = q }
    fun setShowSystem(v: Boolean) { _showSystem.value = v }

    fun togglePackage(pkg: String) {
        viewModelScope.launch {
            settingsRepository.update { settings ->
                val next = settings.splitPackages.toMutableSet()
                if (pkg in next) next -= pkg else next += pkg
                settings.copy(splitPackages = next)
            }
        }
    }

    private fun loadInstalledApps(): List<InstalledAppUi> {
        val pm = appContext.packageManager
        val infos: List<ApplicationInfo> = runCatching {
            pm.getInstalledApplications(PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
        return infos
            .filter { it.packageName != appContext.packageName }
            .map { info ->
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                InstalledAppUi(
                    label = runCatching { pm.getApplicationLabel(info).toString() }
                        .getOrDefault(info.packageName),
                    packageName = info.packageName,
                    icon = runCatching {
                        val drawable = pm.getApplicationIcon(info)
                        val size = 96
                        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        drawable.setBounds(0, 0, size, size)
                        drawable.draw(canvas)
                        bitmap.asImageBitmap()
                    }.getOrNull(),
                    isSystem = isSystem,
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    companion object {
        fun factory(
            context: Context,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AppPickerViewModel(context, settingsRepository) }
        }
    }
}

@Composable
fun AppPickerScreen(
    viewModel: AppPickerViewModel,
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState(AppSettings())
    val apps by viewModel.apps.collectAsState()
    val visible by viewModel.visibleApps.collectAsState()
    val query by viewModel.query.collectAsState()
    val showSystem by viewModel.showSystem.collectAsState()

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, stringResource(R.string.common_back))
            }
            Column {
                Text(
                    text = stringResource(R.string.apps_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.settings_split_count, settings.splitPackages.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { viewModel.setQuery(it) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.apps_search_hint)) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = showSystem,
                onClick = { viewModel.setShowSystem(!showSystem) },
                label = { Text(stringResource(R.string.apps_system_hint)) },
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = splitModeSummary(settings),
                style = MaterialTheme.typography.bodySmall,
                color = com.mrcvpn.app.ui.theme.Gold,
            )
        }
        Spacer(Modifier.height(8.dp))

        when {
            apps == null -> {
                Column(
                    Modifier.fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.apps_loading))
                }
            }
            visible.isEmpty() -> EmptyState(stringResource(R.string.common_empty))
            else -> LazyColumn(Modifier.weight(1f)) {
                items(visible, key = { it.first.packageName }) { (app, selected) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app.icon != null) {
                            Image(
                                bitmap = app.icon,
                                contentDescription = null,
                                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            Box(
                                Modifier.size(42.dp).clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(app.label.take(1).uppercase())
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Checkbox(
                            checked = selected,
                            onCheckedChange = { viewModel.togglePackage(app.packageName) },
                        )
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun splitModeSummary(settings: AppSettings): String = when (settings.splitMode) {
    "exclude" -> stringResource(R.string.settings_split_exclude)
    "include" -> stringResource(R.string.settings_split_include)
    else -> stringResource(R.string.settings_split_off)
}

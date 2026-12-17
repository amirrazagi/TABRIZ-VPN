package com.mrcvpn.app.ui.subscriptions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import com.mrcvpn.app.core.model.Subscription
import com.mrcvpn.app.core.util.FormatUtils
import com.mrcvpn.app.data.repository.SubscriptionErrorKind
import com.mrcvpn.app.data.repository.SubscriptionException
import com.mrcvpn.app.data.repository.SubscriptionRepository
import com.mrcvpn.app.ui.components.ConfirmDialog
import com.mrcvpn.app.ui.components.EmptyState
import com.mrcvpn.app.ui.components.GlassCard
import com.mrcvpn.app.ui.theme.Gold
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

class SubscriptionsViewModel(
    private val repository: SubscriptionRepository,
) : ViewModel() {

    val subscriptions = repository.subscriptions

    private val _updatingIds = MutableStateFlow<Set<Long>>(emptySet())
    val updatingIds: StateFlow<Set<Long>> = _updatingIds

    suspend fun add(url: String, name: String?): Int = repository.addByUrl(url, name)

    suspend fun update(id: Long): Int {
        _updatingIds.value = _updatingIds.value + id
        return try {
            repository.updateById(id)
        } finally {
            _updatingIds.value = _updatingIds.value - id
        }
    }

    suspend fun updateAll(): Int {
        var total = 0
        for (sub in repository.getAllOnce()) {
            if (sub.url.isBlank()) continue
            total += runCatching { update(sub.id) }.getOrDefault(0)
        }
        return total
    }

    fun delete(id: Long) {
        viewModelScope.launch { repository.delete(id) }
    }

    fun rename(id: Long, name: String) {
        viewModelScope.launch { repository.rename(id, name) }
    }

    fun setAutoUpdate(id: Long, enabled: Boolean) {
        viewModelScope.launch { repository.setAutoUpdate(id, enabled) }
    }

    companion object {
        fun factory(repository: SubscriptionRepository): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { SubscriptionsViewModel(repository) }
            }
    }
}

@Composable
fun SubscriptionsScreen(
    viewModel: SubscriptionsViewModel,
    onOpenConfigs: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val subscriptions by viewModel.subscriptions.collectAsState(emptyList())
    val updatingIds by viewModel.updatingIds.collectAsState()

    var urlText by remember { mutableStateOf("") }
    var nameText by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Subscription?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Subscription?>(null) }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.subs_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.subs_config_count, subscriptions.sumOf { it.configCount }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpenConfigs) {
                Text(stringResource(R.string.nav_configs))
            }
            if (subscriptions.size > 1) {
                TextButton(
                    onClick = {
                        if (adding) return@TextButton
                        adding = true
                        scope.launch {
                            runCatching { viewModel.updateAll() }
                                .onSuccess { count ->
                                    toast(context.getString(R.string.subs_update_done, count))
                                }
                                .onFailure { error ->
                                    toast(subscriptionErrorText(context, error))
                                }
                            adding = false
                        }
                    },
                    enabled = !adding,
                ) {
                    Text(stringResource(R.string.subs_update_all))
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Add subscription card
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.subs_add),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.subs_url_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = nameText,
                        onValueChange = { nameText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.subs_name_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            val pasted = clipboardText(context)
                            if (pasted.isNullOrBlank()) {
                                toast(context.getString(R.string.subs_clipboard_empty))
                            } else {
                                urlText = pasted.trim()
                            }
                        },
                    ) {
                        Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.subs_paste))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val url = urlText.trim()
                        if (url.isEmpty()) {
                            toast(context.getString(R.string.subs_invalid_url))
                            return@Button
                        }
                        adding = true
                        scope.launch {
                            runCatching { viewModel.add(url, nameText) }
                                .onSuccess { count ->
                                    toast(context.getString(R.string.subs_update_done, count))
                                    urlText = ""
                                    nameText = ""
                                }
                                .onFailure { error ->
                                    toast(subscriptionErrorText(context, error))
                                }
                            adding = false
                        }
                    },
                    enabled = !adding,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (adding) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.subs_add))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.subs_add_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (subscriptions.isEmpty()) {
            EmptyState(stringResource(R.string.subs_empty))
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(subscriptions, key = { it.id }) { sub ->
                    SubscriptionCard(
                        sub = sub,
                        isUpdating = sub.id in updatingIds || adding,
                        onUpdate = {
                            scope.launch {
                                runCatching { viewModel.update(sub.id) }
                                    .onSuccess { count ->
                                        toast(context.getString(R.string.subs_update_done, count))
                                    }
                                    .onFailure { error ->
                                        toast(subscriptionErrorText(context, error))
                                    }
                            }
                        },
                        onRename = {
                            renameTarget = sub
                            renameText = sub.name
                        },
                        onDelete = { deleteTarget = sub },
                        onAutoUpdateChange = { enabled ->
                            viewModel.setAutoUpdate(sub.id, enabled)
                        },
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }

    renameTarget?.let { sub ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.subs_rename)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.rename(sub.id, renameText)
                    renameTarget = null
                }) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    deleteTarget?.let { sub ->
        ConfirmDialog(
            title = stringResource(R.string.common_delete),
            message = stringResource(R.string.subs_delete_confirm),
            confirmLabel = stringResource(R.string.common_delete),
            onDismiss = { deleteTarget = null },
            onConfirm = { viewModel.delete(sub.id) },
        )
    }
}

@Composable
private fun SubscriptionCard(
    sub: Subscription,
    isUpdating: Boolean,
    onUpdate: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onAutoUpdateChange: (Boolean) -> Unit,
) {
    val locale = Locale.getDefault()
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = sub.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        text = sub.displayHost,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (isUpdating) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onUpdate) {
                        Icon(Icons.Filled.Refresh, stringResource(R.string.subs_update), tint = Gold)
                    }
                }
                IconButton(onClick = onRename) {
                    Icon(Icons.Filled.Edit, stringResource(R.string.subs_rename))
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        stringResource(R.string.common_delete),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.subs_config_count, sub.configCount) +
                    " · " +
                    if (sub.lastUpdatedAt > 0) {
                        stringResource(
                            R.string.subs_updated_at,
                            FormatUtils.dateTime(sub.lastUpdatedAt, locale),
                        )
                    } else {
                        stringResource(R.string.subs_never_updated)
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val total = sub.totalBytes
            val used = sub.usedBytes
            if (total != null && total > 0 && used != null) {
                Spacer(Modifier.height(10.dp))
                val fraction = (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (fraction > 0.9f) MaterialTheme.colorScheme.error else Gold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.subs_usage,
                        FormatUtils.bytes(used, locale),
                        FormatUtils.bytes(total, locale),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            sub.expireAt?.takeIf { it > 0 }?.let { expireMs ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.subs_expire,
                        FormatUtils.date(expireMs, locale),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (sub.url.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.subs_auto_update),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = sub.autoUpdate, onCheckedChange = onAutoUpdateChange)
                }
            }
        }
    }
}

private fun clipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip: ClipData = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

/** Maps repository failures to clear, localized user-facing messages. */
private fun subscriptionErrorText(context: android.content.Context, error: Throwable): String {
    val ex = error as? SubscriptionException
        ?: return error.message ?: error.javaClass.simpleName
    return when (ex.kind) {
        SubscriptionErrorKind.NETWORK -> context.getString(R.string.subs_err_network)
        SubscriptionErrorKind.HTTP -> context.getString(R.string.subs_err_http, ex.httpCode ?: 0)
        SubscriptionErrorKind.NO_CONFIGS -> context.getString(R.string.subs_err_no_configs)
        SubscriptionErrorKind.INVALID_URL -> context.getString(R.string.subs_err_invalid_url)
        SubscriptionErrorKind.DUPLICATE -> context.getString(R.string.subs_err_duplicate)
        SubscriptionErrorKind.TOO_LARGE -> context.getString(R.string.subs_err_too_large)
        SubscriptionErrorKind.EMPTY_BODY -> context.getString(R.string.subs_err_empty)
    }
}

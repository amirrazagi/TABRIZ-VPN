package com.mrcvpn.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.parser.CountryDetector
import com.mrcvpn.app.ui.theme.Gold
import java.util.Locale

enum class ServerRowAction { COPY, SHARE, DELETE, FAVORITE }

@Composable
fun ServerRow(
    config: ServerConfig,
    isSelected: Boolean,
    isLastUsed: Boolean,
    livePingMs: Int?,
    isConnectedToThis: Boolean,
    onTap: () -> Unit,
    onConnectTap: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAction: (ServerRowAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val ping = livePingMs ?: config.pingMs
    val openVpn = config.protocol == ServerProtocol.OPENVPN

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onTap() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CountryBadge(config.countryCode)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = config.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isSelected) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = Gold,
                        modifier = Modifier.size(18.dp).padding(start = 4.dp),
                    )
                }
            }
            Text(
                text = "${config.server}:${config.port}" +
                    (countrySuffix(config.countryCode)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProtocolTag(config.protocol.displayName)
                if (isLastUsed && !isSelected) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.servers_last_used),
                        style = MaterialTheme.typography.labelSmall,
                        color = Gold,
                    )
                }
                if (isConnectedToThis) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.home_connected),
                        style = MaterialTheme.typography.labelSmall,
                        color = com.mrcvpn.app.ui.theme.ConnectedGreen,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = ping?.let { "$it ms" } ?: "—",
                style = MaterialTheme.typography.labelLarge,
                color = pingColor(ping),
                fontWeight = FontWeight.Bold,
            )
            if (!openVpn) {
                IconButton(
                    onClick = onConnectTap,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.servers_connect),
                        tint = Gold,
                    )
                }
            }
        }

        FavoriteButton(config.isFavorite) { onToggleFavorite() }

        BoxMenu(
            open = menuOpen,
            onOpenChange = { menuOpen = it },
            onAction = { action ->
                menuOpen = false
                onAction(action)
            },
        )
    }
}

@Composable
private fun countrySuffix(countryCode: String?): String {
    if (countryCode.isNullOrBlank()) return ""
    val name = CountryDetector.localizedName(countryCode, Locale.getDefault())
    return if (name.isBlank()) "" else " · $name"
}

@Composable
private fun BoxMenu(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onAction: (ServerRowAction) -> Unit,
) {
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { onOpenChange(true) }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { onOpenChange(false) }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_copy)) },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                onClick = { onAction(ServerRowAction.COPY) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_share)) },
                leadingIcon = { Icon(Icons.Filled.Share, null) },
                onClick = { onAction(ServerRowAction.SHARE) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_delete)) },
                leadingIcon = { Icon(Icons.Filled.Delete, null) },
                onClick = { onAction(ServerRowAction.DELETE) },
            )
        }
    }
}

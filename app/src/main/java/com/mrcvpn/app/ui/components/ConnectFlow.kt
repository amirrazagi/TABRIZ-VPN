package com.mrcvpn.app.ui.components

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Returns a lambda that either runs [onStart] immediately (VPN permission
 * already granted) or launches the system VPN-consent dialog and runs
 * [onStart] only when the user grants it.
 */
@Composable
fun rememberConnectWithPermission(
    onStart: () -> Unit,
    onDenied: () -> Unit = {},
): () -> Unit {
    val context = LocalContext.current
    val activity = context as? Activity
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            onStart()
        } else {
            onDenied()
        }
    }
    return remember(activity, launcher) {
        {
            val intent = activity?.let { VpnService.prepare(it) }
            if (intent == null) {
                onStart()
            } else {
                launcher.launch(intent)
            }
        }
    }
}

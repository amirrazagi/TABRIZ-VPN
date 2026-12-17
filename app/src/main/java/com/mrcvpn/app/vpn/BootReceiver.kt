package com.mrcvpn.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mrcvpn.app.data.settings.SettingsRepository

/**
 * Optionally reconnects the VPN after a reboot, but only when the user
 * explicitly enabled "Connect on boot" in settings. Android requires a
 * foreground service for this; BOOT_COMPLETED receivers are exempt from the
 * Android 12+ background foreground-service-start restriction, and any
 * failure is logged instead of crashing.
 *
 * Direct-boot note: the app accesses credential-protected storage, so on
 * LOCKED_BOOT_COMPLETED the database may still be encrypted — we only log
 * and let the regular BOOT_COMPLETED pass (or the UI) handle the start.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            return
        }
        if (action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            VpnStateBus.log("boot", "Locked boot received; waiting for unlock (regular boot pass follows).")
            return
        }
        if (!SettingsRepository.mirroredAutoBoot(context)) return
        val serverId = SettingsRepository.mirroredSelectedServerId(context)
        if (serverId == null) {
            VpnStateBus.log("boot", "Auto-connect on boot is on but no server is selected; skipping.")
            return
        }
        runCatching {
            VpnController.start(context.applicationContext, serverId)
            VpnStateBus.log("boot", "Auto-connect on boot requested for server #$serverId.")
        }.onFailure { e ->
            VpnStateBus.log(
                "boot",
                "Auto-connect on boot failed: ${e.javaClass.simpleName}: ${e.message}"
            )
        }
    }
}

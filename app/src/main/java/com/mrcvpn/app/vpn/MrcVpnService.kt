package com.mrcvpn.app.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import com.mrcvpn.app.MainActivity
import com.mrcvpn.app.MrcApplication
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.AppSettings
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.SessionRecord
import com.mrcvpn.app.core.model.VpnStatus
import com.mrcvpn.app.core.singbox.SingBoxConfigBuilder
import com.mrcvpn.app.core.util.FormatUtils
import io.nekohasekai.libbox.BoxService
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Connections
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * The real Android VPN service. sing-box (libbox) owns the tunnel: it calls
 * [openTun] to create the TUN interface, [autoDetectInterfaceControl] to
 * protect its sockets, [getInterfaces]/default-interface callbacks to track
 * the physical network, and [writeLog] for core logs.
 *
 * A libbox command server is started alongside the core so the app can read
 * live traffic counters (status client), run URL-tests through the tunnel,
 * and switch the selector outbound without reconnecting.
 */
class MrcVpnService : VpnService(), PlatformInterface, CommandServerHandler {

    companion object {
        const val ACTION_START = "com.mrcvpn.app.action.START"
        const val ACTION_STOP = "com.mrcvpn.app.action.STOP"
        const val EXTRA_SERVER_ID = "server_id"

        private const val CHANNEL_ID = "vpn_connection"
        private const val NOTIFICATION_ID = 1001
        private const val STATUS_INTERVAL_NS = 1_000_000_000L // 1s in nanoseconds

        @Volatile
        var activeService: MrcVpnService? = null
            private set
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startJob: Job? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var boxService: BoxService? = null

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var statusClient: CommandClient? = null

    private val tunLock = Any()
    private var tunPfd: ParcelFileDescriptor? = null

    @Volatile
    private var currentSettings: AppSettings? = null

    @Volatile
    private var currentServer: ServerConfig? = null

    @Volatile
    private var tagById: Map<Long, String> = emptyMap()

    @Volatile
    private var startedAtMs: Long = 0

    @Volatile
    private var baselineCaptured = false

    @Volatile
    private var baselineUp: Long = 0

    @Volatile
    private var baselineDown: Long = 0

    @Volatile
    private var lastFlushedUp: Long = 0

    @Volatile
    private var lastFlushedDown: Long = 0

    @Volatile
    private var lastFlushMinute: Long = -1

    @Volatile
    private var lastNotificationUpdateMs: Long = 0

    @Volatile
    private var defaultInterfaceListener: InterfaceUpdateListener? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallbackRegistered = false
    private var screenReceiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF &&
                currentSettings?.disconnectOnScreenOff == true
            ) {
                VpnStateBus.log("service", "Screen turned off — disconnecting (user setting).")
                requestStop()
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = notifyDefaultInterface()
        override fun onLost(network: Network) = notifyDefaultInterface()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            notifyDefaultInterface()
    }

    // ------------------------------------------------------------- lifecycle
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent): IBinder {
        return super.onBind(intent) ?: android.os.Binder()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                VpnStateBus.log("service", "Stop requested.")
                requestStop()
                return START_NOT_STICKY
            }
            else -> {
                if (VpnStateBus.serviceRunning) {
                    // Already up: a new START with a different server switches in place.
                    val requested = intent?.getLongExtra(EXTRA_SERVER_ID, -1L) ?: -1L
                    if (requested > 0 && requested != VpnStateBus.state.value.serverId) {
                        switchServer(requested)
                    }
                    return START_NOT_STICKY
                }
                activeService = this
                VpnStateBus.setRunning(true)
                stopRequested = false
                startForegroundCompat(connecting = true, serverName = null)
                val requestedId = intent?.getLongExtra(EXTRA_SERVER_ID, -1L)?.takeIf { it > 0 }
                launchStart(requestedId)
                return START_NOT_STICKY
            }
        }
    }

    override fun onRevoke() {
        VpnStateBus.log("service", "Android revoked the VPN (another VPN took over or permission removed).")
        requestStop()
        super.onRevoke()
    }

    override fun onDestroy() {
        activeService = null
        VpnStateBus.setRunning(false)
        unregisterNetworkCallback()
        unregisterScreenReceiver()
        releaseWakeLock()
        runBlocking(Dispatchers.IO) {
            runCatching { statusClient?.disconnect() }
            runCatching { commandServer?.setService(null) }
            runCatching { boxService?.close() }
            runCatching { commandServer?.close() }
            synchronized(tunLock) {
                runCatching { tunPfd?.close() }
                tunPfd = null
            }
        }
        serviceScope.coroutineContext.cancelChildren()
        super.onDestroy()
    }

    fun requestStop() {
        stopRequested = true
        startJob?.cancel()
        serviceScope.launch { stopCore() }
    }

    // ------------------------------------------------------------ start/stop
    private fun launchStart(requestedServerId: Long?) {
        if (startJob?.isActive == true) return
        startJob = serviceScope.launch {
            val container = (application as MrcApplication).container
            val settings = runCatching { container.settingsRepository.settings.first() }
                .getOrDefault(AppSettings())
            currentSettings = settings
            var attempt = 0
            while (!stopRequested) {
                try {
                    startCore(container, settings, requestedServerId)
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    attempt++
                    val message = e.message ?: e.javaClass.simpleName
                    VpnStateBus.log("service", "Start attempt $attempt failed: $message")
                    cleanupPartialCore()
                    if (stopRequested) return@launch
                    if (settings.autoReconnect && attempt < 3) {
                        VpnStateBus.update {
                            it.copy(
                                status = VpnStatus.CONNECTING,
                                retryAttempt = attempt,
                                errorMessage = null,
                            )
                        }
                        delay((1000L shl attempt).coerceAtMost(8000L))
                        continue
                    }
                    VpnStateBus.update {
                        it.copy(
                            status = VpnStatus.ERROR,
                            errorMessage = getString(
                                R.string.vpn_start_failed,
                                VpnStateBus.sanitize(message)
                            ),
                            retryAttempt = 0,
                        )
                    }
                    finishStop(stopSelfNow = true)
                    return@launch
                }
            }
        }
    }

    private suspend fun startCore(
        container: com.mrcvpn.app.di.AppContainer,
        settings: AppSettings,
        requestedServerId: Long?,
    ) {
        container.ensureLibboxInitialized()
        val servers = container.serverRepository.getAllOnce()
        if (servers.isEmpty()) {
            throw IllegalStateException(getString(R.string.vpn_no_server_error))
        }
        val selected = servers.firstOrNull { it.id == requestedServerId }
            ?: settings.selectedServerId?.let { id -> servers.firstOrNull { it.id == id } }
            ?: servers.maxByOrNull { it.lastUsedAt }
            ?: servers.first()
        if (!selected.isConnectable) {
            throw IllegalStateException(
                getString(R.string.vpn_unsupported_protocol, selected.protocol.displayName)
            )
        }
        currentServer = selected
        VpnStateBus.update {
            it.copy(
                status = VpnStatus.CONNECTING,
                serverId = selected.id,
                serverName = selected.name,
                errorMessage = null,
            )
        }
        updateNotification(connecting = true, serverName = selected.name)
        VpnStateBus.log("service", "Connecting to ${selected.name} (${selected.protocol.displayName})…")

        val connectable = servers.filter { it.isConnectable }
        val json = SingBoxConfigBuilder.build(connectable, selected, settings, packageName)
        try {
            Libbox.checkConfig(json)
        } catch (e: Exception) {
            throw IllegalStateException(
                getString(R.string.vpn_config_invalid, VpnStateBus.sanitize(e.message ?: "check failed"))
            )
        }
        tagById = connectable.associate { it.id to SingBoxConfigBuilder.tagFor(it) }

        val box = Libbox.newService(json, this)
        boxService = box
        if (commandServer == null) {
            val server = Libbox.newCommandServer(this, 512)
            server.start()
            commandServer = server
        }
        commandServer?.setService(box)

        val status = makeStatusClient()
        statusClient = status
        status.connect()

        withContext(Dispatchers.IO) { box.start() }

        // Connected.
        startedAtMs = System.currentTimeMillis()
        baselineCaptured = false
        baselineUp = 0; baselineDown = 0
        lastFlushedUp = 0; lastFlushedDown = 0
        lastFlushMinute = -1
        VpnStateBus.resetTraffic()
        VpnStateBus.update {
            it.copy(
                status = VpnStatus.CONNECTED,
                serverId = selected.id,
                serverName = selected.name,
                connectedAtMs = startedAtMs,
                errorMessage = null,
                retryAttempt = 0,
            )
        }
        container.serverRepository.touchLastUsed(selected.id)
        container.settingsRepository.setSelectedServer(selected.id)
        ensureNetworkCallback()
        if (settings.disconnectOnScreenOff) registerScreenReceiver()
        acquireWakeLock()
        updateNotification(connecting = false, serverName = selected.name)
        VpnStateBus.log(
            "service",
            "Connected to ${selected.name} (core ${runCatching { Libbox.version() }.getOrDefault("?")})."
        )
    }

    private suspend fun cleanupPartialCore() {
        runCatching { statusClient?.disconnect() }
        statusClient = null
        runCatching { commandServer?.setService(null) }
        runCatching { boxService?.close() }
        boxService = null
        synchronized(tunLock) {
            runCatching { tunPfd?.close() }
            tunPfd = null
        }
    }

    private suspend fun stopCore() {
        val wasActive = VpnStateBus.state.value.status == VpnStatus.CONNECTED ||
            VpnStateBus.state.value.status == VpnStatus.CONNECTING
        if (wasActive) {
            VpnStateBus.update { it.copy(status = VpnStatus.DISCONNECTING) }
        }
        // Flush remaining traffic + write the session record before teardown.
        flushStats(final = true)
        cleanupPartialCore()
        unregisterScreenReceiver()
        releaseWakeLock()
        finishStop(stopSelfNow = true)
    }

    private suspend fun finishStop(stopSelfNow: Boolean) {
        val container = (application as? MrcApplication)?.container
        if (container != null && startedAtMs > 0) {
            val state = VpnStateBus.state.value
            val endedAt = System.currentTimeMillis()
            if (endedAt - startedAtMs >= 5000 || state.sessionUpBytes + state.sessionDownBytes > 0) {
                runCatching {
                    container.statsRepository.recordSession(
                        SessionRecord(
                            serverId = currentServer?.id ?: state.serverId,
                            serverName = currentServer?.name ?: state.serverName ?: "Unknown",
                            startedAt = startedAtMs,
                            endedAt = endedAt,
                            upBytes = state.sessionUpBytes,
                            downBytes = state.sessionDownBytes,
                        )
                    )
                }
            }
        }
        startedAtMs = 0
        currentServer = null
        baselineCaptured = false
        VpnStateBus.setRunning(false)
        if (activeService === this) activeService = null
        VpnStateBus.update {
            it.copy(
                status = VpnStatus.DISCONNECTED,
                connectedAtMs = null,
                upSpeedBps = 0,
                downSpeedBps = 0,
                sessionUpBytes = 0,
                sessionDownBytes = 0,
                connections = 0,
                isUrlTesting = false,
            )
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        if (stopSelfNow) stopSelf()
    }

    private suspend fun flushStats(final: Boolean) {
        val container = (application as? MrcApplication)?.container ?: return
        val state = VpnStateBus.state.value
        // Session counters in the bus already include everything since
        // baseline; lastFlushed* tracks what was written to the day table.
        val upDelta = (state.sessionUpBytes - lastFlushedUp).coerceAtLeast(0)
        val downDelta = (state.sessionDownBytes - lastFlushedDown).coerceAtLeast(0)
        if (upDelta > 0 || downDelta > 0) {
            runCatching {
                container.statsRepository.recordTrafficDelta(upDelta, downDelta)
            }
            lastFlushedUp += upDelta
            lastFlushedDown += downDelta
        }
        @Suppress("UNUSED_EXPRESSION")
        final
    }

    // --------------------------------------------------------- server switch
    fun switchServer(serverId: Long): Boolean {
        val tag = tagById[serverId] ?: return false
        serviceScope.launch {
            try {
                val client = Libbox.newStandaloneCommandClient()
                client.selectOutbound(SingBoxConfigBuilder.SELECTOR_TAG, tag)
                val container = (application as MrcApplication).container
                val servers = container.serverRepository.getAllOnce()
                val server = servers.firstOrNull { it.id == serverId }
                if (server != null) {
                    currentServer = server
                    container.serverRepository.touchLastUsed(server.id)
                    container.settingsRepository.setSelectedServer(server.id)
                    VpnStateBus.update {
                        it.copy(serverId = server.id, serverName = server.name)
                    }
                    updateNotification(connecting = false, serverName = server.name)
                    VpnStateBus.log("service", "Switched outbound to ${server.name}.")
                }
            } catch (e: Exception) {
                VpnStateBus.log("service", "Server switch failed: ${e.message}")
            }
        }
        return true
    }

    fun runUrlTest(callback: (Map<Long, Int>) -> Unit) {
        serviceScope.launch {
            if (VpnStateBus.state.value.status != VpnStatus.CONNECTED) {
                callback(emptyMap())
                return@launch
            }
            VpnStateBus.update { it.copy(isUrlTesting = true) }
            var delays: Map<Long, Int> = emptyMap()
            try {
                val standalone = Libbox.newStandaloneCommandClient()
                standalone.urlTest(SingBoxConfigBuilder.SELECTOR_TAG)
                // URL-test is asynchronous inside the core; poll the group
                // histories until they appear (bounded).
                repeat(4) { attempt ->
                    if (attempt > 0 || delays.isEmpty()) {
                        delay(if (attempt == 0) 600 else 1200)
                    }
                    val fetched = fetchGroupDelays()
                    if (fetched.isNotEmpty()) {
                        delays = fetched
                        return@repeat
                    }
                }
                if (delays.isNotEmpty()) {
                    val container = (application as MrcApplication).container
                    container.serverRepository.updatePingBatch(delays)
                    VpnStateBus.update { it.copy(urlTestDelays = delays) }
                    VpnStateBus.log("service", "URL-test finished for ${delays.size} servers.")
                }
            } catch (e: Exception) {
                VpnStateBus.log("service", "URL-test failed: ${e.message}")
            } finally {
                VpnStateBus.update { it.copy(isUrlTesting = false) }
            }
            callback(delays)
        }
    }

    private suspend fun fetchGroupDelays(): Map<Long, Int> {
        val latch = CompletableDeferred<Map<Long, Int>>()
        val handler = object : CommandClientHandler {
            override fun connected() = Unit
            override fun disconnected(message: String?) = Unit
            override fun clearLogs() = Unit
            override fun writeLogs(messageList: StringIterator?) {
                while (messageList != null && messageList.hasNext()) {
                    VpnStateBus.log("core", messageList.next() ?: "")
                }
            }
            override fun writeStatus(message: StatusMessage?) = Unit
            override fun writeGroups(message: OutboundGroupIterator?) {
                val result = mutableMapOf<Long, Int>()
                if (message != null) {
                    while (message.hasNext()) {
                        val group = message.next() ?: continue
                        val items = runCatching { group.items }.getOrNull() ?: continue
                        while (items.hasNext()) {
                            val item = items.next() ?: continue
                            val delayMs = runCatching { item.urlTestDelay }.getOrDefault(-1)
                            if (delayMs <= 0) continue
                            val id = parseServerIdFromTag(runCatching { item.tag }.getOrDefault(""))
                                ?: continue
                            result[id] = delayMs
                        }
                    }
                }
                if (!latch.isCompleted) latch.complete(result)
            }
            override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) = Unit
            override fun updateClashMode(newMode: String?) = Unit
            override fun writeConnections(message: Connections?) = Unit
        }
        val options = CommandClientOptions().apply {
            command = Libbox.CommandGroup
            statusInterval = 500_000_000L
        }
        val client = Libbox.newCommandClient(handler, options)
        return try {
            client.connect()
            val result = withTimeoutOrNull(6_000) { latch.await() } ?: emptyMap()
            result
        } catch (e: Exception) {
            emptyMap()
        } finally {
            runCatching { client.disconnect() }
        }
    }

    private fun parseServerIdFromTag(tag: String): Long? {
        // tag format: srv-<id>[-<name>]
        if (!tag.startsWith("srv-")) return null
        val rest = tag.removePrefix("srv-")
        val numeric = rest.takeWhile { it.isDigit() }
        return numeric.toLongOrNull()
    }

    // ------------------------------------------------------------- TUN setup
    override fun openTun(options: TunOptions): Int {
        if (prepare(this) != null) {
            throw IllegalStateException("VPN permission not granted")
        }
        val builder = Builder()
            .setSession("MRC VPN")
            .setMtu(options.mtu.coerceIn(576, 9000))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        var hasV4 = false
        var hasV6 = false
        options.inet4Address?.let { iter ->
            while (iter.hasNext()) {
                val prefix = iter.next()
                builder.addAddress(prefix.address(), prefix.prefix())
                hasV4 = true
            }
        }
        options.inet6Address?.let { iter ->
            while (iter.hasNext()) {
                val prefix = iter.next()
                builder.addAddress(prefix.address(), prefix.prefix())
                hasV6 = true
            }
        }
        if (!hasV4 && !hasV6) {
            builder.addAddress("172.19.0.1", 30)
            hasV4 = true
        }

        if (options.autoRoute) {
            val dns = runCatching { options.getDNSServerAddress()?.value }.getOrNull()
            if (!dns.isNullOrBlank()) {
                runCatching { builder.addDnsServer(dns) }
                    .onFailure { VpnStateBus.log("tun", "addDnsServer($dns) failed: ${it.message}") }
            }

            fun routePrefixToRoute(prefix: io.nekohasekai.libbox.RoutePrefix): Pair<String, Int> =
                prefix.address() to prefix.prefix()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var addedRoute = false
                options.inet4RouteAddress?.let { iter ->
                    while (iter.hasNext()) {
                        val (addr, prefix) = routePrefixToRoute(iter.next())
                        builder.addRoute(
                            IpPrefix(InetAddress.getByName(addr), prefix)
                        )
                        addedRoute = true
                    }
                }
                options.inet6RouteAddress?.let { iter ->
                    while (iter.hasNext()) {
                        val (addr, prefix) = routePrefixToRoute(iter.next())
                        builder.addRoute(
                            IpPrefix(InetAddress.getByName(addr), prefix)
                        )
                        addedRoute = true
                    }
                }
                if (!addedRoute) {
                    if (hasV4) builder.addRoute("0.0.0.0", 0)
                    if (hasV6) builder.addRoute("::", 0)
                }
                options.inet4RouteExcludeAddress?.let { iter ->
                    while (iter.hasNext()) {
                        val (addr, prefix) = routePrefixToRoute(iter.next())
                        runCatching {
                            builder.excludeRoute(
                                IpPrefix(InetAddress.getByName(addr), prefix)
                            )
                        }
                    }
                }
                options.inet6RouteExcludeAddress?.let { iter ->
                    while (iter.hasNext()) {
                        val (addr, prefix) = routePrefixToRoute(iter.next())
                        runCatching {
                            builder.excludeRoute(
                                IpPrefix(InetAddress.getByName(addr), prefix)
                            )
                        }
                    }
                }
            } else {
                var addedRoute = false
                options.inet4RouteRange?.let { iter ->
                    while (iter.hasNext()) {
                        val (addr, prefix) = routePrefixToRoute(iter.next())
                        builder.addRoute(addr, prefix)
                        addedRoute = true
                    }
                }
                options.inet6RouteRange?.let { iter ->
                    while (iter.hasNext()) {
                        val (addr, prefix) = routePrefixToRoute(iter.next())
                        builder.addRoute(addr, prefix)
                        addedRoute = true
                    }
                }
                if (!addedRoute) {
                    if (hasV4) builder.addRoute("0.0.0.0", 0)
                    if (hasV6) builder.addRoute("::", 0)
                }
            }

            // Split tunnelling package lists come from sing-box TunOptions.
            val includes = mutableListOf<String>()
            options.includePackage?.let { iter ->
                while (iter.hasNext()) {
                    iter.next()?.takeIf { it.isNotBlank() }?.let { includes += it }
                }
            }
            val excludes = mutableSetOf(packageName)
            options.excludePackage?.let { iter ->
                while (iter.hasNext()) {
                    iter.next()?.takeIf { it.isNotBlank() }?.let { excludes += it }
                }
            }
            if (includes.isNotEmpty()) {
                var allowed = 0
                for (pkg in includes) {
                    if (pkg == packageName) continue
                    try {
                        builder.addAllowedApplication(pkg)
                        allowed++
                    } catch (e: PackageManager.NameNotFoundException) {
                        VpnStateBus.log("tun", "Included app no longer installed: $pkg")
                    }
                }
                if (allowed == 0) {
                    VpnStateBus.log("tun", "No valid included apps; falling back to all apps.")
                }
            } else {
                for (pkg in excludes) {
                    try {
                        builder.addDisallowedApplication(pkg)
                    } catch (e: PackageManager.NameNotFoundException) {
                        VpnStateBus.log("tun", "Excluded app no longer installed: $pkg")
                    }
                }
            }
        }

        val pfd = builder.establish()
            ?: throw IllegalStateException("Android refused to establish the VPN interface")
        synchronized(tunLock) {
            runCatching { tunPfd?.close() }
            tunPfd = pfd
        }
        VpnStateBus.log("tun", "TUN established (mtu=${options.mtu}).")
        return pfd.fd
    }

    // ------------------------------------------------------- PlatformInterface
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        protect(fd)
    }

    override fun writeLog(message: String) {
        VpnStateBus.log("core", message)
    }

    override fun useProcFS(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cm = getSystemService(ConnectivityManager::class.java)
            if (cm != null) {
                val uid = runCatching {
                    cm.getConnectionOwnerUid(
                        ipProtocol,
                        InetSocketAddress(sourceAddress, sourcePort),
                        InetSocketAddress(destinationAddress, destinationPort)
                    )
                }.getOrDefault(Process.INVALID_UID)
                if (uid != Process.INVALID_UID) return uid
            }
        }
        throw FileNotFoundException("connection owner not found")
    }

    override fun packageNameByUid(uid: Int): String {
        return packageManager.getPackagesForUid(uid)?.firstOrNull()
            ?: throw FileNotFoundException("package not found for uid $uid")
    }

    override fun uidByPackageName(packageName: String): Int {
        return try {
            packageManager.getPackageUid(packageName, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            throw FileNotFoundException("package not found: $packageName")
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        defaultInterfaceListener = listener
        ensureNetworkCallback()
        notifyDefaultInterface()
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        if (defaultInterfaceListener == listener) {
            defaultInterfaceListener = null
        }
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val result = mutableListOf<LibboxNetworkInterface>()
        val cm = getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            val javaInterfaces = runCatching {
                java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            }.getOrDefault(emptyList())
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val linkProps = cm.getLinkProperties(network) ?: continue
                val name = linkProps.interfaceName ?: continue
                val nif = javaInterfaces.firstOrNull { it.name == name } ?: continue

                val boxInterface = LibboxNetworkInterface()
                boxInterface.name = name
                boxIfaceIndex(boxInterface, nif)
                boxInterface.addresses = StringIteratorImpl(
                    nif.interfaceAddresses.mapNotNull { ia ->
                        val addr = ia.address ?: return@mapNotNull null
                        val host = addr.hostAddress?.substringBefore('%')?.takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        val maxPrefix = if (addr is Inet6Address) 128 else 32
                        val prefix = ia.networkPrefixLength.toInt().coerceIn(0, maxPrefix)
                        "$host/$prefix"
                    }
                )
                var flags = 0
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
                }
                if (nif.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
                if (nif.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
                if (nif.supportsMulticast()) flags = flags or OsConstants.IFF_MULTICAST
                boxInterface.flags = flags
                boxInterface.type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                        Libbox.InterfaceTypeWIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                        Libbox.InterfaceTypeCellular
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                        Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }
                boxInterface.dnsServer = StringIteratorImpl(
                    linkProps.dnsServers.mapNotNull {
                        it.hostAddress?.substringBefore('%')?.takeIf { s -> s.isNotBlank() }
                    }
                )
                boxInterface.metered =
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                result += boxInterface
            }
        }
        return NetworkInterfaceIteratorImpl(result)
    }

    private fun boxIfaceIndex(target: LibboxNetworkInterface, source: java.net.NetworkInterface) {
        target.index = runCatching { source.index }.getOrDefault(0)
        target.mtu = runCatching { source.mtu }.getOrDefault(0)
    }

    override fun underNetworkExtension(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun readWIFIState(): WIFIState {
        return runCatching {
            val wm = getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val info = wm?.connectionInfo
            var ssid = info?.ssid ?: ""
            if (ssid == "<unknown ssid>") ssid = ""
            if (ssid.length >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
                ssid = ssid.substring(1, ssid.length - 1)
            }
            Libbox.newWIFIState(ssid, info?.bssid ?: "")
        }.getOrDefault(Libbox.newWIFIState("", ""))
    }

    override fun clearDNSCache() = Unit

    override fun sendNotification(notification: Notification) {
        val title = runCatching { notification.title }.getOrDefault("")
        if (title.isNotBlank()) {
            VpnStateBus.log("core", "notification: $title")
        }
    }

    // ---------------------------------------------------- CommandServerHandler
    override fun serviceReload() {
        VpnStateBus.log("service", "Core requested a service reload.")
        serviceScope.launch {
            val serverId = VpnStateBus.state.value.serverId
            stopRequested = true
            startJob?.cancel()
            stopCore()
            delay(300)
            stopRequested = false
            VpnStateBus.setRunning(true)
            activeService = this@MrcVpnService
            startForegroundCompat(connecting = true, serverName = currentServer?.name)
            launchStart(serverId)
        }
    }

    override fun postServiceClose() {
        VpnStateBus.log("service", "Core requested service close.")
        requestStop()
    }

    override fun getSystemProxyStatus(): SystemProxyStatus {
        return SystemProxyStatus().apply {
            available = false
            enabled = false
        }
    }

    override fun setSystemProxyEnabled(enabled: Boolean) {
        // System HTTP-proxy mode is not used by this TUN-based client.
    }

    // ---------------------------------------------------------- status client
    private fun makeStatusClient(): CommandClient {
        val handler = object : CommandClientHandler {
            override fun connected() = Unit
            override fun disconnected(message: String?) {
                if (!stopRequested) {
                    VpnStateBus.log("stats", "Status channel disconnected: $message")
                }
            }
            override fun clearLogs() = Unit
            override fun writeLogs(messageList: StringIterator?) {
                while (messageList != null && messageList.hasNext()) {
                    VpnStateBus.log("core", messageList.next() ?: "")
                }
            }
            override fun writeStatus(message: StatusMessage?) {
                if (message == null) return
                val upTotal = runCatching { message.uplinkTotal }.getOrDefault(0L)
                val downTotal = runCatching { message.downlinkTotal }.getOrDefault(0L)
                if (!baselineCaptured) {
                    baselineUp = upTotal
                    baselineDown = downTotal
                    lastFlushedUp = 0
                    lastFlushedDown = 0
                    baselineCaptured = true
                }
                val sessionUp = (upTotal - baselineUp).coerceAtLeast(0)
                val sessionDown = (downTotal - baselineDown).coerceAtLeast(0)
                val intervalUp = runCatching { message.uplink }.getOrDefault(0L)
                val intervalDown = runCatching { message.downlink }.getOrDefault(0L)
                VpnStateBus.update {
                    it.copy(
                        upSpeedBps = intervalUp.coerceAtLeast(0),
                        downSpeedBps = intervalDown.coerceAtLeast(0),
                        sessionUpBytes = sessionUp,
                        sessionDownBytes = sessionDown,
                        connections = runCatching { message.connectionsIn }
                            .getOrDefault(it.connections),
                    )
                }
                // Persist per-minute deltas so the 7-day chart survives restarts.
                val nowMinute = System.currentTimeMillis() / 60000L
                if (nowMinute != lastFlushMinute) {
                    lastFlushMinute = nowMinute
                    serviceScope.launch { flushStats(final = false) }
                }
                val now = System.currentTimeMillis()
                if (now - lastNotificationUpdateMs >= 4000) {
                    lastNotificationUpdateMs = now
                    updateNotification(
                        connecting = false,
                        serverName = currentServer?.name,
                        upBps = intervalUp.coerceAtLeast(0),
                        downBps = intervalDown.coerceAtLeast(0),
                    )
                }
            }
            override fun writeGroups(message: OutboundGroupIterator?) = Unit
            override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) = Unit
            override fun updateClashMode(newMode: String?) = Unit
            override fun writeConnections(message: Connections?) = Unit
        }
        val options = CommandClientOptions().apply {
            command = Libbox.CommandStatus
            statusInterval = STATUS_INTERVAL_NS
        }
        return Libbox.newCommandClient(handler, options)
    }

    // --------------------------------------------------------- network monitor
    private fun ensureNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        }.onFailure {
            VpnStateBus.log("network", "registerDefaultNetworkCallback failed: ${it.message}")
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java)
        runCatching { cm?.unregisterNetworkCallback(networkCallback) }
        networkCallbackRegistered = false
    }

    private fun notifyDefaultInterface() {
        val listener = defaultInterfaceListener ?: return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        var resolvedName = ""
        var resolvedIndex = -1
        var expensive = false
        var constrained = false
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val linkProps = cm.getLinkProperties(network) ?: continue
            val name = linkProps.interfaceName ?: continue
            val index = runCatching {
                java.net.NetworkInterface.getByName(name)?.index
            }.getOrNull() ?: continue
            resolvedName = name
            resolvedIndex = index
            expensive = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            constrained = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED)
            break
        }
        runCatching {
            listener.updateDefaultInterface(resolvedName, resolvedIndex, expensive, constrained)
        }.onFailure {
            VpnStateBus.log("network", "updateDefaultInterface failed: ${it.message}")
        }
    }

    // ------------------------------------------------------------ misc helpers
    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(screenOffReceiver, filter)
            }
            screenReceiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        runCatching { unregisterReceiver(screenOffReceiver) }
        screenReceiverRegistered = false
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MRCVPN::tunnel").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_name)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(
        connecting: Boolean,
        serverName: String?,
        upBps: Long = 0,
        downBps: Long = 0,
    ): android.app.Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MrcVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = getString(
            if (connecting) R.string.notif_title_connecting else R.string.notif_title_connected
        )
        val text = if (serverName.isNullOrBlank()) {
            getString(R.string.notif_text_plain)
        } else if (connecting) {
            serverName
        } else {
            getString(
                R.string.notif_text,
                serverName,
                FormatUtils.bytes(downBps),
                FormatUtils.bytes(upBps),
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vpn)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_disconnect), stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startForegroundCompat(connecting: Boolean, serverName: String?) {
        val notification = buildNotification(connecting, serverName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(
        connecting: Boolean,
        serverName: String?,
        upBps: Long = 0,
        downBps: Long = 0,
    ) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(connecting, serverName, upBps, downBps),
        )
    }

    private class StringIteratorImpl(private val values: List<String>) : StringIterator {
        private var index = 0
        override fun len(): Int = values.size
        override fun hasNext(): Boolean = index < values.size
        override fun next(): String? =
            if (index < values.size) values[index++] else null
    }

    private class NetworkInterfaceIteratorImpl(
        private val values: List<LibboxNetworkInterface>,
    ) : NetworkInterfaceIterator {
        private var index = 0
        override fun hasNext(): Boolean = index < values.size
        override fun next(): LibboxNetworkInterface? = values.getOrNull(index++)
    }
}

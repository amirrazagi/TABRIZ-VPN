package com.mrcvpn.app.ui

import android.app.Activity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mrcvpn.app.R
import com.mrcvpn.app.core.model.AppSettings
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.di.AppContainer
import com.mrcvpn.app.ui.about.AboutScreen
import com.mrcvpn.app.ui.components.rememberConnectWithPermission
import com.mrcvpn.app.ui.configs.ConfigsScreen
import com.mrcvpn.app.ui.configs.ConfigsViewModel
import com.mrcvpn.app.ui.home.HomeScreen
import com.mrcvpn.app.ui.home.HomeViewModel
import com.mrcvpn.app.ui.logs.LogsScreen
import com.mrcvpn.app.ui.servers.ServersScreen
import com.mrcvpn.app.ui.servers.ServersViewModel
import com.mrcvpn.app.ui.settings.AppPickerScreen
import com.mrcvpn.app.ui.settings.AppPickerViewModel
import com.mrcvpn.app.ui.settings.SettingsScreen
import com.mrcvpn.app.ui.settings.SettingsViewModel
import com.mrcvpn.app.ui.speed.SpeedScreen
import com.mrcvpn.app.ui.speed.SpeedViewModel
import com.mrcvpn.app.ui.stats.StatsScreen
import com.mrcvpn.app.ui.stats.StatsViewModel
import com.mrcvpn.app.ui.subscriptions.SubscriptionsScreen
import com.mrcvpn.app.ui.subscriptions.SubscriptionsViewModel
import com.mrcvpn.app.vpn.VpnController

object Routes {
    const val HOME = "home"
    const val SERVERS = "servers"
    const val SUBSCRIPTIONS = "subscriptions"
    const val CONFIGS = "configs"
    const val STATS = "stats"
    const val SPEED = "speed"
    const val SETTINGS = "settings"
    const val APPS = "apps"
    const val ABOUT = "about"
    const val LOGS = "logs"

    val topLevel = setOf(HOME, SERVERS, SUBSCRIPTIONS, STATS, SETTINGS)
}

@Composable
fun MrcApp(container: AppContainer) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val settings by container.settingsRepository.settings
        .collectAsStateWithLifecycle(initialValue = AppSettings())

    var pendingConfigConnect by remember { mutableStateOf<ServerConfig?>(null) }
    val configConnectWithPermission = rememberConnectWithPermission(
        onStart = {
            val config = pendingConfigConnect ?: return@rememberConnectWithPermission
            VpnController.start(context, config.id)
            pendingConfigConnect = null
        },
    )

    fun navigateTopLevel(route: String) {
        if (currentRoute == route) return
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun navigate(route: String) {
        if (currentRoute != route) {
            navController.navigate(route) { launchSingleTop = true }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (currentRoute in Routes.topLevel) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    val itemColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = com.mrcvpn.app.ui.theme.Gold,
                        selectedTextColor = com.mrcvpn.app.ui.theme.Gold,
                        indicatorColor = com.mrcvpn.app.ui.theme.Gold.copy(alpha = 0.16f),
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.HOME,
                        onClick = { navigateTopLevel(Routes.HOME) },
                        icon = { Icon(Icons.Filled.Home, null) },
                        label = { Text(stringResource(R.string.nav_home)) },
                        colors = itemColors,
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SERVERS,
                        onClick = { navigateTopLevel(Routes.SERVERS) },
                        icon = { Icon(Icons.Filled.Dns, null) },
                        label = { Text(stringResource(R.string.nav_servers)) },
                        colors = itemColors,
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SUBSCRIPTIONS,
                        onClick = { navigateTopLevel(Routes.SUBSCRIPTIONS) },
                        icon = { Icon(Icons.Filled.Subscriptions, null) },
                        label = { Text(stringResource(R.string.nav_subscriptions)) },
                        colors = itemColors,
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.STATS,
                        onClick = { navigateTopLevel(Routes.STATS) },
                        icon = { Icon(Icons.Filled.BarChart, null) },
                        label = { Text(stringResource(R.string.nav_stats)) },
                        colors = itemColors,
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SETTINGS,
                        onClick = { navigateTopLevel(Routes.SETTINGS) },
                        icon = { Icon(Icons.Filled.Settings, null) },
                        label = { Text(stringResource(R.string.nav_settings)) },
                        colors = itemColors,
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.HOME) {
                val vm: HomeViewModel = viewModel(
                    factory = HomeViewModel.factory(
                        container.serverRepository,
                        container.settingsRepository,
                    )
                )
                HomeScreen(
                    viewModel = vm,
                    onOpenServers = { navigateTopLevel(Routes.SERVERS) },
                    onOpenSpeed = { navigate(Routes.SPEED) },
                    onOpenLogs = { navigate(Routes.LOGS) },
                )
            }
            composable(Routes.SERVERS) {
                val vm: ServersViewModel = viewModel(
                    factory = ServersViewModel.factory(
                        container.serverRepository,
                        container.settingsRepository,
                    )
                )
                ServersScreen(
                    viewModel = vm,
                    onOpenSubscriptions = { navigateTopLevel(Routes.SUBSCRIPTIONS) },
                )
            }
            composable(Routes.SUBSCRIPTIONS) {
                val vm: SubscriptionsViewModel = viewModel(
                    factory = SubscriptionsViewModel.factory(container.subscriptionRepository)
                )
                SubscriptionsScreen(
                    viewModel = vm,
                    onOpenConfigs = { navigate(Routes.CONFIGS) },
                )
            }
            composable(Routes.CONFIGS) {
                val vm: ConfigsViewModel = viewModel(
                    factory = ConfigsViewModel.factory(
                        container.serverRepository,
                        container.subscriptionRepository,
                        container.settingsRepository,
                    )
                )
                ConfigsScreen(
                    viewModel = vm,
                    onConnectRequested = { config ->
                        pendingConfigConnect = config
                        if (VpnController.isConnected()) {
                            // Switch in place; fall back to select-only otherwise.
                            if (!VpnController.switchServer(context, config.id)) {
                                vm.select(config)
                            }
                        } else {
                            configConnectWithPermission()
                        }
                    },
                )
            }
            composable(Routes.STATS) {
                val vm: StatsViewModel = viewModel(
                    factory = StatsViewModel.factory(container.statsRepository)
                )
                StatsScreen(
                    viewModel = vm,
                    onOpenLogs = { navigate(Routes.LOGS) },
                )
            }
            composable(Routes.SPEED) {
                val vm: SpeedViewModel = viewModel(factory = SpeedViewModel.factory())
                SpeedScreen(viewModel = vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS) {
                val vm: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.factory(
                        container.settingsRepository,
                        container.backupManager,
                    )
                )
                SettingsScreen(
                    viewModel = vm,
                    onOpenApps = { navigate(Routes.APPS) },
                    onOpenAbout = { navigate(Routes.ABOUT) },
                    onLanguageChanged = {
                        (context as? Activity)?.recreate()
                    },
                )
            }
            composable(Routes.APPS) {
                val vm: AppPickerViewModel = viewModel(
                    factory = AppPickerViewModel.factory(context, container.settingsRepository)
                )
                AppPickerScreen(viewModel = vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.ABOUT) {
                AboutScreen(
                    coreVersion = remember { container.libboxVersion() },
                    onBack = { navController.popBackStack() },
                    onOpenLogs = { navigate(Routes.LOGS) },
                )
            }
            composable(Routes.LOGS) {
                LogsScreen(
                    coreVersion = remember { container.libboxVersion() },
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}

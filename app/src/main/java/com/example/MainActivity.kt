package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.profile.FirewallProfileScope
import com.example.security.KgAgentQuotaManager
import com.example.ui.MainViewModel
import com.example.ui.PrivacyViewModel
import com.example.ui.components.InstallActivationScreen
import com.example.ui.components.ManageFirewallPasswordDialog
import com.example.ui.components.UnlockFirewallDialog
import com.example.ui.screens.InvizibleStyleFirewallScreen
import com.example.ui.screens.PrivacySuiteScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.screens.TrafficMonitorScreen
import com.example.ui.theme.NetSwitchTheme
import com.example.vpn.EnforcementPrefs
import com.example.vpn.VpnStatusManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val ROUTE_APPS = "apps"
const val ROUTE_PRIVACY = "privacy"
const val ROUTE_PROFILES = "profiles"
const val ROUTE_MONITOR = "monitor"

data class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val TOP_DESTINATIONS = listOf(
    TopLevelDestination(
        route = ROUTE_APPS,
        labelRes = R.string.nav_apps,
        selectedIcon = Icons.Filled.Apps,
        unselectedIcon = Icons.Outlined.Apps,
        testTag = "nav_tab_apps",
    ),
    TopLevelDestination(
        route = ROUTE_PRIVACY,
        labelRes = R.string.nav_privacy,
        selectedIcon = Icons.Filled.VpnLock,
        unselectedIcon = Icons.Outlined.VpnLock,
        testTag = "nav_tab_privacy",
    ),
    TopLevelDestination(
        route = ROUTE_PROFILES,
        labelRes = R.string.nav_profiles,
        selectedIcon = Icons.Filled.AutoFixHigh,
        unselectedIcon = Icons.Outlined.AutoFixHigh,
        testTag = "nav_tab_profiles",
    ),
    TopLevelDestination(
        route = ROUTE_MONITOR,
        labelRes = R.string.nav_monitor,
        selectedIcon = Icons.Filled.MonitorHeart,
        unselectedIcon = Icons.Outlined.MonitorHeart,
        testTag = "nav_tab_monitor",
    ),
)

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val privacyViewModel: PrivacyViewModel by viewModels()
    private var autoRequestVpnState by mutableStateOf(false)
    private var pauseRequestTokenState by mutableStateOf(0)
    private var displayManager: DisplayManager? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = enableTargetRefreshRate()
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) = enableTargetRefreshRate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShowWhenLocked()
        enableTargetRefreshRate()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        runCatching { displayManager?.registerDisplayListener(displayListener, null) }
        handleIntentExtras(intent)
        window.decorView.post { enableTargetRefreshRate() }

        setContent {
            NetSwitchTheme {
                NetSwitchRootScreen(
                    viewModel = viewModel,
                    privacyViewModel = privacyViewModel,
                    autoRequestVpn = autoRequestVpnState,
                    pauseRequestToken = pauseRequestTokenState,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        enableTargetRefreshRate()
        window.decorView.post { enableTargetRefreshRate() }
        EnforcementPrefs.ensureVpnRunningIfDesired(this)
        viewModel.refreshBatteryOptimizationState()
    }

    override fun onDestroy() {
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentExtras(intent)
    }

    private fun handleIntentExtras(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTO_REQUEST_VPN, false) == true) {
            autoRequestVpnState = true
        }
        if (intent?.getBooleanExtra(EXTRA_REQUEST_PAUSE_VPN, false) == true) {
            pauseRequestTokenState += 1
        }
    }

    private fun enableShowWhenLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
    }

    @Suppress("DEPRECATION")
    private fun enableTargetRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                windowManager.defaultDisplay
            } ?: return

            val currentMode = activeDisplay.mode
            val supported = activeDisplay.supportedModes
            val sameResModes = supported.filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }
            val candidates = if (sameResModes.isNotEmpty()) sameResModes else supported.toList()
            val targetHz = selectPreferredRefreshRate(
                availableRates = candidates.map { it.refreshRate },
                targetHz = TARGET_REFRESH_RATE_HZ,
            )
            val bestMode = candidates.minByOrNull { kotlin.math.abs(it.refreshRate - targetHz) } ?: currentMode

            val params = window.attributes
            if (params.preferredDisplayModeId != bestMode.modeId ||
                params.preferredRefreshRate != bestMode.refreshRate
            ) {
                params.preferredDisplayModeId = bestMode.modeId
                params.preferredRefreshRate = bestMode.refreshRate
                window.attributes = params
            }
            VpnStatusManager.updateDisplayRefreshRate(bestMode.refreshRate)
        }
    }

    companion object {
        const val EXTRA_AUTO_REQUEST_VPN = "extra_auto_request_vpn"
        const val EXTRA_REQUEST_PAUSE_VPN = "extra_request_pause_vpn"
        const val TARGET_REFRESH_RATE_HZ = 90f

        /**
         * Selects the display refresh rate closest to [targetHz] (90 Hz), preferring an exact
         * ~90 Hz mode, then the lowest higher mode (e.g. 120 Hz if 90 Hz is absent), and finally
         * the highest available mode below [targetHz] (e.g. 60 Hz on a 60 Hz panel).
         */
        fun selectPreferredRefreshRate(
            availableRates: List<Float>,
            targetHz: Float = TARGET_REFRESH_RATE_HZ,
        ): Float {
            if (availableRates.isEmpty()) return 60f
            val nearTarget = availableRates.filter { kotlin.math.abs(it - targetHz) <= 2f }
            if (nearTarget.isNotEmpty()) {
                return nearTarget.minBy { kotlin.math.abs(it - targetHz) }
            }
            val higher = availableRates.filter { it > targetHz }
            if (higher.isNotEmpty()) {
                return higher.min()
            }
            return availableRates.max()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetSwitchRootScreen(
    viewModel: MainViewModel,
    privacyViewModel: PrivacyViewModel,
    autoRequestVpn: Boolean,
    pauseRequestToken: Int,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val privacyUiState by privacyViewModel.uiState.collectAsStateWithLifecycle()
    val securityState by viewModel.securityState.collectAsStateWithLifecycle()
    val trafficEvents by viewModel.trafficEvents.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.startLiveStatsPolling()
                Lifecycle.Event.ON_STOP -> {
                    viewModel.stopLiveStatsPolling()
                    viewModel.lockFirewallNow()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            viewModel.stopLiveStatsPolling()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (!securityState.isInstallUnlocked) {
        InstallActivationScreen(
            errorMessage = securityState.activationError,
            onSubmitCode = viewModel::submitActivationCode,
            onClearError = viewModel::clearActivationError,
        )
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_APPS

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startVpnRouter()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        val prepareIntent = viewModel.prepareVpnIntent()
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            viewModel.startVpnRouter()
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportRulesToUri(uri)
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importRulesFromUri(uri)
        }
    }

    val requestStartOrToggleVpn: () -> Unit = {
        if (uiState.vpnState.isRunning) {
            viewModel.stopVpnRouter()
        } else {
            val needsNotificationPermission =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED

            if (needsNotificationPermission) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val prepareIntent = viewModel.prepareVpnIntent()
                if (prepareIntent != null) {
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    viewModel.startVpnRouter()
                }
            }
        }
    }

    LaunchedEffect(autoRequestVpn) {
        if (autoRequestVpn && !uiState.vpnState.isRunning) {
            requestStartOrToggleVpn()
        }
    }

    LaunchedEffect(pauseRequestToken) {
        if (pauseRequestToken > 0 && uiState.vpnState.isRunning) {
            viewModel.stopVpnRouter()
        }
    }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                if (currentRoute != ROUTE_APPS && currentRoute != ROUTE_PRIVACY) {
                    CenterAlignedTopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        },
                        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            titleContentColor = MaterialTheme.colorScheme.onBackground,
                        ),
                        windowInsets = WindowInsets.statusBars,
                    )
                }
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars,
                    ) {
                        TOP_DESTINATIONS.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        Spacer(modifier = Modifier.weight(1f))
                        TOP_DESTINATIONS.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                },
                                modifier = Modifier
                                    .padding(vertical = 4.dp)
                                    .testTag(dest.testTag),
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_APPS,
                    ) {
                        composable(ROUTE_APPS) {
                            InvizibleStyleFirewallScreen(
                                uiState = uiState,
                                securityState = securityState,
                                appsRepository = viewModel.appsRepository,
                                onToggleShield = requestStartOrToggleVpn,
                                onToggleWhitelistMode = viewModel::onToggleWhitelistMode,
                                onToggleShowSystemApps = viewModel::onToggleShowSystemApps,
                                onFirewallLockClick = {
                                    when {
                                        !securityState.hasFirewallPassword -> viewModel.openManagePasswordDialog()
                                        securityState.isFirewallLocked -> viewModel.openUnlockDialog()
                                        else -> viewModel.lockFirewallNow()
                                    }
                                },
                                onSearchQueryChanged = viewModel::onSearchQueryChanged,
                                onToggleLan = viewModel::toggleLan,
                                onToggleWifi = viewModel::toggleWifi,
                                onToggleData = viewModel::toggleData,
                                onToggleBypassVpn = viewModel::toggleBypassVpn,
                                onSetAppMode = { item, mode ->
                                    viewModel.setAppNetworkMode(item.info, mode)
                                },
                                onRefresh = { viewModel.refreshInstalledApps(isPullRefresh = true) },
                                onLaunchApp = viewModel::launchTargetApp,
                                onDismissBanner = viewModel::clearBannerMessage,
                                onSelectProfileScope = viewModel::selectProfileScope,
                                onOpenSecureFolder = viewModel::openSecureFolderApp,
                            )
                        }
                        composable(ROUTE_PRIVACY) {
                            PrivacySuiteScreen(
                                uiState = privacyUiState,
                                securityState = securityState,
                                isVpnRunning = uiState.vpnState.isRunning,
                                onSelectTab = privacyViewModel::selectTab,
                                onToggleVpn = requestStartOrToggleVpn,
                                onFirewallLockClick = {
                                    when {
                                        !securityState.hasFirewallPassword -> viewModel.openManagePasswordDialog()
                                        securityState.isFirewallLocked -> viewModel.openUnlockDialog()
                                        else -> viewModel.lockFirewallNow()
                                    }
                                },
                                onOpenFirewallTab = { navigateTo(ROUTE_APPS) },
                                onSetTorEnabled = { enabled ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.setTorEnabled(enabled)
                                    }
                                },
                                onSetTorUseBuiltIn = { useBuiltIn ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.setTorUseBuiltIn(useBuiltIn)
                                    }
                                },
                                onRequestNewTorIdentity = privacyViewModel::requestNewTorIdentity,
                                onSetDnsEnabled = { enabled ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.setDnsEnabled(enabled)
                                    }
                                },
                                onSetI2pEnabled = { enabled ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.setI2pEnabled(enabled)
                                    }
                                },
                                onSetDnsStrictMode = { enabled ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.setDnsStrictMode(enabled)
                                    }
                                },
                                onSetProxyStrictMode = { enabled ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.setProxyStrictMode(enabled)
                                    }
                                },
                                onSetBlockLeakBypasses = { enabled ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.setBlockLeakBypasses(enabled)
                                    }
                                },
                                onClearDnsLog = {
                                    viewModel.runProtectedAction {
                                        privacyViewModel.clearDnsLog()
                                    }
                                },
                                onAddBlockedDomain = { domain ->
                                    if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                        viewModel.openUnlockDialog()
                                        "Unlock firewall to modify blocked domains."
                                    } else {
                                        privacyViewModel.addBlockedDomain(domain)
                                    }
                                },
                                onRemoveBlockedDomain = { domain ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.removeBlockedDomain(domain)
                                    }
                                },
                                onAddPresetDomains = { label, domains ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.addPresetBlockedDomains(label, domains)
                                    }
                                },
                                onSelectDnsProvider = { provider ->
                                    viewModel.runProtectedAction {
                                        privacyViewModel.selectDnsProvider(provider)
                                    }
                                },
                                onSaveCustomDohUrl = { url ->
                                    if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                        viewModel.openUnlockDialog()
                                        "Unlock firewall to change DNS resolver."
                                    } else {
                                        privacyViewModel.saveCustomDohUrl(url)
                                    }
                                },
                                onTestDohResolver = privacyViewModel::testDohResolver,
                                onSaveTorEndpoint = { host, port ->
                                    if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                        viewModel.openUnlockDialog()
                                        false
                                    } else {
                                        privacyViewModel.saveTorEndpoint(host, port)
                                    }
                                },
                                onProbeTorProxy = privacyViewModel::probeTorProxy,
                                onOpenOrGetTorApp = privacyViewModel::openOrGetTorApp,
                                onSaveI2pEndpoint = { host, port ->
                                    if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                        viewModel.openUnlockDialog()
                                        false
                                    } else {
                                        privacyViewModel.saveI2pEndpoint(host, port)
                                    }
                                },
                                onProbeI2pProxy = privacyViewModel::probeI2pProxy,
                                onOpenOrGetI2pApp = privacyViewModel::openOrGetI2pApp,
                                onDismissMessage = privacyViewModel::clearMessage,
                            )
                        }
                        composable(ROUTE_PROFILES) {
                            ProfilesScreen(
                                uiState = uiState,
                                securityState = securityState,
                                appsRepository = viewModel.appsRepository,
                                onApplyPreset = { preset ->
                                    viewModel.runProtectedAction {
                                        viewModel.applyPreset(preset)
                                        navigateTo(ROUTE_APPS)
                                    }
                                },
                                onToggleKgAgentHardBlock = viewModel::toggleKgAgentHardBlock,
                                onAddCustomHardBlock = viewModel::addCustomHardBlockedPackages,
                                onRemoveCustomHardBlock = viewModel::removeCustomHardBlockedPackage,
                                onSetKgAgentDailyLimit = viewModel::setKgAgentDailyLimit,
                                onResetKgAgentDailyQuota = viewModel::resetKgAgentDailyQuota,
                                onKillKgAgentBackgroundNow = viewModel::killKgAgentBackgroundNow,
                                onOpenKgAgentAppInfo = {
                                    val pkg = viewModel.resolveKgAgentAppInfoPackage()
                                    if (pkg != null) {
                                        runCatching {
                                            context.startActivity(KgAgentQuotaManager.buildAppInfoIntent(pkg))
                                        }
                                    }
                                },
                                onOpenSecureFolder = viewModel::openSecureFolderApp,
                                onViewSecureFolderTab = {
                                    viewModel.selectProfileScope(FirewallProfileScope.SECURE_FOLDER)
                                    navigateTo(ROUTE_APPS)
                                },
                                onToggleAutoRestartOnBoot = viewModel::toggleAutoRestartOnBoot,
                                onToggleBlockSystemOnMobile = viewModel::toggleBlockUnlistedSystemOnMobile,
                                onTogglePanicFreeze = viewModel::togglePanicFreeze,
                                onAddPanicFreezeExcluded = viewModel::addPanicFreezeExcludedPackages,
                                onRemovePanicFreezeExcluded = viewModel::removePanicFreezeExcludedPackage,
                                onToggleScreenOffLockdown = viewModel::toggleScreenOffLockdown,
                                onToggleAutoBlockNewApps = viewModel::toggleAutoBlockNewApps,
                                onAddBlockedIp = viewModel::addBlockedIpEntry,
                                onRemoveBlockedIp = viewModel::removeBlockedIpEntry,
                                onOpenBatterySettings = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                    }
                                },
                                onOpenAlwaysOnVpnSettings = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                                    }
                                },
                                onExportBackup = {
                                    viewModel.runProtectedAction {
                                        val dateStamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                                        exportBackupLauncher.launch("netswitch-rules-backup-$dateStamp.json")
                                    }
                                },
                                onRestoreBackup = {
                                    viewModel.runProtectedAction {
                                        importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                                    }
                                },
                                onOpenManagePassword = viewModel::openManagePasswordDialog,
                                onToggleLock = {
                                    if (securityState.isFirewallLocked) {
                                        viewModel.openUnlockDialog()
                                    } else {
                                        viewModel.lockFirewallNow()
                                    }
                                },
                                onDismissBanner = viewModel::clearBannerMessage,
                            )
                        }
                        composable(ROUTE_MONITOR) {
                            TrafficMonitorScreen(
                                vpnState = uiState.vpnState,
                                events = trafficEvents,
                                onClearLogs = viewModel::clearTrafficLogs,
                                onTogglePanicFreeze = viewModel::togglePanicFreeze,
                                allApps = uiState.allApps.ifEmpty { uiState.apps },
                                panicFreezeExcludedPackages = uiState.panicFreezeExcludedPackages,
                                customHardBlockedPackages = uiState.customHardBlockedPackages,
                                kgAgentHardBlockEnabled = uiState.kgAgentHardBlockEnabled,
                                appsRepository = viewModel.appsRepository,
                                onAddPanicFreezeExcluded = viewModel::addPanicFreezeExcludedPackages,
                                onRemovePanicFreezeExcluded = viewModel::removePanicFreezeExcludedPackage,
                            )
                        }
                    }
                }
            }
        }
    }

    if (securityState.showUnlockDialog) {
        UnlockFirewallDialog(
            errorMessage = securityState.unlockError,
            onSubmit = viewModel::submitUnlockPassword,
            onDismiss = viewModel::dismissUnlockDialog,
            onClearError = viewModel::clearUnlockError,
        )
    }

    if (securityState.showManagePasswordDialog) {
        ManageFirewallPasswordDialog(
            hasExistingPassword = securityState.hasFirewallPassword,
            errorMessage = securityState.passwordDialogError,
            onSetPassword = viewModel::setFirewallPassword,
            onChangePassword = viewModel::changeFirewallPassword,
            onRemovePassword = viewModel::removeFirewallPassword,
            onDismiss = viewModel::dismissManagePasswordDialog,
            onClearError = viewModel::clearPasswordDialogError,
        )
    }
}

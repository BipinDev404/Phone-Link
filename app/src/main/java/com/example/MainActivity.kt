package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.TransferDirection
import com.example.data.TransferRecord
import com.example.data.TransferStatus
import com.example.service.PhoneLinkService
import com.example.system.UpdateUiState
import com.example.ui.PhoneLinkViewModel
import com.example.ui.activity.ActivityScreen
import com.example.ui.components.BatchTransferBottomSheet
import com.example.ui.components.ListRow
import com.example.ui.components.LocalToastController
import com.example.ui.components.PhoneLinkBottomSheet
import com.example.ui.components.PhoneLinkDialog
import com.example.ui.components.PhoneLinkProgressBar
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SecondaryButton
import com.example.ui.components.ToastController
import com.example.ui.components.ToastHost
import com.example.ui.components.ToastTone
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.ui.res.stringResource
import com.example.ui.home.HomeScreen
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.scan.ScanPairScreen
import com.example.ui.send.SendScreen
import com.example.ui.settings.AppNotificationsScreen
import com.example.ui.settings.BatteryGuideScreen
import com.example.ui.settings.ConnectionLogScreen
import com.example.ui.settings.MirrorHelpScreen
import com.example.ui.settings.PermissionsScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.PhoneLinkTheme
import com.example.ui.theme.rememberReduceMotion
import com.example.ui.theme.tabular
import kotlinx.serialization.Serializable

@Serializable
sealed interface PhoneLinkRoute {
    @Serializable data object Onboarding : PhoneLinkRoute
    @Serializable data object ScanPair : PhoneLinkRoute
    @Serializable data object Home : PhoneLinkRoute
    @Serializable data object Activity : PhoneLinkRoute
    @Serializable data object Send : PhoneLinkRoute
    @Serializable data object Settings : PhoneLinkRoute
    @Serializable data object Permissions : PhoneLinkRoute
    @Serializable data object AppNotifications : PhoneLinkRoute
    @Serializable data object BatteryGuide : PhoneLinkRoute
    @Serializable data object MirrorGuide : PhoneLinkRoute
    @Serializable data object ConnectionLog : PhoneLinkRoute
}

private data class TopTabItem(
    val route: PhoneLinkRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topTabs = listOf(
    TopTabItem(PhoneLinkRoute.Home, "Home", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    TopTabItem(PhoneLinkRoute.Activity, "Activity", Icons.Filled.Timeline, Icons.Outlined.Timeline, "nav_activity"),
    TopTabItem(
        PhoneLinkRoute.Send,
        "Send",
        Icons.AutoMirrored.Filled.Send,
        Icons.AutoMirrored.Outlined.Send,
        "nav_send"
    ),
    TopTabItem(PhoneLinkRoute.Settings, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        PhoneLinkService.start(this)

        setContent {
            val viewModel: PhoneLinkViewModel = viewModel()
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val autoClipboard by androidx.compose.runtime.rememberUpdatedState(settings.autoClipboardInApp)
            val app = applicationContext as PhoneLinkApplication
            val lifecycleOwner = LocalLifecycleOwner.current

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            app.container.clipboardHandler.startForegroundObserving()
                            if (autoClipboard) {
                                app.container.clipboardHandler.readAndSendIfChanged(force = false)
                            }
                            viewModel.onAppResumed()
                        }
                        Lifecycle.Event.ON_PAUSE -> {
                            app.container.clipboardHandler.stopForegroundObserving()
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            PhoneLinkTheme(themePreference = settings.themePreference) {
                PhoneLinkAppRoot(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun PhoneLinkAppRoot(viewModel: PhoneLinkViewModel) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val toastController = remember { ToastController() }
    val reduceMotion = rememberReduceMotion()
    val slideOffsetPx = with(LocalDensity.current) { 8.dp.roundToPx() }

    val pairingConfig by viewModel.pairingConfig.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val onboardingCompleted by viewModel.onboardingCompleted.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val battery by viewModel.batteryState.collectAsStateWithLifecycle()
    val macBattery by viewModel.macBatteryState.collectAsStateWithLifecycle()
    val activities by viewModel.activities.collectAsStateWithLifecycle()
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val batchTransferState by viewModel.batchTransferState.collectAsStateWithLifecycle()
    val clipboardPreview by viewModel.clipboardPreview.collectAsStateWithLifecycle()
    val clipboardHistory by viewModel.clipboardHistory.collectAsStateWithLifecycle()
    val isRinging by viewModel.isFindPhoneRinging.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val isLoadingApps by viewModel.isLoadingApps.collectAsStateWithLifecycle()
    val connectionLogs by viewModel.connectionLogs.collectAsStateWithLifecycle()
    val diagnosticResults by viewModel.diagnosticResults.collectAsStateWithLifecycle()
    val isTestingConnection by viewModel.isTestingConnection.collectAsStateWithLifecycle()
    val lastSentType by viewModel.lastSentType.collectAsStateWithLifecycle()
    val lastReceivedType by viewModel.lastReceivedType.collectAsStateWithLifecycle()
    val updateUiState by viewModel.updateUiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.checkForAppUpdateOnStart()
    }

    val keepScreenOn = batchTransferState.isActive && !batchTransferState.isPaused
    DisposableEffect(keepScreenOn, context) {
        val activity = context as? ComponentActivity
        if (keepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    var inspectedTransferId by remember { mutableStateOf<String?>(null) }
    val inspectedTransfer = remember(transfers, inspectedTransferId) {
        inspectedTransferId?.let { id -> transfers.firstOrNull { it.transferId == id } }
    }

    val loadedOnboarding = onboardingCompleted ?: return

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val isTopTab = topTabs.any { tab -> currentDestination?.hasRoute(tab.route::class) == true }

    val startDestination: PhoneLinkRoute = if (loadedOnboarding) {
        PhoneLinkRoute.Home
    } else {
        PhoneLinkRoute.Onboarding
    }

    val navigateToTab: (PhoneLinkRoute) -> Unit = { target ->
        navController.navigate(target) {
            popUpTo(PhoneLinkRoute.Home) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    CompositionLocalProvider(LocalToastController provides toastController) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 680.dp
            val extended = LocalExtendedColors.current

            Box(modifier = Modifier.fillMaxSize()) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (isTopTab && !useRail) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .windowInsetsPadding(WindowInsets.navigationBars)
                            ) {
                                HorizontalDivider(thickness = 1.dp, color = extended.divider)
                                NavigationBar(
                                    modifier = Modifier.height(64.dp),
                                    containerColor = MaterialTheme.colorScheme.background,
                                    tonalElevation = 0.dp,
                                    windowInsets = WindowInsets(0, 0, 0, 0)
                                ) {
                                    topTabs.forEach { tab ->
                                        val selected = currentDestination?.hasRoute(tab.route::class) == true
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { navigateToTab(tab.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = tab.label,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = tab.label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 1
                                                )
                                            },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                                unselectedIconColor = extended.secondaryText,
                                                unselectedTextColor = extended.secondaryText,
                                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                            ),
                                            modifier = Modifier.testTag(tab.testTag)
                                        )
                                    }
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (isTopTab && useRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.background,
                                modifier = Modifier.fillMaxHeight()
                            ) {
                                topTabs.forEach { tab ->
                                    val selected = currentDestination?.hasRoute(tab.route::class) == true
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { navigateToTab(tab.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = tab.label,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            unselectedIconColor = extended.secondaryText,
                                            unselectedTextColor = extended.secondaryText,
                                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        ),
                                        modifier = Modifier.testTag(tab.testTag)
                                    )
                                }
                            }
                            HorizontalDivider(color = Color.Transparent)
                        }

                        NavHost(
                            navController = navController,
                            startDestination = startDestination,
                            modifier = Modifier.weight(1f),
                            enterTransition = {
                                if (reduceMotion) {
                                    fadeIn(animationSpec = tween(160))
                                } else {
                                    fadeIn(animationSpec = tween(220)) + slideIntoContainer(
                                        towards = AnimatedContentTransitionScope.SlideDirection.Start,
                                        animationSpec = tween(220),
                                        initialOffset = { slideOffsetPx }
                                    )
                                }
                            },
                            exitTransition = {
                                fadeOut(animationSpec = tween(160))
                            },
                            popEnterTransition = {
                                fadeIn(animationSpec = tween(200))
                            },
                            popExitTransition = {
                                if (reduceMotion) {
                                    fadeOut(animationSpec = tween(160))
                                } else {
                                    fadeOut(animationSpec = tween(180)) + slideOutOfContainer(
                                        towards = AnimatedContentTransitionScope.SlideDirection.End,
                                        animationSpec = tween(200),
                                        targetOffset = { slideOffsetPx }
                                    )
                                }
                            }
                        ) {
                            composable<PhoneLinkRoute.Onboarding> {
                                OnboardingScreen(
                                    onFinished = {
                                        viewModel.completeOnboarding()
                                        navController.navigate(PhoneLinkRoute.ScanPair) {
                                            popUpTo(PhoneLinkRoute.Onboarding) { inclusive = true }
                                        }
                                    }
                                )
                            }

                            composable<PhoneLinkRoute.ScanPair> {
                                ScanPairScreen(
                                    initialIp = pairingConfig.primaryIp,
                                    initialToken = pairingConfig.pairToken,
                                    canNavigateBack = navController.previousBackStackEntry != null,
                                    onBack = { navController.popBackStack() },
                                    onPairQr = { raw -> viewModel.pairWithQr(raw) },
                                    onPairManual = { ip, token ->
                                        viewModel.saveManualPairing(ip, token)
                                    },
                                    onPairedSuccess = {
                                        toastController.show("Mac paired", ToastTone.SUCCESS)
                                        navController.navigate(PhoneLinkRoute.Home) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                inclusive = true
                                            }
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }

                            composable<PhoneLinkRoute.Home> {
                                HomeScreen(
                                    pairingConfig = pairingConfig,
                                    connectionState = connectionState,
                                    battery = battery,
                                    macBattery = macBattery,
                                    recentTransfers = transfers,
                                    batchTransferState = batchTransferState,
                                    isFindPhoneRinging = isRinging,
                                    demoMode = settings.demoMode,
                                    lastSentType = lastSentType,
                                    lastReceivedType = lastReceivedType,
                                    onConnect = { viewModel.connect() },
                                    onDisconnect = { viewModel.disconnect() },
                                    onOpenScan = { navController.navigate(PhoneLinkRoute.ScanPair) },
                                    onSendClipboard = {
                                        val ok = viewModel.sendCurrentClipboard()
                                        if (ok) {
                                            toastController.show("Clipboard sent to Mac", ToastTone.SUCCESS)
                                        } else {
                                            toastController.show("Clipboard empty or Mac offline", ToastTone.ERROR)
                                        }
                                    },
                                    onToggleFindPhone = { viewModel.toggleFindPhoneTest() },
                                    onOpenMirrorGuide = { navController.navigate(PhoneLinkRoute.MirrorGuide) },
                                    onOpenPermissions = { navController.navigate(PhoneLinkRoute.Permissions) },
                                    onOpenSendTab = { navigateToTab(PhoneLinkRoute.Send) },
                                    onOpenBatchSheet = { viewModel.showBatchSheet() },
                                    onRetryTransfer = { viewModel.retryTransfer(it) },
                                    onInspectTransfer = { inspectedTransferId = it.transferId }
                                )
                            }

                            composable<PhoneLinkRoute.Activity> {
                                ActivityScreen(
                                    activities = activities,
                                    transfers = transfers,
                                    clipboardHistory = clipboardHistory,
                                    connectionState = connectionState,
                                    onReconnect = { viewModel.connect() },
                                    onDismissActivity = { viewModel.dismissActivity(it) },
                                    onDismissTransfer = { viewModel.dismissTransfer(it) },
                                    onDismissClipboard = { viewModel.dismissClipboardItem(it) },
                                    onCopyClipboard = {
                                        viewModel.copyClipboardHistoryItem(it)
                                        toastController.show("Copied to clipboard", ToastTone.SUCCESS)
                                    },
                                    onRetryTransfer = { viewModel.retryTransfer(it) },
                                    onInspectTransfer = { inspectedTransferId = it.transferId },
                                    onClear = {
                                        viewModel.clearActivities()
                                        toastController.show("Activity cleared", ToastTone.INFO)
                                    },
                                    onGoHome = { navigateToTab(PhoneLinkRoute.Home) }
                                )
                            }

                            composable<PhoneLinkRoute.Send> {
                                SendScreen(
                                    connectionState = connectionState,
                                    clipboardPreview = clipboardPreview,
                                    clipboardHistory = clipboardHistory,
                                    transfers = transfers,
                                    batchTransferState = batchTransferState,
                                    onReconnect = { viewModel.connect() },
                                    onRefreshClipboard = { viewModel.refreshClipboardPreview() },
                                    onSendClipboard = {
                                        val ok = viewModel.sendCurrentClipboard()
                                        if (ok) {
                                            toastController.show("Clipboard sent to Mac", ToastTone.SUCCESS)
                                        } else {
                                            toastController.show("Clipboard empty or Mac offline", ToastTone.ERROR)
                                        }
                                        ok
                                    },
                                    onSendText = { text ->
                                        val ok = viewModel.sendCustomText(text)
                                        if (ok) {
                                            toastController.show("Text sent to Mac", ToastTone.SUCCESS)
                                        } else {
                                            toastController.show("Mac is offline", ToastTone.ERROR)
                                        }
                                        ok
                                    },
                                    onCopyHistoryItem = {
                                        viewModel.copyClipboardHistoryItem(it)
                                        toastController.show("Copied to clipboard", ToastTone.SUCCESS)
                                    },
                                    onSendFiles = { uris ->
                                        val countLabel = if (uris.size == 1) "1 item selected" else "${uris.size} items selected"
                                        toastController.show(countLabel, ToastTone.INFO)
                                        viewModel.sendFiles(uris) { result ->
                                            if (result.queuedCount == 0 && result.skipped.isNotEmpty()) {
                                                toastController.show(
                                                    "Skipped ${result.skipped.size} empty or unreadable item(s)",
                                                    ToastTone.ERROR
                                                )
                                            } else if (result.skipped.isNotEmpty()) {
                                                toastController.show(
                                                    "Queued ${result.queuedCount} of ${uris.size} (${result.skipped.size} skipped)",
                                                    ToastTone.INFO
                                                )
                                            }
                                        }
                                    },
                                    onOpenBatchSheet = { viewModel.showBatchSheet() },
                                    onRetryTransfer = { viewModel.retryTransfer(it) },
                                    onInspectTransfer = { inspectedTransferId = it.transferId }
                                )
                            }

                            composable<PhoneLinkRoute.Settings> {
                                SettingsScreen(
                                    pairingConfig = pairingConfig,
                                    connectionState = connectionState,
                                    settings = settings,
                                    onOpenScan = { navController.navigate(PhoneLinkRoute.ScanPair) },
                                    onUnpair = {
                                        viewModel.unpair()
                                        toastController.show("Unpaired from Mac", ToastTone.INFO)
                                    },
                                    onAutoReconnectChange = { viewModel.setAutoReconnect(it) },
                                    onAutoClipboardChange = { viewModel.setAutoClipboardInApp(it) },
                                    onNotificationsEnabledChange = { viewModel.setNotificationsEnabled(it) },
                                    onBatterySyncChange = { viewModel.setBatterySyncEnabled(it) },
                                    onWarnMacBatteryLowChange = { viewModel.setWarnMacBatteryLow(it) },
                                    onAutoAcceptFilesChange = { viewModel.setAutoAcceptFiles(it) },
                                    onDemoModeChange = { viewModel.setDemoMode(it) },
                                    onThemeChange = { viewModel.setThemePreference(it) },
                                    onOpenConnectionLog = { navController.navigate(PhoneLinkRoute.ConnectionLog) },
                                    onOpenPermissions = { navController.navigate(PhoneLinkRoute.Permissions) },
                                    onOpenAppFilters = { navController.navigate(PhoneLinkRoute.AppNotifications) },
                                    onOpenBatteryGuide = { navController.navigate(PhoneLinkRoute.BatteryGuide) },
                                    onOpenMirrorGuide = { navController.navigate(PhoneLinkRoute.MirrorGuide) }
                                )
                            }

                            composable<PhoneLinkRoute.ConnectionLog> {
                                ConnectionLogScreen(
                                    pairingConfig = pairingConfig,
                                    logs = connectionLogs,
                                    diagnosticResults = diagnosticResults,
                                    isTestingConnection = isTestingConnection,
                                    onTestConnection = { viewModel.runConnectionDiagnostics() },
                                    onExportLogs = { viewModel.exportLogsText() },
                                    onClearLogs = {
                                        viewModel.clearConnectionLogs()
                                        toastController.show("Log cleared", ToastTone.INFO)
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PhoneLinkRoute.Permissions> {
                                PermissionsScreen(onBack = { navController.popBackStack() })
                            }

                            composable<PhoneLinkRoute.AppNotifications> {
                                AppNotificationsScreen(
                                    apps = installedApps,
                                    isLoading = isLoadingApps,
                                    disabledPackages = settings.disabledNotificationPackages,
                                    onLoadApps = { viewModel.loadInstalledAppsIfNeeded() },
                                    onToggleApp = { pkg, enabled ->
                                        viewModel.setPackageNotificationEnabled(pkg, enabled)
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PhoneLinkRoute.BatteryGuide> {
                                BatteryGuideScreen(onBack = { navController.popBackStack() })
                            }

                            composable<PhoneLinkRoute.MirrorGuide> {
                                MirrorHelpScreen(onBack = { navController.popBackStack() })
                            }
                        }
                    }
                }

                ToastHost(
                    controller = toastController,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (isTopTab && !useRail) 76.dp else 16.dp)
                )

                if (batchTransferState.isSheetVisible && batchTransferState.items.isNotEmpty()) {
                    BatchTransferBottomSheet(
                        state = batchTransferState,
                        onCancelItem = { viewModel.cancelBatchItem(it) },
                        onCancelAll = {
                            viewModel.cancelAllBatch()
                            toastController.show("Transfers cancelled", ToastTone.INFO)
                        },
                        onRetryFailed = { viewModel.retryFailedBatch() },
                        onDismiss = { viewModel.dismissBatchSheet() }
                    )
                }

                if (inspectedTransfer != null) {
                    TransferProgressBottomSheet(
                        transfer = inspectedTransfer,
                        onDismiss = { inspectedTransferId = null },
                        onCancel = {
                            viewModel.cancelTransfer(inspectedTransfer.transferId)
                            inspectedTransferId = null
                            toastController.show("Transfer cancelled", ToastTone.INFO)
                        },
                        onRetry = {
                            inspectedTransfer.sourceUri?.let { src ->
                                viewModel.retryTransfer(src)
                            }
                            inspectedTransferId = null
                        },
                        onOpen = {
                            inspectedTransfer.savedUri?.let { saved ->
                                val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(saved), inspectedTransfer.mime.ifBlank { "*/*" })
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(openIntent) }
                            }
                            inspectedTransferId = null
                        }
                    )
                }

                when (val update = updateUiState) {
                    is UpdateUiState.Available -> {
                        val releaseNotes = update.release.notes.take(280)
                        val baseMessage = stringResource(
                            R.string.update_available_message,
                            update.release.tagName,
                            BuildConfig.VERSION_NAME
                        )
                        val fullMessage = if (releaseNotes.isNotBlank()) {
                            "$baseMessage\n\n$releaseNotes"
                        } else {
                            baseMessage
                        }
                        PhoneLinkDialog(
                            onDismissRequest = { viewModel.dismissUpdateDialog() },
                            icon = Icons.Outlined.SystemUpdate,
                            title = stringResource(R.string.update_available_title),
                            message = fullMessage,
                            confirmLabel = stringResource(R.string.update_action),
                            dismissLabel = stringResource(R.string.update_later),
                            dismissOnConfirm = false,
                            onConfirm = { viewModel.startAppUpdateDownload(update.release) }
                        )
                    }

                    is UpdateUiState.Downloading -> {
                        PhoneLinkDialog(
                            onDismissRequest = { viewModel.dismissUpdateDialog() },
                            icon = Icons.Outlined.SystemUpdate,
                            title = stringResource(R.string.update_available_title),
                            message = stringResource(R.string.update_downloading, update.release.tagName),
                            confirmLabel = "Hide",
                            dismissLabel = null,
                            onConfirm = { viewModel.dismissUpdateDialog() }
                        )
                    }

                    is UpdateUiState.ReadyToInstall -> {
                        PhoneLinkDialog(
                            onDismissRequest = { viewModel.dismissUpdateDialog() },
                            icon = Icons.Outlined.SystemUpdate,
                            title = stringResource(R.string.update_available_title),
                            message = stringResource(R.string.update_ready_install, update.release.tagName),
                            confirmLabel = stringResource(R.string.update_install_action),
                            dismissLabel = stringResource(R.string.update_later),
                            dismissOnConfirm = false,
                            onConfirm = { viewModel.installAppUpdate(update.release, update.apkFile) }
                        )
                    }

                    is UpdateUiState.PermissionRequired -> {
                        PhoneLinkDialog(
                            onDismissRequest = { viewModel.dismissUpdateDialog() },
                            icon = Icons.Outlined.SystemUpdate,
                            title = stringResource(R.string.update_available_title),
                            message = stringResource(R.string.update_permission_needed),
                            confirmLabel = stringResource(R.string.update_open_settings),
                            dismissLabel = stringResource(R.string.update_later),
                            dismissOnConfirm = false,
                            onConfirm = { viewModel.openInstallPermissionSettings() }
                        )
                    }

                    is UpdateUiState.Error -> {
                        PhoneLinkDialog(
                            onDismissRequest = { viewModel.dismissUpdateDialog() },
                            icon = Icons.Outlined.SystemUpdate,
                            title = stringResource(R.string.update_available_title),
                            message = stringResource(R.string.update_failed, update.message),
                            confirmLabel = stringResource(R.string.update_action),
                            dismissLabel = stringResource(R.string.update_later),
                            dismissOnConfirm = false,
                            onConfirm = { viewModel.startAppUpdateDownload(update.release) }
                        )
                    }

                    UpdateUiState.Idle -> Unit
                }
            }
        }
    }
}

@Composable
private fun TransferProgressBottomSheet(
    transfer: TransferRecord,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit
) {
    val extended = LocalExtendedColors.current
    val directionText = if (transfer.direction == TransferDirection.TO_MAC) {
        "Sending to Mac"
    } else {
        "Receiving from Mac"
    }
    val pct = (transfer.progress * 100).toInt().coerceIn(0, 100)
    val speedLabel = if (transfer.speedBytesPerSec > 0L) {
        val kb = transfer.speedBytesPerSec / 1024.0
        if (kb < 1024.0) "${kb.toInt().coerceAtLeast(1)} KB/s" else String.format("%.1f MB/s", kb / 1024.0)
    } else {
        null
    }
    val statusLine = when (transfer.status) {
        TransferStatus.PENDING -> "Waiting for Mac…"
        TransferStatus.TRANSFERRING -> if (speedLabel != null) "$pct% · $speedLabel" else "$pct%"
        TransferStatus.COMPLETED -> if (transfer.direction == TransferDirection.FROM_MAC) "Saved to Downloads/PhoneLink" else "Sent"
        TransferStatus.FAILED -> transfer.errorMessage ?: "Transfer failed"
    }

    PhoneLinkBottomSheet(onDismissRequest = onDismiss) {
        Text(
            text = "File transfer",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(12.dp))
        ListRow(
            title = transfer.name,
            subtitle = "$directionText · ${statusLine}",
            icon = if (transfer.direction == TransferDirection.TO_MAC) {
                Icons.Outlined.Upload
            } else {
                Icons.Outlined.Download
            },
            showDivider = false
        )
        Spacer(modifier = Modifier.height(12.dp))
        PhoneLinkProgressBar(progress = transfer.progress)
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = statusLine,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = if (transfer.status == TransferStatus.FAILED) extended.danger else extended.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$pct%",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        when (transfer.status) {
            TransferStatus.PENDING,
            TransferStatus.TRANSFERRING -> {
                SecondaryButton(
                    text = "Cancel",
                    onClick = onCancel,
                    isDestructive = true,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "transfer_sheet_cancel_button"
                )
            }
            TransferStatus.COMPLETED -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SecondaryButton(
                        text = "Close",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    if (transfer.direction == TransferDirection.FROM_MAC && transfer.savedUri != null) {
                        PrimaryButton(
                            text = "Open",
                            onClick = onOpen,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            TransferStatus.FAILED -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SecondaryButton(
                        text = "Close",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    if (transfer.sourceUri != null) {
                        PrimaryButton(
                            text = "Retry",
                            onClick = onRetry,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

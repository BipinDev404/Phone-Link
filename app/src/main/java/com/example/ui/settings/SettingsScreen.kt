package com.example.ui.settings

import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.R
import com.example.data.AppSettings
import com.example.data.PairingConfig
import com.example.data.ThemePreference
import com.example.network.ConnectionState
import com.example.service.PhoneLinkNotificationListener
import com.example.system.ApkShareHelper
import com.example.ui.components.ChipTone
import com.example.ui.components.CollapsingTopBar
import com.example.ui.components.ListRow
import com.example.ui.components.LocalToastController
import com.example.ui.components.PhoneLinkAvatar
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkDialog
import com.example.ui.components.PhoneLinkSwitch
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.SectionHeader
import com.example.ui.components.SecondaryButton
import com.example.ui.components.SegmentedControl
import com.example.ui.components.StatusChip
import com.example.ui.components.StatusDot
import com.example.ui.components.StatusTone
import com.example.ui.components.ToastTone
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoTextStyle
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    pairingConfig: PairingConfig,
    connectionState: ConnectionState,
    settings: AppSettings,
    onOpenScan: () -> Unit,
    onUnpair: () -> Unit,
    onAutoReconnectChange: (Boolean) -> Unit,
    onAutoClipboardChange: (Boolean) -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onBatterySyncChange: (Boolean) -> Unit,
    onWarnMacBatteryLowChange: (Boolean) -> Unit,
    onAutoAcceptFilesChange: (Boolean) -> Unit,
    onDemoModeChange: (Boolean) -> Unit,
    onThemeChange: (ThemePreference) -> Unit,
    onOpenConnectionLog: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenAppFilters: () -> Unit,
    onOpenBatteryGuide: () -> Unit,
    onOpenMirrorGuide: () -> Unit
) {
    val context = LocalContext.current
    val extended = LocalExtendedColors.current
    val toastController = LocalToastController.current
    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var showUnpairDialog by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var isPreparingApk by remember { mutableStateOf(false) }
    val apkSizeLabel = remember(context) { ApkShareHelper.getFormattedApkSize(context) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permSummary = remember(refreshTick) {
        val notifListener = PhoneLinkNotificationListener.isAccessEnabled(context)
        val batteryOpt = context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        val corePerms = listOf(
            android.Manifest.permission.READ_SMS,
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.CAMERA
        ).count {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        val mediaGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
        val total = 7
        val grantedCount = (if (notifListener) 1 else 0) + (if (batteryOpt) 1 else 0) + corePerms + (if (mediaGranted) 1 else 0)
        Triple(notifListener, batteryOpt, grantedCount to total)
    }

    if (showUnpairDialog) {
        PhoneLinkDialog(
            onDismissRequest = { showUnpairDialog = false },
            icon = Icons.Outlined.DeleteOutline,
            title = "Unpair this Mac?",
            message = "You will need to scan the QR code on your Mac again to reconnect.",
            confirmLabel = "Unpair",
            onConfirm = onUnpair,
            isDestructive = true
        )
    }

    val statusTone = when (connectionState) {
        is ConnectionState.Connected -> StatusTone.CONNECTED
        is ConnectionState.Connecting,
        is ConnectionState.SocketOpen,
        is ConnectionState.Handshaking -> StatusTone.CONNECTING
        is ConnectionState.Failed -> StatusTone.ERROR
        is ConnectionState.Idle -> StatusTone.OFFLINE
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CollapsingTopBar(
            title = "Settings",
            listState = listState
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth),
            contentPadding = PaddingValues(PhoneLinkTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
        ) {
            // 1. CONNECTION
            item {
                SectionHeader(title = "Connection")
            }

            item {
                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        val macLabel = if (pairingConfig.isPaired) {
                            pairingConfig.macName.ifBlank { pairingConfig.primaryIp }
                        } else {
                            "No Mac paired"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PhoneLinkAvatar(name = macLabel)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = macLabel,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                if (pairingConfig.isPaired) {
                                    val tokenPrefix = pairingConfig.pairToken.take(4)
                                    val ipsText = pairingConfig.ips.joinToString(", ") { "$it:${pairingConfig.port}" }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        StatusDot(tone = statusTone)
                                        Text(
                                            text = if (tokenPrefix.isNotEmpty()) "$ipsText · $tokenPrefix…" else ipsText,
                                            style = MonoTextStyle,
                                            color = extended.secondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Scan the QR code in PhoneLink for Mac",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extended.secondaryText
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SecondaryButton(
                                text = if (pairingConfig.isPaired) "Scan New QR" else "Pair with Mac",
                                onClick = onOpenScan,
                                icon = Icons.Outlined.QrCodeScanner,
                                modifier = Modifier.weight(1f),
                                testTag = "settings_scan_button"
                            )
                            if (pairingConfig.isPaired) {
                                SecondaryButton(
                                    text = "Unpair",
                                    onClick = { showUnpairDialog = true },
                                    icon = Icons.Outlined.DeleteOutline,
                                    isDestructive = true,
                                    testTag = "settings_unpair_button"
                                )
                            }
                        }
                    }

                    ListRow(
                        icon = Icons.Outlined.Sync,
                        title = "Auto-reconnect",
                        subtitle = "Reconnect automatically on Wi-Fi or hotspot changes",
                        showDivider = true,
                        trailingContent = {
                            PhoneLinkSwitch(
                                checked = settings.autoReconnect,
                                onCheckedChange = onAutoReconnectChange
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.BugReport,
                        title = "Connection log",
                        subtitle = "Live WebSocket log and IP connection tester",
                        showChevron = true,
                        showDivider = false,
                        onClick = onOpenConnectionLog,
                        testTag = "settings_connection_log_row"
                    )
                }
            }

            // 2. FEATURES
            item {
                SectionHeader(title = "Features", modifier = Modifier.padding(top = 8.dp))
            }

            item {
                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                    ListRow(
                        icon = Icons.Outlined.NotificationsNone,
                        title = "Forward notifications",
                        subtitle = "Send alerts and support quick reply on Mac",
                        showDivider = true,
                        trailingContent = {
                            PhoneLinkSwitch(
                                checked = settings.notificationsEnabled,
                                onCheckedChange = onNotificationsEnabledChange
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.Apps,
                        title = "Notification app filter",
                        subtitle = "${settings.disabledNotificationPackages.size} muted apps",
                        showChevron = true,
                        showDivider = true,
                        onClick = onOpenAppFilters,
                        testTag = "settings_app_filter_row"
                    )
                    ListRow(
                        icon = Icons.Outlined.ContentPaste,
                        title = "Auto clipboard in app",
                        subtitle = "Send new clipboard text while PhoneLink is open",
                        showDivider = true,
                        trailingContent = {
                            PhoneLinkSwitch(
                                checked = settings.autoClipboardInApp,
                                onCheckedChange = onAutoClipboardChange
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.BatteryStd,
                        title = "Battery updates",
                        subtitle = "Share battery percentage every 60 seconds",
                        showDivider = true,
                        trailingContent = {
                            PhoneLinkSwitch(
                                checked = settings.batterySyncEnabled,
                                onCheckedChange = onBatterySyncChange
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.BatteryAlert,
                        title = "Warn when Mac battery is low",
                        subtitle = "Notify when MacBook drops to 15%",
                        showDivider = true,
                        trailingContent = {
                            PhoneLinkSwitch(
                                checked = settings.warnMacBatteryLow,
                                onCheckedChange = onWarnMacBatteryLowChange
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.DownloadDone,
                        title = "Auto-accept incoming files",
                        subtitle = "Save files from your Mac to Downloads/PhoneLink",
                        showDivider = true,
                        trailingContent = {
                            PhoneLinkSwitch(
                                checked = settings.autoAcceptFiles,
                                onCheckedChange = onAutoAcceptFilesChange
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.Science,
                        title = "Demo mode",
                        subtitle = "Show sample transfer preview when idle",
                        showDivider = false,
                        trailingContent = {
                            PhoneLinkSwitch(
                                checked = settings.demoMode,
                                onCheckedChange = onDemoModeChange
                            )
                        }
                    )
                }
            }

            // 3. PERMISSIONS (with Granted / Needed StatusChips)
            item {
                SectionHeader(title = "Permissions", modifier = Modifier.padding(top = 8.dp))
            }

            item {
                val (notifAccess, batteryUnrestricted, counts) = permSummary
                val allCoreGranted = counts.first == counts.second
                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                    ListRow(
                        icon = Icons.Outlined.NotificationsActive,
                        title = "Notification access",
                        subtitle = "Mirror and reply to phone alerts",
                        showChevron = true,
                        showDivider = true,
                        onClick = { openNotificationListenerSettings(context) },
                        trailingContent = {
                            StatusChip(
                                label = if (notifAccess) "Granted" else "Needed",
                                tone = if (notifAccess) ChipTone.SUCCESS else ChipTone.WARNING
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.BatterySaver,
                        title = "Unrestricted battery",
                        subtitle = "Keep background bridge reliable",
                        showChevron = true,
                        showDivider = true,
                        onClick = onOpenBatteryGuide,
                        trailingContent = {
                            StatusChip(
                                label = if (batteryUnrestricted) "Granted" else "Needed",
                                tone = if (batteryUnrestricted) ChipTone.SUCCESS else ChipTone.WARNING
                            )
                        }
                    )
                    ListRow(
                        icon = Icons.Outlined.Security,
                        title = "All permissions",
                        subtitle = "${counts.first} of ${counts.second} checked",
                        showChevron = true,
                        showDivider = false,
                        onClick = onOpenPermissions,
                        testTag = "settings_permissions_row",
                        trailingContent = {
                            StatusChip(
                                label = if (allCoreGranted) "Granted" else "Needed",
                                tone = if (allCoreGranted) ChipTone.SUCCESS else ChipTone.WARNING
                            )
                        }
                    )
                }
            }

            // 4. MIRROR & CONTROL
            item {
                SectionHeader(title = "Mirror & Control", modifier = Modifier.padding(top = 8.dp))
            }

            item {
                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                    ListRow(
                        icon = Icons.Outlined.Cast,
                        title = "Mirror screen (scrcpy)",
                        subtitle = "USB debugging and Wireless debugging setup",
                        showChevron = true,
                        showDivider = true,
                        onClick = onOpenMirrorGuide,
                        testTag = "settings_mirror_guide_row"
                    )
                    ListRow(
                        icon = Icons.Outlined.BatterySaver,
                        title = "Background & battery guide",
                        subtitle = "Prevent Xiaomi, Oppo, and Samsung OEM throttling",
                        showChevron = true,
                        showDivider = false,
                        onClick = onOpenBatteryGuide,
                        testTag = "settings_battery_guide_row"
                    )
                }
            }

            // 5. APPEARANCE
            item {
                SectionHeader(title = "Appearance", modifier = Modifier.padding(top = 8.dp))
            }

            item {
                PhoneLinkCard {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    val themeOptions = ThemePreference.entries
                    SegmentedControl(
                        options = listOf("Dark", "Light", "System"),
                        selectedIndex = themeOptions.indexOf(settings.themePreference).coerceAtLeast(0),
                        onSelect = { idx -> onThemeChange(themeOptions[idx]) }
                    )
                }
            }

            // 6. ABOUT
            item {
                SectionHeader(title = "About", modifier = Modifier.padding(top = 8.dp))
            }

            item {
                val shareSubtitle = if (apkSizeLabel != null) {
                    stringResource(R.string.share_app_subtitle_with_size, apkSizeLabel)
                } else {
                    stringResource(R.string.share_app_subtitle)
                }
                val shareErrorText = stringResource(R.string.share_app_error)

                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                    ListRow(
                        icon = Icons.Outlined.Share,
                        title = stringResource(R.string.share_app_title),
                        subtitle = shareSubtitle,
                        showChevron = !isPreparingApk,
                        showDivider = true,
                        enabled = !isPreparingApk,
                        trailingContent = if (isPreparingApk) {
                            {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            if (isPreparingApk) return@ListRow
                            isPreparingApk = true
                            scope.launch {
                                val res = ApkShareHelper.shareAppApk(context)
                                isPreparingApk = false
                                if (res.isFailure) {
                                    toastController.show(shareErrorText, ToastTone.ERROR)
                                }
                            }
                        },
                        testTag = "settings_share_app_row"
                    )
                    ListRow(
                        icon = Icons.Outlined.Info,
                        title = "PhoneLink",
                        subtitle = "Local-only Mac companion · No cloud server",
                        trailingText = "v${BuildConfig.VERSION_NAME}",
                        showDivider = false
                    )
                }
            }
        }
    }
}

package com.example.ui.home

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.PairingConfig
import com.example.data.TransferDirection
import com.example.data.TransferRecord
import com.example.data.TransferStatus
import com.example.network.ConnectionState
import com.example.protocol.BatteryPayload
import com.example.service.PhoneLinkNotificationListener
import com.example.system.BatchTransferState
import com.example.system.MacBatteryState
import com.example.ui.components.BatchQueueSummaryCard
import com.example.ui.components.CollapsingTopBar
import com.example.ui.components.DisconnectedBanner
import com.example.ui.components.EmptyState
import com.example.ui.components.ListRow
import com.example.ui.components.PhoneLinkAvatar
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkIconButton
import com.example.ui.components.PhoneLinkProgressBar
import com.example.ui.components.PhoneLinkTextButton
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.SecondaryButton
import com.example.ui.components.StatusDot
import com.example.ui.components.StatusTone
import com.example.ui.settings.openNotificationListenerSettings
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.tabular
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    pairingConfig: PairingConfig,
    connectionState: ConnectionState,
    battery: BatteryPayload,
    macBattery: MacBatteryState?,
    recentTransfers: List<TransferRecord>,
    batchTransferState: BatchTransferState = BatchTransferState(),
    isFindPhoneRinging: Boolean,
    demoMode: Boolean,
    lastSentType: String?,
    lastReceivedType: String?,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenScan: () -> Unit,
    onSendClipboard: () -> Unit,
    onToggleFindPhone: () -> Unit,
    onOpenMirrorGuide: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenSendTab: () -> Unit,
    onOpenBatchSheet: () -> Unit = {},
    onRetryTransfer: (String) -> Unit,
    onInspectTransfer: (TransferRecord) -> Unit = {}
) {
    val extended = LocalExtendedColors.current
    val listState = rememberLazyListState()
    val isConnected = connectionState is ConnectionState.Connected
    val isActiveConnection = isConnected ||
        connectionState is ConnectionState.Connecting ||
        connectionState is ConnectionState.SocketOpen ||
        connectionState is ConnectionState.Handshaking

    val statusTone = when (connectionState) {
        is ConnectionState.Connected -> StatusTone.CONNECTED
        is ConnectionState.Connecting,
        is ConnectionState.SocketOpen,
        is ConnectionState.Handshaking -> StatusTone.CONNECTING
        is ConnectionState.Failed -> StatusTone.ERROR
        is ConnectionState.Idle -> StatusTone.OFFLINE
    }

    val statusLabel = when (connectionState) {
        is ConnectionState.Connected -> "Connected"
        is ConnectionState.Connecting -> "Connecting…"
        is ConnectionState.SocketOpen -> "Opening link…"
        is ConnectionState.Handshaking -> "Verifying…"
        is ConnectionState.Failed -> if (connectionState.isBadToken) {
            "Pairing expired"
        } else if (connectionState.retryInSeconds != null) {
            "Retrying in ${connectionState.retryInSeconds}s"
        } else {
            "Connection failed"
        }
        is ConnectionState.Idle -> if (connectionState.isPaired) "Disconnected" else "Not paired"
    }

    val titleName = when (connectionState) {
        is ConnectionState.Connected -> connectionState.macName
        else -> pairingConfig.macName.ifBlank {
            if (pairingConfig.isPaired) pairingConfig.primaryIp else "PhoneLink"
        }
    }

    val displayTransfers = remember(recentTransfers, demoMode) {
        if (recentTransfers.isNotEmpty() || !demoMode) {
            recentTransfers
        } else {
            listOf(
                TransferRecord(
                    transferId = "demo_1",
                    name = "Demo_Screenshot.png",
                    sizeBytes = 1_420_000L,
                    mime = "image/png",
                    direction = TransferDirection.FROM_MAC,
                    progress = 1f,
                    status = TransferStatus.COMPLETED
                )
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CollapsingTopBar(
            title = titleName,
            listState = listState,
            actions = {
                PhoneLinkIconButton(
                    icon = if (isFindPhoneRinging) Icons.Outlined.Stop else Icons.Outlined.NotificationsActive,
                    contentDescription = if (isFindPhoneRinging) "Stop ring" else "Test ring",
                    onClick = onToggleFindPhone,
                    tint = if (isFindPhoneRinging) extended.danger else MaterialTheme.colorScheme.onSurface,
                    testTag = "quick_action_find_phone"
                )
                PhoneLinkIconButton(
                    icon = Icons.Outlined.QrCodeScanner,
                    contentDescription = "Scan QR code",
                    onClick = onOpenScan,
                    testTag = "home_topbar_scan_button"
                )
            }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth),
            contentPadding = PaddingValues(PhoneLinkTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
        ) {
            if (pairingConfig.isPaired && !isActiveConnection && connectionState !is ConnectionState.Failed) {
                item {
                    DisconnectedBanner(
                        message = "Mac not connected",
                        onReconnect = onConnect
                    )
                }
            }

            if (batchTransferState.isActive) {
                item {
                    BatchQueueSummaryCard(
                        state = batchTransferState,
                        onOpenSheet = onOpenBatchSheet
                    )
                }
            }

            item {
                AnimatedVisibility(visible = connectionState is ConnectionState.Failed) {
                    val failed = connectionState as? ConnectionState.Failed
                    if (failed != null) {
                        EmptyState(
                            icon = Icons.Outlined.ErrorOutline,
                            title = if (failed.isBadToken) "Pairing expired" else "Connection failed",
                            subtitle = failed.reason,
                            actionLabel = if (failed.isBadToken) "Scan QR Code" else "Retry",
                            onAction = if (failed.isBadToken) onOpenScan else onConnect,
                            isError = true,
                            actionTestTag = if (failed.isBadToken) "pairing_expired_scan_button" else "home_retry_button"
                        )
                    }
                }
            }

            item {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                var notifRefresh by remember { mutableIntStateOf(0) }
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            notifRefresh++
                            PhoneLinkNotificationListener.ensureBound(context)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }
                val hasNotifAccess = remember(notifRefresh) {
                    PhoneLinkNotificationListener.isAccessEnabled(context)
                }
                AnimatedVisibility(visible = !hasNotifAccess) {
                    PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                        ListRow(
                            icon = Icons.Outlined.NotificationsActive,
                            iconTint = extended.warning,
                            title = "Notification access is off",
                            subtitle = "Enable to sync and reply from your Mac",
                            showDivider = false,
                            trailingContent = {
                                PhoneLinkTextButton(
                                    text = "Enable",
                                    onClick = { openNotificationListenerSettings(context) },
                                    testTag = "home_enable_notification_access_button"
                                )
                            }
                        )
                    }
                }
            }

            // Connection card at top
            item {
                PhoneLinkCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PhoneLinkAvatar(name = titleName)

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = titleName,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                StatusDot(tone = statusTone)
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (connectionState is ConnectionState.Failed) {
                                        extended.danger
                                    } else {
                                        extended.secondaryText
                                    },
                                    maxLines = 1
                                )
                            }
                        }

                        if (!pairingConfig.isPaired) {
                            PrimaryButton(
                                text = "Pair",
                                onClick = onOpenScan,
                                testTag = "home_scan_qr_button"
                            )
                        } else if (isActiveConnection) {
                            PhoneLinkTextButton(
                                text = "Disconnect",
                                onClick = onDisconnect,
                                testTag = "home_disconnect_button"
                            )
                        } else {
                            PhoneLinkTextButton(
                                text = "Reconnect",
                                onClick = onConnect,
                                testTag = "home_connect_button"
                            )
                        }
                    }

                    if (pairingConfig.isPaired) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val endpoint = when (connectionState) {
                                is ConnectionState.Connected -> "${connectionState.ip}:${pairingConfig.port}"
                                else -> pairingConfig.ips.firstOrNull()?.let { "$it:${pairingConfig.port}" }.orEmpty()
                            }
                            Text(
                                text = endpoint,
                                style = MonoTextStyle,
                                color = extended.tertiaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "↑ ${lastSentType ?: "—"} · ↓ ${lastReceivedType ?: "—"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = extended.tertiaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Two equal battery cards side by side (Phone + MacBook, 72dp ring)
            item {
                var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(macBattery?.updatedAtMs) {
                    nowMs = System.currentTimeMillis()
                    if (macBattery != null) {
                        while (true) {
                            delay(30_000L)
                            nowMs = System.currentTimeMillis()
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
                ) {
                    BatteryRingCard(
                        title = "Phone",
                        icon = Icons.Outlined.Smartphone,
                        level = battery.level,
                        charging = battery.charging,
                        primaryStatus = if (battery.charging) "Charging" else "On battery",
                        secondaryStatus = "Synced every 60s",
                        dimmed = false,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_phone_battery_card")
                    )

                    val macPrimaryStatus = when {
                        macBattery == null -> if (isConnected) "Waiting for Mac" else "Not connected"
                        macBattery.charging -> "Charging"
                        macBattery.pluggedIn -> "Plugged in"
                        macBattery.timeRemainingMinutes != null && macBattery.timeRemainingMinutes > 0 ->
                            "On battery, ~${formatBatteryDuration(macBattery.timeRemainingMinutes)} left"
                        else -> "On battery"
                    }
                    val macSecondaryStatus = if (macBattery != null) {
                        formatUpdatedAgo(macBattery.updatedAtMs, nowMs)
                    } else {
                        "Not reported"
                    }

                    BatteryRingCard(
                        title = "MacBook",
                        icon = Icons.Outlined.LaptopMac,
                        level = macBattery?.level,
                        charging = macBattery?.charging == true,
                        primaryStatus = macPrimaryStatus,
                        secondaryStatus = macSecondaryStatus,
                        dimmed = !isConnected,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_mac_battery_card")
                    )
                }
            }

            // 2x2 Quick actions grid
            item {
                Column(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .alpha(if (pairingConfig.isPaired && !isConnected) 0.85f else 1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SectionHeader(title = "Quick actions")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
                    ) {
                        QuickActionTile(
                            icon = Icons.Outlined.Upload,
                            label = "Send file",
                            subtitle = "Files & media",
                            onClick = onOpenSendTab,
                            modifier = Modifier.weight(1f),
                            testTag = "quick_action_send_file"
                        )
                        QuickActionTile(
                            icon = Icons.Outlined.ContentPasteGo,
                            label = "Send clipboard",
                            subtitle = "Push text to Mac",
                            onClick = onSendClipboard,
                            modifier = Modifier.weight(1f),
                            testTag = "quick_action_clipboard"
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
                    ) {
                        QuickActionTile(
                            icon = Icons.Outlined.Cast,
                            label = "Mirror",
                            subtitle = "scrcpy setup",
                            onClick = onOpenMirrorGuide,
                            modifier = Modifier.weight(1f),
                            testTag = "quick_action_mirror"
                        )
                        QuickActionTile(
                            icon = Icons.Outlined.Security,
                            label = "Permissions",
                            subtitle = "Manage access",
                            onClick = onOpenPermissions,
                            modifier = Modifier.weight(1f),
                            testTag = "quick_action_permissions"
                        )
                    }
                }
            }

            // Recent transfers card with ListRows
            item {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SectionHeader(
                        title = if (demoMode && recentTransfers.isEmpty()) "Recent transfers · Demo" else "Recent transfers",
                        actionLabel = if (displayTransfers.isNotEmpty()) "See all" else null,
                        onAction = onOpenSendTab
                    )

                    if (displayTransfers.isEmpty()) {
                        EmptyState(
                            icon = Icons.Outlined.SwapVert,
                            title = "No transfers yet",
                            subtitle = "Files shared between your phone and Mac appear here.",
                            actionLabel = if (isConnected) "Send a file" else "Scan QR code",
                            onAction = if (isConnected) onOpenSendTab else onOpenScan,
                            actionTestTag = "home_empty_send_button"
                        )
                    } else {
                        val shown = displayTransfers.take(5)
                        PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                            shown.forEachIndexed { index, transfer ->
                                TransferListRow(
                                    transfer = transfer,
                                    showDivider = index < shown.lastIndex,
                                    onClick = { onInspectTransfer(transfer) },
                                    onRetry = transfer.sourceUri?.let { src -> { onRetryTransfer(src) } }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatteryRingCard(
    title: String,
    icon: ImageVector,
    level: Int?,
    charging: Boolean,
    primaryStatus: String,
    secondaryStatus: String,
    dimmed: Boolean,
    modifier: Modifier = Modifier
) {
    val extended = LocalExtendedColors.current
    val accentColor = if (dimmed) extended.muted else MaterialTheme.colorScheme.primary
    val trackColor = extended.cardElevated
    val fraction = ((level ?: 0).coerceIn(0, 100)) / 100f

    PhoneLinkCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (dimmed) 0.60f else 1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = extended.secondaryText,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (charging) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = "Charging",
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Box(
                modifier = Modifier.size(72.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 6.dp.toPx()
                    drawArc(
                        color = trackColor,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                    if (level != null && fraction > 0f) {
                        drawArc(
                            color = accentColor,
                            startAngle = -90f,
                            sweepAngle = 360f * fraction,
                            useCenter = false,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }
                AnimatedContent(
                    targetState = level?.let { "$it%" } ?: "--%",
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "battery_pct"
                ) { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.titleLarge.tabular().copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = primaryStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = secondaryStatus,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = extended.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val extended = LocalExtendedColors.current
    PhoneLinkCard(
        modifier = modifier.then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        onClick = onClick
    ) {
        Box(
            modifier = Modifier
                .size(PhoneLinkTokens.IconTileSize)
                .clip(RoundedCornerShape(PhoneLinkTokens.IconTileRadius))
                .background(extended.cardElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = extended.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun TransferListRow(
    transfer: TransferRecord,
    showDivider: Boolean,
    onClick: () -> Unit,
    onRetry: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val extended = LocalExtendedColors.current
    val timeText = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(transfer.timestampMs))
    val speedLabel = if (transfer.speedBytesPerSec > 0L) " · ${formatSpeed(transfer.speedBytesPerSec)}" else ""
    val statusText = when (transfer.status) {
        TransferStatus.PENDING -> "Waiting for Mac…"
        TransferStatus.TRANSFERRING -> "${(transfer.progress * 100).toInt()}%$speedLabel"
        TransferStatus.COMPLETED -> if (transfer.direction == TransferDirection.FROM_MAC) {
            "Saved to Downloads$speedLabel"
        } else {
            "Sent · $timeText$speedLabel"
        }
        TransferStatus.FAILED -> transfer.errorMessage ?: "Failed"
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        ListRow(
            icon = if (transfer.direction == TransferDirection.TO_MAC) {
                Icons.Outlined.Upload
            } else {
                Icons.Outlined.Download
            },
            title = transfer.name,
            subtitle = "${formatFileSize(transfer.sizeBytes)} · $statusText",
            showDivider = false,
            onClick = onClick,
            trailingContent = {
                when {
                    transfer.status == TransferStatus.COMPLETED &&
                        transfer.direction == TransferDirection.FROM_MAC &&
                        transfer.savedUri != null -> {
                        PhoneLinkTextButton(
                            text = "Open",
                            onClick = {
                                val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(transfer.savedUri), transfer.mime.ifBlank { "*/*" })
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(openIntent) }
                            }
                        )
                    }
                    transfer.status == TransferStatus.FAILED && onRetry != null -> {
                        PhoneLinkTextButton(text = "Retry", onClick = onRetry)
                    }
                    transfer.status == TransferStatus.TRANSFERRING || transfer.status == TransferStatus.PENDING -> {
                        Text(
                            text = "${(transfer.progress * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        )
        if (transfer.status == TransferStatus.TRANSFERRING || transfer.status == TransferStatus.PENDING) {
            Box(modifier = Modifier.padding(start = 64.dp, end = 16.dp, bottom = 12.dp)) {
                PhoneLinkProgressBar(progress = transfer.progress)
            }
        }
        if (showDivider) {
            androidx.compose.material3.HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                thickness = 1.dp,
                color = extended.divider
            )
        }
    }
}

@Composable
fun TransferItemCard(
    transfer: TransferRecord,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onClick: () -> Unit = {}
) {
    PhoneLinkCard(
        modifier = modifier,
        contentPadding = PaddingValues(0.dp)
    ) {
        TransferListRow(
            transfer = transfer,
            showDivider = false,
            onClick = onClick,
            onRetry = onRetry
        )
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "Unknown size"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.toInt().coerceAtLeast(1)} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format("%.2f GB", gb)
}

private fun formatSpeed(bytesPerSec: Long): String {
    val kb = bytesPerSec / 1024.0
    if (kb < 1024.0) return "${kb.toInt().coerceAtLeast(1)} KB/s"
    return String.format("%.1f MB/s", kb / 1024.0)
}

private fun formatBatteryDuration(minutes: Int): String {
    val hours = minutes / 60
    val mins = minutes % 60
    return when {
        hours > 0 && mins > 0 -> "${hours}h ${mins}m"
        hours > 0 -> "${hours}h"
        else -> "${mins}m"
    }
}

private fun formatUpdatedAgo(updatedAtMs: Long, nowMs: Long): String {
    val diffMinutes = ((nowMs - updatedAtMs).coerceAtLeast(0L) / 60_000L).toInt()
    return if (diffMinutes < 1) {
        "Updated just now"
    } else {
        "Updated $diffMinutes min ago"
    }
}

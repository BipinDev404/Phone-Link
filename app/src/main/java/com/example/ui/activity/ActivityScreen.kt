package com.example.ui.activity

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Message
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.ActivityCategory
import com.example.data.ActivityEntry
import com.example.data.TransferRecord
import com.example.data.TransferStatus
import com.example.network.ConnectionState
import com.example.system.ClipboardHistoryItem
import com.example.ui.components.CollapsingTopBar
import com.example.ui.components.DisconnectedBanner
import com.example.ui.components.EmptyState
import com.example.ui.components.ListRow
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkDialog
import com.example.ui.components.PhoneLinkTextButton
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.SegmentedControl
import com.example.ui.home.TransferListRow
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.tabular
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private enum class ActivityTab(val label: String) {
    NOTIFICATIONS("Notifications"),
    TRANSFERS("Transfers"),
    CLIPBOARD("Clipboard")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ActivityScreen(
    activities: List<ActivityEntry>,
    transfers: List<TransferRecord>,
    clipboardHistory: List<ClipboardHistoryItem>,
    connectionState: ConnectionState,
    onReconnect: () -> Unit,
    onDismissActivity: (String) -> Unit,
    onDismissTransfer: (String) -> Unit,
    onDismissClipboard: (String) -> Unit,
    onCopyClipboard: (String) -> Unit,
    onRetryTransfer: (String) -> Unit,
    onInspectTransfer: (TransferRecord) -> Unit,
    onClear: () -> Unit,
    onGoHome: () -> Unit
) {
    val extended = LocalExtendedColors.current
    val listState = rememberLazyListState()
    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var showClearDialog by remember { mutableStateOf(false) }

    val activeTab = ActivityTab.entries[selectedTabIndex]
    val notificationItems = remember(activities) {
        activities.filter { it.category != ActivityCategory.FILES }
    }
    val isDisconnected = connectionState is ConnectionState.Idle && connectionState.isPaired ||
        connectionState is ConnectionState.Failed

    val groupedNotifications = remember(notificationItems) {
        notificationItems.groupBy { dayBucketLabel(it.timestampMs) }
    }
    val groupedTransfers = remember(transfers) {
        transfers.groupBy { dayBucketLabel(it.timestampMs) }
    }
    val groupedClipboard = remember(clipboardHistory) {
        clipboardHistory.groupBy { dayBucketLabel(it.timestampMs) }
    }

    if (showClearDialog) {
        PhoneLinkDialog(
            onDismissRequest = { showClearDialog = false },
            title = "Clear activity log?",
            message = "This removes all notification and sync entries from this tab.",
            confirmLabel = "Clear",
            onConfirm = onClear,
            isDestructive = true
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CollapsingTopBar(
            title = "Activity",
            listState = listState,
            actions = {
                if (activeTab == ActivityTab.NOTIFICATIONS && notificationItems.isNotEmpty()) {
                    PhoneLinkTextButton(
                        text = "Clear",
                        onClick = { showClearDialog = true },
                        testTag = "activity_clear_button"
                    )
                }
            }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth)
                .alpha(if (isDisconnected) 0.60f else 1f),
            contentPadding = PaddingValues(PhoneLinkTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
        ) {
            if (isDisconnected) {
                item {
                    DisconnectedBanner(onReconnect = onReconnect)
                }
            }

            item {
                SegmentedControl(
                    options = ActivityTab.entries.map { it.label },
                    selectedIndex = selectedTabIndex,
                    onSelect = { selectedTabIndex = it },
                    testTags = listOf("activity_tab_notifications", "activity_tab_transfers", "activity_tab_clipboard")
                )
            }

            when (activeTab) {
                ActivityTab.NOTIFICATIONS -> {
                    if (notificationItems.isEmpty()) {
                        item {
                            EmptyState(
                                icon = Icons.Outlined.NotificationsNone,
                                title = "No notifications synced",
                                subtitle = "Forwarded notifications, SMS, and call alerts appear here.",
                                actionLabel = "Back to Home",
                                onAction = onGoHome,
                                actionTestTag = "activity_empty_home_button"
                            )
                        }
                    } else {
                        groupedNotifications.forEach { (dayLabel, entries) ->
                            stickyHeader(key = "notif_hdr_$dayLabel") {
                                StickyDayHeader(label = dayLabel)
                            }
                            item(key = "notif_grp_$dayLabel") {
                                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                                    entries.forEachIndexed { idx, entry ->
                                        SwipeDismissRow(
                                            onDismiss = { onDismissActivity(entry.id) }
                                        ) {
                                            val icon = when (entry.category) {
                                                ActivityCategory.MESSAGES -> Icons.Outlined.Message
                                                else -> Icons.Outlined.Sync
                                            }
                                            val timeText = DateFormat.getTimeInstance(DateFormat.SHORT)
                                                .format(Date(entry.timestampMs))
                                            ListRow(
                                                icon = icon,
                                                title = entry.title,
                                                subtitle = entry.detail.ifBlank { null },
                                                trailingText = timeText,
                                                showDivider = idx < entries.lastIndex
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ActivityTab.TRANSFERS -> {
                    if (transfers.isEmpty()) {
                        item {
                            EmptyState(
                                icon = Icons.Outlined.SwapVert,
                                title = "No transfers yet",
                                subtitle = "Files sent or received with your Mac appear here with progress.",
                                actionLabel = "Back to Home",
                                onAction = onGoHome
                            )
                        }
                    } else {
                        groupedTransfers.forEach { (dayLabel, itemsInDay) ->
                            stickyHeader(key = "tr_hdr_$dayLabel") {
                                StickyDayHeader(label = dayLabel)
                            }
                            item(key = "tr_grp_$dayLabel") {
                                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                                    itemsInDay.forEachIndexed { idx, transfer ->
                                        val canDismiss = transfer.status == TransferStatus.COMPLETED ||
                                            transfer.status == TransferStatus.FAILED
                                        SwipeDismissRow(
                                            enabled = canDismiss,
                                            onDismiss = { onDismissTransfer(transfer.transferId) }
                                        ) {
                                            TransferListRow(
                                                transfer = transfer,
                                                showDivider = idx < itemsInDay.lastIndex,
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

                ActivityTab.CLIPBOARD -> {
                    if (clipboardHistory.isEmpty()) {
                        item {
                            EmptyState(
                                icon = Icons.Outlined.ContentPaste,
                                title = "No clipboard items",
                                subtitle = "Clipboard text synced between your phone and Mac appears here.",
                                actionLabel = "Back to Home",
                                onAction = onGoHome
                            )
                        }
                    } else {
                        groupedClipboard.forEach { (dayLabel, clips) ->
                            stickyHeader(key = "clip_hdr_$dayLabel") {
                                StickyDayHeader(label = dayLabel)
                            }
                            item(key = "clip_grp_$dayLabel") {
                                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                                    clips.forEachIndexed { idx, clip ->
                                        SwipeDismissRow(
                                            onDismiss = { onDismissClipboard(clip.id) }
                                        ) {
                                            val timeText = DateFormat.getTimeInstance(DateFormat.SHORT)
                                                .format(Date(clip.timestampMs))
                                            val originLabel = if (clip.source == "mac") "From Mac" else "Sent to Mac"
                                            ListRow(
                                                icon = Icons.Outlined.ContentCopy,
                                                title = clip.text,
                                                subtitle = originLabel,
                                                trailingText = timeText,
                                                showDivider = idx < clips.lastIndex,
                                                onClick = { onCopyClipboard(clip.text) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StickyDayHeader(label: String) {
    val extended = LocalExtendedColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = extended.secondaryText
        )
    }
}

@Composable
private fun SwipeDismissRow(
    enabled: Boolean = true,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    val extended = LocalExtendedColors.current
    if (!enabled) {
        content()
        return
    }
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDismiss()
                true
            } else {
                false
            }
        }
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(extended.danger.copy(alpha = 0.14f))
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Dismiss",
                    tint = extended.danger,
                    modifier = Modifier.size(20.dp)
                )
            }
        },
        content = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(extended.card)
            ) {
                content()
            }
        }
    )
}

private fun dayBucketLabel(timestampMs: Long): String {
    val cal = Calendar.getInstance()
    val todayYear = cal.get(Calendar.YEAR)
    val todayDay = cal.get(Calendar.DAY_OF_YEAR)

    cal.timeInMillis = timestampMs
    val itemYear = cal.get(Calendar.YEAR)
    val itemDay = cal.get(Calendar.DAY_OF_YEAR)

    return when {
        itemYear == todayYear && itemDay == todayDay -> "Today"
        itemYear == todayYear && itemDay == todayDay - 1 -> "Yesterday"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(timestampMs))
    }
}

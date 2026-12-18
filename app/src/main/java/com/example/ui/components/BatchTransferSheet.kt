package com.example.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.system.BatchItemStatus
import com.example.system.BatchTransferItem
import com.example.system.BatchTransferState
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.tabular

@Composable
fun BatchTransferBottomSheet(
    state: BatchTransferState,
    onCancelItem: (String) -> Unit,
    onCancelAll: () -> Unit,
    onRetryFailed: () -> Unit,
    onDismiss: () -> Unit
) {
    val extended = LocalExtendedColors.current
    val overallPct = (state.overallProgress * 100).toInt().coerceIn(0, 100)

    val titleText = when {
        state.isFinished -> "${state.doneCount} sent, ${state.failedCount} failed"
        state.totalCount == 1 -> "Sending 1 file"
        else -> "Sending ${state.totalCount} files"
    }

    PhoneLinkBottomSheet(onDismissRequest = onDismiss) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.headlineLarge.tabular(),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .testTag("batch_sheet_title")
            )
            if (state.isPaused) {
                StatusChip(label = "Paused", tone = ChipTone.WARNING)
            } else if (state.isFinished) {
                StatusChip(
                    label = if (state.failedCount > 0) "Partial" else "Done",
                    tone = if (state.failedCount > 0) ChipTone.WARNING else ChipTone.SUCCESS
                )
            }
        }

        if (state.isPaused) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Mac disconnected — paused until reconnect",
                style = MaterialTheme.typography.bodySmall,
                color = extended.warning
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${state.activeOrCompletedIndex} of ${state.totalCount}",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = extended.secondaryText,
                modifier = Modifier.testTag("batch_counter_text")
            )
            Text(
                text = "$overallPct%",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        PhoneLinkProgressBar(progress = state.overallProgress)

        if (state.skipped.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            val preview = state.skipped.take(3).joinToString(", ") { "${it.name} (${it.reason})" }
            val extra = if (state.skipped.size > 3) " +${state.skipped.size - 3} more" else ""
            Text(
                text = "Skipped ${state.skipped.size}: $preview$extra",
                style = MaterialTheme.typography.bodySmall,
                color = extended.warning,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        PhoneLinkCard(
            contentPadding = PaddingValues(0.dp),
            elevated = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
            ) {
                itemsIndexed(state.items, key = { _, item -> item.itemId }) { index, item ->
                    BatchTransferItemRow(
                        item = item,
                        showDivider = index < state.items.lastIndex,
                        onCancelOne = { onCancelItem(item.itemId) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (state.isActive) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SecondaryButton(
                    text = "Cancel all",
                    onClick = onCancelAll,
                    isDestructive = true,
                    modifier = Modifier.weight(1f),
                    testTag = "batch_cancel_all_button"
                )
                SecondaryButton(
                    text = "Hide",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    testTag = "batch_hide_button"
                )
            }
        } else {
            if (state.failedCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SecondaryButton(
                        text = "Close",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton(
                        text = "Retry failed (${state.failedCount})",
                        onClick = onRetryFailed,
                        modifier = Modifier.weight(1f),
                        testTag = "batch_retry_failed_button"
                    )
                }
            } else {
                PrimaryButton(
                    text = "Done",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "batch_done_button"
                )
            }
        }
    }
}

@Composable
private fun BatchTransferItemRow(
    item: BatchTransferItem,
    showDivider: Boolean,
    onCancelOne: () -> Unit
) {
    val context = LocalContext.current
    val extended = LocalExtendedColors.current
    val sizeLabel = Formatter.formatShortFileSize(context, item.sizeBytes)
    val pct = (item.progress * 100).toInt().coerceIn(0, 100)
    val speedLabel = if (item.speedBytesPerSec > 0L) {
        val kb = item.speedBytesPerSec / 1024.0
        if (kb < 1024.0) "${kb.toInt().coerceAtLeast(1)} KB/s" else String.format("%.1f MB/s", kb / 1024.0)
    } else {
        null
    }

    val (statusIcon, statusTint, statusText) = when (item.status) {
        BatchItemStatus.WAITING -> Triple(Icons.Outlined.Schedule, extended.tertiaryText, "$sizeLabel · Waiting")
        BatchItemStatus.PAUSED -> Triple(Icons.Outlined.PauseCircleOutline, extended.warning, "$sizeLabel · Paused")
        BatchItemStatus.SENDING -> {
            val sub = if (speedLabel != null) "$sizeLabel · $pct% · $speedLabel" else "$sizeLabel · $pct%"
            Triple(Icons.Outlined.Upload, MaterialTheme.colorScheme.primary, sub)
        }
        BatchItemStatus.DONE -> Triple(Icons.Outlined.CheckCircle, extended.success, "$sizeLabel · Sent")
        BatchItemStatus.FAILED -> Triple(
            Icons.Outlined.ErrorOutline,
            extended.danger,
            "$sizeLabel · ${item.errorMessage ?: "Failed"}"
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = statusIcon,
                contentDescription = item.status.name,
                tint = statusTint,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = if (item.status == BatchItemStatus.FAILED) extended.danger else extended.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.status == BatchItemStatus.SENDING) {
                    Spacer(modifier = Modifier.height(6.dp))
                    PhoneLinkProgressBar(progress = item.progress)
                }
            }
            if (item.status == BatchItemStatus.WAITING ||
                item.status == BatchItemStatus.SENDING ||
                item.status == BatchItemStatus.PAUSED
            ) {
                PhoneLinkIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = "Cancel ${item.name}",
                    onClick = onCancelOne,
                    tint = extended.secondaryText,
                    testTag = "batch_cancel_one_${item.itemId}"
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 1.dp,
                color = extended.divider,
                modifier = Modifier.padding(start = 48.dp, end = 16.dp)
            )
        }
    }
}

@Composable
fun BatchQueueSummaryCard(
    state: BatchTransferState,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.items.isEmpty()) return
    val extended = LocalExtendedColors.current
    val title = when {
        state.isPaused -> "Transfer paused (${state.activeOrCompletedIndex} of ${state.totalCount})"
        state.isActive -> "Sending ${state.activeOrCompletedIndex} of ${state.totalCount} files"
        else -> "${state.doneCount} sent, ${state.failedCount} failed"
    }
    val pct = (state.overallProgress * 100).toInt().coerceIn(0, 100)

    PhoneLinkCard(
        onClick = onOpenSheet,
        modifier = modifier.testTag("batch_summary_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.tabular(),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                val activeName = state.items.firstOrNull {
                    it.status == BatchItemStatus.SENDING || it.status == BatchItemStatus.PAUSED
                }?.name
                Text(
                    text = activeName ?: "Tap to inspect queue ($pct%)",
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            PhoneLinkTextButton(
                text = "Details",
                onClick = onOpenSheet
            )
        }
        if (state.isActive) {
            Spacer(modifier = Modifier.height(10.dp))
            PhoneLinkProgressBar(progress = state.overallProgress)
        }
    }
}

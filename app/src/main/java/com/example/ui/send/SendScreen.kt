package com.example.ui.send

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TransferRecord
import com.example.network.ConnectionState
import com.example.system.BatchTransferState
import com.example.system.ClipboardHistoryItem
import com.example.ui.components.BatchQueueSummaryCard
import com.example.ui.components.CollapsingTopBar
import com.example.ui.components.DisconnectedBanner
import com.example.ui.components.EmptyState
import com.example.ui.components.ListRow
import com.example.ui.components.PhoneLinkBottomSheet
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkTextButton
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.SecondaryButton
import com.example.ui.home.TransferListRow
import com.example.ui.theme.LocalExtendedColors
import java.text.DateFormat
import java.util.Date

private class GetMultipleMediaContents : ActivityResultContracts.GetMultipleContents() {
    override fun createIntent(context: Context, input: String): Intent {
        return super.createIntent(context, input).apply {
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        }
    }
}

@Composable
fun SendScreen(
    connectionState: ConnectionState,
    clipboardPreview: String,
    clipboardHistory: List<ClipboardHistoryItem>,
    transfers: List<TransferRecord>,
    batchTransferState: BatchTransferState = BatchTransferState(),
    onReconnect: () -> Unit,
    onRefreshClipboard: () -> Unit,
    onSendClipboard: () -> Boolean,
    onSendText: (String) -> Boolean,
    onCopyHistoryItem: (String) -> Unit,
    onSendFiles: (List<Uri>) -> Unit,
    onOpenBatchSheet: () -> Unit = {},
    onRetryTransfer: (String) -> Unit,
    onInspectTransfer: (TransferRecord) -> Unit = {}
) {
    val context = LocalContext.current
    val extended = LocalExtendedColors.current
    val listState = rememberLazyListState()
    val isConnected = connectionState is ConnectionState.Connected

    var showFilePickerSheet by remember { mutableStateOf(false) }
    var showQuickTextSheet by remember { mutableStateOf(false) }
    var customText by remember { mutableStateOf("") }
    var lastSelectedCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        onRefreshClipboard()
    }

    val handleDocumentSelection: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            lastSelectedCount = uris.size
            onSendFiles(uris)
        }
    }

    val handleMediaSelection: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            lastSelectedCount = uris.size
            onSendFiles(uris)
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = handleDocumentSelection
    )

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 100),
        onResult = handleMediaSelection
    )

    val fallbackMediaPicker = rememberLauncherForActivityResult(
        contract = GetMultipleMediaContents(),
        onResult = handleMediaSelection
    )

    val launchMediaPicker: () -> Unit = {
        if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
            try {
                mediaPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                )
            } catch (_: ActivityNotFoundException) {
                fallbackMediaPicker.launch("*/*")
            }
        } else {
            fallbackMediaPicker.launch("*/*")
        }
    }

    if (showFilePickerSheet) {
        PhoneLinkBottomSheet(onDismissRequest = { showFilePickerSheet = false }) {
            Text(
                text = "Send to Mac",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Choose what to stream in 48 KB verified chunks",
                style = MaterialTheme.typography.bodySmall,
                color = extended.secondaryText
            )
            Spacer(modifier = Modifier.height(12.dp))
            PhoneLinkCard(contentPadding = PaddingValues(0.dp), elevated = true) {
                ListRow(
                    icon = Icons.Outlined.AttachFile,
                    title = "Browse device files",
                    subtitle = "Select one or more documents, archives, or APKs",
                    showChevron = true,
                    showDivider = true,
                    onClick = {
                        showFilePickerSheet = false
                        filePicker.launch(arrayOf("*/*"))
                    }
                )
                ListRow(
                    icon = Icons.Outlined.PhotoLibrary,
                    title = "Photos and videos",
                    subtitle = "Select up to 100 original items from your gallery",
                    showChevron = true,
                    showDivider = true,
                    onClick = {
                        showFilePickerSheet = false
                        launchMediaPicker()
                    }
                )
                ListRow(
                    icon = Icons.Outlined.EditNote,
                    title = "Write a link or note",
                    subtitle = "Send text directly to your Mac clipboard",
                    showChevron = true,
                    showDivider = false,
                    onClick = {
                        showFilePickerSheet = false
                        showQuickTextSheet = true
                    }
                )
            }
        }
    }

    if (showQuickTextSheet) {
        PhoneLinkBottomSheet(onDismissRequest = { showQuickTextSheet = false }) {
            Text(
                text = "Send text to Mac",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = customText,
                onValueChange = { customText = it },
                placeholder = { Text("Paste a link or note for your Mac…") },
                maxLines = 5,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = extended.cardBorder
                ),
                shape = RoundedCornerShape(PhoneLinkTokens.FieldRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("send_quick_text_input")
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SecondaryButton(
                    text = "Cancel",
                    onClick = { showQuickTextSheet = false },
                    modifier = Modifier.weight(1f)
                )
                PrimaryButton(
                    text = "Send to Mac",
                    onClick = {
                        if (customText.isNotBlank()) {
                            val ok = onSendText(customText)
                            if (ok) {
                                customText = ""
                                showQuickTextSheet = false
                            }
                        }
                    },
                    enabled = isConnected && customText.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    testTag = "send_quick_text_button"
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CollapsingTopBar(
            title = "Send",
            listState = listState,
            subtitle = if (isConnected) "Ready to stream to your Mac" else "Connect to your Mac to send"
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth),
            contentPadding = PaddingValues(PhoneLinkTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
        ) {
            if (!isConnected) {
                item {
                    DisconnectedBanner(
                        message = "Mac not connected",
                        onReconnect = onReconnect
                    )
                }
            }

            if (batchTransferState.items.isNotEmpty()) {
                item {
                    BatchQueueSummaryCard(
                        state = batchTransferState,
                        onOpenSheet = onOpenBatchSheet
                    )
                }
            }

            // Three big action cards: Files, Photos and videos, Clipboard
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (isConnected) 1f else 0.60f),
                    verticalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
                ) {
                    val filesSubtitle = if (lastSelectedCount > 0 && batchTransferState.items.isNotEmpty()) {
                        "$lastSelectedCount selected · Pick multiple documents, archives, or APKs"
                    } else {
                        "Pick one or more documents, archives, or any files from storage"
                    }
                    SendActionCard(
                        icon = Icons.Outlined.AttachFile,
                        title = "Files",
                        subtitle = filesSubtitle,
                        actionLabel = "Choose",
                        enabled = isConnected,
                        onClick = { showFilePickerSheet = true },
                        testTag = "send_pick_file_button"
                    )

                    SendActionCard(
                        icon = Icons.Outlined.PhotoLibrary,
                        title = "Photos and videos",
                        subtitle = "Select multiple original-resolution photos or videos",
                        actionLabel = "Browse",
                        enabled = isConnected,
                        onClick = launchMediaPicker,
                        testTag = "send_pick_media_button"
                    )

                    PhoneLinkCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(PhoneLinkTokens.IconTileRadius))
                                    .background(extended.cardElevated),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentPasteGo,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Clipboard",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = clipboardPreview.ifBlank { "Clipboard empty" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extended.secondaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PrimaryButton(
                                text = "Send Clipboard",
                                onClick = { onSendClipboard() },
                                enabled = isConnected,
                                modifier = Modifier.weight(1f),
                                testTag = "send_clipboard_button"
                            )
                            SecondaryButton(
                                text = "Write Text",
                                onClick = { showQuickTextSheet = true },
                                enabled = isConnected,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(PhoneLinkTokens.FieldRadius),
                            color = extended.surfaceBase,
                            border = BorderStroke(1.dp, extended.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = null,
                                    tint = extended.secondaryText,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Android restricts background clipboard reads. Use the Quick Settings tile or Share sheet anytime.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extended.secondaryText
                                )
                            }
                        }
                    }
                }
            }

            // Recent list below
            item {
                SectionHeader(
                    title = "Recent",
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            if (transfers.isEmpty() && clipboardHistory.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Outlined.SwapVert,
                        title = "Nothing sent yet",
                        subtitle = "Choose Files, Photos and videos, or Clipboard above to send to your Mac."
                    )
                }
            } else {
                if (transfers.isNotEmpty()) {
                    item {
                        PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                            transfers.take(8).forEachIndexed { index, transfer ->
                                TransferListRow(
                                    transfer = transfer,
                                    showDivider = index < minOf(transfers.size, 8) - 1,
                                    onClick = { onInspectTransfer(transfer) },
                                    onRetry = transfer.sourceUri?.let { src -> { onRetryTransfer(src) } }
                                )
                            }
                        }
                    }
                }

                if (clipboardHistory.isNotEmpty()) {
                    item {
                        val shownClips = clipboardHistory.take(8)
                        PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                            shownClips.forEachIndexed { index, entry ->
                                val timeLabel = DateFormat.getTimeInstance(DateFormat.SHORT)
                                    .format(Date(entry.timestampMs))
                                val originLabel = if (entry.source == "mac") "From Mac" else "Sent to Mac"
                                ListRow(
                                    icon = Icons.Outlined.ContentCopy,
                                    title = entry.text,
                                    subtitle = "$originLabel · $timeLabel",
                                    showDivider = index < shownClips.lastIndex,
                                    onClick = { onCopyHistoryItem(entry.text) }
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
private fun SendActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val extended = LocalExtendedColors.current
    PhoneLinkCard(
        modifier = Modifier.testTag(testTag),
        onClick = if (enabled) onClick else null
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(PhoneLinkTokens.IconTileRadius))
                    .background(extended.cardElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            PhoneLinkTextButton(
                text = actionLabel,
                onClick = onClick,
                enabled = enabled
            )
        }
    }
}

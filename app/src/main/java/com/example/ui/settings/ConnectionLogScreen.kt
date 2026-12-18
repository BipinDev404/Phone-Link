package com.example.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.ConnectionLogEntry
import com.example.data.IpDiagnosticResult
import com.example.data.LogLevel
import com.example.data.PairingConfig
import com.example.ui.components.EmptyState
import com.example.ui.components.LocalToastController
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkIconButton
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SecondaryButton
import com.example.ui.components.ToastTone
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoTextStyle

@Composable
fun ConnectionLogScreen(
    pairingConfig: PairingConfig,
    logs: List<ConnectionLogEntry>,
    diagnosticResults: List<IpDiagnosticResult>,
    isTestingConnection: Boolean,
    onTestConnection: () -> Unit,
    onExportLogs: () -> String,
    onClearLogs: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val extended = LocalExtendedColors.current
    val toastController = LocalToastController.current
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth)
                .padding(horizontal = PhoneLinkTokens.ScreenPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PhoneLinkIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Back",
                onClick = onBack
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Connection log",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (pairingConfig.isPaired) {
                        pairingConfig.ips.joinToString(", ") { "$it:${pairingConfig.port}" }
                    } else {
                        "No paired Mac IPs configured"
                    },
                    style = MonoTextStyle,
                    color = extended.secondaryText
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth)
                .padding(horizontal = PhoneLinkTokens.ScreenPadding)
                .padding(bottom = PhoneLinkTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PrimaryButton(
                text = if (isTestingConnection) "Testing…" else "Test connection",
                onClick = onTestConnection,
                enabled = !isTestingConnection && pairingConfig.isPaired,
                icon = Icons.Outlined.NetworkCheck,
                modifier = Modifier.fillMaxWidth(),
                testTag = "test_connection_button"
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SecondaryButton(
                    text = "Copy",
                    onClick = {
                        val text = onExportLogs()
                        if (text.isNotBlank()) {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("PhoneLink Log", text))
                            toastController.show("Connection log copied", ToastTone.SUCCESS)
                        } else {
                            toastController.show("Log is empty", ToastTone.INFO)
                        }
                    },
                    icon = Icons.Outlined.ContentCopy,
                    modifier = Modifier.weight(1f),
                    testTag = "copy_log_button"
                )
                SecondaryButton(
                    text = "Clear",
                    onClick = onClearLogs,
                    icon = Icons.Outlined.DeleteOutline,
                    isDestructive = true,
                    modifier = Modifier.weight(1f),
                    testTag = "clear_log_button"
                )
            }

            if (diagnosticResults.isNotEmpty()) {
                PhoneLinkCard {
                    Text(
                        text = "Diagnostic results",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    diagnosticResults.forEachIndexed { idx, res ->
                        if (idx > 0) Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "${res.ip}:${res.port}",
                            style = MonoTextStyle,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        DiagnosticStepRow("TCP connect", res.tcpConnected)
                        DiagnosticStepRow("WebSocket open", res.webSocketOpened)
                        DiagnosticStepRow("hello_ack", res.helloAckReceived && res.helloAckOk)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = res.explanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.secondaryText
                        )
                    }
                }
            }

            if (logs.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.BugReport,
                    title = "No log entries yet",
                    subtitle = "Socket events, tried IPs, and message types appear here."
                )
            } else {
                Surface(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    shape = RoundedCornerShape(PhoneLinkTokens.CardRadius),
                    color = extended.surfaceBase,
                    border = BorderStroke(1.dp, extended.cardBorder)
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(logs, key = { it.id }) { entry ->
                            val color = when (entry.level) {
                                LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                                LogLevel.WARN -> extended.warning
                                LogLevel.ERROR -> extended.danger
                            }
                            Text(
                                text = entry.formatLine(),
                                style = MonoTextStyle,
                                color = color
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticStepRow(label: String, passed: Boolean) {
    val extended = LocalExtendedColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(vertical = 2.dp)
    ) {
        Icon(
            imageVector = if (passed) Icons.Outlined.CheckCircle else Icons.Outlined.Cancel,
            contentDescription = if (passed) "Passed" else "Failed",
            tint = if (passed) extended.success else extended.danger,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

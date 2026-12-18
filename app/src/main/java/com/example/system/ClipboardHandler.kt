package com.example.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.data.ActivityCategory
import com.example.data.ActivityRepository
import com.example.data.ConnectionLogRepository
import com.example.data.PairingStore
import com.example.network.PhoneLinkClient
import com.example.protocol.ClipboardPayload
import com.example.protocol.MessageTypes
import com.example.service.PhoneLinkService
import com.example.ui.share.ClipboardSyncActivity
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class ClipboardHistoryItem(
    val id: String,
    val text: String,
    val source: String,
    val timestampMs: Long = System.currentTimeMillis()
)

class ClipboardHandler(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val pairingStore: PairingStore,
    private val activityRepository: ActivityRepository,
    private val logRepository: ConnectionLogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clipboardManager = context.getSystemService(ClipboardManager::class.java)

    private val _currentText = MutableStateFlow("")
    val currentText: StateFlow<String> = _currentText.asStateFlow()

    private val _history = MutableStateFlow<List<ClipboardHistoryItem>>(emptyList())
    val history: StateFlow<List<ClipboardHistoryItem>> = _history.asStateFlow()

    private val seenIds = ArrayDeque<String>()
    private var lastSyncedText: String = ""
    @Volatile
    private var lastReceivedFromMac: String = ""
    private var isListening = false

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        scope.launch {
            val settings = pairingStore.settings.first()
            if (settings.autoClipboardInApp) {
                readAndSendIfChanged(force = false)
            } else {
                refreshLocalPreview()
            }
        }
    }

    fun startForegroundObserving() {
        mainHandler.post {
            if (!isListening) {
                clipboardManager?.addPrimaryClipChangedListener(listener)
                isListening = true
            }
            refreshLocalPreview()
        }
    }

    fun stopForegroundObserving() {
        mainHandler.post {
            if (isListening) {
                clipboardManager?.removePrimaryClipChangedListener(listener)
                isListening = false
            }
        }
    }

    fun refreshLocalPreview(): String {
        val text = readClipboardTextSync()
        _currentText.value = text
        return text
    }

    fun onIncomingClipboardFromMac(text: String, source: String = "mac", id: String = "") {
        if (text.isEmpty()) return
        if (source.equals("phone", ignoreCase = true)) {
            logRepository.info("CLIP", "Ignoring phone-sourced clipboard echo (id=$id)")
            return
        }
        if (id.isNotBlank() && !markIdIfNew(id)) {
            logRepository.info("CLIP", "Ignoring duplicate clipboard id=$id")
            return
        }

        val entryId = id.ifBlank { UUID.randomUUID().toString() }
        lastReceivedFromMac = text
        lastSyncedText = text
        _currentText.value = text
        recordHistory(entryId, text, source = "mac")

        mainHandler.post {
            runCatching {
                clipboardManager?.setPrimaryClip(ClipData.newPlainText("PhoneLink", text))
            }.onFailure { err ->
                logRepository.error("CLIP", "Background setPrimaryClip failed: ${err.message}")
            }
        }
        showClipboardNotification(text)
        logRepository.info("CLIP", "applied clipboard from Mac (${text.length} chars, id=$entryId)")
        activityRepository.log(
            ActivityCategory.SYNC,
            "Clipboard from Mac",
            text.take(80)
        )
    }

    fun applyTextFromForeground(text: String, cancelNotification: Boolean = true) {
        if (text.isEmpty()) return
        lastReceivedFromMac = text
        lastSyncedText = text
        _currentText.value = text
        clipboardManager?.setPrimaryClip(ClipData.newPlainText("PhoneLink", text))
        if (cancelNotification) {
            context.getSystemService(NotificationManager::class.java)?.cancel(CLIPBOARD_NOTIF_ID)
        }
        logRepository.info("CLIP", "Copied clipboard in foreground (${text.length} chars)")
    }

    fun sendTextToMac(text: String, sourceLabel: String = "Clipboard sent to Mac"): Boolean {
        if (text.isBlank()) {
            logRepository.warn("CLIP", "Clipboard send skipped: text is empty")
            return false
        }
        val id = UUID.randomUUID().toString()
        markIdIfNew(id)
        lastSyncedText = text
        _currentText.value = text

        val sent = client.send(
            MessageTypes.CLIPBOARD,
            ClipboardPayload(text = text, source = "phone", id = id)
        )
        if (sent) {
            recordHistory(id, text, source = "phone")
            logRepository.info("CLIP", "sent clipboard (${text.length} chars, id=$id)")
            activityRepository.log(
                ActivityCategory.SYNC,
                sourceLabel,
                text.take(80)
            )
        } else {
            logRepository.error("CLIP", "clipboard send failed: webSocket.send returned false")
        }
        return sent
    }

    fun readAndSendIfChanged(force: Boolean): Boolean {
        val text = readClipboardTextSync()
        _currentText.value = text
        if (text.isBlank()) {
            if (force) logRepository.warn("CLIP", "Clipboard is empty or blocked in background")
            return false
        }
        if (!force && (text == lastSyncedText || text == lastReceivedFromMac)) {
            return false
        }
        return sendTextToMac(text)
    }

    @Synchronized
    private fun markIdIfNew(id: String): Boolean {
        if (id in seenIds) return false
        seenIds.addLast(id)
        if (seenIds.size > MAX_SEEN_IDS) {
            seenIds.removeFirst()
        }
        return true
    }

    private fun recordHistory(id: String, text: String, source: String) {
        val item = ClipboardHistoryItem(id = id, text = text, source = source)
        _history.value = (listOf(item) + _history.value.filterNot { it.id == id }).take(MAX_HISTORY_ITEMS)
    }

    fun dismissHistoryItem(id: String) {
        _history.value = _history.value.filterNot { it.id == id }
    }

    private fun showClipboardNotification(text: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            PhoneLinkService.CHANNEL_ALERTS,
            context.getString(R.string.notification_channel_alerts),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_channel_alerts_desc)
        }
        manager.createNotificationChannel(channel)

        val copyIntent = Intent(context, ClipboardSyncActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ClipboardSyncActivity.EXTRA_COPY_TEXT, text)
        }
        val copyPendingIntent = PendingIntent.getActivity(
            context,
            CLIPBOARD_NOTIF_ID,
            copyIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif = NotificationCompat.Builder(context, PhoneLinkService.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_phonelink)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle(context.getString(R.string.clipboard_notif_title))
            .setContentText(text.take(140))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(500)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(copyPendingIntent)
            .addAction(0, context.getString(R.string.action_copy), copyPendingIntent)
            .build()

        manager.notify(CLIPBOARD_NOTIF_ID, notif)
    }

    private fun readClipboardTextSync(): String {
        return runCatching {
            val clip = clipboardManager?.primaryClip ?: return ""
            if (clip.itemCount <= 0) return ""
            clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        }.getOrDefault("")
    }

    companion object {
        const val CHANNEL_CLIPBOARD = "phonelink_clipboard"
        const val CLIPBOARD_NOTIF_ID = 1003
        private const val MAX_SEEN_IDS = 128
        private const val MAX_HISTORY_ITEMS = 25
    }
}

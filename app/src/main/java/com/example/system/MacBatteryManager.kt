package com.example.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ConnectionLogRepository
import com.example.data.PairingStore
import com.example.protocol.MacBatteryPayload
import com.example.service.PhoneLinkService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class MacBatteryState(
    val level: Int? = null,
    val charging: Boolean = false,
    val pluggedIn: Boolean = false,
    val timeRemainingMinutes: Int? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

class MacBatteryManager(
    private val context: Context,
    private val pairingStore: PairingStore,
    private val logRepository: ConnectionLogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<MacBatteryState?>(null)
    val state: StateFlow<MacBatteryState?> = _state.asStateFlow()

    @Volatile
    private var lowBatteryWarned = false

    fun onMacBattery(payload: MacBatteryPayload) {
        val normalizedLevel = payload.level?.coerceIn(0, 100)
        val label = normalizedLevel?.let { "$it%" } ?: "unknown"
        logRepository.info("BATT", "received mac_battery $label")

        val updated = MacBatteryState(
            level = normalizedLevel,
            charging = payload.charging,
            pluggedIn = payload.pluggedIn,
            timeRemainingMinutes = payload.timeRemainingMinutes,
            updatedAtMs = System.currentTimeMillis()
        )
        _state.value = updated

        scope.launch {
            val warnEnabled = pairingStore.settings.first().warnMacBatteryLow
            if (!warnEnabled) {
                lowBatteryWarned = false
                return@launch
            }
            if (normalizedLevel != null &&
                normalizedLevel <= LOW_BATTERY_THRESHOLD &&
                !updated.charging &&
                !updated.pluggedIn
            ) {
                if (!lowBatteryWarned) {
                    lowBatteryWarned = true
                    showLowBatteryNotification(normalizedLevel)
                }
            } else if (normalizedLevel == null || normalizedLevel > 20 || updated.charging || updated.pluggedIn) {
                lowBatteryWarned = false
            }
        }
    }

    private fun showLowBatteryNotification(level: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            PhoneLinkService.CHANNEL_ALERTS,
            context.getString(R.string.notification_channel_alerts),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_channel_alerts_desc)
        }
        manager.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            context,
            MAC_BATTERY_NOTIF_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif = NotificationCompat.Builder(context, PhoneLinkService.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_phonelink)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle(context.getString(R.string.mac_battery_low_title, level))
            .setContentText(context.getString(R.string.mac_battery_low_body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .build()

        manager.notify(MAC_BATTERY_NOTIF_ID, notif)
        logRepository.warn("BATT", "Posted low MacBook battery notification ($level%)")
    }

    companion object {
        const val LOW_BATTERY_THRESHOLD = 15
        const val MAC_BATTERY_NOTIF_ID = 1004
    }
}

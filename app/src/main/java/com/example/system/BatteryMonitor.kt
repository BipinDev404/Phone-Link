package com.example.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.example.data.ActivityCategory
import com.example.data.ActivityRepository
import com.example.data.PairingStore
import com.example.network.PhoneLinkClient
import com.example.protocol.BatteryPayload
import com.example.protocol.MessageTypes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BatteryMonitor(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val pairingStore: PairingStore,
    private val activityRepository: ActivityRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _batteryState = MutableStateFlow(readBattery())
    val batteryState: StateFlow<BatteryPayload> = _batteryState.asStateFlow()

    private var registered = false
    private var lastSent: BatteryPayload? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                val updated = extractFromIntent(intent)
                _batteryState.value = updated
                if (updated != lastSent) {
                    scope.launch { sendIfEnabled(updated, logActivity = false) }
                }
            }
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val sticky = context.registerReceiver(receiver, filter)
        registered = true
        sticky?.let {
            _batteryState.value = extractFromIntent(it)
        }
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }

    fun sendCurrentBattery() {
        val current = readBattery()
        _batteryState.value = current
        scope.launch { sendIfEnabled(current, logActivity = false) }
    }

    private suspend fun sendIfEnabled(payload: BatteryPayload, logActivity: Boolean) {
        val settings = pairingStore.settings.first()
        if (!settings.batterySyncEnabled) return
        if (client.send(MessageTypes.BATTERY, payload)) {
            lastSent = payload
            if (logActivity) {
                activityRepository.log(
                    ActivityCategory.SYNC,
                    "Battery synced",
                    "${payload.level}%${if (payload.charging) " (Charging)" else ""}"
                )
            }
        }
    }

    private fun readBattery(): BatteryPayload {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return if (sticky != null) extractFromIntent(sticky) else BatteryPayload(100, false)
    }

    private fun extractFromIntent(intent: Intent): BatteryPayload {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return BatteryPayload(level = pct, charging = charging)
    }
}

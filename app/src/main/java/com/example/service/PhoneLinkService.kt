package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.PhoneLinkApplication
import com.example.R
import com.example.network.ConnectionState
import com.example.protocol.BatteryPayload
import com.example.system.BatchItemStatus
import com.example.system.BatchTransferState
import com.example.system.MacBatteryState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PhoneLinkService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var batteryTickerJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var transferWakeLock: PowerManager.WakeLock? = null
    private var lastBatchIdNotified: String = ""

    private val container by lazy { (applicationContext as PhoneLinkApplication).container }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        startForegroundSafely(ConnectionState.Idle(isPaired = false))

        container.batteryMonitor.start()
        container.callHandler.start()
        container.messageRouter.start()

        registerNetworkObserver()

        serviceScope.launch {
            combine(
                container.pairingStore.pairingConfig,
                container.pairingStore.settings
            ) { config, settings ->
                config to settings
            }.collect { (config, settings) ->
                container.phoneLinkClient.updateConfig(config, settings.autoReconnect)
            }
        }

        serviceScope.launch {
            var wasConnected = false
            container.phoneLinkClient.connectionState.collect { state ->
                if (state is ConnectionState.Connected) {
                    if (!wasConnected) {
                        wasConnected = true
                        startBatteryTicker()
                        container.batteryMonitor.sendCurrentBattery()
                        runCatching { container.mediaStreamServer.start() }
                        PhoneLinkNotificationListener.ensureBound(this@PhoneLinkService)
                        PhoneLinkNotificationListener.getInstance()?.sendActiveNotificationsInitial()
                    }
                } else {
                    if (wasConnected) {
                        wasConnected = false
                    }
                    batteryTickerJob?.cancel()
                    container.mediaStreamServer.stop()
                }
            }
        }

        serviceScope.launch {
            combine(
                container.phoneLinkClient.connectionState,
                container.batteryMonitor.batteryState,
                container.macBatteryManager.state
            ) { state, phoneBattery, macBattery ->
                Triple(state, phoneBattery, macBattery)
            }.collect { (state, phoneBattery, macBattery) ->
                updateNotification(state, phoneBattery, macBattery)
            }
        }

        serviceScope.launch {
            container.fileTransferManager.batchState.collect { batch ->
                updateBatchTransferExecutionState(batch)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                container.phoneLinkClient.disconnect(manual = true)
            }
            ACTION_CONNECT -> {
                container.phoneLinkClient.connectNow()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releaseTransferWakeLock()
        unregisterNetworkObserver()
        batteryTickerJob?.cancel()
        container.mediaStreamServer.stop()
        container.batteryMonitor.stop()
        container.callHandler.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun updateBatchTransferExecutionState(batch: BatchTransferState) {
        if (batch.isActive && !batch.isPaused) {
            acquireTransferWakeLock()
        } else {
            releaseTransferWakeLock()
        }
        updateBatchProgressNotification(batch)
    }

    private fun acquireTransferWakeLock() {
        val wl = transferWakeLock ?: getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneLink:FileTransferWakeLock")
            ?.also {
                it.setReferenceCounted(false)
                transferWakeLock = it
            }
        if (wl != null && !wl.isHeld) {
            runCatching { wl.acquire(30 * 60 * 1000L) }
        }
    }

    private fun releaseTransferWakeLock() {
        transferWakeLock?.let { wl ->
            if (wl.isHeld) {
                runCatching { wl.release() }
            }
        }
    }

    private fun updateBatchProgressNotification(batch: BatchTransferState) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (batch.items.isEmpty()) {
            if (lastBatchIdNotified.isNotEmpty()) {
                lastBatchIdNotified = ""
                manager.cancel(NOTIFICATION_ID_BATCH)
            }
            return
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        if (batch.isActive) {
            lastBatchIdNotified = batch.batchId
            val currentItem = batch.items.firstOrNull {
                it.status == BatchItemStatus.SENDING || it.status == BatchItemStatus.PAUSED
            }
            val title = if (batch.isPaused) {
                getString(R.string.sending_batch_paused_title)
            } else {
                getString(R.string.sending_batch_notif_title, batch.activeOrCompletedIndex, batch.totalCount)
            }
            val pct = (batch.overallProgress * 100).toInt().coerceIn(0, 100)
            val detail = currentItem?.name ?: "${batch.waitingCount} waiting"

            val notif = NotificationCompat.Builder(this, CHANNEL_TRANSFERS)
                .setSmallIcon(R.drawable.ic_stat_phonelink)
                .setColor(0xFF0A84FF.toInt())
                .setContentTitle(title)
                .setContentText(detail)
                .setProgress(100, pct, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(openAppIntent)
                .build()
            manager.notify(NOTIFICATION_ID_BATCH, notif)
        } else if (batch.isFinished && lastBatchIdNotified == batch.batchId) {
            lastBatchIdNotified = ""
            val summary = getString(R.string.sending_batch_done_title, batch.doneCount, batch.failedCount)
            val notif = NotificationCompat.Builder(this, CHANNEL_TRANSFERS)
                .setSmallIcon(R.drawable.ic_stat_phonelink)
                .setColor(0xFF0A84FF.toInt())
                .setContentTitle(summary)
                .setContentText("${batch.totalCount} files processed")
                .setAutoCancel(true)
                .setContentIntent(openAppIntent)
                .build()
            manager.notify(NOTIFICATION_ID_BATCH, notif)
        }
    }

    private fun startBatteryTicker() {
        batteryTickerJob?.cancel()
        batteryTickerJob = serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(60_000L)
                container.batteryMonitor.sendCurrentBattery()
            }
        }
    }

    private fun registerNetworkObserver() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                container.phoneLinkClient.onNetworkAvailable()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                container.phoneLinkClient.onNetworkAvailable()
            }
        }
        networkCallback = callback
        runCatching { cm.registerNetworkCallback(request, callback) }
    }

    private fun unregisterNetworkObserver() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        networkCallback?.let { cb ->
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val connectionChannel = NotificationChannel(
            CHANNEL_STATUS,
            getString(R.string.notification_channel_status),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_status_desc)
            setShowBadge(false)
        }
        val transfersChannel = NotificationChannel(
            CHANNEL_TRANSFERS,
            getString(R.string.notification_channel_transfers),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_channel_transfers_desc)
        }
        val mirroringChannel = NotificationChannel(
            CHANNEL_MIRRORING,
            getString(R.string.notification_channel_mirroring),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_mirroring_desc)
            setShowBadge(false)
        }
        val alertsChannel = NotificationChannel(
            CHANNEL_ALERTS,
            getString(R.string.notification_channel_alerts),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.notification_channel_alerts_desc)
            enableVibration(true)
        }
        manager.createNotificationChannels(
            listOf(connectionChannel, transfersChannel, mirroringChannel, alertsChannel)
        )
    }

    private fun startForegroundSafely(state: ConnectionState) {
        val notification = buildNotification(state, null, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(
        state: ConnectionState,
        phoneBattery: BatteryPayload? = null,
        macBattery: MacBatteryState? = null
    ) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(state, phoneBattery, macBattery))
    }

    private fun buildNotification(
        state: ConnectionState,
        phoneBattery: BatteryPayload?,
        macBattery: MacBatteryState?
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PhoneLinkService::class.java).apply {
                action = ACTION_DISCONNECT
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val connectIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, PhoneLinkService::class.java).apply {
                action = ACTION_CONNECT
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val titleText = when (state) {
            is ConnectionState.Connected -> getString(R.string.notif_connected_to, state.macName)
            else -> getString(R.string.app_name)
        }

        val statusText = when (state) {
            is ConnectionState.Connected -> {
                val phoneText = phoneBattery?.let { "${it.level}%" } ?: "--"
                val macText = macBattery?.level?.let { "$it%" } ?: "--"
                getString(R.string.notif_battery_summary, phoneText, macText)
            }
            is ConnectionState.Connecting -> getString(R.string.notif_connecting_ip, state.ip)
            is ConnectionState.SocketOpen -> getString(R.string.notif_connecting_ip, state.ip)
            is ConnectionState.Handshaking -> getString(R.string.notif_handshaking)
            is ConnectionState.Failed -> if (state.retryInSeconds != null) {
                getString(R.string.notif_reconnecting, state.retryInSeconds)
            } else {
                state.reason
            }
            is ConnectionState.Idle -> if (state.isPaired) {
                getString(R.string.notif_disconnected)
            } else {
                getString(R.string.notif_not_paired)
            }
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_phonelink)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle(titleText)
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (state is ConnectionState.Connected ||
            state is ConnectionState.Connecting ||
            state is ConnectionState.SocketOpen ||
            state is ConnectionState.Handshaking ||
            (state is ConnectionState.Failed && state.retryInSeconds != null)
        ) {
            builder.addAction(0, getString(R.string.action_disconnect), disconnectIntent)
        } else if (state is ConnectionState.Idle && state.isPaired || state is ConnectionState.Failed) {
            builder.addAction(0, getString(R.string.action_connect), connectIntent)
        }

        return builder.build()
    }

    companion object {
        const val CHANNEL_STATUS = "phonelink_status"
        const val CHANNEL_TRANSFERS = "phonelink_transfers"
        const val CHANNEL_MIRRORING = "phonelink_mirroring"
        const val CHANNEL_ALERTS = "phonelink_alerts"
        const val CHANNEL_FIND_PHONE = CHANNEL_ALERTS
        const val NOTIFICATION_ID = 1001
        const val NOTIFICATION_ID_BATCH = 1002
        const val ACTION_CONNECT = "com.example.action.CONNECT"
        const val ACTION_DISCONNECT = "com.example.action.DISCONNECT"

        fun start(context: Context, action: String? = null) {
            val intent = Intent(context, PhoneLinkService::class.java).apply {
                this.action = action
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}

package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import com.example.PhoneLinkApplication
import com.example.data.ActivityCategory
import com.example.data.AppSettings
import com.example.protocol.MessageTypes
import com.example.protocol.NotificationPayload
import com.example.protocol.NotificationRemovedPayload
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class PhoneLinkNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class ReplyAction(
        val pendingIntent: PendingIntent,
        val remoteInputs: Array<android.app.RemoteInput>
    )

    private val replyActions = ConcurrentHashMap<String, ReplyAction>()
    private val forwardedKeys = ConcurrentHashMap.newKeySet<String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        val app = applicationContext as? PhoneLinkApplication
        app?.container?.connectionLogRepository?.info("NOTIF", "Notification listener connected")
        sendActiveNotificationsInitial()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        instanceRef = null
        val app = applicationContext as? PhoneLinkApplication
        app?.container?.connectionLogRepository?.warn("NOTIF", "Notification listener disconnected; requesting rebind")
        runCatching {
            requestRebind(ComponentName(this, PhoneLinkNotificationListener::class.java))
        }
    }

    override fun onDestroy() {
        instanceRef = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!shouldForward(sbn)) return

        val appContext = applicationContext as? PhoneLinkApplication ?: return
        val container = appContext.container

        scope.launch {
            val settings = container.pairingStore.settings.first()
            val payload = buildPayload(sbn, settings, isInitial = false) ?: return@launch
            if (container.phoneLinkClient.send(MessageTypes.NOTIFICATION, payload)) {
                forwardedKeys.add(sbn.key)
                container.connectionLogRepository.info("NOTIF", "Forwarded notification from ${payload.app}")
                container.activityRepository.log(
                    ActivityCategory.MESSAGES,
                    payload.app,
                    "${payload.title}: ${payload.text}".take(80)
                )
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        replyActions.remove(sbn.key)
        if (!forwardedKeys.remove(sbn.key) && sbn.packageName == packageName) return
        val appContext = applicationContext as? PhoneLinkApplication ?: return
        val sent = appContext.container.phoneLinkClient.send(
            MessageTypes.NOTIFICATION_REMOVED,
            NotificationRemovedPayload(key = sbn.key)
        )
        if (sent) {
            appContext.container.connectionLogRepository.info("NOTIF", "Sent notification_removed key=${sbn.key}")
        }
    }

    fun sendActiveNotificationsInitial() {
        val appContext = applicationContext as? PhoneLinkApplication ?: return
        val container = appContext.container
        scope.launch {
            val settings = container.pairingStore.settings.first()
            if (!settings.notificationsEnabled) return@launch
            val active = runCatching { activeNotifications }.getOrNull() ?: return@launch
            var sentCount = 0
            for (sbn in active) {
                if (!shouldForward(sbn)) continue
                val payload = buildPayload(sbn, settings, isInitial = true) ?: continue
                if (container.phoneLinkClient.send(MessageTypes.NOTIFICATION, payload)) {
                    forwardedKeys.add(sbn.key)
                    sentCount++
                }
            }
            container.connectionLogRepository.info("NOTIF", "Sent $sentCount initial active notifications")
        }
    }

    fun dismissByKey(key: String) {
        runCatching { cancelNotification(key) }
            .onFailure { err ->
                (applicationContext as? PhoneLinkApplication)?.container?.connectionLogRepository
                    ?.warn("NOTIF", "dismissByKey failed: ${err.message}")
            }
        replyActions.remove(key)
        forwardedKeys.remove(key)
    }

    fun replyByKey(key: String, replyText: String): Boolean {
        val action = replyActions[key] ?: return false
        return runCatching {
            val fillInIntent = Intent()
            val results = Bundle()
            action.remoteInputs.forEach { remoteInput ->
                results.putCharSequence(remoteInput.resultKey, replyText)
            }
            android.app.RemoteInput.addResultsToIntent(action.remoteInputs, fillInIntent, results)
            action.pendingIntent.send(this, 0, fillInIntent)
            (applicationContext as? PhoneLinkApplication)?.container?.connectionLogRepository
                ?.info("NOTIF", "Replied to notification key=$key")
            true
        }.onFailure { err ->
            (applicationContext as? PhoneLinkApplication)?.container?.connectionLogRepository
                ?.error("NOTIF", "replyByKey failed: ${err.message}")
        }.getOrDefault(false)
    }

    private fun shouldForward(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification ?: return false
        if (sbn.packageName == packageName) return false
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return false
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return false
        if (notification.category == Notification.CATEGORY_TRANSPORT) return false
        if (notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true) return false
        return true
    }

    private fun buildPayload(
        sbn: StatusBarNotification,
        settings: AppSettings,
        isInitial: Boolean
    ): NotificationPayload? {
        if (!settings.notificationsEnabled) return null
        if (sbn.packageName in settings.disabledNotificationPackages) return null

        val notification = sbn.notification ?: return null
        val extras = notification.extras ?: Bundle()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }
        val resolvedText = shortText.ifBlank { bigText.orEmpty() }
        if (title.isBlank() && resolvedText.isBlank()) return null

        val replyAction = findReplyAction(notification)
        if (replyAction != null) {
            replyActions[sbn.key] = replyAction
        } else {
            replyActions.remove(sbn.key)
        }

        val appName = resolveAppName(sbn.packageName)
        val iconBase64 = encodeAppIconBase64(sbn.packageName)
        return NotificationPayload(
            key = sbn.key,
            app = appName,
            packageName = sbn.packageName,
            title = title.ifBlank { appName },
            text = resolvedText,
            bigText = bigText,
            time = sbn.postTime / 1000L,
            iconBase64 = iconBase64,
            canReply = replyAction != null,
            isInitial = isInitial
        )
    }

    private fun findReplyAction(notification: Notification): ReplyAction? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs
            if (!inputs.isNullOrEmpty() && action.actionIntent != null) {
                return ReplyAction(action.actionIntent, inputs)
            }
        }
        return null
    }

    private fun resolveAppName(pkg: String): String {
        return runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)
    }

    private fun encodeAppIconBase64(pkg: String): String? {
        return runCatching {
            val drawable = packageManager.getApplicationIcon(pkg)
            val bitmap = drawableToBitmap(drawable, ICON_SIZE_PX)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap
    }

    companion object {
        private const val ICON_SIZE_PX = 96

        @Volatile
        private var instanceRef: WeakReference<PhoneLinkNotificationListener>? = null

        fun getInstance(): PhoneLinkNotificationListener? = instanceRef?.get()

        fun isAccessEnabled(context: Context): Boolean {
            val flatComponent = ComponentName(context, PhoneLinkNotificationListener::class.java).flattenToString()
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            return enabledListeners.split(":").any {
                it.equals(flatComponent, ignoreCase = true) ||
                    it.contains(PhoneLinkNotificationListener::class.java.simpleName)
            }
        }

        fun ensureBound(context: Context) {
            if (getInstance() == null && isAccessEnabled(context)) {
                runCatching {
                    requestRebind(ComponentName(context, PhoneLinkNotificationListener::class.java))
                }
            }
        }
    }
}

package com.example.system

import com.example.data.ConnectionLogRepository
import com.example.network.PhoneLinkClient
import com.example.protocol.IncomingMessage
import com.example.protocol.MessageTypes
import com.example.protocol.PermissionMissingPayload
import com.example.service.PhoneLinkNotificationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MessageRouter(
    private val client: PhoneLinkClient,
    private val logRepository: ConnectionLogRepository,
    private val smsHandler: SmsHandler,
    private val contactsHandler: ContactsHandler,
    private val callHandler: CallHandler,
    private val clipboardHandler: ClipboardHandler,
    private val fileTransferManager: FileTransferManager,
    private val galleryHandler: GalleryHandler,
    private val findPhoneManager: FindPhoneManager,
    private val macBatteryManager: MacBatteryManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            client.incomingMessages.collect { msg ->
                try {
                    logRepository.info("ROUTER", "received ${msg.envelope.type}")
                    dispatch(msg)
                } catch (t: Throwable) {
                    logRepository.error(
                        "ROUTER",
                        "Exception handling ${msg.envelope.type}: ${t.message ?: t.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    private fun dispatch(msg: IncomingMessage) {
        when (msg) {
            is IncomingMessage.HelloAck,
            is IncomingMessage.Ping,
            is IncomingMessage.Pong -> Unit

            is IncomingMessage.FindPhone -> {
                findPhoneManager.setRinging(msg.payload.on, sendAck = true)
            }

            is IncomingMessage.Clipboard -> {
                clipboardHandler.onIncomingClipboardFromMac(
                    text = msg.payload.text,
                    source = msg.payload.source,
                    id = msg.payload.id
                )
            }

            is IncomingMessage.FileOffer -> {
                fileTransferManager.onFileOffer(msg.payload)
            }

            is IncomingMessage.FileAccept -> {
                fileTransferManager.onFileAccept(msg.payload)
            }

            is IncomingMessage.FileChunk -> {
                fileTransferManager.onFileChunk(msg.payload)
            }

            is IncomingMessage.FileAck -> {
                fileTransferManager.onFileAck(msg.payload)
            }

            is IncomingMessage.FileDone -> {
                fileTransferManager.onFileDone(msg.payload)
            }

            is IncomingMessage.FileResult -> {
                fileTransferManager.onFileResult(msg.payload)
            }

            is IncomingMessage.SmsRequest -> {
                scope.launch {
                    runCatching { smsHandler.handleSmsRequest(msg.payload.threadId) }
                        .onFailure { logRepository.error("ROUTER", "sms_request failed: ${it.message}") }
                }
            }

            is IncomingMessage.SmsSend -> {
                scope.launch {
                    runCatching { smsHandler.handleSmsSend(msg.payload) }
                        .onFailure { logRepository.error("ROUTER", "sms_send failed: ${it.message}") }
                }
            }

            is IncomingMessage.ContactsRequest -> {
                scope.launch {
                    runCatching { contactsHandler.handleContactsRequest(msg.payload.offset, msg.payload.limit) }
                        .onFailure { logRepository.error("ROUTER", "contacts_request failed: ${it.message}") }
                }
            }

            is IncomingMessage.GalleryRequest -> {
                scope.launch {
                    runCatching { galleryHandler.handleGalleryRequest(msg.payload.offset, msg.payload.limit) }
                        .onFailure { logRepository.error("ROUTER", "gallery_request failed: ${it.message}") }
                }
            }

            is IncomingMessage.GalleryPreview -> {
                scope.launch {
                    runCatching { galleryHandler.handleGalleryPreview(msg.payload.id) }
                        .onFailure { logRepository.error("ROUTER", "gallery_preview failed: ${it.message}") }
                }
            }

            is IncomingMessage.GalleryDownload -> {
                scope.launch {
                    runCatching { galleryHandler.handleGalleryDownload(msg.payload.id) }
                        .onFailure { logRepository.error("ROUTER", "gallery_download failed: ${it.message}") }
                }
            }

            is IncomingMessage.GalleryStreamRequest -> {
                scope.launch {
                    runCatching { galleryHandler.handleGalleryStreamRequest(msg.payload.id) }
                        .onFailure { logRepository.error("ROUTER", "gallery_stream_request failed: ${it.message}") }
                }
            }

            is IncomingMessage.MacBattery -> {
                macBatteryManager.onMacBattery(msg.payload)
            }

            is IncomingMessage.CallAction -> {
                callHandler.handleCallAction(msg.payload)
            }

            is IncomingMessage.NotificationDismiss -> {
                val listener = PhoneLinkNotificationListener.getInstance()
                if (listener == null) {
                    sendNotificationListenerMissing(MessageTypes.NOTIFICATION_DISMISS)
                } else {
                    listener.dismissByKey(msg.payload.key)
                }
            }

            is IncomingMessage.NotificationReply -> {
                val listener = PhoneLinkNotificationListener.getInstance()
                if (listener == null) {
                    sendNotificationListenerMissing(MessageTypes.NOTIFICATION_REPLY)
                } else {
                    listener.replyByKey(msg.payload.key, msg.payload.text)
                }
            }

            is IncomingMessage.Unknown -> {
                logRepository.warn("ROUTER", "Ignoring unknown type '${msg.envelope.type}'")
            }
        }
    }

    private fun sendNotificationListenerMissing(requestType: String) {
        logRepository.warn("ROUTER", "Notification listener not active; sending permission_missing")
        client.send(
            MessageTypes.PERMISSION_MISSING,
            PermissionMissingPayload(
                requestType = requestType,
                permission = "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                message = "Notification access is not enabled for PhoneLink."
            )
        )
    }
}

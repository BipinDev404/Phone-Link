package com.example.protocol

import java.util.UUID
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

@OptIn(ExperimentalSerializationApi::class)
val protocolJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

object MessageTypes {
    const val HELLO = "hello"
    const val HELLO_ACK = "hello_ack"
    const val PING = "ping"
    const val PONG = "pong"
    const val BATTERY = "battery"
    const val NOTIFICATION = "notification"
    const val NOTIFICATION_REMOVED = "notification_removed"
    const val NOTIFICATION_DISMISS = "notification_dismiss"
    const val NOTIFICATION_REPLY = "notification_reply"
    const val SMS_REQUEST = "sms_request"
    const val SMS_THREADS = "sms_threads"
    const val SMS_MESSAGES = "sms_messages"
    const val SMS_SEND = "sms_send"
    const val SMS_RECEIVED = "sms_received"
    const val CONTACTS_REQUEST = "contacts_request"
    const val CONTACTS_LIST = "contacts_list"
    const val CALL_STATE = "call_state"
    const val CALL_ACTION = "call_action"
    const val CALL_ACTION_RESULT = "call_action_result"
    const val CLIPBOARD = "clipboard"
    const val FILE_OFFER = "file_offer"
    const val FILE_ACCEPT = "file_accept"
    const val FILE_CHUNK = "file_chunk"
    const val FILE_ACK = "file_ack"
    const val FILE_DONE = "file_done"
    const val FILE_RESULT = "file_result"
    const val GALLERY_REQUEST = "gallery_request"
    const val GALLERY_LIST = "gallery_list"
    const val GALLERY_PREVIEW = "gallery_preview"
    const val GALLERY_DOWNLOAD = "gallery_download"
    const val GALLERY_STREAM_REQUEST = "gallery_stream_request"
    const val GALLERY_STREAM_INFO = "gallery_stream_info"
    const val MAC_BATTERY = "mac_battery"
    const val FIND_PHONE = "find_phone"
    const val FIND_PHONE_ACK = "find_phone_ack"
    const val PERMISSION_MISSING = "permission_missing"
}

@Serializable
data class ProtocolEnvelope(
    val v: Int = 1,
    val id: String = UUID.randomUUID().toString(),
    val type: String,
    val ts: Long = System.currentTimeMillis() / 1000L,
    val payload: JsonObject = buildJsonObject {}
)

@Serializable
data class QrPairingPayload(
    val v: Int = 1,
    val name: String = "Mac",
    val port: Int = 8080,
    val token: String = "",
    val ips: List<String> = emptyList()
)

@Serializable
data class HelloPayload(
    val token: String,
    val deviceName: String,
    val model: String,
    val androidVersion: String,
    val appVersion: String = "1"
)

@Serializable
data class HelloAckPayload(
    val ok: Boolean,
    val macName: String? = null,
    val reason: String? = null
)

@Serializable
data class BatteryPayload(
    val level: Int,
    val charging: Boolean
)

@Serializable
data class NotificationPayload(
    val key: String,
    val app: String,
    @SerialName("package") val packageName: String,
    val title: String,
    val text: String,
    val bigText: String? = null,
    val time: Long,
    val iconBase64: String? = null,
    val canReply: Boolean = false,
    val isInitial: Boolean = false
)

@Serializable
data class NotificationRemovedPayload(
    val key: String
)

@Serializable
data class NotificationDismissPayload(
    val key: String
)

@Serializable
data class NotificationReplyPayload(
    val key: String,
    val text: String
)

@Serializable
data class SmsRequestPayload(
    val threadId: Long? = null
)

@Serializable
data class SmsThreadItem(
    val threadId: Long,
    val address: String,
    val name: String? = null,
    val snippet: String,
    val timestamp: Long,
    val unreadCount: Int = 0
)

@Serializable
data class SmsThreadsPayload(
    val threads: List<SmsThreadItem>
)

@Serializable
data class SmsMessageItem(
    val id: Long,
    val threadId: Long,
    val address: String,
    val name: String? = null,
    val body: String,
    val timestamp: Long,
    val type: Int,
    val read: Boolean
)

@Serializable
data class SmsMessagesPayload(
    val threadId: Long,
    val messages: List<SmsMessageItem>
)

@Serializable
data class SmsSendPayload(
    val address: String,
    val body: String
)

@Serializable
data class SmsReceivedPayload(
    val address: String,
    val name: String? = null,
    val body: String,
    val timestamp: Long,
    val threadId: Long? = null
)

@Serializable
data class ContactsRequestPayload(
    val offset: Int = 0,
    val limit: Int = 100
)

@Serializable
data class ContactItem(
    val id: Long,
    val name: String,
    val numbers: List<String>
)

@Serializable
data class ContactsListPayload(
    val contacts: List<ContactItem>,
    val offset: Int,
    val limit: Int,
    val total: Int,
    val hasMore: Boolean
)

@Serializable
data class CallStatePayload(
    val state: String,
    val number: String,
    val name: String? = null,
    val direction: String = "incoming"
)

@Serializable
data class CallActionPayload(
    val action: String,
    val number: String? = null
)

@Serializable
data class CallActionResultPayload(
    val action: String,
    val ok: Boolean,
    val reason: String? = null
)

@Serializable
data class ClipboardPayload(
    val text: String,
    val source: String = "phone",
    val id: String = UUID.randomUUID().toString()
)

@Serializable
data class FileOfferPayload(
    val transferId: String,
    val name: String,
    val size: Long,
    val mime: String,
    val chunkSize: Int = 49152,
    val totalChunks: Int = 0,
    val purpose: String = "save"
)

@Serializable
data class FileAcceptPayload(
    val transferId: String,
    val accept: Boolean? = null,
    val accepted: Boolean? = null
) {
    val isAccepted: Boolean
        get() = accept ?: accepted ?: false
}

@Serializable
data class FileChunkPayload(
    val transferId: String,
    val index: Int,
    val dataBase64: String
)

@Serializable
data class FileAckPayload(
    val transferId: String,
    val nextIndex: Int
)

@Serializable
data class FileDonePayload(
    val transferId: String,
    val totalBytes: Long = 0L,
    val sha256: String = "",
    val ok: Boolean? = null
)

@Serializable
data class FileResultPayload(
    val transferId: String,
    val ok: Boolean,
    val reason: String? = null
)

@Serializable
data class GalleryRequestPayload(
    val offset: Int = 0,
    val limit: Int = 24
)

@Serializable
data class GalleryItem(
    val id: Long,
    val name: String,
    val time: Long,
    val size: Long,
    val width: Int = 0,
    val height: Int = 0,
    val mime: String,
    val isVideo: Boolean = false,
    val durationMs: Long? = null,
    val thumbBase64: String
)

@Serializable
data class GalleryListPayload(
    val items: List<GalleryItem>,
    val offset: Int,
    val limit: Int,
    val total: Int,
    val hasMore: Boolean
)

@Serializable
data class GalleryPreviewPayload(
    val id: Long
)

@Serializable
data class GalleryDownloadPayload(
    val id: Long
)

@Serializable
data class GalleryStreamRequestPayload(
    val id: Long
)

@Serializable
data class GalleryStreamInfoPayload(
    val id: Long,
    val port: Int = 0,
    val path: String = "",
    val token: String = "",
    val mime: String = "",
    val ok: Boolean,
    val reason: String? = null
)

@Serializable
data class MacBatteryPayload(
    val level: Int? = null,
    val charging: Boolean = false,
    val pluggedIn: Boolean = false,
    val timeRemainingMinutes: Int? = null
)

@Serializable
data class FindPhonePayload(
    val on: Boolean
)

@Serializable
data class PermissionMissingPayload(
    val requestType: String,
    val permission: String,
    val message: String
)

sealed interface IncomingMessage {
    val envelope: ProtocolEnvelope

    data class HelloAck(override val envelope: ProtocolEnvelope, val payload: HelloAckPayload) : IncomingMessage
    data class Ping(override val envelope: ProtocolEnvelope) : IncomingMessage
    data class Pong(override val envelope: ProtocolEnvelope) : IncomingMessage
    data class NotificationDismiss(override val envelope: ProtocolEnvelope, val payload: NotificationDismissPayload) : IncomingMessage
    data class NotificationReply(override val envelope: ProtocolEnvelope, val payload: NotificationReplyPayload) : IncomingMessage
    data class SmsRequest(override val envelope: ProtocolEnvelope, val payload: SmsRequestPayload) : IncomingMessage
    data class SmsSend(override val envelope: ProtocolEnvelope, val payload: SmsSendPayload) : IncomingMessage
    data class ContactsRequest(override val envelope: ProtocolEnvelope, val payload: ContactsRequestPayload) : IncomingMessage
    data class CallAction(override val envelope: ProtocolEnvelope, val payload: CallActionPayload) : IncomingMessage
    data class Clipboard(override val envelope: ProtocolEnvelope, val payload: ClipboardPayload) : IncomingMessage
    data class FileOffer(override val envelope: ProtocolEnvelope, val payload: FileOfferPayload) : IncomingMessage
    data class FileAccept(override val envelope: ProtocolEnvelope, val payload: FileAcceptPayload) : IncomingMessage
    data class FileChunk(override val envelope: ProtocolEnvelope, val payload: FileChunkPayload) : IncomingMessage
    data class FileAck(override val envelope: ProtocolEnvelope, val payload: FileAckPayload) : IncomingMessage
    data class FileDone(override val envelope: ProtocolEnvelope, val payload: FileDonePayload) : IncomingMessage
    data class FileResult(override val envelope: ProtocolEnvelope, val payload: FileResultPayload) : IncomingMessage
    data class GalleryRequest(override val envelope: ProtocolEnvelope, val payload: GalleryRequestPayload) : IncomingMessage
    data class GalleryPreview(override val envelope: ProtocolEnvelope, val payload: GalleryPreviewPayload) : IncomingMessage
    data class GalleryDownload(override val envelope: ProtocolEnvelope, val payload: GalleryDownloadPayload) : IncomingMessage
    data class GalleryStreamRequest(override val envelope: ProtocolEnvelope, val payload: GalleryStreamRequestPayload) : IncomingMessage
    data class MacBattery(override val envelope: ProtocolEnvelope, val payload: MacBatteryPayload) : IncomingMessage
    data class FindPhone(override val envelope: ProtocolEnvelope, val payload: FindPhonePayload) : IncomingMessage
    data class Unknown(override val envelope: ProtocolEnvelope) : IncomingMessage
}

object ProtocolCodec {

    inline fun <reified T> encode(type: String, payload: T): String {
        val payloadObj = protocolJson.encodeToJsonElement(payload).jsonObject
        val envelope = ProtocolEnvelope(
            v = 1,
            id = UUID.randomUUID().toString(),
            type = type,
            ts = System.currentTimeMillis() / 1000L,
            payload = payloadObj
        )
        return protocolJson.encodeToString(ProtocolEnvelope.serializer(), envelope)
    }

    fun encodeEmpty(type: String): String {
        val envelope = ProtocolEnvelope(
            v = 1,
            id = UUID.randomUUID().toString(),
            type = type,
            ts = System.currentTimeMillis() / 1000L,
            payload = buildJsonObject {}
        )
        return protocolJson.encodeToString(ProtocolEnvelope.serializer(), envelope)
    }

    fun decode(rawJson: String, onInvalidJson: ((String) -> Unit)? = null): IncomingMessage? {
        val envelope = runCatching {
            protocolJson.decodeFromString(ProtocolEnvelope.serializer(), rawJson)
        }.getOrElse { err ->
            onInvalidJson?.invoke("Invalid JSON frame: ${err.message ?: "parse error"}")
            return null
        }

        return runCatching {
            when (envelope.type) {
                MessageTypes.HELLO_ACK -> IncomingMessage.HelloAck(
                    envelope,
                    protocolJson.decodeFromJsonElement<HelloAckPayload>(envelope.payload)
                )
                MessageTypes.PING -> IncomingMessage.Ping(envelope)
                MessageTypes.PONG -> IncomingMessage.Pong(envelope)
                MessageTypes.NOTIFICATION_DISMISS -> IncomingMessage.NotificationDismiss(
                    envelope,
                    protocolJson.decodeFromJsonElement<NotificationDismissPayload>(envelope.payload)
                )
                MessageTypes.NOTIFICATION_REPLY -> IncomingMessage.NotificationReply(
                    envelope,
                    protocolJson.decodeFromJsonElement<NotificationReplyPayload>(envelope.payload)
                )
                MessageTypes.SMS_REQUEST -> IncomingMessage.SmsRequest(
                    envelope,
                    protocolJson.decodeFromJsonElement<SmsRequestPayload>(envelope.payload)
                )
                MessageTypes.SMS_SEND -> IncomingMessage.SmsSend(
                    envelope,
                    protocolJson.decodeFromJsonElement<SmsSendPayload>(envelope.payload)
                )
                MessageTypes.CONTACTS_REQUEST -> IncomingMessage.ContactsRequest(
                    envelope,
                    protocolJson.decodeFromJsonElement<ContactsRequestPayload>(envelope.payload)
                )
                MessageTypes.CALL_ACTION -> IncomingMessage.CallAction(
                    envelope,
                    protocolJson.decodeFromJsonElement<CallActionPayload>(envelope.payload)
                )
                MessageTypes.CLIPBOARD -> IncomingMessage.Clipboard(
                    envelope,
                    protocolJson.decodeFromJsonElement<ClipboardPayload>(envelope.payload)
                )
                MessageTypes.FILE_OFFER -> IncomingMessage.FileOffer(
                    envelope,
                    protocolJson.decodeFromJsonElement<FileOfferPayload>(envelope.payload)
                )
                MessageTypes.FILE_ACCEPT -> IncomingMessage.FileAccept(
                    envelope,
                    protocolJson.decodeFromJsonElement<FileAcceptPayload>(envelope.payload)
                )
                MessageTypes.FILE_CHUNK -> IncomingMessage.FileChunk(
                    envelope,
                    protocolJson.decodeFromJsonElement<FileChunkPayload>(envelope.payload)
                )
                MessageTypes.FILE_ACK -> IncomingMessage.FileAck(
                    envelope,
                    protocolJson.decodeFromJsonElement<FileAckPayload>(envelope.payload)
                )
                MessageTypes.FILE_DONE -> IncomingMessage.FileDone(
                    envelope,
                    protocolJson.decodeFromJsonElement<FileDonePayload>(envelope.payload)
                )
                MessageTypes.FILE_RESULT -> IncomingMessage.FileResult(
                    envelope,
                    protocolJson.decodeFromJsonElement<FileResultPayload>(envelope.payload)
                )
                MessageTypes.GALLERY_REQUEST -> IncomingMessage.GalleryRequest(
                    envelope,
                    protocolJson.decodeFromJsonElement<GalleryRequestPayload>(envelope.payload)
                )
                MessageTypes.GALLERY_PREVIEW -> IncomingMessage.GalleryPreview(
                    envelope,
                    protocolJson.decodeFromJsonElement<GalleryPreviewPayload>(envelope.payload)
                )
                MessageTypes.GALLERY_DOWNLOAD -> IncomingMessage.GalleryDownload(
                    envelope,
                    protocolJson.decodeFromJsonElement<GalleryDownloadPayload>(envelope.payload)
                )
                MessageTypes.GALLERY_STREAM_REQUEST -> IncomingMessage.GalleryStreamRequest(
                    envelope,
                    protocolJson.decodeFromJsonElement<GalleryStreamRequestPayload>(envelope.payload)
                )
                MessageTypes.MAC_BATTERY -> IncomingMessage.MacBattery(
                    envelope,
                    protocolJson.decodeFromJsonElement<MacBatteryPayload>(envelope.payload)
                )
                MessageTypes.FIND_PHONE -> IncomingMessage.FindPhone(
                    envelope,
                    protocolJson.decodeFromJsonElement<FindPhonePayload>(envelope.payload)
                )
                else -> IncomingMessage.Unknown(envelope)
            }
        }.getOrElse {
            IncomingMessage.Unknown(envelope)
        }
    }

    fun isUsableMacIp(rawIp: String): Boolean {
        val ip = rawIp.trim()
        if (ip.isBlank()) return false
        val lower = ip.lowercase()
        if (lower == "localhost" || lower == "::1" || lower == "0.0.0.0") return false
        if (ip.startsWith("127.") || ip.startsWith("169.254.")) return false
        val ipv4Regex = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
        val match = ipv4Regex.matchEntire(ip) ?: return false
        return match.groupValues.drop(1).all { octet ->
            val n = octet.toIntOrNull() ?: return false
            n in 0..255
        }
    }

    fun decodeQrPayload(rawText: String): QrPairingPayload? {
        return runCatching {
            val parsed = protocolJson.decodeFromString(QrPairingPayload.serializer(), rawText.trim())
            val usableIps = parsed.ips.map { it.trim() }.filter { isUsableMacIp(it) }.distinct()
            if (usableIps.isEmpty()) return null
            parsed.copy(
                port = if (parsed.port in 1..65535) parsed.port else 8080,
                ips = usableIps
            )
        }.getOrNull()
    }
}

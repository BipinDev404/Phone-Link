package com.example

import com.example.protocol.BatteryPayload
import com.example.protocol.CallActionResultPayload
import com.example.protocol.CallStatePayload
import com.example.protocol.ClipboardPayload
import com.example.protocol.FileAcceptPayload
import com.example.protocol.FileAckPayload
import com.example.protocol.FileDonePayload
import com.example.protocol.FileOfferPayload
import com.example.protocol.FileResultPayload
import com.example.protocol.FindPhonePayload
import com.example.protocol.GalleryItem
import com.example.protocol.GalleryListPayload
import com.example.protocol.GalleryStreamInfoPayload
import com.example.protocol.HelloPayload
import com.example.protocol.IncomingMessage
import com.example.protocol.MessageTypes
import com.example.protocol.NotificationPayload
import com.example.protocol.NotificationRemovedPayload
import com.example.protocol.PermissionMissingPayload
import com.example.protocol.ProtocolCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    @Test
    fun `encode hello includes appVersion 1 and envelope keys`() {
        val raw = ProtocolCodec.encode(
            MessageTypes.HELLO,
            HelloPayload(
                token = "0123456789abcdef0123456789abcdef",
                deviceName = "Pixel 9",
                model = "Pixel 9",
                androidVersion = "15",
                appVersion = "1"
            )
        )
        assertTrue(raw.contains("\"v\":1"))
        assertTrue(raw.contains("\"type\":\"hello\""))
        assertTrue(raw.contains("\"appVersion\":\"1\""))
    }

    @Test
    fun `encode notification includes package bigText and isInitial`() {
        val raw = ProtocolCodec.encode(
            MessageTypes.NOTIFICATION,
            NotificationPayload(
                key = "0|com.whatsapp|1|null|1000",
                app = "WhatsApp",
                packageName = "com.whatsapp",
                title = "Alex",
                text = "On my way",
                bigText = "On my way, be there in 5 minutes",
                time = 1734480000L,
                iconBase64 = "abc",
                canReply = true,
                isInitial = true
            )
        )
        assertTrue(raw.contains("\"v\":1"))
        assertTrue(raw.contains("\"type\":\"notification\""))
        assertTrue(raw.contains("\"package\":\"com.whatsapp\""))
        assertTrue(raw.contains("\"bigText\":\"On my way, be there in 5 minutes\""))
        assertTrue(raw.contains("\"canReply\":true"))
        assertTrue(raw.contains("\"isInitial\":true"))

        val removedRaw = ProtocolCodec.encode(
            MessageTypes.NOTIFICATION_REMOVED,
            NotificationRemovedPayload(key = "k1")
        )
        assertTrue(removedRaw.contains("\"type\":\"notification_removed\""))
        assertTrue(removedRaw.contains("\"key\":\"k1\""))
    }

    @Test
    fun `decode hello_ack and minimal ping without v id ts work`() {
        val ackJson = """{"type":"hello_ack","payload":{"ok":true,"macName":"Studio Mac"}}"""
        val decoded = ProtocolCodec.decode(ackJson)
        assertTrue(decoded is IncomingMessage.HelloAck)
        val ack = decoded as IncomingMessage.HelloAck
        assertTrue(ack.payload.ok)
        assertEquals("Studio Mac", ack.payload.macName)

        val badAckJson = """{"type":"hello_ack","payload":{"ok":false,"reason":"bad_token"}}"""
        val badDecoded = ProtocolCodec.decode(badAckJson) as IncomingMessage.HelloAck
        assertFalse(badDecoded.payload.ok)
        assertEquals("bad_token", badDecoded.payload.reason)

        val ping = ProtocolCodec.decode("""{"type":"ping"}""")
        assertTrue(ping is IncomingMessage.Ping)
    }

    @Test
    fun `decode unknown message type returns Unknown without crashing`() {
        val unknown = ProtocolCodec.decode("""{"v":1,"id":"125","type":"future_feature_x","ts":1734480002,"payload":{"foo":42}}""")
        assertTrue(unknown is IncomingMessage.Unknown)
        assertEquals("future_feature_x", (unknown as IncomingMessage.Unknown).envelope.type)
    }

    @Test
    fun `decode malformed json logs error and returns null safely`() {
        var logged: String? = null
        val decoded = ProtocolCodec.decode("{not-json") { logged = it }
        assertNull(decoded)
        assertNotNull(logged)
    }

    @Test
    fun `decodeQrPayload parses multi-IP QR JSON and rejects loopback`() {
        val qr = ProtocolCodec.decodeQrPayload(
            """{"v":1,"name":"Bipin's Mac","port":8080,"token":"tok_1234567890","ips":["127.0.0.1","192.168.1.5","172.20.10.2"]}"""
        )
        assertNotNull(qr)
        assertEquals("Bipin's Mac", qr?.name)
        assertEquals(8080, qr?.port)
        assertEquals("tok_1234567890", qr?.token)
        assertEquals(listOf("192.168.1.5", "172.20.10.2"), qr?.ips)

        val invalidQr = ProtocolCodec.decodeQrPayload(
            """{"v":1,"name":"Bad Mac","port":8080,"token":"tok","ips":["127.0.0.1","localhost"]}"""
        )
        assertNull(invalidQr)
    }

    @Test
    fun `encode battery payload formats cleanly`() {
        val raw = ProtocolCodec.encode(MessageTypes.BATTERY, BatteryPayload(level = 84, charging = true))
        assertTrue(raw.contains("\"level\":84"))
        assertTrue(raw.contains("\"charging\":true"))
    }

    @Test
    fun `encode find_phone_ack and permission_missing payloads include expected keys`() {
        val ackRaw = ProtocolCodec.encode(MessageTypes.FIND_PHONE_ACK, FindPhonePayload(on = true))
        assertTrue(ackRaw.contains("\"type\":\"find_phone_ack\""))
        assertTrue(ackRaw.contains("\"on\":true"))

        val permRaw = ProtocolCodec.encode(
            MessageTypes.PERMISSION_MISSING,
            PermissionMissingPayload(
                requestType = MessageTypes.SMS_REQUEST,
                permission = "android.permission.READ_SMS",
                message = "SMS permission not granted"
            )
        )
        assertTrue(permRaw.contains("\"type\":\"permission_missing\""))
        assertTrue(permRaw.contains("\"requestType\":\"sms_request\""))
        assertTrue(permRaw.contains("\"permission\":\"android.permission.READ_SMS\""))
    }

    @Test
    fun `file transfer v2 payloads match shared contract`() {
        val offerRaw = ProtocolCodec.encode(
            MessageTypes.FILE_OFFER,
            FileOfferPayload(
                transferId = "t1",
                name = "photo.jpg",
                size = 98304L,
                mime = "image/jpeg",
                chunkSize = 49152,
                totalChunks = 2,
                purpose = "preview"
            )
        )
        assertTrue(offerRaw.contains("\"chunkSize\":49152"))
        assertTrue(offerRaw.contains("\"totalChunks\":2"))
        assertTrue(offerRaw.contains("\"purpose\":\"preview\""))

        val acceptMsg = ProtocolCodec.decode("""{"type":"file_accept","payload":{"transferId":"t1","accept":true}}""")
        assertTrue(acceptMsg is IncomingMessage.FileAccept)
        assertTrue((acceptMsg as IncomingMessage.FileAccept).payload.isAccepted)

        val ackMsg = ProtocolCodec.decode("""{"type":"file_ack","payload":{"transferId":"t1","nextIndex":8}}""")
        assertTrue(ackMsg is IncomingMessage.FileAck)
        assertEquals(8, (ackMsg as IncomingMessage.FileAck).payload.nextIndex)

        val doneRaw = ProtocolCodec.encode(
            MessageTypes.FILE_DONE,
            FileDonePayload(transferId = "t1", totalBytes = 98304L, sha256 = "deadbeef")
        )
        assertTrue(doneRaw.contains("\"type\":\"file_done\""))
        assertTrue(doneRaw.contains("\"totalBytes\":98304"))
        assertTrue(doneRaw.contains("\"sha256\":\"deadbeef\""))

        val resultMsg = ProtocolCodec.decode("""{"type":"file_result","payload":{"transferId":"t1","ok":false,"reason":"SHA-256 mismatch"}}""")
        assertTrue(resultMsg is IncomingMessage.FileResult)
        assertFalse((resultMsg as IncomingMessage.FileResult).payload.ok)
        assertEquals("SHA-256 mismatch", resultMsg.payload.reason)
    }

    @Test
    fun `gallery, calls, and clipboard v2 payloads match shared contract`() {
        val galleryRaw = ProtocolCodec.encode(
            MessageTypes.GALLERY_LIST,
            GalleryListPayload(
                items = listOf(
                    GalleryItem(
                        id = 12L,
                        name = "IMG_0012.jpg",
                        time = 1734480000L,
                        size = 4096L,
                        width = 4032,
                        height = 3024,
                        mime = "image/jpeg",
                        isVideo = false,
                        durationMs = null,
                        thumbBase64 = "abc"
                    )
                ),
                offset = 0,
                limit = 24,
                total = 1,
                hasMore = false
            )
        )
        assertTrue(galleryRaw.contains("\"time\":1734480000"))
        assertTrue(galleryRaw.contains("\"isVideo\":false"))
        assertTrue(galleryRaw.contains("\"thumbBase64\":\"abc\""))

        val previewMsg = ProtocolCodec.decode("""{"type":"gallery_preview","payload":{"id":12}}""")
        assertTrue(previewMsg is IncomingMessage.GalleryPreview)
        assertEquals(12L, (previewMsg as IncomingMessage.GalleryPreview).payload.id)

        val callStateRaw = ProtocolCodec.encode(
            MessageTypes.CALL_STATE,
            CallStatePayload(state = "ringing", number = "+15551234", name = "Alex", direction = "incoming")
        )
        assertTrue(callStateRaw.contains("\"direction\":\"incoming\""))

        val callResultRaw = ProtocolCodec.encode(
            MessageTypes.CALL_ACTION_RESULT,
            CallActionResultPayload(action = "dial", ok = true)
        )
        assertTrue(callResultRaw.contains("\"type\":\"call_action_result\""))
        assertTrue(callResultRaw.contains("\"action\":\"dial\""))

        val clipRaw = ProtocolCodec.encode(
            MessageTypes.CLIPBOARD,
            ClipboardPayload(text = "hello", source = "phone", id = "clip-1")
        )
        assertTrue(clipRaw.contains("\"source\":\"phone\""))
        assertTrue(clipRaw.contains("\"id\":\"clip-1\""))
    }

    @Test
    fun `gallery stream request and mac battery payloads match shared contract`() {
        val streamReq = ProtocolCodec.decode("""{"type":"gallery_stream_request","payload":{"id":987}}""")
        assertTrue(streamReq is IncomingMessage.GalleryStreamRequest)
        assertEquals(987L, (streamReq as IncomingMessage.GalleryStreamRequest).payload.id)

        val streamInfoOk = ProtocolCodec.encode(
            MessageTypes.GALLERY_STREAM_INFO,
            GalleryStreamInfoPayload(
                id = 987L,
                port = 43210,
                path = "/media/987",
                token = "tok_abc",
                mime = "video/mp4",
                ok = true
            )
        )
        assertTrue(streamInfoOk.contains("\"type\":\"gallery_stream_info\""))
        assertTrue(streamInfoOk.contains("\"port\":43210"))
        assertTrue(streamInfoOk.contains("\"path\":\"/media/987\""))
        assertTrue(streamInfoOk.contains("\"token\":\"tok_abc\""))
        assertTrue(streamInfoOk.contains("\"mime\":\"video/mp4\""))
        assertTrue(streamInfoOk.contains("\"ok\":true"))

        val streamInfoErr = ProtocolCodec.encode(
            MessageTypes.GALLERY_STREAM_INFO,
            GalleryStreamInfoPayload(
                id = 987L,
                ok = false,
                reason = "Media item not found"
            )
        )
        assertTrue(streamInfoErr.contains("\"ok\":false"))
        assertTrue(streamInfoErr.contains("\"reason\":\"Media item not found\""))

        val macBatt = ProtocolCodec.decode(
            """{"type":"mac_battery","payload":{"level":84,"charging":false,"pluggedIn":false,"timeRemainingMinutes":200}}"""
        )
        assertTrue(macBatt is IncomingMessage.MacBattery)
        val battPayload = (macBatt as IncomingMessage.MacBattery).payload
        assertEquals(84, battPayload.level)
        assertFalse(battPayload.charging)
        assertFalse(battPayload.pluggedIn)
        assertEquals(200, battPayload.timeRemainingMinutes)

        val macBattNull = ProtocolCodec.decode(
            """{"type":"mac_battery","payload":{"level":null,"charging":true,"pluggedIn":true,"timeRemainingMinutes":null}}"""
        )
        assertTrue(macBattNull is IncomingMessage.MacBattery)
        val nullPayload = (macBattNull as IncomingMessage.MacBattery).payload
        assertNull(nullPayload.level)
        assertTrue(nullPayload.charging)
        assertTrue(nullPayload.pluggedIn)
        assertNull(nullPayload.timeRemainingMinutes)
    }
}

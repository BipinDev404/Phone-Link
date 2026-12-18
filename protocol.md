# PhoneLink Shared Protocol Contract (v1 / File Transfer v2)

## 1. Transport & Envelope
- **Transport**: Plain WebSocket (`ws://<ip>:8080/`), no TLS. Text frames only (single JSON object per frame).
- **Envelope**:
  ```json
  {
    "v": 1,
    "id": "<uuid>",
    "type": "<type>",
    "ts": 1734480000,
    "payload": {}
  }
  ```
- Unknown `type` values and unknown fields are ignored without crashing. Invalid JSON is logged and skipped.

## 2. QR Code & Pairing
- **QR JSON**:
  ```json
  {
    "v": 1,
    "name": "<Mac name>",
    "port": 8080,
    "token": "<32-char pairing token>",
    "ips": ["192.168.1.5", "172.20.10.2"]
  }
  ```
- Phone races all private IPv4 addresses in `ips` with a 3s connect timeout and keeps the first socket that opens.

## 3. Handshake & Keepalive
- On socket open (within 1s), phone sends:
  - `hello`: `{"token":"...","deviceName":"...","model":"...","androidVersion":"...","appVersion":"1"}`
- Mac responds with:
  - `hello_ack`: `{"ok":true,"macName":"..."}` or `{"ok":false,"reason":"bad_token"}`
- Keepalive: `ping` / `pong`; 40s silence watchdog triggers reconnect with exponential backoff (1s, 2s, 4s, 8s, 15s).
- On reconnect, phone sends `battery` and all active `notification` entries once with `isInitial: true`.

## 4. File Transfer v2
- `file_offer`: `{"transferId":"<uuid>","name":"photo.jpg","size":123456,"mime":"image/jpeg","chunkSize":49152,"totalChunks":3,"purpose":"save"|"preview"}`
- `file_accept`: `{"transferId":"<uuid>","accept":true|false}`
- `file_chunk`: `{"transferId":"<uuid>","index":0,"dataBase64":"..."}`
  - Each chunk is strictly `49152` raw bytes (final chunk may be smaller), Base64 encoded without line breaks (`NO_WRAP`). Decoders accept/ignore whitespace.
- `file_ack`: `{"transferId":"<uuid>","nextIndex":8}`
  - Receiver sends after every 8 chunks written and after the last chunk. Sender keeps at most 16 un-acked chunks in flight and stalls/fails after 20s without ack.
- `file_done`: `{"transferId":"<uuid>","totalBytes":123456,"sha256":"<lowercase-hex>"}`
- `file_result`: `{"transferId":"<uuid>","ok":true|false,"reason":"..."}`
  - Receiver verifies `bytesWritten == size` and SHA-256 before finalizing (`IS_PENDING=0` in `Download/PhoneLink`); partial file is deleted on mismatch.

## 5. Gallery
- `gallery_request`: `{"offset":0,"limit":24}`
- `gallery_list`:
  ```json
  {
    "items": [
      {
        "id": 42,
        "name": "IMG_001.jpg",
        "time": 1734480000,
        "size": 2450123,
        "width": 4032,
        "height": 3024,
        "mime": "image/jpeg",
        "isVideo": false,
        "durationMs": null,
        "thumbBase64": "..."
      }
    ],
    "offset": 0,
    "limit": 24,
    "total": 120,
    "hasMore": true
  }
  ```
  - `thumbBase64`: EXIF-rotated JPEG, long edge 512 px, quality 88, Base64 `NO_WRAP`.
- `gallery_preview`: `{"id":42}` → phone sends a `file_offer` (`purpose: "preview"`) with a 2048 px long-edge JPEG (quality 92) or video poster frame.
- `gallery_download`: `{"id":42}` → phone sends the untouched original via normal `file_offer` (`purpose: "save"`).
- `gallery_stream_request`: `{"id":42}` → phone replies `gallery_stream_info`:
  `{"id":42,"port":54321,"path":"/media/42","token":"<random>","mime":"video/mp4","ok":true}`
  or `{"id":42,"port":0,"path":"","token":"","mime":"","ok":false,"reason":"..."}`.
  - Mac streams `GET http://<phone-ip>:<port>/media/<id>?t=<token>` with HTTP `Range: bytes=...` (`206 Partial Content`, `Content-Range`, `Accept-Ranges: bytes`, `Content-Length`), returning `403` for invalid tokens.

## 6. Notifications
- `notification`: `{"key":"...","app":"Messages","package":"...","title":"...","text":"...","bigText":"...","time":1734480000,"iconBase64":"<96px PNG NO_WRAP>","canReply":true,"isInitial":false}`
- `notification_removed`: `{"key":"..."}`
- `notification_dismiss`: `{"key":"..."}` (Mac → phone)
- `notification_reply`: `{"key":"...","text":"..."}` (Mac → phone)

## 7. Calls
- `call_state`: `{"state":"ringing"|"offhook"|"idle","number":"+1...","name":"Alex","direction":"incoming"|"outgoing"}`
- `call_action`: `{"action":"answer"|"reject"|"hangup"|"dial","number":"+1..."}`
- `call_action_result`: `{"action":"answer","ok":true|false,"reason":"..."}`

## 8. Clipboard
- `clipboard`: `{"text":"...","source":"mac"|"phone","id":"<uuid>"}`
  - Receivers ignore any `id` they already sent or applied.

## 9. SMS, Contacts, Find My Phone, Battery & Errors
- `sms_request` / `sms_threads` / `sms_messages` / `sms_send` / `sms_received`
- `contacts_request` / `contacts_list`
- `find_phone` `{"on":true|false}` / `find_phone_ack` `{"on":true|false}`
- `battery` `{"level":85,"charging":true}`
- `mac_battery` `{"level":84,"charging":false,"pluggedIn":false,"timeRemainingMinutes":200}`
- `permission_missing` `{"requestType":"...","permission":"...","message":"..."}`

package com.example.system

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.data.ConnectionLogRepository
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MediaStreamServer(
    private val context: Context,
    private val logRepository: ConnectionLogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var port: Int = 0
        private set

    @Volatile
    var token: String = ""
        private set

    @Volatile
    var isRunning: Boolean = false
        private set

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Synchronized
    fun start(): Pair<Int, String> {
        val current = serverSocket
        if (isRunning && current != null && !current.isClosed && port > 0 && token.isNotEmpty()) {
            return port to token
        }
        stop()

        val socket = ServerSocket(0, 50, InetAddress.getByName("0.0.0.0"))
        val boundPort = socket.localPort
        val freshToken = UUID.randomUUID().toString().replace("-", "")
        serverSocket = socket
        port = boundPort
        token = freshToken
        isRunning = true

        logRepository.info("HTTP", "Media stream server listening on 0.0.0.0:$boundPort")

        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                } catch (t: Throwable) {
                    logRepository.warn("HTTP", "Accept error: ${t.message}")
                    break
                }
                launch { handleClient(client, boundPort, freshToken) }
            }
        }
        return boundPort to freshToken
    }

    @Synchronized
    fun stop() {
        val wasRunning = isRunning
        isRunning = false
        port = 0
        token = ""
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        if (wasRunning) {
            logRepository.info("HTTP", "Media stream server stopped")
        }
    }

    private fun handleClient(socket: Socket, expectedPort: Int, expectedToken: String) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 30_000
                s.tcpNoDelay = true
                val input = BufferedInputStream(s.getInputStream(), 8192)
                val output = BufferedOutputStream(s.getOutputStream(), STREAM_BUFFER_BYTES)

                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.trim().split(' ')
                if (parts.size < 2) {
                    sendStatus(output, 400, "Bad Request")
                    return
                }
                val method = parts[0].uppercase()
                val rawTarget = parts[1]

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val name = line.substring(0, idx).trim().lowercase()
                        val value = line.substring(idx + 1).trim()
                        headers[name] = value
                    }
                }

                if (method != "GET" && method != "HEAD") {
                    sendStatus(output, 405, "Method Not Allowed")
                    return
                }

                val qIdx = rawTarget.indexOf('?')
                val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
                val query = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
                val suppliedToken = extractQueryParam(query, "t")

                if (!isRunning || expectedToken.isBlank() || suppliedToken != expectedToken) {
                    logRepository.warn("HTTP", "$method $path rejected (403 bad token)")
                    sendStatus(output, 403, "Forbidden")
                    return
                }

                val match = MEDIA_PATH_REGEX.matchEntire(path)
                val mediaId = match?.groupValues?.getOrNull(1)?.toLongOrNull()
                if (mediaId == null) {
                    sendStatus(output, 404, "Not Found")
                    return
                }

                if (!hasMediaPermission()) {
                    logRepository.warn("HTTP", "$method $path rejected (403 permission missing)")
                    sendStatus(output, 403, "Forbidden")
                    return
                }

                val mediaItem = lookupMediaItem(mediaId)
                if (mediaItem == null) {
                    logRepository.warn("HTTP", "$method $path not found (404)")
                    sendStatus(output, 404, "Not Found")
                    return
                }

                serveMedia(
                    output = output,
                    method = method,
                    path = path,
                    item = mediaItem,
                    rangeHeader = headers["range"],
                    expectedPort = expectedPort
                )
            }.onFailure { err ->
                if (!isQuietDisconnect(err)) {
                    logRepository.warn("HTTP", "Stream client error: ${err.message}")
                }
            }
        }
    }

    private fun serveMedia(
        output: OutputStream,
        method: String,
        path: String,
        item: MediaLookup,
        rangeHeader: String?,
        expectedPort: Int
    ) {
        var pfd: ParcelFileDescriptor? = null
        var fallbackStream: InputStream? = null
        var bytesServed = 0L
        var statusCode = 200
        var rangeLabel = rangeHeader ?: "none"

        try {
            pfd = runCatching { context.contentResolver.openFileDescriptor(item.uri, "r") }.getOrNull()
            val totalSize = resolveSize(pfd, item.size)
            val parsedRange = parseRangeHeader(rangeHeader, totalSize)

            if (parsedRange == ByteRangeResult.Unsatisfiable) {
                statusCode = 416
                val header = buildString {
                    append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                    append("Content-Range: bytes */$totalSize\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Length: 0\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(header.toByteArray(Charsets.US_ASCII))
                output.flush()
                logRepository.warn("HTTP", "$method $path range=$rangeLabel -> 416")
                return
            }

            val isPartial = parsedRange is ByteRangeResult.Range
            val start = when (parsedRange) {
                is ByteRangeResult.Range -> parsedRange.start
                ByteRangeResult.Full -> 0L
                ByteRangeResult.Unsatisfiable -> 0L
            }
            val end = when (parsedRange) {
                is ByteRangeResult.Range -> parsedRange.end
                ByteRangeResult.Full -> (totalSize - 1L).coerceAtLeast(0L)
                ByteRangeResult.Unsatisfiable -> 0L
            }
            val contentLength = if (totalSize <= 0L) 0L else (end - start + 1L)
            statusCode = if (isPartial) 206 else 200

            val header = buildString {
                if (isPartial) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/$totalSize\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Content-Type: ${item.mime}\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $contentLength\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(Charsets.US_ASCII))
            output.flush()

            if (method == "HEAD" || contentLength <= 0L) {
                logRepository.info("HTTP", "$method $path:$expectedPort range=$rangeLabel served=0 B ($statusCode)")
                return
            }

            val stream: InputStream = if (pfd != null) {
                val fis = FileInputStream(pfd.fileDescriptor)
                if (start > 0L) {
                    val sought = runCatching {
                        fis.channel.position(start)
                        true
                    }.getOrDefault(false)
                    if (!sought) {
                        skipFully(fis, start)
                    }
                }
                fis
            } else {
                val opened = context.contentResolver.openInputStream(item.uri)
                    ?: error("Cannot open media stream")
                fallbackStream = opened
                if (start > 0L) skipFully(opened, start)
                opened
            }

            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var remaining = contentLength
            while (remaining > 0L && isRunning) {
                val toRead = min(buffer.size.toLong(), remaining).toInt()
                val n = stream.read(buffer, 0, toRead)
                if (n <= 0) break
                output.write(buffer, 0, n)
                bytesServed += n
                remaining -= n
            }
            output.flush()
            logRepository.info("HTTP", "$method $path range=$rangeLabel served=$bytesServed B ($statusCode)")
        } catch (t: Throwable) {
            if (isQuietDisconnect(t)) {
                logRepository.info(
                    "HTTP",
                    "$method $path client closed early range=$rangeLabel served=$bytesServed B ($statusCode)"
                )
            } else {
                logRepository.error("HTTP", "$method $path error after $bytesServed B: ${t.message}")
            }
        } finally {
            runCatching { fallbackStream?.close() }
            runCatching { pfd?.close() }
        }
    }

    private fun resolveSize(pfd: ParcelFileDescriptor?, mediaStoreSize: Long): Long {
        if (pfd != null) {
            val statSize = pfd.statSize
            if (statSize > 0L) return statSize
            val channelSize = runCatching { FileInputStream(pfd.fileDescriptor).channel.size() }.getOrDefault(-1L)
            if (channelSize > 0L) return channelSize
        }
        return mediaStoreSize.coerceAtLeast(0L)
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(16 * 1024)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
                continue
            }
            val read = input.read(scratch, 0, min(scratch.size.toLong(), remaining).toInt())
            if (read <= 0) throw EOFException("Unexpected EOF while seeking")
            remaining -= read
        }
    }

    private sealed interface ByteRangeResult {
        data object Full : ByteRangeResult
        data object Unsatisfiable : ByteRangeResult
        data class Range(val start: Long, val end: Long) : ByteRangeResult
    }

    private fun parseRangeHeader(rawHeader: String?, totalSize: Long): ByteRangeResult {
        if (rawHeader.isNullOrBlank()) return ByteRangeResult.Full
        if (totalSize <= 0L) return ByteRangeResult.Unsatisfiable
        val trimmed = rawHeader.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) return ByteRangeResult.Unsatisfiable
        val spec = trimmed.substringAfter('=').substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return ByteRangeResult.Unsatisfiable

        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()

        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable
            if (suffix <= 0L) return ByteRangeResult.Unsatisfiable
            val start = (totalSize - suffix).coerceAtLeast(0L)
            ByteRangeResult.Range(start, totalSize - 1L)
        } else {
            val start = startStr.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable
            if (start < 0L || start >= totalSize) return ByteRangeResult.Unsatisfiable
            val end = if (endStr.isEmpty()) {
                totalSize - 1L
            } else {
                (endStr.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable).coerceAtMost(totalSize - 1L)
            }
            if (end < start) ByteRangeResult.Unsatisfiable else ByteRangeResult.Range(start, end)
        }
    }

    private fun sendStatus(output: OutputStream, code: Int, reason: String) {
        val response = "HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        runCatching {
            output.write(response.toByteArray(Charsets.US_ASCII))
            output.flush()
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var any = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (any) sb.toString() else null
            any = true
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) break
        }
        return sb.toString()
    }

    private fun extractQueryParam(query: String, key: String): String? {
        if (query.isBlank()) return null
        return query.split('&').firstNotNullOfOrNull { pair ->
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            if (k == key && idx >= 0) {
                runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
            } else null
        }
    }

    private data class MediaLookup(val uri: Uri, val mime: String, val size: Long)

    private fun lookupMediaItem(id: Long): MediaLookup? {
        val filesUri = MediaStore.Files.getContentUri("external")
        return runCatching {
            context.contentResolver.query(
                filesUri,
                arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.MediaColumns.SIZE
                ),
                "${MediaStore.Files.FileColumns._ID} = ?",
                arrayOf(id.toString()),
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val mediaType = cursor.getInt(0)
                val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val isImage = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                if (!isVideo && !isImage) return@use null
                val baseUri = if (isVideo) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val uri = ContentUris.withAppendedId(baseUri, id)
                val mime = cursor.getString(1).orEmpty().ifBlank {
                    if (isVideo) "video/mp4" else "image/jpeg"
                }
                val size = cursor.getLong(2)
                MediaLookup(uri, mime, size)
            }
        }.getOrNull()
    }

    private fun hasMediaPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun isQuietDisconnect(t: Throwable): Boolean {
        val msg = t.message?.lowercase().orEmpty()
        return t is SocketException ||
            t is EOFException ||
            (t is IOException && (msg.contains("broken pipe") || msg.contains("reset") || msg.contains("closed")))
    }

    companion object {
        const val STREAM_BUFFER_BYTES = 256 * 1024
        private val MEDIA_PATH_REGEX = Regex("^/media/(\\d+)$")
    }
}

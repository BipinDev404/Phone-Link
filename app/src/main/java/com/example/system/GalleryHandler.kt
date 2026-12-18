package com.example.system

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.util.Size
import androidx.core.content.ContextCompat
import com.example.data.ConnectionLogRepository
import com.example.network.PhoneLinkClient
import com.example.protocol.GalleryItem
import com.example.protocol.GalleryListPayload
import com.example.protocol.GalleryStreamInfoPayload
import com.example.protocol.MessageTypes
import com.example.protocol.PermissionMissingPayload
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryHandler(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val fileTransferManager: FileTransferManager,
    private val mediaStreamServer: MediaStreamServer,
    private val logRepository: ConnectionLogRepository
) {
    private val thumbDispatcher = Dispatchers.IO.limitedParallelism(3)
    private val thumbCacheDir by lazy {
        File(context.cacheDir, "gallery_thumbs_v2").apply { mkdirs() }
    }
    private val previewDir by lazy {
        File(context.cacheDir, "gallery_previews").apply { mkdirs() }
    }

    suspend fun handleGalleryRequest(offset: Int, limit: Int) {
        if (!hasGalleryPermission()) {
            logRepository.warn("GALLERY", "Missing media permission; sending permission_missing")
            client.send(
                MessageTypes.PERMISSION_MISSING,
                PermissionMissingPayload(
                    requestType = MessageTypes.GALLERY_REQUEST,
                    permission = requiredPermissionName(),
                    message = "Photos & videos permission is not granted on the phone."
                )
            )
            return
        }

        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = if (limit <= 0) DEFAULT_PAGE_SIZE else limit.coerceIn(1, 50)
        val allEntries = withContext(Dispatchers.IO) { queryMediaEntries() }
        val total = allEntries.size
        val from = safeOffset.coerceAtMost(total)
        val to = (from + safeLimit).coerceAtMost(total)
        val pageEntries = allEntries.subList(from, to)

        val items = coroutineScope {
            pageEntries.map { entry ->
                async(thumbDispatcher) {
                    val thumbBase64 = loadOrCreateThumbnailBase64(entry)
                    GalleryItem(
                        id = entry.id,
                        name = entry.name,
                        time = entry.dateAdded,
                        size = entry.size,
                        width = entry.width,
                        height = entry.height,
                        mime = entry.mime,
                        isVideo = entry.isVideo,
                        durationMs = entry.durationMs,
                        thumbBase64 = thumbBase64
                    )
                }
            }.awaitAll()
        }

        logRepository.info("GALLERY", "Sending gallery_list offset=$safeOffset count=${items.size}/$total")
        client.send(
            MessageTypes.GALLERY_LIST,
            GalleryListPayload(
                items = items,
                offset = safeOffset,
                limit = safeLimit,
                total = total,
                hasMore = to < total
            )
        )
    }

    suspend fun handleGalleryPreview(id: Long) {
        if (!hasGalleryPermission()) {
            logRepository.warn("GALLERY", "Missing media permission for preview id=$id; sending permission_missing")
            client.send(
                MessageTypes.PERMISSION_MISSING,
                PermissionMissingPayload(
                    requestType = MessageTypes.GALLERY_PREVIEW,
                    permission = requiredPermissionName(),
                    message = "Photos & videos permission is not granted on the phone."
                )
            )
            return
        }

        val entry = withContext(Dispatchers.IO) { findMediaEntryById(id) }
        if (entry == null) {
            logRepository.warn("GALLERY", "Gallery preview item id=$id not found")
            return
        }

        val previewFile = withContext(thumbDispatcher) {
            createPreviewJpeg(entry)
        }
        if (previewFile == null) {
            logRepository.error("GALLERY", "Failed rendering preview for id=$id (${entry.name})")
            return
        }

        val baseName = entry.name.substringBeforeLast('.').ifBlank { "preview_${entry.id}" }
        val previewName = "${baseName}_preview.jpg"
        logRepository.info("GALLERY", "Sending 2048px preview '$previewName' (${previewFile.length()} B)")
        fileTransferManager.sendPreviewFile(previewFile, previewName, "image/jpeg")
    }

    fun handleGalleryDownload(id: Long) {
        if (!hasGalleryPermission()) {
            logRepository.warn("GALLERY", "Missing media permission for download id=$id; sending permission_missing")
            client.send(
                MessageTypes.PERMISSION_MISSING,
                PermissionMissingPayload(
                    requestType = MessageTypes.GALLERY_DOWNLOAD,
                    permission = requiredPermissionName(),
                    message = "Photos & videos permission is not granted on the phone."
                )
            )
            return
        }
        val entry = findMediaEntryById(id)
        if (entry == null) {
            logRepository.warn("GALLERY", "Gallery download item id=$id not found")
            return
        }
        logRepository.info("GALLERY", "Sending untouched original '${entry.name}' (id=$id)")
        fileTransferManager.sendUri(entry.contentUri, purpose = "save")
    }

    fun handleGalleryStreamRequest(id: Long) {
        if (!hasGalleryPermission()) {
            val reason = "Photos & videos permission is not granted on the phone."
            logRepository.warn("GALLERY", "Missing media permission for stream id=$id; sending permission_missing")
            client.send(
                MessageTypes.PERMISSION_MISSING,
                PermissionMissingPayload(
                    requestType = MessageTypes.GALLERY_STREAM_REQUEST,
                    permission = requiredPermissionName(),
                    message = reason
                )
            )
            client.send(
                MessageTypes.GALLERY_STREAM_INFO,
                GalleryStreamInfoPayload(id = id, ok = false, reason = reason)
            )
            return
        }

        val entry = findMediaEntryById(id)
        if (entry == null) {
            val reason = "Media item not found"
            logRepository.warn("GALLERY", "Stream request id=$id not found")
            client.send(
                MessageTypes.GALLERY_STREAM_INFO,
                GalleryStreamInfoPayload(id = id, ok = false, reason = reason)
            )
            return
        }

        val started = runCatching {
            if (mediaStreamServer.isRunning && mediaStreamServer.port > 0 && mediaStreamServer.token.isNotEmpty()) {
                mediaStreamServer.port to mediaStreamServer.token
            } else {
                mediaStreamServer.start()
            }
        }.getOrElse { err ->
            val reason = err.message ?: "Media stream server unavailable"
            logRepository.error("GALLERY", "Failed starting stream server: $reason")
            client.send(
                MessageTypes.GALLERY_STREAM_INFO,
                GalleryStreamInfoPayload(id = id, ok = false, reason = reason)
            )
            return
        }

        val (port, token) = started
        val path = "/media/$id"
        logRepository.info("GALLERY", "Stream ready id=$id port=$port path=$path mime=${entry.mime}")
        client.send(
            MessageTypes.GALLERY_STREAM_INFO,
            GalleryStreamInfoPayload(
                id = id,
                port = port,
                path = path,
                token = token,
                mime = entry.mime,
                ok = true
            )
        )
    }

    private data class MediaEntry(
        val id: Long,
        val isVideo: Boolean,
        val contentUri: Uri,
        val name: String,
        val mime: String,
        val size: Long,
        val dateAdded: Long,
        val width: Int,
        val height: Int,
        val durationMs: Long?
    )

    private fun queryMediaEntries(): List<MediaEntry> {
        val list = mutableListOf<MediaEntry>()
        val filesUri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.Video.VideoColumns.DURATION
        )

        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )

        runCatching {
            context.contentResolver.query(
                filesUri,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idxId = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val idxType = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val idxName = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val idxMime = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val idxSize = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val idxDate = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val idxW = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val idxH = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val idxDur = cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)

                while (cursor.moveToNext()) {
                    val id = if (idxId >= 0) cursor.getLong(idxId) else continue
                    val mediaType = if (idxType >= 0) cursor.getInt(idxType) else MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                    val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    val baseUri = if (isVideo) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    val contentUri = ContentUris.withAppendedId(baseUri, id)
                    val name = if (idxName >= 0) cursor.getString(idxName).orEmpty().ifBlank { "media_$id" } else "media_$id"
                    val mime = if (idxMime >= 0) cursor.getString(idxMime).orEmpty() else if (isVideo) "video/mp4" else "image/jpeg"
                    val size = if (idxSize >= 0) cursor.getLong(idxSize) else 0L
                    val dateAdded = if (idxDate >= 0) cursor.getLong(idxDate) else 0L
                    val width = if (idxW >= 0) cursor.getInt(idxW) else 0
                    val height = if (idxH >= 0) cursor.getInt(idxH) else 0
                    val durationMs = if (isVideo && idxDur >= 0 && !cursor.isNull(idxDur)) cursor.getLong(idxDur) else null

                    list.add(
                        MediaEntry(
                            id = id,
                            isVideo = isVideo,
                            contentUri = contentUri,
                            name = name,
                            mime = mime.ifBlank { if (isVideo) "video/mp4" else "image/jpeg" },
                            size = size,
                            dateAdded = dateAdded,
                            width = width,
                            height = height,
                            durationMs = durationMs
                        )
                    )
                }
            }
        }.onFailure { err ->
            logRepository.error("GALLERY", "Query failed: ${err.message}")
        }
        return list
    }

    private fun findMediaEntryById(id: Long): MediaEntry? {
        val filesUri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.Video.VideoColumns.DURATION
        )
        return runCatching {
            context.contentResolver.query(
                filesUri,
                projection,
                "${MediaStore.Files.FileColumns._ID} = ?",
                arrayOf(id.toString()),
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val mediaType = cursor.getInt(0)
                val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (isVideo) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val contentUri = ContentUris.withAppendedId(base, id)
                val name = cursor.getString(1).orEmpty().ifBlank { "media_$id" }
                val mime = cursor.getString(2).orEmpty().ifBlank { if (isVideo) "video/mp4" else "image/jpeg" }
                val size = cursor.getLong(3)
                val dateAdded = cursor.getLong(4)
                val width = cursor.getInt(5)
                val height = cursor.getInt(6)
                val durationMs = if (isVideo && !cursor.isNull(7)) cursor.getLong(7) else null
                MediaEntry(id, isVideo, contentUri, name, mime, size, dateAdded, width, height, durationMs)
            }
        }.getOrNull()
    }

    private fun loadOrCreateThumbnailBase64(entry: MediaEntry): String {
        val cacheFile = File(thumbCacheDir, "${entry.id}_${entry.dateAdded}_${entry.size}.jpg")
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            return runCatching {
                Base64.encodeToString(cacheFile.readBytes(), Base64.NO_WRAP)
            }.getOrDefault("")
        }

        val bytes = runCatching {
            val rawBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    context.contentResolver.loadThumbnail(entry.contentUri, Size(THUMB_LONG_EDGE, THUMB_LONG_EDGE), null)
                }.getOrNull()
            } else {
                null
            } ?: decodeOriginalScaled(entry, THUMB_LONG_EDGE, allowUpscale = false)
                ?: return ""

            val normalized = scaleLongEdge(rawBitmap, THUMB_LONG_EDGE, upscaleSmall = true)
            val out = ByteArrayOutputStream()
            normalized.compress(Bitmap.CompressFormat.JPEG, THUMB_QUALITY, out)
            if (normalized !== rawBitmap) rawBitmap.recycle()
            normalized.recycle()
            out.toByteArray()
        }.getOrNull() ?: return ""

        runCatching { cacheFile.writeBytes(bytes) }
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun createPreviewJpeg(entry: MediaEntry): File? {
        return runCatching {
            val bitmap = decodeOriginalScaled(entry, PREVIEW_LONG_EDGE, allowUpscale = false)
                ?: return null
            val outFile = File(previewDir, "${UUID.randomUUID()}.jpg")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, PREVIEW_QUALITY, fos)
            }
            bitmap.recycle()
            outFile
        }.getOrNull()
    }

    private fun decodeOriginalScaled(entry: MediaEntry, targetLongEdge: Int, allowUpscale: Boolean): Bitmap? {
        return if (entry.isVideo) {
            decodeVideoFrame(entry.contentUri, targetLongEdge, allowUpscale)
        } else {
            decodeImageWithExif(entry.contentUri, targetLongEdge, allowUpscale)
        }
    }

    private fun decodeVideoFrame(uri: Uri, targetLongEdge: Int, allowUpscale: Boolean): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    -1L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    targetLongEdge,
                    targetLongEdge
                )
            } else {
                retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } ?: return null
            val scaled = scaleLongEdge(raw, targetLongEdge, upscaleSmall = allowUpscale)
            if (scaled !== raw) raw.recycle()
            scaled
        } catch (t: Throwable) {
            logRepository.warn("GALLERY", "Video frame extraction failed: ${t.message}")
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeImageWithExif(uri: Uri, targetLongEdge: Int, allowUpscale: Boolean): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: return null

        val srcMax = max(bounds.outWidth, bounds.outHeight)
        if (srcMax <= 0) return null

        var sampleSize = 1
        while (srcMax / (sampleSize * 2) >= targetLongEdge) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: return null

        val orientation = context.contentResolver.openInputStream(uri)?.use { input ->
            runCatching {
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        val rotated = applyExifOrientation(decoded, orientation)
        if (rotated !== decoded) decoded.recycle()

        val scaled = scaleLongEdge(rotated, targetLongEdge, upscaleSmall = allowUpscale)
        if (scaled !== rotated) rotated.recycle()
        return scaled
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun scaleLongEdge(bitmap: Bitmap, targetLongEdge: Int, upscaleSmall: Boolean): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longEdge = max(w, h)
        if (longEdge <= 0) return bitmap
        if (longEdge == targetLongEdge) return bitmap
        if (longEdge < targetLongEdge && !upscaleSmall) return bitmap

        val ratio = targetLongEdge.toFloat() / longEdge.toFloat()
        val newW = (w * ratio).roundToInt().coerceAtLeast(1)
        val newH = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    private fun requiredPermissionName(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    private fun hasGalleryPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 24
        const val THUMB_LONG_EDGE = 512
        const val THUMB_QUALITY = 88
        const val PREVIEW_LONG_EDGE = 2048
        const val PREVIEW_QUALITY = 92
    }
}

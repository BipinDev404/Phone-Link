package com.example.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.example.R
import com.example.data.ActivityCategory
import com.example.data.ActivityRepository
import com.example.data.ConnectionLogRepository
import com.example.data.PairingStore
import com.example.data.TransferDirection
import com.example.data.TransferRecord
import com.example.data.TransferStatus
import com.example.network.ConnectionState
import com.example.network.PhoneLinkClient
import com.example.protocol.FileAcceptPayload
import com.example.protocol.FileAckPayload
import com.example.protocol.FileChunkPayload
import com.example.protocol.FileDonePayload
import com.example.protocol.FileOfferPayload
import com.example.protocol.FileResultPayload
import com.example.protocol.MessageTypes
import com.example.service.PhoneLinkService
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class BatchItemStatus {
    WAITING,
    SENDING,
    PAUSED,
    DONE,
    FAILED
}

data class BatchTransferItem(
    val itemId: String = UUID.randomUUID().toString(),
    val transferId: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val mime: String,
    val status: BatchItemStatus = BatchItemStatus.WAITING,
    val progress: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String? = null,
    val tempFile: File? = null
)

data class SkippedTransferItem(
    val name: String,
    val reason: String
)

data class BatchTransferState(
    val batchId: String = "",
    val items: List<BatchTransferItem> = emptyList(),
    val skipped: List<SkippedTransferItem> = emptyList(),
    val isPaused: Boolean = false,
    val isSheetVisible: Boolean = false,
    val totalSelectedCount: Int = 0
) {
    val totalCount: Int get() = items.size
    val doneCount: Int get() = items.count { it.status == BatchItemStatus.DONE }
    val failedCount: Int get() = items.count { it.status == BatchItemStatus.FAILED }
    val waitingCount: Int get() = items.count {
        it.status == BatchItemStatus.WAITING || it.status == BatchItemStatus.PAUSED
    }

    val activeOrCompletedIndex: Int
        get() {
            val sendingIdx = items.indexOfFirst {
                it.status == BatchItemStatus.SENDING || it.status == BatchItemStatus.PAUSED
            }
            return if (sendingIdx >= 0) {
                sendingIdx + 1
            } else {
                (doneCount + failedCount).coerceAtMost(totalCount)
            }
        }

    val overallProgress: Float
        get() {
            if (items.isEmpty()) return 0f
            val sum = items.sumOf { item ->
                when (item.status) {
                    BatchItemStatus.DONE,
                    BatchItemStatus.FAILED -> 1.0
                    BatchItemStatus.SENDING -> item.progress.toDouble().coerceIn(0.0, 0.99)
                    BatchItemStatus.WAITING,
                    BatchItemStatus.PAUSED -> 0.0
                }
            }
            return (sum / items.size.toDouble()).toFloat().coerceIn(0f, 1f)
        }

    val isFinished: Boolean
        get() = items.isNotEmpty() && items.none {
            it.status == BatchItemStatus.WAITING ||
                it.status == BatchItemStatus.SENDING ||
                it.status == BatchItemStatus.PAUSED
        }

    val isActive: Boolean
        get() = items.any {
            it.status == BatchItemStatus.WAITING ||
                it.status == BatchItemStatus.SENDING ||
                it.status == BatchItemStatus.PAUSED
        }
}

data class EnqueueResult(
    val queuedCount: Int,
    val skipped: List<SkippedTransferItem>
)

@OptIn(ExperimentalCoroutinesApi::class)
class FileTransferManager(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val pairingStore: PairingStore,
    private val activityRepository: ActivityRepository,
    private val logRepository: ConnectionLogRepository
) {
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val validationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Single-threaded sequential dispatcher guarantees file_offer, file_chunk, and file_done never race
    private val receiveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val queueMutex = Mutex()
    private var queueWorkerJob: Job? = null

    private val _batchState = MutableStateFlow(BatchTransferState())
    val batchState: StateFlow<BatchTransferState> = _batchState.asStateFlow()

    private data class OutgoingTransferState(
        val acceptDeferred: CompletableDeferred<Boolean> = CompletableDeferred(),
        val resultDeferred: CompletableDeferred<FileResultPayload> = CompletableDeferred(),
        val ackSignal: Channel<Unit> = Channel(Channel.CONFLATED),
        val lastAckedNextIndex: AtomicInteger = AtomicInteger(0),
        val lastAckAtMs: AtomicLong = AtomicLong(System.currentTimeMillis())
    )

    private sealed interface SendOutcome {
        data object Sent : SendOutcome
        data object Disconnected : SendOutcome
        data object Cancelled : SendOutcome
        data class Failed(val reason: String) : SendOutcome
    }

    private data class IncomingFileStream(
        val offer: FileOfferPayload,
        val outputStream: OutputStream,
        val digest: MessageDigest,
        val mediaStoreUri: Uri?,
        val legacyFile: File?,
        val startTimeMs: Long = System.currentTimeMillis(),
        var nextExpectedIndex: Int = 0,
        var chunksSinceLastAck: Int = 0,
        var bytesWritten: Long = 0L
    )

    private val outgoingTransfers = ConcurrentHashMap<String, OutgoingTransferState>()
    private val outgoingJobs = ConcurrentHashMap<String, Job>()
    private val incomingStreams = ConcurrentHashMap<String, IncomingFileStream>()

    fun sendUri(uri: Uri, purpose: String = "save") {
        if (purpose != "save") {
            val transferId = UUID.randomUUID().toString()
            val job = sendScope.launch {
                val resolved = prepareUriForSend(uri)
                offerAndStreamUri(
                    transferId = transferId,
                    uri = resolved.uri,
                    meta = resolved.meta,
                    purpose = purpose,
                    cleanupStagedFile = resolved.tempFile
                )
            }
            outgoingJobs[transferId] = job
            job.invokeOnCompletion { outgoingJobs.remove(transferId) }
            return
        }
        validationScope.launch {
            enqueueUris(listOf(uri), stageToCache = false, openSheet = true)
        }
    }

    suspend fun enqueueUris(
        uris: List<Uri>,
        stageToCache: Boolean = false,
        openSheet: Boolean = true
    ): EnqueueResult {
        if (uris.isEmpty()) return EnqueueResult(0, emptyList())

        val validItems = mutableListOf<BatchTransferItem>()
        val skipped = mutableListOf<SkippedTransferItem>()

        withContext(Dispatchers.IO) {
            uris.forEach { uri ->
                when (val validated = resolveAndValidateForQueue(uri, stageToCache)) {
                    is QueueValidation.Valid -> validItems.add(validated.item)
                    is QueueValidation.Skipped -> {
                        skipped.add(validated.skipped)
                        logRepository.warn("FILE", "Skipped '${validated.skipped.name}': ${validated.skipped.reason}")
                    }
                }
            }
        }

        if (validItems.isEmpty()) {
            queueMutex.withLock {
                if (skipped.isNotEmpty() && !_batchState.value.isActive) {
                    _batchState.update { it.copy(skipped = skipped) }
                }
            }
            logRepository.warn("FILE", "Queue not started: 0 valid files (${skipped.size} skipped)")
            return EnqueueResult(0, skipped)
        }

        queueMutex.withLock {
            val current = _batchState.value
            val isDisconnected = client.connectionState.value !is ConnectionState.Connected
            if (current.isActive) {
                val merged = current.items + validItems
                _batchState.value = current.copy(
                    items = merged,
                    skipped = current.skipped + skipped,
                    isSheetVisible = current.isSheetVisible || openSheet,
                    totalSelectedCount = current.totalSelectedCount + uris.size
                )
                logRepository.info(
                    "FILE",
                    "Queue appended ${validItems.size} file(s); queue size now ${merged.size} (skipped=${skipped.size})"
                )
            } else {
                // Clean up any leftover temp files from a previous finished batch
                current.items.forEach { item ->
                    item.tempFile?.let { file -> runCatching { file.delete() } }
                }
                _batchState.value = BatchTransferState(
                    batchId = UUID.randomUUID().toString(),
                    items = validItems,
                    skipped = skipped,
                    isPaused = isDisconnected,
                    isSheetVisible = openSheet,
                    totalSelectedCount = uris.size
                )
                logRepository.info(
                    "FILE",
                    "Queue created with ${validItems.size} file(s) (selected=${uris.size}, skipped=${skipped.size})"
                )
            }
            runCatching { PhoneLinkService.start(context) }
            ensureQueueWorkerRunningLocked()
        }

        return EnqueueResult(validItems.size, skipped)
    }

    suspend fun stageAndSendUri(uri: Uri): EnqueueResult {
        return enqueueUris(listOf(uri), stageToCache = true, openSheet = false)
    }

    suspend fun stageAndSendBatch(uris: List<Uri>): EnqueueResult {
        return enqueueUris(uris, stageToCache = true, openSheet = false)
    }

    fun showBatchSheet() {
        if (_batchState.value.items.isNotEmpty()) {
            _batchState.update { it.copy(isSheetVisible = true) }
        }
    }

    fun dismissBatchSheet() {
        _batchState.update { state ->
            if (!state.isActive) {
                state.items.forEach { it.tempFile?.let { f -> runCatching { f.delete() } } }
                BatchTransferState()
            } else {
                state.copy(isSheetVisible = false)
            }
        }
    }

    fun cancelBatchItem(itemId: String) {
        val target = _batchState.value.items.firstOrNull { it.itemId == itemId } ?: return
        if (target.status == BatchItemStatus.DONE) return

        _batchState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.itemId == itemId) {
                        item.copy(
                            status = BatchItemStatus.FAILED,
                            progress = 0f,
                            speedBytesPerSec = 0L,
                            errorMessage = "Cancelled"
                        )
                    } else {
                        item
                    }
                }
            )
        }
        logRepository.warn("FILE", "Cancelled queued item '${target.name}' (id=${target.transferId})")
        if (target.status == BatchItemStatus.SENDING) {
            cancelTransferInternal(target.transferId, updateBatch = false)
        } else {
            activityRepository.updateTransferProgress(
                transferId = target.transferId,
                progress = 0f,
                status = TransferStatus.FAILED,
                errorMessage = "Cancelled"
            )
        }
    }

    fun cancelAllBatch() {
        val current = _batchState.value
        val activeIds = current.items
            .filter { it.status == BatchItemStatus.SENDING }
            .map { it.transferId }

        _batchState.update { state ->
            state.copy(
                isPaused = false,
                items = state.items.map { item ->
                    when (item.status) {
                        BatchItemStatus.WAITING,
                        BatchItemStatus.SENDING,
                        BatchItemStatus.PAUSED -> item.copy(
                            status = BatchItemStatus.FAILED,
                            progress = 0f,
                            speedBytesPerSec = 0L,
                            errorMessage = "Cancelled"
                        )
                        BatchItemStatus.DONE,
                        BatchItemStatus.FAILED -> item
                    }
                }
            )
        }
        queueWorkerJob?.cancel()
        queueWorkerJob = null
        activeIds.forEach { tid -> cancelTransferInternal(tid, updateBatch = false) }
        logRepository.warn("FILE", "Cancelled all remaining items in transfer queue")
    }

    fun retryFailedBatch() {
        validationScope.launch {
            queueMutex.withLock {
                val current = _batchState.value
                val failedCount = current.failedCount
                if (failedCount == 0) return@withLock
                val isDisconnected = client.connectionState.value !is ConnectionState.Connected
                _batchState.value = current.copy(
                    isPaused = isDisconnected,
                    isSheetVisible = true,
                    items = current.items.map { item ->
                        if (item.status == BatchItemStatus.FAILED) {
                            item.copy(
                                transferId = UUID.randomUUID().toString(),
                                status = BatchItemStatus.WAITING,
                                progress = 0f,
                                speedBytesPerSec = 0L,
                                errorMessage = null
                            )
                        } else {
                            item
                        }
                    }
                )
                logRepository.info("FILE", "Retrying $failedCount failed queue item(s)")
                runCatching { PhoneLinkService.start(context) }
                ensureQueueWorkerRunningLocked()
            }
        }
    }

    fun cancelTransfer(transferId: String) {
        val batchItem = _batchState.value.items.firstOrNull { it.transferId == transferId }
        if (batchItem != null && (batchItem.status == BatchItemStatus.SENDING ||
                batchItem.status == BatchItemStatus.WAITING ||
                batchItem.status == BatchItemStatus.PAUSED)
        ) {
            cancelBatchItem(batchItem.itemId)
            return
        }
        cancelTransferInternal(transferId, updateBatch = true)
    }

    private fun cancelTransferInternal(transferId: String, updateBatch: Boolean) {
        outgoingJobs.remove(transferId)?.cancel()
        outgoingTransfers.remove(transferId)?.let { state ->
            state.acceptDeferred.cancel()
            state.resultDeferred.cancel()
            client.send(
                MessageTypes.FILE_DONE,
                FileDonePayload(transferId = transferId, totalBytes = 0L, sha256 = "", ok = false)
            )
        }
        incomingStreams.remove(transferId)?.let { streamState ->
            deletePartialFile(streamState)
            client.send(
                MessageTypes.FILE_RESULT,
                FileResultPayload(transferId = transferId, ok = false, reason = "Cancelled")
            )
        }
        activityRepository.updateTransferProgress(
            transferId = transferId,
            progress = 0f,
            status = TransferStatus.FAILED,
            errorMessage = "Cancelled"
        )
        if (updateBatch) {
            _batchState.update { state ->
                state.copy(
                    items = state.items.map { item ->
                        if (item.transferId == transferId) {
                            item.copy(
                                status = BatchItemStatus.FAILED,
                                progress = 0f,
                                speedBytesPerSec = 0L,
                                errorMessage = "Cancelled"
                            )
                        } else {
                            item
                        }
                    }
                )
            }
        }
        logRepository.warn("FILE", "Transfer cancelled (id=$transferId)")
    }

    private fun ensureQueueWorkerRunningLocked() {
        if (queueWorkerJob?.isActive == true) return
        queueWorkerJob = sendScope.launch {
            runQueueWorker()
        }
    }

    private suspend fun runQueueWorker() {
        try {
            while (true) {
                val nextItem = _batchState.value.items.firstOrNull {
                    it.status == BatchItemStatus.WAITING || it.status == BatchItemStatus.PAUSED
                } ?: break

                if (client.connectionState.value !is ConnectionState.Connected) {
                    val remaining = _batchState.value.waitingCount
                    logRepository.warn("FILE", "Queue paused: Mac disconnected ($remaining remaining)")
                    _batchState.update { state ->
                        state.copy(
                            isPaused = true,
                            items = state.items.map { item ->
                                if (item.itemId == nextItem.itemId && item.status == BatchItemStatus.WAITING) {
                                    item.copy(status = BatchItemStatus.PAUSED)
                                } else {
                                    item
                                }
                            }
                        )
                    }
                    client.connectionState.first { conn ->
                        conn is ConnectionState.Connected || !_batchState.value.isActive
                    }
                    if (!_batchState.value.isActive) break
                    _batchState.update { it.copy(isPaused = false) }
                    logRepository.info("FILE", "Queue resumed on Mac reconnect")
                }

                // Re-read item in case it was cancelled while disconnected
                val currentSnapshot = _batchState.value
                val item = currentSnapshot.items.firstOrNull { it.itemId == nextItem.itemId } ?: continue
                if (item.status != BatchItemStatus.WAITING && item.status != BatchItemStatus.PAUSED) continue

                val position = currentSnapshot.items.indexOfFirst { it.itemId == item.itemId } + 1
                val total = currentSnapshot.items.size
                logRepository.info(
                    "FILE",
                    "Queue [$position/$total] starting '${item.name}' (${item.sizeBytes} B, mime=${item.mime}, id=${item.transferId})"
                )

                _batchState.update { state ->
                    state.copy(
                        isPaused = false,
                        items = state.items.map {
                            if (it.itemId == item.itemId) {
                                it.copy(
                                    status = BatchItemStatus.SENDING,
                                    progress = 0f,
                                    speedBytesPerSec = 0L,
                                    errorMessage = null
                                )
                            } else {
                                it
                            }
                        }
                    )
                }

                val currentJob = coroutineContext[Job]
                if (currentJob != null) {
                    outgoingJobs[item.transferId] = currentJob
                }

                val outcome = try {
                    offerAndStreamUri(
                        transferId = item.transferId,
                        uri = item.uri,
                        meta = UriMeta(item.name, item.sizeBytes, item.mime),
                        purpose = "save",
                        cleanupStagedFile = null,
                        recordInUi = true,
                        onProgress = { progress, speed ->
                            _batchState.update { state ->
                                state.copy(
                                    items = state.items.map {
                                        if (it.itemId == item.itemId && it.status == BatchItemStatus.SENDING) {
                                            it.copy(progress = progress, speedBytesPerSec = speed)
                                        } else {
                                            it
                                        }
                                    }
                                )
                            }
                        }
                    )
                } finally {
                    outgoingJobs.remove(item.transferId)
                }

                when (outcome) {
                    SendOutcome.Sent -> {
                        logRepository.info(
                            "FILE",
                            "Queue [$position/$total] finished '${item.name}' (${item.sizeBytes} B, id=${item.transferId})"
                        )
                        item.tempFile?.let { f -> runCatching { f.delete() } }
                        _batchState.update { state ->
                            state.copy(
                                items = state.items.map {
                                    if (it.itemId == item.itemId) {
                                        it.copy(
                                            status = BatchItemStatus.DONE,
                                            progress = 1f,
                                            tempFile = null
                                        )
                                    } else {
                                        it
                                    }
                                }
                            )
                        }
                    }

                    SendOutcome.Disconnected -> {
                        val freshId = UUID.randomUUID().toString()
                        logRepository.warn(
                            "FILE",
                            "Queue [$position/$total] paused '${item.name}': Mac disconnected — will resume on reconnect"
                        )
                        activityRepository.dismissTransfer(item.transferId)
                        _batchState.update { state ->
                            state.copy(
                                isPaused = true,
                                items = state.items.map {
                                    if (it.itemId == item.itemId && it.status == BatchItemStatus.SENDING) {
                                        it.copy(
                                            transferId = freshId,
                                            status = BatchItemStatus.PAUSED,
                                            progress = 0f,
                                            speedBytesPerSec = 0L,
                                            errorMessage = null
                                        )
                                    } else {
                                        it
                                    }
                                }
                            )
                        }
                        client.connectionState.first { conn ->
                            conn is ConnectionState.Connected || !_batchState.value.isActive
                        }
                        if (!_batchState.value.isActive) break
                        _batchState.update { it.copy(isPaused = false) }
                        logRepository.info("FILE", "Queue resumed on Mac reconnect")
                    }

                    SendOutcome.Cancelled -> {
                        logRepository.warn("FILE", "Queue [$position/$total] cancelled '${item.name}'")
                    }

                    is SendOutcome.Failed -> {
                        logRepository.error(
                            "FILE",
                            "Queue [$position/$total] failed '${item.name}': ${outcome.reason} (id=${item.transferId})"
                        )
                        _batchState.update { state ->
                            state.copy(
                                items = state.items.map {
                                    if (it.itemId == item.itemId && it.status == BatchItemStatus.SENDING) {
                                        it.copy(
                                            status = BatchItemStatus.FAILED,
                                            progress = 0f,
                                            speedBytesPerSec = 0L,
                                            errorMessage = outcome.reason
                                        )
                                    } else {
                                        it
                                    }
                                }
                            )
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            val endState = _batchState.value
            if (!endState.isActive && endState.items.isNotEmpty()) {
                _batchState.update { it.copy(isPaused = false) }
                logRepository.info(
                    "FILE",
                    "Queue complete: ${endState.doneCount} sent, ${endState.failedCount} failed"
                )
            }
            queueWorkerJob = null
        }
    }

    fun sendPreviewFile(file: File, displayName: String, mime: String = "image/jpeg") {
        sendScope.launch {
            val meta = UriMeta(
                name = sanitizeFilename(displayName),
                size = file.length(),
                mime = mime
            )
            offerAndStreamUri(
                uri = Uri.fromFile(file),
                meta = meta,
                purpose = "preview",
                cleanupStagedFile = file,
                recordInUi = false
            )
        }
    }

    private sealed interface QueueValidation {
        data class Valid(val item: BatchTransferItem) : QueueValidation
        data class Skipped(val skipped: SkippedTransferItem) : QueueValidation
    }

    private fun resolveAndValidateForQueue(uri: Uri, stageToCache: Boolean): QueueValidation {
        val meta = resolveUriMetadata(uri)

        val streamResult = runCatching {
            context.contentResolver.openInputStream(uri)
                ?: error("Cannot open file stream")
        }
        val testStream = streamResult.getOrElse { err ->
            return QueueValidation.Skipped(
                SkippedTransferItem(meta.name, err.message ?: "Unreadable file")
            )
        }

        return if (stageToCache || meta.size <= 0L) {
            val stageDir = File(context.cacheDir, "outgoing_stage").apply { mkdirs() }
            val stagedFile = File(stageDir, "${UUID.randomUUID()}_${meta.name}")
            val copyResult = runCatching {
                testStream.use { input ->
                    FileOutputStream(stagedFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                stagedFile.length()
            }
            val actualBytes = copyResult.getOrElse { err ->
                runCatching { stagedFile.delete() }
                return QueueValidation.Skipped(
                    SkippedTransferItem(meta.name, err.message ?: "Unreadable file")
                )
            }
            if (actualBytes <= 0L) {
                runCatching { stagedFile.delete() }
                QueueValidation.Skipped(SkippedTransferItem(meta.name, "Empty file (0 B)"))
            } else {
                QueueValidation.Valid(
                    BatchTransferItem(
                        uri = Uri.fromFile(stagedFile),
                        name = meta.name,
                        sizeBytes = actualBytes,
                        mime = meta.mime,
                        tempFile = stagedFile
                    )
                )
            }
        } else {
            runCatching { testStream.close() }
            QueueValidation.Valid(
                BatchTransferItem(
                    uri = uri,
                    name = meta.name,
                    sizeBytes = meta.size,
                    mime = meta.mime,
                    tempFile = null
                )
            )
        }
    }

    private data class PreparedUri(val uri: Uri, val meta: UriMeta, val tempFile: File?)

    private fun prepareUriForSend(uri: Uri): PreparedUri {
        val meta = resolveUriMetadata(uri)
        if (meta.size > 0L) return PreparedUri(uri, meta, null)
        val stageDir = File(context.cacheDir, "outgoing_stage").apply { mkdirs() }
        val tempFile = File(stageDir, "${UUID.randomUUID()}_${meta.name}")
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            } ?: error("Cannot open selected URI")
            PreparedUri(
                uri = Uri.fromFile(tempFile),
                meta = meta.copy(size = tempFile.length()),
                tempFile = tempFile
            )
        }.getOrElse {
            tempFile.delete()
            PreparedUri(uri, meta, null)
        }
    }

    private suspend fun offerAndStreamUri(
        transferId: String = UUID.randomUUID().toString(),
        uri: Uri,
        meta: UriMeta,
        purpose: String,
        cleanupStagedFile: File?,
        recordInUi: Boolean = true,
        onProgress: ((Float, Long) -> Unit)? = null
    ): SendOutcome {
        val totalChunks = if (meta.size <= 0L) 0 else {
            ((meta.size + CHUNK_SIZE_BYTES - 1L) / CHUNK_SIZE_BYTES).toInt()
        }
        val offer = FileOfferPayload(
            transferId = transferId,
            name = meta.name,
            size = meta.size,
            mime = meta.mime,
            chunkSize = CHUNK_SIZE_BYTES,
            totalChunks = totalChunks,
            purpose = purpose
        )

        if (recordInUi) {
            activityRepository.upsertTransfer(
                TransferRecord(
                    transferId = transferId,
                    name = meta.name,
                    sizeBytes = meta.size,
                    mime = meta.mime,
                    direction = TransferDirection.TO_MAC,
                    progress = 0f,
                    status = TransferStatus.PENDING,
                    sourceUri = uri.toString()
                )
            )
        }

        val state = OutgoingTransferState()
        outgoingTransfers[transferId] = state

        logRepository.info(
            "FILE",
            "Offering '${meta.name}' (${meta.size} B, $totalChunks chunks, purpose=$purpose, id=$transferId)"
        )
        val offerSent = client.send(MessageTypes.FILE_OFFER, offer)
        if (!offerSent) {
            outgoingTransfers.remove(transferId)
            val disconnected = client.connectionState.value !is ConnectionState.Connected
            logRepository.error("FILE", "file_offer failed: Mac not connected")
            if (recordInUi && !disconnected) {
                activityRepository.updateTransferProgress(
                    transferId = transferId,
                    progress = 0f,
                    status = TransferStatus.FAILED,
                    errorMessage = "Mac is not connected"
                )
            }
            cleanupStagedFile?.delete()
            return if (disconnected) SendOutcome.Disconnected else SendOutcome.Failed("Mac is not connected")
        }

        val accepted = try {
            withTimeoutOrNull(15_000L) { state.acceptDeferred.await() }
        } catch (ce: CancellationException) {
            outgoingTransfers.remove(transferId)
            cleanupStagedFile?.delete()
            return SendOutcome.Cancelled
        }

        if (accepted != true) {
            outgoingTransfers.remove(transferId)
            val disconnected = client.connectionState.value !is ConnectionState.Connected
            if (disconnected) {
                cleanupStagedFile?.delete()
                return SendOutcome.Disconnected
            }
            val reason = if (accepted == false) "Mac declined transfer" else "Mac did not answer"
            logRepository.warn("FILE", "$reason (id=$transferId)")
            if (recordInUi) {
                activityRepository.updateTransferProgress(
                    transferId = transferId,
                    progress = 0f,
                    status = TransferStatus.FAILED,
                    errorMessage = reason
                )
            }
            cleanupStagedFile?.delete()
            return SendOutcome.Failed(reason)
        }

        val outcome = streamUriToMac(
            uri = uri,
            transferId = transferId,
            fileName = meta.name,
            totalSize = meta.size,
            state = state,
            recordInUi = recordInUi,
            onProgress = onProgress
        )
        outgoingTransfers.remove(transferId)
        if (outcome == SendOutcome.Sent) {
            cleanupStagedFile?.delete()
        }
        return outcome
    }

    private suspend fun streamUriToMac(
        uri: Uri,
        transferId: String,
        fileName: String,
        totalSize: Long,
        state: OutgoingTransferState,
        recordInUi: Boolean,
        onProgress: ((Float, Long) -> Unit)? = null
    ): SendOutcome {
        val startMs = System.currentTimeMillis()
        state.lastAckAtMs.set(startMs)
        if (recordInUi) {
            activityRepository.updateTransferProgress(transferId, 0f, TransferStatus.TRANSFERRING)
        }

        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: error("Cannot open selected file")

            var sentBytes = 0L
            inputStream.use { stream ->
                val buffer = ByteArray(CHUNK_SIZE_BYTES)
                var chunkIndex = 0

                while (true) {
                    val bytesRead = readExactChunk(stream, buffer)
                    if (bytesRead <= 0) break

                    waitForAckWindowAndQueue(transferId, chunkIndex, state)

                    val slice = if (bytesRead == buffer.size) buffer else buffer.copyOf(bytesRead)
                    digest.update(slice)
                    val encoded = Base64.encodeToString(slice, Base64.NO_WRAP)

                    sendChunkWithRetry(
                        transferId = transferId,
                        chunkIndex = chunkIndex,
                        encoded = encoded,
                        state = state
                    )

                    chunkIndex++
                    sentBytes += bytesRead
                    val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    val speed = (sentBytes * 1000L) / elapsedMs
                    val progress = (if (totalSize > 0L) (sentBytes.toFloat() / totalSize.toFloat()) else 0.5f)
                        .coerceIn(0f, 0.99f)
                    onProgress?.invoke(progress, speed)
                    if (recordInUi) {
                        activityRepository.updateTransferProgress(
                            transferId = transferId,
                            progress = progress,
                            status = TransferStatus.TRANSFERRING,
                            speedBytesPerSec = speed
                        )
                    }
                }
            }

            val shaHex = digest.digest().toHexString()
            logRepository.info("FILE", "Sending file_done id=$transferId bytes=$sentBytes sha256=${shaHex.take(12)}…")

            var doneSent = false
            val doneDeadline = System.currentTimeMillis() + ACK_TIMEOUT_MS
            while (System.currentTimeMillis() < doneDeadline) {
                if (client.send(MessageTypes.FILE_DONE, FileDonePayload(transferId = transferId, totalBytes = sentBytes, sha256 = shaHex, ok = true))) {
                    doneSent = true
                    break
                }
                if (client.connectionState.value !is ConnectionState.Connected) {
                    return SendOutcome.Disconnected
                }
                delay(SEND_RETRY_DELAY_MS)
            }
            if (!doneSent) error("Failed sending file_done")

            val result = withTimeoutOrNull(ACK_TIMEOUT_MS) { state.resultDeferred.await() }
                ?: run {
                    if (client.connectionState.value !is ConnectionState.Connected) {
                        return SendOutcome.Disconnected
                    }
                    error("Timed out waiting for file_result (20s)")
                }

            if (!result.ok) {
                error(result.reason ?: "Mac rejected file integrity check")
            }

            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val finalSpeed = (sentBytes * 1000L) / elapsedMs
            logRepository.info("FILE", "Verified '$fileName' ($sentBytes B, sha256=${shaHex.take(12)}…)")
            onProgress?.invoke(1f, finalSpeed)
            if (recordInUi) {
                activityRepository.updateTransferProgress(
                    transferId = transferId,
                    progress = 1f,
                    status = TransferStatus.COMPLETED,
                    speedBytesPerSec = finalSpeed
                )
                activityRepository.log(
                    ActivityCategory.FILES,
                    "Sent to Mac",
                    fileName
                )
            }
            SendOutcome.Sent
        } catch (ce: CancellationException) {
            client.send(MessageTypes.FILE_DONE, FileDonePayload(transferId = transferId, totalBytes = 0L, sha256 = "", ok = false))
            SendOutcome.Cancelled
        } catch (err: Throwable) {
            if (client.connectionState.value !is ConnectionState.Connected) {
                logRepository.warn("FILE", "Send '$fileName' interrupted by Mac disconnect")
                return SendOutcome.Disconnected
            }
            val reason = err.message ?: "Transfer failed"
            logRepository.error("FILE", "Send '$fileName' failed: $reason")
            client.send(MessageTypes.FILE_DONE, FileDonePayload(transferId = transferId, totalBytes = 0L, sha256 = "", ok = false))
            if (recordInUi) {
                activityRepository.updateTransferProgress(
                    transferId = transferId,
                    progress = 0f,
                    status = TransferStatus.FAILED,
                    errorMessage = reason
                )
            }
            SendOutcome.Failed(reason)
        }
    }

    private fun readExactChunk(stream: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = stream.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    private suspend fun waitForAckWindowAndQueue(
        transferId: String,
        chunkIndex: Int,
        state: OutgoingTransferState
    ) {
        var loggedWindowWait = false
        while (chunkIndex - state.lastAckedNextIndex.get() >= MAX_IN_FLIGHT_CHUNKS) {
            if (client.connectionState.value !is ConnectionState.Connected) {
                error("Mac disconnected")
            }
            val elapsed = System.currentTimeMillis() - state.lastAckAtMs.get()
            if (elapsed >= ACK_TIMEOUT_MS) {
                error("Timed out waiting for file_ack at chunk $chunkIndex (20s)")
            }
            if (!loggedWindowWait) {
                loggedWindowWait = true
                logRepository.info(
                    "FILE",
                    "Window paused at chunk $chunkIndex (acked=${state.lastAckedNextIndex.get()}, id=$transferId)"
                )
            }
            val remaining = (ACK_TIMEOUT_MS - elapsed).coerceAtMost(300L).coerceAtLeast(25L)
            withTimeoutOrNull(remaining) { state.ackSignal.receive() }
        }

        var loggedQueueWait = false
        while (client.queueSize() > MAX_QUEUE_BYTES) {
            if (client.connectionState.value !is ConnectionState.Connected) {
                error("Mac disconnected")
            }
            val elapsed = System.currentTimeMillis() - state.lastAckAtMs.get()
            if (elapsed >= ACK_TIMEOUT_MS) {
                error("Socket send queue stalled above 4 MB at chunk $chunkIndex")
            }
            if (!loggedQueueWait) {
                loggedQueueWait = true
                logRepository.warn(
                    "FILE",
                    "OkHttp queue ${client.queueSize() / 1024} KB > 4 MB, pausing chunk $chunkIndex"
                )
            }
            delay(SEND_RETRY_DELAY_MS)
        }
    }

    private suspend fun sendChunkWithRetry(
        transferId: String,
        chunkIndex: Int,
        encoded: String,
        state: OutgoingTransferState
    ) {
        val payload = FileChunkPayload(
            transferId = transferId,
            index = chunkIndex,
            dataBase64 = encoded
        )
        var attempts = 0
        while (true) {
            if (client.send(MessageTypes.FILE_CHUNK, payload)) {
                return
            }
            attempts++
            val elapsed = System.currentTimeMillis() - state.lastAckAtMs.get()
            if (elapsed >= ACK_TIMEOUT_MS || client.connectionState.value !is ConnectionState.Connected) {
                error("Failed sending chunk $chunkIndex after $attempts attempts")
            }
            logRepository.warn("FILE", "send() returned false on chunk $chunkIndex (attempt $attempts), retrying in 50 ms")
            delay(SEND_RETRY_DELAY_MS)
        }
    }

    fun onFileAccept(payload: FileAcceptPayload) {
        val accepted = payload.isAccepted
        logRepository.info("FILE", "file_accept (id=${payload.transferId}, accept=$accepted)")
        outgoingTransfers[payload.transferId]?.acceptDeferred?.complete(accepted)
    }

    fun onFileAck(payload: FileAckPayload) {
        val state = outgoingTransfers[payload.transferId] ?: return
        state.lastAckAtMs.set(System.currentTimeMillis())
        state.lastAckedNextIndex.updateAndGet { current -> maxOf(current, payload.nextIndex) }
        state.ackSignal.trySend(Unit)
        logRepository.info("FILE", "file_ack (id=${payload.transferId}, nextIndex=${payload.nextIndex})")
    }

    fun onFileResult(payload: FileResultPayload) {
        logRepository.info(
            "FILE",
            "file_result (id=${payload.transferId}, ok=${payload.ok}, reason=${payload.reason ?: "none"})"
        )
        outgoingTransfers[payload.transferId]?.resultDeferred?.complete(payload)
    }

    fun onFileOffer(offer: FileOfferPayload) {
        receiveScope.launch {
            val autoAccept = pairingStore.settings.first().autoAcceptFiles
            if (!autoAccept) {
                logRepository.info("FILE", "Declined incoming '${offer.name}' (auto-accept OFF)")
                client.send(MessageTypes.FILE_ACCEPT, FileAcceptPayload(offer.transferId, accept = false))
                return@launch
            }

            runCatching {
                val safeName = sanitizeFilename(offer.name)
                val (outputStream, mediaUri, legacyFile) = createDestinationStream(safeName, offer.mime)
                incomingStreams[offer.transferId] = IncomingFileStream(
                    offer = offer.copy(name = safeName),
                    outputStream = outputStream,
                    digest = MessageDigest.getInstance("SHA-256"),
                    mediaStoreUri = mediaUri,
                    legacyFile = legacyFile
                )
                activityRepository.upsertTransfer(
                    TransferRecord(
                        transferId = offer.transferId,
                        name = safeName,
                        sizeBytes = offer.size,
                        mime = offer.mime,
                        direction = TransferDirection.FROM_MAC,
                        progress = 0f,
                        status = TransferStatus.TRANSFERRING,
                        savedUri = mediaUri?.toString()
                    )
                )
                client.send(MessageTypes.FILE_ACCEPT, FileAcceptPayload(offer.transferId, accept = true))
                logRepository.info("FILE", "Accepted incoming '$safeName' (${offer.size} B, totalChunks=${offer.totalChunks})")
            }.onFailure { err ->
                logRepository.error("FILE", "Failed accepting '${offer.name}': ${err.message}")
                client.send(MessageTypes.FILE_ACCEPT, FileAcceptPayload(offer.transferId, accept = false))
                activityRepository.upsertTransfer(
                    TransferRecord(
                        transferId = offer.transferId,
                        name = offer.name,
                        sizeBytes = offer.size,
                        mime = offer.mime,
                        direction = TransferDirection.FROM_MAC,
                        progress = 0f,
                        status = TransferStatus.FAILED,
                        errorMessage = "Transfer failed: ${err.message ?: "cannot create file"}"
                    )
                )
            }
        }
    }

    fun onFileChunk(chunk: FileChunkPayload) {
        receiveScope.launch {
            val streamState = incomingStreams[chunk.transferId] ?: run {
                logRepository.warn("FILE", "Chunk ${chunk.index} for unknown transferId=${chunk.transferId}")
                return@launch
            }

            if (chunk.index != streamState.nextExpectedIndex) {
                val reason = if (chunk.index < streamState.nextExpectedIndex) {
                    "Duplicate chunk ${chunk.index} (expected ${streamState.nextExpectedIndex})"
                } else {
                    "Missing chunk ${streamState.nextExpectedIndex} (got ${chunk.index})"
                }
                failIncomingTransfer(streamState, reason)
                return@launch
            }

            runCatching {
                val cleaned = chunk.dataBase64.filterNot { it.isWhitespace() }
                val bytes = Base64.decode(cleaned, Base64.NO_WRAP)
                streamState.outputStream.write(bytes)
                streamState.digest.update(bytes)
                streamState.bytesWritten += bytes.size
                streamState.nextExpectedIndex += 1
                streamState.chunksSinceLastAck += 1

                val isExpectedFinal = streamState.offer.totalChunks > 0 &&
                    streamState.nextExpectedIndex >= streamState.offer.totalChunks
                if (streamState.chunksSinceLastAck >= ACK_EVERY_N_CHUNKS || isExpectedFinal) {
                    streamState.chunksSinceLastAck = 0
                    client.send(
                        MessageTypes.FILE_ACK,
                        FileAckPayload(
                            transferId = chunk.transferId,
                            nextIndex = streamState.nextExpectedIndex
                        )
                    )
                    logRepository.info("FILE", "Sent file_ack nextIndex=${streamState.nextExpectedIndex} (id=${chunk.transferId})")
                }

                val elapsedMs = (System.currentTimeMillis() - streamState.startTimeMs).coerceAtLeast(1L)
                val speed = (streamState.bytesWritten * 1000L) / elapsedMs
                val progress = if (streamState.offer.size > 0L) {
                    (streamState.bytesWritten.toFloat() / streamState.offer.size.toFloat()).coerceIn(0f, 0.99f)
                } else {
                    0.5f
                }
                activityRepository.updateTransferProgress(
                    transferId = chunk.transferId,
                    progress = progress,
                    status = TransferStatus.TRANSFERRING,
                    speedBytesPerSec = speed
                )
            }.onFailure { err ->
                failIncomingTransfer(streamState, err.message ?: "Chunk write error")
            }
        }
    }

    fun onFileDone(done: FileDonePayload) {
        receiveScope.launch {
            val streamState = incomingStreams.remove(done.transferId) ?: return@launch
            if (done.ok == false) {
                deletePartialFile(streamState)
                val reason = "Cancelled by Mac"
                logRepository.warn("FILE", "Mac cancelled transfer '${streamState.offer.name}'")
                client.send(MessageTypes.FILE_RESULT, FileResultPayload(done.transferId, ok = false, reason = reason))
                activityRepository.updateTransferProgress(
                    transferId = done.transferId,
                    progress = 0f,
                    status = TransferStatus.FAILED,
                    errorMessage = "Transfer failed: $reason"
                )
                return@launch
            }

            if (streamState.chunksSinceLastAck > 0) {
                streamState.chunksSinceLastAck = 0
                client.send(
                    MessageTypes.FILE_ACK,
                    FileAckPayload(done.transferId, nextIndex = streamState.nextExpectedIndex)
                )
            }

            runCatching {
                streamState.outputStream.flush()
                streamState.outputStream.close()

                val expectedBytes = if (streamState.offer.size > 0L) streamState.offer.size else done.totalBytes
                if (expectedBytes > 0L && streamState.bytesWritten != expectedBytes) {
                    error("Size mismatch: expected $expectedBytes B, got ${streamState.bytesWritten} B")
                }
                if (done.totalBytes > 0L && streamState.bytesWritten != done.totalBytes) {
                    error("Total byte mismatch: done=${done.totalBytes} B, written=${streamState.bytesWritten} B")
                }

                val actualSha = streamState.digest.digest().toHexString()
                if (done.sha256.isNotBlank() && !actualSha.equals(done.sha256, ignoreCase = true)) {
                    error("SHA-256 mismatch (expected ${done.sha256.take(12)}…, got ${actualSha.take(12)}…)")
                }

                val finalUri = finalizeIncomingDestination(streamState)
                val elapsedMs = (System.currentTimeMillis() - streamState.startTimeMs).coerceAtLeast(1L)
                val speed = (streamState.bytesWritten * 1000L) / elapsedMs

                logRepository.info(
                    "FILE",
                    "Verified & saved '${streamState.offer.name}' (${streamState.bytesWritten} B, sha256=${actualSha.take(12)}…)"
                )
                client.send(MessageTypes.FILE_RESULT, FileResultPayload(done.transferId, ok = true))

                activityRepository.updateTransferProgress(
                    transferId = done.transferId,
                    progress = 1f,
                    status = TransferStatus.COMPLETED,
                    speedBytesPerSec = speed,
                    savedUri = finalUri?.toString()
                )
                activityRepository.log(
                    ActivityCategory.FILES,
                    "Received ${streamState.offer.name}",
                    "Saved to Download/PhoneLink"
                )
                showReceivedNotification(streamState.offer.name, streamState.offer.mime, finalUri)
            }.onFailure { err ->
                val reason = err.message ?: "Verification failed"
                deletePartialFile(streamState)
                logRepository.error("FILE", "Transfer failed '${streamState.offer.name}': $reason")
                client.send(MessageTypes.FILE_RESULT, FileResultPayload(done.transferId, ok = false, reason = reason))
                activityRepository.updateTransferProgress(
                    transferId = done.transferId,
                    progress = 0f,
                    status = TransferStatus.FAILED,
                    errorMessage = "Transfer failed: $reason"
                )
            }
        }
    }

    private fun failIncomingTransfer(streamState: IncomingFileStream, reason: String) {
        incomingStreams.remove(streamState.offer.transferId)
        deletePartialFile(streamState)
        logRepository.error("FILE", "Incoming '${streamState.offer.name}' failed: $reason")
        client.send(
            MessageTypes.FILE_RESULT,
            FileResultPayload(streamState.offer.transferId, ok = false, reason = reason)
        )
        activityRepository.updateTransferProgress(
            transferId = streamState.offer.transferId,
            progress = 0f,
            status = TransferStatus.FAILED,
            errorMessage = "Transfer failed: $reason"
        )
    }

    private fun deletePartialFile(streamState: IncomingFileStream) {
        runCatching { streamState.outputStream.close() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && streamState.mediaStoreUri != null) {
            runCatching { context.contentResolver.delete(streamState.mediaStoreUri, null, null) }
        } else {
            runCatching { streamState.legacyFile?.delete() }
        }
    }

    private fun finalizeIncomingDestination(streamState: IncomingFileStream): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && streamState.mediaStoreUri != null) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            context.contentResolver.update(streamState.mediaStoreUri, values, null, null)
            return streamState.mediaStoreUri
        }
        val file = streamState.legacyFile ?: return streamState.mediaStoreUri
        MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf(streamState.offer.mime.ifBlank { "*/*" }),
            null
        )
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrElse { Uri.fromFile(file) }
    }

    private fun showReceivedNotification(fileName: String, mime: String, fileUri: Uri?) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            PhoneLinkService.CHANNEL_TRANSFERS,
            context.getString(R.string.notification_channel_transfers),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        manager.createNotificationChannel(channel)

        val openPendingIntent = fileUri?.let { uri ->
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime.ifBlank { "*/*" })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            PendingIntent.getActivity(
                context,
                fileName.hashCode(),
                viewIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        val notif = NotificationCompat.Builder(context, PhoneLinkService.CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_stat_phonelink)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle("Received $fileName")
            .setContentText("Saved to Download/PhoneLink")
            .setAutoCancel(true)
            .apply {
                if (openPendingIntent != null) {
                    setContentIntent(openPendingIntent)
                    addAction(0, context.getString(R.string.action_open), openPendingIntent)
                }
            }
            .build()

        manager.notify(fileName.hashCode() and 0x7FFFFFFF, notif)
    }

    private fun createDestinationStream(fileName: String, mime: String): Triple<OutputStream, Uri?, File?> {
        val resolvedMime = mime.ifBlank { "application/octet-stream" }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PhoneLink")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore download entry")
            val out = context.contentResolver.openOutputStream(uri)
                ?: error("Failed to open MediaStore output stream")
            Triple(out, uri, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "PhoneLink"
            )
            if (!dir.exists()) dir.mkdirs()
            val file = uniqueFile(dir, fileName)
            Triple(FileOutputStream(file), null, file)
        }
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }

    private data class UriMeta(val name: String, val size: Long, val mime: String)

    private fun resolveUriMetadata(uri: Uri): UriMeta {
        var name = uri.lastPathSegment ?: "file_${System.currentTimeMillis()}"
        var size = -1L

        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        if (size <= 0L) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            }
        }
        val cleanName = sanitizeFilename(name)
        val mime = resolveMimeType(uri, cleanName)
        return UriMeta(cleanName, size.coerceAtLeast(0L), mime)
    }

    private fun resolveMimeType(uri: Uri, fileName: String): String {
        val resolverType = context.contentResolver.getType(uri)?.takeIf { it.isNotBlank() }
        if (resolverType != null && resolverType != "application/octet-stream") {
            return resolverType
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val mapped = if (ext.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        } else {
            null
        }
        return mapped ?: resolverType ?: "application/octet-stream"
    }

    private fun sanitizeFilename(raw: String): String {
        val last = raw.substringAfterLast('/').substringAfterLast('\\')
        return last.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file_${System.currentTimeMillis()}" }
    }

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }

    companion object {
        const val CHUNK_SIZE_BYTES = 49152
        const val MAX_IN_FLIGHT_CHUNKS = 16
        const val ACK_EVERY_N_CHUNKS = 8
        const val ACK_TIMEOUT_MS = 20_000L
        const val MAX_QUEUE_BYTES = 4L * 1024L * 1024L
        const val SEND_RETRY_DELAY_MS = 50L
        const val CHANNEL_TRANSFERS = "phonelink_transfers"
    }
}

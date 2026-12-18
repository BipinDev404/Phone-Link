package com.example.data

import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ActivityCategory {
    FILES,
    MESSAGES,
    SYNC
}

data class ActivityEntry(
    val id: String = UUID.randomUUID().toString(),
    val category: ActivityCategory,
    val title: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis()
)

enum class TransferDirection {
    TO_MAC,
    FROM_MAC
}

enum class TransferStatus {
    PENDING,
    TRANSFERRING,
    COMPLETED,
    FAILED
}

data class TransferRecord(
    val transferId: String,
    val name: String,
    val sizeBytes: Long,
    val mime: String,
    val direction: TransferDirection,
    val progress: Float,
    val status: TransferStatus,
    val speedBytesPerSec: Long = 0L,
    val sourceUri: String? = null,
    val savedUri: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val errorMessage: String? = null
)

class ActivityRepository {
    private val _activities = MutableStateFlow<List<ActivityEntry>>(emptyList())
    val activities: StateFlow<List<ActivityEntry>> = _activities.asStateFlow()

    private val _transfers = MutableStateFlow<List<TransferRecord>>(emptyList())
    val transfers: StateFlow<List<TransferRecord>> = _transfers.asStateFlow()

    fun log(category: ActivityCategory, title: String, detail: String) {
        val entry = ActivityEntry(
            category = category,
            title = title,
            detail = detail
        )
        _activities.update { current ->
            (listOf(entry) + current).take(120)
        }
    }

    fun upsertTransfer(record: TransferRecord) {
        _transfers.update { current ->
            val filtered = current.filterNot { it.transferId == record.transferId }
            (listOf(record) + filtered).take(50)
        }
    }

    fun updateTransferProgress(
        transferId: String,
        progress: Float,
        status: TransferStatus,
        speedBytesPerSec: Long = 0L,
        savedUri: String? = null,
        errorMessage: String? = null
    ) {
        _transfers.update { current ->
            current.map { item ->
                if (item.transferId == transferId) {
                    item.copy(
                        progress = progress.coerceIn(0f, 1f),
                        status = status,
                        speedBytesPerSec = speedBytesPerSec,
                        savedUri = savedUri ?: item.savedUri,
                        errorMessage = errorMessage
                    )
                } else {
                    item
                }
            }
        }
    }

    fun dismissActivity(id: String) {
        _activities.update { current -> current.filterNot { it.id == id } }
    }

    fun dismissTransfer(transferId: String) {
        _transfers.update { current -> current.filterNot { it.transferId == transferId } }
    }

    fun clearActivities() {
        _activities.value = emptyList()
    }
}

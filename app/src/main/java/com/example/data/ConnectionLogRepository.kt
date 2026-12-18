package com.example.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class LogLevel {
    INFO,
    WARN,
    ERROR
}

data class ConnectionLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val level: LogLevel,
    val tag: String,
    val message: String
) {
    fun formatLine(): String {
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return "[${fmt.format(Date(timestampMs))}] [$tag] $message"
    }
}

data class IpDiagnosticResult(
    val ip: String,
    val port: Int,
    val tcpConnected: Boolean,
    val webSocketOpened: Boolean,
    val helloAckReceived: Boolean,
    val helloAckOk: Boolean = false,
    val explanation: String
)

class ConnectionLogRepository {
    private val _logs = MutableStateFlow<List<ConnectionLogEntry>>(emptyList())
    val logs: StateFlow<List<ConnectionLogEntry>> = _logs.asStateFlow()

    private val _lastSentType = MutableStateFlow<String?>(null)
    val lastSentType: StateFlow<String?> = _lastSentType.asStateFlow()

    private val _lastReceivedType = MutableStateFlow<String?>(null)
    val lastReceivedType: StateFlow<String?> = _lastReceivedType.asStateFlow()

    fun recordSent(type: String) {
        _lastSentType.value = type
    }

    fun recordReceived(type: String) {
        _lastReceivedType.value = type
    }

    fun info(tag: String, message: String) = append(LogLevel.INFO, tag, message)

    fun warn(tag: String, message: String) = append(LogLevel.WARN, tag, message)

    fun error(tag: String, message: String) = append(LogLevel.ERROR, tag, message)

    private fun append(level: LogLevel, tag: String, message: String) {
        val entry = ConnectionLogEntry(level = level, tag = tag, message = message)
        _logs.update { current ->
            (current + entry).takeLast(500)
        }
    }

    fun exportText(): String {
        return _logs.value.joinToString(separator = "\n") { it.formatLine() }
    }

    fun clear() {
        _logs.value = emptyList()
    }
}

package com.example.network

import android.os.Build
import com.example.data.ConnectionLogRepository
import com.example.data.IpDiagnosticResult
import com.example.data.PairingConfig
import com.example.protocol.HelloPayload
import com.example.protocol.IncomingMessage
import com.example.protocol.MessageTypes
import com.example.protocol.ProtocolCodec
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

sealed interface ConnectionState {
    data class Idle(val isPaired: Boolean) : ConnectionState
    data class Connecting(val ip: String, val attempt: Int = 1) : ConnectionState
    data class SocketOpen(val ip: String) : ConnectionState
    data class Handshaking(val ip: String) : ConnectionState
    data class Connected(val macName: String, val ip: String) : ConnectionState
    data class Failed(
        val reason: String,
        val isBadToken: Boolean = false,
        val retryInSeconds: Int? = null
    ) : ConnectionState
}

class PhoneLinkClient(
    private val logRepository: ConnectionLogRepository,
    private val onMacNameUpdated: (String) -> Unit = {},
    private val onLastWorkingIp: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Single OkHttpClient shared across the app per contract
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle(isPaired = false))
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val incomingChannel = Channel<IncomingMessage>(Channel.UNLIMITED)
    val incomingMessages: Flow<IncomingMessage> = incomingChannel.receiveAsFlow()

    private var activeSocket: WebSocket? = null
    private var activeIp: String = ""
    private val racingSockets = mutableListOf<WebSocket>()
    private var attemptToken = AtomicInteger(0)

    private var currentConfig: PairingConfig = PairingConfig()
    private var autoReconnectEnabled: Boolean = true
    private val manuallyDisconnected = AtomicBoolean(false)
    private val badTokenRejected = AtomicBoolean(false)
    private val lastReceivedMs = AtomicLong(0L)

    private var reconnectAttempt = 0
    private var reconnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var handshakeTimeoutJob: Job? = null
    private var lastFailureReason: String? = null

    private fun setState(newState: ConnectionState) {
        val prev = _connectionState.value
        _connectionState.value = newState
        if (prev::class != newState::class || prev != newState) {
            val label = when (newState) {
                is ConnectionState.Idle -> "idle (paired=${newState.isPaired})"
                is ConnectionState.Connecting -> "connecting (${newState.ip})"
                is ConnectionState.SocketOpen -> "socket_open (${newState.ip})"
                is ConnectionState.Handshaking -> "handshaking (${newState.ip})"
                is ConnectionState.Connected -> "connected (${newState.macName} @ ${newState.ip})"
                is ConnectionState.Failed -> "failed (${newState.reason})"
            }
            logRepository.info("STATE", label)
        }
    }

    @Synchronized
    fun updateConfig(config: PairingConfig, autoReconnect: Boolean) {
        val configChanged = config.ips != currentConfig.ips ||
            config.port != currentConfig.port ||
            config.pairToken != currentConfig.pairToken
        currentConfig = config
        autoReconnectEnabled = autoReconnect

        if (!config.isPaired) {
            badTokenRejected.set(false)
            manuallyDisconnected.set(false)
            cancelAllTimersAndSockets()
            setState(ConnectionState.Idle(isPaired = false))
            return
        }

        if (configChanged) {
            badTokenRejected.set(false)
            manuallyDisconnected.set(false)
            reconnectAttempt = 0
            lastFailureReason = null
            connectNow()
        }
    }

    @Synchronized
    fun connectNow() {
        val config = currentConfig
        if (!config.isPaired) {
            setState(ConnectionState.Idle(isPaired = false))
            return
        }
        badTokenRejected.set(false)
        manuallyDisconnected.set(false)
        lastFailureReason = null
        reconnectJob?.cancel()
        startConnectionRace(config)
    }

    @Synchronized
    fun disconnect(manual: Boolean = true) {
        manuallyDisconnected.set(manual)
        cancelAllTimersAndSockets()
        if (!currentConfig.isPaired) {
            setState(ConnectionState.Idle(isPaired = false))
        } else if (badTokenRejected.get()) {
            setState(ConnectionState.Failed("Wrong pairing token. Scan the QR again.", isBadToken = true))
        } else {
            setState(ConnectionState.Idle(isPaired = true))
        }
    }

    @Synchronized
    fun onNetworkAvailable() {
        if (!currentConfig.isPaired || manuallyDisconnected.get() || badTokenRejected.get()) return
        val state = _connectionState.value
        if (state is ConnectionState.Idle || state is ConnectionState.Failed) {
            logRepository.info("NET", "Network changed — retrying connection immediately")
            reconnectAttempt = 0
            reconnectJob?.cancel()
            startConnectionRace(currentConfig)
        }
    }

    fun sendEnvelope(jsonText: String, messageType: String): Boolean {
        val ws = activeSocket
        if (ws == null) {
            logRepository.error("SEND", "$messageType failed: socket is not open")
            return false
        }
        val ok = ws.send(jsonText)
        if (ok) {
            logRepository.recordSent(messageType)
            logRepository.info("SEND", messageType)
        } else {
            logRepository.error("SEND", "$messageType failed: webSocket.send returned false")
        }
        return ok
    }

    fun queueSize(): Long = activeSocket?.queueSize() ?: 0L

    inline fun <reified T> send(type: String, payload: T): Boolean {
        return sendEnvelope(ProtocolCodec.encode(type, payload), type)
    }

    fun sendEmpty(type: String): Boolean {
        return sendEnvelope(ProtocolCodec.encodeEmpty(type), type)
    }

    private fun cancelAllTimersAndSockets() {
        attemptToken.incrementAndGet()
        reconnectJob?.cancel()
        watchdogJob?.cancel()
        connectTimeoutJob?.cancel()
        handshakeTimeoutJob?.cancel()
        activeSocket?.close(1000, "Closing")
        activeSocket = null
        activeIp = ""
        racingSockets.forEach { it.cancel() }
        racingSockets.clear()
    }

    private fun startConnectionRace(config: PairingConfig) {
        cancelAllTimersAndSockets()
        val usableIps = config.ips.filter { ProtocolCodec.isUsableMacIp(it) }.distinct()
        if (usableIps.isEmpty()) {
            setState(ConnectionState.Failed("Invalid QR code"))
            return
        }

        val currentAttemptId = attemptToken.incrementAndGet()
        val orderedIps = buildOrderedIps(usableIps, config.lastWorkingIp)
        logRepository.info("TRY", "Trying IPs: ${orderedIps.joinToString(", ")} on port ${config.port}")

        // 10-second overall connecting deadline so UI never shows Connecting forever
        connectTimeoutJob = scope.launch {
            delay(10_000L)
            if (isActive && attemptToken.get() == currentAttemptId) {
                val state = _connectionState.value
                if (state is ConnectionState.Connecting ||
                    state is ConnectionState.SocketOpen ||
                    state is ConnectionState.Handshaking
                ) {
                    val primary = orderedIps.first()
                    val reason = lastFailureReason
                        ?: "Timed out reaching $primary:${config.port}. Check that both are on the same Wi-Fi."
                    logRepository.warn("TIMEOUT", "10s connect deadline reached: $reason")
                    closeRaceOnly()
                    scheduleReconnectWithReason(reason)
                }
            }
        }

        val lastIp = config.lastWorkingIp.takeIf { it.isNotBlank() && it in usableIps }
        if (lastIp != null && usableIps.size > 1 && reconnectAttempt > 0) {
            // On reconnect: try last working IP first; if it fails or takes 3s, race all others in parallel
            setState(ConnectionState.Connecting(lastIp, reconnectAttempt + 1))
            launchWebSocketAttempt(lastIp, config, currentAttemptId) {
                val others = usableIps.filter { it != lastIp }
                if (attemptToken.get() == currentAttemptId && activeSocket == null && others.isNotEmpty()) {
                    logRepository.info("TRY", "Last IP $lastIp failed; racing remaining: ${others.joinToString(", ")}")
                    setState(ConnectionState.Connecting(others.first(), reconnectAttempt + 1))
                    others.forEach { ip -> launchWebSocketAttempt(ip, config, currentAttemptId) }
                }
            }
        } else {
            // Initial connect (or single IP): try ALL IPs in parallel with 3s connectTimeout
            setState(ConnectionState.Connecting(orderedIps.first(), reconnectAttempt + 1))
            orderedIps.forEach { ip ->
                launchWebSocketAttempt(ip, config, currentAttemptId)
            }
        }
    }

    private fun buildOrderedIps(ips: List<String>, lastWorkingIp: String): List<String> {
        return if (lastWorkingIp.isNotBlank() && lastWorkingIp in ips) {
            listOf(lastWorkingIp) + ips.filter { it != lastWorkingIp }
        } else {
            ips
        }
    }

    private fun closeRaceOnly() {
        attemptToken.incrementAndGet()
        watchdogJob?.cancel()
        handshakeTimeoutJob?.cancel()
        activeSocket?.cancel()
        activeSocket = null
        activeIp = ""
        racingSockets.forEach { it.cancel() }
        racingSockets.clear()
    }

    private fun launchWebSocketAttempt(
        ip: String,
        config: PairingConfig,
        attemptId: Int,
        onAttemptFailedBeforeOpen: (() -> Unit)? = null
    ) {
        val url = config.wsUrlFor(ip)
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: IllegalArgumentException) {
            logRepository.error("WS", "Invalid URL $url: ${e.message}")
            onAttemptFailedBeforeOpen?.invoke()
            return
        }

        val opened = AtomicBoolean(false)
        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                logRepository.info("WS", "onOpen $url (HTTP ${response.code})")
                synchronized(this@PhoneLinkClient) {
                    if (attemptToken.get() != attemptId || activeSocket != null) {
                        logRepository.info("WS", "Closing extra socket $url")
                        ws.close(1000, "Another IP connected first")
                        return
                    }
                    opened.set(true)
                    activeSocket = ws
                    activeIp = ip
                    racingSockets.filter { it !== ws }.forEach { it.cancel() }
                    racingSockets.clear()
                }

                val now = System.currentTimeMillis()
                lastReceivedMs.set(now)
                setState(ConnectionState.SocketOpen(ip))
                startWatchdog(ws, ip, config.port, attemptId)

                setState(ConnectionState.Handshaking(ip))
                startHandshakeTimeout(ws, ip, config.port, attemptId)

                val model = Build.MODEL.ifBlank { Build.DEVICE }.ifBlank { "Android" }
                val hello = HelloPayload(
                    token = config.pairToken,
                    deviceName = model,
                    model = model,
                    androidVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
                    appVersion = "1"
                )
                val encodedHello = ProtocolCodec.encode(MessageTypes.HELLO, hello)
                val sent = ws.send(encodedHello)
                if (sent) logRepository.recordSent(MessageTypes.HELLO)
                logRepository.info("SEND", "hello (sent=$sent)")
            }

            override fun onMessage(ws: WebSocket, text: String) {
                synchronized(this@PhoneLinkClient) {
                    if (ws !== activeSocket) return
                }
                lastReceivedMs.set(System.currentTimeMillis())

                val message = ProtocolCodec.decode(text) { err ->
                    logRepository.error("JSON", err)
                } ?: return

                logRepository.recordReceived(message.envelope.type)
                logRepository.info("RECV", message.envelope.type)

                when (message) {
                    is IncomingMessage.Ping -> {
                        val sent = ws.send(ProtocolCodec.encodeEmpty(MessageTypes.PONG))
                        if (sent) logRepository.recordSent(MessageTypes.PONG)
                        logRepository.info("SEND", "pong (sent=$sent)")
                    }
                    is IncomingMessage.Pong -> Unit
                    is IncomingMessage.HelloAck -> {
                        handshakeTimeoutJob?.cancel()
                        connectTimeoutJob?.cancel()
                        if (message.payload.ok) {
                            reconnectAttempt = 0
                            lastFailureReason = null
                            val resolvedName = message.payload.macName?.takeIf { it.isNotBlank() }
                                ?: currentConfig.macName.ifBlank { ip }
                            onMacNameUpdated(resolvedName)
                            onLastWorkingIp(ip)
                            setState(ConnectionState.Connected(resolvedName, ip))
                        } else {
                            badTokenRejected.set(true)
                            manuallyDisconnected.set(true)
                            val reason = "Wrong pairing token. Scan the QR again."
                            logRepository.error("AUTH", "hello_ack rejected: ${message.payload.reason ?: "bad_token"}")
                            cancelAllTimersAndSockets()
                            setState(ConnectionState.Failed(reason, isBadToken = true))
                            ws.close(1000, "Bad token")
                            return
                        }
                    }
                    else -> Unit
                }
                incomingChannel.trySend(message)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                logRepository.info("WS", "onClosing $url code=$code reason=$reason")
                ws.close(code, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                logRepository.info("WS", "onClosed $url code=$code reason=$reason")
                handleSocketFailureOrClose(ws, ip, config.port, attemptId, null, opened.get(), onAttemptFailedBeforeOpen)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                logRepository.error("WS", "onFailure $url: ${t.javaClass.simpleName}: ${t.message}")
                handleSocketFailureOrClose(ws, ip, config.port, attemptId, t, opened.get(), onAttemptFailedBeforeOpen)
            }
        }

        val ws = okHttpClient.newWebSocket(request, listener)
        synchronized(this) {
            if (attemptToken.get() == attemptId && activeSocket == null) {
                racingSockets.add(ws)
            } else {
                ws.cancel()
            }
        }
    }

    @Synchronized
    private fun handleSocketFailureOrClose(
        ws: WebSocket,
        ip: String,
        port: Int,
        attemptId: Int,
        error: Throwable?,
        wasOpened: Boolean,
        onAttemptFailedBeforeOpen: (() -> Unit)?
    ) {
        racingSockets.remove(ws)
        if (attemptToken.get() != attemptId) return

        val reason = if (error != null) mapFailureReason(ip, port, error) else "Disconnected from $ip:$port."
        lastFailureReason = reason

        if (ws === activeSocket) {
            activeSocket = null
            activeIp = ""
            watchdogJob?.cancel()
            handshakeTimeoutJob?.cancel()
            connectTimeoutJob?.cancel()
            handleTerminated(reason)
        } else if (!wasOpened) {
            onAttemptFailedBeforeOpen?.invoke()
            if (racingSockets.isEmpty() && activeSocket == null) {
                connectTimeoutJob?.cancel()
                handleTerminated(reason)
            }
        }
    }

    private fun startHandshakeTimeout(ws: WebSocket, ip: String, port: Int, attemptId: Int) {
        handshakeTimeoutJob?.cancel()
        handshakeTimeoutJob = scope.launch {
            delay(5_000L)
            if (isActive && attemptToken.get() == attemptId && activeSocket === ws) {
                if (_connectionState.value is ConnectionState.Handshaking) {
                    val reason = "Mac at $ip:$port did not reply to hello in time."
                    logRepository.error("HANDSHAKE", reason)
                    closeRaceOnly()
                    scheduleReconnectWithReason(reason)
                }
            }
        }
    }

    private fun startWatchdog(ws: WebSocket, ip: String, port: Int, attemptId: Int) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive && attemptToken.get() == attemptId && activeSocket === ws) {
                delay(5_000L)
                val silenceMs = System.currentTimeMillis() - lastReceivedMs.get()
                if (silenceMs > SILENCE_TIMEOUT_MS) {
                    val reason = "No response from $ip:$port for 40 seconds."
                    logRepository.warn("KEEPALIVE", reason)
                    closeRaceOnly()
                    scheduleReconnectWithReason(reason)
                    break
                }
            }
        }
    }

    @Synchronized
    private fun handleTerminated(reason: String) {
        if (!currentConfig.isPaired) {
            setState(ConnectionState.Idle(isPaired = false))
            return
        }
        if (badTokenRejected.get()) {
            setState(ConnectionState.Failed("Wrong pairing token. Scan the QR again.", isBadToken = true))
            return
        }
        if (manuallyDisconnected.get() || !autoReconnectEnabled) {
            setState(ConnectionState.Idle(isPaired = true))
            return
        }
        scheduleReconnectWithReason(reason)
    }

    @Synchronized
    private fun scheduleReconnectWithReason(reason: String) {
        if (!currentConfig.isPaired || manuallyDisconnected.get() || badTokenRejected.get() || !autoReconnectEnabled) {
            return
        }
        reconnectJob?.cancel()
        val delaySeconds = when (reconnectAttempt) {
            0 -> 1
            1 -> 2
            2 -> 4
            3 -> 8
            else -> 15
        }
        reconnectAttempt += 1
        setState(ConnectionState.Failed(reason = reason, isBadToken = false, retryInSeconds = delaySeconds))
        reconnectJob = scope.launch {
            delay(delaySeconds * 1000L)
            if (isActive && !manuallyDisconnected.get() && !badTokenRejected.get() && currentConfig.isPaired) {
                startConnectionRace(currentConfig)
            }
        }
    }

    private fun mapFailureReason(ip: String, port: Int, t: Throwable): String {
        val msg = t.message?.lowercase().orEmpty()
        return when {
            t is SocketTimeoutException || msg.contains("timeout") || msg.contains("timed out") ->
                "Timed out reaching $ip:$port. Check that both are on the same Wi-Fi."
            (t is ConnectException && msg.contains("refused")) || msg.contains("econnrefused") ->
                "Mac refused the connection (is PhoneLink open on the Mac?)"
            t is NoRouteToHostException || msg.contains("ehostunreach") || msg.contains("enetunreach") ->
                "Cannot reach $ip:$port. Check that both are on the same Wi-Fi or hotspot."
            else ->
                "Could not connect to $ip:$port (${t.message ?: t.javaClass.simpleName})."
        }
    }

    suspend fun runDiagnostics(config: PairingConfig): List<IpDiagnosticResult> = withContext(Dispatchers.IO) {
        val usableIps = config.ips.filter { ProtocolCodec.isUsableMacIp(it) }.distinct()
        if (usableIps.isEmpty()) {
            return@withContext emptyList()
        }
        logRepository.info("DIAG", "Testing ${usableIps.size} IP(s) on port ${config.port}")
        usableIps.map { ip -> testSingleIp(ip, config.port, config.pairToken) }
    }

    private suspend fun testSingleIp(ip: String, port: Int, token: String): IpDiagnosticResult {
        var tcpOk = false
        var tcpErr: String? = null
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), 3000)
            }
            tcpOk = true
            logRepository.info("DIAG", "TCP $ip:$port OK")
        } catch (e: Exception) {
            tcpErr = mapFailureReason(ip, port, e)
            logRepository.warn("DIAG", "TCP $ip:$port failed: ${e.message}")
        }

        if (!tcpOk) {
            return IpDiagnosticResult(
                ip = ip,
                port = port,
                tcpConnected = false,
                webSocketOpened = false,
                helloAckReceived = false,
                explanation = tcpErr ?: "TCP connection failed."
            )
        }

        val wsOpened = AtomicBoolean(false)
        val resultDeferred = CompletableDeferred<IpDiagnosticResult>()
        val url = "ws://$ip:$port/"
        val request = Request.Builder().url(url).build()

        val ws = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                wsOpened.set(true)
                logRepository.info("DIAG", "WS opened $url")
                val model = Build.MODEL.ifBlank { "Android" }
                val hello = HelloPayload(
                    token = token,
                    deviceName = model,
                    model = model,
                    androidVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
                    appVersion = "1"
                )
                webSocket.send(ProtocolCodec.encode(MessageTypes.HELLO, hello))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = ProtocolCodec.decode(text)
                if (msg is IncomingMessage.HelloAck) {
                    val ok = msg.payload.ok
                    val explanation = if (ok) {
                        "Connected cleanly to ${msg.payload.macName ?: ip}."
                    } else {
                        "WebSocket opened, but Mac rejected token (${msg.payload.reason ?: "bad_token"})."
                    }
                    logRepository.info("DIAG", "hello_ack from $ip: ok=$ok")
                    resultDeferred.complete(
                        IpDiagnosticResult(
                            ip = ip,
                            port = port,
                            tcpConnected = true,
                            webSocketOpened = true,
                            helloAckReceived = true,
                            helloAckOk = ok,
                            explanation = explanation
                        )
                    )
                    webSocket.close(1000, "Diagnostic complete")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!resultDeferred.isCompleted) {
                    resultDeferred.complete(
                        IpDiagnosticResult(
                            ip = ip,
                            port = port,
                            tcpConnected = true,
                            webSocketOpened = wsOpened.get(),
                            helloAckReceived = false,
                            explanation = mapFailureReason(ip, port, t)
                        )
                    )
                }
            }
        })

        val timed = withTimeoutOrNull(4_000L) { resultDeferred.await() }
        if (timed == null) {
            ws.cancel()
            return IpDiagnosticResult(
                ip = ip,
                port = port,
                tcpConnected = true,
                webSocketOpened = wsOpened.get(),
                helloAckReceived = false,
                explanation = if (wsOpened.get()) {
                    "WebSocket opened, but Mac did not send hello_ack within 4s."
                } else {
                    "TCP port open, but WebSocket handshake timed out."
                }
            )
        }
        return timed
    }

    companion object {
        const val SILENCE_TIMEOUT_MS = 40_000L
    }
}

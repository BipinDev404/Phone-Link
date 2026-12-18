package com.example.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.example.data.ActivityCategory
import com.example.data.ActivityRepository
import com.example.data.ConnectionLogRepository
import com.example.network.PhoneLinkClient
import com.example.protocol.CallActionPayload
import com.example.protocol.CallActionResultPayload
import com.example.protocol.CallStatePayload
import com.example.protocol.MessageTypes
import com.example.protocol.PermissionMissingPayload

class CallHandler(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val smsHandler: SmsHandler,
    private val activityRepository: ActivityRepository,
    private val logRepository: ConnectionLogRepository
) {
    private val telephonyManager = context.getSystemService(TelephonyManager::class.java)
    private val telecomManager = context.getSystemService(TelecomManager::class.java)

    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var phoneStateListener: PhoneStateListener? = null
    private var lastState: String = ""
    private var lastNumber: String = ""
    private var currentDirection: String = "incoming"
    private var lastDialedNumber: String = ""
    private var lastDialedAtMs: Long = 0L

    fun start() {
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) {
            logRepository.warn("CALL", "READ_PHONE_STATE missing; call state listener inactive")
            return
        }
        if (telephonyManager == null) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (telephonyCallback == null) {
                val cb = CallStateCallback()
                runCatching {
                    telephonyManager.registerTelephonyCallback(context.mainExecutor, cb)
                    telephonyCallback = cb
                    logRepository.info("CALL", "Registered TelephonyCallback (API 31+)")
                }.onFailure { err ->
                    logRepository.error("CALL", "registerTelephonyCallback failed: ${err.message}")
                }
            }
        } else {
            if (phoneStateListener == null) {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        onRawCallStateChanged(state, phoneNumber.orEmpty())
                    }
                }
                runCatching {
                    @Suppress("DEPRECATION")
                    telephonyManager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                    phoneStateListener = listener
                    logRepository.info("CALL", "Registered PhoneStateListener")
                }.onFailure { err ->
                    logRepository.error("CALL", "PhoneStateListener failed: ${err.message}")
                }
            }
        }
    }

    fun stop() {
        if (telephonyManager == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (telephonyCallback as? TelephonyCallback)?.let {
                runCatching { telephonyManager.unregisterTelephonyCallback(it) }
            }
            telephonyCallback = null
        } else {
            @Suppress("DEPRECATION")
            phoneStateListener?.let {
                runCatching { telephonyManager.listen(it, PhoneStateListener.LISTEN_NONE) }
            }
            phoneStateListener = null
        }
    }

    fun onBroadcastCallState(extraState: String?, number: String?) {
        val mapped = when (extraState) {
            TelephonyManager.EXTRA_STATE_RINGING -> "ringing"
            TelephonyManager.EXTRA_STATE_OFFHOOK -> "offhook"
            else -> "idle"
        }
        emitCallState(mapped, number.orEmpty())
    }

    private fun onRawCallStateChanged(state: Int, number: String) {
        val stateName = when (state) {
            TelephonyManager.CALL_STATE_RINGING -> "ringing"
            TelephonyManager.CALL_STATE_OFFHOOK -> "offhook"
            else -> "idle"
        }
        emitCallState(stateName, number)
    }

    @Synchronized
    private fun emitCallState(state: String, number: String) {
        if ((lastState.isEmpty() || lastState == "idle")) {
            when (state) {
                "ringing" -> currentDirection = "incoming"
                "offhook" -> currentDirection = "outgoing"
            }
        }

        val resolvedNumber = when {
            number.isNotBlank() -> number
            state == "idle" -> ""
            lastNumber.isNotBlank() -> lastNumber
            currentDirection == "outgoing" &&
                lastDialedNumber.isNotBlank() &&
                (System.currentTimeMillis() - lastDialedAtMs) < 30_000L -> lastDialedNumber
            else -> ""
        }

        if (state == lastState && resolvedNumber == lastNumber) return
        lastState = state
        lastNumber = resolvedNumber

        val contactName = if (resolvedNumber.isNotBlank()) {
            smsHandler.resolveContactName(resolvedNumber)
        } else null

        val payload = CallStatePayload(
            state = state,
            number = resolvedNumber,
            name = contactName,
            direction = currentDirection
        )
        client.send(MessageTypes.CALL_STATE, payload)
        logRepository.info(
            "CALL",
            "Sent call_state state=$state dir=$currentDirection number=${resolvedNumber.ifBlank { "unknown" }}"
        )

        if (state != "idle") {
            val label = contactName ?: resolvedNumber.ifBlank { "Unknown caller" }
            activityRepository.log(
                ActivityCategory.MESSAGES,
                "Call $state ($currentDirection)",
                label
            )
        } else {
            currentDirection = "incoming"
            lastDialedNumber = ""
        }
    }

    fun handleCallAction(payload: CallActionPayload) {
        val action = payload.action.lowercase()
        when (action) {
            "answer" -> {
                if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
                    val reason = "Answer Phone Calls permission is not granted."
                    sendMissing(Manifest.permission.ANSWER_PHONE_CALLS, reason)
                    sendActionResult(action, ok = false, reason = reason)
                    return
                }
                val tm = telecomManager
                if (tm == null) {
                    sendActionResult(action, ok = false, reason = "TelecomManager unavailable")
                    return
                }
                runCatching {
                    @Suppress("DEPRECATION")
                    tm.acceptRingingCall()
                    logRepository.info("CALL", "Answered ringing call")
                    sendActionResult(action, ok = true)
                }.onFailure { err ->
                    val reason = err.message ?: "Failed answering call"
                    logRepository.error("CALL", "Answer call failed: $reason")
                    sendActionResult(action, ok = false, reason = reason)
                }
            }
            "reject", "hangup" -> {
                if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
                    val reason = "Answer Phone Calls permission is not granted."
                    sendMissing(Manifest.permission.ANSWER_PHONE_CALLS, reason)
                    sendActionResult(action, ok = false, reason = reason)
                    return
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    sendActionResult(action, ok = false, reason = "Requires Android 9+")
                    return
                }
                val tm = telecomManager
                if (tm == null) {
                    sendActionResult(action, ok = false, reason = "TelecomManager unavailable")
                    return
                }
                runCatching {
                    @Suppress("DEPRECATION")
                    val ended = tm.endCall()
                    logRepository.info("CALL", "endCall($action) returned $ended")
                    sendActionResult(
                        action = action,
                        ok = ended,
                        reason = if (ended) null else "No active call or endCall returned false"
                    )
                }.onFailure { err ->
                    val reason = err.message ?: "Failed ending call"
                    logRepository.error("CALL", "End call failed: $reason")
                    sendActionResult(action, ok = false, reason = reason)
                }
            }
            "dial" -> {
                val number = payload.number?.trim().orEmpty()
                if (number.isBlank()) {
                    sendActionResult(action, ok = false, reason = "Phone number is empty")
                    return
                }
                if (!hasPermission(Manifest.permission.CALL_PHONE)) {
                    val reason = "Call Phone permission is not granted."
                    sendMissing(Manifest.permission.CALL_PHONE, reason)
                    sendActionResult(action, ok = false, reason = reason)
                    return
                }
                val tm = telecomManager
                if (tm == null) {
                    sendActionResult(action, ok = false, reason = "TelecomManager unavailable")
                    return
                }
                runCatching {
                    lastDialedNumber = number
                    lastDialedAtMs = System.currentTimeMillis()
                    currentDirection = "outgoing"
                    tm.placeCall(Uri.fromParts("tel", number, null), Bundle())
                    logRepository.info("CALL", "Placed outgoing call to $number via TelecomManager")
                    sendActionResult(action, ok = true)
                }.onFailure { err ->
                    val reason = err.message ?: "Failed placing call"
                    logRepository.error("CALL", "Dial failed: $reason")
                    sendActionResult(action, ok = false, reason = reason)
                }
            }
            else -> {
                sendActionResult(action, ok = false, reason = "Unsupported call action: $action")
            }
        }
    }

    private fun sendActionResult(action: String, ok: Boolean, reason: String? = null) {
        logRepository.info("CALL", "call_action_result action=$action ok=$ok reason=${reason ?: "none"}")
        client.send(
            MessageTypes.CALL_ACTION_RESULT,
            CallActionResultPayload(action = action, ok = ok, reason = reason)
        )
    }

    private fun sendMissing(permission: String, message: String) {
        logRepository.warn("CALL", "$message; sending permission_missing")
        client.send(
            MessageTypes.PERMISSION_MISSING,
            PermissionMissingPayload(
                requestType = MessageTypes.CALL_ACTION,
                permission = permission,
                message = message
            )
        )
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private inner class CallStateCallback : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            onRawCallStateChanged(state, "")
        }
    }
}

package com.example.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.data.ActivityCategory
import com.example.data.ActivityRepository
import com.example.data.ConnectionLogRepository
import com.example.network.PhoneLinkClient
import com.example.protocol.MessageTypes
import com.example.protocol.PermissionMissingPayload
import com.example.protocol.SmsMessageItem
import com.example.protocol.SmsMessagesPayload
import com.example.protocol.SmsReceivedPayload
import com.example.protocol.SmsSendPayload
import com.example.protocol.SmsThreadItem
import com.example.protocol.SmsThreadsPayload

class SmsHandler(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val activityRepository: ActivityRepository,
    private val logRepository: ConnectionLogRepository
) {
    fun handleSmsRequest(threadId: Long?) {
        if (!hasPermission(Manifest.permission.READ_SMS)) {
            logRepository.warn("SMS", "Missing READ_SMS permission; sending permission_missing")
            client.send(
                MessageTypes.PERMISSION_MISSING,
                PermissionMissingPayload(
                    requestType = MessageTypes.SMS_REQUEST,
                    permission = Manifest.permission.READ_SMS,
                    message = "Read SMS permission is not granted on the phone."
                )
            )
            return
        }
        if (threadId == null) {
            val threads = loadThreads()
            client.send(MessageTypes.SMS_THREADS, SmsThreadsPayload(threads))
        } else {
            val messages = loadMessages(threadId)
            client.send(MessageTypes.SMS_MESSAGES, SmsMessagesPayload(threadId, messages))
        }
    }

    fun handleSmsSend(payload: SmsSendPayload) {
        if (!hasPermission(Manifest.permission.SEND_SMS)) {
            logRepository.warn("SMS", "Missing SEND_SMS permission; sending permission_missing")
            client.send(
                MessageTypes.PERMISSION_MISSING,
                PermissionMissingPayload(
                    requestType = MessageTypes.SMS_SEND,
                    permission = Manifest.permission.SEND_SMS,
                    message = "Send SMS permission is not granted on the phone."
                )
            )
            return
        }
        if (payload.address.isBlank() || payload.body.isBlank()) return

        runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: error("SmsManager unavailable")

            val parts = smsManager.divideMessage(payload.body)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(payload.address, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(payload.address, null, payload.body, null, null)
            }

            logRepository.info("SMS", "Sent SMS to ${payload.address}")
            activityRepository.log(
                ActivityCategory.MESSAGES,
                "SMS sent to ${resolveContactName(payload.address) ?: payload.address}",
                payload.body.take(80)
            )
        }.onFailure { err ->
            logRepository.error("SMS", "Failed sending SMS: ${err.message}")
        }
    }

    fun onIncomingSms(address: String, body: String, timestampMs: Long) {
        val name = resolveContactName(address)
        val payload = SmsReceivedPayload(
            address = address,
            name = name,
            body = body,
            timestamp = timestampMs / 1000L
        )
        client.send(MessageTypes.SMS_RECEIVED, payload)
        activityRepository.log(
            ActivityCategory.MESSAGES,
            "SMS from ${name ?: address}",
            body.take(80)
        )
    }

    fun resolveContactName(phoneNumber: String): String? {
        if (phoneNumber.isBlank() || !hasPermission(Manifest.permission.READ_CONTACTS)) return null
        return runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun loadThreads(maxThreads: Int = 50): List<SmsThreadItem> {
        val threads = LinkedHashMap<Long, SmsThreadItem>()
        val unreadCounts = mutableMapOf<Long, Int>()
        val nameCache = mutableMapOf<String, String?>()

        val projection = arrayOf(
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.READ
        )

        runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idxThread = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val idxAddr = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val idxBody = cursor.getColumnIndex(Telephony.Sms.BODY)
                val idxDate = cursor.getColumnIndex(Telephony.Sms.DATE)
                val idxRead = cursor.getColumnIndex(Telephony.Sms.READ)

                while (cursor.moveToNext()) {
                    val threadId = if (idxThread >= 0) cursor.getLong(idxThread) else continue
                    val read = if (idxRead >= 0) cursor.getInt(idxRead) == 1 else true
                    if (!read) {
                        unreadCounts[threadId] = (unreadCounts[threadId] ?: 0) + 1
                    }
                    if (!threads.containsKey(threadId) && threads.size < maxThreads) {
                        val address = if (idxAddr >= 0) cursor.getString(idxAddr).orEmpty() else ""
                        val body = if (idxBody >= 0) cursor.getString(idxBody).orEmpty() else ""
                        val dateMs = if (idxDate >= 0) cursor.getLong(idxDate) else 0L
                        val name = nameCache.getOrPut(address) { resolveContactName(address) }
                        threads[threadId] = SmsThreadItem(
                            threadId = threadId,
                            address = address,
                            name = name,
                            snippet = body,
                            timestamp = dateMs / 1000L,
                            unreadCount = 0
                        )
                    }
                }
            }
        }

        return threads.values.map { item ->
            item.copy(unreadCount = unreadCounts[item.threadId] ?: 0)
        }
    }

    private fun loadMessages(threadId: Long, limit: Int = 100): List<SmsMessageItem> {
        val result = mutableListOf<SmsMessageItem>()
        val nameCache = mutableMapOf<String, String?>()

        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ
        )

        runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                "${Telephony.Sms.THREAD_ID} = ?",
                arrayOf(threadId.toString()),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idxId = cursor.getColumnIndex(Telephony.Sms._ID)
                val idxAddr = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val idxBody = cursor.getColumnIndex(Telephony.Sms.BODY)
                val idxDate = cursor.getColumnIndex(Telephony.Sms.DATE)
                val idxType = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val idxRead = cursor.getColumnIndex(Telephony.Sms.READ)

                while (cursor.moveToNext() && result.size < limit) {
                    val id = if (idxId >= 0) cursor.getLong(idxId) else 0L
                    val address = if (idxAddr >= 0) cursor.getString(idxAddr).orEmpty() else ""
                    val body = if (idxBody >= 0) cursor.getString(idxBody).orEmpty() else ""
                    val dateMs = if (idxDate >= 0) cursor.getLong(idxDate) else 0L
                    val type = if (idxType >= 0) cursor.getInt(idxType) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    val read = if (idxRead >= 0) cursor.getInt(idxRead) == 1 else true
                    val name = nameCache.getOrPut(address) { resolveContactName(address) }

                    result.add(
                        SmsMessageItem(
                            id = id,
                            threadId = threadId,
                            address = address,
                            name = name,
                            body = body,
                            timestamp = dateMs / 1000L,
                            type = type,
                            read = read
                        )
                    )
                }
            }
        }
        return result.reversed()
    }

    private fun hasPermission(perm: String): Boolean {
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }
}

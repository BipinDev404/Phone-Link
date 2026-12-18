package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.PhoneLinkApplication

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val app = context.applicationContext as? PhoneLinkApplication ?: return
        val grouped = LinkedHashMap<String, StringBuilder>()
        var timestamp = System.currentTimeMillis()

        for (msg in messages) {
            val sender = msg.displayOriginatingAddress ?: msg.originatingAddress ?: continue
            val body = msg.messageBody ?: ""
            timestamp = msg.timestampMillis.takeIf { it > 0 } ?: timestamp
            grouped.getOrPut(sender) { StringBuilder() }.append(body)
        }

        grouped.forEach { (sender, bodyBuilder) ->
            app.container.smsHandler.onIncomingSms(
                address = sender,
                body = bodyBuilder.toString(),
                timestampMs = timestamp
            )
        }
    }
}

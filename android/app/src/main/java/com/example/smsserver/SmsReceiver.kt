package com.example.smsserver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        // Cok parcali (uzun) SMS'leri gonderene gore birlestir.
        parts.groupBy { it.originatingAddress ?: "?" }.forEach { (sender, list) ->
            MessageStore.add(context, sender, list.joinToString("") { it.messageBody ?: "" })
        }
    }
}

package com.finmagic.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.finmagic.notification.SmsScheduler

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        // Inspect incoming SMS PDUs in memory so OTPs, spam, and personal texts
        // never wake WorkManager or trigger a database scan.
        val messages = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        } catch (_: Exception) {
            null
        }

        if (!messages.isNullOrEmpty()) {
            val sender = messages.firstOrNull()?.displayOriginatingAddress
            val body = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
            if (!SmsReader.looksFinancial(sender, body)) return
        }

        SmsScheduler.scanOnNewSms(context)
    }
}

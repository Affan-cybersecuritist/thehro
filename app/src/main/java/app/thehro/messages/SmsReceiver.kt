package app.thehro.messages

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.thehro.core.AutomaticMessageMonitor
import app.thehro.core.MessageHeuristics
import app.thehro.data.AutomaticMessageSignalStore

/** Reads every incoming SMS in full (RECEIVE_SMS), analyzes it on the phone and keeps only the risk signal. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (context.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val text = parts.joinToString("") { it.messageBody.orEmpty() }.take(4_000)
        val sender = parts.firstOrNull()?.originatingAddress.orEmpty()
        val check = MessageHeuristics.analyze(text, context.scamTextModel())
        val alert = app.thehro.data.MessageInbox.receive(context, "sms", sender, text, check) ?: return
        AutomaticMessageSignalStore.save(context, "sms", alert, sender = sender)
        context.postReviewAlert("SMS", alert.findings.size)
    }
}

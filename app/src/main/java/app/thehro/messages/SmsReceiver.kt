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
        val text = Telephony.Sms.Intents.getMessagesFromIntent(intent).joinToString("") { it.messageBody.orEmpty() }.take(4_000)
        val check = MessageHeuristics.analyze(text, context.scamTextModel())
        app.thehro.data.ActivityLog.message(context, "sms", check, AutomaticMessageMonitor.ALERT_THRESHOLD)
        if (check.score < AutomaticMessageMonitor.ALERT_THRESHOLD) return
        AutomaticMessageSignalStore.save(context, "sms", check)
        context.postReviewAlert("SMS", check.findings.size)
    }
}

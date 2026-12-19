package app.thehro.telephony

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.thehro.MainActivity
import app.thehro.R
import app.thehro.data.ActivityLog
import kotlinx.coroutines.launch

/** Makes Thehro visible during every call and records each call in the activity feed. */
object CallGuard {
    private const val PREFS = "thehro_call_guard"
    private const val NOTIFICATION_ID = 7313

    private enum class Caller { SAVED, UNKNOWN, INTERNATIONAL, OUTGOING, INTERNET, UNSURE, REPORTED }
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** While an unsaved number rings, asks the community backend (by hash only) whether other users reported it, and warns at once. */
    fun checkReported(context: Context, number: String) {
        val appCtx = context.applicationContext
        val key = app.thehro.data.MessageInbox.senderKey(number)
        scope.launch {
            val reports = app.thehro.data.CommunityReports.count(number, "phone") ?: return@launch
            if (reports <= 0) return@launch
            val cc = appCtx.getSharedPreferences("call_context", Context.MODE_PRIVATE)
            if (cc.getString("caller_key", null) != key) return@launch // another call came in meanwhile
            cc.edit().putInt("reports", reports).apply()
            // One or two reports are remembered for the payment check and Check a call, but don't sound the alarm.
            if (!app.thehro.core.Reports.confirmed(reports)) return@launch
            ActivityLog.add(appCtx, "call", true, "A reported scam number called you", "$reports Thehro users reported $number")
            val live = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("kind", null) != null
            show(appCtx, Caller.REPORTED, ringing = !live, timeoutMs = if (live) 0 else 90_000)
        }
    }

    /** Who called in the last hour (phone or WhatsApp): their number and saved name as sender keys, to link their messages. */
    data class RecentCaller(val keys: Set<String>, val saved: Boolean, val label: String)

    fun recentCaller(context: Context, now: Long = System.currentTimeMillis()): RecentCaller? {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        if (now - p.getLong("observed_at", 0) > 60 * 60_000) return null
        val keys = setOfNotNull(p.getString("caller_key", null), p.getString("caller_name_key", null)).filter { it.isNotBlank() }.toSet()
        if (keys.isEmpty()) return null
        return RecentCaller(keys, p.getBoolean("saved_contact", false), p.getString("caller_label", null).orEmpty())
    }

    /** Last 10 digits of an unknown number that called in the last hour, to link a UPI ID to the call. */
    fun recentUnknownCaller(context: Context, now: Long = System.currentTimeMillis()): String? =
        recentCaller(context, now)?.takeIf { !it.saved }?.keys?.firstOrNull { it.length == 10 && it.all(Char::isDigit) }

    /** A WhatsApp call reaches Android's call state only once answered; ringing and missed calls show up only as WhatsApp's own
     *  notifications, whose title is the caller. */
    fun onWhatsAppCall(context: Context, caller: String, missed: Boolean, now: Long = System.currentTimeMillis()) {
        val cc = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        val key = app.thehro.data.MessageInbox.senderKey(caller)
        val last = "$key|$missed"
        if (cc.getString("wa_last", null) == last && now - cc.getLong("observed_at", 0) < 3 * 60_000) return
        val saved = app.thehro.data.MessageInbox.fromSavedContact(context, caller, "whatsapp")
        cc.edit().putLong("observed_at", now).putString("caller_key", key).remove("caller_name_key").putBoolean("saved_contact", saved)
            .putBoolean("international", caller.trim().startsWith("+") && !caller.trim().startsWith("+91"))
            .putString("caller_label", caller).putString("wa_last", last).apply()
        if (missed) {
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            ActivityLog.add(context, "call", !saved, if (saved) "Missed WhatsApp call from $caller" else "Missed WhatsApp call from an unknown number",
                if (saved) "Saved contact" else "$caller isn't in your contacts. If they message you asking for money, Thehro links it to this call.", now)
            app.thehro.data.CallBook.add(context, app.thehro.data.CallRecord(now, "whatsapp", caller, key, saved,
                caller.trim().startsWith("+") && !caller.trim().startsWith("+91"), answered = false, minutes = 0, verdict = null))
        } else {
            show(context, if (saved) Caller.INTERNET else Caller.UNKNOWN, ringing = true, timeoutMs = 90_000)
            if (!saved) app.thehro.data.MessageInbox.phoneNumber(caller)?.let { checkReported(context, it) }
        }
    }

    fun onPhoneState(context: Context, state: String, now: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        when (state) {
            "RINGING" -> {
                prefs.edit().putBoolean("rang", true).putLong("started_at", now).putString("kind", "phone").apply()
                show(context, incomingCaller(context, now), ringing = true)
            }
            "OFFHOOK" -> {
                if (prefs.getString("kind", null) == "phone" && prefs.getBoolean("answered", false)) return
                val rang = prefs.getBoolean("rang", false) && now - prefs.getLong("started_at", 0) < 5 * 60_000
                prefs.edit().putString("kind", "phone").putBoolean("answered", true).putBoolean("rang", rang)
                    .putLong("started_at", if (rang) prefs.getLong("started_at", now) else now).apply()
                show(context, if (rang) incomingCaller(context, now) else Caller.OUTGOING, ringing = false)
            }
            "IDLE" -> end(context, now)
        }
    }

    fun onInternetCall(context: Context, active: Boolean, now: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (active) {
            if (prefs.getString("kind", null) != null) return // a phone call already owns the guard
            prefs.edit().putString("kind", "internet").putBoolean("answered", true).putLong("started_at", now).apply()
            show(context, Caller.INTERNET, ringing = false)
        } else if (prefs.getString("kind", null) == "internet") end(context, now)
    }

    private fun end(context: Context, now: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val kind = prefs.getString("kind", null) ?: return
        val answered = prefs.getBoolean("answered", false)
        val caller = when {
            kind == "internet" -> Caller.INTERNET
            prefs.getBoolean("rang", false) -> incomingCaller(context, prefs.getLong("started_at", now))
            else -> Caller.OUTGOING
        }
        val minutes = ((now - prefs.getLong("started_at", now)) / 60_000).coerceAtLeast(0)
        val length = if (!answered) "Not answered" else if (minutes < 1) "Under a minute" else "$minutes min"
        val title = when (caller) {
            Caller.SAVED -> context.getSharedPreferences("call_context", Context.MODE_PRIVATE).getString("caller_label", null)?.let { "Call from $it" } ?: "Call from a saved contact"
            Caller.UNKNOWN -> if (answered) "Call from an unknown number" else "Missed call from an unknown number"
            Caller.INTERNATIONAL -> "International call"
            Caller.OUTGOING -> "Outgoing call"
            Caller.INTERNET -> context.getSharedPreferences("call_context", Context.MODE_PRIVATE).let { cc ->
                val label = cc.getString("caller_label", null)
                if (label != null && now - cc.getLong("observed_at", 0) < 10 * 60_000 && cc.contains("wa_last")) "WhatsApp call with $label" else "WhatsApp or internet call"
            }
            Caller.UNSURE -> "Incoming call"
            Caller.REPORTED -> "Call from a reported scam number"
        }
        ActivityLog.add(context, "call", caller == Caller.UNKNOWN || caller == Caller.INTERNATIONAL || caller == Caller.REPORTED, title,
            if (answered) "$length · payments were guarded" else length, now)
        // Incoming calls go to the call log, named when the screening service or WhatsApp told us who it was.
        val cc = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        val started = prefs.getLong("started_at", now)
        val known = kotlin.math.abs(started - cc.getLong("observed_at", 0)) < (if (kind == "internet") 10 else 2) * 60_000 &&
            (kind == "internet") == cc.contains("wa_last")
        if (caller != Caller.OUTGOING && (kind != "internet" || known)) app.thehro.data.CallBook.add(context, app.thehro.data.CallRecord(
            started, if (kind == "internet") "whatsapp" else "phone",
            if (known) cc.getString("caller_label", null) ?: "Unknown caller" else "Unknown caller",
            if (known) cc.getString("caller_key", null).orEmpty() else "",
            known && cc.getBoolean("saved_contact", false), known && cc.getBoolean("international", false), answered, minutes, null))
        prefs.edit().clear().apply()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    // The call-screening service records saved/unknown a moment before the phone rings.
    private fun incomingCaller(context: Context, around: Long): Caller {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        if (kotlin.math.abs(around - p.getLong("observed_at", 0)) > 2 * 60_000) return Caller.UNSURE
        return when {
            app.thehro.core.Reports.confirmed(p.getInt("reports", 0)) -> Caller.REPORTED
            p.getBoolean("international", false) -> Caller.INTERNATIONAL
            !p.contains("saved_contact") -> Caller.UNSURE
            p.getBoolean("saved_contact", false) -> Caller.SAVED
            else -> Caller.UNKNOWN
        }
    }

    private fun show(context: Context, caller: Caller, ringing: Boolean, timeoutMs: Long = 0) {
        if (context.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val risky = caller == Caller.UNKNOWN || caller == Caller.INTERNATIONAL || caller == Caller.REPORTED
        val cc = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        val again = cc.getInt("recent_calls", 0)
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = if (risky) "call_guard_alert" else "call_guard"
        if (manager.getNotificationChannel(channel) == null) {
            manager.createNotificationChannel(if (risky) NotificationChannel(channel, "Unknown caller warnings", NotificationManager.IMPORTANCE_HIGH)
                else NotificationChannel(channel, "Call guard", NotificationManager.IMPORTANCE_LOW))
        }
        val (title, text) = when (caller) {
            Caller.REPORTED -> "Reported scam number" to
                "${cc.getInt("reports", 1)} Thehro user${if (cc.getInt("reports", 1) == 1) "" else "s"} reported this number as a scam. Don't pay or share an OTP. Hang up if in doubt."
            Caller.UNKNOWN -> if (ringing && again >= 2) "Same unknown number, call ${again + 1}" to
                "This number has called you $again times in the last hour. Scammers keep calling to rush you. You don't have to answer."
            else (if (ringing) "Unknown number calling" else "On a call with an unknown number") to
                "Banks, police and RBI never ask you to pay or share an OTP on a call. Thehro will hold risky payments."
            Caller.INTERNATIONAL -> "International call" to "Scammers often call from abroad. Don't pay or share an OTP because a caller asked."
            Caller.INTERNET -> "Thehro is guarding this WhatsApp call" to "Police and banks never do video-call 'arrests'. Hang up if anyone asks for money."
            else -> "Thehro is guarding this call" to "Any payment you start in Thehro is checked against this call."
        }
        val open = PendingIntent.getActivity(context, 7313, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(NOTIFICATION_ID, Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_thehro_mark).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true).setCategory(Notification.CATEGORY_CALL).setContentIntent(open)
            .apply { if (timeoutMs > 0) setTimeoutAfter(timeoutMs) }.build())
    }
}

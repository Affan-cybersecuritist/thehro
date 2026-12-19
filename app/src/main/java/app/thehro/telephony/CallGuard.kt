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

/** Makes Thehro visible during every call and records each call in the activity feed. */
object CallGuard {
    private const val PREFS = "thehro_call_guard"
    private const val NOTIFICATION_ID = 7313

    private enum class Caller { SAVED, UNKNOWN, INTERNATIONAL, OUTGOING, INTERNET, UNSURE }

    /** Last 10 digits of an unknown number that called in the last hour, to link its messages and UPI IDs to the call. */
    fun recentUnknownCaller(context: Context, now: Long = System.currentTimeMillis()): String? {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        if (now - p.getLong("observed_at", 0) > 60 * 60_000 || p.getBoolean("saved_contact", false)) return null
        return p.getString("caller_key", null)?.takeIf { it.length == 10 }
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
            Caller.SAVED -> "Call from a saved contact"
            Caller.UNKNOWN -> if (answered) "Call from an unknown number" else "Missed call from an unknown number"
            Caller.INTERNATIONAL -> "International call"
            Caller.OUTGOING -> "Outgoing call"
            Caller.INTERNET -> "WhatsApp or internet call"
            Caller.UNSURE -> "Incoming call"
        }
        ActivityLog.add(context, "call", caller == Caller.UNKNOWN || caller == Caller.INTERNATIONAL, title,
            if (answered) "$length · payments were guarded" else length, now)
        prefs.edit().clear().apply()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    // The call-screening service records saved/unknown a moment before the phone rings.
    private fun incomingCaller(context: Context, around: Long): Caller {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        if (kotlin.math.abs(around - p.getLong("observed_at", 0)) > 2 * 60_000) return Caller.UNSURE
        return when {
            p.getBoolean("international", false) -> Caller.INTERNATIONAL
            !p.contains("saved_contact") -> Caller.UNSURE
            p.getBoolean("saved_contact", false) -> Caller.SAVED
            else -> Caller.UNKNOWN
        }
    }

    private fun show(context: Context, caller: Caller, ringing: Boolean) {
        if (context.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val risky = caller == Caller.UNKNOWN || caller == Caller.INTERNATIONAL
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = if (risky) "call_guard_alert" else "call_guard"
        if (manager.getNotificationChannel(channel) == null) {
            manager.createNotificationChannel(if (risky) NotificationChannel(channel, "Unknown caller warnings", NotificationManager.IMPORTANCE_HIGH)
                else NotificationChannel(channel, "Call guard", NotificationManager.IMPORTANCE_LOW))
        }
        val (title, text) = when (caller) {
            Caller.UNKNOWN -> (if (ringing) "Unknown number calling" else "On a call with an unknown number") to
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
            .setOngoing(true).setCategory(Notification.CATEGORY_CALL).setContentIntent(open).build())
    }
}

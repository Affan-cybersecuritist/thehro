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

    fun isLive(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("kind", null) != null

    /** Who called in the last hour (phone or WhatsApp): their number and saved name as sender keys, to link their messages. */
    data class RecentCaller(val keys: Set<String>, val saved: Boolean, val label: String)

    fun recentCaller(context: Context, now: Long = System.currentTimeMillis()): RecentCaller? {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        // A digital-arrest call can last hours: the caller stays linked while the call is live and for an hour after it ends.
        val guard = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val live = guard.getString("kind", null) != null && kotlin.math.abs(guard.getLong("started_at", 0) - p.getLong("observed_at", 0)) <= 3 * 60_000
        val endedRecently = p.getString("last_key", null) != null && p.getString("last_key", null) == p.getString("caller_key", null) && now - p.getLong("last_ended_at", 0) <= 60 * 60_000
        if (now - p.getLong("observed_at", 0) > 60 * 60_000 && !live && !endedRecently) return null
        val keys = setOfNotNull(p.getString("caller_key", null), p.getString("caller_name_key", null)).filter { it.isNotBlank() }.toSet()
        if (keys.isEmpty()) return null
        return RecentCaller(keys, p.getBoolean("saved_contact", false), p.getString("caller_label", null).orEmpty())
    }

    /** Who the caller is to the user: picked in Thehro, saved more than a week ago, or anyone else. */
    fun trustOf(context: Context, keys: Set<String>, saved: Boolean?, now: Long = System.currentTimeMillis()): app.thehro.core.CallerTrust {
        val keys = keys.filter { it.isNotBlank() }.toSet()
        if (keys.isEmpty()) return app.thehro.core.CallerTrust.UNKNOWN
        val picked = app.thehro.data.MessageInbox.trustedSenders(context) +
            listOfNotNull(context.getSharedPreferences("trusted_person", Context.MODE_PRIVATE).getString("phone", null)?.takeIf { it.isNotBlank() }?.let(app.thehro.data.MessageInbox::senderKey))
        if (keys.any { it in picked }) return app.thehro.core.CallerTrust.TRUSTED
        if (saved != true) return app.thehro.core.CallerTrust.UNKNOWN
        val firstSeen = keys.mapNotNull { app.thehro.data.ContactBook.firstSeen(context, it) }.minOrNull()
        return if (app.thehro.core.ContactTrust.trusted(false, true, firstSeen, app.thehro.data.MessageInbox.trustContacts(context), now))
            app.thehro.core.CallerTrust.SAVED else app.thehro.core.CallerTrust.UNKNOWN
    }

    /** The live call's caller, when the screening service or WhatsApp told Thehro who it is (null for the user's own outgoing calls). */
    data class LiveCaller(val trust: app.thehro.core.CallerTrust, val label: String?, val incoming: Boolean)

    fun liveCaller(context: Context, internet: Boolean, now: Long = System.currentTimeMillis()): LiveCaller {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        val g = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // The phone rang (incoming) unless the user dialled; WhatsApp calls are only known when its notification named the caller.
        val window = if (internet) 3 * 60_000 else 2 * 60_000
        val started = g.getLong("started_at", now)
        val fresh = kotlin.math.abs(started - p.getLong("observed_at", 0)) <= window || now - p.getLong("observed_at", 0) <= window
        val matches = fresh && (internet == p.contains("wa_last"))
        val incoming = if (internet) true else g.getBoolean("rang", false) || matches
        if (!matches) return LiveCaller(app.thehro.core.CallerTrust.UNKNOWN, null, incoming)
        val keys = setOfNotNull(p.getString("caller_key", null), p.getString("caller_name_key", null))
        val saved = if (p.contains("saved_contact")) p.getBoolean("saved_contact", false) else null
        return LiveCaller(trustOf(context, keys, saved, now), p.getString("caller_label", null), incoming)
    }

    /** The last incoming call, if it ended in the last [RiskEngine.RECENT_CALL_MINUTES] minutes. Outgoing calls carry no number on Android. */
    fun lastCall(context: Context, now: Long = System.currentTimeMillis()): app.thehro.core.RecentCall? {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        val ended = p.getLong("last_ended_at", 0)
        if (ended <= 0 || now - ended !in 0..app.thehro.core.RiskEngine.RECENT_CALL_MINUTES * 60_000L) return null
        val keys = setOfNotNull(p.getString("last_key", null), p.getString("last_name_key", null))
        val saved = if (p.contains("last_saved")) p.getBoolean("last_saved", false) else null
        return app.thehro.core.RecentCall(ended, p.getLong("last_minutes", 0), trustOf(context, keys, saved, now), saved,
            p.getInt("last_reports", 0), p.getBoolean("last_international", false), p.getString("last_label", null))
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
                app.thehro.data.CallStoryStore.begin(context, now, internet = false)
                show(context, incomingCaller(context, now), ringing = true)
            }
            "OFFHOOK" -> {
                if (prefs.getString("kind", null) == "phone" && prefs.getBoolean("answered", false)) return
                val heardRing = prefs.getBoolean("rang", false) && now - prefs.getLong("started_at", 0) < 5 * 60_000
                // Honor and other OEMs freeze Thehro as the call screen opens, so RINGING can be lost; the screening service
                // still saw the call. Without this the call counted as outgoing and the after-call payment check never applied.
                val cc = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
                val screened = !heardRing && screenedIncoming(cc.getLong("observed_at", 0), maxOf(cc.getLong("last_ended_at", 0), cc.getLong("screen_used_at", 0)),
                    cc.contains("wa_last") || cc.getBoolean("observed_outgoing", false), now)
                val rang = heardRing || screened
                prefs.edit().putString("kind", "phone").putBoolean("answered", true).putBoolean("rang", rang)
                    .putLong("started_at", when { heardRing -> prefs.getLong("started_at", now); screened -> cc.getLong("observed_at", now); else -> now }).apply()
                show(context, if (rang) incomingCaller(context, now) else Caller.OUTGOING, ringing = false)
            }
            "IDLE" -> {
                // Any hang-up uses up the screened call, even one Thehro never saw ring, so it can't mark a later outgoing call incoming.
                context.getSharedPreferences("call_context", Context.MODE_PRIVATE).let { it.edit().putLong("screen_used_at", it.getLong("observed_at", 0)).apply() }
                end(context, now)
            }
        }
        // Around a risky call, watch for a UPI app coming to the front (stops by itself once the call window passes).
        UpiAppWatch.start(context)
    }

    /** The screening service saw an incoming phone call in the last 2 minutes, newer than the last call that ended or was used up.
     *  [notIncoming]: the screened call was outgoing, or the caller came from WhatsApp. */
    internal fun screenedIncoming(observedAt: Long, lastEndedAt: Long, notIncoming: Boolean, now: Long) =
        !notIncoming && observedAt > lastEndedAt && now - observedAt in 0..2 * 60_000L

    fun onInternetCall(context: Context, active: Boolean, now: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (active) {
            if (prefs.getString("kind", null) != null) return // a phone call already owns the guard
            prefs.edit().putString("kind", "internet").putBoolean("answered", true).putLong("started_at", now).apply()
            app.thehro.data.CallStoryStore.begin(context, now, internet = true)
            show(context, Caller.INTERNET, ringing = false)
        } else if (prefs.getString("kind", null) == "internet") end(context, now)
        UpiAppWatch.start(context)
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
        // Remember the incoming call for the next half hour: scammers hang up and ask for payment before they call back.
        // Who it was is kept only when the screening service or WhatsApp named this very call.
        if (caller != Caller.OUTGOING) cc.edit().putLong("last_ended_at", now).putLong("last_minutes", if (answered) minutes else 0)
            .putString("last_key", if (known) cc.getString("caller_key", null) else null)
            .putString("last_name_key", if (known) cc.getString("caller_name_key", null) else null)
            .apply { if (known && cc.contains("saved_contact")) putBoolean("last_saved", cc.getBoolean("saved_contact", false)) else remove("last_saved") }
            .putInt("last_reports", if (known) cc.getInt("reports", 0) else 0).putBoolean("last_international", known && cc.getBoolean("international", false))
            .putString("last_label", if (known) cc.getString("caller_label", null) else null).apply()
        // Every call goes to the call log, so the Calls screen shows what the Live activity feed shows.
        app.thehro.data.CallBook.add(context, app.thehro.data.CallBook.entryFor(started, kind == "internet", caller == Caller.OUTGOING, known,
            cc.getString("caller_label", null), cc.getString("caller_key", null), known && cc.getBoolean("saved_contact", false),
            known && cc.getBoolean("international", false), answered, minutes))
        if (caller != Caller.OUTGOING) app.thehro.data.CallStoryStore.end(context, now)
        prefs.edit().clear().apply()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    /**
     * A message, QR, payment link or UPI app was linked to the call. While the call is on, the call notification says so,
     * with everything linked so far; after it, a high-risk story gets one heads-up.
     */
    fun storyChanged(context: Context, story: app.thehro.core.CallStory.Story, now: Long = System.currentTimeMillis()) {
        if (context.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val score = app.thehro.core.CallStory.risk(story)
        if (app.thehro.core.CallStory.level(score) == app.thehro.core.CallStory.Level.CALM) return
        val linked = app.thehro.core.CallStory.timeline(story).filter { it.kind != app.thehro.core.CallStory.Kind.CALL }
        if (linked.isEmpty()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = "call_guard_alert"
        if (manager.getNotificationChannel(channel) == null)
            manager.createNotificationChannel(NotificationChannel(channel, "Unknown caller warnings", NotificationManager.IMPORTANCE_HIGH))
        val title = context.getString(R.string.story_notif_title, linked.size)
        val text = linked.joinToString("\n") { "• " + storyLine(context, it) } + "\n" + context.getString(R.string.story_notif_tip)
        val open = PendingIntent.getActivity(context, 7313, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val check = PendingIntent.getActivity(context, 7314, Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_CHECK_CALL)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(NOTIFICATION_ID, Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_thehro_mark).setContentTitle(title).setContentText(text.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .addAction(Notification.Action.Builder(null, context.getString(R.string.notif_check_call), check).build())
            .setOngoing(isLive(context)).setCategory(Notification.CATEGORY_CALL).setContentIntent(open)
            .apply { if (!isLive(context)) setTimeoutAfter(30 * 60_000L) }.build())
    }

    /** One plain line for a linked step, in the user's language. */
    fun storyLine(context: Context, e: app.thehro.core.CallStory.Event): String = when (e.kind) {
        app.thehro.core.CallStory.Kind.CALL -> context.getString(R.string.story_call)
        app.thehro.core.CallStory.Kind.SMS_FROM_CALLER -> context.getString(R.string.story_sms, e.detail)
        app.thehro.core.CallStory.Kind.SCAM_MESSAGE -> context.getString(R.string.story_scam_msg, e.detail)
        app.thehro.core.CallStory.Kind.QR -> context.getString(R.string.story_qr, e.detail)
        app.thehro.core.CallStory.Kind.PAY_LINK -> context.getString(R.string.story_link, e.detail)
        app.thehro.core.CallStory.Kind.UPI_APP -> context.getString(R.string.story_upi, e.detail)
        app.thehro.core.CallStory.Kind.ANSWER -> context.getString(R.string.story_answer, e.detail)
        app.thehro.core.CallStory.Kind.PAYMENT_HELD -> context.getString(R.string.story_held, e.detail)
        app.thehro.core.CallStory.Kind.PAYMENT_CHECKED -> context.getString(R.string.story_checked, e.detail)
        app.thehro.core.CallStory.Kind.PAYMENT_STOPPED -> context.getString(R.string.story_stopped, e.detail)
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
        // One tap from the call screen to "Is this a scam?": who they claim to be, what they ask, what they said.
        val check = PendingIntent.getActivity(context, 7314, Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_CHECK_CALL)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(NOTIFICATION_ID, Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_thehro_mark).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .apply { if (risky || caller == Caller.INTERNET) addAction(Notification.Action.Builder(null, context.getString(R.string.notif_check_call), check).build()) }
            .setOngoing(true).setCategory(Notification.CATEGORY_CALL).setContentIntent(open)
            .apply { if (timeoutMs > 0) setTimeoutAfter(timeoutMs) }.build())
    }
}

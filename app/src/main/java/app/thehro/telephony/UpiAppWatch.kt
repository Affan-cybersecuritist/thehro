package app.thehro.telephony

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.thehro.BuildConfig
import app.thehro.R
import app.thehro.UpiPauseActivity
import app.thehro.core.UpiAppGuard
import app.thehro.data.ActivityLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Watches, only around a risky call, for Google Pay, PhonePe, Paytm or a bank app coming to the front, and puts
 * Thehro's pause screen over it. Needs Usage access (to see which app is in front) and, to appear by itself,
 * Display over other apps; without the second it shows a full-screen alert instead. It reads app names only,
 * never what is on the screen.
 */
object UpiAppWatch {
    private const val PREFS = "thehro_upi_watch"
    private const val NOTIFICATION_ID = 7320
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var job: Job? = null

    /** Apps that only CI's emulator build treats as a UPI app, so the end-to-end test can open one. Empty in judges' APKs. */
    private val testApps: Map<String, String> = BuildConfig.TEST_UPI_PACKAGE.takeIf { it.isNotBlank() }?.let { mapOf(it to "Test UPI app") } ?: emptyMap()

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(android.app.AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
        return mode == android.app.AppOpsManager.MODE_ALLOWED
    }

    fun canShowOverApps(context: Context) = android.provider.Settings.canDrawOverlays(context)

    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)
    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        if (on) start(context)
    }

    /** What Thehro knows about calls right now, in the form the rules take. */
    fun situation(context: Context, now: Long = System.currentTimeMillis()): UpiAppGuard.Situation {
        val guard = context.getSharedPreferences("thehro_call_guard", Context.MODE_PRIVATE)
        val kind = guard.getString("kind", null)
        val started = guard.getLong("started_at", now)
        val live = kind?.let { CallGuard.liveCaller(context, internet = it == "internet", now) }
        val recent = if (kind == null) CallGuard.lastCall(context, now) else null
        val cc = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        return UpiAppGuard.Situation(
            liveIncoming = live?.takeIf { it.incoming }?.trust,
            liveInternet = kind == "internet",
            liveMinutes = if (kind != null) (now - started) / 60_000 else 0,
            recent = recent,
            reports = if (kind != null) cc.getInt("reports", 0) else recent?.reports ?: 0,
            callId = if (kind != null) started else recent?.endedAt ?: 0L,
        )
    }

    /** Starts the watcher if a call could need it. Safe to call often: one loop at a time, and it stops itself after the call window. */
    fun start(context: Context) {
        val app = context.applicationContext
        if (!enabled(app) || !hasUsageAccess(app)) return
        if (app.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return
        if (job?.isActive == true) return
        if (!UpiAppGuard.watching(situation(app))) return
        job = scope.launch {
            val usage = app.getSystemService(UsageStatsManager::class.java)
            var since = System.currentTimeMillis() - 2_000
            while (isActive) {
                val now = System.currentTimeMillis()
                val s = situation(app, now)
                if (!UpiAppGuard.watching(s) || !enabled(app)) break
                val events = runCatching { usage.queryEvents(since, now) }.getOrNull()
                since = now
                var front: String? = null
                val e = UsageEvents.Event()
                while (events != null && events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) front = e.packageName
                }
                front?.let { check(app, it, s, now) }
                delay(800)
            }
        }
    }

    private fun check(context: Context, pkg: String, s: UpiAppGuard.Situation, now: Long) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dismissed = p.getLong("dismissed_call", -1).takeIf { it >= 0 }
        val last = p.getLong("shown_$pkg@${s.callId}", -1).takeIf { it >= 0 }
        val pause = UpiAppGuard.decide(pkg, s, dismissed, last, now, testApps) ?: return
        p.edit().putLong("shown_$pkg@${s.callId}", now).apply()
        app.thehro.data.CallStoryStore.add(context, app.thehro.core.CallStory.Kind.UPI_APP, pause.app, now)
        val cc = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        val label = if (pause.moment == UpiAppGuard.Moment.LIVE) cc.getString("caller_label", null) else cc.getString("last_label", null)
        val minutes = if (pause.moment == UpiAppGuard.Moment.LIVE) s.liveMinutes else ((now - (s.recent?.endedAt ?: now)) / 60_000)
        ActivityLog.add(context, "call", true,
            if (pause.moment == UpiAppGuard.Moment.LIVE) "You opened ${pause.app} during a call from an unknown number" else "You opened ${pause.app} just after a call from an unknown number",
            "Thehro paused it and asked you to hang up first. Scammers ask you to open your UPI app and pay while they stay on the line.", now)
        val intent = Intent(context, UpiPauseActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(UpiPauseActivity.EXTRA_APP, pause.app).putExtra(UpiPauseActivity.EXTRA_PACKAGE, pkg)
            .putExtra(UpiPauseActivity.EXTRA_LIVE, pause.moment == UpiAppGuard.Moment.LIVE)
            .putExtra(UpiPauseActivity.EXTRA_CALLER, label).putExtra(UpiPauseActivity.EXTRA_MINUTES, minutes)
            .putExtra(UpiPauseActivity.EXTRA_REPORTS, s.reports).putExtra(UpiPauseActivity.EXTRA_CALL_ID, s.callId)
        // With "Display over other apps" Android lets Thehro come to the front by itself; the alert below is the fallback.
        val shown = canShowOverApps(context) && runCatching { context.startActivity(intent) }.isSuccess
        if (!shown) alert(context, intent, pause)
    }

    private fun alert(context: Context, intent: Intent, pause: UpiAppGuard.Pause) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = "upi_pause"
        if (manager.getNotificationChannel(channel) == null)
            manager.createNotificationChannel(NotificationChannel(channel, context.getString(R.string.upi_pause_channel), NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(context, NOTIFICATION_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = context.getString(if (pause.moment == UpiAppGuard.Moment.LIVE) R.string.upi_pause_title_live else R.string.upi_pause_title_recent, pause.app)
        val text = context.getString(R.string.upi_pause_notif)
        manager.notify(NOTIFICATION_ID, Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_thehro_mark).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(pi, true).setContentIntent(pi).setAutoCancel(true).setTimeoutAfter(10 * 60_000).build())
    }

    /** "I know this caller": no more pauses for this call. */
    fun dismissCall(context: Context, callId: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("dismissed_call", callId).apply()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    fun clearAlert(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
}

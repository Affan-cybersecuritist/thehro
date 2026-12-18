package app.thehro.messages

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.provider.Telephony
import app.thehro.MainActivity
import app.thehro.R
import app.thehro.core.AutomaticMessageMonitor
import app.thehro.core.MessageHeuristics
import app.thehro.data.AutomaticMessageSignalStore

class ThehroMessageListenerService : NotificationListenerService() {
    companion object { @Volatile var connected = false }
    override fun onListenerConnected() { connected = true }
    override fun onListenerDisconnected() {
        connected = false
        requestRebind(android.content.ComponentName(this, ThehroMessageListenerService::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return
        val defaultSms = runCatching { Telephony.Sms.getDefaultSmsPackage(this) }.getOrNull()
        if (!AutomaticMessageMonitor.supports(sbn.packageName, defaultSms)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.notification.visibility == Notification.VISIBILITY_SECRET) return

        val extras = sbn.notification.extras ?: return
        // BIG_TEXT is the expanded version of TEXT on many apps. Prefer it instead of
        // concatenating both copies and inflating phrase counts.
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim()?.take(4_000).orEmpty()
        if (text.isBlank()) return // No preview means no message content to analyze.

        val check = MessageHeuristics.analyze(text)
        // A single vague urgency phrase is too noisy for a background alert.
        if (check.score < AutomaticMessageMonitor.ALERT_THRESHOLD) return

        val source = if (sbn.packageName == AutomaticMessageMonitor.WHATSAPP ||
            sbn.packageName == AutomaticMessageMonitor.WHATSAPP_BUSINESS) "whatsapp" else "sms"
        AutomaticMessageSignalStore.save(this, source, check)
        postReviewAlert(source, check.findings.size)
    }
}

fun Context.postReviewAlert(source: String, findingCount: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        val channelId = "message_safety"
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(NotificationChannel(channelId, "Message safety alerts", NotificationManager.IMPORTANCE_DEFAULT))
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return

        val intent = Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_REVIEW_SHARED_MESSAGE)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingIntent = PendingIntent.getActivity(
            this, (System.currentTimeMillis() % Int.MAX_VALUE).toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId) else Notification.Builder(this)
        notification.setSmallIcon(R.drawable.ic_thehro_mark)
            .setContentTitle("A message has wording worth checking")
            .setContentText("$source · $findingCount warning signal${if (findingCount == 1) "" else "s"}. Tap to review privately.")
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
        manager.notify(7312, notification.build())
    }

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
import app.thehro.core.warnings
import app.thehro.data.AutomaticMessageSignalStore

class ThehroMessageListenerService : NotificationListenerService() {
    companion object { @Volatile var connected = false }
    private var lastChecked = ""
    // Android's own placeholder, in the phone's language; null before Android 15, where nothing is hidden.
    private val redactedPlaceholder by lazy {
        android.content.res.Resources.getSystem().let { r -> r.getIdentifier("redacted_notification_message", "string", "android").takeIf { it != 0 }?.let(r::getString) }
    }
    // This service stays bound in the background, so it is where WhatsApp and other internet calls are noticed.
    private val audioModeListener = android.media.AudioManager.OnModeChangedListener { mode ->
        app.thehro.telephony.CallGuard.onInternetCall(this, mode == android.media.AudioManager.MODE_IN_COMMUNICATION)
    }
    override fun onListenerConnected() {
        connected = true
        if (Build.VERSION.SDK_INT >= 31) getSystemService(android.media.AudioManager::class.java).addOnModeChangedListener(mainExecutor, audioModeListener)
        // Messages that arrived while the phone had stopped Thehro are still in the shade: check them now.
        runCatching { activeNotifications }.getOrNull()?.forEach { onNotificationPosted(it) }
        // This service keeps Thehro alive in the background, so the UPI-app watcher started by a call keeps running.
        app.thehro.telephony.UpiAppWatch.start(this)
    }
    override fun onListenerDisconnected() {
        connected = false
        if (Build.VERSION.SDK_INT >= 31) getSystemService(android.media.AudioManager::class.java).removeOnModeChangedListener(audioModeListener)
        requestRebind(android.content.ComponentName(this, ThehroMessageListenerService::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return
        // The Play build has no SMS approval, so it must not read the SMS app through notifications either.
        val defaultSms = if (app.thehro.BuildConfig.PLAY) null else runCatching { Telephony.Sms.getDefaultSmsPackage(this) }.getOrNull()
        if (!AutomaticMessageMonitor.supports(sbn.packageName, defaultSms)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.notification.visibility == Notification.VISIBILITY_SECRET) return

        val extras = sbn.notification.extras ?: return
        // WhatsApp calls: the incoming-call and missed-call notifications name the caller. Old ones from a reconnect are skipped.
        val waCall = sbn.packageName == AutomaticMessageMonitor.WHATSAPP || sbn.packageName == AutomaticMessageMonitor.WHATSAPP_BUSINESS
        if (waCall && (sbn.notification.category == Notification.CATEGORY_CALL || sbn.notification.category == "missed_call")) {
            val caller = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val missed = sbn.notification.category == "missed_call"
            // shortcut: "incoming" is matched in English only; a WhatsApp set to another language misses the ringing warning (not the missed-call link).
            val incoming = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.contains("incoming", ignoreCase = true) == true
            if (caller.isNotEmpty() && (missed || incoming) && System.currentTimeMillis() - sbn.postTime < 60 * 60_000)
                app.thehro.telephony.CallGuard.onWhatsAppCall(this, caller, missed, sbn.postTime)
            return
        }
        // Only chats: skips the apps' own alerts such as WhatsApp's "Couldn't complete backup".
        if (sbn.notification.category != Notification.CATEGORY_MESSAGE && !extras.containsKey(Notification.EXTRA_MESSAGES)) return
        // BIG_TEXT is the expanded version of TEXT on many apps. Prefer it instead of
        // concatenating both copies and inflating phrase counts.
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim()?.take(4_000).orEmpty()
        if (text.isBlank()) return // No preview means no message content to analyze.
        // Android 15 hides the text of messages that look like they carry a code ("Pay Rs 4999" counts) from notification
        // listeners. Checking the placeholder said "Looks normal" for a real scam: say it wasn't checked instead.
        if (text == redactedPlaceholder) {
            if (sbn.key != lastChecked) app.thehro.data.ActivityLog.add(this, if (sbn.packageName.startsWith("com.whatsapp")) "whatsapp" else "sms", false,
                "A message Thehro couldn't read", "Android hid its text from Thehro, so it wasn't checked. If it asks for money, paste it into Check a message.", sbn.postTime)
            lastChecked = sbn.key
            return
        }
        if (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (Regex("^\\d+ new messages?$|^checking for new messages", RegexOption.IGNORE_CASE).containsMatchIn(text)) return
        // Apps re-post the same notification when it updates; check each message once.
        val key = sbn.key + text.hashCode()
        if (key == lastChecked) return
        lastChecked = key

        val check = MessageHeuristics.analyze(text, scamTextModel())
        val source = if (sbn.packageName == AutomaticMessageMonitor.WHATSAPP ||
            sbn.packageName == AutomaticMessageMonitor.WHATSAPP_BUSINESS) "whatsapp" else "sms"
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        // Records every message; alerts only for scam-style ones from senders the user has not trusted.
        val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val alert = app.thehro.data.MessageInbox.receive(this, source, sender, text, check, sbn.postTime, group) ?: return
        AutomaticMessageSignalStore.save(this, source, alert, sbn.postTime, sender)
        postReviewAlert(if (source == "whatsapp") "WhatsApp message" else "SMS", alert.findings.warnings().size) // same count as the card, without sender notes
    }
}

fun Context.postReviewAlert(source: String, findingCount: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        // A scam message that lands while a call is on is the classic digital-arrest pattern: interrupt loudly.
        val mode = getSystemService(android.media.AudioManager::class.java).mode
        val onCall = mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_IN_COMMUNICATION
        val channelId = if (onCall) "scam_during_call" else "message_safety"
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(if (onCall) NotificationChannel(channelId, "Scam message during a call", NotificationManager.IMPORTANCE_HIGH)
                else NotificationChannel(channelId, "Message safety alerts", NotificationManager.IMPORTANCE_DEFAULT))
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
            .setContentTitle(if (onCall) "Stop. Don't pay anyone on this call." else "This $source looks like a scam")
            .setContentText(if (onCall) "A scam-style $source just arrived while you are on a call. Hang up and call someone you trust." else "$findingCount warning sign${if (findingCount == 1) "" else "s"}. Don't pay or share an OTP. Tap to see why.")
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
        manager.notify(7312, notification.build())
    }

@Volatile private var cachedScamTextModel: app.thehro.core.ScamTextModel? = null

/** The trained text model from assets, loaded once per process. Null if the asset is missing. */
fun Context.scamTextModel(): app.thehro.core.ScamTextModel? = cachedScamTextModel
    ?: runCatching { app.thehro.core.ScamTextModel.parse(assets.open("scam_text_model.tsv").bufferedReader().readText()) }
        .getOrNull()?.also { cachedScamTextModel = it }

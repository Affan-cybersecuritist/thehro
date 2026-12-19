package app.thehro.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Signs a browser in to this phone, like WhatsApp Web: the website shows a QR holding a random key, Thehro scans it,
 * and from then on calls, payments and warnings are sent to that browser locked with that key (AES-GCM).
 * The server only stores ciphertext; only the browser that made the QR can read it.
 */
object WebLink {
    const val PREFIX = "https://affan-cybersecuritist.github.io/thehro/#link="
    private const val PREFS = "web_link"

    fun isLink(raw: String?) = raw != null && raw.startsWith(PREFIX)

    /** The browser's key, or null if the QR is malformed. */
    fun keyOf(raw: String): ByteArray? = runCatching {
        android.util.Base64.decode(raw.removePrefix(PREFIX), android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
    }.getOrNull()?.takeIf { it.size in 16..64 }

    fun linkedAt(context: Context): Long? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("linked_at", 0).takeIf { it > 0 }

    private fun key(context: Context): ByteArray? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("key", null)
        ?.let { runCatching { app.thehro.security.SecretVault().decrypt(it) }.getOrNull() }

    /** Stores the key and sends the browser a first message with recent activity. Blocking: call off the main thread. */
    fun link(context: Context, raw: String, trusted: String?, callsOn: Boolean, messagesOn: Boolean): Boolean {
        val key = keyOf(raw) ?: return false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("key", app.thehro.security.SecretVault().encrypt(key)).putLong("linked_at", System.currentTimeMillis()).apply()
        val items = JSONArray()
        val worth = ActivityLog.load(context).filter(::worthSending)
        (worth.take(12) + worth.filter { it.kind == "payment" }.take(8)).distinct().sortedByDescending { it.at }.forEach {
            items.put(JSONObject().put("at", it.at).put("kind", it.kind).put("warning", it.warning).put("title", it.title).put("detail", it.detail.take(160)))
        }
        // One row holds the backlog: drop the oldest items until it fits the server's size limit.
        while (items.length() > 0 && items.toString().length > 2400) items.remove(items.length() - 1)
        val hello = JSONObject().put("device", android.os.Build.MODEL).put("calls", callsOn).put("messages", messagesOn).put("trusted", trusted ?: "").put("items", items)
        return CommunityReports.sendLocked(context, key, "hello", "Linked to ${android.os.Build.MODEL}", "", hello)
    }

    fun unlink(context: Context) {
        val key = key(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        if (key != null) Thread { CommunityReports.sendLocked(context, key, "unlinked", "This phone signed the browser out", "") }.start()
    }

    /** True when the browser signed itself out (from its Settings) after this phone linked it; then this phone forgets it too. Blocking. */
    fun browserSignedOut(context: Context): Boolean {
        val key = key(context) ?: return false
        val since = linkedAt(context) ?: return false
        val out = CommunityReports.readLocked(key).any { it.optString("kind") == "unlinked" && it.optString("by") == "web" && it.optLong("at") >= since }
        if (out) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        return out
    }

    /** Routine "checked, nothing found" lines stay on the phone: they say nothing and would use up the daily limit. */
    fun worthSending(e: ActivityEvent) = e.warning || e.kind == "call" || e.kind == "payment"

    fun mirror(context: Context, e: ActivityEvent) {
        if (!worthSending(e)) return
        val key = key(context) ?: return
        Thread { CommunityReports.sendLocked(context, key, e.kind, e.title, e.detail, JSONObject().put("warning", e.warning).put("at", e.at)) }.start()
    }
}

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
        val hello = JSONObject().put("device", android.os.Build.MODEL).put("calls", callsOn).put("messages", messagesOn).put("trusted", trusted ?: "")
        return CommunityReports.sendLocked(context, key, "hello", "Linked to ${android.os.Build.MODEL}", "", hello) && sendHistory(context, key)
    }

    /** The phone's whole Activity, in as many rows as it takes (the server caps a row at 4000 characters). Blocking. */
    private fun sendHistory(context: Context, key: ByteArray): Boolean {
        val rows = mutableListOf(JSONArray())
        ActivityLog.load(context).forEach {
            val item = JSONObject().put("at", it.at).put("kind", it.kind).put("warning", it.warning).put("title", it.title).put("detail", it.detail.take(160))
            if (rows.last().length() > 0 && rows.last().toString().length + item.toString().length > 2400) rows += JSONArray()
            rows.last().put(item)
        }
        val ok = rows.filter { it.length() > 0 }.all { CommunityReports.sendLocked(context, key, "history", "", "", JSONObject().put("items", it)) }
        if (ok) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("history_sent", true).apply()
        return ok
    }

    /** Browsers linked before the history was sent get it once. Blocking. */
    fun sendHistoryOnce(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("history_sent", false)) return
        sendHistory(context, key(context) ?: return)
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

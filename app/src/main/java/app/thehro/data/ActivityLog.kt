package app.thehro.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One line per thing Thehro checked. Never stores message text, numbers or names. */
data class ActivityEvent(val at: Long, val kind: String, val warning: Boolean, val title: String, val detail: String)

object ActivityLog {
    const val PREFS = "thehro_activity"

    @Synchronized
    fun add(context: Context, kind: String, warning: Boolean, title: String, detail: String, now: Long = System.currentTimeMillis()) {
        val list = load(context).toMutableList()
        val last = list.firstOrNull()
        // The SMS receiver and the Messages notification both report one SMS: keep a single entry, the warning one.
        if (last != null && last.kind == kind && kind != "call" && now - last.at < 15_000) {
            if (last.warning && !warning) return
            list.removeAt(0)
        }
        list.add(0, ActivityEvent(now, kind, warning, title, detail))
        WebLink.mirror(context, list[0])
        val array = JSONArray()
        // Payments are the history people come back for: they keep their own 60 places instead of being pushed out by messages.
        (list.filter { it.kind != "payment" }.take(40) + list.filter { it.kind == "payment" }.take(60)).sortedByDescending { it.at }.forEach { array.put(JSONObject().put("at", it.at).put("kind", it.kind).put("warning", it.warning).put("title", it.title).put("detail", it.detail)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("events", array.toString()).apply()
    }

    fun load(context: Context): List<ActivityEvent> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("events", "[]"))
        (0 until array.length()).map { i ->
            array.getJSONObject(i).let { ActivityEvent(it.getLong("at"), it.getString("kind"), it.getBoolean("warning"), it.getString("title"), it.getString("detail")) }
        }
    }.getOrDefault(emptyList())

    fun clear(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()

    fun message(context: Context, source: String, check: app.thehro.core.MessageCheck, alertThreshold: Double) {
        val label = if (source == "whatsapp") "WhatsApp" else "SMS"
        val kind = if (source == "whatsapp") "whatsapp" else "sms"
        if (check.score >= alertThreshold) add(context, kind, true, "Scam-style $label", check.findings.take(2).joinToString(" · "))
        else if (check.findings.any { !it.startsWith(app.thehro.core.SenderCheck.NOTE) }) add(context, kind, false, "$label checked · be careful", check.findings.first { !it.startsWith(app.thehro.core.SenderCheck.NOTE) })
        else if (check.findings.isNotEmpty()) add(context, kind, false, "$label checked", check.findings.first().removePrefix(app.thehro.core.SenderCheck.NOTE))
        else add(context, kind, false, "$label checked", "No scam signs found")
    }
}

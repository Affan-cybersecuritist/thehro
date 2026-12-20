package app.thehro.data

import android.content.Context
import app.thehro.core.AutomaticMessageMonitor
import app.thehro.core.CallStory
import app.thehro.core.CallerTrust
import app.thehro.core.MessageCheck
import org.json.JSONArray
import org.json.JSONObject

/**
 * Keeps, on the phone only, one story per incoming or WhatsApp call: who called, and every message, QR, payment link,
 * UPI app and payment that followed while the call was on or in the half hour after it. The last 10 calls are kept.
 */
object CallStoryStore {
    private const val PREFS = "thehro_call_story"
    private const val KEEP = 10

    /** A new incoming or internet call starts its story (the user's own outgoing calls don't). */
    @Synchronized
    fun begin(context: Context, startedAt: Long, internet: Boolean) {
        val list = load(context).toMutableList()
        // The phone rang and was then answered: one call, one story.
        if (list.firstOrNull()?.let { it.endedAt == null && kotlin.math.abs(it.startedAt - startedAt) < 5 * 60_000 } == true) return
        list.add(0, withCaller(context, CallStory.Story(startedAt, startedAt, null, null, null, CallerTrust.UNKNOWN, 0, internet,
            listOf(CallStory.Event(startedAt, CallStory.Kind.CALL)))))
        save(context, list)
    }

    @Synchronized
    fun end(context: Context, endedAt: Long) {
        val list = load(context).toMutableList()
        val i = list.indexOfFirst { it.endedAt == null }
        if (i < 0) return
        list[i] = withCaller(context, list[i]).copy(endedAt = endedAt)
        save(context, list)
    }

    /** The story a new message, QR or payment belongs to: the live call, or one that ended in the last half hour. */
    fun current(context: Context, now: Long = System.currentTimeMillis()): CallStory.Story? =
        load(context).firstOrNull { CallStory.active(it, now) }?.let { if (it.endedAt == null) withCaller(context, it) else it }

    fun recent(context: Context, n: Int = 5): List<CallStory.Story> = load(context).take(n)

    /** Adds one linked step to the current story. Returns the updated story, or null when no call is in play. */
    @Synchronized
    fun add(context: Context, kind: CallStory.Kind, detail: String = "", now: Long = System.currentTimeMillis()): CallStory.Story? {
        if (context.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).getBoolean("demo_active", false)) return null
        val list = load(context).toMutableList()
        val i = list.indexOfFirst { CallStory.active(it, now) }
        if (i < 0) return null
        val s = withCaller(context, list[i]).let { it.copy(events = it.events + CallStory.Event(now, kind, detail.take(80))) }
        list[i] = s
        save(context, list)
        app.thehro.telephony.CallGuard.storyChanged(context, s, now)
        return s
    }

    /** A message that arrived while a call is in play: from the caller's own number, or scam-style from anyone. */
    fun onMessage(context: Context, source: String, sender: String, check: MessageCheck, now: Long = System.currentTimeMillis()) {
        val story = current(context, now) ?: return
        val key = MessageInbox.senderKey(sender)
        val label = if (source == "whatsapp") "WhatsApp" else "SMS"
        val upi = check.vpas.firstOrNull()
        when {
            CallStory.fromCaller(story, key) -> add(context, CallStory.Kind.SMS_FROM_CALLER, listOfNotNull(label, upi).joinToString(" · "), now)
            check.score >= AutomaticMessageMonitor.ALERT_THRESHOLD -> add(context, CallStory.Kind.SCAM_MESSAGE, listOfNotNull(label, upi).joinToString(" · "), now)
        }
    }

    /** Fills in who called, once the screening service, WhatsApp or the scam-report lookup has said. */
    private fun withCaller(context: Context, s: CallStory.Story): CallStory.Story {
        val p = context.getSharedPreferences("call_context", Context.MODE_PRIVATE)
        val observed = p.getLong("observed_at", 0)
        val window = if (s.internet) 10 * 60_000 else 3 * 60_000
        if (kotlin.math.abs(observed - s.startedAt) > window || s.internet != p.contains("wa_last")) return s
        val key = p.getString("caller_key", null)
        val keys = setOfNotNull(key, p.getString("caller_name_key", null))
        val saved = if (p.contains("saved_contact")) p.getBoolean("saved_contact", false) else null
        return s.copy(callerKey = key ?: s.callerKey, callerLabel = p.getString("caller_label", null) ?: s.callerLabel,
            trust = app.thehro.telephony.CallGuard.trustOf(context, keys, saved), reports = maxOf(s.reports, p.getInt("reports", 0)))
    }

    fun load(context: Context): List<CallStory.Story> = runCatching {
        val a = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("stories", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val ev = o.optJSONArray("events") ?: JSONArray()
            CallStory.Story(o.getLong("id"), o.getLong("started"), if (o.has("ended")) o.getLong("ended") else null,
                o.optString("label").ifBlank { null }, o.optString("key").ifBlank { null },
                runCatching { CallerTrust.valueOf(o.optString("trust")) }.getOrDefault(CallerTrust.UNKNOWN), o.optInt("reports"), o.optBoolean("internet"),
                (0 until ev.length()).mapNotNull { j ->
                    val e = ev.getJSONObject(j)
                    runCatching { CallStory.Event(e.getLong("at"), CallStory.Kind.valueOf(e.getString("kind")), e.optString("detail")) }.getOrNull()
                })
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, list: List<CallStory.Story>) {
        val a = JSONArray()
        list.take(KEEP).forEach { s ->
            a.put(JSONObject().put("id", s.id).put("started", s.startedAt).apply { s.endedAt?.let { put("ended", it) } }
                .put("label", s.callerLabel.orEmpty()).put("key", s.callerKey.orEmpty()).put("trust", s.trust.name).put("reports", s.reports)
                .put("internet", s.internet)
                .put("events", JSONArray().apply { s.events.takeLast(30).forEach { put(JSONObject().put("at", it.at).put("kind", it.kind.name).put("detail", it.detail)) } }))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("stories", a.toString()).apply()
    }

    fun clear(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("stories").apply()
}

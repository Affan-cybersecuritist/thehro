package app.thehro.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One incoming phone or WhatsApp call. Kept on this phone for 7 days, like the message inbox. */
data class CallRecord(
    val at: Long, val source: String, val caller: String, val key: String,
    val saved: Boolean, val international: Boolean, val answered: Boolean, val minutes: Long, val verdict: String?,
    /** The user dialled it. Android gives no number for an outgoing call, so it is listed without one. */
    val outgoing: Boolean = false,
)

object CallBook {
    const val PREFS = "thehro_calls"
    private const val KEEP_MS = 7L * 24 * 60 * 60_000

    @Synchronized
    fun add(context: Context, call: CallRecord) {
        // A WhatsApp call is reported when it rings, is missed, and when it ends: keep one entry, the latest.
        val list = load(context).filterNot { it.source == call.source && it.key == call.key && kotlin.math.abs(it.at - call.at) < 3 * 60_000 }
        save(context, listOf(call) + list)
    }

    fun load(context: Context, now: Long = System.currentTimeMillis()): List<CallRecord> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("calls", "[]"))
        (0 until array.length()).map { i ->
            array.getJSONObject(i).let {
                CallRecord(it.getLong("at"), it.getString("source"), it.getString("caller"), it.getString("key"), it.getBoolean("saved"),
                    it.getBoolean("international"), it.getBoolean("answered"), it.getLong("minutes"), it.optString("verdict").ifBlank { null },
                    it.optBoolean("outgoing", false))
            }
        }.filter { now - it.at < KEEP_MS }
    }.getOrDefault(emptyList())

    fun mark(context: Context, at: Long, verdict: String?) = save(context, load(context).map { if (it.at == at) it.copy(verdict = verdict) else it })

    fun clear(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()

    private fun save(context: Context, list: List<CallRecord>) {
        val array = JSONArray()
        list.take(100).forEach {
            array.put(JSONObject().put("at", it.at).put("source", it.source).put("caller", it.caller).put("key", it.key).put("saved", it.saved)
                .put("international", it.international).put("answered", it.answered).put("minutes", it.minutes).put("verdict", it.verdict ?: "").put("outgoing", it.outgoing))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("calls", array.toString()).apply()
    }

    /**
     * The call-log entry for a call that just ended. Every call gets one, so the Calls screen lists everything the Live activity
     * feed shows: incoming calls Thehro identified, the user's own outgoing calls, and WhatsApp or internet calls whose caller
     * Thehro couldn't name. (Earlier versions kept only identified incoming calls, so the Calls screen looked empty.)
     */
    fun entryFor(startedAt: Long, internet: Boolean, outgoing: Boolean, known: Boolean, label: String?, key: String?, saved: Boolean,
                 international: Boolean, answered: Boolean, minutes: Long): CallRecord = when {
        outgoing -> CallRecord(startedAt, "phone", "Outgoing call", "", saved = true, international = false, answered = answered, minutes = minutes, verdict = null, outgoing = true)
        known -> CallRecord(startedAt, if (internet) "whatsapp" else "phone", label?.takeIf { it.isNotBlank() } ?: "Unknown caller", key.orEmpty(), saved, international, answered, minutes, null)
        internet -> CallRecord(startedAt, "whatsapp", "WhatsApp or internet call", "", false, false, answered, minutes, null)
        else -> CallRecord(startedAt, "phone", "Unknown caller", "", false, false, answered, minutes, null)
    }

    /** Why a call may be a scam, strongest first. Thehro never hears a call: it judges who called and what they did next. */
    fun signals(call: CallRecord, messagesAfter: List<InboxMessage>, reports: Int): List<String> = buildList {
        if (call.outgoing) { add("You made this call. Android doesn't tell apps the number you dialled."); return@buildList }
        if (call.verdict == "scam") add("You marked this call as a scam.")
        if (app.thehro.core.Reports.confirmed(reports)) add("$reports Thehro users reported this number as a scam.")
        else if (reports > 0) add("$reports Thehro user${if (reports == 1) "" else "s"} reported this number. A few reports can be a mistake or a prank.")
        messagesAfter.firstOrNull { it.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD }?.let {
            add("Also sent you a scam-style ${if (it.source == "whatsapp") "WhatsApp message" else "SMS"}: \"${it.text.replace('\n', ' ').let { t -> if (t.length > 80) t.take(80).substringBeforeLast(' ') + "…" else t }}\"")
        }
        if (call.international) add("An international number. Scam call centres often call from abroad.")
        if (!call.saved) add("Not in your contacts.")
        if (!call.saved && call.answered && call.minutes >= 20) add("A ${call.minutes}-minute call with a stranger. Scammers keep people on the line so they can't check with anyone.")
    }

    /** "scam", "careful", "known" or "safe" for the badge. */
    fun level(call: CallRecord, messagesAfter: List<InboxMessage>, reports: Int): String = when {
        call.verdict == "safe" -> "safe"
        call.outgoing -> "outgoing"
        call.verdict == "scam" || app.thehro.core.Reports.confirmed(reports) || messagesAfter.any { it.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD } -> "scam"
        !call.saved || call.international -> "careful"
        else -> "known"
    }

    /** Messages from this caller in the hour before or after the call ("did you see my message?" works both ways). */
    fun messagesAfter(call: CallRecord, inbox: List<InboxMessage>): List<InboxMessage> =
        inbox.filter { MessageInbox.senderKey(it.sender).let { k -> k == call.key || k == MessageInbox.senderKey(call.caller) } && kotlin.math.abs(it.at - call.at) < 60 * 60_000 }
}

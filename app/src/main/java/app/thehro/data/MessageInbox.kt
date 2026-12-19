package app.thehro.data

import android.content.Context
import app.thehro.core.AutomaticMessageMonitor
import app.thehro.core.MessageCheck
import app.thehro.messages.postReviewAlert
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class InboxMessage(
    val id: Long, val at: Long, val source: String, val sender: String, val text: String,
    val score: Double, val findings: List<String>, val verdict: String?,
    val ai: String? = null, val aiReason: String? = null
)

/** Messages Thehro checked, kept only on this phone for 7 days so the user can review and label them. */
object MessageInbox {
    const val PREFS = "thehro_inbox"
    private const val KEEP_MS = 7 * 24 * 60 * 60 * 1000L
    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun aiEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("ai", true)
    fun setAiEnabled(context: Context, on: Boolean) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("ai", on).apply()

    /** OTPs, account and card numbers never leave the phone: every run of 4+ digits is masked before the AI sees the text. */
    fun maskNumbers(text: String) = text.replace(Regex("\\d{4,}"), "####")

    /** "VM-AIRTEL-S", "AX-AIRTEL" and "Airtel" are one sender; phone numbers compare on their last 10 digits. */
    fun senderKey(sender: String): String {
        val s = sender.trim().uppercase()
        val digits = s.filter(Char::isDigit)
        if (digits.length >= 10 && s.none { it.isLetter() }) return digits.takeLast(10)
        return s.replace(Regex("^[A-Z]{2}-"), "").replace(Regex("-[SPTG]$"), "")
    }

    fun phoneNumber(sender: String): String? = senderKey(sender).takeIf { it.length == 10 && it.all(Char::isDigit) }

    /** Records the message and returns true when the user should be alerted. */
    @Synchronized
    fun receive(context: Context, source: String, sender: String, text: String, check: MessageCheck, now: Long = System.currentTimeMillis()): Boolean {
        if (System.currentTimeMillis() - now > KEEP_MS) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = load(context, now).toMutableList()
        // The SMS receiver and the Messages app notification report the same SMS.
        if (list.any { it.source == source && it.text == text && kotlin.math.abs(now - it.at) < 2 * 60_000 }) return false
        val trusted = isTrusted(context, sender)
        list.add(0, InboxMessage(now, now, source, sender.ifBlank { "Unknown sender" }, text, check.score, check.findings, if (trusted) "trusted" else null))
        prefs.edit().putString("messages", toJson(list.take(150))).apply()
        val label = if (source == "whatsapp") "WhatsApp" else "SMS"
        if (trusted) {
            ActivityLog.add(context, source, false, "$label checked", "From ${sender.ifBlank { "a sender" }}, who you trust", now)
            return false
        }
        ActivityLog.message(context, source, check, AutomaticMessageMonitor.ALERT_THRESHOLD)
        if (aiEnabled(context)) aiScope.launch { aiReview(context.applicationContext, now, source, label, text, check) }
        return check.score >= AutomaticMessageMonitor.ALERT_THRESHOLD
    }

    // AI can only raise a warning, never clear one: a scammer cannot talk it out of the rules' alert.
    private suspend fun aiReview(context: Context, id: Long, source: String, label: String, text: String, check: MessageCheck) {
        val r = CommunityReports.explain(context, maskNumbers(text)) ?: return
        val verdict = r.optString("verdict")
        val reason = r.optString("reason")
        val raise = verdict == "scam" && check.score < AutomaticMessageMonitor.ALERT_THRESHOLD
        val raised = MessageCheck(.75, check.findings + "AI review: $reason", check.vpas)
        update(context, id) { if (raise) it.copy(ai = verdict, aiReason = reason, score = raised.score, findings = raised.findings) else it.copy(ai = verdict, aiReason = reason) }
        if (!raise) return
        AutomaticMessageSignalStore.save(context, source, raised)
        ActivityLog.add(context, source, true, "AI flagged a scam $label", reason)
        context.postReviewAlert(label, raised.findings.size)
    }

    @Synchronized
    private fun update(context: Context, id: Long, change: (InboxMessage) -> InboxMessage) {
        val list = load(context).map { if (it.id == id) change(it) else it }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("messages", toJson(list)).apply()
    }

    fun load(context: Context, now: Long = System.currentTimeMillis()): List<InboxMessage> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("messages", "[]"))
        (0 until array.length()).map { i ->
            array.getJSONObject(i).let { o ->
                val findings = o.getJSONArray("findings")
                InboxMessage(o.getLong("id"), o.getLong("at"), o.getString("source"), o.getString("sender"), o.getString("text"), o.getDouble("score"),
                    (0 until findings.length()).map { findings.getString(it) }, o.optString("verdict").ifBlank { null },
                    o.optString("ai").ifBlank { null }, o.optString("aiReason").ifBlank { null })
            }
        }.filter { now - it.at < KEEP_MS }
    }.getOrDefault(emptyList())

    fun mark(context: Context, id: Long, verdict: String?) = update(context, id) { it.copy(verdict = verdict) }

    fun isTrusted(context: Context, sender: String) = senderKey(sender) in set(context, "trusted")
    fun setTrusted(context: Context, sender: String, trusted: Boolean) = update(context, "trusted", senderKey(sender), trusted)
    fun trustedSenders(context: Context): Set<String> = set(context, "trusted")
    fun isBlocked(context: Context, number: String) = senderKey(number) in set(context, "blocked")
    fun setBlocked(context: Context, sender: String, blocked: Boolean) = update(context, "blocked", senderKey(sender), blocked)

    fun clear(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("messages").apply()

    private fun set(context: Context, name: String): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(name, emptySet()).orEmpty()

    private fun update(context: Context, name: String, key: String, add: Boolean) {
        val next = set(context, name).toMutableSet().apply { if (add) add(key) else remove(key) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(name, next).apply()
    }

    private fun toJson(list: List<InboxMessage>): String = JSONArray().apply {
        list.forEach { m ->
            put(JSONObject().put("id", m.id).put("at", m.at).put("source", m.source).put("sender", m.sender).put("text", m.text)
                .put("score", m.score).put("findings", JSONArray(m.findings)).put("verdict", m.verdict ?: "").put("ai", m.ai ?: "").put("aiReason", m.aiReason ?: ""))
        }
    }.toString()
}

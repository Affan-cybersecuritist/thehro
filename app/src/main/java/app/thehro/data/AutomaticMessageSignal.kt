package app.thehro.data

import android.content.Context
import app.thehro.core.MessageCheck
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class AutomaticMessageSignal(
    val source: String,
    val observedAt: Long,
    val score: Double,
    val findings: List<String>,
    val linkedToNextPayment: Boolean,
    val linkedVpa: String?,
    val vpas: List<String> = emptyList(),
    /** Sender keys (MessageInbox.senderKey) of the warning messages, to link them to the caller. */
    val senders: Set<String> = emptySet(),
    /** How many warning messages of the last MAX_AGE are merged here. */
    val count: Int = 1,
)

/**
 * Persists only short-lived risk signals, up to MAX_KEEP warning messages from the last MAX_AGE.
 * A newer, milder warning never hides an earlier scam message: the payment check sees the strongest one,
 * every UPI ID any of them carried, and who sent them. Raw message text is never written here.
 */
object AutomaticMessageSignalStore {
    private const val PREFS = "thehro_message_signal"
    private const val MAX_AGE_MS = 45 * 60 * 1000L
    private const val MAX_KEEP = 8

    fun save(context: Context, source: String, check: MessageCheck, now: Long = System.currentTimeMillis(), sender: String = "") {
        if (check.findings.none { !it.startsWith(app.thehro.core.SenderCheck.NOTE) }) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val safeSource = if (source == "whatsapp") "WhatsApp" else "SMS"
        val key = sender.takeIf { it.isNotBlank() }?.let(MessageInbox::senderKey).orEmpty()
        val entry = JSONObject().put("source", safeSource).put("observed_at", now).put("score", check.score)
            .put("findings", JSONArray(check.findings)).put("vpas", JSONArray(check.vpas)).put("sender", key)
        // The same message re-checked (AI or community reports raised it) replaces its earlier entry instead of counting twice.
        val kept = entries(prefs, now).filterNot { key.isNotBlank() && it.optString("sender") == key && kotlin.math.abs(it.optLong("observed_at") - now) < 2 * 60_000 }
        val next = JSONArray().apply { (listOf(entry) + kept).take(MAX_KEEP).forEach { put(it) } }
        prefs.edit().putString("entries", next.toString()).putBoolean("linked_to_next_payment", false).remove("linked_vpa").apply()
    }

    fun linkToNextPayment(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("linked_to_next_payment", true)
            .remove("linked_vpa")
            .apply()
    }

    fun linkToPayment(context: Context, vpa: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("linked_to_next_payment", true)
            .putString("linked_vpa", vpa.trim().lowercase(Locale.ROOT))
            .apply()
    }

    fun consume(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun entries(prefs: android.content.SharedPreferences, now: Long): List<JSONObject> = runCatching {
        val array = JSONArray(prefs.getString("entries", "[]"))
        (0 until array.length()).map(array::getJSONObject).filter { now - it.optLong("observed_at") in 0..MAX_AGE_MS }
    }.getOrDefault(emptyList())

    fun loadRecent(context: Context, now: Long = System.currentTimeMillis()): AutomaticMessageSignal? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = entries(prefs, now)
        if (list.isEmpty()) {
            // Expired entries, or the single-slot format of earlier versions: start clean.
            if (prefs.contains("entries") || prefs.contains("observed_at")) prefs.edit().clear().apply()
            return null
        }
        fun strings(o: JSONObject, name: String) = o.optJSONArray(name)?.let { j -> (0 until j.length()).map(j::getString) }.orEmpty()
        val strongest = list.maxBy { it.optDouble("score") }
        // The strongest message's reasons first, then anything new the others add.
        val findings = (strings(strongest, "findings") + list.flatMap { strings(it, "findings") }).distinct()
        if (findings.isEmpty()) return null
        return AutomaticMessageSignal(
            source = strongest.optString("source", "message"),
            observedAt = strongest.optLong("observed_at"),
            score = strongest.optDouble("score"),
            findings = findings,
            linkedToNextPayment = prefs.getBoolean("linked_to_next_payment", false),
            linkedVpa = prefs.getString("linked_vpa", null),
            vpas = list.flatMap { strings(it, "vpas") }.map { it.lowercase(Locale.ROOT) }.distinct(),
            senders = list.mapNotNull { it.optString("sender").takeIf(String::isNotBlank) }.toSet(),
            count = list.size,
        )
    }
}

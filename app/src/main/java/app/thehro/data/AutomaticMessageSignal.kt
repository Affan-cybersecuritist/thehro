package app.thehro.data

import android.content.Context
import app.thehro.core.MessageCheck
import org.json.JSONArray
import java.util.Locale

data class AutomaticMessageSignal(
    val source: String,
    val observedAt: Long,
    val score: Double,
    val findings: List<String>,
    val linkedToNextPayment: Boolean,
    val linkedVpa: String?,
    val vpas: List<String> = emptyList()
)

/** Persists only a short-lived risk signal. Raw message text is never written to storage. */
object AutomaticMessageSignalStore {
    private const val PREFS = "thehro_message_signal"
    private const val MAX_AGE_MS = 30 * 60 * 1000L

    fun save(context: Context, source: String, check: MessageCheck, now: Long = System.currentTimeMillis()) {
        if (check.findings.none { !it.startsWith(app.thehro.core.SenderCheck.NOTE) }) return
        val safeSource = if (source == "whatsapp") "WhatsApp" else "SMS"
        val reasons = JSONArray().apply { check.findings.forEach { put(it) } }.toString()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("source", safeSource)
            .putLong("observed_at", now)
            .putFloat("score", check.score.toFloat())
            .putString("findings", reasons)
            .putString("vpas", JSONArray(check.vpas).toString())
            .putBoolean("linked_to_next_payment", false)
            .remove("linked_vpa")
            .apply()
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

    fun loadRecent(context: Context, now: Long = System.currentTimeMillis()): AutomaticMessageSignal? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val observedAt = prefs.getLong("observed_at", 0L)
        if (observedAt <= 0) return null
        if (now - observedAt !in 0..MAX_AGE_MS) {
            prefs.edit().clear().apply()
            return null
        }
        val findings = runCatching {
            val json = JSONArray(prefs.getString("findings", "[]"))
            (0 until json.length()).map(json::getString)
        }.getOrDefault(emptyList())
        if (findings.isEmpty()) return null
        return AutomaticMessageSignal(
            source = prefs.getString("source", "message").orEmpty(),
            observedAt = observedAt,
            score = prefs.getFloat("score", 0f).toDouble(),
            findings = findings,
            linkedToNextPayment = prefs.getBoolean("linked_to_next_payment", false),
            linkedVpa = prefs.getString("linked_vpa", null),
            vpas = runCatching { JSONArray(prefs.getString("vpas", "[]")).let { j -> (0 until j.length()).map(j::getString) } }.getOrDefault(emptyList())
        )
    }
}

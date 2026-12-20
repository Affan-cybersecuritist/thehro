package app.thehro.data

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Shared scam reports in Supabase (schema: supabase/schema.sql). Only SHA-256 hashes of UPI IDs leave the phone.
 * The publishable key is meant to ship in apps; row-level security is what protects the table.
 */
object CommunityReports {
    private const val BASE = "https://tntiwuunnebhkwbuscsd.supabase.co"
    private const val KEY = "sb_publishable_lG-WrV2WOE26kqcoSmiaAQ_BSm4ynQr"
    private const val PREFS = "thehro_community"

    fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.trim().lowercase().toByteArray()).joinToString("") { "%02x".format(it) }

    /** Null when offline or the server fails: the payment review then simply goes without this signal. */
    suspend fun count(vpa: String, kind: String = "upi"): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val value = if (kind == "phone") vpa.filter(Char::isDigit).takeLast(10) else vpa
            val (code, body) = post("/rest/v1/rpc/report_count", JSONObject().put("p_kind", kind).put("p_hash", hash(value)).toString(), null)
            if (code == 200) body.trim().toInt() else null
        }.getOrNull()
    }

    suspend fun report(context: Context, vpa: String, kind: String = "upi"): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val token = token(context) ?: return@runCatching false
            val (code, _) = post("/rest/v1/scam_reports", JSONObject().put("kind", kind).put("value_hash", hash(if (kind == "phone") vpa.filter(Char::isDigit).takeLast(10) else vpa)).toString(), token)
            code == 201 || code == 409 // 409: this phone already reported it
        }.getOrDefault(false)
    }

    /** Gemini's plain-words opinion through the Supabase "explain" function. Only called when the user taps; null when offline. */
    /** mode: "message" (an SMS or WhatsApp text), "call" (what a caller said and asked) or "hold" (why a payment was paused).
     *  facts: what the phone already checked (sender saved or not, called just now, reports, rule findings), so the AI judges
     *  the situation and not the words alone. The answer comes in the app's language and names the scam script it saw. */
    suspend fun explain(context: Context, text: String, mode: String = "message", facts: JSONObject? = null): JSONObject? = withContext(Dispatchers.IO) {
        // One gate for every AI use (messages, calls, hold screen): with "AI checks" off, no text leaves the phone.
        if (!MessageInbox.aiEnabled(context)) return@withContext null
        val result = runCatching {
            val token = token(context) ?: return@runCatching "offline" to null
            val lang = context.resources.configuration.locales[0].language.takeIf { it in setOf("en", "hi", "ta") } ?: "en"
            val request = JSONObject().put("text", text.take(2000)).put("mode", mode).put("lang", lang).apply { if (facts != null) put("facts", facts) }
            val (code, body) = post("/functions/v1/explain", request.toString(), token, 20_000)
            when (code) { 200 -> "ok" to JSONObject(body); 429 -> "limit" to null; else -> "error" to null }
        }.getOrDefault("offline" to null)
        // Remembered quietly for Settings; the user is never interrupted about AI availability.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("ai_status", result.first).putLong("ai_status_at", System.currentTimeMillis()).apply()
        result.second
    }

    /** Plain words for Settings: how the last AI check went. */
    fun aiStatus(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = prefs.getLong("ai_status_at", 0).takeIf { it > 0 } ?: return null
        val sameDay = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now()
        return when (prefs.getString("ai_status", null)) {
            "ok" -> "Working. Last AI check ${if (sameDay) "today" else "earlier"}."
            "limit" -> if (sameDay) "Paused for today: the free daily AI limit is used up. Thehro's on-phone check keeps protecting you; AI resumes tomorrow." else "Working."
            "offline" -> "Last AI check couldn't connect. Thehro's on-phone check covered that message."
            else -> "The AI service didn't answer last time. Thehro's on-phone check covered that message."
        }
    }

    /** Hash of the pairing secret: the trusted person's page finds this phone's alerts by it. */
    fun pairId(secret: ByteArray): String = MessageDigest.getInstance("SHA-256").digest("thehro-pair|".toByteArray() + secret).joinToString("") { "%02x".format(it) }

    /** Sends the paired trusted person an alert, encrypted on this phone (AES-GCM); Supabase only ever stores ciphertext. */
    suspend fun alertTrusted(context: Context, kind: String, title: String, detail: String, extra: JSONObject? = null): Boolean = withContext(Dispatchers.IO) {
        val stored = context.getSharedPreferences("trusted_person", Context.MODE_PRIVATE).getString("pair_secret", null) ?: return@withContext false
        val secret = runCatching { app.thehro.security.SecretVault().decrypt(stored) }.getOrNull() ?: return@withContext false
        val payload = (extra ?: JSONObject()).apply { if (!has("at")) put("at", System.currentTimeMillis()) }
        if (sendLocked(context, secret, kind, title, detail, payload)) return@withContext true
        // Many phones lose mobile data during a voice call, the very moment Thehro alerts; keep trying after the call.
        // shortcut: retries live in memory and stop if Android kills the process; move to WorkManager if that shows up in the field.
        val app = context.applicationContext
        retryScope.launch { for (wait in RETRY_SECONDS) { delay(wait * 1000L); if (sendLocked(app, secret, kind, title, detail, payload)) break } }
        false
    }

    private val retryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val RETRY_SECONDS = listOf(15L, 30L, 60L, 120L, 240L, 480L)

    /** Posts {at, kind, title, detail, ...extra} locked with a key only the paired page holds. Blocking: call off the main thread. */
    fun sendLocked(context: Context, secret: ByteArray, kind: String, title: String, detail: String, extra: JSONObject? = null): Boolean =
        runCatching {
            val token = token(context) ?: return@runCatching false
            val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
            val key = javax.crypto.spec.SecretKeySpec(MessageDigest.getInstance("SHA-256").digest("thehro-alerts|".toByteArray() + secret), "AES")
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, iv)) }
            val json = extra ?: JSONObject()
            if (!json.has("at")) json.put("at", System.currentTimeMillis())
            val plain = json.put("kind", kind).put("title", title).put("detail", detail.take(400)).toString()
            val b64 = { b: ByteArray -> android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING) }
            val body = JSONObject().put("pair_id", pairId(secret)).put("iv", b64(iv)).put("data", b64(cipher.doFinal(plain.toByteArray()))).toString()
            post("/rest/v1/pair_alerts", body, token).first == 201
        }.getOrDefault(false)

    /** Rows locked with this secret, newest first; rows it cannot open are skipped. Blocking. */
    fun readLocked(secret: ByteArray): List<JSONObject> = runCatching {
        val (code, body) = post("/rest/v1/rpc/pair_alerts_for", JSONObject().put("p_pair", pairId(secret)).toString(), null)
        if (code != 200) return@runCatching emptyList()
        val key = javax.crypto.spec.SecretKeySpec(MessageDigest.getInstance("SHA-256").digest("thehro-alerts|".toByteArray() + secret), "AES")
        val unb64 = { s: String -> android.util.Base64.decode(s, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP) }
        val rows = org.json.JSONArray(body)
        (0 until rows.length()).mapNotNull { i ->
            runCatching {
                val row = rows.getJSONObject(i)
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, unb64(row.getString("iv")))) }
                JSONObject(String(cipher.doFinal(unb64(row.getString("data")))))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    // An anonymous Supabase user per install: no sign-up screen, but one vote per phone.
    private fun token(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val access = prefs.getString("access_token", null)
        if (access != null && System.currentTimeMillis() < prefs.getLong("expires_at", 0)) return access
        val refresh = prefs.getString("refresh_token", null)
        val (code, body) = if (refresh != null) post("/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refresh).toString(), null)
            else post("/auth/v1/signup", "{}", null)
        if (code != 200) {
            if (refresh != null) prefs.edit().clear().apply()
            return null
        }
        val json = JSONObject(body)
        prefs.edit().putString("access_token", json.getString("access_token")).putString("refresh_token", json.getString("refresh_token"))
            .putLong("expires_at", System.currentTimeMillis() + (json.optLong("expires_in", 3600) - 120) * 1000).apply()
        return json.getString("access_token")
    }

    // Mobile data often takes 2 s or more to reach the backend; read-only lookups (rpc) are retried once, writes never (no double reports).
    private fun post(path: String, body: String, bearer: String?, timeoutMs: Int = 8000): Pair<Int, String> {
        if (!path.startsWith("/rest/v1/rpc/")) return send(path, body, bearer, timeoutMs)
        val first = runCatching { send(path, body, bearer, timeoutMs) }
        return first.getOrNull()?.takeIf { it.first < 500 } ?: send(path, body, bearer, timeoutMs)
    }

    private fun send(path: String, body: String, bearer: String?, timeoutMs: Int): Pair<Int, String> {
        val connection = URL(BASE + path).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8000
            connection.readTimeout = timeoutMs
            connection.doOutput = true
            connection.setRequestProperty("apikey", KEY)
            connection.setRequestProperty("Content-Type", "application/json")
            bearer?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            code to ((if (code < 400) connection.inputStream else connection.errorStream)?.bufferedReader()?.readText().orEmpty())
        } finally {
            connection.disconnect()
        }
    }
}

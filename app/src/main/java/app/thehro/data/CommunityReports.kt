package app.thehro.data

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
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
    suspend fun count(vpa: String): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val (code, body) = post("/rest/v1/rpc/report_count", JSONObject().put("p_kind", "upi").put("p_hash", hash(vpa)).toString(), null)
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
    suspend fun explain(context: Context, text: String): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val token = token(context) ?: return@runCatching null
            val (code, body) = post("/functions/v1/explain", JSONObject().put("text", text.take(2000)).toString(), token, 20_000)
            if (code == 200) JSONObject(body) else null
        }.getOrNull()
    }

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

    private fun post(path: String, body: String, bearer: String?, timeoutMs: Int = 4000): Pair<Int, String> {
        val connection = URL(BASE + path).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 4000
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

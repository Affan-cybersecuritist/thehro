package app.thehro.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Base64
import app.thehro.core.HoldState
import app.thehro.core.Payment
import app.thehro.core.PaymentHistory
import app.thehro.core.Level
import app.thehro.core.RiskAssessment
import app.thehro.core.RiskReason
import org.json.JSONArray
import org.json.JSONObject
import app.thehro.security.SecretVault

data class StoredHold(val payment: Payment, val requestId: String, val secret: ByteArray, val state: HoldState, val coolingMinutes: Int, val assessment: RiskAssessment?)

class LocalStore(context: Context) : SQLiteOpenHelper(context, "thehro-local.db", null, 5) {
    private val vault = SecretVault()
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history(vpa TEXT PRIMARY KEY, amount REAL NOT NULL, name TEXT NOT NULL DEFAULT '', known_from INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE hold(id INTEGER PRIMARY KEY CHECK(id=1), vpa TEXT NOT NULL, name TEXT NOT NULL, amount REAL NOT NULL, note TEXT NOT NULL, request_id TEXT NOT NULL, secret TEXT NOT NULL, phase TEXT NOT NULL, ends_at INTEGER NOT NULL, cooling_minutes INTEGER NOT NULL DEFAULT 30, risk_score INTEGER NOT NULL DEFAULT 0, risk_level TEXT NOT NULL DEFAULT 'HOLD', risk_reasons TEXT NOT NULL DEFAULT '[]')")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE hold ADD COLUMN cooling_minutes INTEGER NOT NULL DEFAULT 30")
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE hold ADD COLUMN risk_score INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE hold ADD COLUMN risk_level TEXT NOT NULL DEFAULT 'HOLD'")
            db.execSQL("ALTER TABLE hold ADD COLUMN risk_reasons TEXT NOT NULL DEFAULT '[]'")
        }
        if (oldVersion < 4) db.execSQL("ALTER TABLE history ADD COLUMN name TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 5) db.execSQL("ALTER TABLE history ADD COLUMN known_from INTEGER NOT NULL DEFAULT 0")
    }

    /** Payees Thehro treats as known. One paid under warning signs counts only from known_from (a day later), so a scammer's
     *  "send Re 1 to verify" or a payment pushed through during a call can't make their UPI ID look familiar for the big one. */
    fun history(now: Long = System.currentTimeMillis()): List<PaymentHistory> =
        readableDatabase.rawQuery("SELECT vpa, amount, name FROM history WHERE known_from <= ?", arrayOf(now.toString())).use { c ->
            buildList { while (c.moveToNext()) add(PaymentHistory(c.getString(0), c.getDouble(1), c.getString(2))) }
        }

    fun clearHistory() { writableDatabase.delete("history", null, null) }

    /** knownFrom: when this payee starts to count as known. A payee already known stays known. */
    fun recordHandoff(payment: Payment, knownFrom: Long = System.currentTimeMillis()) {
        val earlier = readableDatabase.rawQuery("SELECT known_from FROM history WHERE vpa = ?", arrayOf(payment.vpa)).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
        writableDatabase.insertWithOnConflict("history", null, ContentValues().apply {
            put("vpa", payment.vpa); put("amount", payment.amount); put("name", payment.name); put("known_from", minOf(earlier ?: knownFrom, knownFrom))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun saveHold(payment: Payment, requestId: String, secret: ByteArray, state: HoldState, coolingMinutes: Int = 30, assessment: RiskAssessment? = null) {
        val phase = when (state) { HoldState.OnCall -> "on_call"; is HoldState.Cooling -> "cooling"; HoldState.Releasable -> "releasable"; HoldState.Released -> "released"; HoldState.Cancelled -> "cancelled" }
        val ends = (state as? HoldState.Cooling)?.endsAt ?: 0L
        val previous = loadHold()?.assessment
        val savedAssessment = assessment ?: previous
        val reasons = JSONArray().apply {
            savedAssessment?.reasons?.forEach { reason -> put(JSONObject().put("id", reason.id).put("points", reason.points).put("text", reason.text)) }
        }
        writableDatabase.insertWithOnConflict("hold", null, ContentValues().apply {
            put("id", 1); put("vpa", payment.vpa); put("name", payment.name); put("amount", payment.amount); put("note", payment.note)
            put("request_id", requestId); put("secret", vault.encrypt(secret)); put("phase", phase); put("ends_at", ends); put("cooling_minutes", coolingMinutes.coerceIn(1, 60))
            put("risk_score", savedAssessment?.score ?: 0); put("risk_level", savedAssessment?.level?.name ?: "HOLD"); put("risk_reasons", reasons.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadHold(): StoredHold? = readableDatabase.rawQuery("SELECT vpa,name,amount,note,request_id,secret,phase,ends_at,cooling_minutes,risk_score,risk_level,risk_reasons FROM hold WHERE id=1", null).use { c ->
        if (!c.moveToFirst()) return null
        val state = when (c.getString(6)) { "on_call" -> HoldState.OnCall; "cooling" -> HoldState.Cooling(c.getLong(7)); "releasable" -> HoldState.Releasable; "released" -> HoldState.Released; else -> HoldState.Cancelled }
        // Read older prototype databases once, then all new writes use Keystore-backed encryption.
        val secret = runCatching { vault.decrypt(c.getString(5)) }
            .getOrElse { runCatching { Base64.decode(c.getString(5), Base64.NO_WRAP) }.getOrNull() }
            ?: return null
        val savedReasons = runCatching {
            val array = JSONArray(c.getString(11))
            (0 until array.length()).map { i -> array.getJSONObject(i).let { RiskReason(it.getString("id"), it.getInt("points"), it.getString("text")) } }
        }.getOrDefault(emptyList())
        val assessment = runCatching { RiskAssessment(Level.valueOf(c.getString(10)), c.getInt(9), savedReasons, c.getInt(8).coerceIn(1, 60)) }.getOrNull()
        StoredHold(Payment(c.getString(0), c.getString(1), c.getDouble(2), c.getString(3)), c.getString(4), secret, state, c.getInt(8).coerceIn(1, 60), assessment)
    }

    fun clearHold() { writableDatabase.delete("hold", "id=1", null) }
}

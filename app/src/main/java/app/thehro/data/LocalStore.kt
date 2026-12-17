package app.thehro.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Base64
import app.thehro.core.HoldState
import app.thehro.core.Payment
import app.thehro.core.PaymentHistory
import app.thehro.security.SecretVault

data class StoredHold(val payment: Payment, val requestId: String, val secret: ByteArray, val state: HoldState)

class LocalStore(context: Context) : SQLiteOpenHelper(context, "thehro-local.db", null, 1) {
    private val vault = SecretVault()
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history(vpa TEXT PRIMARY KEY, amount REAL NOT NULL)")
        db.execSQL("CREATE TABLE hold(id INTEGER PRIMARY KEY CHECK(id=1), vpa TEXT NOT NULL, name TEXT NOT NULL, amount REAL NOT NULL, note TEXT NOT NULL, request_id TEXT NOT NULL, secret TEXT NOT NULL, phase TEXT NOT NULL, ends_at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun history(): List<PaymentHistory> = readableDatabase.rawQuery("SELECT vpa, amount FROM history", null).use { c ->
        buildList { while (c.moveToNext()) add(PaymentHistory(c.getString(0), c.getDouble(1))) }
    }

    fun recordPayment(payment: Payment) {
        writableDatabase.insertWithOnConflict("history", null, ContentValues().apply { put("vpa", payment.vpa); put("amount", payment.amount) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun saveHold(payment: Payment, requestId: String, secret: ByteArray, state: HoldState) {
        val phase = when (state) { HoldState.OnCall -> "on_call"; is HoldState.Cooling -> "cooling"; HoldState.Releasable -> "releasable"; HoldState.Released -> "released"; HoldState.Cancelled -> "cancelled" }
        val ends = (state as? HoldState.Cooling)?.endsAt ?: 0L
        writableDatabase.insertWithOnConflict("hold", null, ContentValues().apply {
            put("id", 1); put("vpa", payment.vpa); put("name", payment.name); put("amount", payment.amount); put("note", payment.note)
            put("request_id", requestId); put("secret", vault.encrypt(secret)); put("phase", phase); put("ends_at", ends)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadHold(): StoredHold? = readableDatabase.rawQuery("SELECT vpa,name,amount,note,request_id,secret,phase,ends_at FROM hold WHERE id=1", null).use { c ->
        if (!c.moveToFirst()) return null
        val state = when (c.getString(6)) { "on_call" -> HoldState.OnCall; "cooling" -> HoldState.Cooling(c.getLong(7)); "releasable" -> HoldState.Releasable; "released" -> HoldState.Released; else -> HoldState.Cancelled }
        // Read older prototype databases once, then all new writes use Keystore-backed encryption.
        val secret = runCatching { vault.decrypt(c.getString(5)) }
            .getOrElse { runCatching { Base64.decode(c.getString(5), Base64.NO_WRAP) }.getOrNull() }
            ?: return null
        StoredHold(Payment(c.getString(0), c.getString(1), c.getDouble(2), c.getString(3)), c.getString(4), secret, state)
    }

    fun clearHold() { writableDatabase.delete("hold", "id=1", null) }
}

package app.thehro.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telephony.TelephonyManager

/** Keeps only call state/timestamps so the cooling clock can start after hang-up while Thehro is backgrounded. */
class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        if (context.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences("phone_call_state", Context.MODE_PRIVATE)
        val edit = prefs.edit().putString("state", state).putLong("changed_at", now)
        when (state) {
            TelephonyManager.EXTRA_STATE_OFFHOOK -> if (!prefs.getBoolean("active", false)) {
                edit.putBoolean("active", true).putLong("started_at", now)
            }
            TelephonyManager.EXTRA_STATE_RINGING -> edit.putBoolean("active", false)
            TelephonyManager.EXTRA_STATE_IDLE -> edit.putBoolean("active", false).putLong("ended_at", now)
        }
        edit.apply()
        CallGuard.onPhoneState(context, state)
    }
}

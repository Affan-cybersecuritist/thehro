package app.thehro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telephony.TelephonyManager;

/** Notes when a SIM call starts and ends. Only the state is read, never the number. */
public class PhoneStateReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent i) {
    String st = i.getStringExtra(TelephonyManager.EXTRA_STATE);
    if (st == null) return;
    Store s = new Store(c);
    long now = System.currentTimeMillis();
    if (TelephonyManager.EXTRA_STATE_IDLE.equals(st)) {
      if (Signals.callOpen(s)) s.p.edit().putLong("callEnd", now).apply();
    } else if (!Signals.callOpen(s)) {
      s.p.edit().putLong("callStart", now).apply();
    }
  }
}

package app.thehro;

import android.telecom.Call;
import android.telecom.CallScreeningService;

/**
 * Android binds this service only for calls with numbers that are not in the contacts (incoming,
 * and outgoing on Android 10+), and only after the user makes Thehro the call screening app.
 * Thehro never blocks or silences the call. It only notes the time, so that a payment made during
 * this call is known to be during a call with a stranger. The number itself is not stored.
 */
public class CallWatch extends CallScreeningService {
  @Override public void onScreenCall(Call.Details details) {
    long now = System.currentTimeMillis();
    Store s = new Store(this);
    // A screened call is always a new call starting, so it also marks the call start,
    // even if the phone-state broadcast never arrives.
    s.p.edit().putLong("screenedAt", now).putLong("callStart", now).apply();
    respondToCall(details, new CallResponse.Builder().build()); // let the call through untouched
  }
}

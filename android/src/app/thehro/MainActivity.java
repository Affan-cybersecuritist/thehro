package app.thehro;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Thehro holds a risky UPI payment while a suspicious call is live, and starts the cooling-off
 * clock only after the call ends. A call back starts the clock again. A trusted person can
 * release the payment early with a 6-digit code. Thehro never touches money: it only decides
 * when to open the user's own UPI app with a upi://pay link.
 */
public class MainActivity extends Activity {
  private static final int REQ_ROLE = 1, REQ_PHONE = 2, REQ_PAY = 3;

  private Store store;
  private Ui ui;
  private Voice voice;
  private Classifier model;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private String screen = "home";
  private boolean screenRecorded;
  private Consumer<Integer> recordingCallback;

  // the payment being prepared
  private Upi.Payee payee;
  private boolean fromOutside;
  private double amount;
  private Risk.Result result;
  private int codeTries;

  // views the one-second tick updates
  private TextView liveCall, liveScreen, liveRemote, liveMessage, holdStatus, holdClock, holdNote;
  private Button holdPay;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    store = new Store(this);
    ui = new Ui(this);
    voice = new Voice(this);
    if (!handleIntent(getIntent())) showStart();
  }

  @Override protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    handleIntent(i);
  }

  private void showStart() { if (store.hold() != null) showHold(); else showHome(); }

  /** upi://pay links from any QR scanner, and text shared from WhatsApp or SMS. */
  private boolean handleIntent(Intent i) {
    if (i == null) return false;
    if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) {
      if (store.hold() != null) { toast("A payment is already on hold. Deal with that one first."); showHold(); return true; }
      Upi.Payee p = Upi.parse(i.getData().toString());
      if (p == null) { toast("That is not a UPI payment link."); showHome(); return true; }
      startPayment(p, true);
      return true;
    }
    if (Intent.ACTION_SEND.equals(i.getAction())) {
      String t = i.getStringExtra(Intent.EXTRA_TEXT);
      showMessage(t == null ? "" : t, true);
      return true;
    }
    return false;
  }

  @Override protected void onStart() {
    super.onStart();
    if (Build.VERSION.SDK_INT >= 35) {
      recordingCallback = new Consumer<Integer>() {
        @Override public void accept(Integer state) { screenRecorded = state == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE; }
      };
      try {
        int now = getWindowManager().addScreenRecordingCallback(getMainExecutor(), recordingCallback);
        screenRecorded = now == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE;
      } catch (Throwable e) { recordingCallback = null; }
    }
    handler.post(tick);
  }

  @Override protected void onStop() {
    super.onStop();
    handler.removeCallbacks(tick);
    if (Build.VERSION.SDK_INT >= 35 && recordingCallback != null) { try { getWindowManager().removeScreenRecordingCallback(recordingCallback); } catch (Throwable ignored) { } }
    voice.stop();
  }

  @Override protected void onDestroy() { super.onDestroy(); voice.shutdown(); }

  @Override public void onBackPressed() {
    if ("home".equals(screen)) super.onBackPressed(); else showHome();
  }

  private final Runnable tick = new Runnable() {
    @Override public void run() {
      if ("home".equals(screen)) updateLive();
      else if ("hold".equals(screen)) updateHold();
      handler.postDelayed(this, 1000);
    }
  };

  private Risk.Situation situation(Signals.Extra extra) { return Signals.read(this, store, screenRecorded, extra); }

  private LinearLayout page(int bg) {
    ScrollView sv = new ScrollView(this);
    sv.setFillViewport(true);
    sv.setBackgroundColor(bg);
    LinearLayout col = ui.column(bg);
    sv.addView(col);
    setContentView(sv);
    getWindow().setStatusBarColor(bg);
    getWindow().setNavigationBarColor(bg);
    getWindow().getDecorView().setSystemUiVisibility(bg == Ui.PAPER || bg == Ui.AMBER || bg == Ui.WHITE ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
    liveCall = liveScreen = liveRemote = liveMessage = holdStatus = holdClock = holdNote = null;
    holdPay = null;
    return col;
  }

  private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

  private void say(String text) {
    String why = voice.speak(text, store.lang());
    if (why != null) toast(why);
  }

  /* ---------------- Home ---------------- */

  private void showHome() {
    screen = "home";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Thehro", Ui.INK);
    ui.body(c, "Thehro holds a payment while a stranger is on the phone with you, and for a while after the call ends.", Ui.MUTED);

    JSONObject h = store.hold();
    if (h != null) {
      LinearLayout card = ui.card(c, Ui.AMBER);
      ui.text(card, "A payment of " + Upi.inr(h.optDouble("amount")) + " to " + h.optString("name") + " is on hold.", 19, Ui.INK, true);
      ui.button(card, "Open it", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { showHold(); } });
    }

    LinearLayout live = ui.card(c, Ui.WHITE);
    ui.text(live, "What your phone sees now", 17, Ui.INK, true);
    liveCall = ui.body(live, "", Ui.INK);
    liveScreen = ui.body(live, "", Ui.INK);
    liveRemote = ui.body(live, "", Ui.INK);
    liveMessage = ui.body(live, "", Ui.INK);
    updateLive();

    ui.button(c, "Pay a UPI ID", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { showManual(); } });
    ui.body(c, "To pay a QR code, scan it with your camera or Google Lens and choose Thehro when the phone asks which app to open.", Ui.MUTED);
    ui.button(c, "Check a message someone sent", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { showMessage("", false); } });

    boolean screening = Signals.screeningOn(this);
    boolean phoneState = checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    if (!screening || !phoneState || !store.paired()) {
      LinearLayout setup = ui.card(c, Ui.WHITE);
      ui.text(setup, "Finish setting up", 17, Ui.INK, true);
      if (!screening) {
        ui.body(setup, "Let Thehro notice calls from numbers that are not in your contacts. It never blocks or records a call.", Ui.INK);
        ui.button(setup, "Turn on call checking", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { askScreeningRole(); } });
      }
      if (!phoneState) {
        ui.body(setup, "Let Thehro see when a call starts and ends, so the wait can start when you hang up.", Ui.INK);
        ui.button(setup, "Allow call status", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, REQ_PHONE); } });
      }
      if (!store.paired()) {
        ui.body(setup, "Choose one person you trust who can release a held payment.", Ui.INK);
        ui.button(setup, "Choose a trusted person", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { showPair(); } });
      }
    }
    ui.button(c, "Settings", Ui.PAPER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { showSettings(); } });
  }

  private void updateLive() {
    if (liveCall == null) return;
    Signals.Extra x = new Signals.Extra();
    Risk.Situation s = situation(x);
    long now = System.currentTimeMillis();
    int mins = Risk.callMinutes(s, now);
    String call;
    switch (s.callKind) {
      case "unknown": call = x.callerUnverified ? "Call: on a phone call. Turn on call checking to tell contacts apart." : "Call: a number not in your contacts, " + mins + " min"; break;
      case "internet": call = "Call: a WhatsApp or internet call, " + mins + " min"; break;
      case "contact": call = "Call: a saved contact"; break;
      default: call = "Call: none";
    }
    liveCall.setText(call);
    liveCall.setTextColor(Risk.suspiciousCallLive(s) ? Ui.RED : Ui.INK);
    liveScreen.setText(Build.VERSION.SDK_INT >= 35
        ? (s.screenRecorded ? "Screen: being shared or recorded" : "Screen: not shared")
        : "Screen: this phone's Android version cannot report screen sharing");
    liveScreen.setTextColor(s.screenRecorded ? Ui.RED : Ui.INK);
    liveRemote.setText(s.remoteApp == null ? "Remote-control apps: none found" : "Remote control: " + s.remoteApp);
    liveRemote.setTextColor(s.remoteApp == null ? Ui.INK : Ui.RED);
    liveMessage.setText(s.messageScore >= 0.65 ? "Last message checked: looks like a scam" : "Last message checked: nothing worrying");
    liveMessage.setTextColor(s.messageScore >= 0.65 ? Ui.RED : Ui.INK);
  }

  private void askScreeningRole() {
    RoleManager rm = getSystemService(RoleManager.class);
    if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) { toast("This phone does not offer call checking to apps."); return; }
    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_ROLE);
  }

  @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
    super.onRequestPermissionsResult(code, perms, res);
    if ("home".equals(screen)) showHome();
  }

  /* ---------------- Paying ---------------- */

  private void showManual() {
    screen = "manual";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Pay a UPI ID", Ui.INK);
    final EditText vpa = ui.field(c, "UPI ID or payment link", "name@bank", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
    final TextView err = ui.body(c, "", Ui.RED);
    ui.button(c, "Next", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) {
      String t = vpa.getText().toString().trim();
      Upi.Payee p = t.toLowerCase(Locale.ROOT).startsWith("upi:") ? Upi.parse(t) : null;
      if (p == null && Upi.isVpa(t)) {
        p = new Upi.Payee(); p.vpa = t.toLowerCase(Locale.ROOT); p.name = p.vpa;
        for (Risk.Past x : store.history()) if (x.vpa.equals(p.vpa)) p.name = x.name;
      }
      if (p == null) { err.setText("That does not look like a UPI ID. It should look like name@bank."); return; }
      startPayment(p, false);
    } });
    ui.button(c, "Back", Ui.PAPER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
  }

  private void startPayment(Upi.Payee p, boolean outside) {
    payee = p; fromOutside = outside; amount = p.amount; codeTries = 0;
    boolean known = Risk.isKnown(p.vpa, store.history());
    // "Scan this to receive money" is the trap, so a link from outside to a new payee gets one question first.
    if (outside && !known) showIntentQuestion(); else showAmount();
  }

  private void showIntentQuestion() {
    screen = "intent";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Are you paying, or receiving money?", Ui.INK);
    ui.body(c, "This QR code is from " + payee.name + " (" + payee.vpa + "), someone you have not paid before.", Ui.MUTED);
    ui.button(c, "I am paying", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { showAmount(); } });
    ui.button(c, "I am receiving money", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) {
      Risk.Payment pay = new Risk.Payment(); pay.vpa = payee.vpa; pay.name = payee.name; pay.amount = amount; pay.intent = "receive";
      result = Risk.assess(pay, situation(null), store.history(), System.currentTimeMillis());
      showBlock();
    } });
  }

  private void showAmount() {
    screen = "amount";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "How much?", Ui.INK);
    ui.body(c, "To " + payee.name + "\n" + payee.vpa, Ui.MUTED);
    final EditText amt = ui.field(c, "Amount in rupees", "0", amount > 0 ? String.valueOf(Math.round(amount)) : "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    final TextView err = ui.body(c, "", Ui.RED);
    ui.button(c, "Continue", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) {
      double a;
      try { a = Double.parseDouble(amt.getText().toString().replaceAll("[^\\d.]", "")); } catch (NumberFormatException e) { a = 0; }
      if (a <= 0 || a > 100000) { err.setText("Enter an amount between 1 and 1,00,000."); return; }
      amount = a;
      runCheck();
    } });
    ui.button(c, "Back", Ui.PAPER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
  }

  private void runCheck() {
    Risk.Payment pay = new Risk.Payment(); pay.vpa = payee.vpa; pay.name = payee.name; pay.amount = amount;
    Risk.Situation s = situation(null);
    long now = System.currentTimeMillis();
    result = Risk.assess(pay, s, store.history(), now);
    if ("clear".equals(result.level)) handOff();
    else if ("check".equals(result.level)) showCheck();
    else if ("hold".equals(result.level)) startHold(s, now);
    else showBlock();
  }

  private void reasonsList(LinearLayout parent, int color) {
    for (Risk.Reason r : result.reasons) ui.body(parent, "• " + r.text, color);
  }

  private void showCheck() {
    screen = "check";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Take a look first", Ui.INK);
    ui.body(c, Upi.inr(amount) + " to " + payee.name, Ui.INK);
    LinearLayout card = ui.card(c, Ui.WHITE);
    reasonsList(card, Ui.INK);
    ui.button(c, "Hear this", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { say(Voice.check(store.lang(), store.name(), amount)); } });
    ui.button(c, "Cancel the payment", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { showCancelled(); } });
    final Button anyway = ui.button(c, "Pay anyway (wait 5 seconds)", Ui.PAPER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { handOff(); } });
    anyway.setEnabled(false);
    handler.postDelayed(new Runnable() { @Override public void run() { if ("check".equals(screen)) { anyway.setEnabled(true); anyway.setText("Pay anyway"); } } }, 5000);
    say(Voice.check(store.lang(), store.name(), amount));
  }

  private void showBlock() {
    screen = "block";
    LinearLayout c = page(Ui.RED);
    ui.h1(c, "Stop. This would take money from you.", Ui.WHITE);
    reasonsList(c, Ui.WHITE);
    ui.body(c, "Nobody needs your PIN to send you money. Whoever asked you to scan this is trying to take money.", Ui.WHITE);
    ui.button(c, "Hear this", Ui.RED, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { say(Voice.block(store.lang(), store.name())); } });
    ui.button(c, "Close", Ui.WHITE, Ui.RED, new View.OnClickListener() { @Override public void onClick(View v) { showCancelled(); } });
    say(Voice.block(store.lang(), store.name()));
  }

  /* ---------------- The hold ---------------- */

  private void startHold(Risk.Situation s, long now) {
    try {
      JSONObject h = new JSONObject();
      h.put("id", Release.newRequestId()).put("vpa", payee.vpa).put("name", payee.name).put("amount", amount)
          .put("minutes", result.holdMinutes).put("clock", 0L).put("createdAt", now).put("resets", 0)
          .put("callKind", s.callKind).put("callMins", Risk.callMinutes(s, now))
          .put("newPayee", !Risk.isKnown(payee.vpa, store.history()));
      JSONArray reasons = new JSONArray();
      for (Risk.Reason r : result.reasons) reasons.put(r.text);
      h.put("reasons", reasons);
      store.saveHold(h);
    } catch (Exception e) { toast("Could not hold the payment: " + e.getMessage()); return; }
    showHold();
    JSONObject h = store.hold();
    String kind = Risk.suspiciousCallLive(s) ? s.callKind : "ended";
    say(Voice.hold(store.lang(), store.name(), amount, store.helperName(), h.optInt("minutes"), kind));
  }

  private void showHold() {
    final JSONObject h = store.hold();
    if (h == null) { showHome(); return; }
    screen = "hold";
    codeTries = 0;
    LinearLayout c = page(Ui.AMBER);
    ui.text(c, "Payment on hold", 18, Ui.INK, true);
    ui.h1(c, Voice.headline(store.lang()), Ui.INK);
    ui.body(c, Upi.inr(h.optDouble("amount")) + " to " + h.optString("name") + "\n" + h.optString("vpa"), Ui.INK);
    holdStatus = ui.text(c, "", 19, Ui.INK, true);
    holdClock = ui.bigClock(c, Ui.INK);
    holdNote = ui.body(c, "", Ui.INK);

    LinearLayout why = ui.card(c, LIGHT_AMBER);
    ui.text(why, "Why Thehro stopped it", 17, Ui.INK, true);
    JSONArray reasons = h.optJSONArray("reasons");
    if (reasons != null) for (int i = 0; i < reasons.length(); i++) ui.body(why, "• " + reasons.optString(i), Ui.INK);

    holdPay = ui.button(c, "Pay now", Ui.GREEN, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { releaseHold(); } });
    holdPay.setVisibility(View.GONE);
    ui.button(c, "Cancel this payment", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { store.saveHold(null); showCancelled(); } });
    ui.button(c, "Hear why", Ui.AMBER, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) {
      Risk.Situation s = situation(null);
      String kind = Risk.suspiciousCallLive(s) ? s.callKind : "ended";
      say(Voice.hold(store.lang(), store.name(), h.optDouble("amount"), store.helperName(), h.optInt("minutes"), kind));
    } });
    if (store.paired()) {
      final String helper = store.helperName();
      ui.button(c, "Ask " + helper + " to check", Ui.AMBER, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { askHelper(h); } });
      final EditText code = ui.field(c, helper + "'s 6-digit code", "000000", "", InputType.TYPE_CLASS_NUMBER);
      final TextView codeErr = ui.body(c, "", Ui.RED);
      ui.button(c, "Release with the code", Ui.AMBER, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) {
        if (codeTries >= 5) { codeErr.setText("Too many wrong codes. Wait for the timer, or ask " + helper + " again."); return; }
        boolean ok = Release.check(store.helperSecret(), h.optString("id"), h.optString("vpa"), h.optDouble("amount"), code.getText().toString());
        if (ok) releaseHold();
        else { codeTries++; codeErr.setText("That code does not match this payment."); }
      } });
    } else {
      ui.button(c, "Choose a trusted person", Ui.AMBER, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { showPair(); } });
    }
    ui.button(c, "Home", Ui.AMBER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
    updateHold();
  }

  private static final int LIGHT_AMBER = android.graphics.Color.parseColor("#FFD666");

  private void updateHold() {
    JSONObject h = store.hold();
    if (h == null || holdStatus == null) return;
    long now = System.currentTimeMillis();
    Risk.Situation s = situation(null);
    long clock = h.optLong("clock", 0);
    int minutes = h.optInt("minutes", 30);
    int resets = h.optInt("resets", 0);
    long next;
    if (Risk.suspiciousCallLive(s)) {
      next = 0;
      if (clock != 0) resets++; // the caller rang back during the countdown
    } else if (clock == 0) {
      // start from the moment the call ended, if the phone told us, but never before the hold began
      next = Math.max(h.optLong("createdAt", now), Math.min(now, store.p.getLong("callEnd", 0)));
    } else {
      next = clock;
      // A call that started and ended while Thehro was closed still counts as a call back.
      long lastStart = store.p.getLong("callStart", 0), lastEnd = store.p.getLong("callEnd", 0);
      boolean stranger = !Signals.screeningOn(this) || store.p.getLong("screenedAt", 0) >= lastStart - 5000;
      if (lastStart > clock && lastEnd >= lastStart && stranger) { resets++; next = Math.min(now, lastEnd); }
    }
    if (next != clock || resets != h.optInt("resets", 0)) {
      try { h.put("clock", next).put("resets", resets); store.saveHold(h); } catch (Exception ignored) { }
    }
    long left = Risk.remaining(next, minutes, s, now, store.speed());
    if (left < 0) {
      int mins = Risk.callMinutes(s, now);
      holdStatus.setText("The " + minutes + "-minute wait starts when you hang up.");
      holdClock.setText("internet".equals(s.callKind) ? "On a WhatsApp call" : "On a call");
      holdClock.setTextSize(30);
      holdNote.setText((mins > 0 ? "This call has gone on for " + mins + " minutes. " : "") + "Nobody from the police, a bank or the RBI asks for money on a call.");
      holdPay.setVisibility(View.GONE);
    } else if (left > 0) {
      long sec = (left + 999) / 1000;
      holdStatus.setText("The call has ended. You can pay in");
      holdClock.setTextSize(64);
      holdClock.setText(String.format(Locale.US, "%d:%02d", sec / 60, sec % 60));
      holdNote.setText(resets > 0 ? "The caller rang back, so the wait started again." : "If they call again, the wait starts again.");
      holdPay.setVisibility(View.GONE);
    } else {
      holdStatus.setText("The wait is over.");
      holdClock.setTextSize(30);
      holdClock.setText("You can pay if you still want to.");
      holdNote.setText("If anyone told you to hurry, cancel instead.");
      holdPay.setVisibility(View.VISIBLE);
    }
  }

  private void releaseHold() {
    JSONObject h = store.hold();
    if (h == null) return;
    payee = new Upi.Payee(); payee.vpa = h.optString("vpa"); payee.name = h.optString("name");
    amount = h.optDouble("amount");
    store.saveHold(null);
    handOff();
  }

  private void askHelper(JSONObject h) {
    String by = store.name();
    String url = null;
    try {
      JSONObject req = new JSONObject();
      req.put("id", h.optString("id")).put("vpa", h.optString("vpa")).put("name", h.optString("name")).put("amount", h.optDouble("amount"))
          .put("callKind", h.optString("callKind")).put("callMins", Math.max(h.optInt("callMins"), Risk.callMinutes(situation(null), System.currentTimeMillis())))
          .put("newPayee", h.optBoolean("newPayee")).put("by", by);
      if (!store.baseUrl().isEmpty()) url = store.baseUrl() + "#help=" + Release.encodePayload(req.toString());
    } catch (Exception ignored) { }
    int mins = h.optInt("callMins");
    String text = by + "'s Thehro stopped a payment of " + Upi.rs(h.optDouble("amount")) + " to " + h.optString("vpa")
        + (mins > 0 ? " during a " + mins + "-minute call" : "") + ". Please call " + by + " before you do anything."
        + (url != null ? "\n" + url : "");
    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
    startActivity(Intent.createChooser(send, "Ask " + store.helperName()));
  }

  /* ---------------- Hand-off to the UPI app ---------------- */

  private void handOff() {
    Uri link = Upi.build(payee.vpa, payee.name, amount, "Paid with Thehro check");
    Intent pay = new Intent(Intent.ACTION_VIEW, link);
    List<ResolveInfo> apps = getPackageManager().queryIntentActivities(pay, 0);
    List<ComponentName> mine = new ArrayList<>();
    List<ResolveInfo> others = new ArrayList<>();
    for (ResolveInfo r : apps) {
      if (r.activityInfo.packageName.equals(getPackageName())) mine.add(new ComponentName(r.activityInfo.packageName, r.activityInfo.name));
      else others.add(r);
    }
    if (others.isEmpty()) { showNoUpiApp(link); return; }
    Intent go;
    if (others.size() == 1) {
      go = new Intent(pay).setClassName(others.get(0).activityInfo.packageName, others.get(0).activityInfo.name);
    } else {
      go = Intent.createChooser(pay, "Pay with");
      go.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, mine.toArray(new Parcelable[0]));
    }
    try { startActivityForResult(go, REQ_PAY); }
    catch (ActivityNotFoundException e) { showNoUpiApp(link); }
  }

  private void showNoUpiApp(Uri link) {
    screen = "nopay";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "No UPI app found", Ui.INK);
    ui.body(c, "Thehro passes the payment to your own UPI app, such as Google Pay, PhonePe, Paytm or BHIM. Install one, then try again.", Ui.INK);
    ui.body(c, link.toString(), Ui.MUTED);
    ui.button(c, "Home", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
  }

  @Override protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    if (req == REQ_ROLE) { showHome(); return; }
    if (req != REQ_PAY) return;
    String response = data == null ? null : data.getStringExtra("response");
    if (response != null && response.toLowerCase(Locale.ROOT).contains("status=success")) {
      store.addPayment(payee.vpa, payee.name, amount);
      showPaid(true);
    } else {
      showPaid(false);
    }
  }

  private void showPaid(boolean confirmed) {
    screen = "paid";
    LinearLayout c = page(Ui.PAPER);
    if (confirmed) {
      ui.h1(c, "Paid", Ui.GREEN);
      ui.body(c, "Your UPI app says " + Upi.inr(amount) + " went to " + payee.name + ".", Ui.INK);
      ui.button(c, "Home", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
      return;
    }
    ui.h1(c, "Did the payment go through?", Ui.INK);
    ui.body(c, Upi.inr(amount) + " to " + payee.name + ". Thehro remembers people you have paid, so they are not checked again.", Ui.MUTED);
    ui.button(c, "Yes, it went through", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { store.addPayment(payee.vpa, payee.name, amount); showHome(); } });
    ui.button(c, "No", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
  }

  private void showCancelled() {
    screen = "cancelled";
    voice.stop();
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Payment cancelled", Ui.INK);
    ui.body(c, "No money left your account.", Ui.INK);
    ui.body(c, "If someone was pressuring you, call the cyber crime helpline on 1930 or report it at cybercrime.gov.in. If money has already gone, call within the first hour.", Ui.INK);
    ui.button(c, "Call 1930", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) { startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))); } });
    ui.button(c, "Home", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
  }

  /* ---------------- Message check ---------------- */

  private Classifier model() {
    if (model != null) return model;
    try (InputStream in = getAssets().open("messages.json")) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192]; int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      JSONObject o = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
      model = new Classifier(list(o.getJSONArray("scam")), list(o.getJSONArray("normal")));
    } catch (Exception e) { throw new IllegalStateException(e); }
    return model;
  }

  private static List<String> list(JSONArray a) {
    List<String> l = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) l.add(a.optString(i));
    return l;
  }

  private void showMessage(String text, boolean autoCheck) {
    screen = "message";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Check a message", Ui.INK);
    ui.body(c, "Paste a message, or share it to Thehro from WhatsApp or SMS. It is checked on this phone and never sent anywhere.", Ui.MUTED);
    final EditText box = ui.field(c, "Message", "Paste it here", text, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    box.setMinLines(4);
    final TextView out = ui.text(c, "", 19, Ui.INK, true);
    final TextView detail = ui.body(c, "", Ui.INK);
    View.OnClickListener check = new View.OnClickListener() { @Override public void onClick(View v) {
      String t = box.getText().toString();
      if (t.trim().isEmpty()) { out.setText("Paste a message first."); return; }
      Classifier.Prediction p = model().predict(t);
      int pct = (int) Math.round(p.probability * 100);
      store.p.edit().putFloat("msgScore", (float) p.probability).putLong("msgAt", System.currentTimeMillis()).apply();
      if (p.probability >= 0.8) { out.setText("This reads like a scam script (" + pct + "%)."); out.setTextColor(Ui.RED); }
      else if (p.probability >= 0.65) { out.setText("Some words here are common in scams (" + pct + "%)."); out.setTextColor(Ui.RED); }
      else { out.setText("Nothing here looks like a known scam script (" + pct + "%)."); out.setTextColor(Ui.GREEN); }
      detail.setText((p.top.isEmpty() ? "" : "Words that stood out: " + String.join(", ", p.top) + ".\n")
          + "For the next 24 hours, a payment from this phone takes this into account.");
    } };
    ui.button(c, "Check", Ui.INK, Ui.WHITE, check);
    ui.button(c, "Home", Ui.PAPER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
    if (autoCheck && !text.trim().isEmpty()) check.onClick(null);
  }

  /* ---------------- Trusted person ---------------- */

  private void showPair() {
    screen = "pair";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Your trusted person", Ui.INK);
    ui.body(c, "If Thehro holds a payment, this person gets a short summary and can release it with a 6-digit code. The code only works for that one payment.", Ui.MUTED);
    final EditText name = ui.field(c, "Their name", "Priya", store.helperName(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
    final EditText base = ui.field(c, "Thehro web page address", "https://...", store.baseUrl(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
    ui.text(c, "Your trusted person opens the pairing link once, on their own phone. It works in any browser.", 15, Ui.MUTED, false);
    final TextView err = ui.body(c, "", Ui.RED);
    ui.button(c, "Send the pairing link", Ui.INK, Ui.WHITE, new View.OnClickListener() { @Override public void onClick(View v) {
      String n = name.getText().toString().trim();
      String b = base.getText().toString().trim();
      if (n.isEmpty()) { err.setText("Add their name."); return; }
      if (!b.startsWith("https://")) { err.setText("Add the address where the Thehro web page is hosted, starting with https://"); return; }
      String secret = Release.newSecret();
      store.p.edit().putString("helperName", n).putString("helperSecret", secret).putString("baseUrl", b).apply();
      String link;
      try { link = b + "#pair=" + Release.encodePayload(new JSONObject().put("s", secret).put("n", store.name()).toString()); }
      catch (Exception e) { err.setText(e.getMessage()); return; }
      Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
          .putExtra(Intent.EXTRA_TEXT, store.name() + " added you as the trusted person in Thehro. Open this link once on your phone to pair:\n" + link);
      startActivity(Intent.createChooser(send, "Send to " + n));
      toast("Paired with " + n + " once they open the link.");
      showHome();
    } });
    ui.button(c, "Back", Ui.PAPER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
  }

  /* ---------------- Settings ---------------- */

  private void showSettings() {
    screen = "settings";
    LinearLayout c = page(Ui.PAPER);
    ui.h1(c, "Settings", Ui.INK);
    final EditText name = ui.field(c, "Your name, as Thehro says it", "Amma", store.name(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
    ui.button(c, "Save name", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { store.p.edit().putString("name", name.getText().toString().trim().isEmpty() ? "Amma" : name.getText().toString().trim()).apply(); toast("Saved"); } });

    ui.text(c, "Language for the voice", 16, Ui.MUTED, true);
    for (int i = 0; i < Voice.CODES.length; i++) {
      final String code = Voice.CODES[i];
      boolean on = code.equals(store.lang());
      ui.button(c, (on ? "✓ " : "") + Voice.LABELS[i], on ? Ui.INK : Ui.WHITE, on ? Ui.WHITE : Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { store.p.edit().putString("lang", code).apply(); showSettings(); } });
    }

    ui.text(c, "For demos", 16, Ui.MUTED, true);
    final boolean fast = store.speed() > 1;
    ui.button(c, fast ? "✓ Demo speed: 30 minutes pass in 30 seconds" : "Demo speed: off", fast ? Ui.INK : Ui.WHITE, fast ? Ui.WHITE : Ui.INK,
        new View.OnClickListener() { @Override public void onClick(View v) { store.p.edit().putInt("speed", fast ? 1 : 60).apply(); showSettings(); } });
    ui.button(c, "Fill sample payment history", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { store.fillSampleHistory(); toast("Added 4 everyday payments, including Ravi Kirana Store."); } });
    ui.button(c, "Clear the held payment", Ui.WHITE, Ui.INK, new View.OnClickListener() { @Override public void onClick(View v) { store.saveHold(null); toast("Cleared"); } });
    ui.button(c, "Home", Ui.PAPER, Ui.MUTED, new View.OnClickListener() { @Override public void onClick(View v) { showHome(); } });
  }
}

package app.thehro;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * Thehro's risk check, ported line for line from the web prototype (js/risk.js).
 * Every point comes from something the phone can see right now, and every point is shown to the user.
 */
public final class Risk {
  public static final int CHECK = 30, HOLD = 60;
  public static final int HOLD_NORMAL = 30, HOLD_LARGE = 60;
  public static final double LARGE_AMOUNT = 50000;
  private static final long MIN = 60_000L;

  public static final class Reason {
    public final String id, text; public final int points;
    Reason(String id, int points, String text) { this.id = id; this.points = points; this.text = text; }
  }

  public static final class Result {
    public String level; public int score; public int holdMinutes;
    public List<Reason> reasons = new ArrayList<>();
  }

  /** What the phone sees right now. callKind: none, unknown, internet, contact. */
  public static final class Situation {
    public String callKind = "none";
    public long callStartedAt;
    public boolean screenRecorded;
    public String remoteApp; // label, or null
    public double messageScore;
  }

  public static final class Payment {
    public String vpa, name, intent = "pay"; public double amount;
  }

  public static final class Past { public String vpa, name; public double amount; }

  public static double usualAmount(List<Past> history) {
    List<Double> a = new ArrayList<>();
    for (Past p : history) if (p.amount > 0) a.add(p.amount);
    if (a.isEmpty()) return 0;
    Collections.sort(a);
    int mid = a.size() / 2;
    return a.size() % 2 == 1 ? a.get(mid) : (a.get(mid - 1) + a.get(mid)) / 2;
  }

  public static boolean isKnown(String vpa, List<Past> history) {
    for (Past p : history) if (p.vpa.equals(vpa)) return true;
    return false;
  }

  public static boolean suspiciousCallLive(Situation s) {
    return "unknown".equals(s.callKind) || "internet".equals(s.callKind);
  }

  public static int callMinutes(Situation s, long now) {
    if (s.callStartedAt <= 0 || "none".equals(s.callKind)) return 0;
    return (int) Math.max(0, (now - s.callStartedAt) / MIN);
  }

  public static Result assess(Payment p, Situation s, List<Past> history, long now) {
    Result r = new Result();
    if ("receive".equals(p.intent)) {
      r.level = "block"; r.score = 100;
      r.reasons.add(new Reason("qr-receive", 100, "You scanned a QR code to receive money. Scanning a QR code can only send money from your account."));
      return r;
    }
    List<Reason> rs = new ArrayList<>();
    boolean known = isKnown(p.vpa, history);
    double usual = usualAmount(history);
    int mins = callMinutes(s, now);
    boolean live = suspiciousCallLive(s);

    if ("unknown".equals(s.callKind)) rs.add(new Reason("call-unknown", 30, "You are on a call with a number that is not in your contacts."));
    if ("internet".equals(s.callKind)) rs.add(new Reason("call-internet", 25, "You are on a WhatsApp or other internet call."));
    if (live && mins >= 10) rs.add(new Reason("call-long", 15, "The call has gone on for " + mins + " minutes."));
    if (live && mins >= 30) rs.add(new Reason("call-very-long", 10, "Scam callers often keep people on the line for hours."));

    if (s.screenRecorded) rs.add(new Reason("screen", 30, "Your screen is being shared or recorded."));
    if (s.remoteApp != null) rs.add(new Reason("remote", 20, s.remoteApp + " is on this phone. It lets another person see and control your screen."));

    if (!known) rs.add(new Reason("new-payee", 15, "You have never paid this UPI ID before."));
    if (usual > 0 && p.amount >= usual * 3 && p.amount >= 2000) {
      rs.add(new Reason("big-amount", 15, "This is much more than you usually send (around " + Upi.rs(usual) + ")."));
    }
    if (p.amount >= 10000) rs.add(new Reason("over-10k", 10, "It is above Rs 10,000, where most money is lost."));

    Calendar c = Calendar.getInstance(); c.setTimeInMillis(now);
    int hour = c.get(Calendar.HOUR_OF_DAY);
    if (hour >= 23 || hour < 6) rs.add(new Reason("late", 5, "It is late at night."));

    if (s.messageScore >= 0.8) rs.add(new Reason("scam-words", 25, "A message you got recently reads like a scam script."));
    else if (s.messageScore >= 0.65) rs.add(new Reason("odd-words", 10, "A message you got recently has some words scammers use."));

    if (known && !live) rs.add(new Reason("known", -20, "You have paid this person before."));

    int score = 0;
    for (Reason x : rs) score += x.points;
    r.score = Math.max(0, score);
    r.level = r.score >= HOLD ? "hold" : r.score >= CHECK ? "check" : "clear";
    r.holdMinutes = "hold".equals(r.level) ? (p.amount >= LARGE_AMOUNT ? HOLD_LARGE : HOLD_NORMAL) : 0;
    for (Reason x : rs) if (x.points > 0) r.reasons.add(x);
    return r;
  }

  /** The hold clock stops while a suspicious call is live, and starts from zero after it ends. Returns the new clock start. */
  public static long tick(long clockStartedAt, Situation s, long now) {
    if (suspiciousCallLive(s)) return 0;
    if (clockStartedAt == 0) return now;
    return clockStartedAt;
  }

  /** Remaining hold time in ms, or -1 while the clock waits for the call to end. */
  public static long remaining(long clockStartedAt, int minutes, Situation s, long now, int speed) {
    if (suspiciousCallLive(s) || clockStartedAt == 0) return -1;
    long elapsed = (now - clockStartedAt) * speed;
    return Math.max(0, minutes * MIN - elapsed);
  }
}

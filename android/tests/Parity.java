import app.thehro.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Prints the Java results for the same inputs the web prototype uses, so parity.mjs can compare them. */
public class Parity {
  static Risk.Situation sit(String kind, int minsAgo, boolean screen, String remote, double msg, long now) {
    Risk.Situation s = new Risk.Situation();
    s.callKind = kind; s.callStartedAt = "none".equals(kind) ? 0 : now - minsAgo * 60_000L;
    s.screenRecorded = screen; s.remoteApp = remote; s.messageScore = msg; return s;
  }
  public static void main(String[] a) throws Exception {
    JSONObject out = new JSONObject();
    // release codes
    JSONArray codes = new JSONArray();
    String secret = "q8J2m0hJ8f1yQ3c9Z0b2Lw7rT5sXkPqA4uVnE1dG";
    codes.put(Release.code(secret, "abc123", "rbi.verify2291@okicici", 48000));
    codes.put(Release.code(secret, "Zz_-09", "armyrahul.olx@ybl", 5000.5));
    codes.put(Release.code("AAAAAAAAAAAAAAAAAAAAAAAAAAA", "x", "a@b", 1));
    out.put("codes", codes);
    // classifier on every training message plus two new ones
    JSONObject m = new JSONObject(new String(Files.readAllBytes(Paths.get(a[0])), "UTF-8"));
    List<String> scam = new ArrayList<>(), normal = new ArrayList<>();
    for (int i = 0; i < m.getJSONArray("scam").length(); i++) scam.add(m.getJSONArray("scam").getString(i));
    for (int i = 0; i < m.getJSONArray("normal").length(); i++) normal.add(m.getJSONArray("normal").getString(i));
    Classifier c = new Classifier(scam, normal);
    JSONArray probs = new JSONArray();
    List<String> probes = new ArrayList<>(scam); probes.addAll(normal);
    probes.add("This is CBI officer. Your Aadhaar is linked to money laundering. Stay on video call and transfer Rs 2,00,000 for verification.");
    probes.add("Beta dinner ready hai, aa jao. Rs 200 ka doodh bhi lana.");
    for (String p : probes) probs.put(Math.round(c.predict(p).probability * 1e6) / 1e6);
    out.put("probs", probs);
    // risk scenarios at a fixed daytime moment
    Calendar cal = Calendar.getInstance(); cal.set(2026, 11, 15, 14, 0, 0);
    long now = cal.getTimeInMillis();
    List<Risk.Past> hist = new ArrayList<>();
    String[][] h = {{"ravikirana@okaxis","600"},{"murugan.milk@oksbi","1860"},{"tneb.bill@okhdfcbank","1240"},{"priya@okaxis","2000"}};
    for (String[] x : h) { Risk.Past p = new Risk.Past(); p.vpa = x[0]; p.name = x[0]; p.amount = Double.parseDouble(x[1]); hist.add(p); }
    Object[][] cases = {
      {"rbi.verify2291@okicici", 48000.0, "pay", sit("internet", 52, false, null, 0.97, now)},
      {"rbi.verify2291@okicici", 75000.0, "pay", sit("unknown", 40, true, "AnyDesk", 0.0, now)},
      {"selvam.plumber@oksbi", 800.0, "pay", sit("unknown", 3, false, null, 0.0, now)},
      {"ravikirana@okaxis", 450.0, "pay", sit("none", 0, false, null, 0.0, now)},
      {"armyrahul.olx@ybl", 5000.0, "receive", sit("unknown", 5, false, null, 0.0, now)},
      {"new.person@ybl", 12000.0, "pay", sit("contact", 15, false, null, 0.7, now)},
    };
    JSONArray risks = new JSONArray();
    for (Object[] k : cases) {
      Risk.Payment p = new Risk.Payment(); p.vpa = (String) k[0]; p.amount = (Double) k[1]; p.intent = (String) k[2];
      Risk.Result r = Risk.assess(p, (Risk.Situation) k[3], hist, now);
      risks.put(new JSONObject().put("level", r.level).put("score", r.score).put("holdMinutes", r.holdMinutes).put("n", r.reasons.size()));
    }
    out.put("risks", risks);
    out.put("now", now);
    System.out.println(out.toString());
  }
}

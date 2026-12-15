package app.thehro;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Everything Thehro keeps lives in one private SharedPreferences file on the phone. */
public final class Store {
  public final SharedPreferences p;
  public Store(Context c) { p = c.getSharedPreferences("thehro", Context.MODE_PRIVATE); }

  public String name() { return p.getString("name", "Amma"); }
  public String lang() { return p.getString("lang", "en"); }
  public String helperName() { return p.getString("helperName", ""); }
  public String helperSecret() { return p.getString("helperSecret", ""); }
  public boolean paired() { return !helperSecret().isEmpty(); }
  public String baseUrl() { return p.getString("baseUrl", ""); }
  public int speed() { return p.getInt("speed", 1); }

  public List<Risk.Past> history() {
    List<Risk.Past> out = new ArrayList<>();
    try {
      JSONArray a = new JSONArray(p.getString("history", "[]"));
      for (int i = 0; i < a.length(); i++) {
        JSONObject o = a.getJSONObject(i);
        Risk.Past x = new Risk.Past();
        x.vpa = o.getString("vpa"); x.name = o.optString("name", x.vpa); x.amount = o.optDouble("amount", 0);
        out.add(x);
      }
    } catch (Exception ignored) { }
    return out;
  }

  public void addPayment(String vpa, String name, double amount) {
    try {
      JSONArray a = new JSONArray(p.getString("history", "[]"));
      a.put(new JSONObject().put("vpa", vpa).put("name", name).put("amount", amount).put("at", System.currentTimeMillis()));
      p.edit().putString("history", a.toString()).apply();
    } catch (Exception ignored) { }
  }

  /** A few everyday payments, so a demo phone has a "usual" to compare with. */
  public void fillSampleHistory() {
    p.edit().putString("history", "[]").apply();
    addPayment("ravikirana@okaxis", "Ravi Kirana Store", 600);
    addPayment("murugan.milk@oksbi", "Murugan Milk", 1860);
    addPayment("tneb.bill@okhdfcbank", "TNEB electricity", 1240);
    addPayment("ravikirana@okaxis", "Ravi Kirana Store", 450);
  }

  public JSONObject hold() {
    try { String s = p.getString("hold", null); return s == null ? null : new JSONObject(s); } catch (Exception e) { return null; }
  }
  public void saveHold(JSONObject h) { p.edit().putString("hold", h == null ? null : h.toString()).apply(); }

  /** Score of the last message checked, kept for 24 hours. */
  public double messageScore() {
    long at = p.getLong("msgAt", 0);
    if (System.currentTimeMillis() - at > 24 * 3600_000L) return 0;
    return p.getFloat("msgScore", 0);
  }
}

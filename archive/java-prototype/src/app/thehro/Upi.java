package app.thehro;

import android.net.Uri;
import java.util.Locale;
import java.util.regex.Pattern;

/** UPI links and rupee formatting. Thehro never moves money; it only builds the link for the UPI app. */
public final class Upi {
  private static final Pattern VPA = Pattern.compile("^[a-z0-9._-]{2,256}@[a-z][a-z0-9.-]{1,63}$", Pattern.CASE_INSENSITIVE);

  public static final class Payee {
    public String vpa, name, note;
    public double amount; // 0 when the link has none
  }

  public static boolean isVpa(String s) { return s != null && VPA.matcher(s.trim()).matches(); }

  public static Payee parse(String link) {
    if (link == null) return null;
    Uri u = Uri.parse(link.trim());
    if (!"upi".equalsIgnoreCase(u.getScheme()) || !"pay".equalsIgnoreCase(u.getHost())) return null;
    String pa = u.getQueryParameter("pa");
    if (!isVpa(pa)) return null;
    Payee p = new Payee();
    p.vpa = pa.trim().toLowerCase(Locale.ROOT);
    String pn = u.getQueryParameter("pn");
    p.name = pn != null && !pn.trim().isEmpty() ? pn.trim() : p.vpa;
    p.note = u.getQueryParameter("tn");
    try { String am = u.getQueryParameter("am"); p.amount = am == null ? 0 : Double.parseDouble(am); } catch (NumberFormatException e) { p.amount = 0; }
    if (p.amount < 0) p.amount = 0;
    return p;
  }

  public static Uri build(String vpa, String name, double amount, String note) {
    Uri.Builder b = new Uri.Builder().scheme("upi").authority("pay")
        .appendQueryParameter("pa", vpa)
        .appendQueryParameter("pn", name == null ? vpa : name)
        .appendQueryParameter("am", String.format(Locale.US, "%.2f", amount))
        .appendQueryParameter("cu", "INR");
    if (note != null && !note.isEmpty()) b.appendQueryParameter("tn", note);
    return b.build();
  }

  /** Indian digit grouping: 250000 becomes "2,50,000". */
  public static String group(long n) {
    String s = Long.toString(Math.abs(n));
    if (s.length() > 3) {
      String last = s.substring(s.length() - 3);
      String rest = s.substring(0, s.length() - 3);
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < rest.length(); i++) {
        if (i > 0 && (rest.length() - i) % 2 == 0) sb.append(',');
        sb.append(rest.charAt(i));
      }
      s = sb + "," + last;
    }
    return (n < 0 ? "-" : "") + s;
  }

  public static String inr(double amount) { return "₹" + group(Math.round(amount)); }
  public static String rs(double amount) { return "Rs " + group(Math.round(amount)); }
}

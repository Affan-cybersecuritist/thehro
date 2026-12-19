package app.thehro;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The 6-digit release code. Same format as the web prototype (js/release.js), so the trusted
 * person can use the web page on any phone:
 *   HMAC-SHA256(secret, "id|upi-id|amount") truncated to 6 digits as in HOTP (RFC 4226).
 */
public final class Release {
  private static final SecureRandom RNG = new SecureRandom();

  public static String b64url(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
  public static byte[] fromB64url(String s) { return Base64.getUrlDecoder().decode(s); }

  public static String newSecret() { byte[] b = new byte[20]; RNG.nextBytes(b); return b64url(b); }
  public static String newRequestId() { byte[] b = new byte[6]; RNG.nextBytes(b); return b64url(b); }

  public static String code(String secret, String id, String vpa, double amount) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(fromB64url(secret), "HmacSHA256"));
      String msg = id + "|" + vpa + "|" + String.format(Locale.US, "%.2f", amount);
      byte[] h = mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
      int off = h[h.length - 1] & 0x0f;
      int bin = ((h[off] & 0x7f) << 24) | ((h[off + 1] & 0xff) << 16) | ((h[off + 2] & 0xff) << 8) | (h[off + 3] & 0xff);
      return String.format(Locale.US, "%06d", bin % 1_000_000);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public static boolean check(String secret, String id, String vpa, double amount, String typed) {
    String digits = typed == null ? "" : typed.replaceAll("\\D", "");
    return digits.length() == 6 && digits.equals(code(secret, id, vpa, amount));
  }

  public static String encodePayload(String json) { return b64url(json.getBytes(StandardCharsets.UTF_8)); }
}

package app.thehro;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.view.accessibility.AccessibilityManager;
import java.util.List;

/** Reads the phone situation that a bank server cannot see. Everything stays on the phone. */
public final class Signals {
  /** Remote-access apps scammers ask people to install. Edit as needed; each must also be in the manifest's queries. */
  static final String[][] REMOTE_APPS = {
      {"com.anydesk.anydeskandroid", "AnyDesk"},
      {"com.teamviewer.quicksupport.market", "TeamViewer QuickSupport"},
      {"com.teamviewer.teamviewer.market.mobile", "TeamViewer"},
      {"com.carriez.flutter_hbb", "RustDesk"},
      {"com.sand.airdroid", "AirDroid"},
      {"com.sand.airmirror", "AirMirror"},
      {"com.zoho.assist.agent", "Zoho Assist"},
      {"com.splashtop.sos", "Splashtop SOS"},
  };

  public static final class Extra {
    public boolean screeningOn;     // Thehro holds the call screening role
    public boolean callerUnverified; // a SIM call is live but Thehro cannot tell if it is a contact
    public int audioMode;
  }

  static boolean callOpen(Store s) { return s.p.getLong("callStart", 0) > s.p.getLong("callEnd", 0); }

  public static boolean screeningOn(Context c) {
    RoleManager rm = c.getSystemService(RoleManager.class);
    return rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
  }

  public static Risk.Situation read(Context c, Store s, boolean screenRecorded, Extra extra) {
    long now = System.currentTimeMillis();
    AudioManager am = c.getSystemService(AudioManager.class);
    int mode = am == null ? AudioManager.MODE_NORMAL : am.getMode();
    // 1 ringtone, 2 SIM call, 3 internet call (WhatsApp, Meet, Skype), 4 call screening, 5 call redirect, 6 internet call redirect
    boolean sim = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE || mode == 4 || mode == 5;
    boolean internet = mode == AudioManager.MODE_IN_COMMUNICATION || mode == 6;

    // Keep the call start and end in step with what the phone shows now.
    if (sim || internet) { if (!callOpen(s)) s.p.edit().putLong("callStart", now).apply(); }
    else if (callOpen(s)) s.p.edit().putLong("callEnd", now).apply();

    Risk.Situation sit = new Risk.Situation();
    boolean screening = screeningOn(c);
    long start = s.p.getLong("callStart", 0);
    if (internet) {
      sit.callKind = "internet";
    } else if (sim) {
      long screened = s.p.getLong("screenedAt", 0);
      if (!screening) { sit.callKind = "unknown"; if (extra != null) extra.callerUnverified = true; }
      else sit.callKind = screened > 0 && screened >= start - 5000 ? "unknown" : "contact";
    }
    sit.callStartedAt = "none".equals(sit.callKind) ? 0 : start;
    sit.screenRecorded = screenRecorded;
    sit.remoteApp = remoteApp(c);
    sit.messageScore = s.messageScore();
    if (extra != null) { extra.screeningOn = screening; extra.audioMode = mode; }
    return sit;
  }

  /** A remote-access app, or an accessibility service from outside the phone maker, that can watch and control the screen. */
  public static String remoteApp(Context c) {
    PackageManager pm = c.getPackageManager();
    for (String[] app : REMOTE_APPS) {
      try { pm.getPackageInfo(app[0], 0); return app[1]; } catch (PackageManager.NameNotFoundException ignored) { }
    }
    AccessibilityManager acc = c.getSystemService(AccessibilityManager.class);
    if (acc != null) {
      List<AccessibilityServiceInfo> list = acc.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
      for (AccessibilityServiceInfo info : list) {
        if (info.getResolveInfo() == null || info.getResolveInfo().serviceInfo == null) continue;
        ApplicationInfo ai = info.getResolveInfo().serviceInfo.applicationInfo;
        if ((ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) continue;
        if (ai.packageName.equals(c.getPackageName())) continue;
        boolean canControl = (info.getCapabilities() & (AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES
            | AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT)) != 0;
        if (canControl) return pm.getApplicationLabel(ai) + " (with screen control turned on)";
      }
    }
    return null;
  }
}

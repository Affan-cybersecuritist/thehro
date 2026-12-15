package app.thehro;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.json.JSONObject;

/**
 * The app screen. It shows the same web app as the website, from files inside the APK, and feeds
 * it what only the phone can see: call state, screen sharing and remote-control apps. Paying opens
 * the user's own UPI app with a upi://pay link. Nothing leaves the phone.
 */
public class WebActivity extends Activity {
  /** Files under assets/web are served at this made-up https address, so ES modules load normally. */
  static final String HOST = "appassets.androidplatform.net";
  static final String HOME = "https://" + HOST + "/web/index.html";
  private static final int REQ_ROLE = 1, REQ_PERMS = 2, REQ_PAY = 3;

  private WebView web;
  private Store store;
  private Voice voice;
  private volatile boolean screenRecorded;
  private Consumer<Integer> recordingCallback;
  private PermissionRequest pendingCamera;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    store = new Store(this);
    voice = new Voice(this);
    getWindow().setStatusBarColor(Color.parseColor("#1b2a4a"));
    web = new WebView(this);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    web.addJavascriptInterface(new Bridge(), "ThehroAndroid");
    web.setWebViewClient(new Client());
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onPermissionRequest(PermissionRequest r) {
        boolean camera = false;
        for (String res : r.getResources()) if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) camera = true;
        if (!camera || !HOST.equals(r.getOrigin().getHost())) { r.deny(); return; }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
          r.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
        } else {
          pendingCamera = r;
          requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PERMS);
        }
      }
    });
    setContentView(web);
    if (b != null) web.restoreState(b);
    else web.loadUrl(startUrl(getIntent()));
  }

  @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

  @Override protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    String url = startUrl(i);
    if (!HOME.equals(url)) web.loadUrl(url);
  }

  /** A upi://pay link from a QR scanner, or text shared from WhatsApp or SMS, opens the right screen. */
  private String startUrl(Intent i) {
    if (i == null) return HOME;
    if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null && "upi".equalsIgnoreCase(i.getData().getScheme())) {
      return HOME + "#upi=" + Uri.encode(i.getData().toString());
    }
    if (Intent.ACTION_SEND.equals(i.getAction())) {
      String t = i.getStringExtra(Intent.EXTRA_TEXT);
      if (t != null && !t.trim().isEmpty()) return HOME + "#msg=" + Uri.encode(t.length() > 2000 ? t.substring(0, 2000) : t);
    }
    return HOME;
  }

  @Override protected void onStart() {
    super.onStart();
    if (Build.VERSION.SDK_INT >= 35) {
      recordingCallback = new Consumer<Integer>() {
        @Override public void accept(Integer st) {
          screenRecorded = st == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE;
        }
      };
      try {
        int now = getWindowManager().addScreenRecordingCallback(getMainExecutor(), recordingCallback);
        screenRecorded = now == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE;
      } catch (Throwable e) { recordingCallback = null; }
    }
  }

  @Override protected void onStop() {
    super.onStop();
    if (Build.VERSION.SDK_INT >= 35 && recordingCallback != null) {
      try { getWindowManager().removeScreenRecordingCallback(recordingCallback); } catch (Throwable ignored) { }
    }
    voice.stop();
  }

  @Override protected void onDestroy() { voice.shutdown(); web.destroy(); super.onDestroy(); }

  @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
    if (req == REQ_PERMS && pendingCamera != null) {
      if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) pendingCamera.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
      else pendingCamera.deny();
      pendingCamera = null;
    }
    web.evaluateJavascript("window.dispatchEvent(new Event('thehro-native'))", null);
  }

  @Override protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    if (req == REQ_PAY) {
      String response = data == null ? null : data.getStringExtra("response");
      boolean ok = response != null && response.toLowerCase(Locale.ROOT).contains("status=success");
      web.evaluateJavascript("window.dispatchEvent(new CustomEvent('thehro-paid',{detail:" + ok + "}))", null);
    }
    web.evaluateJavascript("window.dispatchEvent(new Event('thehro-native'))", null);
  }

  private final class Client extends WebViewClient {
    @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
      Uri u = r.getUrl();
      if (!"https".equals(u.getScheme()) || !HOST.equals(u.getHost())) return null;
      String path = u.getPath() == null ? "" : u.getPath();
      if (!path.startsWith("/web/") || path.contains("..")) return notFound();
      try {
        InputStream in = getAssets().open(path.substring(1));
        WebResourceResponse out = new WebResourceResponse(mime(path), mime(path).startsWith("text/") || path.endsWith(".js") || path.endsWith(".mjs") ? "utf-8" : null, in);
        java.util.Map<String, String> h = new java.util.HashMap<>();
        h.put("Cache-Control", "no-cache");
        out.setResponseHeaders(h);
        return out;
      } catch (Exception e) { return notFound(); }
    }

    @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
      Uri u = r.getUrl();
      if (HOST.equals(u.getHost())) return false;
      if ("upi".equalsIgnoreCase(u.getScheme())) { pay(u); return true; }
      // Anything else (the 1930 helpline site, WhatsApp to send Priya a message) opens outside the app.
      try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException e) { toast("No app on this phone can open that link."); }
      return true;
    }
  }

  private static WebResourceResponse notFound() {
    return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, new java.io.ByteArrayInputStream(new byte[0]));
  }

  private static String mime(String p) {
    if (p.endsWith(".html")) return "text/html";
    if (p.endsWith(".js") || p.endsWith(".mjs")) return "text/javascript";
    if (p.endsWith(".css")) return "text/css";
    if (p.endsWith(".json") || p.endsWith(".webmanifest")) return "application/json";
    if (p.endsWith(".svg")) return "image/svg+xml";
    if (p.endsWith(".png")) return "image/png";
    if (p.endsWith(".woff2")) return "font/woff2";
    if (p.endsWith(".woff")) return "font/woff";
    if (p.endsWith(".ttf")) return "font/ttf";
    return "application/octet-stream";
  }

  /** Hands a cleared payment to the user's own UPI app, never back to Thehro itself. */
  private void pay(Uri link) {
    Intent pay = new Intent(Intent.ACTION_VIEW, link);
    List<ResolveInfo> apps = getPackageManager().queryIntentActivities(pay, 0);
    List<ComponentName> mine = new ArrayList<>();
    List<ResolveInfo> others = new ArrayList<>();
    for (ResolveInfo r : apps) {
      if (r.activityInfo.packageName.equals(getPackageName())) mine.add(new ComponentName(r.activityInfo.packageName, r.activityInfo.name));
      else others.add(r);
    }
    if (others.isEmpty()) { toast("No UPI app found. Install Google Pay, PhonePe, Paytm or BHIM, then try again."); return; }
    Intent go;
    if (others.size() == 1) go = new Intent(pay).setClassName(others.get(0).activityInfo.packageName, others.get(0).activityInfo.name);
    else {
      go = Intent.createChooser(pay, "Pay with");
      go.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, mine.toArray(new Parcelable[0]));
    }
    try { startActivityForResult(go, REQ_PAY); } catch (ActivityNotFoundException e) { toast("No UPI app found."); }
  }

  private void toast(final String s) {
    runOnUiThread(new Runnable() {
      @Override public void run() { Toast.makeText(WebActivity.this, s, Toast.LENGTH_LONG).show(); }
    });
  }

  /** What the web app can ask the phone. Only the app's own pages get this, never outside sites. */
  private final class Bridge {
    private boolean fromApp() {
      final String[] url = new String[1];
      try {
        final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        runOnUiThread(new Runnable() {
          @Override public void run() { url[0] = web.getUrl(); l.countDown(); }
        });
        l.await(500, java.util.concurrent.TimeUnit.MILLISECONDS);
      } catch (InterruptedException ignored) { }
      return url[0] != null && HOST.equals(Uri.parse(url[0]).getHost());
    }

    /** Call kind and start, screen sharing, remote-control apps, and what still needs setting up. */
    @JavascriptInterface public String situation() {
      if (!fromApp()) return "{}";
      try {
        Signals.Extra extra = new Signals.Extra();
        Risk.Situation sit = Signals.read(WebActivity.this, store, screenRecorded, extra);
        JSONObject o = new JSONObject();
        o.put("callKind", sit.callKind == null ? "none" : sit.callKind);
        o.put("callStartedAt", sit.callStartedAt);
        o.put("screenRecorded", sit.screenRecorded);
        o.put("remoteApp", sit.remoteApp == null ? JSONObject.NULL : sit.remoteApp);
        o.put("screeningOn", extra.screeningOn);
        o.put("phoneState", checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED);
        o.put("screenCheck", Build.VERSION.SDK_INT >= 35);
        return o.toString();
      } catch (Exception e) { return "{}"; }
    }

    /** Opens the phone's own screens for call checking and call status. */
    @JavascriptInterface public void setup() {
      if (!fromApp()) return;
      runOnUiThread(new Runnable() {
        @Override public void run() {
          RoleManager rm = getSystemService(RoleManager.class);
          if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
            startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_ROLE);
          } else if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, REQ_PERMS);
          }
        }
      });
    }

    /** Speaks with the phone's own voice, since the WebView has none. Returns "" or a plain reason. */
    @JavascriptInterface public String speak(String text, String lang) {
      if (!fromApp()) return "";
      String why = voice.speak(text == null ? "" : text, lang == null ? "en" : lang);
      return why == null ? "" : why;
    }

    @JavascriptInterface public void stopSpeaking() { voice.stop(); }
  }
}

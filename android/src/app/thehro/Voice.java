package app.thehro;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import java.util.Locale;

/**
 * What Thehro says out loud, using the phone's own text-to-speech. Same lines as the web prototype.
 * The Hindi and Tamil lines need checking by a native speaker.
 */
public final class Voice {
  public static String[] CODES = {"en", "hi", "ta"};
  public static String[] LABELS = {"English", "हिन्दी", "தமிழ்"};

  private static String call(String kind, String lang) {
    if ("unknown".equals(kind)) {
      if ("hi".equals(lang)) return "आप ऐसे नंबर से बात कर रहे हैं जो आपके कॉन्टैक्ट में नहीं है।";
      if ("ta".equals(lang)) return "உங்கள் தொடர்புகளில் இல்லாத ஒருவருடன் நீங்கள் பேசிக்கொண்டிருக்கிறீர்கள்.";
      return "You are on a call with someone who is not in your contacts.";
    }
    if ("internet".equals(kind)) {
      if ("hi".equals(lang)) return "आप व्हाट्सऐप या इंटरनेट कॉल पर हैं।";
      if ("ta".equals(lang)) return "நீங்கள் வாட்ஸ்அப் அல்லது இணைய அழைப்பில் இருக்கிறீர்கள்.";
      return "You are on a WhatsApp or internet call.";
    }
    if ("hi".equals(lang)) return "कॉल खत्म हो गई है।";
    if ("ta".equals(lang)) return "அழைப்பு முடிந்துவிட்டது.";
    return "The call has ended.";
  }

  public static String hold(String lang, String name, double amount, String helper, int minutes, String callKind) {
    String c = call(callKind, lang);
    long amt = Math.round(amount);
    String h = helper == null || helper.isEmpty() ? null : helper;
    if ("hi".equals(lang)) return name + " जी, " + amt + " रुपये का यह पेमेंट रोका गया है। " + c + " पुलिस, बैंक या RBI कभी फ़ोन पर पैसे नहीं माँगते। पहले फ़ोन रखिए। कॉल खत्म होने के " + minutes + " मिनट बाद, अगर आप चाहें, तो पैसे भेज सकते हैं।" + (h == null ? "" : " या " + h + " से पूछिए।");
    if ("ta".equals(lang)) return name + ", " + amt + " ரூபாய் பணம் அனுப்புவது நிறுத்தி வைக்கப்பட்டுள்ளது. " + c + " காவல்துறை, வங்கி அல்லது RBI ஒருபோதும் தொலைபேசியில் பணம் கேட்பதில்லை. முதலில் அழைப்பைத் துண்டியுங்கள். அழைப்பு முடிந்து " + minutes + " நிமிடங்கள் கழித்து, நீங்கள் விரும்பினால் பணம் அனுப்பலாம்." + (h == null ? "" : " அல்லது " + h + "-இடம் கேளுங்கள்.");
    return name + ", this payment of " + amt + " rupees is on hold. " + c + " Police, banks and the RBI never ask you to send money on a call. Put the phone down first. " + minutes + " minutes after the call ends, you can pay if you still want to." + (h == null ? "" : " Or ask " + h + ".");
  }

  public static String block(String lang, String name) {
    if ("hi".equals(lang)) return name + " जी, रुकिए। QR कोड स्कैन करने से सिर्फ़ पैसे जाते हैं, आते नहीं। पैसे लेने के लिए कभी PIN नहीं डालना होता।";
    if ("ta".equals(lang)) return name + ", நில்லுங்கள். QR குறியீட்டை ஸ்கேன் செய்தால் பணம் போகும், வராது. பணம் பெற PIN தேவையில்லை.";
    return name + ", stop. Scanning a QR code only sends money, it never brings money in. You never need your PIN to receive money.";
  }

  public static String check(String lang, String name, double amount) {
    long amt = Math.round(amount);
    if ("hi".equals(lang)) return name + " जी, " + amt + " रुपये भेजने से पहले एक बार देख लीजिए। नीचे लिखी बातें धोखे की निशानी हो सकती हैं।";
    if ("ta".equals(lang)) return name + ", " + amt + " ரூபாய் அனுப்பும் முன் ஒரு முறை பாருங்கள். கீழே உள்ளவை மோசடியின் அறிகுறிகளாக இருக்கலாம்.";
    return name + ", before you send " + amt + " rupees, take a look. The points below can be signs of a scam.";
  }

  public static String headline(String lang) {
    if ("hi".equals(lang)) return "पहले फ़ोन रखिए, फिर पेमेंट।";
    if ("ta".equals(lang)) return "முதலில் அழைப்பைத் துண்டியுங்கள்.";
    return "Put the phone down first.";
  }

  // ---- speaking ----
  private TextToSpeech tts;
  private boolean ready;

  public Voice(Context c) {
    tts = new TextToSpeech(c.getApplicationContext(), new TextToSpeech.OnInitListener() {
      @Override public void onInit(int status) { ready = status == TextToSpeech.SUCCESS; }
    });
  }

  /** Returns null when speaking started, or a plain reason when it could not. */
  public String speak(String text, String lang) {
    if (!ready) return "The phone's voice is not ready yet. Try again in a moment.";
    Locale loc = "hi".equals(lang) ? new Locale("hi", "IN") : "ta".equals(lang) ? new Locale("ta", "IN") : new Locale("en", "IN");
    int r = tts.setLanguage(loc);
    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
      return "This phone has no voice for that language. Add it in Settings, then Text-to-speech.";
    }
    tts.setSpeechRate(0.92f);
    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "thehro");
    return null;
  }

  public void stop() { if (tts != null) tts.stop(); }
  public void shutdown() { if (tts != null) tts.shutdown(); }
}

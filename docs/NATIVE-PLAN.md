# From web prototype to Android app (prototype round, Dec 16 to 20)

The web prototype simulates the phone signals. The Android build reads them for real. The risk rules, hold clock, release code and text model move over unchanged.

Update, 15 Dec: the first Android build exists in `../android` (Java port, tested for matching results against this web version). Its README says what is real and how to install it.

| Signal | Android API | Notes |
|---|---|---|
| Call from a number not in contacts, in or out | `CallScreeningService` (Android 10+), role `ROLE_CALL_SCREENING` | Called only for non-contacts. Gives the number and direction. No call log permission needed. |
| Call still going on, and when it ended | `TelephonyCallback.CallStateListener` (Android 12+) | `CALL_STATE_OFFHOOK` and `CALL_STATE_IDLE` start and stop the call timer. Needs `READ_PHONE_STATE`. |
| WhatsApp or other internet call | `AudioManager.getMode() == MODE_IN_COMMUNICATION`, plus `addOnModeChangedListener` (Android 12+) | Shows a voice or video call app holds the audio. It cannot see who is calling. |
| Screen being recorded or shared | `WindowManager.addScreenRecordingCallback` (Android 15+) | Tells the app its own window is being recorded. On older versions, skip this signal. |
| Remote-access app installed | `PackageManager` with a `<queries>` list of known package names (AnyDesk, TeamViewer QuickSupport, RustDesk and others) | Package visibility rules allow a declared list. |
| Accessibility service with control of the screen | `AccessibilityManager.getEnabledAccessibilityServiceList` | Flag services that are not from the phone maker or Google. |
| Scam text in SMS or chat notifications | `NotificationListenerService` plus the on-device text model | The user turns this on in settings. Text never leaves the phone. |
| QR scan | CameraX with ML Kit barcode scanning (bundled model) | Same "paying or receiving?" question for new payees. |
| Voice explanation | `TextToSpeech` with `en-IN`, `hi-IN`, `ta-IN` | Same scripts as `js/voice.js`. |
| Payment hand-off | `Intent(ACTION_VIEW, Uri.parse("upi://pay?..."))` | Opens the user's own UPI app. Thehro holds only the instruction, never money. |
| Trusted person code | HMAC-SHA256 with `javax.crypto.Mac`, secret in Android Keystore | Same format as the web build, so the helper can use the web page. |

## Plan for the five days

1. Day 1: Kotlin port of the rules and clock, with the same tests.
2. Day 2: call screening role, call state and audio mode signals. Demo the hold on a real phone call.
3. Day 3: QR scan, UPI hand-off, release code.
4. Day 4: screen recording and remote app checks, voice.
5. Day 5: record the demo video on an iQOO phone, fix what breaks.

## Risks

- Some phone makers' battery savers stop background listeners. The hold logic runs only when the user opens Thehro to pay, so it does not need to run in the background, but call timing does. Test on Funtouch OS early.
- Google Play limits call screening and notification access to apps whose main purpose needs them. A fraud-protection app fits that purpose, but review is not guaranteed.
- `MODE_IN_COMMUNICATION` is also set by meeting apps. A long Zoom call will raise the score. The reasons screen says why, so the user can see it.

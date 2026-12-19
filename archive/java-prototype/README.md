# Thehro for Android

> **Archived.** This is the first Java prototype, replaced by the Kotlin app in `app/`. It is kept for reference and is not built or maintained.

A small native app (Java, no libraries, 48 KB) that reads the real call and screen signals the web prototype could only simulate. It holds a risky UPI payment while a suspicious call is live, starts the wait only after the call ends, and starts it again if the caller rings back.

The built app is `thehro-android.apk` in the iqoo-cup folder. It has not been run on a real phone yet, so test it on yours before the demo.

## Install it on your phone

1. Send `thehro-android.apk` to your phone (Google Drive, WhatsApp to yourself, or a USB cable).
2. Open it from Files or Downloads. Android asks you to allow installs from that app. Allow it, go back and tap Install.
3. Play Protect may say the app is unknown, because it was not installed from the Play Store. Tap "More details", then "Install anyway". On vivo and iQOO phones, a security check may scan it first. Let it finish.
4. Open Thehro and finish the setup card on the home screen:
   - **Turn on call checking.** Android asks whether Thehro can be your caller ID and spam app. Say yes. Thehro never blocks or records calls. It only notes when a number that is not in your contacts calls you or is called by you.
   - **Allow call status.** Lets Thehro see when a call starts and ends.
   - **Choose a trusted person.** Needs the web prototype hosted on an https address (see the prototype README). The trusted person opens the pairing link once on their phone, and later uses the same web page to make the release code.
5. In Settings, set your name and voice language. For a demo, turn on demo speed (30 minutes pass in 30 seconds) and tap "Fill sample payment history".

To update the app later, install the new APK over the old one. It is signed with the demo key in `tools/demo-key.jks`, so keep that file.

## Demo on a real phone (about 3 minutes)

1. Ask a friend to call you from a number that is not saved in your contacts. Answer it.
2. While on the call, open Thehro. The home screen says "Call: a number not in your contacts".
3. Tap "Pay a UPI ID", enter `rbi.verify2291@okicici` and 48000. The screen turns amber: payment on hold, with the reasons, and the voice explains it.
4. Hang up. The countdown starts.
5. Have your friend call again. The clock goes back to "The wait starts when you hang up". After the call, it says "The caller rang back, so the wait started again."
6. Tap "Ask Priya to check". The trusted person opens the link, sees the payment, and reads you the 6-digit code. Enter it, and Thehro opens your UPI app with the payment filled in. You still enter your own PIN there.
7. Without a call, pay Ravi Kirana Store (`ravikirana@okaxis`) Rs 450. It goes straight to the UPI app.

A WhatsApp call works too: Thehro sees it as an internet call.

To show the QR trap, scan any UPI QR code with the phone camera or Google Lens, choose Thehro, and answer "I am receiving money". Thehro blocks it.

## What is real and what is not

| Part | On Android |
|---|---|
| Call from a number not in contacts, in or out | Real. `CallScreeningService`, after you make Thehro the call screening app. Without that, Thehro treats every SIM call as a possible stranger and says so. |
| Call live, and when it ended | Real. The phone's audio mode, plus the phone-state broadcast when Android delivers it. |
| WhatsApp or other internet call | Real. `AudioManager` reports an internet call. It cannot tell who is calling, and a long Zoom call also counts. |
| Call length | Real for SIM calls. For internet calls, it counts from when Thehro first saw the call. |
| Screen being shared or recorded | Real on Android 15 and newer, through the screen recording callback. It covers Thehro's own screen, which is the one a scammer would watch. Older phones show that it cannot tell. |
| Remote-control apps | Real. Checks for 8 known apps (AnyDesk, TeamViewer QuickSupport, RustDesk, AirDroid and others) and for accessibility services from outside the phone maker that can control the screen. |
| Scam message check | Real, on the phone. You paste a message, or share it to Thehro from WhatsApp or SMS. Thehro does not read your notifications. |
| QR codes | Thehro opens for any `upi://pay` link, so the phone's own camera, Google Lens or any scanner can hand the QR to Thehro. There is no scanner inside the app. |
| Hand-off to your UPI app | Real. Thehro opens Google Pay, PhonePe, Paytm or BHIM with the payment filled in. Thehro never touches money or your PIN. |
| Trusted person's release code | Real, and the same code as the web prototype, so the trusted person needs only a browser. |
| Voice in English, Hindi and Tamil | Real, through the phone's text-to-speech. Hindi and Tamil need checking by a native speaker. |

## Build it yourself

No Gradle or Android Studio needed. On Ubuntu:

```
sudo apt install aapt zipalign apksigner dalvik-exchange android-sdk-platform-23 openjdk-21-jdk
curl -o /tmp/android-all.jar https://repo1.maven.org/maven2/org/robolectric/android-all/16-robolectric-13921718/android-all-16-robolectric-13921718.jar
ANDROID_ALL=/tmp/android-all.jar bash tools/build.sh
```

The script compiles against Android 16 (API 36), so the Android 15 screen recording API is available, and runs on Android 10 and newer.

## Tests

`tests/Parity.java` and `tests/parity.mjs` run the Java code and the web prototype on the same inputs. On 15 Dec 2026, all of these matched: 3 release codes, 90 text model scores and 6 risk cases (digital arrest, remote app with screen share, plumber, known shop, QR to receive, contact call with an odd message).

```
javac -cp build/classes:/tmp/android-all.jar -d build/test tests/Parity.java
java -cp build/test:build/classes:/tmp/android-all.jar Parity assets/messages.json > build/java.json
node tests/parity.mjs build/java.json
```

## Not proven yet

- It has not been run on a real phone. The call screening role and phone-state broadcast can behave differently on vivo's Funtouch OS.
- Battery savers may stop the phone-state broadcast. Thehro then uses what it sees when it is opened, which is still safe: the wait starts no earlier than when Thehro sees the call has ended.
- The remote-app list and the risk weights are reasoned guesses, not fitted to fraud data.

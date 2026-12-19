# Round 2 Android status

## What is now real

- Kotlin + Jetpack Compose Android app under `app/`.
- `upi://pay` intent entry point and hand-off back to the installed UPI app.
- Deterministic Kotlin risk engine and hold state machine.
- Call-screening role declaration that never blocks calls, plus cellular `TelephonyCallback` observation.
- Local SQLite persistence for hold state and payment history; no cloud database.
- LiteRT-LM 0.18.0 dependency and GPU/CPU-capable model runner.
- Model is loaded from app storage, never bundled in the APK.
- Gemma confidence is passed into the deterministic risk engine as evidence, never as the final decision.
- Trusted-person share message, HMAC release code, local verification, and text-to-speech warning.
- ARM64-only judge APK to avoid shipping emulator native libraries.
- CameraX + ML Kit UPI QR scanner.
- Installable release variant, APK signature verified locally with APK Signature Scheme v2.
- Existing web prototype and its test suite remain intact.

## Verified on this workstation

```text
node --test tests/*.test.mjs    19 passing (plus tests/flow.smoke.mjs click-through)
./gradlew testDebugUnitTest     passing
./gradlew assembleDebug         passing
```

The APK is produced at `app/build/outputs/apk/debug/app-debug.apk`.

## Still required before claiming a finished competition demo

Tested by the builder on one Honor phone (Android 13): SMS, WhatsApp messages and calls, phone calls with call-back reset, QR camera and gallery, computer sign-in and sign-out. To repeat on another Android 12+ phone:

1. Enable Developer options and USB debugging.
2. Connect the phone and verify `adb devices` shows it as `device`.
3. Install the debug APK.
4. Accept the call-screening role in the app.
5. Copy a user-downloaded `.litertlm` model into the app's private files directory using the commands in `docs/model-setup.md`.

The app honestly shows a model-unavailable state until that file exists.

Still unverified or incomplete: OEM-specific call behavior, Gemma latency/accuracy, private competition upload key, final video, and a complete end-to-end run on physical hardware. The current release variant is signed with the local debug key for sideload testing; it is not a production signing identity.

## Claims we will make in the pitch

The rules engine makes the hold decision. Gemma adds evidence and an explanation only. Cellular call state is a real signal; internet-call detection is a best-effort audio-session signal and has a manual fallback. Thehro holds the payment instruction, not money, and never sees a UPI PIN.

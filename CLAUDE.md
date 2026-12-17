# Thehro

Thehro is a Kotlin Android safety layer that pauses a risky UPI payment while a suspicious call is active, starts cooling only after the call ends, resets on call-back, and lets a trusted person release the payment.

Rules engine decisions are deterministic and testable. Gemma is on-device evidence and explanation only; it never makes the final payment decision.

Build with JDK 21, Android SDK 36, and Gradle 8.13 or newer. Never bundle `.litertlm` model files in the APK. Keep model files local and ignored by Git.

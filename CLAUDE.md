# Thehro

## GitHub authorship rule

Only commit and push with the repository owner's configured GitHub identity (`Affan-cybersecuritist`). Do not add an assistant name or a `Co-authored-by` trailer. `.claude/settings.json` disables Claude's commit/PR bylines; the local Git hooks and GitHub Actions attribution check enforce the identity. After every push, confirm the pushed commit author and Actions check before calling the APK current.

Thehro is a Kotlin Android safety layer that pauses a risky UPI payment while a suspicious call is active, starts cooling only after the call ends, resets on call-back, and lets a trusted person release the payment.

Rules engine decisions are deterministic and testable. Gemma is on-device evidence and explanation only; it never makes the final payment decision.

Build with JDK 21, Android SDK 36, and Gradle 8.13 or newer. Never bundle `.litertlm` model files in the APK. Keep model files local and ignored by Git.

# Thehro

**A UPI pause that waits for the scam call to end.**

Thehro checks a UPI payment using its payee, amount, a message the user shares, and cellular-call context where Android provides it. A risky handoff is held inside Thehro while an active call continues; cooling starts after hang-up and restarts if another call comes in. Call state is context, not proof of a scam.

- **Try it in your browser:** https://affan-cybersecuritist.github.io/thehro/
- **Android app (APK):** [download the latest build](https://github.com/Affan-cybersecuritist/thehro/releases/latest/download/thehro.apk) (Android 10 or newer, beta). First launch offers a guided, simulated demo or real-use screens. It reads cellular call state where permission and device support allow; it does not capture call audio. SMS/WhatsApp text is checked only after the user shares it. Screen-sharing and remote-control-app detection are not connected. Real-device validation is still required.
- **2-minute walkthrough video:** linked from the iQOO Builders Cup entry

iQOO Builders Cup, India Edition 2026 · FinTech and Commerce · Mohamed Affan H, Chennai Institute of Technology

![Thehro on a laptop: payment held while the call is still on](docs/screenshots/lap1366-5-hold.png)

## The problem

India recorded **28.15 lakh cyber fraud cases in 2025 and lost ₹22,495 crore** (Ministry of Home Affairs data, reported 21 Feb 2026). Reported digital payment frauds grew more than tenfold between 2021 and 2025 (RBI discussion paper, 9 Apr 2026).

"Digital arrest", fake courier and "your account is blocked" scams all work the same way. The caller stays on the line for hours, tells you not to speak to anyone, and walks you through the transfer. A Mumbai couple was kept on a video call for three days and lost ₹50.5 lakh.

Every safeguard on offer today runs on a fixed timer or a one-off warning, and a scammer who is still on the call can talk you through both.

## What Thehro does

1. **Combines the evidence the prototype can actually receive.** The Android risk engine uses a new Thehro handoff, amount history, user-shared message wording, and active cellular-call state. The browser demo simulates call context and uses a small local example-trained text classifier. The optional Android Gemma import/inference path compiles, but Gemma has not yet been demonstrated running on a phone; its text explanation does not control the risk score.
2. **Holds the instruction, not the money.** At high risk Thehro keeps the payment on the phone and does not open your UPI app. No bank partner is needed and nothing is debited.
3. **Waits for the call to end.** The 30-minute wait (60 minutes from ₹50,000) only starts once the call is over. A call back resets it.
4. **Shows a trusted-person prototype flow.** It can draft a request and demonstrate a payment-specific code locally. Secure pairing and approval on a second device are not implemented in the Android app.
5. **Makes the UPI handoff clear.** The Android QR scanner accepts UPI payment QR codes and lets the user review the recipient and amount. It does not yet ask the separate "paying or receiving?" question used by the web demo.
6. **Uses local handoff history carefully.** A prior UPI-app handoff is not proof that a payment completed or that a recipient is safe. The app does not receive bank confirmation.
7. **Offers a separate judge walkthrough.** The Android guided demo runs a sample message, call context and payment through the deterministic risk rules, shows a simulated cooling step and Priya's local code, and never opens a UPI app. The code is on the same device; it does not represent secure guardian pairing.

When the hold clears, Thehro opens your usual UPI app with the payee and amount filled in (`upi://pay`).

## How it is different

| | What it does | Where it stops |
|---|---|---|
| Google's in-call protection (India pilot with Google Pay, Navi, Paytm) | Warns when you open a finance app while sharing your screen on a call from an unknown number, 30-second pause | Needs screen sharing. You can carry on after 30 seconds, mid-call. |
| RBI's one-hour hold idea (discussion paper, Apr 2026) | A fixed delay on transfers above ₹10,000 | A fixed hour is easy to wait out while the scammer is still talking. It did not reach the November draft. |
| RBI draft: Stop Switch and Trusted Person (Nov 2026, from 1 Jul 2027) | A trusted person approves large bank transfers | UPI is excluded, and the trigger is the amount, not what is happening on the phone. |
| DoT Fraud Risk Indicator in UPI apps | Warns on numbers already flagged for fraud | Only works once a number is on the list. |
| **Thehro** | Holds the payment while the call is live, starts the wait after hang-up, resets on call back, trusted person can release with a code | Covers UPI payments made through Thehro (see limits below). |

## Screenshots

| Laptop | Phone |
|---|---|
| ![Home on a laptop](docs/screenshots/lap1366-1-home.png) | ![Home on a phone](docs/screenshots/mob390-1-home.png) |
| ![Countdown after hang-up](docs/screenshots/wide1920-6-countdown.png) | ![Held payment on a phone](docs/screenshots/mob390-5-hold.png) |
| ![Priya's phone with the release code](docs/screenshots/lap1366-7-priya.png) | ![Demo panel on a phone](docs/screenshots/mob390-2-panel.png) |

## What is real and what is simulated

| Part | Web demo | Android app |
|---|---|---|
| Risk rules, reasons, hold clock, call-back reset | Real in the browser demo (`js/risk.js`) | Separate Kotlin implementation; scenario thresholds are aligned, but there is no current automated JS/Kotlin parity gate |
| Release code | Demonstration code and sharing flow in browser | Local prototype code; secure remote pairing/approval is not implemented |
| QR scan | Camera scanner and sample QR codes; asks pay or receive | Camera and gallery image scanning; parses UPI payment instructions; pay/receive-intent question still missing |
| Scam-message text | Example-trained Naive Bayes demo in browser; output is not a calibrated fraud probability | Local keyword rules when the user pastes/shares a message; Gemma integration path is optional and unverified |
| Voice explanation | Real, browser speech | Real, Android text-to-speech |
| Hand-off to your UPI app | Real `upi://pay` link | Real intent |
| Cellular call context | **Simulated** in the Demo panel; a browser cannot read phone calls | Call state can be observed with permission on supported Android devices; no call speech is captured or classified |
| Screen sharing and remote-control apps | **Simulated** in the Demo panel | UI placeholders only; live Android signals are not connected |
| Guided demo | Simulated browser scenario; can demonstrate a second-screen helper | Uses the same Android Home/Review/Hold screens with sample signals and Priya's same-device demo code; no UPI intent or real payment |
| Trusted person on a second phone | Web demo can share a review link and simulate the other screen | Request can be drafted; second-device pairing and remote approval are not implemented |

## Architecture

```
 Shared message ─┐                     ┌── Clear  → open UPI app
 Call state ─────┼─► risk.assess() ────┼── Check  → show reasons and user choice
 Payee + amount ─┘   points + reasons  └── Hold   → keep instruction in Thehro
                                                   │
                                                   ▼
                                      holdStatus(): waits while the call is on,
                                      counts down after hang-up, resets on call back
                                                 │
                         ┌───────────────────────┼────────────────────────┐
                    Cancel and exit         Wait runs out       Trusted-person prototype
                                                 │                (remote pairing incomplete)
                                                 ▼
                                         upi://pay intent
```

Everything runs on the phone. There is no Thehro server and nothing leaves the device.

```
index.html, css/, js/      the web app (also what GitHub Pages serves)
  js/risk.js               risk points, levels, hold clock
  js/release.js            web-demo pairing and 6-digit release codes
  js/classifier.js         small browser-side example-trained text classifier
app/                       native Kotlin + Jetpack Compose Android app
tests/                     unit tests and a full click-through test
docs/                      one-pager, native plan, web app notes, screenshots
.github/workflows/         tests, builds the APK and publishes a release on every push
```

## Run it yourself

- **Web:** open https://affan-cybersecuritist.github.io/thehro/, or serve this folder with any static server (`python3 -m http.server`) and open `index.html`. On a laptop the Demo panel sits on the right. On a phone, tap the dark "Demo panel" button. Pick "Digital arrest call", then scan the sample RBI QR.
- **Tests:** `npm test` for the unit tests, and `npm install --no-save jsdom && node tests/flow.smoke.mjs` for the click-through.
- **Android:** every push to `main` builds `thehro.apk` and attaches it to a new [release](https://github.com/Affan-cybersecuritist/thehro/releases). To build locally, see `android/README.md`.
- **Vercel (optional):** import this repository in Vercel as a static site with no build command. It serves the same files.

## Limits we know about

- Thehro only guards UPI handoffs started inside it. A user can independently open another UPI app.
- Large digital-arrest transfers often go by NEFT or RTGS from net banking, which Thehro does not cover.
- Android message checks use local keyword rules. The browser uses a small example dataset; its held-out result (79/88 in leave-one-out tests) is not a real-world accuracy estimate.
- Gemma's integration code is in the APK source, but no model is bundled and on-device loading/inference has not been validated. No Cloud Gemma/API endpoint is configured.
- Call state cannot tell Thehro what either person said. Android reserves cellular call-audio capture for privileged system apps; the prototype uses metadata and explicit user-shared message text instead.
- The trusted-person approval experience is not yet secured across separate devices.
- The 30-minute wait and the point weights are design choices, not yet tested with real users.
- The APK has been built and signed with the local debug key, but it has not been installed or tested on a physical phone in this validation pass. Replace this key with a private competition key before a public production release.

## Sources

- Ministry of Home Affairs data via ThePrint, 21 Feb 2026 (28.15 lakh cases, ₹22,495 crore lost in 2025)
- RBI discussion paper on digital payment safeguards, 9 Apr 2026 (Reuters, Business Today)
- RBI draft Responsible Business Conduct Fifth Amendment Directions, Nov 2026: Stop Switch and Trusted Person (TaxGuru, MediaNama)
- Google, "Android expands pilot for in-call scam protection for financial apps", 3 Dec 2025
- DoT Financial Fraud Risk Indicator (Sanchar Saathi)
- Deccan Herald on the Mumbai couple held on a video call for three days
- Shen et al., "It Warned Me Just at the Right Moment", arXiv 2502.03964 (real-time scam-call detection: high recall, 70 to 77% precision)
- Axiom Economics for the UK Payment Systems Regulator, Oct 2025, on warning fatigue
- RBI Kehta Hai on UPI QR fraud; NPCI UPI Circle FAQs

Full write-up: [docs/one-pager.md](docs/one-pager.md)

## Start screen and tamper-proof record

- **Mode choice:** both web and Android start with separate Demo and real-use choices. Demo goes straight in without login and never launches UPI. The browser payment path can scan/review and hand off a UPI link, but it cannot observe cellular calls; use the Android app for that signal. The prototype uses local data and has no account backend, so it does not request or send OTPs.
- **Tamper-proof record:** every block, hold, release and cancel is written to a local log where each entry carries the SHA-256 of the one before it. If anyone edits an old entry, "Check the record" shows exactly where the chain breaks. It is a plain hash chain, not a blockchain, coin or token.

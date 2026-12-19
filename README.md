# Thehro

**A UPI pause that waits for the scam call to end.**

Thehro checks a UPI payment using its payee, amount, a message the user shares, and cellular-call context where Android provides it. A risky handoff is held inside Thehro while an active call continues; cooling starts after hang-up and restarts if another call comes in. Call state is context, not proof of a scam.

- **Try it in your browser:** https://affan-cybersecuritist.github.io/thehro/
- **Android app (APK):** [download the latest build](https://github.com/Affan-cybersecuritist/thehro/releases/latest/download/thehro.apk) (Android 10+ ARM64, beta). First launch offers a guided demo or real-use screens. Cellular call state is metadata only; call audio is not captured. Optional message alerts can analyze visible WhatsApp/default-SMS notification previews after special access is enabled. Screen-sharing and remote-control-app detection are not connected. Real-device validation is still required.
- **2-minute walkthrough video:** linked from the iQOO Builders Cup entry

iQOO Builders Cup, India Edition 2026 · FinTech and Commerce · Mohamed Affan H, Chennai Institute of Technology

![Thehro on a laptop: payment held while the call is still on](docs/screenshots/lap1366-5-hold.png)

## The problem

India recorded **28.15 lakh cyber fraud cases in 2025 and lost ₹22,495 crore** (Ministry of Home Affairs data, reported 21 Feb 2026). Reported digital payment frauds grew more than tenfold between 2021 and 2025 (RBI discussion paper, 9 Apr 2026).

"Digital arrest", fake courier and "your account is blocked" scams all work the same way. The caller stays on the line for hours, tells you not to speak to anyone, and walks you through the transfer. A Mumbai couple was kept on a video call for three days and lost ₹50.5 lakh.

Every safeguard on offer today runs on a fixed timer or a one-off warning, and a scammer who is still on the call can talk you through both.

## What Thehro does

1. **Connects call, message and QR evidence on the phone.** Android watches cellular calls (and WhatsApp/internet calls through the audio mode), reads incoming SMS in full and WhatsApp notification previews, and checks every UPI QR (camera or gallery). A scam-style message that arrives around a call, or a message that names the exact UPI ID being paid, raises the risk of that payment automatically. Nothing leaves the phone. The browser demo cannot see calls or messages and simulates them.
2. **Holds the instruction, not the money.** At high risk Thehro keeps the payment on the phone and does not open your UPI app. No bank partner is needed and nothing is debited.
3. **Waits for the call to end.** The 30-minute wait (60 minutes from ₹50,000) only starts once the call is over. A call back resets it.
4. **Needs a trusted person to agree.** You send your trusted person a setup link once; it stores a shared secret on their phone (in the web app, no install). When a payment is held, Thehro texts them the payment details. Their phone, not yours, makes the 6-digit code for that exact payment, after they tick that they spoke to you. Your phone never shows the code, and the trusted person cannot be changed while a payment is held. With no trusted person set up, you can continue yourself after the wait.
5. **Makes the UPI handoff clear.** The Android QR scanner accepts UPI payment QR codes and lets the user review the recipient and amount. It does not yet ask the separate "paying or receiving?" question used by the web demo.
6. **Uses local handoff history carefully.** A prior UPI-app handoff is not proof that a payment completed or that a recipient is safe. The app does not receive bank confirmation.
7. **Signs in a computer with your phone, like WhatsApp Web.** The web app shows a QR; Thehro on the phone scans it (Settings → Sign in on a computer), warns that anyone asking you to scan a code is a scammer, then sends that browser its calls, held payments and warnings. Each item is encrypted on the phone (AES-GCM) with a key only that browser made, so the server stores ciphertext and one user can never read another's. No password. Routine "nothing found" checks and ordinary messages stay on the phone. Signing out on the phone signs the browser out.
8. **Offers a separate judge walkthrough.** The Android guided demo runs a sample message, call context and payment through the deterministic risk rules, shows a simulated cooling step and Priya's local code, and never opens a UPI app. The code is on the same device; it does not represent secure guardian pairing.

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
| Release code | Demonstration code and sharing flow in browser | Made only on the trusted person's paired phone (`#pair=` / `#help=` links to the web app); same HMAC as `js/release.js`, checked by a unit test |
| QR scan | Camera scanner and sample QR codes; asks pay or receive | Camera and gallery image scanning; parses UPI payment instructions; pay/receive-intent question still missing |
| Scam-message text | The same trained model as Android (`js/classifier.js`, weights in `js/scam_model.js`) | Wording rules (English, Hindi, Tamil) plus a logistic-regression model on character n-grams, trained offline (`scripts/train_scam_model.py`) and run on the phone. Full SMS bodies via RECEIVE_SMS; WhatsApp via notification previews. Only the warning signs and any UPI IDs are stored, never the message text. Gemma remains unverified. |
| Voice explanation | Real, browser speech | Real, Android text-to-speech |
| Hand-off to your UPI app | Real `upi://pay` link | Real intent |
| Cellular call context | **Simulated** in the Demo panel; a browser cannot read phone calls | Real: call state, whether the caller is a saved contact and whether the number is international (the number itself is never stored). WhatsApp and other internet calls are detected through Android's in-communication audio mode. No call audio is captured. |
| Screen sharing and remote-control apps | **Simulated** in the Demo panel | Real: AnyDesk, TeamViewer QuickSupport, RustDesk and AirDroid are detected if installed; real payment review and hold screens set FLAG_SECURE so screen sharing and screenshots show black. |
| Guided demo | Simulated browser scenario; can demonstrate a second-screen helper | Uses the same Android Home/Review/Hold screens with sample signals and Priya's same-device demo code; no UPI intent or real payment |
| Trusted person on a second phone | Web demo can share a review link and simulate the other screen | Real: setup link, help link by SMS, code made on their phone. Tested with the web app as the second phone |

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
  js/classifier.js         on-device scam-text model (same weights as Android)
app/                       native Kotlin + Jetpack Compose Android app
tests/                     unit tests and a full click-through test
docs/                      one-pager, native plan, web app notes, screenshots
.github/workflows/         tests, builds the APK and publishes a release on every push
```

## Run it yourself

- **Web:** open https://affan-cybersecuritist.github.io/thehro/, or serve this folder with any static server (`python3 -m http.server`) and open `index.html`. On a laptop the Demo panel sits on the right. On a phone, tap the dark "Demo panel" button. Pick "Digital arrest call", then scan the sample RBI QR.
- **Tests:** `npm test` for the unit tests, and `npm install --no-save jsdom && node tests/flow.smoke.mjs` for the click-through.
- **Android:** every push to `main` runs browser and Android checks, builds `thehro.apk`, and attaches it to a new [release](https://github.com/Affan-cybersecuritist/thehro/releases). To build locally, see `android/README.md`.
- **GitHub authorship:** commits must use `Affan-cybersecuritist` and its GitHub no-reply email, with no co-author trailers. Enable the repository hooks after cloning with `git config core.hooksPath .githooks`; GitHub Actions checks every pushed commit as well.
- **Vercel (optional):** import this repository in Vercel as a static site with no build command. It serves the same files.

## Message inbox and AI check

Every SMS and WhatsApp chat message lands in Thehro's Messages inbox within seconds, with the sender and a verdict. Messages are kept on the phone for 7 days. For each message you can:

- Mark it **Not a scam**. Thehro then trusts that sender (for example `VM-AIRTEL-S`) and stops warning about them; undo in Settings.
- Mark it **It's a scam**. Thehro then counts it in your next payment checks, can reject calls from that number, opens the chat so you can block the sender, copies the details and opens the government Chakshu or cybercrime.gov.in form, offers a one-tap call to 1930, and lets you warn other Thehro users.

New messages are also read by AI through a Supabase Edge Function (`supabase/functions/explain`): Gemini first, with Groq as the backup when Gemini is out of quota. Runs of 4 or more digits (OTPs, account numbers) are masked before the text leaves the phone. The AI can only add a warning, never remove one, so a scammer cannot talk it out of an alert, and Thehro's fixed rules still make every payment decision. Without internet, the on-phone rules and trained model still run. The AI check can be turned off in Settings.

Honor, Huawei and Xiaomi phones stop background apps on their own. If Home shows "Paused by phone", tap Fix and allow Thehro to launch and run in the background.

## Community scam reports (Supabase)

Users can report a UPI ID as a scam from the payment check screen. Every payment check asks Supabase how many different Thehro users reported that UPI ID in the last 180 days. One or two reports add a warning; three or more can hold a payment to a new payee. Only a SHA-256 hash of the UPI ID is sent. Row-level security lets nobody list reports or see who reported (`supabase/schema.sql`). Each phone signs in anonymously and can file at most 20 reports a day. Offline, the check is skipped and everything else still works on the phone.

## Limits we know about

- Community reports can be gamed: someone could create many anonymous users to report an honest merchant. The fix is CAPTCHA on anonymous sign-in (Supabase supports it) before a public launch.

- Thehro only guards UPI handoffs started inside it. A user can independently open another UPI app.
- Large digital-arrest transfers often go by NEFT or RTGS from net banking, which Thehro does not cover.
- The message model scores 98.5% on held-out messages from its training sources but only 77% on Indian-style messages it never saw (`python -I scripts/train_scam_model.py`). The public data is mostly UK spam, so the model is a second opinion next to the rules and alerts alone only when it is very sure. More Indian examples are the real fix.
- WhatsApp checks need Android Notification access and only see notification previews: hidden previews, grouped or suppressed notifications and OEM battery limits can prevent a check. SMS bodies are read in full once RECEIVE_SMS is granted.
- A detected scam message applies to payment reviews for 30 minutes. The user can dismiss it with "This message is not related".
- Android 10+ ARM64 is the current APK target. Notification access may require the user to allow restricted settings for a sideloaded build on Android 13+. No app can promise identical behavior on every Android model or OEM build.
- Gemma's integration code is in the APK source, but no model is bundled and on-device loading/inference has not been validated. No Cloud Gemma/API endpoint is configured.
- Call state cannot tell Thehro what either person said. Android reserves call-audio capture for privileged system apps, so the app asks the user three quick questions during the call instead.
- The trusted-person setup link passes through your own phone once. Someone who opens it on their own device could make codes too, so set it up when things are calm and keep the link private.
- The 30-minute wait and the point weights are design choices, not yet tested with real users.
- Tested on an Honor phone (Android 13): real SMS and WhatsApp messages, a cellular call with call-back reset, a WhatsApp call, the hold screen, the welcome tour and Settings. Not yet tested: a call from an unsaved or international number, AnyDesk detection, the in-call warning notification. The APK is signed with a debug key; use a private key for any public release.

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
- Training data: bolewara, "Hinglish & English Financial Scam/Fraud Text Dataset", Hugging Face, CC BY 4.0

Full write-up: [docs/one-pager.md](docs/one-pager.md)

## Start screen and tamper-proof record

- **Mode choice:** both web and Android start with separate Demo and real-use choices. Demo goes straight in without login and never launches UPI. The browser payment path can scan/review and hand off a UPI link, but it cannot observe cellular calls; use the Android app for that signal. The prototype uses local data and has no account backend, so it does not request or send OTPs.
- **New user help:** Android starts with a four-page swipeable tour, then asks the user's name and turns on protection in one tap. Settings (gear icon) holds the name, every protection switch, the trusted person, "See the demo", a tour replay and a plain privacy list.
- **Tamper-proof record:** every block, hold, release and cancel is written to a local log where each entry carries the SHA-256 of the one before it. If anyone edits an old entry, "Check the record" shows exactly where the chain breaks. It is a plain hash chain, not a blockchain, coin or token.

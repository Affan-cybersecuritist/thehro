# Thehro

**A UPI pause that waits for the scam call to end.**

Thehro holds a risky UPI payment for as long as a suspicious call is going on, and starts the cooling-off clock only after you hang up. If the caller rings back, the clock starts again. Staying on the line, the scammer's main tactic, now works against them.

- **Try it in your browser:** https://affan-cybersecuritist.github.io/thehro/
- **Android app (APK):** [download the latest build](https://github.com/Affan-cybersecuritist/thehro/releases/latest/download/thehro.apk) (Android 10 or newer, untested beta). It shows the same screens as the website, and reads the real call, screen-sharing and remote-app signals from the phone instead of the Demo panel.
- **2-minute walkthrough video:** linked from the iQOO Builders Cup entry

iQOO Builders Cup, India Edition 2026 · FinTech and Commerce · Mohamed Affan H, Chennai Institute of Technology

![Thehro on a laptop: payment held while the call is still on](docs/screenshots/lap1366-5-hold.png)

## The problem

India recorded **28.15 lakh cyber fraud cases in 2025 and lost ₹22,495 crore** (Ministry of Home Affairs data, reported 21 Feb 2026). Reported digital payment frauds grew more than tenfold between 2021 and 2025 (RBI discussion paper, 9 Apr 2026).

"Digital arrest", fake courier and "your account is blocked" scams all work the same way. The caller stays on the line for hours, tells you not to speak to anyone, and walks you through the transfer. A Mumbai couple was kept on a video call for three days and lost ₹50.5 lakh.

Every safeguard on offer today runs on a fixed timer or a one-off warning, and a scammer who is still on the call can talk you through both.

## What Thehro does

1. **Reads the moment, on the phone.** A call from a number not in your contacts, a WhatsApp call and how long it has run, screen recording, a remote-access app like AnyDesk, a payee you have never paid, an amount far above your usual, the hour, and scam phrases in recent messages (a small on-device text model). Each signal adds points, and the app shows which ones fired, in plain words, in English, Hindi or Tamil, and can read them aloud.
2. **Holds the instruction, not the money.** At high risk Thehro keeps the payment on the phone and does not open your UPI app. No bank partner is needed and nothing is debited.
3. **Waits for the call to end.** The 30-minute wait (60 minutes from ₹50,000) only starts once the call is over. A call back resets it.
4. **Lets one trusted person step in.** Your son or daughter gets a summary such as "₹48,000 to a new UPI ID during a 52-minute WhatsApp call" and can release it early with a 6-digit code that only works for that payee and amount. In practice they call you first, and that call is the point.
5. **Blocks the "scan to receive money" trick outright.** Scanning a QR code never brings money in.
6. **Leaves normal life alone.** Payments to people and shops you have paid before go straight through.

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
| Risk rules, reasons, hold clock, call-back reset | Real (`js/risk.js`) | Real, same rules in Java, checked by a parity test against the JavaScript |
| Release code (HMAC-SHA256 over payee and amount, shared secret from pairing) | Real (`js/release.js`) | Real |
| QR scan, "paying or receiving?" question | Real, camera scanner in the page | Real, opens from the phone camera or Google Lens for any `upi://pay` QR |
| Scam-message text model | Real, runs in the browser | Real, runs on the phone (paste or share a message to it) |
| Voice explanation | Real, browser speech | Real, Android text-to-speech |
| Hand-off to your UPI app | Real `upi://pay` link | Real intent |
| Call type, call length, screen recording, remote-access app | **Simulated** in the Demo panel, because a web page cannot see calls | Read from the phone (`TelephonyCallback`, `CallScreeningService`, `AudioManager`, package checks) |
| Trusted person on a second phone | Simulated on the same screen ("See Priya's phone") | Real: pairing link and the same release code; the trusted person needs only a browser |

## Architecture

```
 Phone signals ──┐                     ┌── Clear  → open UPI app
 Payment (QR /   ├─► risk.assess() ────┼── Check  → show reasons, "Pay anyway" after 5 s
 UPI ID, amount) │   points + reasons  └── Hold   → keep instruction on the phone
 Recent messages ┘                               │
   (text model)                                  ▼
                                      holdStatus(): waits while the call is on,
                                      counts down after hang-up, resets on call back
                                                 │
                         ┌───────────────────────┼────────────────────────┐
                    Cancel (1930 helpline)   Wait runs out        Trusted person's code
                                                 │                 HMAC(secret, id|vpa|amount)
                                                 ▼
                                         upi://pay intent
```

Everything runs on the phone. There is no Thehro server and nothing leaves the device.

```
index.html, css/, js/      the web app (also what GitHub Pages serves)
  js/risk.js               risk points, levels, hold clock
  js/release.js            pairing secret and 6-digit release codes
  js/classifier.js         on-device scam-message model
android/                   Android app (Java, no Gradle): a WebView of the web app plus the phone's real call state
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

- Thehro only guards payments made through it. A coached victim could open another UPI app. Flagging that during an unknown call is next on the list, and the long-term home for this rule is inside UPI apps and banks.
- Large digital-arrest transfers often go by NEFT or RTGS from net banking, which Thehro does not cover.
- The text model is trained on a small set of example messages written from police advisories, not a large labelled dataset.
- The 30-minute wait and the point weights are design choices, not yet tested with real users.
- The APK has been built and signed but not yet tested on a range of real phones.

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

## Demo sign-in and tamper-proof record

- **Sign-in:** the app opens on a mobile-number sign-in in demo mode. Use the test number 98765 43210 and the code 123456. No SMS is sent and no account is made. A real launch would send the code through a phone-auth service such as Firebase Phone Auth.
- **Tamper-proof record:** every block, hold, release and cancel is written to a local log where each entry carries the SHA-256 of the one before it. If anyone edits an old entry, "Check the record" shows exactly where the chain breaks. It is a plain hash chain, not a blockchain, coin or token.

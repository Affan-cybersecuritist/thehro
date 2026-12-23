# Thehro

**A UPI pause that waits for the scam call to end.**

Scammers don't hack your phone. They keep you on a call ("CBI", "your bank", "customs") until you pay. Thehro sees the call, the scary message and the QR together, and holds the payment while the call is still on. The wait starts only after you hang up, restarts if they call back, and a trusted person can release it early with a one-time code.

- **Android app (APK):** [download the latest build](https://github.com/Affan-cybersecuritist/thehro/releases/latest/download/thehro.apk) (Android 10+, 64-bit phones, beta). Android will show a few warnings for an app from outside the Play Store: see **Installing the APK** just below.
- **Web app:** https://affan-cybersecuritist.github.io/thehro/ (one-minute guided demo, or sign in with your phone like WhatsApp Web)

**Installing the APK** (about two minutes):

1. Open the download link in Chrome on the phone itself and tap the file. A copy forwarded over WhatsApp or Bluetooth can arrive cut short, and Android then only says "App not installed".
2. If Play Protect warns that the app is unknown or unsafe: tap **More details → Install anyway**.
3. If Play Protect says **"App blocked to protect your device"**: in India, Play Protect blocks every app installed from a file that asks to read SMS or notifications, and Thehro needs both to catch the scam message. Play Store → your profile picture → Play Protect → settings (gear) → turn off "Scan apps with Play Protect" → install `thehro.apk` → turn scanning back on.
4. If the switches for message checks, notifications, Usage access or "Display over other apps" are greyed out ("Restricted setting", Android 13+): tap the greyed switch once, then phone Settings → Apps → Thehro → ⋮ (top right) → **Allow restricted settings**, confirm, and turn the switches on.
5. Then turn on **Usage access** and **Display over other apps** when Thehro asks. These let it put the stop screen over Google Pay, PhonePe and other UPI apps during a call.

Not on Android, or short on time? The web app and the demo video show the same flow.

iQOO Builders Cup, India Edition 2026 · FinTech and Commerce · Mohamed Affan H, Chennai Institute of Technology

**Demo video (3 min, two real phones):** https://drive.google.com/file/d/1L1IBjzM08UuYPnntEOulikQp78IsZYq9/view

Screenshots from the real phones in the demo video:

| Stop screen when Google Pay opens on an unknown call | Payment held: the call is still on | He hung up: the 30-minute wait starts | Trusted person's page: the one-time code |
|---|---|---|---|
| ![Stop screen over Google Pay](docs/screenshots/live-stop-screen.png) | ![Hold screen, call still on](docs/screenshots/live-hold-call-on.png) | ![Hold screen, cooling after the call](docs/screenshots/live-hold-cooling.png) | ![Trusted person's page with the release code](docs/screenshots/live-trusted-person-code.png) |

## The problem

India recorded **28.15 lakh cyber fraud cases in 2025 and lost ₹22,495 crore** (Ministry of Home Affairs data, reported 21 Feb 2026). Reported digital payment frauds grew more than tenfold between 2021 and 2025 (RBI discussion paper, 9 Apr 2026).

"Digital arrest", fake courier and "your account is blocked" scams all work the same way: the caller stays on the line, tells you not to speak to anyone, and walks you through the transfer. A Mumbai couple was kept on a video call for three days and lost ₹50.5 lakh. Today's safeguards are a fixed timer or a one-off warning, and a scammer who is still on the call talks you through both.

## What Thehro does

1. **Joins the call, the message and the QR.** Thehro watches phone and WhatsApp calls, every SMS and WhatsApp message, and every QR you scan. Each alone looks normal; together they are the scam. A UPI ID that a scam message sent you, a payee whose UPI ID contains the number that just called, or a scary SMS that arrived during the call all raise the risk of that exact payment.
2. **Steps in front of PhonePe during the call.** The scammer's script is "open PhonePe and do what I say", not "open Thehro". With Usage access on, Thehro sees (app names only) when Google Pay, PhonePe, Paytm, BHIM or a bank app comes to the front during an unknown or reported call, or within half an hour of one, and puts a stop screen over it: hang up first, call your trusted person, or scan their QR with Thehro first. Saved contacts and your own outgoing calls never trigger it, and "I know this caller" turns it off for that call.
3. **Tells the call's whole story.** Every incoming or WhatsApp call gets one live record on the phone: who called, then each message from that same number, each QR scanned, each payment link opened, each UPI app opened and each payment, while the call is on and for half an hour after. A risk meter rises with each linked step (two QRs count once), Home shows it as "This call so far" with three questions that give away a scam call and a one-tap call to your trusted person, the call notification lists what has been linked, and the Calls screen keeps the stories. Thehro never records or hears the call itself.
4. **Holds the instruction, not the money.** At high risk Thehro does not open your UPI app. No bank partner is needed and nothing is debited.
5. **Waits for the call to end.** The 30-minute wait (60 minutes from ₹50,000) only starts once the call is over. A call back from the scammer resets it; your own call to your trusted person, or to the real number you know, does not.
6. **Remembers the call after you hang up.** Scammers hang up, send a UPI ID or QR, and say "pay before I call back". For half an hour after an unknown call ends, a new or flagged payee is still checked against that call, and a message that came from the caller's own number is linked to the payment. A payee you paid under warning signs only counts as familiar from the next day, so a "send ₹1 to verify" can't make the big payment look safe.
7. **Lets a trusted person release it.** Their phone, not yours, makes the 6-digit code for that exact payment (HMAC of the payment, RFC 4226 style), after they confirm they spoke to you.
8. **Catches swapped shop QRs.** A common UPI fraud is a scammer's QR sticker pasted over a shop's real one. If a QR carries the name of someone you have paid before, or a UPI ID one or two letters away from theirs (`ravikirana@okaxis` vs `ravikirana@okaxls`), but the money would go somewhere new, Thehro holds it and tells you to ask the shop to read out their UPI ID. It also blocks "scan to receive money" QRs, since scanning can only ever send money.
9. **Explains itself.** Every decision lists its reasons with points and can be read aloud. The web app speaks English, Hindi and Tamil.
10. **Signs in a computer with your phone, like WhatsApp Web.** The web app shows a QR; Thehro on the phone scans it, warns that anyone asking you to scan a code is a scammer, then sends that browser its calls, payments and warnings. Everything is encrypted on the phone (AES-GCM) with a key only that browser made, so the server stores ciphertext and one person can never read another's. No password, no OTP. Signing out on either side signs out both.
11. **Finishes laptop payments on the phone.** A laptop has no UPI app, so after the web check it shows a **Continue on your phone** QR. Thehro on the phone scans it and checks the call you are on before your UPI app opens.

![Web app on a laptop: payment held while the call is still on](docs/screenshots/web-laptop-held.png)

## How it is different

| | What it does | Where it stops |
|---|---|---|
| Google's in-call protection (India pilot with Google Pay, Navi, Paytm) | Warns when you open a finance app while sharing your screen on a call from an unknown number, 30-second pause | Needs screen sharing. You can carry on after 30 seconds, mid-call. |
| RBI's one-hour hold idea (discussion paper, Apr 2026) | A fixed delay on transfers above ₹10,000 | A fixed hour is easy to wait out while the scammer is still talking. It did not reach the November draft. |
| RBI draft: Stop Switch and Trusted Person (Nov 2026, from 1 Jul 2027) | A trusted person approves large bank transfers | UPI is excluded, and the trigger is the amount, not what is happening on the phone. |
| DoT Fraud Risk Indicator in UPI apps | Warns on numbers already flagged for fraud | Only works once a number is on the list. |
| **Thehro** | Holds the payment while the call is live, starts the wait after hang-up, resets on call back, trusted person releases with a code, catches swapped QRs | Holds UPI payments started through Thehro; puts a stop screen over 25 UPI, bank and money apps during or just after an unknown call (see limits). |

## Who it is for, and how it would reach people

- **Who it protects:** parents and older relatives who pay by UPI, the people digital-arrest callers go after.
- **Who holds the key:** a son, daughter or friend set as the trusted person. They can release a held payment early, and only after they have spoken to the person.
- **Today:** a free Android app and web app. Thehro holds payments started inside it, and puts a stop screen over UPI and bank apps during or just after an unknown call. It cannot hold money inside those apps.
- **The honest gap:** most people will keep paying in Google Pay or PhonePe, not in a new app. The call-aware hold belongs inside UPI and bank apps, as an SDK they can add.
- **Why now:** RBI's draft Trusted Person rules (Nov 2026, from 1 Jul 2027) cover bank transfers and leave UPI out.
- **Not proven yet:** no bank or UPI app has looked at it, and no real family has used it.

## Where the AI is used (and where it is not)

Thehro's own rules decide every payment. They run on the phone, offline, and are unit-tested. AI is a second opinion on messages only:

- **When:** only for a message the rules are unsure about, meaning one that mentions money, a link, a payment or an OTP but is not already flagged. Ordinary chats, clear scams (already flagged) and bank or operator texts from registered senders (`AX-HDFCBK`, `AT-650025-P`) skip it, unless the rules already saw a scam sign.
- **How:** the phone masks OTPs and account numbers, then sends the text to a Supabase Edge Function (`supabase/functions/explain`) together with plain facts it already checked: whether the sender is saved, a registered business or an unsaved number, whether that number just called, and what the rules found. The function asks OpenRouter's lowest-cost model (gpt-oss-20b) first, then Gemini, then Groq if one is down, names the scam script it sees (digital arrest, courier, KYC, electricity, fake buyer, prize, task job, video blackmail) and answers in English, Hindi or Tamil. It has three modes: a message, what a caller said (Check a call) and why a payment was paused (the hold screen). The API keys live only in Supabase secrets, never in the app or this repository.
- **Limits:** each phone gets up to 100 AI checks a day, 1,000 for everyone together. Only signed-in Thehro installs can call it.
- **Power:** AI can add a warning, never remove one, so a scammer cannot talk it out of an alert. It can be turned off in Settings.

## What is real and what is simulated

| Part | Android app | Web app |
|---|---|---|
| Calls | Real: phone call state, saved contact or not, international or not, WhatsApp calls. No call audio, no numbers stored on a server | Your phone's calls when signed in; otherwise simulated in the demo |
| SMS and WhatsApp | Real: every SMS in full, WhatsApp notification previews, 7-day inbox with verdicts | Your phone's warnings when signed in; simulated in the demo |
| QR | Camera (with flashlight) and gallery; UPI QR rules and swapped-QR check | Camera and image file; the same rules |
| Risk rules, hold clock, call-back reset | Kotlin (`app/`) | JavaScript (`web/js/risk.js`), same rules and thresholds |
| Trusted person | Real: code made on their phone, sent by SMS link | Works as the trusted person's screen (`#pair=` and `#help=` links) |
| Hand-off to UPI | Real `upi://pay` intent | Real link on a phone; QR to the phone on a laptop |
| Screen sharing | AnyDesk, TeamViewer, RustDesk and AirDroid detected; payment screens block screenshots | Simulated in the demo |

## More screenshots


| Web on a laptop | |
|---|---|
| ![One-minute demo intro](docs/screenshots/web-laptop-intro.png) | ![Continue on your phone](docs/screenshots/web-laptop-continue-on-phone.png) |

| Android: hold screen | Android: stop screen over a UPI app | Android: the call's story | Web on a phone |
|---|---|---|---|
| ![Android hold screen](docs/screenshots/android-hold.png) | ![Stop screen shown when a UPI app opens during an unknown call](docs/screenshots/android-stop-screen.png) | ![Calls screen with the call story](docs/screenshots/android-call-story.png) | ![Web home on a phone](docs/screenshots/web-phone-home.png) |

Android screenshots are from the automated emulator run (Pixel 6 size) of a full scam call, SMS and payment.

## Repository layout

```
app/                Android app (Kotlin, Jetpack Compose)
web/                Web app, served by GitHub Pages (index.html, css/, js/)
supabase/           Database rules (schema.sql) and the AI function (functions/explain)
tests/              Web unit tests and a full click-through test
models/             The scam-message model, shared by Android and web
scripts/            Model training and report tools
docs/               One-pager, notes, reports and screenshots
archive/            The first Java prototype, kept for reference
.github/workflows/  Tests, APK release on every push, web deploy
```

## Run it yourself

- **Web:** `python -m http.server -d web 8000`, then open http://localhost:8000. Choose "Start the guided demo".
- **Tests:** `npm test` (web unit tests) and `npm install --no-save jsdom && node tests/flow.smoke.mjs` (click-through). Android: `./gradlew :app:testDebugUnitTest` with JDK 21 and Android SDK 36.
- **Android:** every push to `main` runs the tests, builds `thehro.apk` and publishes a [release](https://github.com/Affan-cybersecuritist/thehro/releases).
- **Authorship:** commits use `Affan-cybersecuritist` only. Enable the hooks with `git config core.hooksPath .githooks`; GitHub Actions checks every push too.

## Limits we know about

- Thehro holds UPI payments started inside it. If another UPI or bank app is opened during or just after an unknown call, Thehro puts a stop screen over it (with Usage access and "Display over other apps" on), but it cannot block that app. Net banking in a browser and NEFT or RTGS from a computer are not covered.
- WhatsApp checks see notification previews only. Hidden previews and aggressive battery savers (Honor, Huawei, Xiaomi) can stop checks; Home shows "Paused by phone" with a fix button.
- The message model scores 98.5% on held-out messages from its training sources but 77% on Indian-style messages it never saw. It is a second opinion next to the rules.
- The swapped-QR check needs one earlier payment to that shop through Thehro.
- Community scam reports could be gamed with many anonymous users; CAPTCHA on sign-up is the fix before a public launch.
- The 30-minute wait and the point weights are design choices, not yet tested with real users.
- Tested live on two phones (Honor, Android 13; Motorola, Android 15) and in an automated emulator run of a full scam call, SMS and payment on every change. Releases are signed with one permanent key, so updates install over the old version.

## Sources

- Ministry of Home Affairs data via ThePrint, 21 Feb 2026 (28.15 lakh cases, ₹22,495 crore lost in 2025)
- RBI discussion paper on digital payment safeguards, 9 Apr 2026 (Reuters, Business Today)
- RBI draft Responsible Business Conduct Fifth Amendment Directions, Nov 2026: Stop Switch and Trusted Person (TaxGuru, MediaNama)
- Google, "Android expands pilot for in-call scam protection for financial apps", 3 Dec 2025
- DoT Financial Fraud Risk Indicator (Sanchar Saathi)
- Deccan Herald on the Mumbai couple held on a video call for three days
- RBI Kehta Hai on UPI QR fraud; NPCI UPI Circle FAQs
- Training data: bolewara, "Hinglish & English Financial Scam/Fraud Text Dataset", Hugging Face, CC BY 4.0

Full write-up: [docs/one-pager.md](docs/one-pager.md)

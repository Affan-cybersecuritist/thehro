---
title: "Thehro: a UPI pause that waits for the scam call to end"
subtitle: "iQOO Builders Cup, India Edition · FinTech and Commerce · Mohamed Affan H, Chennai Institute of Technology"
---

## The problem, in one sentence

Scammers win by keeping you on the phone, and every fix on offer today runs on a fixed timer that a scammer can talk you through.

India recorded **28.15 lakh cyber fraud cases in 2025 and lost Rs 22,495 crore** (Ministry of Home Affairs, reported 21 Feb 2026). Reported digital payment frauds grew more than tenfold between 2021 and 2025 (RBI discussion paper, 9 Apr 2026). The pattern behind "digital arrest", fake courier and "your account is blocked" scams is the same: the caller stays on the line for hours, tells you not to speak to anyone, and walks you through the transfer. A Mumbai couple was kept on a video call for three days and lost Rs 50.5 lakh.

## What exists, and the gap

| Who | What it does | Where it stops |
|---|---|---|
| RBI discussion paper (Apr 2026) | Floated a 1-hour hold on transfers above Rs 10,000 | A fixed hour is easy to wait out when the scammer is still on the call. It did not reach the November draft rules. |
| RBI draft directions (Nov 2026, from 1 Jul 2027) | Stop Switch to freeze all debits; a trusted person approves bank transfers above a threshold you set, within one hour | UPI payments are excluded from the trusted-person rule, and the trigger is the amount, not what is happening on the phone. |
| DoT Fraud Risk Indicator in PhonePe and Google Pay | Blocks or warns on payments to mobile numbers already flagged for fraud | Only works once a number is on the list; scammers rotate fresh mule accounts. |
| Google's in-call protection (pilot in India with Google Pay, Navi, Paytm) | Warns when you open a finance app while sharing your screen on a call from an unknown number; 30-second pause | Needs screen sharing; you can continue after 30 seconds, mid-call. |
| Google on-device scam detection | Listens to calls with Gemini Nano | Pixel 9 and later only; Pixels are under 1% of Indian phones. |
| NPCI UPI Circle | Lets you allow a family member to spend from your account | Works the other way round: nobody can step in on *your* risky payment. |
| Monzo Trusted Contacts (UK) | A friend reviews transfers above a daily limit | Triggered by amount only, not by what is happening on the phone. |
| Hackathon projects (e.g. Shabari, many "UPI fraud detection" models) | Scan QR codes, SMS or transactions and show a warning | Warn, then let the payment through. |

Warnings alone are weak under pressure. The UK payments regulator's 2025 review notes that over-warning makes warnings less effective, and a 2025 study of real-time LLM scam-call detection (Shen et al., arXiv 2502.03964) found recall near 98% but precision of only 70 to 77%, so people learn to ignore alerts.

## The idea

**Thehro holds a risky UPI payment for as long as the suspicious call goes on, and starts the cooling-off clock only after you hang up.** Staying on the line, the scammer's main tactic, now works against them.

1. **The phone reads the situation.** Banks see the transaction. Only the phone sees the moment: a call from a number not in your contacts or a WhatsApp call, how long it has run, your screen being recorded, a remote-access app (AnyDesk, TeamViewer) on the phone, a payee you have never paid, an amount far above your usual, the hour, a QR code scanned "to receive money" (QR codes only ever send money, as the RBI reminds users), and scam phrases in recent messages, checked by a small on-device text model. Each signal adds points; the app shows which ones fired.
2. **It holds the instruction, not the money.** At high risk, Thehro keeps the payment request on the phone and does not open your UPI app. No bank partner is needed and nothing is debited. When the hold clears, Thehro opens your UPI app with the payee and amount filled in.
3. **Three ways out, all in your hands.** Cancel with one tap. Hang up and wait 30 minutes (60 for large amounts). Or ask your one trusted person: they get a plain summary such as "Rs 48,000 to a new UPI ID during a 52-minute call from an unknown number" and can release it with a 6-digit code. The code is computed from a secret both phones shared when you paired them, so a scammer cannot invent it, and in practice your son or daughter calls you before reading it out. That call is the point.
4. **It speaks your language.** The reason for the hold is read aloud in Hindi, Tamil or English with the phone's own voice engine.
5. **It leaves normal life alone.** Payments to people and shops you have paid before go straight through. The risk decision is made on the phone by fixed rules; the only things sent out are a one-way hash of a reported number or UPI ID (so other users can be warned) and the trusted-person alert, encrypted on the phone with the pair's secret.

## What the phone does

| Signal | How Android provides it |
|---|---|
| Call from a number not in contacts | `CallScreeningService` is called only for non-contacts (Android 10+), no call-log permission needed |
| WhatsApp or other internet call | `AudioManager` mode `MODE_IN_COMMUNICATION` |
| Call start and end (for the clock) | `TelephonyCallback` call state |
| Screen being recorded | Android 15 screen-recording callback |
| Remote-access or accessibility misuse | Package visibility for known remote-desktop apps; enabled accessibility services |
| Scam phrases in messages | Notification listener (with consent) and an on-device text classifier |
| QR "scan to receive" trap | Camera QR scan; Thehro asks "paying or receiving?" before anything else |
| Voice explanation | On-device text-to-speech |

## Who it is for

Parents and grandparents who pay by UPI, and the children who worry about them. A daughter in Bengaluru installs Thehro on her father's phone in Madurai and pairs it with hers. He uses it as his everyday "Pay" button, and she is asked to step in only when his phone shows the signs of a scam call.

## Feasibility and the prototype round (Dec 16 to 20)

- **Built in the prototype round:** a native Android app (Kotlin) on real signals, tested live on two phones (Honor, Android 13; Motorola, Android 15) and in an automated emulator run of a full scam call, SMS and payment. It reads call state through the call-screening role, SMS and WhatsApp through the notification listener, and scans QR codes with the camera or from the gallery. It holds the payment while the call is on, starts the 30-minute wait at hang-up and restarts it on a call-back. The paired trusted person sees the request on a web page, with no app needed, and gives a 6-digit release code. A stop screen appears over Google Pay, PhonePe or Paytm if they are opened during or just after an unknown call. Other users' scam reports, kept only as hashes, warn about a reported number or UPI ID.
- **Still a web prototype too:** the original browser version of the flow, kept for laptops, where the call signal comes from a labelled scenario panel.
- **Later:** the same rule offered to UPI apps and banks as a small SDK. Banks must offer a trusted person for bank transfers from 1 July 2027 under the RBI draft; Thehro brings the same idea to UPI and triggers it on the call, not only the amount.

## What is not proven yet, and how Thehro limits it

- **Other ways to pay.** Thehro holds payments made through it. A coached victim may open another app, so during and just after an unknown call Thehro puts a stop screen over UPI, net-banking and money apps (Google Pay, PhonePe, Paytm, BHIM, CRED, Amazon Pay, YONO SBI, iMobile, HDFC, Axis, Kotak, PNB ONE, bob World, Canara ai1 and others). Net banking in a browser and NEFT/RTGS from a computer are not covered. Thehro adds friction at the moment of pressure; it is not a wall. Its long-term home is inside UPI and bank apps as an SDK.
- **A chat already open on screen.** Thehro reads WhatsApp and RCS messages from their notifications, and Android shows none for a chat that is open. Plain SMS is read directly and is not affected.
- **Community warnings start empty.** They grow with users. Only a one-way hash of the number or UPI ID is stored. Reports count only from installs at least a day old, one per install, and one or two reports are shown as a hint; three or more hold a payment. This stops anyone from mass-reporting an honest number.
- **The AI never decides.** Fixed, tested rules make every decision. A small on-phone text model, trained on about 3,900 messages (a public Hinglish scam-text dataset, CC BY 4.0, plus Indian examples), adds a second opinion. Gemini, only when the person turns AI checks on, explains a message in plain words, with numbers masked. Neither can clear a warning.
- **Not yet tested with real users.** The 30-minute wait and the risk points are design choices from police advisories and published research, not yet measured in a field trial.

## Sources

- Ministry of Home Affairs data via ThePrint, 21 Feb 2026: theprint.in/india/cybercrime-saw-24-spike-in-2025-indians-lost-rs-22495-crore-mainly-in-investment-scams/2859930
- RBI discussion paper on digital payment safeguards, 9 Apr 2026, via Reuters (finance.yahoo.com) and Business Today
- RBI draft (Commercial Banks – Responsible Business Conduct) Fifth Amendment Directions, 2026: Stop Switch and Trusted Person Mechanism, via TaxGuru (26 Nov 2026) and MediaNama (24 Nov 2026)
- DoT Financial Fraud Risk Indicator (Sanchar Saathi, May 2025); PhonePe Protect using it, as reported in Nov 2026
- Google, "Android expands pilot for in-call scam protection for financial apps", 3 Dec 2025 (blog.google); TechCrunch, 20 Nov 2025
- Deccan Herald: Mumbai couple forced to stay on video call for 3 days, Rs 50.5 lakh; Scroll.in, 29 Oct 2024, on digital arrest calls
- Monzo, trusted contacts and other security tools, 28 Jul 2024 (monzo.com/blog)
- Axiom Economics for the UK Payment Systems Regulator, "Using behavioural economics to understand and prevent APP fraud", Oct 2025
- Shen et al., "It Warned Me Just at the Right Moment: Exploring LLM-based Real-time Detection of Phone Scams", arXiv 2502.03964
- FINRA Investor Education Foundation, BBB Institute and Stanford Center on Longevity, "Exposed to Scams", 2019
- Android developer documentation: Screen calls (CallScreeningService); Android 15 feature summary
- RBI Kehta Hai: fraud through UPI QR codes; NPCI UPI Circle FAQs

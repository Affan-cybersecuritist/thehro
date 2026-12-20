# Thehro prototype

Thehro holds a risky UPI payment while a suspicious call is still going on. The waiting time starts only after the call ends, and a call back from the same caller starts it again. A trusted person can release the payment early with a 6-digit code.

The `web/` folder is a mobile web app (no build step, no server code). It is live at https://affan-cybersecuritist.github.io/thehro/. It runs on any phone browser over https.

## Run it

On a laptop:

```
python3 -m http.server -d web 8080
```

Open http://localhost:8080. Use a narrow window or the browser's phone view.

On a phone, the camera needs https. Any static host works (GitHub Pages, Netlify drop, Cloudflare Pages). Upload this folder as it is. Set the link so anyone can open it before you put it in the form.

## What is real and what is simulated

| Part | In this prototype |
|---|---|
| QR scan with the camera | Real. BarcodeDetector, with jsQR as a fallback. Three sample QRs are built in for judging on a laptop. |
| Risk check with reasons | Real rules (`web/js/risk.js`), run on the phone. |
| Hold that waits for the call to end, then counts down | Real timer logic. Demo speed (60x) makes 30 minutes pass in 30 seconds. |
| Call back resets the clock | Real logic. |
| Trusted person pairing and 6-digit release code | Real. HMAC-SHA256 with a secret shared only through the pairing QR. The help link carries the payment summary, never the secret. |
| Voice explanation in English, Hindi and Tamil | Real, through the phone's own text-to-speech. Needs the language voice installed. |
| Scam message check | Real. The same logistic-regression model on character n-grams as the Android app (`web/js/scam_model.js`, built by `scripts/train_scam_model.py`). A second opinion next to the rules. |
| Hand-off to the UPI app | Real `upi://pay` link. Thehro never touches money. |
| Call type and length, screen recording, remote-access app | Simulated in the "Demo panel", because a browser cannot read these. `NATIVE-PLAN.md` lists the Android API for each one. |

## Demo script for judges (about 3 minutes)

1. **Digital arrest.** Tap "Digital arrest call". The panel shows a WhatsApp call running for 52 minutes and a scam message. Tap Scan, pick the "RBI Verification Cell" sample, answer "I am paying", keep ₹48,000. The screen turns amber: payment held. It lists the reasons and says the wait starts when the call ends.
2. **Hang up.** Set the call to "No call (hang up)". The 30-minute countdown starts. Switch to demo speed to show it running.
3. **Scammer calls back.** Set the call back to "WhatsApp call". The clock goes back to waiting. This is the part fixed timers miss.
4. **Trusted person.** Tap "See Priya's phone (demo)". Priya's view shows the payment summary. She confirms she spoke to the user and shows the code. Enter it. A wrong code is refused. The right one releases the payment to the UPI app.
5. **OLX trap.** Tap "OLX buyer with a QR", scan the "Rahul (OLX buyer)" sample, and answer "I am receiving money". Thehro blocks it: scanning a QR never receives money. The cancel screen shows 1930 and cybercrime.gov.in.
6. **Normal day.** Tap "Quiet afternoon". Pay Ravi Kirana Store ₹450. It goes straight to the UPI app with no extra step.

## Tests

```
node --test tests/*.test.mjs
```

Unit tests for the risk rules, hold length, the clock waiting, counting and resetting, UPI links, release codes, the payment record and the Hindi and Tamil text.

```
npm install --no-save jsdom
node tests/flow.smoke.mjs
```

A click-through of the guided demo, the demo steps above and the browser payment flow in a simulated browser. GitHub Actions runs both on every push.

## Not proven yet

- Hindi and Tamil lines need checking by a native speaker.
- The text model scores 77% on Indian-style messages it never saw, so it is only a second opinion next to the rules.
- The risk weights are reasoned guesses, not fitted to fraud data.
- Whether elderly users accept a 30-minute wait has not been tested with real users.

## Licences

- jsQR (Apache-2.0), `vendor/jsQR.js`
- qrcode-generator (MIT), `vendor/qrcode.mjs`
- Mukta and Mukta Malar fonts (SIL OFL 1.1), `fonts/LICENSE-mukta.txt`

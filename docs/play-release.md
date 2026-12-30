# Google Play release pack

**Status: NO-GO** until every item under "Blockers" is done.

Build: `./gradlew bundleRelease -PthehroPlay` (CI does this on every non-main branch and keeps the AAB as `thehro-play-aab`).
The Play build drops RECEIVE_SMS, the SMS receiver and the battery-exemption prompt, and never reads the SMS app's notifications. Messages get in through Share → Thehro and paste.

## Blockers (owner)
- [ ] Play Developer account and identity verification. New personal accounts must run a closed test (12 testers, 14 days) before production: check the current rule in Play Console. If it applies, 2 January 2027 is not possible.
- [ ] Put a contact email and date in `web/privacy.html`, then merge to `main` so it is public at https://affan-cybersecuritist.github.io/thehro/privacy.html
- [ ] Install the Play AAB (internal testing track) on a real phone and run a call, share-a-message, QR and release-code test. Nothing in the Play build has been run on a device.
- [ ] Declarations in Play Console: Data safety, usage access, overlay, full-screen intent, call screening.
- [ ] Screenshots from the Play build (current ones show SMS checks) and a 1024×500 feature graphic.

## Permissions
| Permission | Why | If denied |
|---|---|---|
| READ_PHONE_STATE, call-screening role | Notice a risky call and the call-back | No call-based hold |
| READ_CONTACTS | Tell saved callers from strangers | Every caller counts as unknown |
| Notification access | Check WhatsApp messages | Share or paste instead |
| Usage access + overlay | Stop screen over a UPI app | No stop screen |
| USE_FULL_SCREEN_INTENT | Urgent warning during a call | Normal notification. Play grants this by default mainly to call and alarm apps: expect to remove it if refused |
| CAMERA | QR scan | Type the UPI ID |
| POST_NOTIFICATIONS | Warnings | Warnings only in the app |
| DETECT_SCREEN_RECORDING | Hold a payment while the screen is shared | That check is skipped |

## Data safety answers (check against the privacy policy)
Collected, encrypted in transit: other user-generated content (message text for the AI check, optional); app activity (encrypted alerts, optional); user IDs (anonymous per install); phone number / UPI ID as hashes (reports); diagnostics (ML Kit).
Shared: message text goes to AI providers as service providers. No ads, no sale.
Deletion: on request by email; on-device data by clearing or uninstalling.

## Store listing
**Name:** Thehro
**Short:** Pause, check and verify before acting on a suspicious payment request.
**Full:** Thehro helps you take a moment before responding to payment pressure. It notices a risky call, checks messages you share and QR codes you scan, explains the warning signs, holds a payment started in Thehro until the call is over, and can involve a trusted person who gives a one-time code. In other UPI apps it can show a warning screen; it cannot block or reverse a payment there. It does not guarantee that every scam is detected. English, Hindi and Tamil.

**Reviewer instructions:** No login. Open the app and choose the demo to see the whole flow without a real call or payment. For a real check, share any message text to Thehro.

## Known gaps
- Encrypted alerts are not erased server-side (needs a scheduled delete in Supabase).
- Release codes do not expire on a clock; they are bound to one hold, payee and amount, and five wrong guesses lock entry.
- The hold uses the phone clock; changing the time ends it early.
- AI checks are on by default, disclosed at setup, with an off switch. A separate consent tick may be asked for.

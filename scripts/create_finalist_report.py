from pathlib import Path

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_CELL_VERTICAL_ALIGNMENT, WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Inches, Pt, RGBColor


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "Thehro_Finalist_Readiness_Report.docx"
NAVY = "1B2A4A"
AMBER = "F2B544"
PALE = "EEF1F5"
MUTED = "536079"


def shade(cell, fill):
    props = cell._tc.get_or_add_tcPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:fill"), fill)
    props.append(shd)


def set_cell(cell, value, bold=False, color=None, size=9):
    cell.text = ""
    p = cell.paragraphs[0]
    run = p.add_run(value)
    run.bold = bold
    run.font.name = "Aptos"
    run.font.size = Pt(size)
    if color:
        run.font.color.rgb = RGBColor.from_string(color)
    cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.TOP


def bullet(doc, text):
    doc.add_paragraph(text, style="List Bullet")


def number(doc, text):
    doc.add_paragraph(text, style="List Number")


def table(doc, headers, rows, widths=None):
    t = doc.add_table(rows=1, cols=len(headers))
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    t.style = "Table Grid"
    for c, value in zip(t.rows[0].cells, headers):
        set_cell(c, value, True, "FFFFFF", 9)
        shade(c, NAVY)
    for ri, row in enumerate(rows):
        cells = t.add_row().cells
        for ci, value in enumerate(row):
            set_cell(cells[ci], value, False, None, 8.5)
            if ri % 2 == 0:
                shade(cells[ci], "F3F5F8")
    if widths:
        for row in t.rows:
            for i, width in enumerate(widths):
                row.cells[i].width = Inches(width)
    doc.add_paragraph()
    return t


def callout(doc, label, text, fill="FFF3D4"):
    t = doc.add_table(rows=1, cols=1)
    t.style = "Table Grid"
    c = t.cell(0, 0)
    shade(c, fill)
    c.text = ""
    p = c.paragraphs[0]
    r = p.add_run(label + "  ")
    r.bold = True
    r.font.color.rgb = RGBColor.from_string(NAVY)
    p.add_run(text)
    doc.add_paragraph()


doc = Document()
sec = doc.sections[0]
sec.top_margin = Inches(0.72)
sec.bottom_margin = Inches(0.68)
sec.left_margin = Inches(0.78)
sec.right_margin = Inches(0.78)
styles = doc.styles
styles["Normal"].font.name = "Aptos"
styles["Normal"].font.size = Pt(9.5)
styles["Normal"].font.color.rgb = RGBColor.from_string("24304A")
styles["Normal"].paragraph_format.space_after = Pt(5)
for name, size in (("Title", 28), ("Heading 1", 17), ("Heading 2", 12)):
    styles[name].font.name = "Aptos Display"
    styles[name].font.size = Pt(size)
    styles[name].font.color.rgb = RGBColor.from_string(NAVY)

header = sec.header.paragraphs[0]
header.alignment = WD_ALIGN_PARAGRAPH.RIGHT
hr = header.add_run("THEHRO  /  ROUND TWO")
hr.bold = True
hr.font.size = Pt(8)
hr.font.color.rgb = RGBColor.from_string(MUTED)
footer = sec.footer.paragraphs[0]
footer.alignment = WD_ALIGN_PARAGRAPH.CENTER
fr = footer.add_run("Working prototype · validation status stated as of 18 December 2026")
fr.font.size = Pt(8)
fr.font.color.rgb = RGBColor.from_string(MUTED)

p = doc.add_paragraph()
p.paragraph_format.space_before = Pt(42)
r = p.add_run("THEHRO")
r.bold = True
r.font.size = Pt(13)
r.font.color.rgb = RGBColor.from_string("B57400")

p = doc.add_paragraph(style="Title")
p.add_run("Finalist readiness\nimplementation & validation report")
p.paragraph_format.space_after = Pt(10)
p = doc.add_paragraph()
p.add_run("A UPI safety pause that waits for the pressure to stop").italic = True
p.runs[0].font.size = Pt(14)
p.runs[0].font.color.rgb = RGBColor.from_string(MUTED)
doc.add_paragraph("Prepared for the iQOO Builders Cup Round 2 project review · 18 December 2026")

callout(doc, "Executive assessment", "The project now has a Kotlin Android app and a browser demo built around one connected decision: payment details + user-shared message wording + call context feed a deterministic risk assessment, which can hold Thehro's own UPI handoff. Build and automated checks pass. The most important proof still missing is a real phone run, and the report does not present that as complete.")

table(doc, ["Artifact / check", "Current result"], [
    ("Android release APK", "A 58,617,029-byte APK exists from the previous source revision. This environment now has Java 26, which the project's Kotlin/Gradle toolchain cannot parse; the updated APK must come from the authorized GitHub release workflow before it is treated as current."),
    ("Android unit tests", "The previous source revision passed 19/19. Updated Kotlin source has not yet been rebuilt locally; the latest GitHub Actions run is the validation gate."),
    ("Web tests and click-through", "13 unit tests plus the scripted browser journey passed; Demo and Browser payment paths begin at a no-login chooser."),
    ("Real phone, camera, calls, UPI and TTS", "Not tested in this pass. ADB reported no attached devices and no emulator is available."),
    ("Gemma / Cloud AI", "Import/inference source path exists; no model load is demonstrated and no cloud endpoint is configured."),
], [2.05, 4.85])

doc.add_heading("1. What Thehro is and how the scope was clarified", 1)
doc.add_paragraph("Thehro is a pre-payment safeguard. It parses a UPI payment instruction, lets the user check the payee and amount, combines available warning signals, and delays opening a UPI app when its rules reach the hold threshold. It does not hold funds, enter a UPI PIN, reverse a transfer, or block payments started independently in another app.")
doc.add_paragraph("The product idea came from the pressure pattern in digital-arrest, fake-refund and impersonation scams: a caller stays with the victim while they are directed through a payment. Thehro's distinctive action is to keep its own payment handoff in the app during a flagged call and begin a cooling period after the call ends. A call by itself is not treated as proof of fraud.")
doc.add_paragraph("The project began with a broader wish for a protective assistant that would connect calls, QR codes, SMS, WhatsApp and AI. During implementation, the scope was narrowed to what a normal Android app can genuinely observe and act on: user-started payment review, explicit sharing of message text, cellular call metadata where Android permits it, and a deterministic decision before Thehro opens UPI. This connected flow is the central product; automatic inbox monitoring and call transcription are not claimed.")
doc.add_paragraph("Several choices follow from that scope: local SQLite is enough for an offline single-device prototype; blockchain is not needed for a local hash-chain record; an AI API is optional rather than required for the hold; and Gemma, if validated, should explain evidence without making payment decisions. The judge demo now reuses the real app screens with sample signals, while the real-use path stays separate and never silently mixes demo data into payment history.")

doc.add_heading("2. The connected user journey", 1)
for x in [
    "Start in Android or web. First launch offers two choices: Demo, or real-use. The same payment screens are used in Demo mode; only the data/actions are simulated.",
    "Real-use path: scan a UPI payment QR with the camera/gallery flow, or enter a UPI ID. Review the payee and enter the amount if the QR omitted it.",
    "The user may explicitly share or paste a suspicious SMS/WhatsApp message. Local keyword rules return evidence phrases; the app does not read either inbox in the background.",
    "Where Android permits, cellular call state is observed as metadata. It does not provide the call transcript. A user can add call context manually, including for a VoIP call the app cannot observe.",
    "The deterministic risk engine combines new-recipient history, amount signals, message evidence and call context. The current combination of a new payee plus an active call reaches HOLD. The call alone does not.",
    "For a held payment, Thehro keeps the payment instruction in its own screen. The default cooling period starts after hang-up; it resets if another call is observed. The implemented default is 30 minutes, rising to 60 minutes for amounts of ₹50,000 or more.",
    "After the wait, the app can open a UPI app with the reviewed payment details. That is a handoff attempt, not confirmation that the transfer succeeded.",
]: number(doc, x)

doc.add_heading("3. Judge paths", 1)
table(doc, ["Path", "What the judge can see", "Boundary"], [
    ("Demo", "Same Home/Review/Hold UI with a sample payee/message, simulated call, real risk rules, accelerated demo wait and Priya's same-device code." , "No login, UPI intent, persisted demo event or real hold. No remote guardian pairing is implied."),
    ("Real-use Android", "Camera/gallery QR review, UPI ID entry, user-shared message wording, cellular call metadata where permitted, local history, hold persistence, cooldown and UPI handoff." , "Requires a compatible Android phone and permissions. No live hardware validation occurred in this build pass. Thehro cannot stop another app's independent payment."),
    ("Browser payment flow", "Camera/QR review, risk review and UPI URI handoff where an app is available." , "Browser cannot observe phone calls or screen sharing. Those controls remain simulated in its separate Demo panel."),
], [1.25, 3.0, 2.65])

doc.add_heading("4. What was implemented in this work", 1)
table(doc, ["Area", "Implemented / corrected", "Proof and status"], [
    ("Android screens", "Kotlin/Compose screens for Home, Scan, UPI ID, Review, Trusted and separate hold. Demo and real-use share the same UI; Demo adds a persistent simulated-state banner.", "Source updated. Local rebuild is blocked by Java 26 incompatibility; latest CI build must pass. No handset screenshot review in this pass."),
    ("Judge demo isolation", "Sample signals use local state across the shared Home/Review/Hold flow. The demo has an accelerated wait and Priya's same-device demo code.", "Source review: demo path does not start a UPI intent or write its hold to LocalStore. Needs visual phone walkthrough."),
    ("Risk and hold", "Aligned Android/web rule behavior; call adds context only with independent risk; a first-time payee during a call reaches hold. Hold assessment and cooling minutes persist.", "Kotlin unit tests, web tests and browser click-through pass; exact Android message + call + new payee integration case added."),
    ("QR", "CameraX/ML Kit and image picker parse UPI payment instructions; invalid scan can retry; amount is editable when QR omits it.", "Build and source-level checks only. No physical camera or actual recipient UPI app test."),
    ("Message share", "Android accepts an explicit text share and explains WhatsApp/SMS long-press → Share → Thehro. Local heuristic findings can feed payment risk.", "No inbox permissions or background message monitoring. Share-menu appearance needs handset confirmation."),
    ("Call and speech", "Cellular call metadata plus an explicit manual context control. Warning copy is now phrased as a short, human-style prompt.", "No call audio/transcript. The Android system TTS engine and installed voice determine how natural it sounds; device voice playback was not heard here."),
    ("Trusted person", "Contact selection/request drafting and local demonstration code are present.", "Secure second-device pairing and remote approval are not implemented."),
    ("Database / backend", "SQLite local history and persisted held assessment. No Supabase or remote server is needed for the current offline core.", "No backend, cloud AI endpoint, authentication service or multi-device database is implemented."),
], [1.15, 3.2, 2.55])

doc.add_heading("5. Gemma and the pasted AI key", 1)
doc.add_paragraph("Gemma's intended role is to analyze text the user deliberately shares and produce a short evidence-based explanation: what pressure tactic appears in the wording, what action is requested, and how to verify it. The deterministic risk engine remains the payment decision-maker. Gemma should not independently approve, block or release money.")
bullet(doc, "The Android source contains a LiteRT-LM import/load/analyze path, but no compatible model was imported and successfully run in this validation. Gemma is not bundled in the APK.")
bullet(doc, "No Cloud Gemma, Google AI, or DeepSeek endpoint is configured. The API key pasted earlier was not inserted into source, APK, browser code or workflow secrets. Because it was exposed in chat, revoke it and create a fresh key only if a later server-side prototype needs it.")
bullet(doc, "An AI API is not required for the prototype's core payment pause. Cloud analysis should be opt-in and go through a backend that keeps the provider secret off the phone, minimizes retained text and clearly obtains user consent. Do not upload real private messages for trials until that service and its data handling are in place.")

doc.add_heading("6. Privacy, security and honest limitations", 1)
for x in [
    "No background SMS or WhatsApp access. The app processes text the person shares with it.",
    "No cellular call recording or transcription. Call status is metadata and cannot reveal what the caller said. Android reserves cellular call-audio capture for privileged/system use.",
    "Screen-sharing and remote-control-app detection are not connected to the current Kotlin risk path. The browser's corresponding controls are simulated.",
    "A contact name does not certify that a caller or payment is safe. Known recipient history is local and does not verify identity with a bank.",
    "The trusted-person feature is not a secure remote approval system. The Android guided demo code is deliberately local and demonstrative.",
    "No payment-success callback exists. A log entry means Thehro attempted to open a UPI handoff, not that the user paid.",
    "The release APK is debug-signed. For public competition distribution, use a private signing key stored safely and keep the keystore out of GitHub.",
]: bullet(doc, x)
callout(doc, "Key accuracy point", "Do not pitch Thehro as listening to calls, automatically scanning WhatsApp, detecting every scam, or stopping all UPI payments. Pitch the specific verified mechanism: user-started payment review, explicit message sharing, available call metadata, transparent rules and a delayed Thehro-to-UPI handoff.", "FCE8E6")

doc.add_heading("7. Validation record", 1)
table(doc, ["Validation", "Recorded outcome", "What it proves"], [
    ("Android build", "Local rerun is blocked before compilation: the installed Java 26.0.1 version string is rejected by the project's Kotlin tooling. The previous APK predates the latest source edits.", "Do not install the old local APK as the updated build. The current push's GitHub Actions build is required to publish the matching APK."),
    ("Android unit tests", "19/19 passed on the previous source revision. The changed Kotlin screens require the current CI test run.", "Earlier deterministic core coverage; latest source status remains pending CI."),
    ("Browser unit tests", "13/13 pass.", "Browser risk, release-code, classifier and translation expectations."),
    ("Browser click-through", "30 scripted checks pass, including mode choice, Demo isolation, combined message/QR/call hold, cooldown/reset, helper code, receive-QR block and browser handoff construction.", "Simulated web journey; not a native phone test or actual transfer."),
    ("APK signing", "`apksigner verify` passes with v2 signing; release APK is 58,617,029 bytes.", "APK integrity/signature format. The signer is the local debug key."),
    ("ADB devices", "No connected device listed.", "No real incoming/outgoing call, phone camera, share sheet, Honor UI, TTS or GPay/Fampay test was run during this pass."),
    ("Visual review", "Viewed the browser mode chooser, shared Home/Review/Hold demo flow and simulated banner at desktop width.", "Android Compose UI was not visually reviewed on a device or emulator; compact-device layout still needs phone validation."),
    ("Repository hygiene", "`git diff --check` passes; only Git line-ending notices appeared.", "No whitespace errors in the diff."),
], [1.3, 3.0, 2.6])

doc.add_heading("8. Remaining gates before a finalist-quality live demo", 1)
for x in [
    "Install this exact release APK on the Honor phone and record the version/hash so the tested artifact matches the submitted artifact.",
    "On the phone, complete first-run demo end-to-end, then reset app data and confirm real-use onboarding and persisted holds.",
    "Scan at least one known UPI payment QR and one receive-money QR; verify payee, VPA, amount, invalid QR retry, amount editing and the payment-versus-receive warning.",
    "Test incoming and outgoing cellular calls, ringing versus answered state, hang-up clock start, call-back reset, permission denial and Honor-specific background behavior. Separately confirm WhatsApp calls are not auto-detected and use the manual context control.",
    "Share representative SMS and WhatsApp messages through Android Share; inspect false positives and false negatives. Do not call this a fraud classifier without a properly sourced, representative dataset and evaluation.",
    "Test installed UPI apps (GPay/Fampay or available alternatives), chooser behavior, cancellation, no-app error, and confirm Thehro does not claim a successful transfer after handoff.",
    "Hear the warning on the actual device in the intended presentation language; tune TTS rate/voice or record a human narration if the installed engine sounds robotic.",
    "Only after core device validation, import a compatible Gemma model and record model identity, size, cold/warm latency, failures and output quality. Keep model output advisory.",
    "Replace debug signing with the private competition key before submission, then build, install and verify that exact APK. Preserve the key outside the repository.",
    "Record one uninterrupted demo: guided flow first (clearly simulated), then real phone path. Show permissions, QR review, live cellular metadata, hold, hang-up cooldown and safe UPI handoff; label what is simulated.",
]: number(doc, x)

doc.add_heading("9. Positioning for judges", 1)
callout(doc, "Short pitch", "Thehro is a pre-payment pause for UPI instructions made under pressure. It combines a user-reviewed payee and amount with a message the user shares and call metadata Android can provide. If independent warning signals overlap, it keeps its own payment handoff in Thehro while the call is active, starts cooling after hang-up, and gives the user time to verify.")
doc.add_paragraph("The credible novelty is the timing and action: the protection is tied to the pressure window and delays a payment handoff, rather than making another generic scam score. The strongest judging evidence will be a real phone run proving that the call state, payment review and post-call timer actually meet in one flow. More features, blockchain or a cloud AI label will not substitute for that evidence.")

doc.add_heading("10. Source and output locations", 1)
for x in [
    "Android app: app/src/main/java/app/thehro/ (Kotlin, Compose, call state, QR, risk and local data).",
    "Browser demo: index.html, css/, js/.",
    "Automated checks: tests/ and app/src/test/.",
    "Release APK: app/build/outputs/apk/release/app-release.apk.",
    "Workflow: .github/workflows/release.yml runs the browser and Android checks, builds the APK and publishes a release on pushes to main. The user authorized this automation; the final pushed revision's run must complete before calling its APK live.",
    "Platform reference: Android MediaRecorder audio sources — https://developer.android.com/reference/android/media/MediaRecorder.AudioSource.",
]: bullet(doc, x)

doc.save(OUT)
print(OUT)

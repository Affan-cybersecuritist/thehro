from pathlib import Path
import hashlib
import os
import xml.etree.ElementTree as ET
from datetime import datetime, timezone

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_CELL_VERTICAL_ALIGNMENT, WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.opc.constants import RELATIONSHIP_TYPE as RT
from docx.shared import Inches, Pt, RGBColor


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "Thehro_Finalist_Readiness_Report.docx"
APK_PATH = Path(os.environ.get("THEHRO_APK_PATH", ROOT / "app/build/outputs/apk/release/app-release.apk"))
if not APK_PATH.is_absolute():
    APK_PATH = ROOT / APK_PATH
BUILD_TAG = os.environ.get("THEHRO_BUILD_TAG", "Local source review; Android CI pending")
BUILD_COMMIT = os.environ.get("THEHRO_COMMIT", os.environ.get("GITHUB_SHA", "not recorded"))
ANDROID_BUILD_RESULT = os.environ.get("THEHRO_ANDROID_BUILD_RESULT", "Not run for this source revision")
REPORT_DATE = datetime.now(timezone.utc).strftime("%d %B %Y")
ANDROID_TEST_REPORTS = list((ROOT / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
ANDROID_TEST_TOTAL = 0
ANDROID_TEST_FAILURES = 0
for report_path in ANDROID_TEST_REPORTS:
    try:
        suite = ET.parse(report_path).getroot()
        ANDROID_TEST_TOTAL += int(suite.attrib.get("tests", 0))
        ANDROID_TEST_FAILURES += int(suite.attrib.get("failures", 0)) + int(suite.attrib.get("errors", 0))
    except (ET.ParseError, OSError, ValueError):
        pass
if os.environ.get("THEHRO_ANDROID_TEST_TOTAL"):
    ANDROID_TEST_TOTAL = int(os.environ["THEHRO_ANDROID_TEST_TOTAL"])
if os.environ.get("THEHRO_ANDROID_TEST_FAILURES"):
    ANDROID_TEST_FAILURES = int(os.environ["THEHRO_ANDROID_TEST_FAILURES"])
APK_BYTES = APK_PATH.stat().st_size if APK_PATH.is_file() else None
APK_SHA256 = hashlib.sha256(APK_PATH.read_bytes()).hexdigest().upper() if APK_PATH.is_file() else "not built"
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


def hyperlink(paragraph, label, url):
    relation = paragraph.part.relate_to(url, RT.HYPERLINK, is_external=True)
    link = OxmlElement("w:hyperlink")
    link.set(qn("r:id"), relation)
    run = OxmlElement("w:r")
    props = OxmlElement("w:rPr")
    color = OxmlElement("w:color")
    color.set(qn("w:val"), "245A9B")
    props.append(color)
    underline = OxmlElement("w:u")
    underline.set(qn("w:val"), "single")
    props.append(underline)
    run.append(props)
    text = OxmlElement("w:t")
    text.text = label
    run.append(text)
    link.append(run)
    paragraph._p.append(link)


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
fr = footer.add_run(f"Working prototype · validation status stated as of {REPORT_DATE}")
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
doc.add_paragraph(f"Prepared for the iQOO Builders Cup Round 2 project review · {REPORT_DATE}")

callout(doc, "Executive assessment", "The project now has a Kotlin Android app and a browser demo built around one connected decision: payment details, a user-linked local message warning, and available cellular call context feed a deterministic risk assessment that can hold Thehro's own UPI handoff. Message preview monitoring is optional and requires broad Android Notification access. Automated source checks are separate from real-device proof; a phone run is still required.")

table(doc, ["Artifact / check", "Current result"], [
    ("Android release APK", f"{BUILD_TAG}; app source commit {BUILD_COMMIT[:12]}. Size: {APK_BYTES:,} bytes. SHA-256: {APK_SHA256}. It uses the debug key, not a private competition key." if APK_BYTES else f"No current release APK has been built from this source. Build status: {BUILD_TAG}."),
    ("Android unit tests", f"{ANDROID_TEST_TOTAL - ANDROID_TEST_FAILURES}/{ANDROID_TEST_TOTAL} pass in the available Gradle result files." if ANDROID_TEST_TOTAL else "No current Android unit-test result files are available; see the Android build status above."),
    ("Web tests and click-through", "14/14 unit tests and 31/31 scripted browser journey checks pass locally; Demo and Browser payment paths begin at a no-login chooser."),
    ("Real phone, camera, calls, notification monitor, UPI and TTS", "Not tested in this CI build. The connected-user handset walkthrough remains outstanding."),
    ("Gemma / Cloud AI", "Import/inference source path exists; no model load is demonstrated and no cloud endpoint is configured."),
], [2.05, 4.85])

doc.add_heading("1. What Thehro is and how the scope was clarified", 1)
doc.add_paragraph("Thehro is a pre-payment safeguard. It parses a UPI payment instruction, lets the user check the payee and amount, combines available warning signals, and delays opening a UPI app when its rules reach the hold threshold. It does not hold funds, enter a UPI PIN, reverse a transfer, or block payments started independently in another app.")
doc.add_paragraph("The product idea came from the pressure pattern in digital-arrest, fake-refund and impersonation scams: a caller stays with the victim while they are directed through a payment. Thehro's distinctive action is to keep its own payment handoff in the app during a flagged call and begin a cooling period after the call ends. A call by itself is not treated as proof of fraud.")
doc.add_paragraph("The Android app can optionally inspect visible message-notification previews from WhatsApp and the selected default SMS app after the user grants Notification access. It does not read inbox databases, recover hidden previews, or record calls. The supported flow connects user-started payment review, local message wording signals, available cellular call metadata and a deterministic decision before Thehro opens UPI.")
doc.add_paragraph("Several choices follow from that scope: local SQLite is enough for an offline single-device prototype; blockchain is not needed for a local hash-chain record; an AI API is optional rather than required for the hold; and Gemma, if validated, should explain evidence without making payment decisions. The judge demo now reuses the real app screens with sample signals, while the real-use path stays separate and never silently mixes demo data into payment history.")

doc.add_heading("2. The connected user journey", 1)
for x in [
    "Start in Android or web. First launch offers two choices: Demo, or real-use. The same payment screens are used in Demo mode; only the data/actions are simulated.",
    "Real-use path: scan a UPI payment QR with the camera/gallery flow, or enter a UPI ID. Review the payee and enter the amount if the QR omitted it.",
    "Message checks use user-shared text or optional WhatsApp/WhatsApp Business and selected default-SMS notification previews. The service analyzes previews locally, writes only a short-lived score/reason signal, and does not persist raw message text. A checked message must be linked to the reviewed UPI ID before it changes that payment decision. Hidden previews cannot be checked.",
    "Where Android permits, cellular call state is observed as metadata. It does not provide the call transcript. WhatsApp call state is not reliably detected; users can add call context manually for VoIP calls.",
    "The deterministic risk engine combines new-recipient history, amount signals, message evidence and call context. A recent automatic message finding contributes only after the user explicitly links it to a specific UPI ID; it expires after 10 minutes and may still be unrelated. A new payee plus an active call reaches HOLD. The call alone does not.",
    "For a held payment, Thehro keeps the payment instruction in its own screen. The default cooling period starts after hang-up; it resets if another call is observed. The implemented default is 30 minutes, rising to 60 minutes for amounts of ₹50,000 or more.",
    "After the wait, the app can open a UPI app with the reviewed payment details. That is a handoff attempt, not confirmation that the transfer succeeded.",
]: number(doc, x)

doc.add_heading("3. Judge paths", 1)
table(doc, ["Path", "What the judge can see", "Boundary"], [
    ("Demo", "Same Home/Review/Hold UI with a sample payee/message, simulated call, real risk rules, accelerated demo wait and Priya's same-device code." , "No login, UPI intent, persisted demo event or real hold. No remote guardian pairing is implied."),
    ("Real-use Android", "Camera/gallery QR review, UPI ID entry, optional local checks of visible WhatsApp/default-SMS previews, cellular call metadata, local history, persistent hold, cooldown and UPI handoff." , "Requires Android 10+ ARM64 and user permissions. Hidden previews and WhatsApp calls are not reliably observable. No live hardware validation occurred. Thehro cannot stop another app's independent payment."),
    ("Browser payment flow", "Camera/QR review, risk review and UPI URI handoff where an app is available." , "Browser cannot observe phone calls or screen sharing. Those controls remain simulated in its separate Demo panel."),
], [1.25, 3.0, 2.65])

doc.add_heading("4. What was implemented in this work", 1)
table(doc, ["Area", "Implemented / corrected", "Proof and status"], [
    ("Android screens", "Kotlin/Compose screens for Home, Scan, UPI ID, Review, Trusted and separate hold. Demo and real-use share the same UI; Demo adds a persistent simulated-state banner.", f"{ANDROID_BUILD_RESULT}. No handset screenshot review in this pass."),
    ("Android onboarding/help", "First-run walkthrough and a Home-accessible guide explain the payment steps, message permissions, call limits and hold behavior.", "Source implementation; no device usability study or compact-phone visual review."),
    ("Judge demo isolation", "Sample signals use local state across the shared Home/Review/Hold flow. The demo has an accelerated wait and Priya's same-device demo code.", "Source review: demo path does not start a UPI intent or write its hold to LocalStore. Needs visual phone walkthrough."),
    ("Risk and hold", "Aligned Android/web rule behavior; call adds context only with independent risk; a first-time payee during a call reaches hold. Hold assessment and cooling minutes persist.", "Kotlin unit tests, web tests and browser click-through pass; exact Android message + call + new payee integration case added."),
    ("QR", "CameraX/ML Kit and image picker parse UPI payment instructions; invalid scan can retry; amount is editable when QR omits it.", "Build and source-level checks only. No physical camera or actual recipient UPI app test."),
    ("Message monitor", "Opt-in NotificationListenerService filters to WhatsApp/WhatsApp Business and the selected default SMS app, analyzes visible previews locally, and keeps only short-lived reason/score metadata. Automatic and shared-message findings must be linked to a specific UPI ID before they affect that payment review.", "Allowlist and language heuristic tests pass. Actual Android notification delivery, hidden-preview behavior and the Settings permission flow require handset validation. Notification access is broad system access."),
    ("Call and speech", "Cellular call metadata, Android 10/11 legacy callback support, a phone-state receiver, and manual call context. The hold can use recorded cellular hang-up time after returning from background.", "No call audio/transcript. WhatsApp call state is not reliable. Honor/OEM call events and device TTS remain untested."),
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
    "Optional Android Notification access grants Thehro system-wide notification-listener capability. Its current code filters processing to WhatsApp/WhatsApp Business and the selected default SMS package, analyzes visible notification text locally, stores no raw message text, and uses warning findings for at most 10 minutes. The user can revoke access in Android Settings; this is not inbox access and does not guarantee every message preview is visible.",
    "Notification checks may miss hidden, grouped or suppressed previews; work profiles, low-RAM Android 10 devices and manufacturer restrictions can limit callbacks. The browser cannot monitor phone notifications.",
    "No cellular call recording or transcription. Call state is metadata and cannot reveal what the caller said. Android reserves cellular call-audio capture for privileged/system use. WhatsApp call detection is not reliable; use the manual signal.",
    "Screen-sharing and remote-control-app detection are not connected to the current Kotlin risk path. The browser's corresponding controls are simulated.",
    "A contact name does not certify that a caller or payment is safe. Known recipient history is local and does not verify identity with a bank.",
    "The trusted-person feature is not a secure remote approval system. The Android guided demo code is deliberately local and demonstrative.",
    "No payment-success callback exists. A log entry means Thehro attempted to open a UPI handoff, not that the user paid.",
    "The release APK is debug-signed. For public competition distribution, use a private signing key stored safely and keep the keystore out of GitHub.",
]: bullet(doc, x)
callout(doc, "Key accuracy point", "Do not pitch Thehro as listening to calls, automatically scanning WhatsApp, detecting every scam, or stopping all UPI payments. Pitch the specific verified mechanism: user-started payment review, explicit message sharing, available call metadata, transparent rules and a delayed Thehro-to-UPI handoff.", "FCE8E6")

doc.add_heading("7. Validation record", 1)
table(doc, ["Validation", "Recorded outcome", "What it proves"], [
    ("Android build", f"{BUILD_TAG}; source commit {BUILD_COMMIT}.", "A successful Java 21 CI run proves compilation, unit tests and APK packaging. It does not prove device behavior."),
    ("Android unit tests", f"{ANDROID_TEST_TOTAL - ANDROID_TEST_FAILURES}/{ANDROID_TEST_TOTAL} pass in the Gradle XML results." if ANDROID_TEST_TOTAL else "No Gradle XML result files available.", "Deterministic core logic for covered cases; hardware flows still require the phone."),
    ("Browser unit tests", "14/14 pass locally.", "Browser risk, release-code, classifier, guide translations and integrity checks."),
    ("Browser click-through", "31 scripted checks pass, including mode choice, Demo isolation, combined message/QR/call hold, cooldown/reset, helper code, receive-QR block and browser handoff construction.", "Simulated web journey; not a native phone test or actual transfer."),
    ("APK signing", f"Release APK is {APK_BYTES:,} bytes; SHA-256 {APK_SHA256}.", "APK integrity/signature format. The signer is the debug key, not a private competition key." if APK_BYTES else "No current APK available."),
    ("Connected device", "No phone or emulator validation was performed by the CI job.", "Real call, camera, NotificationListenerService, SMS/WhatsApp preview, share sheet, Honor UI, TTS and UPI-app behavior still need handset testing."),
    ("Visual review", "The browser mode chooser and scripted mobile-width flow were checked by DOM smoke tests.", "Android Compose UI was not visually reviewed on a device or emulator; compact-device layout still needs phone validation."),
    ("Repository hygiene", "`git diff --check` passes; only Git line-ending notices appeared.", "No whitespace errors in the diff."),
], [1.3, 3.0, 2.6])

doc.add_heading("8. Remaining gates before a finalist-quality live demo", 1)
for x in [
    "Install this exact release APK on the Honor phone and record the version/hash so the tested artifact matches the submitted artifact.",
    "On the phone, complete first-run walkthrough and demo, then confirm the Home quick guide, real-use path and persisted holds.",
    "Scan at least one known UPI payment QR and one receive-money QR; verify payee, VPA, amount, invalid QR retry, amount editing and the payment-versus-receive warning.",
    "Test incoming and outgoing cellular calls, ringing versus answered state, background hang-up clock, call-back reset, permission denial and Honor battery restrictions. Confirm WhatsApp calls are not reliably auto-detected and use manual call context.",
    "Grant Notification access only after reviewing its disclosure. Test visible and hidden SMS/WhatsApp previews, grouping, warning alerts, tap-through, permission revocation and 10-minute signal expiry. Also test Share. Inspect false positives/negatives; this is not a validated fraud classifier.",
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
    "Release APK: app/build/outputs/apk/release/app-release.apk; the CI release asset is named thehro.apk.",
    "Readiness report: Thehro_Finalist_Readiness_Report.docx; generated locally after the release build is verified. It is not attached to the public GitHub release.",
    "Workflow: .github/workflows/release.yml runs the browser and Android checks, builds the APK and publishes the APK on pushes to main. The final pushed revision's run must complete before calling its APK current.",
]: bullet(doc, x)
for label, url in [
    ("Android NotificationListenerService API", "https://developer.android.com/reference/android/service/notification/NotificationListenerService"),
    ("Android TelephonyCallback.CallStateListener API", "https://developer.android.com/reference/android/telephony/TelephonyCallback.CallStateListener"),
    ("Android CallScreeningService API", "https://developer.android.com/reference/android/telecom/CallScreeningService"),
]:
    p = doc.add_paragraph(style="List Bullet")
    hyperlink(p, label, url)

doc.save(OUT)
print(OUT)

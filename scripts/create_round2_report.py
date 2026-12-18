from docx import Document
from docx.shared import Inches, Pt, RGBColor
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_TABLE_ALIGNMENT, WD_CELL_VERTICAL_ALIGNMENT
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from pathlib import Path

OUT = Path(__file__).resolve().parents[1] / "Thehro_Round2_Project_Report.docx"

def shade(cell, fill):
    tcPr = cell._tc.get_or_add_tcPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:fill"), fill)
    tcPr.append(shd)

def cell_text(cell, text, bold=False, color=None):
    cell.text = ""
    run = cell.paragraphs[0].add_run(text)
    run.bold = bold
    if color:
        run.font.color.rgb = RGBColor(*color)
    cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.TOP

def bullet(doc, text):
    p = doc.add_paragraph(style="List Bullet")
    p.add_run(text)

def number(doc, text):
    p = doc.add_paragraph(style="List Number")
    p.add_run(text)

def link(paragraph, label, url):
    rel = paragraph.part.relate_to(url, "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink", is_external=True)
    hyperlink = OxmlElement("w:hyperlink")
    hyperlink.set(qn("r:id"), rel)
    run = OxmlElement("w:r")
    props = OxmlElement("w:rPr")
    color = OxmlElement("w:color"); color.set(qn("w:val"), "0563C1"); props.append(color)
    underline = OxmlElement("w:u"); underline.set(qn("w:val"), "single"); props.append(underline)
    run.append(props)
    text = OxmlElement("w:t"); text.text = label; run.append(text); hyperlink.append(run)
    paragraph._p.append(hyperlink)

doc = Document()
section = doc.sections[0]
section.top_margin = Inches(.8); section.bottom_margin = Inches(.8)
section.left_margin = Inches(.85); section.right_margin = Inches(.85)
for name in ["Normal", "Body Text"]:
    doc.styles[name].font.name = "Times New Roman"
    doc.styles[name].font.size = Pt(11)
doc.styles["Title"].font.name = "Times New Roman"
doc.styles["Title"].font.size = Pt(19)
for name, size in [("Heading 1", 15), ("Heading 2", 12)]:
    doc.styles[name].font.name = "Times New Roman"
    doc.styles[name].font.size = Pt(size)

title = doc.add_paragraph(style="Title"); title.alignment = WD_ALIGN_PARAGRAPH.CENTER
title.add_run("Thehro Round 2 Project Report")
sub = doc.add_paragraph(); sub.alignment = WD_ALIGN_PARAGRAPH.CENTER
sub.add_run("Implementation record, validation status, and finalist plan\n18 December 2026").italic = True

p = doc.add_paragraph(); p.add_run("Executive decision. ").bold = True
p.add_run("Thehro is a privacy-first Android safety layer that delays the hand-off of a risky UPI payment while a suspicious call is active. The finalist UI and release build are in place and the APK has been installed and launched on the connected Honor phone. Gemma, real-call/QR behavior, and second-device proof remain the final evidence gates.")

doc.add_heading("1. What Thehro does", 1)
doc.add_paragraph("Thehro does not hold money and does not replace a UPI app. It holds the payment instruction on the phone, explains the risk, and opens the chosen UPI app only after safety conditions are met.")
for item in [
    "Accepts a UPI link, a scanned UPI QR, or an explicit user payment request.",
    "Accepts suspicious text through Android Share or manual entry.",
    "Combines payment, payee, amount, message, and call-context signals.",
    "Holds high-risk payment instructions while the call context is active.",
    "Starts adaptive cooling after hang-up and resets if the caller returns.",
    "Supports a trusted-person release-code flow.",
    "Uses Gemma as optional local evidence and explanation, never as the sole authority.",
]: bullet(doc, item)

doc.add_heading("2. Why it can stand out", 1)
doc.add_paragraph("The novelty is not another scam classifier. Thehro changes the payment action at the moment social pressure is happening. A call alone is not proof of fraud; a hold happens when multiple signals combine, and the user receives time plus a human verification path.")
p = doc.add_paragraph(); p.add_run("Core pitch: ").bold = True; p.add_run("Scam detectors warn people. Thehro gives them time to think before their money leaves.")

doc.add_heading("3. Completed implementation", 1)
table = doc.add_table(rows=1, cols=3); table.style = "Table Grid"; table.alignment = WD_TABLE_ALIGNMENT.CENTER
for c, text in zip(table.rows[0].cells, ["Area", "Result", "Proof/status"]):
    cell_text(c, text, True, (255, 255, 255)); shade(c, "365F91")
rows = [
    ("Android", "Kotlin, Compose, ARM64 release variant", "Local release build passes; installed and launched on Honor"),
    ("UPI and QR", "upi:// parsing, UPI hand-off, CameraX and ML Kit QR", "Build passes; physical camera pending"),
    ("Risk and hold", "Deterministic multi-signal engine and persisted state", "Android and web tests pass"),
    ("Adaptive protection", "30 minutes for high risk, 60 minutes for very high risk", "Implemented and unit-tested"),
    ("Explainability", "Protection timeline and visible risk reasons", "Implemented in protection screen"),
    ("Shared text", "Android Share target populates scam-message input", "Implemented and built"),
    ("Gemma", "LiteRT-LM, GPU attempt, CPU fallback, background loading", "Code compiles; model/device pending"),
    ("Model setup", "File picker imports .litertlm into private storage", "Implemented; device pending"),
    ("Security", "Keystore-encrypted guardian secret; backup disabled; HMAC release code", "Code implemented; device audit pending"),
    ("Automation", "Push to main tests, builds, and publishes APK", "GitHub Actions configured"),
]
for row in rows:
    cells = table.add_row().cells
    for i, text in enumerate(row): cell_text(cells[i], text)

doc.add_heading("4. Validation status", 1)
for item in [
    "Web tests: 13 passing, including risk rules, hold timing, release codes, text model, language strings, and record integrity.",
    "Android unit tests: passing.",
    "Android debug and release builds: passing locally with JDK 21 and the installed SDK.",
    "Diff check: clean.",
    "Honor phone connected over adb; release APK installed and launched; final Home screen visually checked.",
    "No Gemma model was present locally, so real latency and quality are not measured.",
]: bullet(doc, item)

doc.add_heading("5. Remaining work", 1)
remaining = [
    ("Phone", "Connect Android hardware, install APK, grant permissions, and verify adb."),
    ("Gemma", "Download an approved .litertlm model, import it, and measure first-load and repeat latency."),
    ("Calls and QR", "Test real calls, QR camera behavior, callback reset, and OEM-specific failures."),
    ("Guardian", "The Android flow shares a summary and verifies locally. A genuine second-device pairing boundary still needs implementation and proof."),
    ("UI", "Finalist Home, Review, Hold, and Trusted person screens implemented; run complete interaction review on the target phone."),
    ("Measurements", "Record false positives, false negatives, latency, memory, temperature, and battery impact."),
    ("Signing", "Replace the debug key with a private competition key stored outside the repository and configured as GitHub secrets."),
    ("Video", "Record and review one uninterrupted end-to-end demo."),
]
table = doc.add_table(rows=1, cols=2); table.style = "Table Grid"; table.alignment = WD_TABLE_ALIGNMENT.CENTER
for c, text in zip(table.rows[0].cells, ["Remaining item", "Required proof"]):
    cell_text(c, text, True, (255, 255, 255)); shade(c, "365F91")
for a, b in remaining:
    cells = table.add_row().cells; cell_text(cells[0], a); cell_text(cells[1], b)

doc.add_heading("6. Two-phone test plan", 1)
doc.add_paragraph("Phone A runs Thehro. Phone B is first the caller and then the trusted person. Use fake UPI data and do not complete a real payment.")
for step in [
    "Install the latest debug APK on Phone A.",
    "Import the approved .litertlm model and wait for Gemma ready.",
    "Share a controlled scam-text sample from Notes or a messaging app into Thehro.",
    "Load a fake UPI payment or test QR and confirm payee, amount, and reasons.",
    "Call Phone A from Phone B and confirm the call signal appears.",
    "Hold the payment, end the call, and confirm adaptive cooling starts.",
    "Call back and confirm the hold resets; end the call again.",
    "Use Phone B as the trusted person and test wrong-code refusal and correct-code release.",
    "Force-close and reopen Thehro during the hold; confirm state persistence.",
]: number(doc, step)

doc.add_heading("7. How Gemma and call detection work", 1)
doc.add_paragraph("Gemma is not an always-on listener. The user explicitly shares text or enters it. Gemma runs locally and returns evidence such as scam type, pressure tactics, requested action, confidence, and a short explanation. The deterministic engine combines that evidence with payment and call signals.")
doc.add_paragraph("A call alone cannot define a scam. The correct claim is that an active call increases risk when it coincides with payment pressure, a new payee, an unusual amount, or suspicious text. Automatic SMS or WhatsApp surveillance is intentionally out of scope; explicit Share gives consent and avoids invasive permissions.")

doc.add_heading("8. Security", 1)
for item in [
    "Thehro never reads a UPI PIN and never controls user funds.",
    "Gemma can run locally without API credits or network access.",
    "Guardian secret is encrypted with Android Keystore before SQLite storage.",
    "Android backup is disabled for local hold data.",
    "Release code is HMAC-derived and bound to request and payment details.",
    "Permissions are limited to phone state, camera, and call-screening role for the prototype.",
    "Final judge build must use a private signing identity, not the debug key.",
]: bullet(doc, item)

doc.add_heading("9. Final demo", 1)
doc.add_paragraph("The final video should show one uninterrupted story, not a feature tour:")
for step in [
    "Share a digital-arrest message into Thehro.",
    "Scan a QR showing a new payee and large amount.",
    "Show the evidence timeline and protected state.",
    "Use the second phone to call; Thehro holds the payment.",
    "End the call; cooling starts. Call back; protection resets.",
    "Trusted person reviews the summary and approves release.",
    "Thehro opens the normal UPI app without touching the PIN.",
]: number(doc, step)

doc.add_heading("10. Finalist checklist", 1)
for item in [
    "Phone connected and tested", "Gemma imported and latency measured", "QR tested on physical camera",
    "Call state and callback tested", "Hold survives force-close and reboot", "Second-device guardian demonstrated",
    "False-positive results recorded", "Private signing key configured", "Latest release verified",
    "Final video reviewed end to end", "Five submission links checked",
]: bullet(doc, "[ ] " + item)

doc.add_heading("11. Source links", 1)
for label, url in [
    ("Repository", "https://github.com/Affan-cybersecuritist/thehro"),
    ("Releases", "https://github.com/Affan-cybersecuritist/thehro/releases"),
    ("Google AI Edge LiteRT", "https://developers.google.com/edge/litert/genai/overview"),
    ("LiteRT-LM Android guidance", "https://github.com/google-ai-edge/litert-samples/blob/main/skills/android/litert-lm/SKILL.md"),
    ("Android CallScreeningService", "https://developer.android.com/reference/android/telecom/CallScreeningService"),
]:
    p = doc.add_paragraph(); p.add_run(label + ": "); link(p, url, url)

footer = section.footer.paragraphs[0]; footer.alignment = WD_ALIGN_PARAGRAPH.CENTER
footer.add_run("Thehro Round 2 working report")
doc.save(OUT)
print(OUT)

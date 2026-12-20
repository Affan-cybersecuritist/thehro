package app.thehro.core

/** What Thehro knows about who sent a message, gathered on the phone (contacts) and from community reports. */
data class SenderFacts(
    val name: String,
    /** In the user's contacts, and the user lets Thehro trust contacts. */
    val savedContact: Boolean = false,
    /** Thehro users who reported this number as a scam; 0 when unknown or offline. */
    val reports: Int = 0,
    /** In the address book, but saved or first seen less than a week ago. */
    val newContact: Boolean = false,
    /** In the address book even if not trusted (the "Trust my saved contacts" switch is Off and not picked). */
    val inContacts: Boolean = false,
)

/** Words alone are not proof: the same sentence means different things from a friend, a bank's registered ID or a stranger. */
object SenderCheck {
    /** Findings that explain the sender rather than warn; they never count as a warning sign. */
    const val NOTE = "Sender: "

    // TRAI DLT headers: two letters, a dash, the brand or a 6-digit id, and an optional -P/-S/-T/-G type, e.g. AX-HDFCBK-S.
    private val businessHeader = Regex("^[A-Z]{2}-[A-Z0-9]{3,9}(-[PSTG])?$", RegexOption.IGNORE_CASE)
    private val orgClaim = Regex("\\b(?:bank|sbi|hdfc|icici|axis|kotak|paytm|phonepe|gpay|google pay|rbi|kyc|aadhaar|pan card|income tax|electricity|bijli|bses|tneb|customs|courier|fedex|dhl|blue ?dart|india post|police|cbi|trai|telecom|customer care)\\b|बैंक|पुलिस|बिजली|வங்கி|காவல்|மின்சார", RegexOption.IGNORE_CASE)
    private val shortLink = Regex("\\b(?:bit\\.ly|tinyurl\\.com|cutt\\.ly|is\\.gd|t\\.ly|rb\\.gy|shorturl\\.at|tiny\\.cc|ow\\.ly|s\\.id)/", RegexOption.IGNORE_CASE)
    private val dangerousLink = Regex("\\.apk\\b|https?://\\d{1,3}(?:\\.\\d{1,3}){3}", RegexOption.IGNORE_CASE)

    fun isBusiness(sender: String) = businessHeader.matches(sender.trim())
    private fun digits(sender: String) = sender.filter(Char::isDigit)
    fun isForeign(sender: String) = sender.trim().let { (it.startsWith("+") && !it.startsWith("+91")) || it.startsWith("00") }
    fun isPersonalNumber(sender: String) = !isBusiness(sender) && sender.none(Char::isLetter) && digits(sender).length >= 10

    /** What a hacked friend's account would ask for: secrets, control of the phone, money to a new UPI ID, a dangerous link. */
    private fun asksForSomethingDangerous(check: MessageCheck, text: String, upiIdCounts: Boolean = true) =
        (upiIdCounts && check.vpas.isNotEmpty()) || dangerousLink.containsMatchIn(text) || check.findings.any {
            it.startsWith("A request for an OTP") || it.startsWith("A request for remote") || it.contains("blackmail")
        }

    fun apply(check: MessageCheck, sender: SenderFacts, text: String): MessageCheck {
        val name = sender.name.trim()
        var score = check.score
        val findings = check.findings.toMutableList()
        if (dangerousLink.containsMatchIn(text) && findings.none { it.startsWith("A link that installs") })
            findings += "A link that installs an app or hides where it goes"
        if (Reports.confirmed(sender.reports)) {
            findings += "${sender.reports} Thehro users reported this number as a scam"
            score = maxOf(score, .8)
        } else if (Reports.hint(sender.reports)) {
            findings += "${sender.reports} Thehro user${if (sender.reports == 1) "" else "s"} reported this number. A few reports can be a mistake or a prank, so check before you trust it."
            score = maxOf(score, .5)
        }
        if (dangerousLink.containsMatchIn(text)) score = maxOf(score, .8)
        when {
            Reports.confirmed(sender.reports) -> Unit
            sender.savedContact -> when {
                // Friends share UPI IDs to split bills: from a contact that alone means "check", not "alert".
                // ...but a UPI ID with pressure (hurry, secrecy, police) is how a taken-over account asks; bill-splitting friends don't.
                asksForSomethingDangerous(check, text, upiIdCounts = false) || (check.vpas.isNotEmpty() &&
                    check.findings.any { it.startsWith("Urgency") || it.startsWith("Secrecy") || it.startsWith("A claim of police") }) -> {
                    findings += "$name is in your contacts, but this asks for something a scammer would. Accounts get hacked: call $name on the number you know first."
                    score = maxOf(score, .65)
                }
                findings.any { it.startsWith("A request to move money") } || check.vpas.isNotEmpty() -> {
                    findings += "$NOTE$name is in your contacts. If they ask for money, check with a call before paying."
                    score = minOf(score, .5)
                }
                else -> {
                    if (findings.isNotEmpty()) findings += "$NOTE$name is in your contacts and this doesn't ask for an OTP, a PIN, screen sharing, money to a UPI ID or a risky link, so Thehro doesn't warn."
                    score = minOf(score, .2)
                }
            }
            isBusiness(name) -> if (!asksForSomethingDangerous(check, text) && findings.none { it.startsWith("A request") }) {
                if (findings.isNotEmpty()) findings += "$NOTE$name is a registered business sender, verified by the phone company."
                score = minOf(score, .3)
            }
            else -> {
                if (sender.newContact && findings.warnings().isNotEmpty()) {
                    findings += "Saved to your contacts only this week. Scammers ask people to save their number so their messages look safe."
                    score = maxOf(score, .65)
                }
                if (isPersonalNumber(name) && orgClaim.containsMatchIn(text)) {
                    findings += "Claims to be a bank, office or company, but comes from a personal number. Real ones send SMS from registered names like AX-HDFCBK."
                    score = maxOf(score, .7)
                }
                if (shortLink.containsMatchIn(text)) {
                    findings += "A shortened link from a number you haven't saved"
                    score = maxOf(score, if (score >= .35) .7 else .5)
                }
                if (isForeign(name) && check.findings.isNotEmpty()) {
                    findings += "Sent from a foreign number"
                    score = maxOf(score, .65)
                }
                // Saved but not chosen: scam-like wording alone is a "check", not an alert; a concrete dangerous ask still alerts.
                if (sender.inContacts && !sender.newContact && score < .8 && !asksForSomethingDangerous(check, text) && findings.none { it.startsWith("A request") || it.startsWith("Claims to be") }) {
                    if (findings.warnings().isNotEmpty()) findings += "$NOTE$name is in your contacts. The wording looks like scam messages, but it doesn't ask for an OTP, a PIN, money, screen sharing or an app install."
                    score = minOf(score, .5)
                }
            }
        }
        return MessageCheck(score, findings.distinct(), check.vpas)
    }
}

/** Findings that are warning signs, without the notes that explain the sender. */
fun List<String>.warnings() = filterNot { it.startsWith(SenderCheck.NOTE) }

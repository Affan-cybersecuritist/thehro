package app.thehro.core

import java.time.Instant
import kotlin.math.max

data class Payment(val vpa: String, val name: String, val amount: Double, val note: String = "")
// savedContact: true/false when Android identified the caller, null when unknown to Thehro.
// reports: Thehro users who reported the caller's number; recentCalls: times this unsaved number called in the last hour.
// outgoing: the user dialled (Android gives no number for that); trust: who the caller is to the user, when Thehro knows.
data class CallSignal(val kind: Kind, val startedAt: Long? = null, val savedContact: Boolean? = null, val international: Boolean = false,
                      val reports: Int = 0, val recentCalls: Int = 0, val outgoing: Boolean = false, val trust: CallerTrust = CallerTrust.UNKNOWN,
                      val label: String? = null) {
    enum class Kind { NONE, RINGING, UNKNOWN, INTERNET, MANUAL }
}
/** TRUSTED: a person the user picked in Thehro. SAVED: in contacts for more than a week. UNKNOWN: anything else, including a contact saved this week. */
enum class CallerTrust { UNKNOWN, SAVED, TRUSTED }

/** A call that ended a short while ago. Scammers hang up, send the UPI ID or QR, and say "pay before I call back". */
data class RecentCall(val endedAt: Long, val minutes: Long, val trust: CallerTrust = CallerTrust.UNKNOWN, val savedContact: Boolean? = null,
                      val reports: Int = 0, val international: Boolean = false, val label: String? = null)
data class PhoneSignals(
    val call: CallSignal = CallSignal(CallSignal.Kind.NONE),
    val screenRecorded: Boolean = false,
    val remoteApp: String? = null,
    val messageScore: Double = 0.0,
    val messageFindings: List<String> = emptyList(),
    /** One-tap answers during a live call: "asks-pay", "authority", "stay-on". */
    val callAnswers: Set<String> = emptySet(),
    /** When the monitored warning message arrived, to link it with a live call. */
    val messageAt: Long? = null,
    /** UPI IDs that appeared inside warning messages. */
    val messageVpas: Set<String> = emptySet(),
    val qrFromImage: Boolean = false,
    /** Different Thehro users who reported this UPI ID as a scam (Supabase), 0 when offline. */
    val communityReports: Int = 0,
    /** The UPI ID contains the number of an unknown caller from the last hour. */
    val payeeIsCaller: Boolean = false,
    /** The last call, when it ended within RECENT_CALL_MINUTES and no call is live now. */
    val recentCall: RecentCall? = null,
    /** A warning message (or the UPI ID being paid) came from the number that called. */
    val messageFromCaller: Boolean = false,
)
data class PaymentHistory(val vpa: String, val amount: Double, val name: String = "")
data class RiskReason(val id: String, val points: Int, val text: String)
data class RiskAssessment(val level: Level, val score: Int, val reasons: List<RiskReason>, val holdMinutes: Int)
enum class Level { CLEAR, CHECK, HOLD, BLOCK }

object RiskEngine {
    /** How long after hang-up a call still counts for a payment. */
    const val RECENT_CALL_MINUTES = 30
    private const val CHECK = 15
    // A first-time payee during an active call reaches 45 points (15 + 30),
    // which pauses the handoff for review/cooling. This is precautionary,
    // not a claim that the call or recipient is fraudulent.
    private const val HOLD = 45

    private val receiveTrap = Regex("\\b(?:receive|refund|cash\\s*back|prize|reward|lottery|winning|claim|bonus)\\b", RegexOption.IGNORE_CASE)

    fun assess(payment: Payment, phone: PhoneSignals, history: List<PaymentHistory>, now: Long = System.currentTimeMillis()): RiskAssessment {
        if (!payment.amount.isFinite() || payment.amount <= 0.0 || !isVpa(payment.vpa)) return RiskAssessment(Level.BLOCK, 100, listOf(RiskReason("invalid", 100, "The payment details are not valid.")), 0)
        val reasons = mutableListOf<RiskReason>()
        fun add(id: String, points: Int, text: String) { reasons += RiskReason(id, points, text) }
        val known = history.any { it.vpa.equals(payment.vpa, ignoreCase = true) }
        val sortedAmounts = history.map { it.amount }.filter { it > 0 }.sorted()
        val usual = if (sortedAmounts.isEmpty()) 0.0 else {
            val middle = sortedAmounts.size / 2
            if (sortedAmounts.size % 2 == 1) sortedAmounts[middle] else (sortedAmounts[middle - 1] + sortedAmounts[middle]) / 2.0
        }
        val unusualAmount = usual > 0 && payment.amount >= usual * 3 && payment.amount >= 2000
        val highAmount = payment.amount >= 10000
        val messageWarning = phone.messageScore >= .3
        val impersonation = impersonationWord.containsMatchIn("${payment.name} ${payment.vpa.substringBefore('@')}")
        val vpaFromMessage = phone.messageVpas.any { it.equals(payment.vpa.trim(), ignoreCase = true) }
        val callActive = phone.call.kind == CallSignal.Kind.UNKNOWN || phone.call.kind == CallSignal.Kind.INTERNET || phone.call.kind == CallSignal.Kind.MANUAL
        val recent = phone.recentCall?.takeIf { !callActive && now - it.endedAt in 0..RECENT_CALL_MINUTES * 60_000L }
        // What the user said about the caller still counts right after hang-up: the scammer's ask doesn't end with the call.
        val answers = if (callActive || recent != null) phone.callAnswers else emptySet()
        if (!known) add("new-payee", 15, "You haven't paid this UPI ID through Thehro before.")
        val handle = payment.vpa.trim().substringAfter('@').lowercase()
        if (!known && UpiHandles.isLookAlike(handle)) add("lookalike-handle", 15, "\"@$handle\" is not a real UPI handle: it is one letter off a real one or made up to sound like a bank or an official service. Real UPI IDs end in plain handles like @ybl, @okaxis, @paytm or @oksbi; check the ID with the person before paying.")
        val lookalike = if (known) null else history.firstOrNull { swapped(it, payment) }
        if (lookalike != null) add("qr-swap", 35, "This looks like ${lookalike.name.ifBlank { lookalike.vpa }}, who you paid before at ${lookalike.vpa}, but the money would go to ${payment.vpa}. Scammers paste their own QR sticker over a shop's real one. Ask the person to read out their UPI ID before you pay.")
        if (unusualAmount) add("big-amount", 15, "This is much more than you usually send.")
        if (highAmount) add("over-10k", 10, "It is above Rs 10,000.")
        if (impersonation) add("impersonation", 25, "The payee name or UPI ID sounds official (RBI, police, KYC, customer care, refund, lottery). Banks, government and real support desks never collect money through a personal UPI ID.")
        if (vpaFromMessage) add("vpa-in-message", 20, "This UPI ID was sent to you in a message that looks like a scam.")
        if (phone.communityReports >= 3) add("community", 40, "${phone.communityReports} Thehro users reported this UPI ID as a scam.")
        else if (phone.communityReports > 0) add("community", 20, "${phone.communityReports} Thehro user${if (phone.communityReports == 1) "" else "s"} reported this UPI ID as a scam. A few reports can be a mistake; check before paying.")
        // "Scan to receive your refund/prize": a UPI payment can only send money, never receive it.
        if (receiveTrap.containsMatchIn(payment.note)) add("receive-trap", 35, "This payment says it is a refund, prize or money for you. Scanning a QR and entering your PIN only ever sends money away.")
        if (phone.payeeIsCaller) add("payee-is-caller", 30, "This UPI ID belongs to the unknown number that called you. Paying someone because a stranger asked on a call is how most UPI scams work.")
        if (phone.qrFromImage && !known) add("qr-image", 5, "This QR came from a saved image or screenshot, often forwarded by someone else.")
        if (phone.screenRecorded) add("screen", 30, "Your screen is being shared or recorded.")
        phone.remoteApp?.let { add("remote", 20, "$it can let another person see or control your screen.") }
        // Rule findings read as "shows: X"; the AI's finding is already a full sentence.
        val rules = phone.messageFindings.warnings().filterNot { it.startsWith("Thehro's AI: ") }.take(2).joinToString("; ")
        val ai = phone.messageFindings.firstOrNull { it.startsWith("Thehro's AI: ") }?.removePrefix("Thehro's AI: ")
        fun messageReason(fallback: String) = when {
            rules.isNotBlank() -> "A message you got shows: ${rules.trimEnd('.')}."
            ai != null -> "Thehro's AI checked a message you got: ${ai.trimEnd('.')}."
            else -> fallback
        }
        if (phone.messageScore >= .8) add("scam-words", 25, messageReason("A message you got looks like a scam."))
        else if (phone.messageScore >= .65) add("odd-words", 10, messageReason("A message you got has something worth a second look."))
        else if (phone.messageScore >= .3) add("message-caution", 5, messageReason("A message you got has something worth a second look."))
        if ("asks-pay" in answers) add("caller-asks-pay", 25, "You said the caller is asking you to make this payment.")
        if ("authority" in answers) add("caller-authority", 25, "You said the caller claims to be police, a bank, RBI or another authority.")
        if ("stay-on" in answers) add("caller-stay-on", 20, "You said the caller told you not to hang up or tell anyone.")
        // A call is context, never proof of fraud. Count it only when another
        // payment or message signal already warrants caution.
        val hasIndependentRisk = !known || unusualAmount || highAmount || messageWarning || phone.screenRecorded || phone.remoteApp != null ||
            impersonation || vpaFromMessage || answers.isNotEmpty() || phone.communityReports > 0 || phone.payeeIsCaller ||
            (callActive && Reports.confirmed(phone.call.reports)) || (recent != null && Reports.confirmed(recent.reports))
        if ((callActive || recent != null) && hasIndependentRisk && phone.messageFromCaller)
            add("message-from-caller", 20, "The message with this payment came from the number that called you. Call, then message, then pay is how most UPI scams run.")
        if (recent != null && hasIndependentRisk && recent.trust != CallerTrust.TRUSTED) {
            val ago = max(0, (now - recent.endedAt) / 60_000)
            val who = when { recent.trust == CallerTrust.SAVED -> recent.label ?: "A saved contact"; recent.savedContact == true -> "A number saved only recently"; else -> "A number you haven't saved" }
            val whenText = if (ago < 1) "just now" else "$ago minute${if (ago == 1L) "" else "s"} ago"
            if (Reports.confirmed(recent.reports)) add("call-reported", 35, "${recent.reports} Thehro users reported the number that called you $whenText as a scam.")
            add(if (recent.trust == CallerTrust.SAVED) "recent-call-saved" else "recent-call", if (recent.trust == CallerTrust.SAVED) 10 else 25,
                "$who called you $whenText. Scammers often hang up, send a UPI ID or QR, and say pay before they call back.")
            if (recent.minutes >= 10) add("call-long", 10, "That call lasted ${recent.minutes} minutes.")
            if (recent.international) add("call-international", 10, "That call was from an international number.")
        }
        if (callActive && hasIndependentRisk) {
            if (Reports.confirmed(phone.call.reports)) add("call-reported", 35, "${phone.call.reports} Thehro users reported the number you're on a call with as a scam.")
            else if (Reports.hint(phone.call.reports)) add("call-reported-few", 10, "${phone.call.reports} Thehro user${if (phone.call.reports == 1) "" else "s"} reported the number you're on a call with. A few reports can be a mistake or a prank, so this alone doesn't hold your payment.")
            if (phone.call.recentCalls >= 2) add("call-repeat", 10, "This number has called you ${phone.call.recentCalls} times in the last hour. Scammers keep calling back to keep up the pressure.")
            when (phone.call.trust) {
                CallerTrust.TRUSTED -> add("call-trusted", 10, "You're on a call with ${phone.call.label ?: "someone you trust"}, who you picked in Thehro. If they are the one asking for this payment, make sure it's really them.")
                CallerTrust.SAVED -> add("call-saved", 20, "You're on a call with ${phone.call.label ?: "a saved contact"} while paying someone with warning signs. Accounts and SIMs get hijacked, so check before paying.")
                CallerTrust.UNKNOWN -> add("call-context", 30, "You're on a call while paying someone with warning signs. A call alone isn't a scam, but scammers keep people on the phone while they pay.")
            }
            if (phone.call.international) add("call-international", 10, "The call is from an international number.")
            val start = phone.call.startedAt
            if (messageWarning && start != null && phone.messageAt != null && phone.messageAt >= start - 5 * 60_000)
                add("message-during-call", 15, "A warning message arrived around the time of this call. Scammers often send fake notices while they keep you on the line.")
            if (phone.call.savedContact == false) add("call-unknown", 10, "The caller's number is not saved in your contacts.")
            val minutes = callMinutes(phone.call, now)
            if (minutes >= 10) add("call-long", 10, "This call has lasted $minutes minutes.")
            if (minutes >= 30) add("call-very-long", 10, "That's a very long call to be paying during.")
        }
        val score = max(0, reasons.sumOf { it.points }).coerceAtMost(100)
        val level = when { score >= HOLD -> Level.HOLD; score >= CHECK -> Level.CHECK; else -> Level.CLEAR }
        // Escalate the cooling period with the evidence, rather than imposing one
        // arbitrary wait on every user. Very high-risk payments require a full hour.
        val coolingMinutes = when {
            level != Level.HOLD -> 0
            payment.amount >= 50_000 || reasons.any { it.id == "call-reported" } -> 60
            else -> 30
        }
        return RiskAssessment(level, score, reasons, coolingMinutes)
    }

    /** Swapped-QR check: same payee name, or a UPI ID one or two letters away from one you have paid. */
    fun swapped(before: PaymentHistory, now: Payment): Boolean {
        val a = before.vpa.lowercase(); val b = now.vpa.trim().lowercase()
        if (a == b) return false
        val name = before.name.trim()
        if (name.isNotEmpty() && !name.equals(before.vpa, true) && name.equals(now.name.trim(), true)) return true
        return a.substringBefore("@").length >= 6 && editDistance(a, b) <= 2
    }

    private fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    // shortcut: substring match can hit rare innocent names (e.g. "herbie"), upgrade to a payee allowlist if it misfires.
    private val impersonationWord = Regex("rbi|reserve ?bank|police|cbi|customs|cyber ?cell|narcotic|income ?tax|refund|kyc|court|digital ?arrest|govt|government|customer ?care|help ?desk|helpline|support ?team|kbc|lottery|courier|fedex|electricity ?(?:board|office)|army|trai|sbi ?(?:care|support|kyc)", RegexOption.IGNORE_CASE)

    fun callMinutes(call: CallSignal, now: Long): Long = if (call.kind == CallSignal.Kind.NONE || call.startedAt == null) 0 else max(0, (now - call.startedAt) / 60_000)
    /** A held payment keeps the reasons written during the call; once the call ends they must speak of it in the past. */
    fun afterHangUp(reason: RiskReason): RiskReason {
        val id = when (reason.id) { "call-trusted", "call-saved" -> "recent-call-saved"; "call-context" -> "recent-call"; else -> reason.id }
        val text = listOf("You're on a call" to "You were on a call", "you're on a call" to "you were on a call", "If they are the one" to "If they were the one",
            "This call has lasted" to "That call lasted", "The call is from" to "That call was from").fold(reason.text) { t, (now, past) -> t.replace(now, past) }
        return reason.copy(id = id, text = text)
    }

    fun isVpa(value: String): Boolean = Regex("^[a-z0-9._-]{2,256}@[a-z][a-z0-9.-]{1,63}$", RegexOption.IGNORE_CASE).matches(value.trim())
}

/** UPI handles of real apps and banks (the part after @). Anything else may be a typo or an ID made to look official. */
/** Anyone can install Thehro and report a number, so one report is a hint, never proof. */
object Reports {
    /** Distinct Thehro users before a report holds payments or raises a full alert. */
    const val CONFIRMED = 3
    fun confirmed(n: Int) = n >= CONFIRMED
    fun hint(n: Int) = n in 1 until CONFIRMED
}

object UpiHandles {
    private val known = (
        "ybl ibl axl okaxis okhdfcbank okicici oksbi okbizaxis okbizicici okbizsbi okbizhdfcbank paytm ptyes ptaxis pthdfc ptsbi pz apl yapl rapl upi " +
        "sbi icici hdfcbank hdfcbankjd payzapp axisbank axisb kotak kmbl idfcbank idfcfirst indus yesbank yesbankltd yesg waaxis wahdfcbank wasbi waicici " +
        "jupiteraxis fbl federal freecharge mobikwik ikwik airtel airtelpaymentsbank jio jiopay abfspay barodampay cnrb pnb unionbank uboi unionbankofindia " +
        "centralbank cbin boi bandhan aubank dbs citi citigold hsbc sc rbl dlb equitas timecosmos tapicici naviaxis slice superyes ratn pingpay kbl iob " +
        "indianbank idbi idbibank ucobank psb mahb utbi cmsidfc kvb tjsb sib csbpay cub dcb esaf ujjivan suryoday finobank fino nsdl postbank ippb " +
        "kaypay amazonpay apay cred axisbiz okpay groww shriramhdfcbank niyoicici fam mairtel tmb bom vijb allbank corp syndicate obc andb"
        ).split(' ').filter { it.isNotBlank() }.toSet()
    fun isKnown(handle: String) = handle.trim().lowercase() in known

    // Scam handles borrow a bank or app name, or official-sounding words, to look real (@sbirefund, @paytmhelp, @rbi-kyc).
    private val brand = Regex("sbi|hdfc|icici|axis|kotak|paytm|phonepe|gpay|googlepay|bhim|npci|rbi|yesbank|airtel|jio|amazon|canara|baroda|pnb")
    private val official = Regex("refund|kyc|support|help|care|service|official|verify|reward|cashback|prize|lottery|gov|police|cbi|customs|court|claim|bonus|secure")
    /** Not a real handle and dressed up to look like one: that is a warning sign. A handle Thehro simply doesn't know is not. */
    fun isLookAlike(handle: String): Boolean {
        val h = handle.trim().lowercase()
        return !isKnown(h) && (brand.containsMatchIn(h) || official.containsMatchIn(h) || oneOffKnown(h))
    }

    // A swapped QR sticker passes a glance when its handle is one letter off a real one: @okaxls, @oksbl, @ybi.
    private fun oneOffKnown(h: String) = h.length >= 3 && known.any { it.length >= 3 && oneEdit(h, it) }

    /** True when a and b differ by exactly one inserted, deleted or changed character. */
    private fun oneEdit(a: String, b: String): Boolean {
        if (a == b || kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0; var j = 0; var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++edits > 1) return false
            when { a.length > b.length -> i++; a.length < b.length -> j++; else -> { i++; j++ } }
        }
        return edits + (a.length - i) + (b.length - j) == 1
    }
}

sealed interface HoldState {
    data object OnCall : HoldState
    data class Cooling(val endsAt: Long) : HoldState
    data object Releasable : HoldState
    data object Released : HoldState
    data object Cancelled : HoldState
}

object HoldMachine {
    /** A call back restarts the wait, but not the user's own call to someone (Android shows no number for that) and not a call
     *  with the trusted person they picked: those are exactly the calls Thehro asks them to make. */
    fun resetsWait(call: CallSignal): Boolean = when (call.kind) {
        CallSignal.Kind.UNKNOWN -> !call.outgoing && call.trust != CallerTrust.TRUSTED
        CallSignal.Kind.INTERNET, CallSignal.Kind.MANUAL -> call.trust != CallerTrust.TRUSTED
        else -> false
    }
    fun onCall(state: HoldState): HoldState = when (state) {
        is HoldState.Cooling, HoldState.OnCall -> HoldState.OnCall
        HoldState.Releasable -> HoldState.OnCall
        else -> state
    }
    fun onCallEnded(state: HoldState, now: Long, minutes: Int): HoldState = if (state == HoldState.OnCall) HoldState.Cooling(now + minutes * 60_000L) else state
    fun tick(state: HoldState, now: Long): HoldState = if (state is HoldState.Cooling && now >= state.endsAt) HoldState.Releasable else state
}

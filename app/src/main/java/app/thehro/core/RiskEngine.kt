package app.thehro.core

import java.time.Instant
import kotlin.math.max

data class Payment(val vpa: String, val name: String, val amount: Double, val note: String = "")
data class CallSignal(val kind: Kind, val startedAt: Long? = null) {
    enum class Kind { NONE, UNKNOWN, INTERNET }
}
data class PhoneSignals(
    val call: CallSignal = CallSignal(CallSignal.Kind.NONE),
    val screenRecorded: Boolean = false,
    val remoteApp: String? = null,
    val messageScore: Double = 0.0
)
data class PaymentHistory(val vpa: String, val amount: Double)
data class RiskReason(val id: String, val points: Int, val text: String)
data class RiskAssessment(val level: Level, val score: Int, val reasons: List<RiskReason>, val holdMinutes: Int)
enum class Level { CLEAR, CHECK, HOLD, BLOCK }

object RiskEngine {
    private const val CHECK = 30
    private const val HOLD = 60

    fun assess(payment: Payment, phone: PhoneSignals, history: List<PaymentHistory>, now: Long = System.currentTimeMillis()): RiskAssessment {
        if (payment.amount <= 0.0 || !isVpa(payment.vpa)) return RiskAssessment(Level.BLOCK, 100, listOf(RiskReason("invalid", 100, "The payment details are not valid.")), 0)
        val reasons = mutableListOf<RiskReason>()
        fun add(id: String, points: Int, text: String) { reasons += RiskReason(id, points, text) }
        if (phone.call.kind == CallSignal.Kind.UNKNOWN) add("call-unknown", 30, "You are on a call with a number not in your contacts.")
        if (phone.call.kind == CallSignal.Kind.INTERNET) add("call-internet", 25, "An internet call appears to be active.")
        val minutes = callMinutes(phone.call, now)
        if (phone.call.kind != CallSignal.Kind.NONE && minutes >= 10) add("call-long", 15, "The call has continued for $minutes minutes.")
        if (phone.call.kind != CallSignal.Kind.NONE && minutes >= 30) add("call-very-long", 10, "Scam callers often keep people on the line for a long time.")
        if (phone.screenRecorded) add("screen", 30, "Your screen is being shared or recorded.")
        phone.remoteApp?.let { add("remote", 20, "$it can let another person see or control your screen.") }
        val known = history.any { it.vpa.equals(payment.vpa, ignoreCase = true) }
        if (!known) add("new-payee", 15, "You have never paid this UPI ID before.")
        val usual = history.map { it.amount }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
        if (usual > 0 && payment.amount >= usual * 3 && payment.amount >= 2000) add("big-amount", 15, "This is much more than you usually send.")
        if (payment.amount >= 10000) add("over-10k", 10, "It is above Rs 10,000.")
        if (phone.messageScore >= .8) add("scam-words", 25, "The shared message contains common scam pressure tactics.")
        else if (phone.messageScore >= .65) add("odd-words", 10, "The shared message contains some scam-like wording.")
        val score = max(0, reasons.sumOf { it.points })
        val level = when { score >= HOLD -> Level.HOLD; score >= CHECK -> Level.CHECK; else -> Level.CLEAR }
        // Escalate the cooling period with the evidence, rather than imposing one
        // arbitrary wait on every user. Very high-risk payments require a full hour.
        val coolingMinutes = when {
            level != Level.HOLD -> 0
            score >= 90 -> 60
            else -> 30
        }
        return RiskAssessment(level, score, reasons, coolingMinutes)
    }

    fun callMinutes(call: CallSignal, now: Long): Long = if (call.kind == CallSignal.Kind.NONE || call.startedAt == null) 0 else max(0, (now - call.startedAt) / 60_000)
    fun isVpa(value: String): Boolean = Regex("^[a-z0-9._-]{2,256}@[a-z][a-z0-9.-]{1,63}$", RegexOption.IGNORE_CASE).matches(value.trim())
}

sealed interface HoldState {
    data object OnCall : HoldState
    data class Cooling(val endsAt: Long) : HoldState
    data object Releasable : HoldState
    data object Released : HoldState
    data object Cancelled : HoldState
}

object HoldMachine {
    fun onCall(state: HoldState): HoldState = when (state) {
        is HoldState.Cooling, HoldState.OnCall -> HoldState.OnCall
        else -> state
    }
    fun onCallEnded(state: HoldState, now: Long, minutes: Int): HoldState = if (state == HoldState.OnCall) HoldState.Cooling(now + minutes * 60_000L) else state
    fun tick(state: HoldState, now: Long): HoldState = if (state is HoldState.Cooling && now >= state.endsAt) HoldState.Releasable else state
}

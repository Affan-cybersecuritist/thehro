package app.thehro.core

/**
 * One call and everything that followed it: the SMS from the same number, a QR or payment link, a UPI app opened, the payment.
 * Each piece alone looks normal; together they are the scam. Pure rules: data/CallStoryStore keeps them on the phone.
 */
object CallStory {
    enum class Kind { CALL, SMS_FROM_CALLER, SCAM_MESSAGE, QR, PAY_LINK, UPI_APP, ANSWER, PAYMENT_HELD, PAYMENT_CHECKED, PAYMENT_STOPPED }

    data class Event(val at: Long, val kind: Kind, val detail: String = "")

    data class Story(
        val id: Long,
        val startedAt: Long,
        val endedAt: Long?,
        val callerLabel: String?,
        val callerKey: String?,
        val trust: CallerTrust,
        val reports: Int,
        val internet: Boolean,
        val events: List<Event>,
    )

    /** How long after the call a message, QR or payment still belongs to it (the scammer hangs up and says "pay before I call back"). */
    const val LINK_MINUTES = RiskEngine.RECENT_CALL_MINUTES

    fun active(s: Story, now: Long): Boolean = s.endedAt == null || now - s.endedAt in 0..LINK_MINUTES * 60_000L

    /** Points for each linked step. The caller alone is a little; each thing that came out of the call adds to it. */
    fun points(k: Kind): Int = when (k) {
        Kind.CALL -> 0
        Kind.SMS_FROM_CALLER -> 25
        Kind.SCAM_MESSAGE -> 20
        Kind.QR -> 15
        Kind.PAY_LINK -> 15
        Kind.UPI_APP -> 15
        Kind.ANSWER -> 15
        Kind.PAYMENT_HELD -> 10
        Kind.PAYMENT_CHECKED -> 5
        Kind.PAYMENT_STOPPED -> 0
    }

    /** 0 to 100: who called, then each distinct kind of linked step once (two QRs are not twice the danger). */
    fun risk(s: Story): Int {
        val caller = when {
            Reports.confirmed(s.reports) -> 45
            s.trust == CallerTrust.TRUSTED -> 0
            s.trust == CallerTrust.SAVED -> 5
            s.internet -> 25
            else -> 20
        }
        val answers = s.events.count { it.kind == Kind.ANSWER }.coerceAtMost(3) * points(Kind.ANSWER)
        val linked = s.events.filter { it.kind != Kind.ANSWER }.map { it.kind }.distinct().sumOf(::points)
        // A saved or trusted caller's story never climbs into the red on links alone: it still lists them.
        val cap = if (s.trust == CallerTrust.UNKNOWN || Reports.confirmed(s.reports)) 100 else 40
        return (caller + answers + linked).coerceIn(0, cap)
    }

    enum class Level { CALM, CAREFUL, DANGER }

    fun level(score: Int): Level = when {
        score >= 55 -> Level.DANGER
        score >= 30 -> Level.CAREFUL
        else -> Level.CALM
    }

    /** Steps worth showing, oldest first, with repeats of the same kind and detail folded together. */
    fun timeline(s: Story): List<Event> =
        s.events.sortedBy { it.at }.distinctBy { it.kind to it.detail }

    /** Whether a message from [senderKey] belongs to the story's caller. */
    fun fromCaller(s: Story, senderKey: String?): Boolean =
        !senderKey.isNullOrBlank() && !s.callerKey.isNullOrBlank() && senderKey == s.callerKey
}

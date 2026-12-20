package app.thehro.core

/**
 * The scammer's real script is "open PhonePe and do what I say", not "open Thehro". So Thehro also watches for a UPI or
 * banking app coming to the front during a risky call, or soon after one, and steps in front of it.
 * Pure rules only: the Android side (telephony/UpiAppWatch) feeds it what it saw.
 */
object UpiAppGuard {
    /** Package name to the name people know. Only apps that can send money by UPI. */
    val APPS: Map<String, String> = mapOf(
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.phonepe.app" to "PhonePe",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM",
        "com.dreamplug.androidapp" to "CRED",
        "com.naviapp" to "Navi",
        "com.mobikwik_new" to "MobiKwik",
        "com.freecharge.android" to "Freecharge",
        "com.sbi.lotusintouch" to "YONO SBI",
        "com.csam.icici.bank.imobile" to "iMobile",
        "com.snapwork.hdfc" to "HDFC Bank",
        "com.axis.mobile" to "Axis Mobile",
        "com.msf.kbank.mobile" to "Kotak",
        // Net banking and other money apps: a coached victim who is stopped in one app is told to open another.
        "com.Version1" to "PNB ONE",
        "com.bankofbaroda.mconnect" to "bob World",
        "com.canarabank.mobility" to "Canara ai1",
        "com.idfcfirstbank.optimus" to "IDFC FIRST Bank",
        "com.fss.indus" to "IndusInd Bank",
        "com.fedmobile" to "Federal Bank",
        "in.amazon.mShop.android.shopping" to "Amazon Pay",
        "com.myairtelapp" to "Airtel Thanks",
        "money.super.payments" to "super.money",
        "money.jupiter" to "Jupiter",
        "com.epifi.paisa" to "Fi",
        "com.nextbillion.groww" to "Groww",
    )

    /** Why Thehro stepped in. LIVE: the risky call is still on. RECENT: it ended a few minutes ago. */
    enum class Moment { LIVE, RECENT }

    /**
     * What Thehro knows about calls at the moment an app came to the front.
     * [liveIncoming] is the live call's caller trust when the call came in to the user (null when no call, or the user dialled).
     * [callId] names the call (its start or end time) so one "I know this caller" covers the whole call.
     */
    data class Situation(
        val liveIncoming: CallerTrust?,
        val liveInternet: Boolean,
        val liveMinutes: Long,
        val recent: RecentCall?,
        val reports: Int,
        val callId: Long,
    )

    data class Pause(val moment: Moment, val app: String, val callId: Long)

    /** Seconds before the same app on the same call is interrupted again, if the user only pressed back. */
    const val REPEAT_SECONDS = 60L

    /**
     * Whether opening [pkg] now should be paused. Saved contacts and the user's trusted person never trigger it,
     * nor does a call the user already said they know, nor the user's own outgoing call (unless the number is reported).
     */
    fun decide(pkg: String, s: Situation, dismissedCallId: Long?, lastShownAt: Long?, now: Long, extraApps: Map<String, String> = emptyMap()): Pause? {
        val app = APPS[pkg] ?: extraApps[pkg] ?: return null
        if (s.callId != 0L && s.callId == dismissedCallId) return null
        if (lastShownAt != null && now - lastShownAt in 0 until REPEAT_SECONDS * 1000) return null
        val reported = Reports.confirmed(s.reports)
        val liveRisky = s.liveIncoming == CallerTrust.UNKNOWN || (s.liveIncoming != null && reported)
        if (liveRisky) return Pause(Moment.LIVE, app, s.callId)
        val r = s.recent ?: return null
        val recentRisky = r.trust == CallerTrust.UNKNOWN || Reports.confirmed(r.reports)
        if (recentRisky && s.liveIncoming == null) return Pause(Moment.RECENT, app, s.callId)
        return null
    }

    /** Whether the watcher needs to run at all: only around a call that could trigger a pause. Keeps the battery cost near zero. */
    fun watching(s: Situation): Boolean =
        s.liveIncoming == CallerTrust.UNKNOWN || (s.liveIncoming != null && Reports.confirmed(s.reports)) ||
            (s.recent != null && (s.recent.trust == CallerTrust.UNKNOWN || Reports.confirmed(s.recent.reports)))
}

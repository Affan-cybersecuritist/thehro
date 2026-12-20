package app.thehro.data

import android.content.Context
import app.thehro.core.AutomaticMessageMonitor
import app.thehro.core.ContactTrust
import app.thehro.core.MessageCheck
import app.thehro.core.SenderCheck
import app.thehro.core.SenderFacts
import app.thehro.core.warnings
import app.thehro.messages.postReviewAlert
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class InboxMessage(
    val id: Long, val at: Long, val source: String, val sender: String, val text: String,
    val score: Double, val findings: List<String>, val verdict: String?,
    val ai: String? = null, val aiReason: String? = null
)

/** Messages Thehro checked, kept only on this phone for 7 days so the user can review and label them. */
object MessageInbox {
    const val PREFS = "thehro_inbox"
    private const val KEEP_MS = 7 * 24 * 60 * 60 * 1000L
    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** On by default: a saved contact's chat isn't flagged for worried words, only for what a hacked account would ask. */
    fun trustContacts(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("trust_contacts", true)
    fun setTrustContacts(context: Context, on: Boolean) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("trust_contacts", on).apply()

    fun aiEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("ai", true)
    fun setAiEnabled(context: Context, on: Boolean) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("ai", on).apply()

    /** OTPs, account and card numbers never leave the phone: every run of 4+ digits is masked before the AI sees the text. */
    fun maskNumbers(text: String) = text.replace(Regex("\\d{4,}"), "####")

    /** "VM-AIRTEL-S", "AX-AIRTEL" and "Airtel" are one sender; phone numbers compare on their last 10 digits. */
    fun senderKey(sender: String): String {
        val s = sender.trim().uppercase()
        val digits = s.filter(Char::isDigit)
        if (digits.length >= 10 && s.none { it.isLetter() }) return digits.takeLast(10)
        return s.replace(Regex("^[A-Z]{2}-"), "").replace(Regex("-[SPTG]$"), "")
    }

    // Content worth a second look even from a saved contact: links, money, payment or OTP talk.
    private val riskyContent = Regex("https?://|www\\.|\\b[a-z0-9-]+\\.(?:com|in|co|xyz|top|link|site|info)/|[a-z0-9._-]+@[a-z]{2,}|₹|\\brs\\.?\\s*\\d|\\d+\\s*(?:k|lakh|lakhs|lac|crore)\\b|\\b(?:send|transfer|need|give|bhejo|chahiye)\\b[^.\\n]{0,20}\\d{3,}|\\b(?:otp|pin|upi|kyc|pay|paid|payment|transfer|send money|bhej|loan|prize|won|win|refund)\\b", RegexOption.IGNORE_CASE)

    /** Family and friends: a saved number, or a WhatsApp chat that shows a saved name instead of a number. */
    /** In a group the title is the group's name, and "~Name" is a stranger's own profile name: neither means saved. */
    fun fromSavedContact(context: Context, sender: String, source: String, group: Boolean = false): Boolean {
        val number = phoneNumber(sender) ?: return source == "whatsapp" && !group && sender.isNotBlank() && sender.none(Char::isDigit) && !sender.trim().startsWith("~")
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        val uri = android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
        return runCatching { context.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() } == true }.getOrDefault(false)
    }

    /** AI is spent only where it can change the answer:
     *  no money, link, payment or OTP talk means nothing to steal; a rules alert already stands (AI can't remove one);
     *  a registered business sender (DLT header like AX-HDFCBK) gets AI only if the rules already saw a scam sign. */
    fun needsAi(sender: String, text: String, check: MessageCheck, saved: Boolean = false): Boolean {
        if (check.score >= AutomaticMessageMonitor.ALERT_THRESHOLD) return false
        // A contact's chat that the sender check cleared is not sent to the AI, which only reads words.
        if (saved && check.findings.warnings().isEmpty()) return false
        if (check.findings.warnings().isEmpty() && check.vpas.isEmpty() && !riskyContent.containsMatchIn(text)) return false
        return !isBusinessSender(sender) || check.findings.warnings().isNotEmpty()
    }

    // TRAI DLT headers: two letters, a dash, the brand or a 6-digit id, and an optional -P/-S/-T/-G type, e.g. AT-650025-P.
    private val businessHeader = Regex("^[A-Z]{2}-[A-Z0-9]{3,9}(-[PSTG])?$", RegexOption.IGNORE_CASE)
    fun isBusinessSender(sender: String) = businessHeader.matches(sender.trim())

    fun phoneNumber(sender: String): String? = senderKey(sender).takeIf { it.length == 10 && it.all(Char::isDigit) }

    /** Records the message and returns true when the user should be alerted. */
    @Synchronized
    /** The SMS receiver and the Messages app both report one SMS (as number and as contact name), and WhatsApp
     *  re-posts old messages whenever a new one arrives in any chat: same sender and text within a day is one message. */
    fun isRepeat(list: List<InboxMessage>, source: String, sender: String, text: String, now: Long): Boolean = list.any {
        val age = kotlin.math.abs(now - it.at)
        // The SMS itself can end in a space the notification trims away.
        it.source == source && it.text.trim() == text.trim() && (age < 2 * 60_000 || age < 24 * 60 * 60_000 && senderKey(it.sender) == senderKey(sender.ifBlank { "Unknown sender" }))
    }

    /** Call-then-text is how most UPI scams run. A stranger who called and now asks for money, a link or an OTP is flagged;
     *  a saved contact doing the same gets a warning, because hijacked WhatsApp and SIM accounts message from known names. */
    fun linkToCall(check: MessageCheck, sender: String, text: String, caller: app.thehro.telephony.CallGuard.RecentCaller?): MessageCheck {
        if (caller == null || senderKey(sender) !in caller.keys) return check
        if (check.findings.warnings().isEmpty() && check.vpas.isEmpty() && !riskyContent.containsMatchIn(text)) return check
        return if (!caller.saved) MessageCheck(maxOf(check.score, .8), check.findings + "Sent by the unknown number that just called you", check.vpas)
        else MessageCheck(maxOf(check.score, .65), check.findings + "${sender.ifBlank { "This contact" }} called you and then sent this. If it asks for money, call them back on the number you know: accounts get hacked.", check.vpas)
    }

    /** Records the message; returns the sender-aware check when the user should be alerted, else null. */
    fun receive(context: Context, source: String, sender: String, text: String, ruleCheck: MessageCheck, now: Long = System.currentTimeMillis(), group: Boolean = false): MessageCheck? {
        val inBook = fromSavedContact(context, sender, source, group)
        if (inBook) ContactBook.refresh(context, now)
        val firstSeen = if (inBook) ContactBook.firstSeen(context, sender) else null
        val chosen = isTrusted(context, sender)
        val saved = ContactTrust.trusted(chosen, inBook, firstSeen, trustContacts(context), now)
        val check = linkToCall(SenderCheck.apply(ruleCheck, SenderFacts(sender, saved, newContact = !chosen && inBook && ContactTrust.isNew(firstSeen, now), inContacts = inBook), text),
            sender, text, app.thehro.telephony.CallGuard.recentCaller(context, now))
        if (System.currentTimeMillis() - now > KEEP_MS) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = load(context, now).toMutableList()
        if (isRepeat(list, source, sender, text, now)) return null
        val trusted = chosen && check.score < AutomaticMessageMonitor.ALERT_THRESHOLD
        list.add(0, InboxMessage(now, now, source, sender.ifBlank { "Unknown sender" }, text, check.score, check.findings, if (trusted) "trusted" else null))
        list.sortByDescending { it.at } // A message caught up after a restart goes where it belongs in time.
        prefs.edit().putString("messages", toJson(list.take(150))).apply()
        val label = if (source == "whatsapp") "WhatsApp" else "SMS"
        // Someone you trust is still warned about when they ask for an OTP or screen sharing: their account may be hacked.
        if (trusted) {
            ActivityLog.add(context, source, false, "$label checked", "From ${sender.ifBlank { "a sender" }}, who you trust", now)
            return null
        }
        ActivityLog.message(context, source, check, AutomaticMessageMonitor.ALERT_THRESHOLD)
        // Joins the message to a call that is on or just ended: the caller's own SMS, or any scam-style message meanwhile.
        CallStoryStore.onMessage(context, source, sender, check, now)
        if (aiEnabled(context) && needsAi(sender, text, check, saved)) aiScope.launch { aiReview(context.applicationContext, now, source, sender, label, text, check, aiFacts(context, source, sender, saved, inBook, check, now)) }
        // The number itself, checked against scam reports from other Thehro users (only its hash leaves the phone).
        val number = phoneNumber(sender)
        if (!saved && number != null) aiScope.launch { reportedSender(context.applicationContext, now, source, sender, number, label, text, check) }
        val alert = check.score >= AutomaticMessageMonitor.ALERT_THRESHOLD
        if (alert) tellTrusted(context, label, sender, text, check.findings.warnings())
        return check.takeIf { alert }
    }

    private suspend fun reportedSender(context: Context, id: Long, source: String, sender: String, number: String, label: String, text: String, check: MessageCheck) {
        val reports = CommunityReports.count(number, "phone") ?: return
        if (reports <= 0) return
        val raised = SenderCheck.apply(check, SenderFacts(sender, reports = reports), text)
        update(context, id) { it.copy(score = raised.score, findings = raised.findings) }
        if (check.score >= AutomaticMessageMonitor.ALERT_THRESHOLD) return // already alerted
        if (raised.score < AutomaticMessageMonitor.ALERT_THRESHOLD) return // one or two reports: shown on the message, no alarm
        AutomaticMessageSignalStore.save(context, source, raised, sender = sender)
        tellTrusted(context, label, sender, text, raised.findings.warnings())
        ActivityLog.add(context, source, true, "A reported scam number messaged you", "$reports Thehro users reported $sender")
        context.postReviewAlert(label, raised.findings.warnings().size)
    }

    // AI can only raise a warning, never clear one: a scammer cannot talk it out of the rules' alert.
    private fun tellTrusted(context: Context, label: String, sender: String, text: String, findings: List<String>) {
        val app = context.applicationContext
        aiScope.launch { CommunityReports.alertTrusted(app, "message", "Scam-style $label from ${sender.ifBlank { "an unknown sender" }}", "\"${maskNumbers(text).take(240)}\"\n${findings.take(2).joinToString("; ")}") }
    }

    /** What the phone knows about this message beyond its words. Only plain facts: no number, name or contact leaves the phone. */
    fun aiFacts(context: Context, source: String, sender: String, saved: Boolean, inBook: Boolean, check: MessageCheck, now: Long = System.currentTimeMillis()): JSONObject {
        val caller = app.thehro.telephony.CallGuard.recentCaller(context, now)
        val fromCaller = caller != null && senderKey(sender) in caller.keys
        val kind = when {
            saved -> "a contact the user trusts"
            inBook -> "in the user's contacts, saved recently or not trusted yet"
            isBusinessSender(sender) -> "a registered business sender (DLT header)"
            SenderCheck.isForeign(sender) -> "an unsaved foreign number"
            phoneNumber(sender) != null -> "an unsaved Indian mobile number"
            source == "whatsapp" -> "a WhatsApp name that is not in contacts"
            else -> "unknown"
        }
        return JSONObject().put("channel", if (source == "whatsapp") "WhatsApp" else "SMS").put("sender", kind)
            .put("sender_called_user_in_last_hour", fromCaller)
            .put("user_on_a_call_now", app.thehro.telephony.CallGuard.isLive(context))
            .put("contains_upi_id", check.vpas.isNotEmpty())
            .put("rule_findings", org.json.JSONArray(check.findings.warnings().take(4)))
    }

    private suspend fun aiReview(context: Context, id: Long, source: String, sender: String, label: String, text: String, check: MessageCheck, facts: JSONObject? = null) {
        val r = CommunityReports.explain(context, maskNumbers(text), "message", facts) ?: return
        val verdict = r.optString("verdict")
        val reason = r.optString("reason").trim().trimEnd('.')
        val raise = verdict == "scam" && check.score < AutomaticMessageMonitor.ALERT_THRESHOLD
        val script = app.thehro.core.ScamScripts.all.firstOrNull { it.id == r.optString("script") }
        val raised = MessageCheck(.75, check.findings + "Thehro's AI: $reason${script?.let { " (script: ${it.name})" }.orEmpty()}", check.vpas)
        update(context, id) { if (raise) it.copy(ai = verdict, aiReason = reason, score = raised.score, findings = raised.findings) else it.copy(ai = verdict, aiReason = reason) }
        if (!raise) return
        AutomaticMessageSignalStore.save(context, source, raised, sender = sender)
        tellTrusted(context, label, sender, text, raised.findings)
        ActivityLog.add(context, source, true, "AI flagged a scam $label", reason)
        context.postReviewAlert(label, raised.findings.size)
    }

    @Synchronized
    private fun update(context: Context, id: Long, change: (InboxMessage) -> InboxMessage) {
        val list = load(context).map { if (it.id == id) change(it) else it }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("messages", toJson(list)).apply()
    }

    fun load(context: Context, now: Long = System.currentTimeMillis()): List<InboxMessage> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("messages", "[]"))
        (0 until array.length()).map { i ->
            array.getJSONObject(i).let { o ->
                val findings = o.getJSONArray("findings")
                InboxMessage(o.getLong("id"), o.getLong("at"), o.getString("source"), o.getString("sender"), o.getString("text"), o.getDouble("score"),
                    (0 until findings.length()).map { findings.getString(it) }, o.optString("verdict").ifBlank { null },
                    o.optString("ai").ifBlank { null }, o.optString("aiReason").ifBlank { null })
            }
        }.filter { now - it.at < KEEP_MS }
    }.getOrDefault(emptyList())

    fun mark(context: Context, id: Long, verdict: String?) = update(context, id) { it.copy(verdict = verdict) }

    fun isTrusted(context: Context, sender: String) = senderKey(sender) in set(context, "trusted")
    fun setTrusted(context: Context, sender: String, trusted: Boolean) = update(context, "trusted", senderKey(sender), trusted)
    fun trustedSenders(context: Context): Set<String> = set(context, "trusted")

    // One picked person is two keys (SMS shows the number, WhatsApp the saved name); the pair lets Settings show and remove them as one.
    fun trustPerson(context: Context, number: String, name: String) {
        listOf(number, name).filter { it.isNotBlank() }.forEach { setTrusted(context, it, true) }
        if (number.isNotBlank() && name.isNotBlank()) update(context, "trusted_pairs", "${senderKey(name)}|${senderKey(number)}", true)
    }

    fun forgetPerson(context: Context, keys: List<String>) {
        keys.forEach { setTrusted(context, it, false) }
        set(context, "trusted_pairs").filter { it.split("|").any(keys::contains) }.forEach { update(context, "trusted_pairs", it, false) }
    }

    fun trustedPeople(context: Context) = groupTrusted(trustedSenders(context), set(context, "trusted_pairs"))

    /** Each row is (label, keys): a paired name and number become one "Name · number" row. */
    fun groupTrusted(keys: Set<String>, pairs: Set<String>): List<Pair<String, List<String>>> {
        val rows = mutableListOf<Pair<String, List<String>>>(); val used = mutableSetOf<String>()
        pairs.mapNotNull { it.split("|").takeIf { p -> p.size == 2 && p[0] in keys && p[1] in keys } }.sortedBy { it[0] }.forEach { (name, number) ->
            if (name !in used && number !in used) { rows += "${name.lowercase().split(" ").joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) }} · $number" to listOf(name, number); used += name; used += number }
        }
        (keys - used).sorted().forEach { rows += it to listOf(it) }
        return rows
    }
    fun isBlocked(context: Context, number: String) = senderKey(number) in set(context, "blocked")
    fun setBlocked(context: Context, sender: String, blocked: Boolean) = update(context, "blocked", senderKey(sender), blocked)

    fun clear(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("messages").apply()

    private fun set(context: Context, name: String): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(name, emptySet()).orEmpty()

    private fun update(context: Context, name: String, key: String, add: Boolean) {
        val next = set(context, name).toMutableSet().apply { if (add) add(key) else remove(key) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(name, next).apply()
    }

    private fun toJson(list: List<InboxMessage>): String = JSONArray().apply {
        list.forEach { m ->
            put(JSONObject().put("id", m.id).put("at", m.at).put("source", m.source).put("sender", m.sender).put("text", m.text)
                .put("score", m.score).put("findings", JSONArray(m.findings)).put("verdict", m.verdict ?: "").put("ai", m.ai ?: "").put("aiReason", m.aiReason ?: ""))
        }
    }.toString()
}

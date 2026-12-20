package app.thehro.telephony

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService

class ThehroCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        val number0 = callDetails.handle?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
        // The user blocked this number from a scam message in Thehro: reject the call, keep it in the call log.
        if (number0 != null && app.thehro.data.MessageInbox.isBlocked(this, number0)) {
            respondToCall(callDetails, CallResponse.Builder().setDisallowCall(true).setRejectCall(true).build())
            app.thehro.data.ActivityLog.add(this, "call", true, "Blocked a call from a scam sender", "You blocked this number in Thehro")
            app.thehro.data.CallBook.add(this, app.thehro.data.CallRecord(System.currentTimeMillis(), "phone", number0, app.thehro.data.MessageInbox.senderKey(number0),
                saved = false, international = false, answered = false, minutes = 0, verdict = "scam"))
            return
        }
        try {
            val number = callDetails.handle?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
            val prefs = getSharedPreferences("call_context", MODE_PRIVATE).edit().putLong("observed_at", System.currentTimeMillis()).remove("contact_name")
                // Android 10+ screens the user's own outgoing calls too; CallGuard must not take those as incoming.
                .putBoolean("observed_outgoing", callDetails.callDirection == Call.Details.DIRECTION_OUTGOING)
                .putBoolean("international", number != null && (number.startsWith("00") || (number.startsWith("+") && !number.startsWith("+91"))))
            // Saved-or-not, plus the caller's last 10 digits so a message or UPI ID from this same number can be linked. Stays on the phone.
            val name = number?.let(::contactName)
            if (name == null) prefs.remove("saved_contact") else prefs.putBoolean("saved_contact", name.isNotEmpty())
            number?.let { prefs.putString("caller_key", app.thehro.data.MessageInbox.senderKey(it)) } ?: prefs.remove("caller_key")
            // A saved contact's WhatsApp messages carry their name, not their number: keep both to link them to this call.
            if (!name.isNullOrEmpty()) prefs.putString("caller_name_key", app.thehro.data.MessageInbox.senderKey(name)) else prefs.remove("caller_name_key")
            prefs.putString("caller_label", name?.takeIf { it.isNotEmpty() } ?: number ?: "a hidden number").remove("wa_last").remove("reports")
            // The same stranger calling again and again is pressure, the scammer's main tool.
            val key = number?.let(app.thehro.data.MessageInbox::senderKey)
            val since = System.currentTimeMillis() - 60 * 60_000
            prefs.putInt("recent_calls", if (key == null || name != "") 0 else app.thehro.data.CallBook.load(this).count { it.key == key && it.at > since && !it.saved })
            prefs.apply()
            if (number != null && name == "") CallGuard.checkReported(this, number)
        } finally {
            // Observe metadata only; do not block, reject, or silence the call.
            respondToCall(callDetails, CallResponse.Builder().setDisallowCall(false).build())
        }
    }

    /** The saved contact's name, "" for a number not in contacts, null when contacts can't be read. */
    private fun contactName(number: String): String? = runCatching {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        contentResolver.query(lookup, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0).orEmpty().ifEmpty { number } else "" }
    }.getOrNull()
}

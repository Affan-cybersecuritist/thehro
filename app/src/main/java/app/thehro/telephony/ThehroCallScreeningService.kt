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
            return
        }
        try {
            val number = callDetails.handle?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
            val prefs = getSharedPreferences("call_context", MODE_PRIVATE).edit().putLong("observed_at", System.currentTimeMillis()).remove("contact_name")
                .putBoolean("international", number != null && (number.startsWith("00") || (number.startsWith("+") && !number.startsWith("+91"))))
            // Saved-or-not, plus the caller's last 10 digits so a message or UPI ID from this same number can be linked. Stays on the phone.
            val saved = number?.let(::isSavedContact)
            if (saved == null) prefs.remove("saved_contact") else prefs.putBoolean("saved_contact", saved)
            number?.let { prefs.putString("caller_key", app.thehro.data.MessageInbox.senderKey(it)) } ?: prefs.remove("caller_key")
            prefs.apply()
        } finally {
            // Observe metadata only; do not block, reject, or silence the call.
            respondToCall(callDetails, CallResponse.Builder().setDisallowCall(false).build())
        }
    }

    private fun isSavedContact(number: String): Boolean? = runCatching {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        contentResolver.query(lookup, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() }
    }.getOrNull()
}

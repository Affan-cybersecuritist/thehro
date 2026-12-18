package app.thehro.telephony

import android.telecom.Call
import android.telecom.CallScreeningService
import android.provider.ContactsContract
import android.net.Uri

class ThehroCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        try {
            val number = callDetails.handle?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
            val contactName = number?.let(::findContactName)
            getSharedPreferences("call_context", MODE_PRIVATE).edit()
                .putString("contact_name", contactName)
                .putLong("observed_at", System.currentTimeMillis())
                .apply()
        } finally {
            // Observe metadata only; do not block, reject, or silence the call.
            respondToCall(callDetails, CallResponse.Builder().setDisallowCall(false).build())
        }
    }

    private fun findContactName(number: String): String? = runCatching {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        contentResolver.query(lookup, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}

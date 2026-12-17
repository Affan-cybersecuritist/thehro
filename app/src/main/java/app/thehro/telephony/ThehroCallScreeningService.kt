package app.thehro.telephony

import android.telecom.Call
import android.telecom.CallScreeningService

class ThehroCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        // Thehro observes the call context; it never blocks the call itself.
        respondToCall(callDetails, CallResponse.Builder().setDisallowCall(false).build())
    }
}

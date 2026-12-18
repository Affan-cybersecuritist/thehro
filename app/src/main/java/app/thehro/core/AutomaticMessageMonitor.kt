package app.thehro.core

/** Notification-based intake is deliberately restricted to WhatsApp and the chosen SMS app. */
object AutomaticMessageMonitor {
    const val WHATSAPP = "com.whatsapp"
    const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    const val ALERT_THRESHOLD = .65

    fun supports(packageName: String, defaultSmsPackage: String?): Boolean =
        packageName == WHATSAPP || packageName == WHATSAPP_BUSINESS ||
            (!defaultSmsPackage.isNullOrBlank() && packageName == defaultSmsPackage)

    fun appliesToPayment(linkedVpa: String?, paymentVpa: String): Boolean =
        !linkedVpa.isNullOrBlank() && paymentVpa.isNotBlank() &&
            linkedVpa.trim().equals(paymentVpa.trim(), ignoreCase = true)
}

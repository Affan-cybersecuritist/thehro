package app.thehro.core

import android.net.Uri

object Upi {
    fun parse(uri: Uri): Payment? {
        if (uri.scheme?.equals("upi", true) != true || uri.host?.equals("pay", true) != true) return null
        val vpa = uri.getQueryParameter("pa")?.trim()?.lowercase() ?: return null
        if (!RiskEngine.isVpa(vpa)) return null
        val amount = uri.getQueryParameter("am")?.toDoubleOrNull() ?: 0.0
        return Payment(vpa, uri.getQueryParameter("pn")?.trim().orEmpty().ifBlank { vpa }, amount, uri.getQueryParameter("tn").orEmpty())
    }

    fun build(payment: Payment): Uri {
        require(RiskEngine.isVpa(payment.vpa) && payment.amount.isFinite() && payment.amount > 0.0) { "A valid UPI ID and positive amount are required." }
        return Uri.parse(buildString {
        append("upi://pay?pa=").append(Uri.encode(payment.vpa))
        append("&pn=").append(Uri.encode(payment.name))
        append("&am=").append("%.2f".format(java.util.Locale.US, payment.amount))
        append("&cu=INR")
        if (payment.note.isNotBlank()) append("&tn=").append(Uri.encode(payment.note))
        })
    }
}

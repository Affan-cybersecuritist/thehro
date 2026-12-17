package app.thehro.core

import android.util.Base64
import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object ReleaseCode {
    fun generate(secret: ByteArray, requestId: String, payment: Payment): String {
        val input = "$requestId|${payment.vpa}|${"%.2f".format(java.util.Locale.US, payment.amount)}"
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }.doFinal(input.toByteArray(StandardCharsets.UTF_8))
        val offset = mac.last().toInt() and 0x0f
        val value = ((mac[offset].toInt() and 0x7f) shl 24) or ((mac[offset + 1].toInt() and 0xff) shl 16) or ((mac[offset + 2].toInt() and 0xff) shl 8) or (mac[offset + 3].toInt() and 0xff)
        return (value % 1_000_000).toString().padStart(6, '0')
    }

    fun randomSecret(): ByteArray = ByteArray(20).also { java.security.SecureRandom().nextBytes(it) }
    fun encodeSecret(secret: ByteArray): String = Base64.encodeToString(secret, Base64.NO_WRAP or Base64.URL_SAFE)
}

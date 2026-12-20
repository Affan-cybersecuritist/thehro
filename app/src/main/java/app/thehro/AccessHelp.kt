package app.thehro

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/**
 * Message reading (SMS, and SMS/WhatsApp notifications) is optional. Calls, payment holds and QR checks never depend on it.
 *
 * Android 13+ keeps notification access off for apps installed from a browser or file manager ("Restricted setting"),
 * and Android 15 adds the SMS permission, Usage access and Display over other apps to that list. Android gives no public way to
 * read that state, so Thehro says "may be blocked" for a sideloaded install on Android 13+ and shows the steps to allow it.
 */
object AccessHelp {
    /** The calls-only build (-PthehroCallsOnly) has no SMS permission and no notification listener in its manifest. */
    val callsOnly: Boolean get() = BuildConfig.CALLS_ONLY

    fun smsReading(ctx: Context): Boolean = !callsOnly &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    /** Installed from outside the Play Store (browser, file manager, messaging app). */
    fun sideloaded(ctx: Context): Boolean {
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
            else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
        }.getOrNull()
        return installer != "com.android.vending"
    }

    /** Android may be keeping notification access (and on Android 15, SMS) off for this install. */
    fun mayBeRestricted(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 33 && sideloaded(ctx)

    /** Android 15+ also restricts Usage access and Display over other apps, which the stop screen needs. */
    fun stopScreenMayBeRestricted(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 35 && sideloaded(ctx)

    private const val PREFS = "thehro_access_help"

    /** Set once the user has been sent to Android's notification access screen; after that, Home explains what may have happened. */
    fun markListenerTried(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("listener_tried", true).apply()
    fun listenerTried(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("listener_tried", false)

    /** "Not now" on the Home card: the card stays away; Settings and the SMS row still offer the steps. */
    fun dismissHomeCard(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("home_card_dismissed", true).apply()
    fun homeCardDismissed(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("home_card_dismissed", false)

    fun openAppInfo(ctx: Context) {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/**
 * Explains why message checks are off and how to turn them on, without leaving the user on Android's greyed-out switch.
 * [onTryAgain] opens Android's notification access screen; null in the calls-only build, which can't read messages at all.
 */
@Composable
fun MessageAccessDialog(onDismiss: () -> Unit, onTryAgain: (() -> Unit)?) {
    val ctx = LocalContext.current
    val ink = Color(0xFF1B2A4A)
    val callsOnly = AccessHelp.callsOnly
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (callsOnly) R.string.access_calls_only_title else R.string.access_blocked_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (callsOnly) R.string.access_calls_only_body else R.string.access_blocked_body), color = ink)
                Text(stringResource(R.string.access_still_works), color = Color(0xFF1E7A4F), fontWeight = FontWeight.SemiBold)
                if (!callsOnly) {
                    Text(stringResource(R.string.access_steps_title), style = MaterialTheme.typography.titleMedium, color = ink)
                    listOf(R.string.access_step_1, R.string.access_step_2, R.string.access_step_3).forEachIndexed { i, id ->
                        Text("${i + 1}. ${stringResource(id)}", style = MaterialTheme.typography.bodyMedium, color = ink)
                    }
                    Text(stringResource(R.string.access_steps_note), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                } else {
                    Text(stringResource(R.string.access_calls_only_paste), style = MaterialTheme.typography.bodyMedium, color = ink)
                }
            }
        },
        confirmButton = {
            if (onTryAgain != null) TextButton(onClick = { onDismiss(); onTryAgain() }) { Text(stringResource(R.string.access_try)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.access_ok)) }
        },
        dismissButton = {
            if (!callsOnly) TextButton(onClick = { onDismiss(); AccessHelp.openAppInfo(ctx) }) { Text(stringResource(R.string.access_open_app_info)) }
        }
    )
}

package app.thehro

import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thehro.telephony.UpiAppWatch

/**
 * Shown over Google Pay, PhonePe, Paytm or a bank app when it is opened during, or just after, a call from an unknown or
 * reported number. It cannot stop the other app; it makes the person stop and hang up first, which is what breaks the scam.
 */
class UpiPauseActivity : ComponentActivity() {
    companion object {
        const val EXTRA_APP = "app"
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_LIVE = "live"
        const val EXTRA_CALLER = "caller"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_REPORTS = "reports"
        const val EXTRA_CALL_ID = "call_id"
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(intent: Intent) {
        UpiAppWatch.clearAlert(this)
        val app = intent.getStringExtra(EXTRA_APP) ?: "UPI"
        val live = intent.getBooleanExtra(EXTRA_LIVE, true)
        val caller = intent.getStringExtra(EXTRA_CALLER)?.takeIf { it.isNotBlank() }
        val minutes = intent.getLongExtra(EXTRA_MINUTES, 0)
        val reports = intent.getIntExtra(EXTRA_REPORTS, 0)
        val callId = intent.getLongExtra(EXTRA_CALL_ID, 0)
        val trustedPhone = getSharedPreferences("trusted_person", Context.MODE_PRIVATE).getString("phone", null)?.takeIf { it.isNotBlank() }
        val trustedName = getSharedPreferences("trusted_person", Context.MODE_PRIVATE).getString("name", null)?.takeIf { it.isNotBlank() }
        setContent {
            MaterialTheme {
                SystemBarIcons(onLight = false)
                Box(Modifier.fillMaxSize().background(Color(0xFF14213D)).systemBarsPadding().padding(22.dp)) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_thehro_mark), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(52.dp))
                        }
                        Text(stringResource(if (live) R.string.upi_pause_head_live else R.string.upi_pause_head_recent),
                            color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
                        Text(stringResource(R.string.upi_pause_body, app), color = Color(0xFFD7DEEA), fontSize = 17.sp, lineHeight = 24.sp)
                        Column(Modifier.fillMaxWidth().background(Color(0xFF1F2E52), RoundedCornerShape(18.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val who = caller ?: stringResource(R.string.unknown_caller)
                            Text(stringResource(if (live) R.string.upi_pause_fact_live else R.string.upi_pause_fact_recent, who, minutes),
                                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            if (reports > 0) Text(stringResource(R.string.upi_pause_reports, reports), color = Color(0xFFFFB4A8), fontSize = 15.sp)
                            Text(stringResource(R.string.upi_pause_never), color = Color(0xFFB8C2D6), fontSize = 14.sp)
                        }
                        Button(onClick = { goHome() }, modifier = Modifier.fillMaxWidth().height(54.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB020), contentColor = Color(0xFF14213D))) {
                            Text(stringResource(if (live) R.string.upi_pause_hang_up else R.string.upi_pause_leave), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        if (trustedPhone != null) OutlinedButton(onClick = {
                            runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$trustedPhone"))) }
                            finish()
                        }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                            Text(stringResource(R.string.upi_pause_call_trusted, trustedName ?: stringResource(R.string.trusted_person)), color = Color.White)
                        }
                        // The scammer's QR or UPI ID gets Thehro's check (lookalike shop IDs, scan-to-receive traps, the caller's own number).
                        OutlinedButton(onClick = {
                            startActivity(Intent(this@UpiPauseActivity, MainActivity::class.java).setAction(MainActivity.ACTION_SCAN_QR)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                            finish()
                        }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                            Text(stringResource(R.string.upi_pause_scan), color = Color.White)
                        }
                        OutlinedButton(onClick = {
                            startActivity(Intent(this@UpiPauseActivity, MainActivity::class.java).setAction(MainActivity.ACTION_CHECK_CALL)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                            finish()
                        }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                            Text(stringResource(R.string.upi_pause_check), color = Color.White)
                        }
                        TextButton(onClick = { UpiAppWatch.dismissCall(this@UpiPauseActivity, callId); finish() }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.upi_pause_know, app), color = Color(0xFFB8C2D6), textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }

    /** Leaves the payment app for the home screen, so the person has to choose to go back to it. */
    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

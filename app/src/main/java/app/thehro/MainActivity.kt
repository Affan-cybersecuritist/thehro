package app.thehro

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.thehro.ai.GemmaAnalyzer
import app.thehro.core.CallSignal
import app.thehro.core.HoldMachine
import app.thehro.core.HoldState
import app.thehro.core.Payment
import app.thehro.core.PaymentHistory
import app.thehro.core.PhoneSignals
import app.thehro.core.RiskEngine
import app.thehro.core.RiskReason
import app.thehro.core.Upi

class MainActivity : ComponentActivity() {
    private var incomingPayment: Payment? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingPayment = intent?.data?.let(Upi::parse)
        setContent { ThehroScreen(incomingPayment, ::requestCallRole) }
    }

    private fun requestCallRole() {
        val roles = getSystemService(Context.ROLE_SERVICE) as RoleManager
        if (roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
            startActivity(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
        }
    }
}

@androidx.compose.runtime.Composable
private fun ThehroScreen(initial: Payment?, requestCallRole: () -> Unit, gemma: GemmaAnalyzer = viewModel()) {
    val context = LocalContext.current
    var payment by remember { mutableStateOf(initial ?: Payment("rbi.verify2291@okicici", "RBI Verification Cell", 48000.0)) }
    var callKind by remember { mutableStateOf(CallSignal.Kind.UNKNOWN) }
    var callStarted by remember { mutableLongStateOf(System.currentTimeMillis() - 52 * 60_000L) }
    var message by remember { mutableStateOf("CBI officer here. You are under digital arrest. Do not disconnect the call. Transfer money to the verification account now.") }
    var hold by remember { mutableStateOf<HoldState?>(null) }
    val gemmaState by gemma.state.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val phone = PhoneSignals(CallSignal(callKind, if (callKind == CallSignal.Kind.NONE) null else callStarted), messageScore = if (message.contains("digital arrest", true)) .97 else 0.0)
    val assessment = RiskEngine.assess(payment, phone, listOf(PaymentHistory("ravikirana@okaxis", 600.0)))
    val currentHold = hold?.let { HoldMachine.tick(it, now) }
    if (currentHold != hold && currentHold != null) hold = currentHold

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Thehro", style = MaterialTheme.typography.headlineLarge)
        Text("Your payment safety pause", style = MaterialTheme.typography.titleMedium)
        Text("On-device analysis. Thehro never sees your UPI PIN or holds your money.", style = MaterialTheme.typography.bodyMedium)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Payment", style = MaterialTheme.typography.titleLarge)
                Text("${payment.name}\n${payment.vpa}\nRs ${"%,.2f".format(payment.amount)}")
                OutlinedTextField(value = message, onValueChange = { message = it }, label = { Text("Shared message") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { gemma.analyze(message) }, enabled = gemmaState.available && !gemmaState.busy) { Text("Analyze locally") }
                    OutlinedButton(onClick = { gemma.load() }) { Text(if (gemmaState.available) "Gemma ready" else "Load Gemma") }
                }
                gemmaState.result.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                gemmaState.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Phone situation", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { callKind = CallSignal.Kind.UNKNOWN; callStarted = System.currentTimeMillis() - 52 * 60_000L }) { Text("Unknown call") }
                    OutlinedButton(onClick = {
                        hold = hold?.let { HoldMachine.onCallEnded(it, System.currentTimeMillis(), assessment.holdMinutes) }
                        callKind = CallSignal.Kind.NONE
                    }) { Text("Hang up") }
                }
                OutlinedButton(onClick = requestCallRole) { Text("Enable call screening role") }
                Text("State: ${callKind.name.lowercase()} | risk ${assessment.score} | ${assessment.level}")
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Decision", style = MaterialTheme.typography.titleLarge)
                assessment.reasons.take(4).forEach { reason: RiskReason -> Text("• ${reason.text}") }
                Spacer(Modifier.height(4.dp))
                when {
                    currentHold is HoldState.OnCall -> {
                        Text("Payment held while the suspicious call is active.")
                        Text("Hang up to start the cooling-off countdown.")
                    }
                    currentHold is HoldState.Cooling -> {
                        Text("Cooling off. A call-back resets the clock.")
                        Button(onClick = { callKind = CallSignal.Kind.UNKNOWN; hold = HoldMachine.onCall(currentHold) }) { Text("Simulate call-back") }
                    }
                    currentHold is HoldState.Releasable -> {
                        Text("A trusted person can release this payment.")
                        Button(onClick = { hold = HoldState.Released; context.startActivity(Intent(Intent.ACTION_VIEW, Upi.build(payment))) }) { Text("Release to UPI app") }
                    }
                    currentHold is HoldState.Released -> Text("Released to your chosen UPI app.")
                    assessment.level == app.thehro.core.Level.HOLD -> Button(onClick = { hold = HoldState.OnCall }) { Text("Hold risky payment") }
                    else -> Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Upi.build(payment))) }) { Text("Continue to UPI app") }
                }
            }
        }
    }
}

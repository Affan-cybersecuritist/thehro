package app.thehro

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import android.os.Build
import android.os.Bundle
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.thehro.ai.GemmaAnalyzer
import app.thehro.core.CallSignal
import app.thehro.core.HoldMachine
import app.thehro.core.HoldState
import app.thehro.core.Payment
import app.thehro.core.PhoneSignals
import app.thehro.core.ReleaseCode
import app.thehro.core.RiskEngine
import app.thehro.core.RiskReason
import app.thehro.core.Upi
import app.thehro.data.LocalStore
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val observedCall = mutableStateOf(CallSignal(CallSignal.Kind.NONE))
    private lateinit var store: LocalStore
    private var telephony: TelephonyManager? = null
    private var callback: TelephonyCallback? = null
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LocalStore(this)
        tts = TextToSpeech(this) { result -> if (result == TextToSpeech.SUCCESS) tts?.language = Locale("en", "IN") }
        val incoming = intent?.data?.let(Upi::parse)
        val sharedText = if (intent?.action == Intent.ACTION_SEND) intent?.getStringExtra(Intent.EXTRA_TEXT) else null
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF0F766E),
                    onPrimary = Color.White,
                    secondary = Color(0xFF2563EB),
                    background = Color(0xFFF7FAF9),
                    surface = Color.White,
                    surfaceVariant = Color(0xFFE8F3F1),
                    onSurface = Color(0xFF15201E),
                    error = Color(0xFFB42318)
                ),
                typography = Typography(
                    headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold),
                    headlineSmall = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
                    titleLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
                    titleMedium = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
                    bodyLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
                    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                    labelLarge = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
                )
            ) {
                ThehroScreen(incoming, sharedText, observedCall.value, ::requestPermissionsAndRole, store, speak = { text -> tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "thehro") })
            }
        }
    }

    override fun onStart() { super.onStart(); registerCallObserver() }

    override fun onStop() {
        if (Build.VERSION.SDK_INT >= 31) callback?.let { telephony?.unregisterTelephonyCallback(it) }
        super.onStop()
    }

    override fun onDestroy() { tts?.shutdown(); store.close(); super.onDestroy() }

    private fun requestPermissionsAndRole() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 42)
            return
        }
        val roles = getSystemService(Context.ROLE_SERVICE) as RoleManager
        when {
            roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) -> {
                Toast.makeText(this, "Choose Thehro when Android asks for call protection", Toast.LENGTH_LONG).show()
                startActivity(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
            }
            roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) -> Toast.makeText(this, "Call screening role is enabled", Toast.LENGTH_SHORT).show()
            else -> {
                Toast.makeText(this, "Choose Thehro under Caller ID & spam", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }
        registerCallObserver()
    }

    private fun registerCallObserver() {
        if (Build.VERSION.SDK_INT < 31 || ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        telephony = getSystemService(TelephonyManager::class.java)
        callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                observedCall.value = if (state == TelephonyManager.CALL_STATE_IDLE) CallSignal(CallSignal.Kind.NONE) else CallSignal(CallSignal.Kind.UNKNOWN, System.currentTimeMillis())
            }
        }
        telephony?.registerTelephonyCallback(mainExecutor, callback!!)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) registerCallObserver()
    }
}

@Composable
private fun ThehroScreen(initial: Payment?, sharedText: String?, observedCall: CallSignal, requestRole: () -> Unit, store: LocalStore, speak: (String) -> Unit, gemma: GemmaAnalyzer = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stored = remember { store.loadHold() }
    var payment by remember { mutableStateOf(initial ?: stored?.payment ?: Payment("ravikirana@okaxis", "Ravi Kirana Store", 450.0)) }
    var productScreen by remember { mutableStateOf(if (initial != null || sharedText != null) "review" else "home") }
    val qrScanner = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let(Upi::parse)?.let { payment = it; productScreen = "review" }
    }
    var hold by remember { mutableStateOf(stored?.state) }
    var requestId by remember { mutableStateOf(stored?.requestId ?: "") }
    var secret by remember { mutableStateOf(stored?.secret) }
    var demoCall by remember { mutableStateOf<CallSignal?>(null) }
    var message by remember { mutableStateOf(sharedText ?: "") }
    var trustedCode by remember { mutableStateOf("") }
    var enteredCode by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }
    var importingModel by remember { mutableStateOf(false) }
    var clockNow by remember { mutableStateOf(System.currentTimeMillis()) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importingModel = true
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        gemma.modelFile().outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Could not open the selected model")
                }
                withContext(Dispatchers.Main) {
                    importingModel = false
                    gemma.load()
                }
            }
        }
    }
    val gemmaState by gemma.state.collectAsStateWithLifecycle()
    val call = demoCall ?: observedCall
    val messageScore = if (gemmaState.latencyMs != null) gemmaState.messageScore else localMessageScore(message)
    val assessment = RiskEngine.assess(payment, PhoneSignals(call = call, messageScore = messageScore), store.history())

    LaunchedEffect(Unit) {
        while (true) {
            clockNow = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val ticked = hold?.let { HoldMachine.tick(it, clockNow) }

    LaunchedEffect(ticked) {
        if (ticked != null && ticked != hold) {
            hold = ticked
            if (secret != null) store.saveHold(payment, requestId, secret!!, ticked)
        }
    }

    fun beginHold() {
        val newSecret = secret ?: ReleaseCode.randomSecret()
        val newRequest = requestId.ifBlank { java.util.UUID.randomUUID().toString().take(12) }
        secret = newSecret; requestId = newRequest; hold = HoldState.OnCall
        store.saveHold(payment, newRequest, newSecret, HoldState.OnCall)
    }

    fun release() {
        hold = HoldState.Released
        store.recordPayment(payment); store.clearHold()
        context.startActivity(Intent(Intent.ACTION_VIEW, Upi.build(payment)))
    }

    fun cancelHold() {
        hold = HoldState.Cancelled
        store.clearHold()
    }

    if (hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable) {
        HoldInterventionScreen(
            payment = payment,
            state = hold!!,
            assessment = assessment,
            callActive = call.kind != CallSignal.Kind.NONE,
            remainingMs = ((hold as? HoldState.Cooling)?.endsAt ?: clockNow) - clockNow,
            trustedCode = trustedCode,
            enteredCode = enteredCode,
            onEnteredCode = { enteredCode = it.filter(Char::isDigit).take(6) },
            onAskTrusted = { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Thehro safety check: Rs ${payment.amount} to ${payment.name}. Please speak to me before sharing the release code. Request $requestId")
            }, "Ask someone I trust")) },
            onGenerateCode = { trustedCode = ReleaseCode.generate(secret!!, requestId, payment) },
            onRelease = ::release,
            onCancel = ::cancelHold,
            speak = { speak(assessment.reasons.joinToString(" ") { it.text }) }
        )
        return
    }

    FinalistHomeScreen(
        screen = productScreen,
        onScreenChange = { productScreen = it },
        payment = payment,
        message = message,
        onMessageChange = { message = it },
        assessment = assessment,
        callActive = call.kind != CallSignal.Kind.NONE,
        gemmaAvailable = gemmaState.available,
        gemmaBusy = gemmaState.busy,
        gemmaLatency = gemmaState.latencyMs,
        gemmaError = gemmaState.error,
        importingModel = importingModel,
        onScan = { qrScanner.launch(Intent(context, QrScannerActivity::class.java)) },
        onAnalyze = { gemma.analyze(message) },
        onImportModel = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) },
        onBeginHold = ::beginHold,
        onContinue = { store.recordPayment(payment); context.startActivity(Intent(Intent.ACTION_VIEW, Upi.build(payment))) },
        onAskTrusted = { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Thehro safety check: Rs ${payment.amount} to ${payment.name}. Please speak to me before sharing the release code. Request $requestId")
        }, "Ask someone I trust")) },
        onRequestRole = requestRole,
        onToggleCall = {
            if (demoCall?.kind != CallSignal.Kind.NONE) {
                if (hold == HoldState.OnCall) hold = HoldMachine.onCallEnded(hold!!, System.currentTimeMillis(), assessment.holdMinutes)
                demoCall = CallSignal(CallSignal.Kind.NONE)
                if (secret != null && hold != null) store.saveHold(payment, requestId, secret!!, hold!!)
            } else {
                demoCall = CallSignal(CallSignal.Kind.UNKNOWN, System.currentTimeMillis())
            }
        },
        onSimulateCall = { demoCall = CallSignal(CallSignal.Kind.UNKNOWN, System.currentTimeMillis() - 52 * 60_000L) },
        onSimulateHangup = {
            if (hold == HoldState.OnCall) hold = HoldMachine.onCallEnded(hold!!, System.currentTimeMillis(), assessment.holdMinutes)
            demoCall = CallSignal(CallSignal.Kind.NONE)
            if (secret != null && hold != null) store.saveHold(payment, requestId, secret!!, hold!!)
        },
        onSpeak = { speak(assessment.reasons.joinToString(" ") { it.text }) }
    )
    return

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("THEHRO", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Text("PRIVATE PAYMENT PROTECTION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("●  LOCAL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Text("Pause the payment.\nThink clearly.", style = MaterialTheme.typography.headlineLarge)
        Text("Thehro gives you time when a payment arrives under pressure.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Payment to protect", style = MaterialTheme.typography.titleLarge)
                Text("${payment.name}\n${payment.vpa}\nRs ${"%,.2f".format(payment.amount)}", style = MaterialTheme.typography.bodyLarge)
                Button(onClick = { qrScanner.launch(Intent(context, QrScannerActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) { Text("Scan a payment QR") }
                OutlinedTextField(value = message, onValueChange = { message = it }, label = { Text("Paste or share the suspicious message") }, modifier = Modifier.fillMaxWidth())
                if (gemmaState.available) {
                    Button(onClick = { gemma.analyze(message) }, enabled = !gemmaState.busy) { Text("Check privately on this phone") }
                }
                if (gemmaState.latencyMs != null) Text("On-device result: ${"%.0f".format(messageScore * 100)}% scam pressure · ${gemmaState.latencyMs} ms", style = MaterialTheme.typography.labelMedium)
                gemmaState.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Call context", style = MaterialTheme.typography.titleLarge)
                Text(if (call.kind == CallSignal.Kind.NONE) "No active call" else "Active call context detected", style = MaterialTheme.typography.bodyLarge)
                if (showAdvanced) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { demoCall = CallSignal(CallSignal.Kind.UNKNOWN, System.currentTimeMillis() - 52 * 60_000L) }) { Text("Simulate call") }
                        OutlinedButton(onClick = {
                            if (hold == HoldState.OnCall) hold = HoldMachine.onCallEnded(hold!!, System.currentTimeMillis(), assessment.holdMinutes)
                            demoCall = CallSignal(CallSignal.Kind.NONE)
                            if (secret != null && hold != null) store.saveHold(payment, requestId, secret!!, hold!!)
                        }) { Text("Simulate hang-up") }
                    }
                    OutlinedButton(onClick = requestRole) { Text("Connect real call signal") }
                    if (gemmaState.available) {
                        OutlinedButton(onClick = { gemma.load() }) { Text("Gemma ready") }
                    } else {
                        OutlinedButton(onClick = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) }, enabled = !importingModel) {
                            Text(if (importingModel) "Importing model…" else "Import private AI model")
                        }
                    }
                }
                if (showAdvanced) Text("Diagnostic risk score ${assessment.score} · ${assessment.level}", style = MaterialTheme.typography.labelLarge)
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Protection", style = MaterialTheme.typography.titleLarge)
                Text(
                    when (hold) {
                        is HoldState.OnCall -> "PAYMENT HELD"
                        is HoldState.Cooling -> "COOLING OFF"
                        is HoldState.Releasable -> "TRUSTED PERSON NEEDED"
                        is HoldState.Released -> "PAYMENT RELEASED"
                        else -> if (assessment.level == app.thehro.core.Level.HOLD) "READY TO HOLD" else "READY TO PAY"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (hold is HoldState.OnCall || hold is HoldState.Cooling) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                assessment.reasons.take(4).forEach { reason: RiskReason -> Text(reason.text) }
                Text("Protection timeline", style = MaterialTheme.typography.titleMedium)
                Text("1  Payment request reviewed")
                Text("2  Risk signals combined: ${assessment.reasons.size}")
                Text(if (call.kind == CallSignal.Kind.NONE) "3  No active call signal" else "3  Active call signal detected")
                Text("4  ${if (assessment.holdMinutes > 0) "Release waits ${assessment.holdMinutes} minutes after hang-up" else "User can verify before continuing"}")
                Spacer(Modifier.height(4.dp))
                when {
                    hold is HoldState.OnCall -> {
                        Text("Held while the suspicious call is active.", style = MaterialTheme.typography.titleMedium)
                        Text("The countdown starts only after hang-up.")
                        Button(onClick = { speak(assessment.reasons.joinToString(" ") { it.text }) }) { Text("Read the warning aloud") }
                    }
                    hold is HoldState.Cooling -> {
                        Text("Cooling off. A call-back resets the pause.", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { hold = HoldMachine.onCall(hold!!); demoCall = CallSignal(CallSignal.Kind.UNKNOWN, System.currentTimeMillis()); store.saveHold(payment, requestId, secret!!, hold!!) }) { Text("Demo caller calls back") }
                    }
                    hold is HoldState.Releasable -> {
                        Text("A trusted person must approve release.", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "Thehro safety check: Rs ${payment.amount} to ${payment.name}. Please speak to me before sharing the release code. Request $requestId") }, "Ask trusted person")) }) { Text("Ask trusted person") }
                        OutlinedButton(onClick = { trustedCode = ReleaseCode.generate(secret!!, requestId, payment) }) { Text("Trusted person confirms") }
                        if (trustedCode.isNotBlank()) Text("Demo guardian code: $trustedCode", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(value = enteredCode, onValueChange = { enteredCode = it.filter(Char::isDigit).take(6) }, label = { Text("Enter release code") })
                        Button(onClick = { if (enteredCode == trustedCode && trustedCode.length == 6) release() }, enabled = enteredCode.length == 6 && trustedCode.isNotBlank()) { Text("Release to UPI") }
                    }
                    hold is HoldState.Released -> Text("Released to the user's chosen UPI app.")
                    assessment.level == app.thehro.core.Level.HOLD -> Button(onClick = ::beginHold) { Text("Hold risky payment") }
                    else -> Button(onClick = { store.recordPayment(payment); context.startActivity(Intent(Intent.ACTION_VIEW, Upi.build(payment))) }) { Text("Continue to UPI app") }
                }
            }
        }
        TextButton(onClick = { showAdvanced = !showAdvanced }, modifier = Modifier.fillMaxWidth()) {
            Text(if (showAdvanced) "Hide test controls" else "Developer / demo controls")
        }
    }
}

@Composable
private fun FinalistHomeScreen(
    screen: String,
    onScreenChange: (String) -> Unit,
    payment: Payment,
    message: String,
    onMessageChange: (String) -> Unit,
    assessment: app.thehro.core.RiskAssessment,
    callActive: Boolean,
    gemmaAvailable: Boolean,
    gemmaBusy: Boolean,
    gemmaLatency: Long?,
    gemmaError: String?,
    importingModel: Boolean,
    onScan: () -> Unit,
    onAnalyze: () -> Unit,
    onImportModel: () -> Unit,
    onBeginHold: () -> Unit,
    onContinue: () -> Unit,
    onAskTrusted: () -> Unit,
    onRequestRole: () -> Unit,
    onToggleCall: () -> Unit,
    onSimulateCall: () -> Unit,
    onSimulateHangup: () -> Unit,
    onSpeak: () -> Unit
) {
    var showTesting by remember { mutableStateOf(false) }
    val surface = Color(0xFFFFFFFF)
    val ink = Color(0xFF132238)
    val navy = Color(0xFF14243A)
    Surface(color = Color(0xFFF4F6F8), modifier = Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(42.dp).background(navy, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Text("T", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Column {
                    Text("THEHRO", style = MaterialTheme.typography.titleLarge, color = ink, fontWeight = FontWeight.Bold)
                    Text("PAYMENT SAFETY / LOCAL", style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
                }
            }
            Surface(color = Color(0xFFE0F4E8), shape = RoundedCornerShape(50.dp)) {
        Text(if (callActive) "●  ON CALL" else "●  READY", modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp), style = MaterialTheme.typography.labelLarge, color = if (callActive) Color(0xFF9A3412) else Color(0xFF17663D))
            }
        }
        Surface(color = navy, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Home" to "home", "Review" to "review", "Trusted" to "guardian").forEach { (label, value) ->
                    val selected = screen == value
                    Surface(color = if (selected) Color(0xFF2E435E) else Color.Transparent, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                        TextButton(onClick = { onScreenChange(value) }, modifier = Modifier.fillMaxWidth()) {
                            Text(label, color = if (selected) Color.White else Color(0xFFB9C6D6))
                        }
                    }
                }
            }
        }

        when (screen) {
            "home" -> {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF0F766E)), shape = RoundedCornerShape(24.dp)) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.size(48.dp).background(Color.White.copy(alpha = .18f), CircleShape), contentAlignment = Alignment.Center) { Text("✓", color = Color.White, style = MaterialTheme.typography.headlineSmall) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("Thehro is watching", style = MaterialTheme.typography.titleLarge, color = Color.White)
                            Text(if (callActive) "A call is active. Review before opening UPI." else "Your payment decisions stay in your hands.", color = Color.White.copy(alpha = .88f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = onRequestRole, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                Text(if (callActive) "Call monitoring settings →" else "Connect automatic call detection →", color = Color.White, style = MaterialTheme.typography.labelLarge)
                            }
                            TextButton(onClick = onToggleCall, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                Text(if (callActive) "End manual call signal" else "I’m on a call · use manual signal", color = Color.White, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                Text("Protect a payment", style = MaterialTheme.typography.headlineSmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { onScreenChange("review"); onScan() }, modifier = Modifier.weight(1f)) { Text("Scan QR") }
                    OutlinedButton(onClick = { onScreenChange("review") }, modifier = Modifier.weight(1f)) { Text("Review UPI") }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("How Thehro decides", style = MaterialTheme.typography.titleLarge)
                        Text("It combines the payment, the message, and the call context. A call alone never proves a scam.", style = MaterialTheme.typography.bodyMedium)
                        Text("Privacy first: Thehro holds the payment instruction, not your money or UPI PIN.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Trusted person", style = MaterialTheme.typography.titleLarge)
                        Text("Someone you trust can check a held payment before it reaches UPI.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { onScreenChange("guardian") }, modifier = Modifier.fillMaxWidth()) { Text("Set up trusted protection") }
                    }
                }
            }
            "review" -> {
                Text("Review before you pay", style = MaterialTheme.typography.headlineSmall)
                Text("Thehro keeps the payment here until you decide.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (callActive) Color(0xFFFFE7C2) else Color(0xFFE8EEF4)), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (callActive) "CALL SIGNAL ACTIVE" else "NO CALL SIGNAL", style = MaterialTheme.typography.titleMedium, color = ink)
                        Text(if (callActive) "A call adds context to this payment review. It does not prove a scam." else "If call detection is unavailable, mark a call manually while reviewing a payment.", style = MaterialTheme.typography.bodyMedium, color = ink)
                        OutlinedButton(onClick = onToggleCall) { Text(if (callActive) "Clear manual call signal" else "I’m on a call") }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Payment", style = MaterialTheme.typography.titleLarge)
                        Text(payment.name, style = MaterialTheme.typography.titleMedium)
                        Text(payment.vpa, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Rs ${"%,.0f".format(payment.amount)}", style = MaterialTheme.typography.headlineSmall)
                        OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text("Scan a different QR") }
                    }
                }
                OutlinedTextField(value = message, onValueChange = onMessageChange, label = { Text("Share the message that came with this payment") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                if (gemmaAvailable) Button(onClick = onAnalyze, enabled = !gemmaBusy && message.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text(if (gemmaBusy) "Checking privately…" else "Check privately on this phone") }
                else OutlinedButton(onClick = onImportModel, enabled = !importingModel, modifier = Modifier.fillMaxWidth()) { Text(if (importingModel) "Setting up private AI…" else "Add optional private AI") }
                gemmaLatency?.let { Text("On-device explanation measured at ${it} ms", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                gemmaError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (assessment.level == app.thehro.core.Level.HOLD) Color(0xFFFFF0D6) else surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("Safety check", style = MaterialTheme.typography.titleLarge)
                        Text(if (assessment.level == app.thehro.core.Level.HOLD) "HIGH RISK — hold this payment" else if (assessment.level == app.thehro.core.Level.CHECK) "CHECK BEFORE PAYING" else "READY TO PAY", style = MaterialTheme.typography.headlineSmall, color = if (assessment.level == app.thehro.core.Level.HOLD) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        assessment.reasons.take(3).forEach { Text(it.text, style = MaterialTheme.typography.bodyMedium) }
                        if (assessment.level == app.thehro.core.Level.HOLD) Button(onClick = onBeginHold, modifier = Modifier.fillMaxWidth()) { Text("Hold risky payment") }
                        else Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text("Continue to UPI") }
                        if (assessment.reasons.isNotEmpty()) OutlinedButton(onClick = onSpeak, modifier = Modifier.fillMaxWidth()) { Text("Hear the explanation") }
                    }
                }
            }
            else -> {
                Text("Trusted person", style = MaterialTheme.typography.headlineSmall)
                Text("A second voice helps break the scammer’s pressure.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("When a payment is held", style = MaterialTheme.typography.titleLarge)
                        Text("The trusted person receives the payee, amount, and reason. They talk to you first, then approve or keep it blocked.", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = onAskTrusted, modifier = Modifier.fillMaxWidth()) { Text("Ask someone I trust") }
                    }
                }
                Text("Pairing and second-device approval are part of the final hardware validation flow.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextButton(onClick = { showTesting = !showTesting }, modifier = Modifier.fillMaxWidth()) { Text(if (showTesting) "Hide testing tools" else "Testing tools") }
        if (showTesting) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFF1F4F3))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("For device validation", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onSimulateCall, modifier = Modifier.weight(1f)) { Text("Test call") }
                        OutlinedButton(onClick = onSimulateHangup, modifier = Modifier.weight(1f)) { Text("Test hang-up") }
                    }
                    OutlinedButton(onClick = onRequestRole, modifier = Modifier.fillMaxWidth()) { Text("Connect real call signal") }
                }
            }
        }
    }
    }
}

@Composable
private fun HoldInterventionScreen(
    payment: Payment,
    state: HoldState,
    assessment: app.thehro.core.RiskAssessment,
    callActive: Boolean,
    remainingMs: Long,
    trustedCode: String,
    enteredCode: String,
    onEnteredCode: (String) -> Unit,
    onAskTrusted: () -> Unit,
    onGenerateCode: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
    speak: () -> Unit
) {
    val amber = Color(0xFFFFB600)
    val ink = Color(0xFF241B08)
    val remainingMinutes = (remainingMs.coerceAtLeast(0) / 60_000).toInt()
    val remainingSeconds = ((remainingMs.coerceAtLeast(0) / 1_000) % 60).toInt()
    Surface(color = amber, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("PAYMENT ON HOLD", style = MaterialTheme.typography.labelLarge, color = ink)
                Text(if (callActive) "●  CALL STILL ON" else "●  COOLING OFF", style = MaterialTheme.typography.labelLarge, color = ink)
            }
            Text("Put the phone down\nfirst.", style = MaterialTheme.typography.headlineLarge, color = ink)
            Text("Rs ${"%,.0f".format(payment.amount)} to ${payment.name} is paused. No money has left your account.", style = MaterialTheme.typography.titleMedium, color = ink)

            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(172.dp).border(7.dp, ink.copy(alpha = .75f), CircleShape).background(amber, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (callActive) "CALL" else "%02d:%02d".format(remainingMinutes, remainingSeconds), style = MaterialTheme.typography.headlineSmall, color = ink)
                        Text(if (callActive) "still active" else "until release", style = MaterialTheme.typography.bodyMedium, color = ink)
                    }
                }
            }

            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Why Thehro stopped this", style = MaterialTheme.typography.titleLarge, color = ink)
                        Text("${assessment.score} / 100", style = MaterialTheme.typography.titleMedium, color = ink)
                    }
                    assessment.reasons.take(4).forEach { reason ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("+${reason.points}", style = MaterialTheme.typography.labelLarge, color = ink)
                            Text(reason.text, style = MaterialTheme.typography.bodyMedium, color = ink)
                        }
                    }
                    OutlinedButton(onClick = speak, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text("Hear why") }
                }
            }

            if (state is HoldState.Releasable) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Trusted person approval", style = MaterialTheme.typography.titleLarge, color = ink)
                        Text("Talk to your trusted person before releasing this payment.", color = ink)
                        Button(onClick = onAskTrusted, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text("Ask someone I trust") }
                        OutlinedButton(onClick = onGenerateCode, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text("Trusted person confirms") }
                        if (trustedCode.isNotBlank()) Text("Demo approval code: $trustedCode", style = MaterialTheme.typography.titleMedium, color = ink)
                        OutlinedTextField(value = enteredCode, onValueChange = onEnteredCode, label = { Text("Enter approval code") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = onRelease, enabled = enteredCode.length == 6 && enteredCode == trustedCode, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text("Release to UPI") }
                    }
                }
            } else {
                Text(if (callActive) "The safety clock starts only after you hang up." else "The cooling period is running. A callback will pause it again.", style = MaterialTheme.typography.titleMedium, color = ink)
                Button(onClick = onCancel, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text("Cancel payment") }
                OutlinedButton(onClick = onAskTrusted, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text("Ask someone I trust") }
            }
        }
    }
}

private fun localMessageScore(message: String): Double {
    val hits = listOf("digital arrest", "do not disconnect", "safe account", "verification account", "transfer", "otp", "anydesk").count { message.contains(it, true) }
    return (hits / 4.0).coerceIn(0.0, 1.0)
}

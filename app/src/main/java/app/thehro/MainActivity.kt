package app.thehro

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.thehro.ai.GemmaAnalyzer
import app.thehro.core.CallSignal
import app.thehro.core.HoldMachine
import app.thehro.core.HoldState
import app.thehro.core.Payment
import app.thehro.core.PaymentHistory
import app.thehro.core.MessageHeuristics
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
    private val callStateKnown = mutableStateOf(false)
    private val callScreeningEnabled = mutableStateOf(false)
    private var activeCallStartedAt: Long? = null
    private lateinit var store: LocalStore
    private var telephony: TelephonyManager? = null
    private var callback: TelephonyCallback? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LocalStore(this)
        tts = TextToSpeech(this) { result ->
            if (result != TextToSpeech.SUCCESS) {
                ttsReady = false
                return@TextToSpeech
            }
            val engine = tts ?: return@TextToSpeech
            val preferred = engine.setLanguage(Locale("en", "IN"))
            val selected = if (preferred == TextToSpeech.LANG_MISSING_DATA || preferred == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            } else preferred
            ttsReady = selected != TextToSpeech.LANG_MISSING_DATA && selected != TextToSpeech.LANG_NOT_SUPPORTED
        }
        val incoming = intent?.data?.let(Upi::parse)
        val sharedText = if (intent?.action == Intent.ACTION_SEND) intent?.getStringExtra(Intent.EXTRA_TEXT) else null
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF1B2A4A),
                    onPrimary = Color.White,
                    secondary = Color(0xFF24375E),
                    background = Color(0xFFEEF1F5),
                    surface = Color.White,
                    surfaceVariant = Color(0xFFE3E9F3),
                    onSurface = Color(0xFF15201E),
                    error = Color(0xFFA8261D)
                ),
                typography = Typography(
                    headlineLarge = TextStyle(fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
                    headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
                    titleLarge = TextStyle(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
                    titleMedium = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
                    bodyLarge = TextStyle(fontSize = 14.sp, lineHeight = 19.sp),
                    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 17.sp),
                    labelLarge = TextStyle(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold)
                )
            ) {
                ThehroScreen(incoming, sharedText, observedCall.value, callStateKnown.value, callScreeningEnabled.value, ::requestPermissionsAndRole, store, speak = { text ->
                    val engine = tts
                    if (!ttsReady || engine == null) {
                        Toast.makeText(this, "Speech isn’t ready. Check that a text-to-speech voice is installed.", Toast.LENGTH_LONG).show()
                    } else if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "thehro") == TextToSpeech.ERROR) {
                        Toast.makeText(this, "Couldn’t play speech. Check your phone’s speech engine and media volume.", Toast.LENGTH_LONG).show()
                    }
                })
            }
        }
    }

    override fun onStart() { super.onStart(); registerCallObserver() }

    override fun onResume() {
        super.onResume()
        val roles = getSystemService(Context.ROLE_SERVICE) as RoleManager
        callScreeningEnabled.value = roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        registerCallObserver()
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            telephony?.let { updateObservedCall(it.callState) }
        }
    }

    override fun onStop() {
        if (Build.VERSION.SDK_INT >= 31) callback?.let { telephony?.unregisterTelephonyCallback(it) }
        callback = null
        super.onStop()
    }

    override fun onDestroy() {
        ttsReady = false
        tts?.stop()
        tts?.shutdown()
        tts = null
        store.close()
        super.onDestroy()
    }

    private fun requestPermissionsAndRole() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 42)
            return
        }
        val roles = getSystemService(Context.ROLE_SERVICE) as RoleManager
        when {
            roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) -> {
                Toast.makeText(this, "Default apps → Caller ID and spam app → Thehro", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
            roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) -> {
                Toast.makeText(this, "Caller ID and spam app settings", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
            else -> {
                Toast.makeText(this, "Choose Thehro under Caller ID & spam", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }
        registerCallObserver()
    }

    private fun registerCallObserver() {
        if (Build.VERSION.SDK_INT < 31 || ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        if (callback != null) return
        telephony = getSystemService(TelephonyManager::class.java)
        callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) = updateObservedCall(state)
        }
        telephony?.registerTelephonyCallback(mainExecutor, callback!!)
        telephony?.let { updateObservedCall(it.callState) }
    }

    private fun updateObservedCall(state: Int) {
        callStateKnown.value = true
        when (state) {
            TelephonyManager.CALL_STATE_IDLE -> {
                activeCallStartedAt = null
                observedCall.value = CallSignal(CallSignal.Kind.NONE)
            }
            TelephonyManager.CALL_STATE_RINGING -> {
                activeCallStartedAt = null
                observedCall.value = CallSignal(CallSignal.Kind.RINGING, contactName = recentCallerName())
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (activeCallStartedAt == null) activeCallStartedAt = System.currentTimeMillis()
                observedCall.value = CallSignal(CallSignal.Kind.UNKNOWN, activeCallStartedAt, recentCallerName())
            }
        }
    }

    private fun recentCallerName(): String? {
        val callPrefs = getSharedPreferences("call_context", MODE_PRIVATE)
        val fresh = System.currentTimeMillis() - callPrefs.getLong("observed_at", 0L) < 120_000
        return if (fresh) callPrefs.getString("contact_name", null) else null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42 && ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) requestPermissionsAndRole()
    }
}

@Composable
private fun ThehroScreen(initial: Payment?, sharedText: String?, observedCall: CallSignal, callStateKnown: Boolean, callScreeningEnabled: Boolean, requestRole: () -> Unit, store: LocalStore, speak: (String) -> Unit, gemma: GemmaAnalyzer = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stored = remember { store.loadHold() }
    val introPrefs = remember { context.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE) }
    var introComplete by remember { mutableStateOf(introPrefs.getBoolean("complete", false)) }
    var showGuidedDemo by remember { mutableStateOf(false) }
    var payment by remember { mutableStateOf(initial ?: stored?.payment ?: Payment("", "", 0.0)) }
    var externalUpiAppAvailable by remember { mutableStateOf(hasExternalUpiApp(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                externalUpiAppAvailable = hasExternalUpiApp(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var productScreen by remember { mutableStateOf(when { initial != null -> "review"; sharedText != null -> "message"; else -> "home" }) }
    var messageReturnScreen by remember { mutableStateOf(if (initial != null) "review" else "scan") }
    var amountInput by remember { mutableStateOf(payment.amount.takeIf { it > 0 }?.let { "%.2f".format(Locale.US, it) } ?: "") }
    var vpaInput by remember { mutableStateOf("") }
    val qrScanner = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let(Upi::parse)?.let {
            payment = it
            amountInput = it.amount.takeIf { amount -> amount > 0 }?.let { amount -> "%.2f".format(Locale.US, amount) } ?: ""
            productScreen = "review"
        }
    }
    var hold by remember { mutableStateOf(stored?.state) }
    var holdCoolingMinutes by remember { mutableStateOf(stored?.coolingMinutes ?: 30) }
    var heldAssessment by remember { mutableStateOf(stored?.assessment) }
    var requestId by remember { mutableStateOf(stored?.requestId ?: "") }
    var secret by remember { mutableStateOf(stored?.secret) }
    var demoCall by remember { mutableStateOf<CallSignal?>(null) }
    var manualCallActive by remember { mutableStateOf(false) }
    var manualCallStartedAt by remember { mutableStateOf<Long?>(null) }
    var message by remember { mutableStateOf(sharedText ?: "") }
    var messageChecked by remember { mutableStateOf(false) }
    var gemmaAnalyzedMessage by remember { mutableStateOf("") }
    var trustedCode by remember { mutableStateOf("") }
    var enteredCode by remember { mutableStateOf("") }
    val trustedPrefs = remember { context.getSharedPreferences("trusted_person", Context.MODE_PRIVATE) }
    var trustedName by remember { mutableStateOf(trustedPrefs.getString("name", "").orEmpty()) }
    var trustedPhone by remember { mutableStateOf(trustedPrefs.getString("phone", "").orEmpty()) }
    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) runCatching {
            val resolver = context.contentResolver
            val id = uri.lastPathSegment ?: error("No contact ID")
            val displayName = resolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else "Trusted person"
            } ?: "Trusted person"
            val phone = resolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?",
                arrayOf(id),
                null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else "" }.orEmpty()
            trustedName = displayName
            trustedPhone = phone
            trustedPrefs.edit().putString("name", displayName).putString("phone", phone).apply()
        }
    }
    val requestContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) contactPicker.launch(null)
        else Toast.makeText(context, "Contacts permission is needed only to select and locally match a trusted person.", Toast.LENGTH_LONG).show()
    }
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
    val call = when {
        manualCallActive -> CallSignal(CallSignal.Kind.MANUAL, manualCallStartedAt)
        demoCall != null -> demoCall!!
        else -> observedCall
    }
    val callActive = call.kind == CallSignal.Kind.UNKNOWN || call.kind == CallSignal.Kind.MANUAL || call.kind == CallSignal.Kind.INTERNET
    val messageCheck = remember(message) { MessageHeuristics.analyze(message) }
    val gemmaResultForCurrentMessage = gemmaAnalyzedMessage == message && gemmaState.latencyMs != null
    val messageScore = if (messageChecked) messageCheck.score else 0.0
    val assessment = RiskEngine.assess(payment, PhoneSignals(call = call, messageScore = messageScore, messageFindings = messageCheck.findings), store.history())

    fun finishIntro(startDemo: Boolean) {
        introPrefs.edit().putBoolean("complete", true).apply()
        introComplete = true
        showGuidedDemo = startDemo
    }

    if (!introComplete) {
        WelcomeScreen(
            onDemo = { finishIntro(true) },
            onReal = { finishIntro(false) }
        )
        return
    }
    if (showGuidedDemo) {
        GuidedDemoScreen(onExit = { showGuidedDemo = false })
        return
    }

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
            if (secret != null) store.saveHold(payment, requestId, secret!!, ticked, holdCoolingMinutes, heldAssessment)
        }
    }

    LaunchedEffect(hold, call.kind, assessment.holdMinutes) {
        val next = when {
            callStateKnown && hold == HoldState.OnCall && !callActive && call.kind != CallSignal.Kind.RINGING ->
                HoldMachine.onCallEnded(hold!!, System.currentTimeMillis(), holdCoolingMinutes)
            callStateKnown && (hold is HoldState.Cooling || hold is HoldState.Releasable) && callActive ->
                HoldMachine.onCall(hold!!)
            else -> hold
        }
        if (next != hold && next != null) {
            hold = next
            if (secret != null) store.saveHold(payment, requestId, secret!!, next, holdCoolingMinutes, heldAssessment)
        }
    }

    fun beginHold() {
        val newSecret = secret ?: ReleaseCode.randomSecret()
        val newRequest = requestId.ifBlank { java.util.UUID.randomUUID().toString().take(12) }
        holdCoolingMinutes = assessment.holdMinutes.coerceIn(1, 60)
        val initialHold = if (callActive) HoldState.OnCall else HoldMachine.onCallEnded(HoldState.OnCall, System.currentTimeMillis(), holdCoolingMinutes)
        secret = newSecret; requestId = newRequest; hold = initialHold; heldAssessment = assessment
        store.saveHold(payment, newRequest, newSecret, initialHold, holdCoolingMinutes, heldAssessment)
    }

    fun openUpiApp(): Boolean {
        val upiIntent = Intent(Intent.ACTION_VIEW, Upi.build(payment))
        val externalApps = context.packageManager.queryIntentActivities(upiIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .filterNot { it.activityInfo.packageName == context.packageName }
        if (externalApps.isEmpty()) {
            Toast.makeText(context, "No UPI app is ready for this payment link yet. Finish setting one up, then try again.", Toast.LENGTH_LONG).show()
            return false
        }
        return runCatching {
            if (externalApps.size == 1) {
                upiIntent.setPackage(externalApps.single().activityInfo.packageName)
                context.startActivity(upiIntent)
            } else {
                val chooser = Intent.createChooser(upiIntent, "Choose a UPI app")
                chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(context, MainActivity::class.java)))
                context.startActivity(chooser)
            }
            store.recordHandoff(payment)
            true
        }.getOrElse {
            Toast.makeText(context, "Could not open a UPI app. Check that one is installed.", Toast.LENGTH_LONG).show()
            false
        }
    }

    fun release() {
        if (!openUpiApp()) return
        hold = HoldState.Released
        store.clearHold()
        heldAssessment = null
    }

    fun cancelHold() {
        hold = HoldState.Cancelled
        store.clearHold()
        heldAssessment = null
    }

    fun askTrusted() {
        val details = "Thehro safety check: Rs ${payment.amount} to ${payment.name}. Please call me to verify this payment before I continue. Request $requestId"
        if (trustedPhone.isNotBlank()) {
            context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(trustedPhone)}")).putExtra("sms_body", details))
        } else {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, details) }, "Ask someone I trust"))
        }
    }

    if (hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable) {
        HoldInterventionScreen(
            payment = payment,
            state = hold!!,
            assessment = heldAssessment ?: assessment,
            callActive = callActive,
            remainingMs = ((hold as? HoldState.Cooling)?.endsAt ?: clockNow) - clockNow,
            trustedCode = trustedCode,
            enteredCode = enteredCode,
            onEnteredCode = { enteredCode = it.filter(Char::isDigit).take(6) },
            onAskTrusted = ::askTrusted,
            onGenerateCode = { trustedCode = ReleaseCode.generate(secret!!, requestId, payment) },
            onRelease = ::release,
            onCancel = ::cancelHold,
            speak = { speak(humanWarning(payment, heldAssessment ?: assessment)) }
        )
        return
    }

    FinalistHomeScreen(
        screen = productScreen,
        onStartDemo = { showGuidedDemo = true },
        onScreenChange = { destination ->
            if (destination == "message") messageReturnScreen = if (productScreen == "review") "review" else "scan"
            productScreen = destination
        },
        messageReturnScreen = messageReturnScreen,
        payment = payment,
        history = store.history(),
        amountInput = amountInput,
        onAmountInput = { value ->
            amountInput = value
            payment = payment.copy(amount = value.toDoubleOrNull() ?: 0.0)
        },
        vpaInput = vpaInput,
        onVpaInput = { vpaInput = it },
        onLoadVpa = {
            val vpa = vpaInput.trim().lowercase(Locale.ROOT)
            if (RiskEngine.isVpa(vpa)) {
                payment = Payment(vpa, vpaInput.trim(), 0.0)
                amountInput = ""
                productScreen = "review"
            }
        },
        message = message,
        onMessageChange = { message = it; messageChecked = false; gemmaAnalyzedMessage = "" },
        messageChecked = messageChecked,
        messageFindings = messageCheck.findings,
        onCheckMessage = {
            messageChecked = true
            gemmaAnalyzedMessage = if (gemmaState.available) message else ""
            if (gemmaState.available) gemma.analyze(message)
        },
        assessment = assessment,
        callActive = callActive,
        callerName = call.contactName,
        callRinging = call.kind == CallSignal.Kind.RINGING,
        externalUpiAppAvailable = externalUpiAppAvailable,
        onRefreshUpiApps = { externalUpiAppAvailable = hasExternalUpiApp(context) },
        callScreeningEnabled = callScreeningEnabled,
        manualCallActive = manualCallActive,
        trustedName = trustedName,
        trustedPhone = trustedPhone,
        onSelectTrusted = {
            if (ActivityCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) contactPicker.launch(null)
            else requestContacts.launch(Manifest.permission.READ_CONTACTS)
        },
        gemmaAvailable = gemmaState.available,
        gemmaBusy = gemmaState.busy,
        gemmaLatency = gemmaState.latencyMs,
        gemmaResult = if (gemmaResultForCurrentMessage) gemmaState.result else "",
        gemmaError = gemmaState.error,
        gemmaAnalyzedMessage = gemmaAnalyzedMessage,
        importingModel = importingModel,
        onScan = { qrScanner.launch(Intent(context, QrScannerActivity::class.java)) },
        onAnalyze = { messageChecked = true; gemmaAnalyzedMessage = message; gemma.analyze(message) },
        onImportModel = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) },
        onBeginHold = ::beginHold,
        onContinue = { openUpiApp() },
        onAskTrusted = ::askTrusted,
        onRequestRole = requestRole,
        onToggleCall = {
            if (manualCallActive) {
                manualCallActive = false
                manualCallStartedAt = null
                if (hold == HoldState.OnCall && observedCall.kind == CallSignal.Kind.NONE && (demoCall?.kind ?: CallSignal.Kind.NONE) == CallSignal.Kind.NONE) hold = HoldMachine.onCallEnded(hold!!, System.currentTimeMillis(), holdCoolingMinutes)
                if (secret != null && hold != null) store.saveHold(payment, requestId, secret!!, hold!!, holdCoolingMinutes, heldAssessment)
            } else {
                manualCallActive = true
                manualCallStartedAt = System.currentTimeMillis()
            }
        },
        onSpeak = { speak(humanWarning(payment, assessment)) }
    )
    return
}

@Composable
private fun FinalistHomeScreen(
    screen: String,
    onStartDemo: () -> Unit,
    onScreenChange: (String) -> Unit,
    messageReturnScreen: String,
    payment: Payment,
    history: List<PaymentHistory>,
    amountInput: String,
    onAmountInput: (String) -> Unit,
    vpaInput: String,
    onVpaInput: (String) -> Unit,
    onLoadVpa: () -> Unit,
    message: String,
    onMessageChange: (String) -> Unit,
    messageChecked: Boolean,
    messageFindings: List<String>,
    onCheckMessage: () -> Unit,
    assessment: app.thehro.core.RiskAssessment,
    callActive: Boolean,
    callRinging: Boolean,
    externalUpiAppAvailable: Boolean,
    onRefreshUpiApps: () -> Unit,
    callerName: String?,
    callScreeningEnabled: Boolean,
    manualCallActive: Boolean,
    trustedName: String,
    trustedPhone: String,
    onSelectTrusted: () -> Unit,
    gemmaAvailable: Boolean,
    gemmaBusy: Boolean,
    gemmaLatency: Long?,
    gemmaResult: String,
    gemmaError: String?,
    gemmaAnalyzedMessage: String,
    importingModel: Boolean,
    onScan: () -> Unit,

    onAnalyze: () -> Unit,
    onImportModel: () -> Unit,
    onBeginHold: () -> Unit,
    onContinue: () -> Unit,
    onAskTrusted: () -> Unit,
    onRequestRole: () -> Unit,
    onToggleCall: () -> Unit,
    onSpeak: () -> Unit
) {
    val surface = Color(0xFFFFFFFF)
    val ink = Color(0xFF1B2A4A)
    val navy = Color(0xFF1B2A4A)
    Surface(color = Color(0xFFEEF1F5), modifier = Modifier.fillMaxSize().imePadding()) {
      Column(Modifier.fillMaxSize()) {
       Column(
        Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).align(Alignment.CenterHorizontally)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
       ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(42.dp).background(navy, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_thehro_mark), contentDescription = "Thehro logo", tint = Color.Unspecified, modifier = Modifier.size(42.dp))
                }
                Column {
                    Text("THEHRO", style = MaterialTheme.typography.titleLarge, color = ink, fontWeight = FontWeight.Bold)
                    Text("PAYMENT SAFETY / LOCAL", style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
                }
            }
            Surface(color = if (callActive || callRinging) Color(0xFFFFF3D4) else Color(0xFFE1F1E8), shape = RoundedCornerShape(50.dp)) {
        Text(when { manualCallActive -> "MANUAL"; callRinging -> "RINGING"; callActive -> "CALL ACTIVE"; callScreeningEnabled -> "CALL READY"; else -> "CALL OFF" }, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium, color = if (callActive || callRinging) Color(0xFF8A5A00) else Color(0xFF1E7A4F), maxLines = 1)
            }
        }
        when (screen) {
            "home" -> {
                Text("Namaste", style = MaterialTheme.typography.headlineSmall, color = Color(0xFF1B2A4A))
                OutlinedButton(onClick = onStartDemo, modifier = Modifier.fillMaxWidth()) { Text("Try the guided demo · simulated, no real payment") }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = when { callActive || callRinging -> Color(0xFFFFF0C7); callScreeningEnabled -> Color(0xFFE1F1E8); else -> Color.White }), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(when { manualCallActive -> "Call context added"; callRinging -> "Phone is ringing"; callActive -> "Call in progress"; callScreeningEnabled -> "Thehro is ready"; else -> "Call detection needs setup" }, style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                        Text(when {
                            manualCallActive -> "You added this signal. Thehro cannot hear call audio."
                            callRinging -> "Answer normally. An unanswered ring alone does not raise payment risk."
                            callActive -> "Android reports a call. The call adds context; it is not proof of a scam."
                            callScreeningEnabled -> "No active call. Call status can add context during a payment review."
                            else -> "Allow call-state access to use this signal during payment review."
                        }, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        if (callActive && callerName != null) Text("Saved contact · $callerName", style = MaterialTheme.typography.labelLarge, color = Color(0xFF1B2A4A))
                        if (!callScreeningEnabled) TextButton(onClick = onRequestRole, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("Set up call detection →") }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HomeActionTile("PAYMENT QR", "Shop, bill or person", "Scan QR", onClick = onScan, modifier = Modifier.weight(1f))
                    HomeActionTile("UPI ID", "Enter name@bank", "Enter UPI ID", onClick = { onScreenChange("upi") }, modifier = Modifier.weight(1f))
                }
                OutlinedButton(onClick = { onScreenChange("scan") }, modifier = Modifier.fillMaxWidth()) { Text("Check a message or choose another check") }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Recently opened in UPI", style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                        Text("Local review history · not a safety guarantee.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                        if (history.isEmpty()) {
                            Text("Your reviewed recipients will appear here.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                        } else {
                            history.take(3).forEach { item ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column {
                                        Text(item.vpa, style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
                                        Text("Recipient seen before", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                                    }
                                    Text("Last Rs ${"%,.0f".format(item.amount)}", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                                }
                            }
                        }
                    }
                }
            }
            "scan" -> {
                Text("Choose what to check", style = MaterialTheme.typography.headlineSmall, color = ink)
                Text("Scan a QR, enter a UPI ID, or check shared text.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                ScanChoiceCard("01 · PAYMENT QR", "Check the recipient and amount", "Open camera", onScan)
                ScanChoiceCard("02 · UPI ID", "Review a recipient without scanning", "Enter a UPI ID") { onScreenChange("upi") }
                ScanChoiceCard("03 · MESSAGE", "Look for pressure tactics in shared text", "Check a message") { onScreenChange("message") }
                Text("Thehro reviews the details before handing a payment to your UPI app.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
            }
            "message" -> {
                Text("Check a message", style = MaterialTheme.typography.headlineSmall, color = ink)
                Text("Paste a message, or in WhatsApp/SMS long-press it and choose Share → Thehro. Thehro checks only the text you share; it cannot verify the sender.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                OutlinedTextField(value = message, onValueChange = onMessageChange, label = { Text("Message text") }, placeholder = { Text("Paste only the message you want checked") }, modifier = Modifier.fillMaxWidth(), minLines = 4)
                Button(onClick = { if (gemmaAvailable) onAnalyze() else onCheckMessage() }, enabled = message.isNotBlank() && !gemmaBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (gemmaBusy) "Checking message…" else if (gemmaAvailable) "Check with on-device Gemma" else "Check message wording")
                }
                if (messageChecked) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (messageFindings.isEmpty()) Color.White else Color(0xFFFFF3D4)), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (messageFindings.isEmpty()) "No warning phrase matched" else "Possible pressure signals", style = MaterialTheme.typography.titleLarge, color = ink)
                            if (messageFindings.isEmpty()) Text("That does not establish that the sender or request is safe.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            else messageFindings.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = ink) }
                            if (messageFindings.isNotEmpty()) Text("Signal, not proof. Verify independently.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        }
                    }
                }
                if (gemmaResult.isNotBlank()) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F3)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Gemma explanation · not the payment decision", style = MaterialTheme.typography.titleMedium, color = ink)
                            Text(gemmaResult, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            gemmaLatency?.let { Text("On-device · ${it} ms", style = MaterialTheme.typography.labelLarge, color = Color(0xFF536079)) }
                        }
                    }
                } else if (gemmaError != null && gemmaAnalyzedMessage == message) {
                    Text(gemmaError, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                } else {
                    Text(if (gemmaAvailable) "Offline wording check stays local. Gemma can add context, not identify the real sender." else "Gemma is not connected in this build. This quick check uses local wording patterns only.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF536079))
                }
                Button(onClick = { onScreenChange(messageReturnScreen) }, modifier = Modifier.fillMaxWidth()) { Text(if (messageReturnScreen == "review") "Return to payment" else "Back to checks") }
            }
            "upi" -> {
                Text("Pay a UPI ID", style = MaterialTheme.typography.headlineSmall, color = Color(0xFF1B2A4A))
                Text("Enter the recipient’s UPI ID. Thehro will ask for the amount before opening your UPI app.", color = Color(0xFF53627C), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(value = vpaInput, onValueChange = onVpaInput, label = { Text("UPI ID") }, placeholder = { Text("name@bank") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(onClick = onLoadVpa, enabled = RiskEngine.isVpa(vpaInput.trim()), modifier = Modifier.fillMaxWidth()) { Text("Review recipient") }
            }
            "review" -> {
                Text("Review before you pay", style = MaterialTheme.typography.headlineSmall)
                Text("Check the details before opening UPI. Thehro never receives your money or UPI PIN.", color = Color(0xFF536079), style = MaterialTheme.typography.bodyMedium)
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Payment", style = MaterialTheme.typography.titleLarge)
                        Text(payment.name, style = MaterialTheme.typography.titleMedium)
                        Text(payment.vpa, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (payment.note.isNotBlank()) Text("QR payment note: ${payment.note}", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        OutlinedTextField(
                            value = amountInput,
                            onValueChange = { value -> if (value.matches(Regex("^\\d{0,8}(\\.\\d{0,2})?$"))) onAmountInput(value) },
                            label = { Text("Amount in rupees") },
                            placeholder = { Text("QR did not include an amount") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        if (payment.amount <= 0.0) Text("Enter the amount you intend to pay. The QR only supplied the payee details.", color = Color(0xFF9A3412), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text("Scan a different QR") }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (assessment.level == app.thehro.core.Level.HOLD) Color(0xFFFFF8E6) else surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("Safety check", style = MaterialTheme.typography.titleLarge)
                        Text(when {
                            payment.amount <= 0 -> "ADD PAYMENT AMOUNT"
                            assessment.level == app.thehro.core.Level.BLOCK -> "PAYMENT DETAILS NEED REVIEW"
                            assessment.level == app.thehro.core.Level.HOLD -> "HIGH RISK — hold this payment"
                            assessment.level == app.thehro.core.Level.CHECK -> "CHECK BEFORE PAYING"
                            else -> "READY TO PAY"
                        }, style = MaterialTheme.typography.headlineSmall, color = when {
                            payment.amount <= 0 -> ink
                            assessment.level == app.thehro.core.Level.HOLD || assessment.level == app.thehro.core.Level.BLOCK -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary
                        })
                        if (payment.amount <= 0) {
                            Text("This QR has no amount. Enter the amount above to assess the payment.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        } else {
                            Text("Signals used for this payment review", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
                            assessment.reasons.forEach { reason -> Text("• ${reason.text}", style = MaterialTheme.typography.bodyMedium) }
                            if (assessment.reasons.isEmpty()) Text("No warning signal matched. This does not prove the recipient is safe.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        }
                        if (payment.amount > 0 && !externalUpiAppAvailable) {
                            Text("No app is ready for this UPI link. Finish setup in any UPI app, then return.", color = Color(0xFF8A5A00), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (assessment.level == app.thehro.core.Level.HOLD) Button(onClick = onBeginHold, modifier = Modifier.fillMaxWidth()) { Text("Hold risky payment") }
                        else if (externalUpiAppAvailable) Button(onClick = onContinue, enabled = payment.amount > 0 && assessment.level != app.thehro.core.Level.BLOCK, modifier = Modifier.fillMaxWidth()) { Text(if (payment.amount <= 0) "Enter amount to continue" else "Continue to UPI app") }
                        else if (payment.amount <= 0) Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("Enter amount to continue") }
                        else OutlinedButton(onClick = onRefreshUpiApps, modifier = Modifier.fillMaxWidth()) { Text("Check again") }
                        if (assessment.reasons.isNotEmpty()) OutlinedButton(onClick = onSpeak, modifier = Modifier.fillMaxWidth()) { Text("Hear the explanation") }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (callActive || callRinging) Color(0xFFFFF3D4) else Color(0xFFE3E9F3)), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(when { manualCallActive -> "MANUAL CALL SIGNAL"; callRinging -> "PHONE IS RINGING"; callActive -> "CALL SIGNAL ACTIVE"; else -> "NO CALL SIGNAL" }, style = MaterialTheme.typography.labelLarge, color = ink)
                        Text(when {
                            manualCallActive -> "You marked this yourself; no call audio is captured."
                            callRinging -> "An unanswered ring is not treated as an active conversation."
                            callActive -> if (callerName != null) "Active call · saved contact: $callerName · no speech captured." else "Android reports a call; its speech is not shared with Thehro."
                            callScreeningEnabled -> "Call metadata is available; speech is not shared."
                            else -> "Call detection is off. You can add context manually."
                        }, style = MaterialTheme.typography.bodyMedium, color = ink)
                        TextButton(onClick = onToggleCall, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(if (manualCallActive) "Clear manual signal" else "Add manual call context") }
                    }
                }
                PaymentRouteCard()
                Text("Screen sharing and remote-control app detection are not connected in this build.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                OutlinedButton(onClick = { onScreenChange("message") }, modifier = Modifier.fillMaxWidth()) { Text(if (messageChecked) "Review checked message signals" else "Check a message about this payment") }
            }
            else -> {
                Text("Trusted person", style = MaterialTheme.typography.headlineSmall)
                Text("Choose one person to call you before a held payment continues.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (trustedName.isBlank()) "No person selected" else trustedName, style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                        Text(if (trustedPhone.isBlank()) "Your choice stays on this phone." else trustedPhone, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Button(onClick = onSelectTrusted, modifier = Modifier.fillMaxWidth()) { Text(if (trustedName.isBlank()) "Choose from contacts" else "Change trusted person") }
                        OutlinedButton(onClick = onAskTrusted, enabled = trustedPhone.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Send a verification request") }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F2)), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("What happens next", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
                        Text("Thehro drafts a request for a call. Remote approval is not connected yet; the release code stays on this phone.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                    }
                }
            }
        }
       }
       Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 4.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
           listOf(Triple(R.drawable.ic_nav_home, "Home", "home"), Triple(R.drawable.ic_nav_scan, "Scan", "scan"), Triple(0, "UPI ID", "upi"), Triple(R.drawable.ic_nav_trusted, "Trusted", "guardian")).forEach { (icon, label, destination) ->
               val selected = when (destination) { "scan" -> screen in setOf("scan", "review", "message"); else -> screen == destination }
               Column(
                   Modifier.weight(1f).clickable {
                       when (destination) {
                           "scan" -> onScreenChange("scan")
                           else -> onScreenChange(destination)
                       }
                   }.padding(vertical = 4.dp),
                   horizontalAlignment = Alignment.CenterHorizontally,
                   verticalArrangement = Arrangement.spacedBy(2.dp)
               ) {
                   Box(Modifier.background(if (selected) Color(0xFFE3E9F3) else Color.Transparent, CircleShape).padding(horizontal = 14.dp, vertical = 4.dp)) {
                       if (icon == 0) Text("₹", style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                       else Icon(painterResource(icon), contentDescription = label, tint = Color.Unspecified, modifier = Modifier.size(24.dp))
                   }
                   Text(label, style = MaterialTheme.typography.labelLarge, color = Color(0xFF53627C))
               }
           }
       }
      }
    }
}

@Composable
private fun PaymentRouteCard() {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("YOUR PAYMENT PATH", style = MaterialTheme.typography.labelLarge, color = Color(0xFF536079))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                PaymentRouteStep("01", "QR", current = false)
                Box(Modifier.weight(1f).height(2.dp).background(Color(0xFFDDE3EB)))
                PaymentRouteStep("02", "THEHRO", current = true)
                Box(Modifier.weight(1f).height(2.dp).background(Color(0xFFDDE3EB)))
                PaymentRouteStep("03", "UPI APP", current = false)
            }
            Text("Funds move only after you confirm in UPI.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF536079))
        }
    }
}

private fun humanWarning(payment: Payment, assessment: app.thehro.core.RiskAssessment): String {
    val amount = "₹${"%,.0f".format(Locale("en", "IN"), payment.amount)}"
    val signal = assessment.reasons.firstOrNull { it.id != "call-context" }?.text
        ?: "this recipient has no earlier handoff in Thehro"
    return "Pause for a moment. You're preparing $amount for ${payment.name.ifBlank { payment.vpa }}. " +
        "Thehro noticed $signal. A call can add pressure, but a call by itself doesn't mean this is a scam. " +
        "Thehro is holding this payment handoff. Take a breath and verify the request with someone you trust."
}

@Composable
private fun WelcomeScreen(onDemo: () -> Unit, onReal: () -> Unit) {
    val ink = Color(0xFF1B2A4A)
    Surface(color = Color(0xFFEEF1F5), modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().widthIn(max = 600.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 30.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(Modifier.size(58.dp).background(ink, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_thehro_mark), contentDescription = "Thehro logo", tint = Color.Unspecified, modifier = Modifier.size(56.dp))
            }
            Text("A pause before you pay.", style = MaterialTheme.typography.headlineLarge, color = ink)
            Text("Thehro reviews a UPI payment before opening your UPI app. If warning signs overlap with a call, it can hold its own payment handoff so you have time to check.", style = MaterialTheme.typography.bodyLarge, color = Color(0xFF536079))
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("What Thehro can use", style = MaterialTheme.typography.titleLarge, color = ink)
                    Text("• A UPI QR or ID you choose to review, plus the amount you enter.")
                    Text("• Cellular call status where Android permission and device support allow. Thehro cannot hear or record the call.")
                    Text("• A message you explicitly paste or share from SMS/WhatsApp. Messages are not read in the background.")
                    Text("• A local wording check. Gemma is optional and only available after a compatible model is imported.")
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D4)), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A few honest limits", style = MaterialTheme.typography.titleLarge, color = ink)
                    Text("Thehro does not stop payments made directly in another app, confirm a transfer succeeded, or detect screen sharing and remote-control apps in real time in this build.", style = MaterialTheme.typography.bodyMedium, color = ink)
                }
            }
            Button(onClick = onDemo, modifier = Modifier.fillMaxWidth()) { Text("Try the guided demo · no real payment") }
            OutlinedButton(onClick = onReal, modifier = Modifier.fillMaxWidth()) { Text("Use Thehro") }
            Text("Demo data stays on this screen and never opens a UPI app.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
        }
    }
}

@Composable
private fun GuidedDemoScreen(onExit: () -> Unit) {
    val ink = Color(0xFF1B2A4A)
    val samplePayment = remember { Payment("demo.receiver@upi", "Sample refund desk", 4_999.0) }
    val sampleMessage = "Your bank account is blocked. Install AnyDesk and share your screen now to receive a refund."
    val messageSignals = remember { MessageHeuristics.analyze(sampleMessage) }
    val demoAssessment = remember {
        RiskEngine.assess(
            samplePayment,
            PhoneSignals(CallSignal(CallSignal.Kind.MANUAL, System.currentTimeMillis() - 4 * 60_000L), messageScore = messageSignals.score, messageFindings = messageSignals.findings),
            emptyList()
        )
    }
    val demoCode = remember { ReleaseCode.generate("thehro-guided-demo-only".toByteArray(), "PRIYA-DEMO", samplePayment) }
    var stage by remember { mutableStateOf(0) }
    var codeEntry by remember { mutableStateOf("") }
    var codeAccepted by remember { mutableStateOf(false) }
    Surface(color = Color(0xFFEEF1F5), modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().widthIn(max = 640.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("GUIDED DEMO · SIMULATED", style = MaterialTheme.typography.labelLarge, color = Color(0xFF9A5C00))
                TextButton(onClick = onExit) { Text("Exit demo") }
            }
            Text("A payment arrives under pressure", style = MaterialTheme.typography.headlineSmall, color = ink)
            Text("This walkthrough uses a sample QR payment, sample message and simulated call. It never launches UPI or saves a payment.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
            when (stage) {
                0 -> {
                    DemoCard("01 · THE MOMENT", "A caller says your bank account is blocked and asks you to scan a refund QR while they keep you on the phone.")
                    Button(onClick = { stage = 1 }, modifier = Modifier.fillMaxWidth()) { Text("See the signals") }
                }
                1 -> {
                    DemoCard("PAYMENT QR", "Payee: ${samplePayment.name}\nUPI ID: ${samplePayment.vpa}\nAmount: ₹${"%,.0f".format(samplePayment.amount)}")
                    DemoCard("SHARED MESSAGE", sampleMessage)
                    DemoCard("CALL CONTEXT", "Simulated active call. It adds context; it does not prove the caller is a scammer.")
                    Button(onClick = { stage = 2 }, modifier = Modifier.fillMaxWidth()) { Text("Review the combined decision") }
                }
                2 -> {
                    DemoCard("THEHRO HOLDS THIS HANDOFF", "${demoAssessment.level} · ${demoAssessment.score}/100\n\n${demoAssessment.reasons.joinToString("\n") { "• ${it.text}" }}")
                    Text("The demo runs the same deterministic Android risk rules. A real UPI payment would remain in Thehro until released; this simulated one cannot be paid.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                    Button(onClick = { stage = 3 }, modifier = Modifier.fillMaxWidth()) { Text("End simulated call · start cooling") }
                }
                3 -> {
                    DemoCard("COOLING PERIOD", "In real use, the default pause is 30 minutes after hang-up (60 minutes for payments of ₹50,000 or more). This demo skips the wait so a judge can see the full flow.")
                    Button(onClick = { stage = 4 }, modifier = Modifier.fillMaxWidth()) { Text("Skip demo wait · ask Priya") }
                }
                else -> {
                    DemoCard("PRIYA · LOCAL DEMO ONLY", "A six-digit code is generated on this same device to demonstrate the screen. No second phone or secure remote approval is involved.")
                    Text("Demo code: $demoCode", style = MaterialTheme.typography.titleLarge, color = ink)
                    OutlinedTextField(value = codeEntry, onValueChange = { codeEntry = it.filter(Char::isDigit).take(6) }, label = { Text("Enter Priya's demo code") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Button(onClick = { codeAccepted = codeEntry == demoCode }, enabled = codeEntry.length == 6, modifier = Modifier.fillMaxWidth()) { Text("Verify demo code") }
                    if (codeAccepted) DemoCard("DEMO COMPLETE", "The local code matched. In real use, this build still needs secure second-device pairing before a trusted person could approve remotely.")
                    OutlinedButton(onClick = { stage = 0; codeEntry = ""; codeAccepted = false }, modifier = Modifier.fillMaxWidth()) { Text("Replay demo") }
                }
            }
            OutlinedButton(onClick = onExit, modifier = Modifier.fillMaxWidth()) { Text("Return to real-use screens") }
        }
    }
}

@Composable
private fun DemoCard(title: String, body: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
        }
    }
}

@Composable
private fun ScanChoiceCard(kicker: String, title: String, action: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(kicker, style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00))
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
            OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(action) }
        }
    }
}

@Composable
private fun HomeActionTile(kicker: String, title: String, action: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(kicker, style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A), minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                Text(action, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun PaymentRouteStep(number: String, title: String, current: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.size(30.dp)
                .background(if (current) Color(0xFFFFF0C7) else Color(0xFFE3E9F3), CircleShape)
                .border(1.dp, if (current) Color(0xFF8A5A00) else Color(0xFFDDE3EB), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(number, style = MaterialTheme.typography.labelLarge, color = if (current) Color(0xFF8A5A00) else Color(0xFF536079))
        }
        Text(title, style = MaterialTheme.typography.labelLarge, color = if (current) Color(0xFF1B2A4A) else Color(0xFF536079))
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
    val amber = Color(0xFFF2A900)
    val ink = Color(0xFF20180A)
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

private fun hasExternalUpiApp(context: Context): Boolean {
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay?pa=check%40thehro&am=1.00&cu=INR"))
    return context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
        .any { it.activityInfo.packageName != context.packageName }
}

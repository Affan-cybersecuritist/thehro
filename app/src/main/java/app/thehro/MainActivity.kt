package app.thehro

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import android.widget.Toast
import android.os.Build
import android.media.AudioManager
import android.os.Bundle
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.telephony.PhoneStateListener
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.stringResource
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
import app.thehro.messages.scamTextModel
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
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_REVIEW_SHARED_MESSAGE = "app.thehro.action.REVIEW_SHARED_MESSAGE"
        /** From the call notification: open Check a call while the caller is still talking. */
        const val ACTION_CHECK_CALL = "app.thehro.action.CHECK_CALL"
        const val ACTION_SCAN_QR = "app.thehro.action.SCAN_QR"
        const val EXTRA_SHARED_MESSAGE = "app.thehro.extra.SHARED_MESSAGE"
    }

    private val observedCall = mutableStateOf(CallSignal(CallSignal.Kind.NONE))
    private val remoteApp = mutableStateOf<String?>(null)
    private var audioModeListener: AudioManager.OnModeChangedListener? = null
    private val callStateKnown = mutableStateOf(false)
    private val callScreeningEnabled = mutableStateOf(false)
    private val messageMonitoringEnabled = mutableStateOf(false)
    private val messageAlertsEnabled = mutableStateOf(false)
    private val sharedMessage = mutableStateOf<String?>(null)
    private val incomingPayment = mutableStateOf<Payment?>(null)
    private val reviewRecentMessage = mutableStateOf(0L)
    private val openCallCheck = mutableStateOf(0L)
    private val openScan = mutableStateOf(0L)
    // Android 15+: someone is recording or sharing this app's screen (AnyDesk, Meet, WhatsApp screen share).
    private val screenRecorded = mutableStateOf(false)
    private var screenRecordingCallback: java.util.function.Consumer<Int>? = null
    private var activeCallStartedAt: Long? = null
    // The phone rang before this call was answered: an incoming call, not one the user dialled.
    private var sawRinging = false
    private lateinit var store: LocalStore
    private var telephony: TelephonyManager? = null
    private var callback: TelephonyCallback? = null
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val callRoleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshCallAndMessageAccess()
        continueSetup()
    }
    /** True while first-run setup walks through permissions; ends at the notification-access screen. */
    private var setupRunning = false
    private fun continueSetup() {
        if (!setupRunning) return
        setupRunning = false
        // Message checks are optional: the calls-only build has no listener, and a phone that blocks it still gets call protection.
        if (!messageMonitoringEnabled.value && !AccessHelp.callsOnly) {
            Toast.makeText(this, getString(R.string.setup_turn_on_thehro), Toast.LENGTH_LONG).show()
            openNotificationListenerSettings()
        }
    }
    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, getString(R.string.notif_denied), Toast.LENGTH_LONG).show()
        refreshCallAndMessageAccess()
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LocalStore(this)
        getSharedPreferences("thehro_mode", MODE_PRIVATE).edit().putBoolean("demo_active", false).apply()
        tts = TextToSpeech(this) { result ->
            if (result != TextToSpeech.SUCCESS) {
                ttsReady = false
                return@TextToSpeech
            }
            val engine = tts ?: return@TextToSpeech
            // Speak in the app's language (hi-IN / ta-IN), falling back to the phone default.
            val preferred = engine.setLanguage(Locale(resources.configuration.locales[0].language, "IN"))
            val selected = if (preferred == TextToSpeech.LANG_MISSING_DATA || preferred == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            } else preferred
            ttsReady = selected != TextToSpeech.LANG_MISSING_DATA && selected != TextToSpeech.LANG_NOT_SUPPORTED
        }
        incomingPayment.value = intent?.data?.let(Upi::parse)
        sharedMessage.value = intent?.getStringExtra(EXTRA_SHARED_MESSAGE)
            ?: if (intent?.action == Intent.ACTION_SEND) intent?.getStringExtra(Intent.EXTRA_TEXT) else null
        reviewRecentMessage.value = if (intent?.action == ACTION_REVIEW_SHARED_MESSAGE) System.currentTimeMillis() else 0L
        openCallCheck.value = if (intent?.action == ACTION_CHECK_CALL) System.currentTimeMillis() else 0L
        openScan.value = if (intent?.action == ACTION_SCAN_QR) System.currentTimeMillis() else 0L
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
                ThehroScreen(incomingPayment.value, sharedMessage.value, observedCall.value, remoteApp.value, callStateKnown.value, callScreeningEnabled.value,
                    screenRecorded = screenRecorded.value, openScan = openScan.value,
                    messageMonitoringEnabled.value, messageAlertsEnabled.value, reviewRecentMessage.value, openCallCheck.value,
                    ::requestPermissionsAndRole, ::requestMessageMonitoring, ::requestMessageAlerts, store, speak = { text ->
                    val engine = tts
                    if (!ttsReady || engine == null) {
                        Toast.makeText(this, getString(R.string.tts_not_ready), Toast.LENGTH_LONG).show()
                    } else if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "thehro") == TextToSpeech.ERROR) {
                        Toast.makeText(this, getString(R.string.tts_failed), Toast.LENGTH_LONG).show()
                    }
                })
            }
        }
    }

    override fun onStart() {
        super.onStart()
        registerCallObserver()
        if (Build.VERSION.SDK_INT >= 35 && checkSelfPermission("android.permission.DETECT_SCREEN_RECORDING") == PackageManager.PERMISSION_GRANTED) {
            val callback = java.util.function.Consumer<Int> { state -> screenRecorded.value = state == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE }
            screenRecordingCallback = callback
            runCatching { screenRecorded.value = windowManager.addScreenRecordingCallback(mainExecutor, callback) == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val audio = getSystemService(AudioManager::class.java)
            audioModeListener = AudioManager.OnModeChangedListener { checkInternetCall() }.also { audio.addOnModeChangedListener(mainExecutor, it) }
        }
    }

    // MODE_IN_COMMUNICATION is how Android reports a VoIP call (WhatsApp, Meet) to any app, no permission needed.
    private fun checkInternetCall() {
        val voip = getSystemService(AudioManager::class.java).mode == AudioManager.MODE_IN_COMMUNICATION
        val kind = observedCall.value.kind
        if (voip && kind == CallSignal.Kind.NONE) {
            val who = app.thehro.telephony.CallGuard.liveCaller(this, internet = true)
            observedCall.value = CallSignal(CallSignal.Kind.INTERNET, System.currentTimeMillis(), trust = who.trust, label = who.label)
        }
        else if (!voip && kind == CallSignal.Kind.INTERNET) observedCall.value = CallSignal(CallSignal.Kind.NONE)
    }

    private fun installedRemoteApp(): String? = mapOf(
        "com.anydesk.anydeskandroid" to "AnyDesk",
        "com.teamviewer.quicksupport.market" to "TeamViewer QuickSupport",
        "com.teamviewer.teamviewer.market.mobile" to "TeamViewer",
        "com.rustdesk.rustdesk" to "RustDesk",
        "com.sand.airdroid" to "AirDroid",
    ).entries.firstOrNull { runCatching { packageManager.getPackageInfo(it.key, 0) }.isSuccess }?.value

    override fun onResume() {
        super.onResume()
        refreshCallAndMessageAccess()
        registerCallObserver()
        remoteApp.value = installedRemoteApp()
        app.thehro.telephony.UpiAppWatch.start(this)
        Thread { app.thehro.data.WebLink.sendHistoryOnce(applicationContext) }.start()
        // Notes contacts saved since the last look, so a number saved this week isn't trusted yet.
        Thread { app.thehro.data.ContactBook.refresh(applicationContext) }.start()
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            callStateKnown.value = false
            observedCall.value = CallSignal(CallSignal.Kind.NONE)
        }
        checkInternetCall()
    }

    override fun onStop() {
        if (Build.VERSION.SDK_INT >= 35) screenRecordingCallback?.let { runCatching { windowManager.removeScreenRecordingCallback(it) } }
        screenRecordingCallback = null
        if (Build.VERSION.SDK_INT >= 31) audioModeListener?.let { getSystemService(AudioManager::class.java).removeOnModeChangedListener(it) }
        audioModeListener = null
        if (Build.VERSION.SDK_INT >= 31) callback?.let { telephony?.unregisterTelephonyCallback(it) }
        else legacyPhoneStateListener?.let { telephony?.listen(it, PhoneStateListener.LISTEN_NONE) }
        callback = null
        legacyPhoneStateListener = null
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let(Upi::parse)?.let {
            incomingPayment.value = it
            sharedMessage.value = null
        }
        val body = intent.getStringExtra(EXTRA_SHARED_MESSAGE)
            ?: if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT) else null
        if (intent.action == ACTION_CHECK_CALL) openCallCheck.value = System.currentTimeMillis()
        if (intent.action == ACTION_SCAN_QR) openScan.value = System.currentTimeMillis()
        if (intent.action == ACTION_REVIEW_SHARED_MESSAGE) {
            sharedMessage.value = null
            reviewRecentMessage.value = System.currentTimeMillis()
        } else {
            reviewRecentMessage.value = 0L
            if (!body.isNullOrBlank()) sharedMessage.value = body
        }
    }

    private fun refreshCallAndMessageAccess() {
        val roles = getSystemService(Context.ROLE_SERVICE) as RoleManager
        val hasPhoneStatePermission = ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        callScreeningEnabled.value = hasPhoneStatePermission && roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        val manager = getSystemService(android.app.NotificationManager::class.java)
        messageAlertsEnabled.value = manager.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        messageMonitoringEnabled.value = manager.isNotificationListenerAccessGranted(
            ComponentName(this, app.thehro.messages.ThehroMessageListenerService::class.java))
        // Android drops the listener after app updates and on some OEMs (Honor); ask it to reconnect every time.
        if (messageMonitoringEnabled.value && !app.thehro.messages.ThehroMessageListenerService.connected) {
            val listener = ComponentName(this, app.thehro.messages.ThehroMessageListenerService::class.java)
            // Toggling the component forces Android to bind it again; requestRebind alone is ignored on some builds.
            packageManager.setComponentEnabledSetting(listener, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            packageManager.setComponentEnabledSetting(listener, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            android.service.notification.NotificationListenerService.requestRebind(listener)
        }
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
        if (!getSharedPreferences("thehro_intro", MODE_PRIVATE).getBoolean("complete", false)) setupRunning = true
        val needed = listOfNotNull(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS, Manifest.permission.RECEIVE_SMS.takeUnless { AccessHelp.callsOnly })
            .filter { ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (Manifest.permission.READ_PHONE_STATE in needed || (needed.isNotEmpty() && !getSharedPreferences("thehro_permissions", MODE_PRIVATE).getBoolean("asked_v2", false))) {
            getSharedPreferences("thehro_permissions", MODE_PRIVATE).edit().putBoolean("asked_v2", true).apply()
            requestPermissions(needed.toTypedArray(), 42)
            return
        }
        val roles = getSystemService(Context.ROLE_SERVICE) as RoleManager
        if (roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
            callRoleLauncher.launch(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
        } else {
            if (!roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) Toast.makeText(this, getString(R.string.no_call_screening_role), Toast.LENGTH_LONG).show()
            continueSetup()
        }
        registerCallObserver()
    }

    private fun requestMessageMonitoring() {
        openNotificationListenerSettings()
    }

    private fun requestMessageAlerts() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            val prefs = getSharedPreferences("thehro_message_permissions", MODE_PRIVATE)
            val alreadyAsked = prefs.getBoolean("post_notifications_asked", false)
            if (!alreadyAsked || ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.POST_NOTIFICATIONS)) {
                prefs.edit().putBoolean("post_notifications_asked", true).apply()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openMessageAppNotificationSettings()
            }
        } else {
            openMessageAppNotificationSettings()
        }
    }

    private fun openMessageAppNotificationSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
            .onFailure { Toast.makeText(this, getString(R.string.open_app_notif_settings), Toast.LENGTH_LONG).show() }
    }

    private fun openNotificationListenerSettings() {
        if (AccessHelp.callsOnly) return
        AccessHelp.markListenerTried(this)
        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { Toast.makeText(this, getString(R.string.open_notif_access), Toast.LENGTH_LONG).show() }
    }

    private fun registerCallObserver() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        if (callback != null || legacyPhoneStateListener != null) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return
        telephony = getSystemService(TelephonyManager::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = updateObservedCall(state)
                }
                telephony?.registerTelephonyCallback(mainExecutor, callback!!)
            } else {
                legacyPhoneStateListener = object : PhoneStateListener() {
                    @Deprecated("Required for Android 10 and 11")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) = updateObservedCall(state)
                }
                @Suppress("DEPRECATION")
                telephony?.listen(legacyPhoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
            }
            telephony?.let { updateObservedCall(it.callState) }
        } catch (_: SecurityException) {
            callback?.let { runCatching { telephony?.unregisterTelephonyCallback(it) } }
            legacyPhoneStateListener?.let { listener ->
                @Suppress("DEPRECATION")
                runCatching { telephony?.listen(listener, PhoneStateListener.LISTEN_NONE) }
            }
            callback = null
            legacyPhoneStateListener = null
            callStateKnown.value = false
        }
    }

    private fun updateObservedCall(state: Int) {
        callStateKnown.value = true
        when (state) {
            TelephonyManager.CALL_STATE_IDLE -> {
                val callPrefs = getSharedPreferences("phone_call_state", MODE_PRIVATE)
                val recordedStart = callPrefs.getLong("started_at", activeCallStartedAt ?: 0L)
                if (observedCall.value.kind == CallSignal.Kind.UNKNOWN && callPrefs.getLong("ended_at", 0L) < recordedStart) {
                    callPrefs.edit().putString("state", TelephonyManager.EXTRA_STATE_IDLE)
                        .putLong("ended_at", System.currentTimeMillis()).apply()
                }
                activeCallStartedAt = null
                sawRinging = false
                observedCall.value = CallSignal(CallSignal.Kind.NONE)
                checkInternetCall()
            }
            TelephonyManager.CALL_STATE_RINGING -> {
                activeCallStartedAt = null
                sawRinging = true
                observedCall.value = CallSignal(CallSignal.Kind.RINGING)
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (activeCallStartedAt == null) activeCallStartedAt = System.currentTimeMillis()
                val callPrefs = getSharedPreferences("call_context", MODE_PRIVATE)
                val fresh = System.currentTimeMillis() - callPrefs.getLong("observed_at", 0L) < 120_000
                val saved = if (fresh && callPrefs.contains("saved_contact")) callPrefs.getBoolean("saved_contact", false) else null
                // Who is on the line: picked trusted person, an older saved contact, or anyone else. A call the user dialled has no number on Android.
                val who = app.thehro.telephony.CallGuard.liveCaller(this, internet = false)
                observedCall.value = CallSignal(CallSignal.Kind.UNKNOWN, activeCallStartedAt, saved, fresh && callPrefs.getBoolean("international", false),
                    if (fresh) callPrefs.getInt("reports", 0) else 0, if (fresh) callPrefs.getInt("recent_calls", 0) else 0,
                    outgoing = !(sawRinging || who.incoming), trust = who.trust, label = who.label)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42 && ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) requestPermissionsAndRole()
        if (requestCode == 43) refreshCallAndMessageAccess()
    }
}

@Composable
private fun ThehroScreen(initial: Payment?, sharedText: String?, observedCall: CallSignal, remoteApp: String?, callStateKnown: Boolean, callScreeningEnabled: Boolean,
                          screenRecorded: Boolean = false, openScan: Long = 0L,
                          messageMonitoringEnabled: Boolean, messageAlertsEnabled: Boolean, reviewRecentMessage: Long, openCallCheck: Long,
                          requestRole: () -> Unit, requestMessageMonitoring: () -> Unit, requestMessageAlerts: () -> Unit,
                          store: LocalStore, speak: (String) -> Unit, gemma: GemmaAnalyzer = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stored = remember { store.loadHold() }
    val introPrefs = remember { context.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE) }
    val holdTimingPrefs = remember { context.getSharedPreferences("thehro_call_hold", Context.MODE_PRIVATE) }
    var introComplete by remember { mutableStateOf(introPrefs.getBoolean("complete", false)) }
    var demoMode by remember { mutableStateOf(false) }
    val storedHoldActive = stored?.state.let { it is HoldState.OnCall || it is HoldState.Cooling || it is HoldState.Releasable }
    var payment by remember { mutableStateOf((if (storedHoldActive) stored?.payment else initial) ?: stored?.payment ?: Payment("", "", 0.0)) }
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
    var productScreen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(when { initial != null -> "review"; sharedText != null -> "message"; else -> "home" }) }
    var screenHistory by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(listOf<String>()) }
    var messageReturnScreen by remember { mutableStateOf(if (initial != null) "review" else "scan") }
    var amountInput by remember { mutableStateOf(payment.amount.takeIf { it > 0 }?.let { "%.2f".format(Locale.US, it) } ?: "") }
    var vpaInput by remember { mutableStateOf("") }
    var qrFromImage by remember { mutableStateOf(false) }
    var pendingLink by remember { mutableStateOf<String?>(null) }
    val qrScanner = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.toString()?.takeIf(app.thehro.data.WebLink::isLink)?.let { pendingLink = it; return@rememberLauncherForActivityResult }
        result.data?.data?.let(Upi::parse)?.let {
            qrFromImage = result.data?.getBooleanExtra("from_image", false) == true
            payment = it
            // A QR scanned while a call is on, or just after, becomes part of that call's story.
            app.thehro.data.CallStoryStore.add(context, app.thehro.core.CallStory.Kind.QR, listOf(it.name, it.vpa).filter(String::isNotBlank).joinToString(" · "))
            amountInput = it.amount.takeIf { amount -> amount > 0 }?.let { amount -> "%.2f".format(Locale.US, amount) } ?: ""
            productScreen = "review"
        }
    }
    // "Scan the QR with Thehro first" on the pause screen over Google Pay or PhonePe opens the scanner straight away.
    LaunchedEffect(openScan) { if (openScan > 0L) qrScanner.launch(Intent(context, QrScannerActivity::class.java)) }
    var hold by remember { mutableStateOf(stored?.state) }
    // The user can step away from a held payment to use the rest of Thehro; the hold keeps running.
    var holdHidden by remember { mutableStateOf(false) }
    var holdCoolingMinutes by remember { mutableStateOf(stored?.coolingMinutes ?: 30) }
    var heldAssessment by remember { mutableStateOf(stored?.assessment) }
    var requestId by remember { mutableStateOf(stored?.requestId ?: "") }
    var secret by remember { mutableStateOf(stored?.secret) }
    var demoCall by remember { mutableStateOf<CallSignal?>(null) }
    var manualCallActive by remember { mutableStateOf(false) }
    var callAnswers by remember { mutableStateOf(setOf<String>()) }
    var manualCallStartedAt by remember { mutableStateOf<Long?>(null) }
    var message by remember { mutableStateOf(sharedText ?: "") }
    var messageChecked by remember { mutableStateOf(false) }
    var sharedMessageLinkedVpa by remember { mutableStateOf<String?>(null) }
    var sharedMessageArmed by remember { mutableStateOf(false) }
    var automaticMessageSignal by remember { mutableStateOf(app.thehro.data.AutomaticMessageSignalStore.loadRecent(context)) }
    var gemmaAnalyzedMessage by remember { mutableStateOf("") }
    var trustedCode by remember { mutableStateOf("") }
    var enteredCode by remember { mutableStateOf("") }
    val trustedPrefs = remember { context.getSharedPreferences("trusted_person", Context.MODE_PRIVATE) }
    pendingLink?.let { raw ->
        val linkScope = rememberCoroutineScope()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingLink = null },
            title = { Text(s(R.string.link_title)) },
            text = { Text(s(R.string.link_body)) },
            confirmButton = { Button(onClick = {
                pendingLink = null
                val trusted = trustedPrefs.getString("name", null)
                linkScope.launch {
                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        app.thehro.data.WebLink.link(context, raw, trusted, callScreeningEnabled, messageMonitoringEnabled)
                    }
                    Toast.makeText(context, context.getString(if (ok) R.string.link_ok else R.string.link_fail), Toast.LENGTH_LONG).show()
                }
            }) { Text(s(R.string.sign_in)) } },
            dismissButton = { TextButton(onClick = { pendingLink = null }) { Text(s(R.string.cancel)) } },
        )
    }
    var trustedName by remember { mutableStateOf(trustedPrefs.getString("name", "").orEmpty()) }
    var trustedPhone by remember { mutableStateOf(trustedPrefs.getString("phone", "").orEmpty()) }
    // One secret shared with the trusted person's phone through the pairing link; only their phone can then make release codes.
    var pairingSecret by remember { mutableStateOf(trustedPrefs.getString("pair_secret", null)?.let { runCatching { app.thehro.security.SecretVault().decrypt(it) }.getOrNull() }) }
    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) runCatching {
            val resolver = context.contentResolver
            val id = uri.lastPathSegment ?: error("No contact ID")
            val displayName = resolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else context.getString(R.string.trusted_person)
            } ?: context.getString(R.string.trusted_person)
            val phone = resolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?",
                arrayOf(id),
                null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else "" }.orEmpty()
            trustedName = displayName
            trustedPhone = phone
            pairingSecret = null // a new person needs a new pairing link
            trustedPrefs.edit().putString("name", displayName).putString("phone", phone).remove("pair_secret").apply()
        }
    }
    val requestContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) contactPicker.launch(null)
        else Toast.makeText(context, context.getString(R.string.contacts_needed), Toast.LENGTH_LONG).show()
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
    // Block screenshots and screen sharing (AnyDesk, Meet) of real payment screens; demo stays recordable.
    val secureNeeded = !demoMode && !BuildConfig.DEMO_CAPTURE && (productScreen == "review" || hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable)
    DisposableEffect(secureNeeded) {
        val window = (context as? android.app.Activity)?.window
        if (secureNeeded) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { }
    }
    val call = when {
        manualCallActive -> CallSignal(CallSignal.Kind.MANUAL, manualCallStartedAt)
        demoCall != null -> demoCall!!
        else -> observedCall
    }
    // The manual signal is for phones where Thehro can't see calls; once it can, a forgotten toggle must not keep saying "on a call".
    LaunchedEffect(callStateKnown, demoMode) { if (callStateKnown && !demoMode) { manualCallActive = false; manualCallStartedAt = null } }
    val callActive = call.kind == CallSignal.Kind.UNKNOWN || call.kind == CallSignal.Kind.MANUAL || call.kind == CallSignal.Kind.INTERNET
    val paymentHistory = if (demoMode) emptyList() else store.history()
    val messageCheck = remember(message) { MessageHeuristics.analyze(message, context.scamTextModel()) }
    val gemmaResultForCurrentMessage = gemmaAnalyzedMessage == message && gemmaState.latencyMs != null
    val sharedMessageLinkedToPayment = messageChecked && (demoMode ||
        app.thehro.core.AutomaticMessageMonitor.appliesToPayment(sharedMessageLinkedVpa, payment.vpa))
    // Any warning message seen in the last 30 minutes applies automatically; no manual linking step.
    val riskMessageSignal = automaticMessageSignal?.takeIf { !demoMode }
    // The call that just ended, for half an hour: "pay before I call back" is part of the same scam.
    val recentCall = remember(clockNow / 5_000, callActive, demoMode) { if (demoMode || callActive) null else app.thehro.telephony.CallGuard.lastCall(context, clockNow) }
    // What the user told Thehro about the caller still holds right after hang-up; it is forgotten once that call is half an hour old.
    // The hang-up is recorded by a receiver a moment after the screen sees it, so wait before deciding there is no recent call.
    LaunchedEffect(callActive, demoMode) {
        if (callActive) return@LaunchedEffect
        delay(20_000)
        while (!demoMode && app.thehro.telephony.CallGuard.lastCall(context) != null) delay(60_000)
        callAnswers = emptySet()
    }
    val messageScore = maxOf(if (sharedMessageLinkedToPayment) messageCheck.score else 0.0, riskMessageSignal?.score ?: 0.0)
    // This UPI ID turned up in any scam-style message of the last 7 days, not only the latest one.
    val inboxScamVpa = remember(payment.vpa, demoMode) {
        !demoMode && RiskEngine.isVpa(payment.vpa) && app.thehro.data.MessageInbox.load(context).any {
            it.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD && it.verdict != "safe" && it.text.contains(payment.vpa.trim(), ignoreCase = true)
        }
    }
    val paymentMessageFindings = (if (sharedMessageLinkedToPayment) messageCheck.findings else emptyList())
        .plus(riskMessageSignal?.findings.orEmpty()).distinct().take(4)
    val messageFindings = if (messageChecked) messageCheck.findings else emptyList()
    var communityReports by remember { mutableStateOf(0) }
    var reportedVpa by remember { mutableStateOf<String?>(null) }
    var communityChecked by remember { mutableStateOf(false) }
    // Continue waits for the community lookup (at most a few seconds), so a UPI ID many people reported can't slip through on a fast tap.
    var communityPending by remember { mutableStateOf(false) }
    LaunchedEffect(payment.vpa, demoMode) {
        communityReports = 0
        communityChecked = false
        communityPending = !demoMode && RiskEngine.isVpa(payment.vpa)
        // The pay button waits for the lookup at most 8 s; a slow network must not hold the person's own payment hostage.
        if (communityPending) kotlinx.coroutines.withTimeoutOrNull(8_000) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { app.thehro.data.CommunityReports.count(payment.vpa) }.await()
        }.let { communityReports = it ?: 0; communityChecked = it != null }
        communityPending = false
    }
    val payeeIsCaller = !demoMode && app.thehro.telephony.CallGuard.recentUnknownCaller(context)?.let { payment.vpa.substringBefore('@').filter(Char::isDigit).contains(it) } == true
    // The caller and the message are one story when the warning message, or a message carrying this UPI ID, came from the number that called.
    val messageFromCaller = remember(payment.vpa, riskMessageSignal?.senders, clockNow / 15_000, demoMode) {
        if (demoMode) false else app.thehro.telephony.CallGuard.recentCaller(context)?.keys.orEmpty().let { callerKeys ->
            callerKeys.isNotEmpty() && (riskMessageSignal?.senders.orEmpty().any { it in callerKeys } ||
                (RiskEngine.isVpa(payment.vpa) && app.thehro.data.MessageInbox.load(context).any {
                    System.currentTimeMillis() - it.at < 60 * 60_000 && app.thehro.data.MessageInbox.senderKey(it.sender) in callerKeys && it.text.contains(payment.vpa.trim(), ignoreCase = true)
                }))
        }
    }
    val assessment = RiskEngine.assess(payment, PhoneSignals(payeeIsCaller = payeeIsCaller, communityReports = communityReports, call = call,
        screenRecorded = screenRecorded && !demoMode,
        recentCall = recentCall, messageFromCaller = messageFromCaller, remoteApp = if (demoMode) null else remoteApp, messageScore = messageScore, messageFindings = paymentMessageFindings,
        callAnswers = callAnswers, messageAt = riskMessageSignal?.observedAt ?: (if (sharedMessageLinkedToPayment) System.currentTimeMillis() else null),
        messageVpas = (riskMessageSignal?.vpas.orEmpty() + (if (messageChecked) messageCheck.vpas else emptyList()) + listOfNotNull(payment.vpa.takeIf { inboxScamVpa })).toSet(), qrFromImage = qrFromImage), paymentHistory)

    fun startDemo() {
        // The demo replaces the on-screen payment and pauses message checks: never while a real payment is held.
        if (!demoMode && (hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable)) {
            Toast.makeText(context, context.getString(R.string.finish_hold_first), Toast.LENGTH_LONG).show()
            return
        }
        demoMode = true
        context.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).edit().putBoolean("demo_active", true).apply()
        payment = Payment("sample.refund@upi", "Sample refund desk", 4_999.0)
        amountInput = "4999"
        message = "Your bank account is blocked. Install AnyDesk and share your screen now to receive a refund."
        messageChecked = true
        sharedMessageLinkedVpa = null
        sharedMessageArmed = false
        gemmaAnalyzedMessage = ""
        manualCallActive = true
        manualCallStartedAt = System.currentTimeMillis() - 4 * 60_000L
        demoCall = null
        trustedCode = ""
        enteredCode = ""
        hold = null
        heldAssessment = null
        productScreen = "home"
    }

    fun exitDemo() {
        demoMode = false
        context.getSharedPreferences("thehro_mode", Context.MODE_PRIVATE).edit().putBoolean("demo_active", false).apply()
        payment = initial ?: Payment("", "", 0.0)
        amountInput = payment.amount.takeIf { it > 0 }?.let { "%.2f".format(Locale.US, it) } ?: ""
        message = sharedText ?: ""
        messageChecked = false
        sharedMessageLinkedVpa = null
        sharedMessageArmed = false
        manualCallActive = false
        manualCallStartedAt = null
        demoCall = null
        trustedCode = ""
        enteredCode = ""
        hold = null
        heldAssessment = null
        secret = null
        requestId = ""
        productScreen = "home"
    }

    fun finishIntro(startDemo: Boolean) {
        introPrefs.edit().putBoolean("complete", true).apply()
        introComplete = true
        if (startDemo) startDemo()
    }

    if (!introComplete) {
        WelcomeScreen(
            onDemo = { finishIntro(true) },
            onReal = { requestRole(); finishIntro(false) } // setup chain starts while the intro is still unfinished
        )
        return
    }
    LaunchedEffect(sharedText) {
        if (!sharedText.isNullOrBlank()) {
            if (productScreen == "review") messageReturnScreen = "review"
            message = sharedText
            messageChecked = true
            sharedMessageLinkedVpa = null
            sharedMessageArmed = false
            productScreen = "message"
        }
    }
    LaunchedEffect(initial) {
        val holdActive = hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable
        // Never let a new payment link overwrite the payment that is on hold.
        if (initial != null && holdActive && initial != payment) {
            Toast.makeText(context, context.getString(R.string.already_on_hold), Toast.LENGTH_LONG).show()
        } else if (initial != null) {
            payment = initial
            app.thehro.data.CallStoryStore.add(context, app.thehro.core.CallStory.Kind.PAY_LINK, listOf(initial.name, initial.vpa).filter(String::isNotBlank).joinToString(" · "))
            amountInput = initial.amount.takeIf { it > 0 }?.let { "%.2f".format(Locale.US, it) } ?: ""
            message = ""
            messageChecked = false
            sharedMessageLinkedVpa = null
            sharedMessageArmed = false
            productScreen = "review"
            messageReturnScreen = "review"
        }
    }
    LaunchedEffect(openCallCheck) { if (openCallCheck > 0L) productScreen = "callcheck" }
    LaunchedEffect(reviewRecentMessage) {
        if (reviewRecentMessage > 0L) {
            message = ""
            // The notification signal is rendered separately; it is not an analysis of
            // an empty text field and must not produce a misleading "no phrase matched".
            messageChecked = false
            productScreen = "message"
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            clockNow = System.currentTimeMillis()
            automaticMessageSignal = app.thehro.data.AutomaticMessageSignalStore.loadRecent(context, clockNow)
            delay(1_000)
        }
    }
    LaunchedEffect(productScreen, payment.vpa, automaticMessageSignal?.linkedToNextPayment, automaticMessageSignal?.linkedVpa, demoMode) {
        val signal = automaticMessageSignal
        if (!demoMode && productScreen == "review" && signal?.linkedToNextPayment == true &&
            signal.linkedVpa.isNullOrBlank() && payment.vpa.isNotBlank()) {
            app.thehro.data.AutomaticMessageSignalStore.linkToPayment(context, payment.vpa)
            automaticMessageSignal = app.thehro.data.AutomaticMessageSignalStore.loadRecent(context, clockNow)
        }
    }
    LaunchedEffect(productScreen, payment.vpa, sharedMessageArmed, demoMode) {
        if (!demoMode && productScreen == "review" && sharedMessageArmed && messageChecked && payment.vpa.isNotBlank()) {
            sharedMessageLinkedVpa = payment.vpa
            sharedMessageArmed = false
        }
    }
    val ticked = hold?.let { HoldMachine.tick(it, clockNow) }

    LaunchedEffect(ticked) {
        if (ticked != null && ticked != hold) {
            hold = ticked
            if (!demoMode && secret != null) store.saveHold(payment, requestId, secret!!, ticked, holdCoolingMinutes, heldAssessment)
        }
    }

    // callStateKnown is a key too: returning to Thehro re-registers the call listener, and a hang-up seen in that gap must still start the wait.
    LaunchedEffect(hold, call.kind, assessment.holdMinutes, callStateKnown) {
        val next = when {
            callStateKnown && hold == HoldState.OnCall && !callActive && call.kind != CallSignal.Kind.RINGING ->
                run {
                    val now = System.currentTimeMillis()
                    val startedAt = holdTimingPrefs.getLong("started_at", 0L)
                    val recordedEnd = context.getSharedPreferences("phone_call_state", Context.MODE_PRIVATE).getLong("ended_at", 0L)
                    val endedAt = recordedEnd.takeIf { it >= startedAt && it <= now } ?: now
                    HoldMachine.onCallEnded(hold!!, endedAt, holdCoolingMinutes)
                }
            // A call back restarts the wait; the user's own call to check on someone, or a call with their trusted person, doesn't.
            callStateKnown && (hold is HoldState.Cooling || hold is HoldState.Releasable) && callActive && HoldMachine.resetsWait(call) ->
                HoldMachine.onCall(hold!!)
            else -> hold
        }
        if (next != hold && next != null) {
            hold = next
            if (!demoMode && secret != null) store.saveHold(payment, requestId, secret!!, next, holdCoolingMinutes, heldAssessment)
        }
    }

    // What the trusted person's page needs to show the payment and make its code; it travels only inside the encrypted alert.
    fun holdRequest() = org.json.JSONObject().put("id", requestId).put("vpa", payment.vpa).put("name", payment.name).put("amount", "%.2f".format(java.util.Locale.US, payment.amount))
        .put("newPayee", store.history().none { it.vpa.equals(payment.vpa, true) }).put("by", context.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).getString("user_name", "").orEmpty().ifBlank { "Your family member" })
        .apply {
            // The trusted person's page shows this under "During"; the request is usually sent after hang-up, so it uses the call saved at hold time.
            val started = holdTimingPrefs.getLong("call_started", 0)
            if (started > 0) {
                val ended = context.getSharedPreferences("call_context", Context.MODE_PRIVATE).getLong("last_ended_at", 0).takeIf { !callActive && it >= started } ?: System.currentTimeMillis()
                put("callMins", maxOf(1L, (ended - started) / 60_000)).put("callKind", holdTimingPrefs.getString("call_kind", "unknown")).put("callAfter", holdTimingPrefs.getBoolean("call_after", false))
            }
        }

    fun beginHold() {
        holdHidden = false
        app.thehro.data.CallStoryStore.add(context, app.thehro.core.CallStory.Kind.PAYMENT_HELD, "₹${amountInput.ifBlank { "0" }} · ${payment.vpa}")
        val newSecret = secret ?: pairingSecret ?: ReleaseCode.randomSecret()
        val newRequest = requestId.ifBlank { java.util.UUID.randomUUID().toString().take(12) }
        holdCoolingMinutes = assessment.holdMinutes.coerceIn(1, 60)
        val initialHold = if (callActive) HoldState.OnCall else HoldMachine.onCallEnded(HoldState.OnCall, System.currentTimeMillis(), holdCoolingMinutes)
        val now = System.currentTimeMillis()
        val callKind = { internet: Boolean, trust: app.thehro.core.CallerTrust -> if (internet) "internet" else if (trust != app.thehro.core.CallerTrust.UNKNOWN) "contact" else "unknown" }
        // The call this payment was held on, or the one that had just ended, for the trusted person's page.
        val (callStarted, kind, after) = when {
            callActive -> Triple(call.startedAt ?: now, callKind(call.kind == CallSignal.Kind.INTERNET, call.trust), false)
            recentCall != null -> Triple(recentCall.endedAt - recentCall.minutes * 60_000, callKind(false, recentCall.trust), true)
            else -> Triple(0L, null, false)
        }
        holdTimingPrefs.edit().putLong("started_at", now).putLong("call_started", callStarted).putString("call_kind", kind).putBoolean("call_after", after).apply()
        secret = newSecret; requestId = newRequest; hold = initialHold; heldAssessment = assessment
        if (!demoMode) {
            store.saveHold(payment, newRequest, newSecret, initialHold, holdCoolingMinutes, heldAssessment)
            app.thehro.data.ActivityLog.add(context, "payment", true, "Held Rs ${"%.2f".format(Locale.US, payment.amount)} to ${payment.name.ifBlank { payment.vpa }}",
                assessment.reasons.maxByOrNull { it.points }?.text.orEmpty())
            scope.launch { app.thehro.data.CommunityReports.alertTrusted(context, "hold", "Payment stopped: Rs ${"%.2f".format(Locale.US, payment.amount)} to ${payment.name}",
                "${payment.vpa}\n" + assessment.reasons.sortedByDescending { it.points }.take(2).joinToString("\n") { it.text },
                if (pairingSecret != null && pairingSecret.contentEquals(newSecret)) org.json.JSONObject().put("req", holdRequest()) else null) }
            if (riskMessageSignal != null) {
                app.thehro.data.AutomaticMessageSignalStore.consume(context)
                automaticMessageSignal = null
            }
            if (sharedMessageLinkedToPayment) {
                sharedMessageLinkedVpa = null
                sharedMessageArmed = false
            }
        }
    }

    // A payee counts as known at once only when nothing but "first payment" stood out; one paid under warning signs, or a tiny
    // "verification" payment around a call, counts only from tomorrow.
    fun knownFrom(): Long {
        val now = System.currentTimeMillis()
        val warned = assessment.reasons.any { it.id !in setOf("new-payee", "qr-image") } || callActive || recentCall != null
        return if (warned) now + 24 * 60 * 60_000L else now
    }

    fun openUpiApp(how: String = "Checked by Thehro, then opened in your UPI app · ${payment.vpa}", knownFrom: Long = System.currentTimeMillis()): Boolean {
        if (demoMode) {
            Toast.makeText(context, context.getString(R.string.demo_no_upi), Toast.LENGTH_LONG).show()
            return false
        }
        app.thehro.data.CallStoryStore.add(context, app.thehro.core.CallStory.Kind.PAYMENT_CHECKED, "₹${amountInput.ifBlank { "0" }} · ${payment.vpa}")
        val upiIntent = upiIntents(context, Upi.build(payment)).firstOrNull() ?: Intent(Intent.ACTION_VIEW, Upi.build(payment))
        val externalApps = context.packageManager.queryIntentActivities(upiIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .filterNot { it.activityInfo.packageName == context.packageName }
        if (externalApps.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.no_upi_ready), Toast.LENGTH_LONG).show()
            return false
        }
        return runCatching {
            if (externalApps.size == 1) {
                upiIntent.setPackage(externalApps.single().activityInfo.packageName)
                context.startActivity(upiIntent)
            } else {
                val chooser = Intent.createChooser(upiIntent, context.getString(R.string.choose_upi_app))
                chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(context, MainActivity::class.java)))
                context.startActivity(chooser)
            }
            store.recordHandoff(payment, knownFrom)
            // Thehro only sees the hand-off to the UPI app, not whether the PIN was entered, so it says exactly that.
            app.thehro.data.ActivityLog.add(context, "payment", false, "Rs ${"%.2f".format(Locale.US, payment.amount)} to ${payment.name.ifBlank { payment.vpa }}", how)
            if (riskMessageSignal != null) {
                app.thehro.data.AutomaticMessageSignalStore.consume(context)
                automaticMessageSignal = null
            }
            if (sharedMessageLinkedToPayment) {
                sharedMessageLinkedVpa = null
                sharedMessageArmed = false
            }
            true
        }.getOrElse {
            Toast.makeText(context, context.getString(R.string.upi_open_failed), Toast.LENGTH_LONG).show()
            false
        }
    }

    fun release() {
        if (demoMode) {
            hold = HoldState.Released
            heldAssessment = null
            trustedCode = ""
            enteredCode = ""
            return
        }
        val pairedHold = pairingSecret != null && secret != null && pairingSecret.contentEquals(secret)
        if (pairedHold && enteredCode != ReleaseCode.generate(secret!!, requestId, payment)) return
        // The trusted person vouched for this payee; after a wait alone it is only familiar from tomorrow.
        if (!openUpiApp(knownFrom = if (pairedHold) System.currentTimeMillis() else System.currentTimeMillis() + 24 * 60 * 60_000L)) return
        app.thehro.data.ActivityLog.add(context, "payment", false, "Payment to ${payment.name.ifBlank { payment.vpa }} continued", if (pairedHold) "Your trusted person gave the code" else "After the wait")
        hold = HoldState.Released
        holdTimingPrefs.edit().remove("started_at").apply()
        store.clearHold()
        heldAssessment = null
    }

    // The person's own call, after hanging up and calling back. Their trusted person hears about it; it is never silent.
    fun payAnyway() {
        val pairedHold = pairingSecret != null && secret != null && pairingSecret.contentEquals(secret)
        val amount = "%.2f".format(Locale.US, payment.amount)
        if (!openUpiApp("You paid anyway after Thehro held it: you said you called them back · ${payment.vpa}", System.currentTimeMillis() + 24 * 60 * 60_000L)) return
        if (pairedHold) scope.launch { app.thehro.data.CommunityReports.alertTrusted(context, "override", "Paid anyway: Rs $amount to ${payment.name.ifBlank { payment.vpa }}",
            "${payment.vpa}\nThehro held this payment. They said they called the person back and paid anyway. Please check on them.") }
        hold = HoldState.Released
        holdTimingPrefs.edit().remove("started_at").apply()
        store.clearHold()
        heldAssessment = null
    }

    fun cancelHold() {
        hold = HoldState.Cancelled
        app.thehro.data.CallStoryStore.add(context, app.thehro.core.CallStory.Kind.PAYMENT_STOPPED, payment.vpa)
        holdTimingPrefs.edit().remove("started_at").apply()
        if (!demoMode) {
            store.clearHold()
            app.thehro.data.ActivityLog.add(context, "payment", false, "Cancelled the payment to ${payment.name.ifBlank { payment.vpa }}", "Good call. Nothing was paid.")
        }
        heldAssessment = null
    }

    fun pairTrusted() {
        if (hold != null && hold !is HoldState.Released && hold !is HoldState.Cancelled) {
            Toast.makeText(context, context.getString(R.string.pair_again_later), Toast.LENGTH_LONG).show(); return
        }
        val fresh = pairingSecret ?: ReleaseCode.randomSecret()
        trustedPrefs.edit().putString("pair_secret", app.thehro.security.SecretVault().encrypt(fresh)).apply()
        pairingSecret = fresh
        val link = pairUrl("pair", org.json.JSONObject().put("s", ReleaseCode.encodeSecret(fresh).trimEnd('=')).put("n", context.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).getString("user_name", "").orEmpty().ifBlank { "your family member" }))
        val text = "Hi ${trustedName.substringBefore(' ')}, I've made you my trusted person on Thehro. If a payment of mine looks like a scam, it stops and needs your OK. Please open this link once on your phone to set it up. Don't share it: $link"
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(trustedPhone)}")).putExtra("sms_body", text))
    }

    fun askTrusted() {
        if (demoMode) {
            trustedCode = ReleaseCode.generate(secret ?: "thehro-demo-only".toByteArray(), requestId.ifBlank { "PRIYA-DEMO" }, payment)
            return
        }
        val pairedHold = pairingSecret != null && secret != null && pairingSecret.contentEquals(secret)
        val amount = "%.2f".format(Locale.US, payment.amount)
        val ask = "Thehro stopped a payment of Rs $amount I was about to make to ${payment.name.ifBlank { payment.vpa }}. Please call me before I continue."
        scope.launch {
            // Paired: the details reach their Thehro page encrypted, so the SMS stays one short line. The long link is only the offline fallback.
            val sent = pairedHold && app.thehro.data.CommunityReports.alertTrusted(context, "hold", "Asks for your OK: Rs $amount to ${payment.name.ifBlank { payment.vpa }}",
                "${payment.vpa}\n" +
                    // The hold screen's AI explanation is cached per hold; reusing it gives the trusted person the story at no extra AI call.
                    (context.getSharedPreferences("thehro_call_hold", Context.MODE_PRIVATE).getString("ai_$requestId", null)?.takeIf { it.isNotBlank() }?.let { "Thehro AI: $it\n" } ?: "") +
                    "Call them first. Only give the code if they really want this.", org.json.JSONObject().put("req", holdRequest()))
            val details = when {
                sent -> "$ask If you agree, your code is on your Thehro page: https://affan-cybersecuritist.github.io/thehro/"
                pairedHold -> "$ask If you agree it's safe, get the code here: ${pairUrl("help", holdRequest())}"
                else -> ask
            }
            if (trustedPhone.isNotBlank()) context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(trustedPhone)}")).putExtra("sms_body", details))
            else context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, details) }, context.getString(R.string.ask_trusted)))
        }
    }

    val holdActive = hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable
    if (holdActive && !holdHidden) {
        HoldInterventionScreen(
            trustedName = if (demoMode) "Priya" else trustedName,
            trustedPhone = if (demoMode) "" else trustedPhone,
            payment = payment,
            demoMode = demoMode,
            state = hold!!,
            assessment = heldAssessment ?: assessment,
            callActive = callActive,
            remainingMs = ((hold as? HoldState.Cooling)?.endsAt ?: clockNow) - clockNow,
            trustedCode = trustedCode,
            paired = !demoMode && pairingSecret != null && secret != null && pairingSecret.contentEquals(secret),
            expectedCode = if (demoMode) trustedCode else secret?.let { ReleaseCode.generate(it, requestId, payment) }.orEmpty(),
            enteredCode = enteredCode,
            onEnteredCode = { enteredCode = it.filter(Char::isDigit).take(6) },
            onAskTrusted = ::askTrusted,
            onGenerateCode = { trustedCode = ReleaseCode.generate(secret!!, requestId, payment) },
            onRelease = ::release,
            onCancel = ::cancelHold,
            onSkipDemoWait = {
                manualCallActive = false
                manualCallStartedAt = null
                demoCall = CallSignal(CallSignal.Kind.NONE)
                hold = HoldState.Releasable
            },
            speak = { speak(humanWarning(context, payment, heldAssessment ?: assessment)) },
            requestId = requestId,
            onScam = {
                val vpa = payment.vpa
                scope.launch { app.thehro.data.CommunityReports.report(context, vpa) }
                cancelHold()
            },
            onOverride = ::payAnyway,
            onLeave = { holdHidden = true }
        )
        return
    }

    // Back walks the screens the user actually came through, not straight to Home.
    LaunchedEffect(productScreen) { if (productScreen == "home") screenHistory = emptyList() }
    androidx.activity.compose.BackHandler(enabled = productScreen != "home") {
        productScreen = screenHistory.lastOrNull() ?: "home"
        screenHistory = screenHistory.dropLast(1)
    }
    FinalistHomeScreen(
        reportedThisPayee = reportedVpa.equals(payment.vpa, ignoreCase = true),
        onReportScam = {
            val vpa = payment.vpa
            scope.launch {
                val ok = app.thehro.data.CommunityReports.report(context, vpa)
                if (ok) {
                    reportedVpa = vpa
                    communityReports = app.thehro.data.CommunityReports.count(vpa) ?: communityReports
                }
                Toast.makeText(context, if (ok) context.getString(R.string.reported_vpa, vpa) else context.getString(R.string.report_failed), Toast.LENGTH_LONG).show()
            }
        },
        onForgetPayees = { store.clearHistory(); Toast.makeText(context, context.getString(R.string.forgot_payees), Toast.LENGTH_LONG).show() },
        screen = productScreen,
        demoMode = demoMode,
        hold = hold,
        onStartDemo = ::startDemo,
        onExitDemo = ::exitDemo,
        heldNote = if (holdActive && !demoMode) s(R.string.held_note, "%.2f".format(Locale.US, payment.amount), payment.name.ifBlank { payment.vpa }) else null,
        onOpenHold = { holdHidden = false },
        onScreenChange = { destination ->
            // Starting another payment while one is held would replace it: show the held one instead.
            if (holdActive && destination in setOf("scan", "upi", "review")) { holdHidden = false; return@FinalistHomeScreen }
            if (destination == "message") messageReturnScreen = if (productScreen == "review") "review" else "scan"
            if (destination != productScreen) {
                val again = screenHistory.indexOf(destination)
                // Coming back to a screen already behind us trims the path instead of growing it.
                screenHistory = if (again >= 0) screenHistory.take(again) else screenHistory + productScreen
            }
            productScreen = destination
        },
        onOpenGuide = { if (productScreen != "guide") screenHistory = screenHistory + productScreen; productScreen = "guide" },
        messageMonitoringEnabled = messageMonitoringEnabled && !demoMode,
        messageAlertsEnabled = messageAlertsEnabled && !demoMode,
        // The SMS receiver can catch a scam text without notification access, and the risk score already counts it, so Home shows it too.
        automaticMessageSignal = automaticMessageSignal.takeIf { !demoMode },
        onSetupMessageMonitoring = requestMessageMonitoring,
        onSetupMessageAlerts = requestMessageAlerts,
        onLinkMessageSignal = {
            if (productScreen == "review" && payment.vpa.isNotBlank()) {
                app.thehro.data.AutomaticMessageSignalStore.linkToPayment(context, payment.vpa)
            } else {
                app.thehro.data.AutomaticMessageSignalStore.linkToNextPayment(context)
            }
            automaticMessageSignal = app.thehro.data.AutomaticMessageSignalStore.loadRecent(context, clockNow)
        },
        onLinkSharedMessage = {
            if (messageReturnScreen == "review" && payment.vpa.isNotBlank()) {
                sharedMessageLinkedVpa = payment.vpa
                sharedMessageArmed = false
            } else {
                sharedMessageLinkedVpa = null
                sharedMessageArmed = true
            }
        },
        onForgetMessageSignal = {
            app.thehro.data.AutomaticMessageSignalStore.consume(context)
            automaticMessageSignal = null
        },
        messageReturnScreen = messageReturnScreen,
        sharedMessageLinkedVpa = sharedMessageLinkedVpa,
        sharedMessageArmed = sharedMessageArmed,
        sharedMessageLinkedToPayment = sharedMessageLinkedToPayment,
        payment = payment,
        history = paymentHistory,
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
        onMessageChange = {
            message = it
            messageChecked = false
            sharedMessageLinkedVpa = null
            sharedMessageArmed = false
            gemmaAnalyzedMessage = ""
        },
        messageChecked = messageChecked,
        messageFindings = messageFindings,
        onCheckMessage = {
            messageChecked = true
            gemmaAnalyzedMessage = if (gemmaState.available) message else ""
            if (gemmaState.available) gemma.analyze(message)
        },
        internetCall = call.kind == CallSignal.Kind.INTERNET,
        callAnswers = callAnswers,
        communityChecked = communityChecked,
        onToggleCallAnswer = { id -> callAnswers = if (id in callAnswers) callAnswers - id else callAnswers + id },
        onSetCallAnswers = { callAnswers = it },
        assessment = assessment,
        callActive = callActive,
        callRinging = call.kind == CallSignal.Kind.RINGING,
        externalUpiAppAvailable = externalUpiAppAvailable,
        onRefreshUpiApps = { externalUpiAppAvailable = hasExternalUpiApp(context) },
        callScreeningEnabled = callScreeningEnabled,
        manualCallActive = manualCallActive,
        canMarkCall = demoMode || !callStateKnown,
        trustedName = trustedName,
        trustedPhone = trustedPhone,
        onSelectTrusted = {
            if (hold != null && hold !is HoldState.Released && hold !is HoldState.Cancelled)
                Toast.makeText(context, context.getString(R.string.change_trusted_later), Toast.LENGTH_LONG).show()
            else if (ActivityCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) contactPicker.launch(null)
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
        onContinue = { openUpiApp(knownFrom = knownFrom()) },
        checkingReports = communityPending,
        onAskTrusted = ::askTrusted,
        trustedPaired = pairingSecret != null,
        onPairTrusted = ::pairTrusted,
        onRequestRole = requestRole,
        onToggleCall = {
            if (manualCallActive) {
                manualCallActive = false
                manualCallStartedAt = null
                if (hold == HoldState.OnCall && observedCall.kind == CallSignal.Kind.NONE && (demoCall?.kind ?: CallSignal.Kind.NONE) == CallSignal.Kind.NONE) hold = HoldMachine.onCallEnded(hold!!, System.currentTimeMillis(), holdCoolingMinutes)
                if (!demoMode && secret != null && hold != null) store.saveHold(payment, requestId, secret!!, hold!!, holdCoolingMinutes, heldAssessment)
            } else {
                manualCallActive = true
                manualCallStartedAt = System.currentTimeMillis()
            }
        },
        onSpeak = { speak(humanWarning(context, payment, assessment)) }
    )
    return
}

@Composable
private fun FinalistHomeScreen(
    reportedThisPayee: Boolean = false,
    onReportScam: () -> Unit = {},
    onForgetPayees: () -> Unit = {},
    internetCall: Boolean = false,
    callAnswers: Set<String> = emptySet(),
    communityChecked: Boolean = false,
    onToggleCallAnswer: (String) -> Unit = {},
    onSetCallAnswers: (Set<String>) -> Unit = {},
    screen: String,
    demoMode: Boolean,
    hold: HoldState?,
    heldNote: String? = null,
    onOpenHold: () -> Unit = {},
    onStartDemo: () -> Unit,
    onExitDemo: () -> Unit,
    onScreenChange: (String) -> Unit,
    onOpenGuide: () -> Unit,
    messageMonitoringEnabled: Boolean,
    messageAlertsEnabled: Boolean,
    automaticMessageSignal: app.thehro.data.AutomaticMessageSignal?,
    onSetupMessageMonitoring: () -> Unit,
    onSetupMessageAlerts: () -> Unit,
    onLinkMessageSignal: () -> Unit,
    onLinkSharedMessage: () -> Unit,
    onForgetMessageSignal: () -> Unit,
    messageReturnScreen: String,
    sharedMessageLinkedVpa: String?,
    sharedMessageArmed: Boolean,
    sharedMessageLinkedToPayment: Boolean,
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
    callScreeningEnabled: Boolean,
    manualCallActive: Boolean,
    canMarkCall: Boolean = true,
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
    checkingReports: Boolean = false,
    onAskTrusted: () -> Unit,
    trustedPaired: Boolean = false,
    onPairTrusted: () -> Unit = {},
    onRequestRole: () -> Unit,
    onToggleCall: () -> Unit,
    onSpeak: () -> Unit
) {
    val surface = Color(0xFFFFFFFF)
    val ink = Color(0xFF14213D)
    val activityContext = LocalContext.current
    var liveActivity by remember { mutableStateOf(app.thehro.data.ActivityLog.load(activityContext)) }
    // Receivers write the log in the background; this listener puts each new check on screen at once.
    DisposableEffect(Unit) {
        val prefs = activityContext.getSharedPreferences(app.thehro.data.ActivityLog.PREFS, Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> liveActivity = app.thehro.data.ActivityLog.load(activityContext) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); liveActivity = app.thehro.data.ActivityLog.load(activityContext) } }
    val activity = if (demoMode) emptyList() else liveActivity
    // One scroll position per screen change: a new tab or screen opens at its top, not where the last one was left.
    val pageScroll = rememberScrollState()
    LaunchedEffect(screen) { pageScroll.scrollTo(0) }
    SystemBarIcons(onLight = true)
    // First-run spotlight tour over the real controls; Settings > Replay tour shows it again.
    val tourPrefs = remember { activityContext.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE) }
    var tourDone by remember { mutableStateOf(tourPrefs.getBoolean("tour_done", false)) }
    val tourTargets = remember { androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    Surface(color = Color(0xFFF4F6FA), modifier = Modifier.fillMaxSize().imePadding()) {
      Column(Modifier.fillMaxSize().statusBarsPadding()) {
       Column(
        Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).align(Alignment.CenterHorizontally)
            .verticalScroll(pageScroll).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
       ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(42.dp).background(ink, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_thehro_mark), contentDescription = "Thehro logo", tint = Color.Unspecified, modifier = Modifier.size(42.dp))
                }
                Column {
                    Text("THEHRO", style = MaterialTheme.typography.titleLarge, color = ink, fontWeight = FontWeight.Bold)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
            // "Protected" only when calls and messages are both watched, so the pill never contradicts the shield card.
            val fullyOn = demoMode || (callScreeningEnabled && messageMonitoringEnabled)
            // Calls watched but messages off (blocked by Android, or the calls-only build) is still protection, not "partly off".
            val callsOn = !fullyOn && callScreeningEnabled
            Surface(color = if (callActive || callRinging || !fullyOn) Color(0xFFFFF3D4) else Color(0xFFE1F1E8), shape = RoundedCornerShape(50.dp)) {
        Text(s(when { manualCallActive -> R.string.pill_manual; callRinging -> R.string.pill_ringing; callActive -> R.string.pill_on_call; fullyOn -> R.string.pill_protected; callsOn -> R.string.pill_calls_protected; else -> R.string.pill_partly_off }), modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium, color = if (callActive || callRinging || !fullyOn) Color(0xFF8A5A00) else Color(0xFF1E7A4F), maxLines = 1)
            }
            }
        }
        if (demoMode) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D4)), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(s(R.string.demo_banner), style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00))
                    TextButton(onClick = onExitDemo) { Text(s(R.string.exit)) }
                }
            }
        }
        when (screen) {
            "privacy" -> {
                val pctx = LocalContext.current
                Text(s(R.string.section_privacy), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                SettingsSection(s(R.string.privacy_how)) {
                    listOf(R.string.priv_1, R.string.priv_2, R.string.priv_7, R.string.priv_8, R.string.priv_3, R.string.priv_4, R.string.priv_5, R.string.priv_6)
                        .forEach { Text("✓  ${s(it)}", style = MaterialTheme.typography.bodyMedium, color = ink) }
                }
                // Deleting is a second, deliberate step: a pop-up asks first, so a stray tap can't wipe history.
                var confirm by remember { mutableStateOf<String?>(null) }
                SettingsSection(s(R.string.your_data)) {
                    SettingsRow(s(R.string.forget_payees), "") { confirm = "payees" }
                    SettingsRow(s(R.string.clear_activity), "") { confirm = "clear" }
                }
                confirm?.let { what ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirm = null },
                        title = { Text(s(if (what == "payees") R.string.forget_title else R.string.clear_title)) },
                        text = { Text(s(if (what == "payees") R.string.forget_body else R.string.clear_body)) },
                        confirmButton = {
                            TextButton(onClick = {
                                confirm = null
                                if (what == "payees") onForgetPayees()
                                else {
                                    app.thehro.data.ActivityLog.clear(pctx); app.thehro.data.MessageInbox.clear(pctx); app.thehro.data.CallBook.clear(pctx)
                                    Toast.makeText(pctx, pctx.getString(R.string.cleared), Toast.LENGTH_SHORT).show()
                                }
                            }) { Text(s(R.string.delete), color = Color(0xFFB42318), fontWeight = FontWeight.SemiBold) }
                        },
                        dismissButton = { TextButton(onClick = { confirm = null }) { Text(s(R.string.cancel)) } }
                    )
                }
            }
            "guide" -> {
                Text(s(R.string.how_decides), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                HowItDecidesCard()
                Button(onClick = { onScreenChange("home") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Text(s(R.string.back_home)) }
            }
            "home" -> {
                if (heldNote != null) Card(onClick = onOpenHold, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE8A3))) {
                    Column(Modifier.padding(16.dp)) { Text(heldNote, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text(s(R.string.held_tap)) }
                }
                val ctx = LocalContext.current
                val namePrefs = remember { ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE) }
                var userName by remember { mutableStateOf(namePrefs.getString("user_name", "").orEmpty()) }
                var nameDraft by remember { mutableStateOf("") }
                val hour = remember { java.time.LocalTime.now().hour }
                Text("${s(when { hour < 12 -> R.string.good_morning; hour < 17 -> R.string.good_afternoon; else -> R.string.good_evening })}${if (userName.isBlank()) "" else ", $userName"}",
                    style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                // The call that is on, or just ended, and everything linked to it so far. Refreshed every few seconds while Home is open.
                if (!demoMode) {
                    var storyTick by remember { mutableStateOf(0) }
                    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(4_000); storyTick++ } }
                    val story = remember(storyTick, activity, callActive) { app.thehro.data.CallStoryStore.current(ctx) }
                    if (story != null && (story.trust == app.thehro.core.CallerTrust.UNKNOWN || app.thehro.core.Reports.confirmed(story.reports) || story.events.any { it.kind != app.thehro.core.CallStory.Kind.CALL }))
                        CallStoryCard(story, callAnswers, onToggleCallAnswer, onCheckCall = { onScreenChange("callcheck") })
                }
                if (demoMode && assessment.level == app.thehro.core.Level.HOLD) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s(R.string.demo_ready), style = MaterialTheme.typography.titleMedium, color = ink)
                            Text(s(R.string.demo_ready_body), color = Color(0xFF536079), style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { onScreenChange("review") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Text(s(R.string.open_sample)) }
                        }
                    }
                }
                if (demoMode && hold == HoldState.Released) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE1F1E8)), shape = RoundedCornerShape(18.dp)) {
                        Text(s(R.string.demo_complete), Modifier.padding(14.dp), color = ink)
                    }
                }
                val batteryFree = ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
                var listenerLive by remember { mutableStateOf(app.thehro.messages.ThehroMessageListenerService.connected) }
                LaunchedEffect(Unit) { while (true) { listenerLive = app.thehro.messages.ThehroMessageListenerService.connected; kotlinx.coroutines.delay(3000) } }
                val allOn = demoMode || (callScreeningEnabled && messageMonitoringEnabled && listenerLive && batteryFree)
                // Message reading is optional. With calls on and messages off, say what still works instead of "partly off".
                val messagesOffCallsOn = !demoMode && callScreeningEnabled && !messageMonitoringEnabled
                var smsReading by remember { mutableStateOf(AccessHelp.smsReading(ctx)) }
                LaunchedEffect(Unit) { while (true) { smsReading = AccessHelp.smsReading(ctx); kotlinx.coroutines.delay(3000) } }
                val mayBeBlocked = remember { AccessHelp.mayBeRestricted(ctx) }
                var showAccessHelp by remember { mutableStateOf(false) }
                if (showAccessHelp) MessageAccessDialog(onDismiss = { showAccessHelp = false }, onTryAgain = if (AccessHelp.callsOnly) null else onSetupMessageMonitoring)
                // Turn on goes straight to Android's screen the first time; after that, or in the calls-only build, it explains first.
                val onMessagesOff: () -> Unit = { if (AccessHelp.callsOnly || (mayBeBlocked && AccessHelp.listenerTried(ctx))) showAccessHelp = true else onSetupMessageMonitoring() }
                Box(Modifier.tourTarget("shield", tourTargets)) { ShieldCard(
                    onCall = callActive || callRinging,
                    allOn = allOn,
                    title = s(when { callActive || callRinging -> R.string.shield_on_call; allOn -> R.string.shield_on; messagesOffCallsOn -> R.string.shield_calls_on; else -> R.string.shield_partly_off }),
                    subtitle = s(when {
                        callActive || callRinging -> R.string.shield_sub_call
                        allOn -> R.string.shield_sub_on
                        messagesOffCallsOn -> R.string.shield_sub_calls_only
                        else -> R.string.shield_sub_off
                    }),
                    stats = remember(activity, demoMode) { todayCounts(ctx, activity, demoMode) }.let { c -> listOf("${c[0].first}" to s(R.string.stat_messages), "${c[1].first}" to s(R.string.stat_calls), "${c.sumOf { it.second }}" to s(R.string.stat_warnings)) }
                ) {
                    MonitorRow(s(R.string.calls), s(when { callActive -> R.string.live_now; callRinging -> R.string.ringing; callScreeningEnabled -> R.string.watching; else -> R.string.off }), callScreeningEnabled || demoMode, if (demoMode) null else onRequestRole)
                    MonitorRow(s(R.string.sms_whatsapp), s(when {
                            demoMode -> R.string.simulated
                            AccessHelp.callsOnly -> R.string.not_in_version
                            !messageMonitoringEnabled && smsReading -> R.string.sms_only
                            !messageMonitoringEnabled && mayBeBlocked && AccessHelp.listenerTried(ctx) -> R.string.may_be_blocked
                            !messageMonitoringEnabled -> R.string.off
                            !listenerLive -> R.string.paused_by_phone
                            !batteryFree -> R.string.battery_saver
                            else -> R.string.watching }),
                        (messageMonitoringEnabled && listenerLive && batteryFree) || demoMode,
                        if (demoMode) null else if (!messageMonitoringEnabled) onMessagesOff else { { openBackgroundSettings(ctx) } },
                        s(when { AccessHelp.callsOnly -> R.string.why_this; !messageMonitoringEnabled && mayBeBlocked && AccessHelp.listenerTried(ctx) -> R.string.how_to_allow; !messageMonitoringEnabled -> R.string.turn_on; else -> R.string.fix }))
                    Box(Modifier.tourTarget("trusted", tourTargets)) {
                        MonitorRow(s(R.string.trusted_person), if (demoMode) s(R.string.priya_demo) else trustedName.ifBlank { s(R.string.not_chosen) }, trustedName.isNotBlank() || demoMode, if (demoMode) null else { { onScreenChange("guardian") } }, s(R.string.choose))
                    }
                    val upiWatch = demoMode || (app.thehro.telephony.UpiAppWatch.enabled(ctx) && app.thehro.telephony.UpiAppWatch.hasUsageAccess(ctx))
                    MonitorRow(s(R.string.upi_apps_row), s(if (upiWatch) R.string.watching else R.string.off), upiWatch, if (demoMode) null else { { onScreenChange("settings") } })
                } }
                // After Android's notification screen was opened and Thehro still has no message access, say why once, on Home.
                var accessCardGone by remember { mutableStateOf(AccessHelp.homeCardDismissed(ctx)) }
                if (messagesOffCallsOn && !AccessHelp.callsOnly && !smsReading && mayBeBlocked && AccessHelp.listenerTried(ctx) && !accessCardGone) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s(R.string.access_card_title), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                            Text(s(R.string.access_card_body), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { showAccessHelp = true }) { Text(s(R.string.how_to_allow)) }
                                TextButton(onClick = { AccessHelp.dismissHomeCard(ctx); accessCardGone = true }) { Text(s(R.string.not_now)) }
                            }
                        }
                    }
                }
                if (!demoMode && automaticMessageSignal != null) {
                    val mins = ((System.currentTimeMillis() - automaticMessageSignal.observedAt) / 60_000).coerceAtLeast(0)
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF0C7)), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s(R.string.scam_style, automaticMessageSignal.source, if (mins == 0L) s(R.string.just_now) else s(R.string.min_ago, mins.toInt())), style = MaterialTheme.typography.titleMedium, color = Color(0xFF6B4500), fontWeight = FontWeight.SemiBold)
                            automaticMessageSignal.findings.filterNot { it.startsWith(app.thehro.core.SenderCheck.NOTE) }.take(3).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF6B4500)) }
                            Text(s(R.string.dont_pay_message), style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00))
                            TextButton(onClick = onForgetMessageSignal, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(s(R.string.ignore_sender)) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickAction(s(R.string.scan_pay), s(R.string.camera_or_photo), R.drawable.ic_nav_scan, Color(0xFFF2A900), Color(0xFF20180A), Modifier.weight(1f).tourTarget("scan", tourTargets), onScan)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.tourTarget("calls", tourTargets)) { SmallAction(s(R.string.calls), R.drawable.ic_phone) { onScreenChange("calls") } }
                        Box(Modifier.tourTarget("messages", tourTargets)) { SmallAction(s(R.string.messages), R.drawable.ic_message) { onScreenChange("message") } }
                    }
                }
                // Home shows what needed you; the many clean messages become one line instead of filling the card.
                val clean = activity.count { !app.thehro.data.WebLink.worthSending(it) && System.currentTimeMillis() - it.at < 24 * 3_600_000 }
                val needed = activity.filter(app.thehro.data.WebLink::worthSending).take(4)
                ActivityCard(needed, demoMode, onSeeAll = { onScreenChange("activity") }, onOpen = { onScreenChange(activityDestination(it)) },
                    footnote = if (clean > 0 && needed.isNotEmpty()) activityContext.resources.getQuantityString(R.plurals.more_checked, clean, clean) else null,
                    // Only clean messages so far: say so, instead of "Nothing checked yet" under a count of checked messages.
                    empty = if (clean > 0) activityContext.resources.getQuantityString(R.plurals.all_clean_checked, clean, clean) else s(R.string.activity_empty))
                if (!demoMode && userName.isBlank()) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(s(R.string.name_question), style = MaterialTheme.typography.titleMedium, color = ink)
                            Text(s(R.string.name_why), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = nameDraft, onValueChange = { nameDraft = it.take(24) }, label = { Text(s(R.string.first_name)) }, singleLine = true, modifier = Modifier.weight(1f))
                                Button(onClick = { userName = nameDraft.trim(); namePrefs.edit().putString("user_name", userName).apply() }, enabled = nameDraft.isNotBlank()) { Text(s(R.string.save)) }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    if (!demoMode) TextButton(onClick = onStartDemo) { Text(s(R.string.try_demo)) }
                    TextButton(onClick = onOpenGuide) { Text(s(R.string.how_decides)) }
                }
            }
            "activity" -> {
                val ctx = LocalContext.current
                Text(s(R.string.activity), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text(s(R.string.activity_sub), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                // Big tiles that say what is inside (today's count, warnings in red) instead of three blank buttons.
                if (!demoMode) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Each tile counts the same list its screen shows, so a tile never says 3 and opens on an empty screen.
                    val tileCounts = remember(activity, demoMode) { todayCounts(ctx, activity, demoMode) }
                    listOf(Triple(R.drawable.ic_message, R.string.messages, "message"), Triple(R.drawable.ic_phone, R.string.calls, "calls"),
                        Triple(R.drawable.ic_rupee, R.string.payments, "payments")).zip(tileCounts).forEach { (tile, counts) ->
                        val (glyph, label, destination) = tile
                        val (total, warnings) = counts
                        Column(Modifier.weight(1f).height(132.dp).background(Color.White, RoundedCornerShape(20.dp)).clickable { onScreenChange(destination) }.padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween) {
                            Box(Modifier.size(34.dp).background(if (warnings > 0) Color(0xFFFFE4E0) else Color(0xFFEEF1F5), CircleShape), contentAlignment = Alignment.Center) {
                                Icon(painterResource(glyph), contentDescription = null, tint = if (warnings > 0) Color(0xFFB42318) else ink, modifier = Modifier.size(18.dp))
                            }
                            Column {
                                Text(s(label), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(s(R.string.today_n, total), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), maxLines = 1)
                                Text(if (warnings > 0) "⚠ $warnings" else "✓", style = MaterialTheme.typography.labelLarge, color = if (warnings > 0) Color(0xFFB42318) else Color(0xFF1E7A4F), maxLines = 1)
                            }
                        }
                    }
                }
                ActivityCard(activity, demoMode, onSeeAll = null, onOpen = { onScreenChange(activityDestination(it)) })
                HowItDecidesCard()
            }
            "settings" -> {
                val ctx = LocalContext.current
                val prefs = remember { ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE) }
                var name by remember { mutableStateOf(prefs.getString("user_name", "").orEmpty()) }
                val batteryFree = ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
                Text(s(R.string.settings), style = MaterialTheme.typography.headlineSmall, color = ink)
                SettingsSection(s(R.string.section_you)) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(24); prefs.edit().putString("user_name", name.trim()).apply() },
                        label = { Text(s(R.string.first_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(s(R.string.name_hint), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                }
                SettingsSection(s(R.string.section_language)) {
                    // Each language is named in its own script so anyone can find theirs.
                    val current = ctx.resources.configuration.locales[0].language.takeIf { it in Lang.codes } ?: "en"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("en" to "English", "hi" to "हिन्दी", "ta" to "தமிழ்").forEach { (code, label) ->
                            val chosen = code == current
                            Box(Modifier.weight(1f).height(48.dp).background(if (chosen) ink else Color(0xFFEEF1F5), RoundedCornerShape(14.dp))
                                .toggleable(value = chosen, role = androidx.compose.ui.semantics.Role.RadioButton) { if (!chosen) (ctx as? android.app.Activity)?.let { Lang.set(it, code) } },
                                contentAlignment = Alignment.Center) {
                                Text(label, color = if (chosen) Color.White else ink, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                SettingsSection(s(R.string.section_protection)) {
                    SettingsRow(s(R.string.call_protection), onOff(callScreeningEnabled), if (callScreeningEnabled) null else onRequestRole)
                    // Optional. When Android keeps it off (or this is the calls-only build), the row explains instead of reopening a grey switch.
                    var settingsAccessHelp by remember { mutableStateOf(false) }
                    if (settingsAccessHelp) MessageAccessDialog(onDismiss = { settingsAccessHelp = false }, onTryAgain = if (AccessHelp.callsOnly) null else onSetupMessageMonitoring)
                    val explainFirst = AccessHelp.callsOnly || (AccessHelp.mayBeRestricted(ctx) && AccessHelp.listenerTried(ctx))
                    SettingsRow(s(R.string.sms_checks), when {
                        AccessHelp.callsOnly -> s(R.string.not_in_version)
                        messageMonitoringEnabled -> s(R.string.on)
                        AccessHelp.smsReading(ctx) -> s(R.string.sms_only)
                        explainFirst -> s(R.string.may_be_blocked)
                        else -> s(R.string.off)
                    }) { if (!messageMonitoringEnabled && explainFirst) settingsAccessHelp = true else onSetupMessageMonitoring() }
                    SettingsRow(s(R.string.run_background), s(R.string.open)) { openBackgroundSettings(ctx) }
                    SettingsRow(s(R.string.warning_notifs), onOff(messageAlertsEnabled), if (messageAlertsEnabled) null else onSetupMessageAlerts)
                }
                SettingsSection(s(R.string.trusted_person)) {
                    SettingsRow(trustedName.ifBlank { s(R.string.not_chosen_yet) }, trustedPhone.ifBlank { s(R.string.choose) }) { onScreenChange("guardian") }
                }
                var linkedAt by remember { mutableStateOf(app.thehro.data.WebLink.linkedAt(ctx)) }
                DisposableEffect(Unit) {
                    val linkPrefs = ctx.getSharedPreferences("web_link", Context.MODE_PRIVATE)
                    val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> linkedAt = app.thehro.data.WebLink.linkedAt(ctx) }
                    linkPrefs.registerOnSharedPreferenceChangeListener(listener)
                    onDispose { linkPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
                }
                // A browser that signed itself out shows as signed out here too.
                LaunchedEffect(Unit) { if (linkedAt != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.thehro.data.WebLink.browserSignedOut(ctx) } }
                // Stepping in front of Google Pay or PhonePe when one opens during a risky call: two Android permissions, shown with their state.
                var upiGuardOn by remember { mutableStateOf(app.thehro.telephony.UpiAppWatch.enabled(ctx)) }
                var usageOk by remember { mutableStateOf(app.thehro.telephony.UpiAppWatch.hasUsageAccess(ctx)) }
                var overlayOk by remember { mutableStateOf(app.thehro.telephony.UpiAppWatch.canShowOverApps(ctx)) }
                LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); usageOk = app.thehro.telephony.UpiAppWatch.hasUsageAccess(ctx); overlayOk = app.thehro.telephony.UpiAppWatch.canShowOverApps(ctx) } }
                SettingsSection(s(R.string.upi_guard_title)) {
                    Text(s(R.string.upi_guard_body), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    SettingsRow(s(R.string.upi_guard_title), onOff(upiGuardOn)) { upiGuardOn = !upiGuardOn; app.thehro.telephony.UpiAppWatch.setEnabled(ctx, upiGuardOn) }
                    if (upiGuardOn) {
                        SettingsRow(s(R.string.upi_guard_usage), if (usageOk) "✓" else s(R.string.turn_on)) {
                            runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))) }
                                .onFailure { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }
                        }
                        SettingsRow(s(R.string.upi_guard_overlay), if (overlayOk) "✓" else s(R.string.turn_on)) {
                            runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))) }
                        }
                        // Android 15+ treats both of these as restricted settings for apps installed outside the Play Store.
                        if ((!usageOk || !overlayOk) && AccessHelp.stopScreenMayBeRestricted(ctx)) {
                            Text(s(R.string.stop_screen_restricted), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            SettingsRow(s(R.string.access_open_app_info), s(R.string.open)) { AccessHelp.openAppInfo(ctx) }
                        }
                    }
                }
                SettingsSection(s(R.string.section_computer)) {
                    if (linkedAt == null) {
                        Text(s(R.string.computer_intro),
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                        SettingsRow(s(R.string.sign_in_computer), s(R.string.scan_code), onScan)
                    } else {
                        Text(s(R.string.computer_signed_in, relativeTime(linkedAt!!)),
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                        SettingsRow(s(R.string.sign_computer_out), s(R.string.sign_out)) { app.thehro.data.WebLink.unlink(ctx) }
                    }
                }
                var aiOn by remember { mutableStateOf(app.thehro.data.MessageInbox.aiEnabled(ctx)) }
                SettingsSection(s(R.string.section_ai)) {
                    SettingsRow(s(R.string.ai_row), onOff(aiOn)) { aiOn = !aiOn; app.thehro.data.MessageInbox.setAiEnabled(ctx, aiOn) }
                    app.thehro.data.CommunityReports.aiStatus(ctx)?.takeIf { aiOn }?.let { status ->
                        Text(s(R.string.ai_status, status), style = MaterialTheme.typography.bodySmall, color = Color(0xFF384660), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    Text(s(R.string.ai_explain),
                        style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                val trustedSenders = remember { mutableStateOf(app.thehro.data.MessageInbox.trustedPeople(ctx)) }
                var trustContacts by remember { mutableStateOf(app.thehro.data.MessageInbox.trustContacts(ctx)) }
                // Android's own picker: Thehro reads only the one person chosen, no contacts permission needed.
                val pickTrusted = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                    val uri = result.data?.data ?: return@rememberLauncherForActivityResult
                    runCatching {
                        ctx.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                val number = c.getString(0).orEmpty(); val person = c.getString(1).orEmpty()
                                app.thehro.data.MessageInbox.trustPerson(ctx, number, person)
                                Toast.makeText(ctx, ctx.getString(R.string.trusted_added, person.ifBlank { number }), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    trustedSenders.value = app.thehro.data.MessageInbox.trustedPeople(ctx)
                }
                SettingsSection(s(R.string.trusted_senders)) {
                    SettingsRow(s(R.string.choose_trusted_row), s(R.string.choose)) {
                        pickTrusted.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                    }
                    SettingsRow(s(R.string.trust_contacts_row), onOff(trustContacts)) { trustContacts = !trustContacts; app.thehro.data.MessageInbox.setTrustContacts(ctx, trustContacts) }
                    Text(s(R.string.trust_contacts_explain), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    if (trustedSenders.value.isEmpty()) Text(s(R.string.trusted_senders_empty), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    trustedSenders.value.forEach { (label, keys) ->
                        SettingsRow(label, s(R.string.remove)) { app.thehro.data.MessageInbox.forgetPerson(ctx, keys); trustedSenders.value = app.thehro.data.MessageInbox.trustedPeople(ctx) }
                    }
                }
                SettingsSection(s(R.string.section_learn)) {
                    Button(onClick = onStartDemo, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text(s(R.string.see_demo)) }
                    SettingsRow(s(R.string.replay_tour), "") {
                        prefs.edit().putBoolean("complete", false).putBoolean("tour_done", false).apply()
                        (ctx as? android.app.Activity)?.recreate()
                    }
                    SettingsRow(s(R.string.how_works), "") { onOpenGuide() }
                }
                SettingsSection(s(R.string.section_privacy)) {
                    SettingsRow(s(R.string.privacy_row), "") { onScreenChange("privacy") }
                }
                Text(s(R.string.version_line, runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), modifier = Modifier.align(Alignment.CenterHorizontally))
            }
            "scan", "upi" -> {
                Text(s(R.string.pay_safely), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text(s(R.string.pay_intro), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                QuickAction(s(R.string.scan_qr), s(R.string.scan_qr_sub), R.drawable.ic_nav_scan, Color(0xFFF2A900), Color(0xFF20180A), Modifier.fillMaxWidth(), onScan)
                QuickAction(s(R.string.check_call), s(if (callActive) R.string.check_call_sub_active else R.string.check_call_sub), R.drawable.ic_shield, Color(0xFF1B2A4A), Color.White, Modifier.fillMaxWidth()) { onScreenChange("callcheck") }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(s(R.string.or_pay_upi), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                        // A UPI ID has no spaces; keyboards autocorrect "refund.helpdesk" into "refund. helpdesk", which would fail the check.
                        OutlinedTextField(value = vpaInput, onValueChange = { onVpaInput(it.filterNot(Char::isWhitespace)) }, label = { Text(s(R.string.upi_id)) }, placeholder = { Text("name@bank") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email, autoCorrectEnabled = false))
                        if (RiskEngine.isVpa(vpaInput.trim())) PayeeQuickCheck(vpaInput.trim().lowercase(), demoMode)
                        Button(onClick = onLoadVpa, enabled = RiskEngine.isVpa(vpaInput.trim()), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Text(s(R.string.check_payee)) }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s(R.string.remember), style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00))
                        Text(s(R.string.remember_body), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF4A3510))
                    }
                }
            }
            "calls" -> CallsSection(demoMode)
            "callcheck" -> CallCheckSection(callActive, demoMode, callAnswers, payment.vpa.isNotBlank()) {
                onSetCallAnswers(it); onScreenChange(if (payment.vpa.isNotBlank()) "review" else "scan")
            }
            "payments" -> {
                Text(s(R.string.payments), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text(s(R.string.payments_sub), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                ActivityCard(activity.filter { it.kind == "payment" }, demoMode, onSeeAll = null, title = s(R.string.payment_history),
                    empty = s(R.string.payments_empty))
            }
            "message" -> {
                Text(s(R.string.messages), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                if (!messageMonitoringEnabled && !demoMode) {
                    val mctx = LocalContext.current
                    var messageAccessHelp by remember { mutableStateOf(false) }
                    if (messageAccessHelp) MessageAccessDialog(onDismiss = { messageAccessHelp = false }, onTryAgain = if (AccessHelp.callsOnly) null else onSetupMessageMonitoring)
                    val explainFirst = AccessHelp.callsOnly || (AccessHelp.mayBeRestricted(mctx) && AccessHelp.listenerTried(mctx))
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF0C7)), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s(if (AccessHelp.callsOnly) R.string.access_calls_only_title else if (explainFirst) R.string.access_card_title else R.string.auto_off), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                            Text(s(if (AccessHelp.callsOnly) R.string.access_calls_only_paste else if (explainFirst) R.string.access_card_body else R.string.auto_off_body), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF384660))
                            if (!AccessHelp.callsOnly) Button(onClick = { if (explainFirst) messageAccessHelp = true else onSetupMessageMonitoring() }) { Text(s(if (explainFirst) R.string.how_to_allow else R.string.turn_on)) }
                        }
                    }
                }
                // Checking a message yourself is the one action here, so it sits on top; the inbox follows.
                val clipCtx = LocalContext.current
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(s(R.string.check_yourself), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(value = message, onValueChange = onMessageChange, label = { Text(s(R.string.message_text)) }, placeholder = { Text(s(R.string.message_placeholder)) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                clipCtx.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(clipCtx)?.toString()
                                    ?.takeIf { it.isNotBlank() }?.let(onMessageChange)
                            }, modifier = Modifier.weight(1f).height(52.dp)) { Text(s(R.string.paste)) }
                            Button(onClick = { if (gemmaAvailable) onAnalyze() else onCheckMessage() }, enabled = message.isNotBlank() && !gemmaBusy, modifier = Modifier.weight(2f).height(52.dp)) {
                                Text(s(if (gemmaBusy) R.string.checking_message else R.string.check_message), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Text(s(R.string.check_yourself_body), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                    }
                }
                if (messageChecked) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (messageFindings.isEmpty()) Color.White else Color(0xFFFFF3D4)), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(s(if (messageFindings.isEmpty()) R.string.no_phrase else R.string.pressure_signals), style = MaterialTheme.typography.titleLarge, color = ink)
                            if (messageFindings.isEmpty()) Text(s(R.string.not_safe_proof), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            else messageFindings.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = ink) }
                            if (messageFindings.isNotEmpty()) Text(s(R.string.warning_not_proof), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            if (!demoMode && messageFindings.isNotEmpty()) {
                                val linkedToThisPayment = app.thehro.core.AutomaticMessageMonitor.appliesToPayment(sharedMessageLinkedVpa, payment.vpa)
                                if (linkedToThisPayment) {
                                    Text(s(R.string.counted_this), style = MaterialTheme.typography.labelLarge, color = Color(0xFF1E7A4F))
                                } else if (sharedMessageArmed) {
                                    Text(s(R.string.count_next), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                } else {
                                    OutlinedButton(onClick = onLinkSharedMessage, modifier = Modifier.fillMaxWidth()) {
                                        Text(s(if (messageReturnScreen == "review") R.string.use_with_payment else R.string.count_in_next))
                                    }
                                }
                            }
                        }
                    }
                }
                if (gemmaResult.isNotBlank()) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F3)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s(R.string.gemma_explain), style = MaterialTheme.typography.titleMedium, color = ink)
                            Text(gemmaResult, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            gemmaLatency?.let { Text(s(R.string.on_device_ms, it.toInt()), style = MaterialTheme.typography.labelLarge, color = Color(0xFF536079)) }
                        }
                    }
                } else if (gemmaError != null && gemmaAnalyzedMessage == message) {
                    Text(gemmaError, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                } else if (messageChecked) {
                    Text(s(if (gemmaAvailable) R.string.checked_gemma else R.string.checked_rules), style = MaterialTheme.typography.bodySmall, color = Color(0xFF536079))
                }
                if (messageReturnScreen == "review") Button(onClick = { onScreenChange("review") }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.return_payment)) }
                InboxSection(demoMode)
            }
            "review" -> {
                Text(s(R.string.check_before_pay), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text(s(R.string.review_intro), color = Color(0xFF536079), style = MaterialTheme.typography.bodyMedium)
                if (!demoMode && automaticMessageSignal != null) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D4)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val mins = ((System.currentTimeMillis() - automaticMessageSignal.observedAt) / 60_000).coerceAtLeast(0)
                            Text(s(R.string.suspicious_msg, automaticMessageSignal.source, if (mins == 0L) s(R.string.just_now) else s(R.string.min_ago, mins.toInt())), style = MaterialTheme.typography.titleMedium, color = ink)
                            Text("${automaticMessageSignal.findings.take(3).joinToString("; ")}.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            Text(s(if (automaticMessageSignal.vpas.any { it.equals(payment.vpa, true) }) R.string.named_vpa else R.string.counts_30),
                                style = MaterialTheme.typography.bodyMedium, color = Color(0xFF8A5A00))
                            TextButton(onClick = onForgetMessageSignal, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.msg_unrelated)) }
                        }
                    }
                }
                if (!demoMode && messageChecked && messageFindings.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F3)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s(R.string.shared_context), style = MaterialTheme.typography.titleMedium, color = ink)
                            Text(s(if (sharedMessageLinkedToPayment) R.string.msg_about_this else if (sharedMessageArmed) R.string.msg_different else R.string.msg_not_counted), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            if (!sharedMessageLinkedToPayment) OutlinedButton(onClick = { onScreenChange("message") }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.link_review_msg)) }
                        }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(50.dp).background(Color(0xFFFFE7A8), CircleShape), contentAlignment = Alignment.Center) {
                                Text(payment.name.ifBlank { payment.vpa }.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = Color(0xFF4A3510), fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(s(R.string.paying), style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
                                Text(payment.name.ifBlank { payment.vpa }, style = MaterialTheme.typography.titleLarge, color = ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(payment.vpa, style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (payment.note.isNotBlank()) Text(s(R.string.qr_note, payment.note), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        OutlinedTextField(
                            value = amountInput,
                            onValueChange = { value -> if (value.matches(Regex("^\\d{0,8}(\\.\\d{0,2})?$"))) onAmountInput(value) },
                            label = { Text(s(R.string.amount_rupees)) },
                            placeholder = { Text(s(R.string.qr_no_amount)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        if (payment.amount <= 0.0) Text(s(R.string.enter_amount_hint), color = Color(0xFF9A3412), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.scan_different)) }
                    }
                }
                if (payment.amount > 0) {
                    // Every check Thehro ran on this payee, passed or not, so the person sees the QR was actually examined.
                    val ids = assessment.reasons.associateBy { it.id }
                    val ctx = LocalContext.current
                    val checks = buildList {
                        add(("new-payee" !in ids) to s(if ("new-payee" in ids) R.string.chk_first_time else R.string.chk_paid_before))
                        add(("qr-swap" !in ids) to (ids["qr-swap"]?.text ?: s(R.string.chk_not_lookalike)))
                        if ("lookalike-handle" in ids) add(false to s(R.string.qc_handle_bad, "@" + payment.vpa.substringAfter('@')))
                        if (communityChecked || "community" in ids) add(("community" !in ids) to (ids["community"]?.text ?: s(R.string.chk_no_reports)))
                        add(("impersonation" !in ids) to s(if ("impersonation" in ids) R.string.chk_official else R.string.chk_not_official))
                        add(("vpa-in-message" !in ids) to s(if ("vpa-in-message" in ids) R.string.chk_vpa_in_msg else R.string.chk_not_in_msg))
                        if ("receive-trap" in ids) add(false to ids["receive-trap"]!!.local(ctx))
                    }
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s(R.string.payee_checks), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                            checks.forEach { (ok, text) -> Text("${if (ok) "✓" else "⚠"}  $text", style = MaterialTheme.typography.bodyMedium, color = if (ok) Color(0xFF1E7A4F) else Color(0xFFB42318)) }
                            Text(s(R.string.bank_name_warning, payment.name.ifBlank { s(R.string.who_you_expect) }),
                                style = MaterialTheme.typography.bodyMedium, color = Color(0xFF8A5A00))
                        }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = when {
                    payment.amount <= 0 -> surface
                    assessment.level == app.thehro.core.Level.HOLD || assessment.level == app.thehro.core.Level.BLOCK -> Color(0xFFFFEAE6)
                    assessment.level == app.thehro.core.Level.CHECK -> Color(0xFFFFF6D9)
                    else -> Color(0xFFE6F4EC)
                }), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(s(R.string.verdict_label), style = MaterialTheme.typography.labelMedium, color = Color(0xFF667085))
                        Text(s(when {
                            payment.amount <= 0 -> R.string.v_add_amount
                            assessment.level == app.thehro.core.Level.BLOCK -> R.string.v_review
                            assessment.level == app.thehro.core.Level.HOLD -> R.string.v_hold
                            assessment.level == app.thehro.core.Level.CHECK -> R.string.v_check
                            else -> R.string.v_ok
                        }), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = when {
                            payment.amount <= 0 -> ink
                            assessment.level == app.thehro.core.Level.HOLD || assessment.level == app.thehro.core.Level.BLOCK -> MaterialTheme.colorScheme.error
                            assessment.level == app.thehro.core.Level.CHECK -> Color(0xFF8A5A00)
                            else -> Color(0xFF1E7A4F)
                        })
                        if (payment.amount <= 0) {
                            Text(s(R.string.enter_amount_check), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        } else {
                            Text(s(R.string.why_says), style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
                            val reasonCtx = LocalContext.current
                            assessment.reasons.sortedByDescending { it.points }.forEach { reason -> Text("• ${reason.local(reasonCtx)}", style = MaterialTheme.typography.bodyMedium) }
                            if (assessment.reasons.isEmpty()) Text(s(R.string.nothing_wrong), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        }
                        if (payment.amount > 0 && !externalUpiAppAvailable) {
                            Text(s(R.string.no_upi_app), color = Color(0xFF8A5A00), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (assessment.level == app.thehro.core.Level.HOLD) Button(onClick = onBeginHold, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.hold_risky)) }
                        else if (externalUpiAppAvailable) Button(onClick = onContinue, enabled = payment.amount > 0 && assessment.level != app.thehro.core.Level.BLOCK && !checkingReports, modifier = Modifier.fillMaxWidth()) {
                            Text(s(when { payment.amount <= 0 -> R.string.enter_amount_continue; checkingReports -> R.string.checking_reports; else -> R.string.continue_upi_app }))
                        }
                        else if (payment.amount <= 0) Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.enter_amount_continue)) }
                        else OutlinedButton(onClick = onRefreshUpiApps, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.check_again)) }
                        if (assessment.reasons.isNotEmpty()) OutlinedButton(onClick = onSpeak, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.hear_explanation)) }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (callActive || callRinging) Color(0xFFFFF3D4) else Color(0xFFE3E9F3)), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s(when { manualCallActive -> R.string.sig_manual; callRinging -> R.string.sig_ringing; callActive -> R.string.sig_active; else -> R.string.sig_none }), style = MaterialTheme.typography.labelLarge, color = ink)
                        Text(s(when {
                            manualCallActive -> R.string.sig_d_manual
                            callRinging -> R.string.sig_d_ringing
                            callActive && internetCall -> R.string.sig_d_internet
                            callActive -> R.string.sig_d_phone
                            callScreeningEnabled -> R.string.sig_d_none
                            else -> R.string.sig_d_off
                        }), style = MaterialTheme.typography.bodyMedium, color = ink)
                        if (callActive) {
                            val answerText = mapOf("asks-pay" to s(R.string.ans_pay), "authority" to s(R.string.ans_authority), "stay-on" to s(R.string.ans_stay))
                            if (callAnswers.isNotEmpty()) Text(s(R.string.told_thehro, callAnswers.joinToString(", ") { answerText[it] ?: it }), style = MaterialTheme.typography.bodyMedium, color = ink)
                            Button(onClick = { onScreenChange("callcheck") }, modifier = Modifier.fillMaxWidth()) { Text(s(if (callAnswers.isEmpty()) R.string.check_this_call else R.string.change_told)) }
                        }
                        if (canMarkCall || manualCallActive) TextButton(onClick = onToggleCall, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(s(if (manualCallActive) R.string.clear_manual else R.string.add_manual)) }
                    }
                }
                if (!demoMode && payment.vpa.isNotBlank()) {
                    TextButton(onClick = onReportScam, enabled = !reportedThisPayee, modifier = Modifier.fillMaxWidth()) {
                        Text(s(if (reportedThisPayee) R.string.reported_this else R.string.report_this), color = if (reportedThisPayee) Color(0xFF1E7A4F) else Color(0xFFB42318))
                    }
                }
                OutlinedButton(onClick = { onScreenChange("message") }, modifier = Modifier.fillMaxWidth()) { Text(s(if (messageChecked) R.string.review_msg_signals else R.string.check_msg_payment)) }
            }
            else -> {
                Text(s(R.string.trusted_person), style = MaterialTheme.typography.headlineSmall)
                Text(s(if (demoMode) R.string.guardian_demo_intro else R.string.guardian_intro), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (demoMode) {
                            Text(s(R.string.priya_demo_title), style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                            Text(s(R.string.demo_no_contacts), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                        } else {
                            Text(if (trustedName.isBlank()) s(R.string.no_person) else trustedName, style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                            Text(if (trustedPhone.isBlank()) s(R.string.choice_stays) else trustedPhone, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Button(onClick = onSelectTrusted, modifier = Modifier.fillMaxWidth()) { Text(s(if (trustedName.isBlank()) R.string.choose_contacts else R.string.change_trusted)) }
                            if (trustedPhone.isNotBlank()) {
                                OutlinedButton(onClick = onPairTrusted, modifier = Modifier.fillMaxWidth()) { Text(if (trustedPaired) s(R.string.send_setup_again) else s(R.string.send_setup, trustedName.substringBefore(' '))) }
                                Text(s(if (trustedPaired) R.string.link_sent_note else R.string.not_setup_note),
                                    style = MaterialTheme.typography.bodySmall, color = if (trustedPaired) Color(0xFF1E7A4F) else Color(0xFF8A5A00))
                            }
                        }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F2)), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(s(R.string.what_next), style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
                        Text(s(R.string.what_next_body), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                    }
                }
            }
        }
       }
       // Android 15+ draws edge to edge: the tabs sit above the phone's own back/home buttons, white running behind them.
       Row(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
           val recentWarning = activity.any { it.warning && System.currentTimeMillis() - it.at < 60 * 60_000 }
           listOf(Triple(R.drawable.ic_nav_home, s(R.string.nav_home), "home"), Triple(R.drawable.ic_nav_scan, s(R.string.nav_pay), "scan"), Triple(R.drawable.ic_nav_activity, s(R.string.activity), "activity"), Triple(R.drawable.ic_nav_settings, s(R.string.settings), "settings")).forEach { (icon, label, destination) ->
               val selected = when (destination) { "scan" -> screen in setOf("scan", "review", "upi", "callcheck"); "home" -> screen in setOf("home", "guide"); "settings" -> screen in setOf("settings", "guardian", "privacy"); "activity" -> screen in setOf("activity", "message", "calls", "payments"); else -> false }
               Column(
                   Modifier.weight(1f).tourTarget("nav-$destination", tourTargets).clickable { onScreenChange(destination) }.padding(vertical = 2.dp).semantics { contentDescription = label },
                   horizontalAlignment = Alignment.CenterHorizontally,
                   verticalArrangement = Arrangement.spacedBy(3.dp)
               ) {
                   Box(Modifier.background(if (selected) Color(0xFFFFE7A8) else Color.Transparent, RoundedCornerShape(50.dp)).padding(horizontal = 18.dp, vertical = 5.dp)) {
                       Icon(painterResource(icon), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(24.dp))
                       if (destination == "activity" && recentWarning) Box(Modifier.align(Alignment.TopEnd).size(9.dp).background(Color(0xFFD92D20), CircleShape))
                   }
                   Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) ink else Color(0xFF667085), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
               }
           }
       }
      }
      if (!tourDone && !demoMode && screen == "home") SpotlightTour(HOME_TOUR, tourTargets, pageScroll) {
          tourPrefs.edit().putBoolean("tour_done", true).apply(); tourDone = true
      }
    }
}

// Honor, Huawei and Xiaomi stop background apps on their own; send the user to the screen that allows Thehro to keep running.
private fun openBackgroundSettings(ctx: Context) {
    listOf(
        Intent("hihonor.intent.action.HSM_STARTUPAPP_MANAGER"),
        Intent("huawei.intent.action.HSM_STARTUPAPP_MANAGER"),
        Intent().setComponent(android.content.ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
        Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
    ).firstOrNull { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
    Toast.makeText(ctx, ctx.getString(R.string.find_thehro_bg), Toast.LENGTH_LONG).show()
}

@Composable
private fun CallsSection(demoMode: Boolean) {
    val ctx = LocalContext.current
    Text(s(R.string.calls), style = MaterialTheme.typography.headlineSmall, color = Color(0xFF1B2A4A), fontWeight = FontWeight.SemiBold)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s(R.string.judge_call_title), style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A), fontWeight = FontWeight.SemiBold)
            Text(s(R.string.judge_call_body),
                style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
        }
    }
    if (demoMode) { Text(s(R.string.real_calls_hidden), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085)); return }
    var calls by remember { mutableStateOf(app.thehro.data.CallBook.load(ctx)) }
    // Calls that something followed (a message from that number, a QR, a payment) are shown as one story each.
    val stories = remember(calls) { app.thehro.data.CallStoryStore.recent(ctx).filter { st -> st.events.any { it.kind != app.thehro.core.CallStory.Kind.CALL } }.take(3) }
    if (stories.isNotEmpty()) {
        Text(s(R.string.story_past), style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A), fontWeight = FontWeight.SemiBold)
        stories.forEach { CallStoryCard(it) }
    }
    val inbox = remember(calls) { app.thehro.data.MessageInbox.load(ctx) }
    DisposableEffect(Unit) {
        val prefs = ctx.getSharedPreferences(app.thehro.data.CallBook.PREFS, Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> calls = app.thehro.data.CallBook.load(ctx) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var filter by remember { mutableStateOf("all") }
    var open by remember { mutableStateOf<Long?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("all" to s(R.string.all), "phone" to s(R.string.phone), "whatsapp" to "WhatsApp").forEach { (key, label) ->
            val n = calls.count { key == "all" || it.source == key }
            Box(Modifier.background(if (filter == key) Color(0xFF14213D) else Color.White, RoundedCornerShape(50.dp)).clickable { filter = key }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                Text("$label  $n", color = if (filter == key) Color.White else Color(0xFF14213D), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    val shown = calls.filter { filter == "all" || it.source == filter }
    if (shown.isEmpty()) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Text(s(R.string.no_calls),
            Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
    }
    shown.take(60).forEach { c -> CallCard(c, app.thehro.data.CallBook.messagesAfter(c, inbox), open == c.at) { open = if (open == c.at) null else c.at } }
}

@Composable
private fun CallCard(c: app.thehro.data.CallRecord, after: List<app.thehro.data.InboxMessage>, expanded: Boolean, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var reports by remember(c.key) { mutableStateOf(0) }
    LaunchedEffect(c.key, expanded) { if (expanded && c.key.length == 10 && c.key.all(Char::isDigit)) reports = app.thehro.data.CommunityReports.count(c.key, "phone") ?: 0 }
    val level = app.thehro.data.CallBook.level(c, after, reports)
    val (badge, color) = when (level) {
        "scam" -> s(if (c.verdict == "scam") R.string.you_marked_scam else R.string.looks_scam) to Color(0xFFB42318)
        "careful" -> s(R.string.be_careful) to Color(0xFF8A5A00)
        "safe" -> s(R.string.not_scam) to Color(0xFF1E7A4F)
        "outgoing" -> s(R.string.you_called) to Color(0xFF536079)
        else -> s(R.string.saved_contact) to Color(0xFF1E7A4F)
    }
    val number = c.key.takeIf { it.length == 10 && it.all(Char::isDigit) }
    Card(Modifier.fillMaxWidth().clickable(onClick = onToggle), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(42.dp).background(color.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) {
                    if (c.source == "whatsapp") Text("W", color = color, fontWeight = FontWeight.Bold) else Icon(painterResource(R.drawable.ic_phone), contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(when { c.outgoing -> s(R.string.outgoing_call); c.caller == "WhatsApp or internet call" -> s(R.string.internet_call); c.caller == "Unknown caller" -> s(R.string.unknown_caller); else -> c.caller },
                        style = MaterialTheme.typography.titleMedium, color = Color(0xFF14213D), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${if (c.source == "whatsapp") "WhatsApp" else s(R.string.phone)} · ${if (!c.answered) s(R.string.missed) else if (c.minutes < 1) s(R.string.under_minute) else s(R.string.n_min, c.minutes.toInt())} · ${relativeTime(c.at)}",
                        style = MaterialTheme.typography.labelSmall, color = Color(0xFF98A2B3))
                }
                Text(badge, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
            }
            if (!expanded) return@Column
            val signals = app.thehro.data.CallBook.signals(c, after, reports)
            if (signals.isEmpty()) Text(s(R.string.nothing_suspicious_call), style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E7A4F))
            signals.forEach { Text("⚠  $it", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { app.thehro.data.CallBook.mark(ctx, c.at, "scam"); app.thehro.data.MessageInbox.setTrusted(ctx, c.caller, false) },
                    modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318))) { Text(s(R.string.it_was_scam)) }
                OutlinedButton(onClick = { app.thehro.data.CallBook.mark(ctx, c.at, "safe") }, modifier = Modifier.weight(1f)) { Text(s(R.string.not_scam)) }
            }
            if (c.verdict != "scam" && !app.thehro.data.MessageInbox.isTrusted(ctx, c.caller)) TextButton(onClick = {
                app.thehro.data.CallBook.mark(ctx, c.at, "safe")
                app.thehro.data.MessageInbox.setTrusted(ctx, c.caller, true)
                Toast.makeText(ctx, ctx.getString(R.string.wont_check_caller, c.caller), Toast.LENGTH_LONG).show()
            }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.i_know_stop, c.caller)) }
            if (c.verdict == "scam") {
                if (number != null && c.source == "phone") OutlinedButton(onClick = {
                    app.thehro.data.MessageInbox.setBlocked(ctx, number, true)
                    Toast.makeText(ctx, ctx.getString(R.string.reject_calls), Toast.LENGTH_LONG).show()
                }, modifier = Modifier.fillMaxWidth()) { Text(s(if (app.thehro.data.MessageInbox.isBlocked(ctx, number)) R.string.calls_blocked else R.string.block_calls)) }
                else OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage("com.whatsapp")) }
                    Toast.makeText(ctx, ctx.getString(R.string.open_chat_block, c.caller), Toast.LENGTH_LONG).show()
                }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.block_in_whatsapp, c.caller)) }
                val details = "Caller: ${c.caller}\nWhen: ${java.time.Instant.ofEpochMilli(c.at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a"))}\nVia: ${if (c.source == "whatsapp") "WhatsApp call" else "Phone call"}"
                fun copyAndOpen(url: String) {
                    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Scam call details", details))
                    Toast.makeText(ctx, ctx.getString(R.string.copied_call), Toast.LENGTH_LONG).show()
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
                Button(onClick = { copyAndOpen("https://sancharsaathi.gov.in/sfc/") }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.report_govt)) }
                OutlinedButton(onClick = { copyAndOpen("https://cybercrime.gov.in/") }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.file_cybercrime)) }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) } }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.lost_money)) }
                if (number != null) TextButton(onClick = {
                    scope.launch {
                        val ok = app.thehro.data.CommunityReports.report(ctx, number, "phone")
                        Toast.makeText(ctx, ctx.getString(if (ok) R.string.thanks_warned_number else R.string.report_send_failed), Toast.LENGTH_LONG).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.warn_others)) }
            }
        }
    }
}

@Composable
private fun InboxSection(demoMode: Boolean) {
    val ctx = LocalContext.current
    if (demoMode) {
        Text(s(R.string.real_msgs_hidden), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
        return
    }
    var messages by remember { mutableStateOf(app.thehro.data.MessageInbox.load(ctx)) }
    DisposableEffect(Unit) {
        val prefs = ctx.getSharedPreferences(app.thehro.data.MessageInbox.PREFS, Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> messages = app.thehro.data.MessageInbox.load(ctx) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var filter by remember { mutableStateOf("all") }
    var open by remember { mutableStateOf<Long?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("all" to s(R.string.all), "whatsapp" to "WhatsApp", "sms" to "SMS").forEach { (key, label) ->
            val n = messages.count { key == "all" || it.source == key }
            Box(Modifier.background(if (filter == key) Color(0xFF14213D) else Color.White, RoundedCornerShape(50.dp)).clickable { filter = key }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                Text("$label  $n", color = if (filter == key) Color.White else Color(0xFF14213D), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    val shown = messages.filter { filter == "all" || it.source == filter }
    if (shown.isEmpty()) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
            Text(s(R.string.no_messages),
                Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
        }
    }
    shown.take(60).forEach { m -> InboxMessageCard(m, open == m.id) { open = if (open == m.id) null else m.id } }
}

@Composable
private fun InboxMessageCard(m: app.thehro.data.InboxMessage, expanded: Boolean, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val alert = m.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD
    val (badge, badgeColor) = when {
        m.verdict == "scam" -> s(R.string.you_marked_scam) to Color(0xFFB42318)
        m.verdict == "safe" || m.verdict == "trusted" -> s(R.string.not_scam) to Color(0xFF1E7A4F)
        alert -> s(R.string.looks_scam) to Color(0xFFB42318)
        m.findings.any { !it.startsWith(app.thehro.core.SenderCheck.NOTE) } -> s(R.string.be_careful) to Color(0xFF8A5A00)
        else -> s(R.string.looks_normal) to Color(0xFF1E7A4F)
    }
    val number = app.thehro.data.MessageInbox.phoneNumber(m.sender)
    Card(Modifier.fillMaxWidth().clickable(onClick = onToggle), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(42.dp).background(badgeColor.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) {
                    Text(m.sender.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", color = badgeColor, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text(m.sender, style = MaterialTheme.typography.titleMedium, color = Color(0xFF14213D), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${if (m.source == "whatsapp") "WhatsApp" else "SMS"} · ${relativeTime(m.at)}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF98A2B3))
                }
                Text(badge, style = MaterialTheme.typography.labelMedium, color = badgeColor, fontWeight = FontWeight.SemiBold)
            }
            Text(m.text, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF384660), maxLines = if (expanded) 30 else 3, overflow = TextOverflow.Ellipsis)
            if (m.ai != null) Text(s(R.string.ai_line, s(when (m.ai) { "scam" -> R.string.ai_scam; "suspicious" -> R.string.ai_suspicious; else -> R.string.ai_safe }), m.aiReason.orEmpty()),
                style = MaterialTheme.typography.bodySmall, color = if (m.ai == "safe") Color(0xFF1E7A4F) else Color(0xFFB42318), maxLines = if (expanded) 8 else 2, overflow = TextOverflow.Ellipsis)
            if (!expanded) return@Column
            m.findings.filterNot { it.startsWith("Thehro's AI: ") }.forEach {
                // Notes about the sender explain why Thehro stayed calm; they are not warnings.
                if (it.startsWith(app.thehro.core.SenderCheck.NOTE)) Text("✓  ${it.removePrefix(app.thehro.core.SenderCheck.NOTE)}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E7A4F))
                else Text("⚠  $it", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00))
            }
            var aiAnswer by remember(m.id) { mutableStateOf<String?>(null) }
            if (m.ai != null) Unit else if (aiAnswer == null) {
                TextButton(onClick = {
                    aiAnswer = ctx.getString(R.string.asking_gemini)
                    scope.launch {
                        // The same plain facts the automatic check sends: who sent it and whether that number just called.
                        val inBook = app.thehro.data.MessageInbox.fromSavedContact(ctx, m.sender, m.source)
                        val facts = app.thehro.data.MessageInbox.aiFacts(ctx, m.source, m.sender, inBook && app.thehro.data.MessageInbox.trustContacts(ctx), inBook,
                            app.thehro.core.MessageCheck(m.score, m.findings, emptyList()), m.at)
                        val r = app.thehro.data.CommunityReports.explain(ctx, app.thehro.data.MessageInbox.maskNumbers(m.text), "message", facts)
                        aiAnswer = if (r == null) ctx.getString(R.string.ai_no_answer)
                            else ctx.getString(R.string.ai_says, r.optString("verdict").uppercase(), r.optString("reason"), r.optString("tip"))
                    }
                }) { Text(s(R.string.ask_ai_explain)) }
            } else {
                Text(aiAnswer!!, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF14213D), modifier = Modifier.background(Color(0xFFEEF2FF), RoundedCornerShape(14.dp)).padding(12.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    app.thehro.data.MessageInbox.mark(ctx, m.id, "scam")
                    app.thehro.data.MessageInbox.setTrusted(ctx, m.sender, false)
                    // A message the user calls a scam counts in their next payments, like an automatic alert.
                    val vpas = app.thehro.core.MessageHeuristics.analyze(m.text).vpas
                    app.thehro.data.AutomaticMessageSignalStore.save(ctx, m.source, app.thehro.core.MessageCheck(.8, (m.findings + "You marked this message as a scam").distinct(), vpas), sender = m.sender)
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318))) { Text(s(R.string.its_scam)) }
                OutlinedButton(onClick = {
                    app.thehro.data.MessageInbox.mark(ctx, m.id, "safe")
                    if (alert) app.thehro.data.AutomaticMessageSignalStore.consume(ctx)
                }, modifier = Modifier.weight(1f)) { Text(s(R.string.not_scam)) }
            }
            val knownSender = app.thehro.data.MessageInbox.isTrusted(ctx, m.sender)
            if (!knownSender && m.verdict != "scam") TextButton(onClick = {
                app.thehro.data.MessageInbox.mark(ctx, m.id, "trusted")
                app.thehro.data.MessageInbox.setTrusted(ctx, m.sender, true)
                if (alert) app.thehro.data.AutomaticMessageSignalStore.consume(ctx)
                Toast.makeText(ctx, ctx.getString(R.string.wont_check_sender, m.sender), Toast.LENGTH_LONG).show()
            }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.i_know_stop, m.sender)) }
            if (m.verdict == "scam") {
                Text(s(R.string.block), style = MaterialTheme.typography.labelLarge, color = Color(0xFF667085))
                if (number != null) {
                    OutlinedButton(onClick = {
                        app.thehro.data.MessageInbox.setBlocked(ctx, number, true)
                        Toast.makeText(ctx, ctx.getString(R.string.reject_calls_texts), Toast.LENGTH_LONG).show()
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))) }
                    }, modifier = Modifier.fillMaxWidth()) { Text(s(if (app.thehro.data.MessageInbox.isBlocked(ctx, number)) R.string.blocked_open_chat else R.string.block_calls)) }
                } else {
                    OutlinedButton(onClick = {
                        val pkg = if (m.source == "whatsapp") "com.whatsapp" else null
                        val intent = pkg?.let { ctx.packageManager.getLaunchIntentForPackage(it) } ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
                        runCatching { ctx.startActivity(intent) }
                        Toast.makeText(ctx, ctx.getString(R.string.open_chat_block, m.sender), Toast.LENGTH_LONG).show()
                    }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.block_in_app, m.sender, if (m.source == "whatsapp") "WhatsApp" else s(R.string.messages))) }
                }
                Text(s(R.string.report_complaint), style = MaterialTheme.typography.labelLarge, color = Color(0xFF667085))
                val details = "Sender: ${m.sender}\nReceived: ${java.time.Instant.ofEpochMilli(m.at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a"))}\nVia: ${if (m.source == "whatsapp") "WhatsApp" else "SMS"}\nMessage: ${m.text}"
                fun copyAndOpen(url: String) {
                    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Scam message details", details))
                    Toast.makeText(ctx, ctx.getString(R.string.copied_msg), Toast.LENGTH_LONG).show()
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
                Button(onClick = { copyAndOpen("https://sancharsaathi.gov.in/sfc/") }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.report_govt)) }
                OutlinedButton(onClick = { copyAndOpen("https://cybercrime.gov.in/") }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.file_cybercrime)) }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) } }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.lost_money)) }
                TextButton(onClick = {
                    scope.launch {
                        val targets = app.thehro.core.MessageHeuristics.analyze(m.text).vpas.map { it to "upi" } + listOfNotNull(number?.let { it to "phone" })
                        val ok = targets.isNotEmpty() && targets.all { (value, kind) -> app.thehro.data.CommunityReports.report(ctx, value, kind) }
                        Toast.makeText(ctx, ctx.getString(when { targets.isEmpty() -> R.string.no_target; ok -> R.string.thanks_warned; else -> R.string.report_send_failed }), Toast.LENGTH_LONG).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.warn_others)) }
            } else if (knownSender) {
                Text(s(R.string.know_sender_note), style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E7A4F))
            }
        }
    }
}

@Composable
private fun ShieldCard(onCall: Boolean, allOn: Boolean, title: String, subtitle: String, stats: List<Pair<String, String>>, rows: @Composable () -> Unit) {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "shield")
    val scale by pulse.animateFloat(1f, 1.35f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1600), androidx.compose.animation.core.RepeatMode.Restart), label = "scale")
    val alpha by pulse.animateFloat(.45f, 0f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1600), androidx.compose.animation.core.RepeatMode.Restart), label = "alpha")
    val accent = when { onCall -> Color(0xFFF2A900); allOn -> Color(0xFF34C17E); else -> Color(0xFFF2A900) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.Transparent), shape = RoundedCornerShape(28.dp)) {
        Column(Modifier.background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF14213D), if (onCall) Color(0xFF4A3510) else Color(0xFF22375E)))).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    if (allOn || onCall) Box(Modifier.size(52.dp).graphicsLayer { scaleX = scale; scaleY = scale }.background(accent.copy(alpha = alpha), CircleShape))
                    Box(Modifier.size(52.dp).background(accent, CircleShape), contentAlignment = Alignment.Center) {
                        if (onCall || !allOn) Text("!", color = Color(0xFF14213D), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        else Icon(painterResource(R.drawable.ic_shield), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(30.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFC9D3E3))
                }
            }
            Text(s(R.string.checked_today), style = MaterialTheme.typography.labelSmall, color = Color(0xFF9FB0CC))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                stats.forEach { (n, label) ->
                    Column(Modifier.weight(1f).background(Color(0x1AFFFFFF), RoundedCornerShape(16.dp)).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(n, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                        Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFC9D3E3), maxLines = 1)
                    }
                }
            }
            HorizontalDivider(color = Color(0x26FFFFFF))
            rows()
        }
    }
}

@Composable
private fun QuickAction(title: String, subtitle: String, icon: Int, background: Color, content: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(130.dp).background(background, RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(16.dp).semantics { contentDescription = title },
        verticalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.size(40.dp).background(Color(0x33FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(24.dp))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = content, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = .75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Dark status and navigation bar icons on a light screen, light ones on a dark screen. */
@Composable
internal fun SystemBarIcons(onLight: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        androidx.core.view.WindowCompat.getInsetsController(window, view).run { isAppearanceLightStatusBars = onLight; isAppearanceLightNavigationBars = onLight }
    }
}

/** Today's (total, warnings) for messages, calls and payments: the home shield and the Activity tiles count the same things. */
private fun todayCounts(ctx: Context, activity: List<app.thehro.data.ActivityEvent>, demoMode: Boolean): List<Pair<Int, Int>> {
    if (demoMode) return List(3) { 0 to 0 }
    val midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val messages = app.thehro.data.MessageInbox.load(ctx).filter { it.at >= midnight }
    val calls = app.thehro.data.CallBook.load(ctx).filter { it.at >= midnight }
    val payments = activity.filter { it.kind == "payment" && it.at >= midnight }
    return listOf(messages.size to messages.count { it.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD && it.verdict != "safe" },
        calls.size to calls.count { it.verdict == "scam" || (!it.saved && !it.outgoing && it.verdict != "safe") },
        payments.size to payments.count { it.warning })
}

@Composable
private fun SmallAction(title: String, icon: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(60.dp).background(Color.White, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp).semantics { contentDescription = title },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(32.dp).background(Color(0xFFEEF1F5), CircleShape), contentAlignment = Alignment.Center) { Icon(painterResource(icon), contentDescription = null, tint = Color(0xFF14213D), modifier = Modifier.size(18.dp)) }
        Text(title, style = MaterialTheme.typography.titleSmall, color = Color(0xFF14213D), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun relativeTime(at: Long, now: Long = System.currentTimeMillis()): String {
    val mins = (now - at) / 60_000
    return when {
        mins < 1 -> s(R.string.just_now)
        mins < 60 -> s(R.string.min_ago, mins.toInt())
        mins < 24 * 60 -> s(R.string.hr_ago, (mins / 60).toInt())
        else -> java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM, h:mm a"))
    }
}

@Composable
private fun ActivityCard(events: List<app.thehro.data.ActivityEvent>, demoMode: Boolean, onSeeAll: (() -> Unit)?, title: String = s(R.string.live_activity),
    footnote: String? = null,
    onOpen: ((app.thehro.data.ActivityEvent) -> Unit)? = null,
    empty: String = s(R.string.activity_empty)) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).background(Color(0xFF34C17E), CircleShape))
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFF14213D), fontWeight = FontWeight.SemiBold)
                }
                if (onSeeAll != null) TextButton(onClick = onSeeAll) { Text(s(R.string.see_all)) }
            }
            if (demoMode) Text(s(R.string.activity_paused), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
            else if (events.isEmpty()) Text(empty, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
            else events.forEach { e ->
                Row(Modifier.fillMaxWidth().then(if (onOpen != null) Modifier.clickable { onOpen(e) } else Modifier), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(38.dp).background(if (e.warning) Color(0xFFFFE4E0) else Color(0xFFE6F4EC), CircleShape), contentAlignment = Alignment.Center) {
                        val tint = if (e.warning) Color(0xFFB42318) else Color(0xFF1E7A4F)
                        if (e.kind == "whatsapp") Text("W", color = tint, fontWeight = FontWeight.Bold)
                        else Icon(painterResource(when (e.kind) { "call" -> R.drawable.ic_phone; "payment" -> R.drawable.ic_rupee; else -> R.drawable.ic_message }), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = MaterialTheme.typography.bodyLarge, color = if (e.warning) Color(0xFFB42318) else Color(0xFF14213D), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(e.detail, style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(relativeTime(e.at), style = MaterialTheme.typography.labelSmall, color = Color(0xFF98A2B3))
                }
            }
            if (!demoMode && footnote != null) Text(footnote, style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E7A4F))
        }
    }
}

private fun activityDestination(e: app.thehro.data.ActivityEvent) = when (e.kind) { "call" -> "calls"; "payment" -> "payments"; else -> "message" }

/**
 * One call and what followed it, as one story: who called, a risk meter that rises with each linked SMS, QR, payment link or
 * UPI app, and, while it matters, the three questions that give away a scam call plus a one-tap call to the trusted person.
 */
@Composable
private fun CallStoryCard(story: app.thehro.core.CallStory.Story, answers: Set<String> = emptySet(), onToggleAnswer: ((String) -> Unit)? = null,
                          onCheckCall: (() -> Unit)? = null, now: Long = System.currentTimeMillis()) {
    val ctx = LocalContext.current
    val ink = Color(0xFF14213D)
    val withAnswers = story.copy(events = story.events + answers.map { app.thehro.core.CallStory.Event(now, app.thehro.core.CallStory.Kind.ANSWER, it) })
    val score = app.thehro.core.CallStory.risk(withAnswers)
    val level = app.thehro.core.CallStory.level(score)
    val (tint, bg) = when (level) {
        app.thehro.core.CallStory.Level.DANGER -> Color(0xFFB42318) to Color(0xFFFFF1EF)
        app.thehro.core.CallStory.Level.CAREFUL -> Color(0xFF8A5A00) to Color(0xFFFFF6D9)
        app.thehro.core.CallStory.Level.CALM -> Color(0xFF1E7A4F) to Color.White
    }
    val who = story.callerLabel ?: s(R.string.unknown_caller)
    val live = story.endedAt == null
    val mins = (((if (live) now - story.startedAt else now - story.endedAt!!)) / 60_000).toInt().coerceAtLeast(0)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = bg), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(38.dp).background(tint.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_phone), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(s(R.string.story_title), style = MaterialTheme.typography.labelMedium, color = Color(0xFF667085))
                    Text(if (live) s(R.string.story_live, who, mins) else s(R.string.story_ended, who, mins), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(s(when (level) { app.thehro.core.CallStory.Level.DANGER -> R.string.story_level_danger; app.thehro.core.CallStory.Level.CAREFUL -> R.string.story_level_careful; else -> R.string.story_level_calm }),
                style = MaterialTheme.typography.bodyMedium, color = tint, fontWeight = FontWeight.SemiBold)
            androidx.compose.material3.LinearProgressIndicator(progress = { score / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp), color = tint, trackColor = tint.copy(alpha = .15f))
            Text(s(R.string.story_risk, score), style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
            if (app.thehro.core.Reports.confirmed(story.reports) || app.thehro.core.Reports.hint(story.reports)) Text(s(R.string.upi_pause_reports, story.reports), style = MaterialTheme.typography.bodySmall, color = Color(0xFFB42318))
            app.thehro.core.CallStory.timeline(story).forEach { e ->
                val warn = e.kind != app.thehro.core.CallStory.Kind.CALL && e.kind != app.thehro.core.CallStory.Kind.PAYMENT_STOPPED
                Text("${if (warn) "⚠" else "•"}  ${app.thehro.telephony.CallGuard.storyLine(ctx, e)}", style = MaterialTheme.typography.bodySmall, color = if (warn) Color(0xFF6B4500) else Color(0xFF384660))
            }
            if (onToggleAnswer != null && story.trust == app.thehro.core.CallerTrust.UNKNOWN) {
                Text(s(R.string.story_ask), style = MaterialTheme.typography.labelLarge, color = ink, modifier = Modifier.padding(top = 4.dp))
                listOf("authority" to R.string.story_q_authority, "asks-pay" to R.string.story_q_pay, "stay-on" to R.string.story_q_stay).forEach { (id, label) ->
                    val on = id in answers
                    Row(Modifier.fillMaxWidth().background(if (on) tint.copy(alpha = .12f) else Color.White, RoundedCornerShape(14.dp)).clickable { onToggleAnswer(id) }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = tint))
                        Text(s(label), style = MaterialTheme.typography.bodyMedium, color = ink)
                    }
                }
            }
            if (onCheckCall != null && level != app.thehro.core.CallStory.Level.CALM) {
                val trusted = remember { ctx.getSharedPreferences("trusted_person", Context.MODE_PRIVATE) }
                val phone = trusted.getString("phone", null)?.takeIf { it.isNotBlank() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (phone != null) Button(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:$phone"))) } }, modifier = Modifier.weight(1f)) {
                        Text(s(R.string.upi_pause_call_trusted, trusted.getString("name", null) ?: s(R.string.trusted_person)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = onCheckCall, modifier = Modifier.weight(1f)) { Text(s(R.string.notif_check_call), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            if (onToggleAnswer != null) Text(s(R.string.story_linked_note), style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
        }
    }
}

@Composable
private fun HowItDecidesCard() {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(s(R.string.how_spots), style = MaterialTheme.typography.titleMedium, color = Color(0xFF14213D), fontWeight = FontWeight.SemiBold)
            listOf(
                s(R.string.messages) to s(R.string.decides_msgs),
                s(R.string.calls) to s(R.string.decides_calls),
                s(R.string.payments) to s(R.string.decides_payments),
                s(R.string.decides_together_title) to s(R.string.decides_together)
            ).forEach { (title, body) ->
                Text(title, style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF384660))
            }
        }
    }
}

private fun humanWarning(ctx: Context, payment: Payment, assessment: app.thehro.core.RiskAssessment): String {
    val amount = "₹${"%,.0f".format(Locale("en", "IN"), payment.amount)}"
    val signal = assessment.reasons.firstOrNull { it.id !in setOf("call-context", "call-trusted", "call-saved") }?.local(ctx) ?: ctx.getString(R.string.warn_fallback)
    return ctx.getString(R.string.warn_speech, amount, payment.name.ifBlank { payment.vpa }, signal)
}

@Composable
private fun s(id: Int, vararg args: Any): String = stringResource(id, *args)

@Composable
private fun onOff(on: Boolean) = s(if (on) R.string.on else R.string.off)

// Reasons with fixed wording are shown in the app's language; ones that carry names or numbers keep the engine's English text.
private val reasonStrings = mapOf(
    "invalid" to R.string.r_invalid, "new-payee" to R.string.r_new_payee, "big-amount" to R.string.r_big_amount, "over-10k" to R.string.r_over_10k,
    "impersonation" to R.string.r_impersonation, "vpa-in-message" to R.string.r_vpa_in_message, "receive-trap" to R.string.r_receive_trap,
    "payee-is-caller" to R.string.r_payee_is_caller, "qr-image" to R.string.r_qr_image, "screen" to R.string.r_screen,
    "caller-asks-pay" to R.string.r_caller_asks_pay, "caller-authority" to R.string.r_caller_authority, "caller-stay-on" to R.string.r_caller_stay_on,
    "call-context" to R.string.r_call_context, "call-international" to R.string.r_call_international, "message-during-call" to R.string.r_message_during_call,
    "call-unknown" to R.string.r_call_unknown, "call-very-long" to R.string.r_call_very_long,
    "call-trusted" to R.string.r_call_trusted, "call-saved" to R.string.r_call_saved, "recent-call" to R.string.r_recent_call,
    "recent-call-saved" to R.string.r_recent_call_saved, "message-from-caller" to R.string.r_message_from_caller, "call-long" to R.string.r_call_long,
    "call-reported" to R.string.r_call_reported, "call-reported-few" to R.string.r_call_reported_few, "call-repeat" to R.string.r_call_repeat,
)

// Scam scripts in the app's language; the core keeps English for tests and as a fallback.
private val scriptStrings = mapOf(
    "digital-arrest" to Triple(R.string.script_digital_arrest_name, R.string.script_digital_arrest_ending, R.string.script_digital_arrest_action),
    "courier" to Triple(R.string.script_courier_name, R.string.script_courier_ending, R.string.script_courier_action),
    "kyc" to Triple(R.string.script_kyc_name, R.string.script_kyc_ending, R.string.script_kyc_action),
    "power" to Triple(R.string.script_power_name, R.string.script_power_ending, R.string.script_power_action),
    "buyer" to Triple(R.string.script_buyer_name, R.string.script_buyer_ending, R.string.script_buyer_action),
    "prize" to Triple(R.string.script_prize_name, R.string.script_prize_ending, R.string.script_prize_action),
    "job" to Triple(R.string.script_job_name, R.string.script_job_ending, R.string.script_job_action),
    "sextortion" to Triple(R.string.script_sextortion_name, R.string.script_sextortion_ending, R.string.script_sextortion_action),
)

// English shows the engine's own sentence, which carries exact minutes, names and counts; Hindi and Tamil use the translated line.
private fun RiskReason.local(ctx: Context): String =
    if (ctx.resources.configuration.locales[0].language == "en") text else reasonStrings[id]?.let(ctx::getString) ?: text

@Composable
private fun WelcomeScreen(onDemo: () -> Unit, onReal: () -> Unit) {
    data class Page(val bg: Color, val ink: Color, val art: Int, val title: String, val body: String)
    val pages = listOf(
        Page(Color(0xFFF2A900), Color(0xFF20180A), R.drawable.ic_thehro_mark, s(R.string.w1_title), s(R.string.w1_body)),
        Page(Color(0xFF1B2A4A), Color.White, R.drawable.ic_phone, s(R.string.w2_title), s(R.string.w2_body)),
        Page(Color(0xFFE1F1E8), Color(0xFF12402B), R.drawable.ic_nav_trusted, s(R.string.w3_title), s(R.string.w3_body)),
        Page(Color.White, Color(0xFF1B2A4A), R.drawable.ic_lock, s(R.string.w4_title), s(R.string.w4_body))
    )
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { pages.size + 1 })
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    val current = pages.getOrNull(pager.currentPage)
    SystemBarIcons(onLight = (current?.bg ?: Color.White).luminance() > .5f)
    androidx.activity.compose.BackHandler(enabled = pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
    Surface(color = current?.bg ?: Color(0xFFEEF1F5), modifier = Modifier.fillMaxSize()) {
        // Android 15+ draws edge to edge: keep Skip and Next clear of the status and navigation bars.
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp, vertical = 28.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("THEHRO", style = MaterialTheme.typography.titleMedium, color = current?.ink ?: Color(0xFF1B2A4A), fontWeight = FontWeight.Bold)
                if (pager.currentPage < pages.size) TextButton(onClick = { scope.launch { pager.animateScrollToPage(pages.size) } }) { Text(s(R.string.skip), color = current?.ink ?: Color(0xFF1B2A4A)) }
            }
            androidx.compose.foundation.pager.HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { index ->
                val page = pages.getOrNull(index)
                if (page != null) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                        Box(Modifier.size(132.dp).background(page.ink.copy(alpha = .1f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(painterResource(page.art), contentDescription = null, tint = if (page.art == R.drawable.ic_thehro_mark) Color.Unspecified else page.ink, modifier = Modifier.size(56.dp))
                        }
                        Spacer(Modifier.height(28.dp))
                        Text(page.title, style = MaterialTheme.typography.headlineLarge, color = page.ink)
                        Spacer(Modifier.height(14.dp))
                        Text(page.body, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 24.sp), color = page.ink.copy(alpha = .85f))
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                        Text(s(R.string.setup_title), style = MaterialTheme.typography.headlineLarge, color = Color(0xFF1B2A4A))
                        Text(s(R.string.setup_body), style = MaterialTheme.typography.bodyLarge, color = Color(0xFF536079))
                        if (!AccessHelp.callsOnly) Text(s(R.string.setup_messages_optional), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        OutlinedTextField(value = name, onValueChange = { name = it.take(24) }, label = { Text(s(R.string.name_question)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            if (name.isNotBlank()) ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).edit().putString("user_name", name.trim()).apply()
                            onReal()
                        }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)) { Text(s(R.string.turn_on_protection), style = MaterialTheme.typography.titleMedium) }
                        OutlinedButton(onClick = {
                            if (name.isNotBlank()) ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).edit().putString("user_name", name.trim()).apply()
                            onDemo()
                        }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(18.dp)) { Text(s(R.string.see_demo_first)) }
                        Text(s(R.string.no_account), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(pages.size + 1) { i ->
                        val dot = current?.ink ?: Color(0xFF1B2A4A)
                        Box(Modifier.height(8.dp).width(if (i == pager.currentPage) 22.dp else 8.dp).background(if (i == pager.currentPage) dot else dot.copy(alpha = .3f), CircleShape))
                    }
                }
                if (pager.currentPage < pages.size) Button(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                    colors = ButtonDefaults.buttonColors(containerColor = current?.ink ?: Color(0xFF1B2A4A), contentColor = current?.bg ?: Color.White)) { Text(s(R.string.next)) }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Text(title.uppercase(), style = MaterialTheme.typography.labelLarge, color = Color(0xFF667085), modifier = Modifier.padding(top = 6.dp))
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun SettingsRow(label: String, value: String, onClick: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Color(0xFF1B2A4A), modifier = Modifier.weight(1f))
        Text(if (onClick != null) "$value ›".trim() else value, style = MaterialTheme.typography.labelLarge,
            color = when (value) { s(R.string.on) -> Color(0xFF1E7A4F); s(R.string.off) -> Color(0xFF8A5A00); else -> Color(0xFF536079) })
    }
}

@Composable
private fun MonitorRow(label: String, status: String, on: Boolean, onFix: (() -> Unit)?, action: String = s(R.string.turn_on)) {
    Row(Modifier.fillMaxWidth().then(if (!on && onFix != null) Modifier.clickable(onClick = onFix) else Modifier).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(10.dp).background(if (on) Color(0xFF4CC38A) else Color(0xFFF2A900), CircleShape))
            Text(label, style = MaterialTheme.typography.bodyLarge, color = Color.White)
        }
        Text(if (!on && onFix != null) "$status · $action" else status, style = MaterialTheme.typography.labelLarge, color = if (on) Color(0xFFB8F0D3) else Color(0xFFFFD36B))
    }
}

@Composable
private fun HoldInterventionScreen(
    trustedName: String,
    trustedPhone: String,
    payment: Payment,
    state: HoldState,
    demoMode: Boolean,
    assessment: app.thehro.core.RiskAssessment,
    callActive: Boolean,
    remainingMs: Long,
    trustedCode: String,
    paired: Boolean,
    expectedCode: String,
    enteredCode: String,
    onEnteredCode: (String) -> Unit,
    onAskTrusted: () -> Unit,
    onGenerateCode: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
    onSkipDemoWait: () -> Unit,
    speak: () -> Unit,
    requestId: String = "",
    onScam: () -> Unit = {},
    onOverride: () -> Unit = {},
    onLeave: () -> Unit = {}
) {
    val amber = Color(0xFFF2A900)
    val ink = Color(0xFF20180A)
    val remainingMinutes = (remainingMs.coerceAtLeast(0) / 60_000).toInt()
    val remainingSeconds = ((remainingMs.coerceAtLeast(0) / 1_000) % 60).toInt()
    androidx.activity.compose.BackHandler(enabled = !demoMode, onBack = onLeave)
    Surface(color = amber, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(s(if (demoMode) R.string.demo_hold_label else R.string.on_hold_label), style = MaterialTheme.typography.labelLarge, color = ink)
                Text(s(when { callActive -> R.string.call_still_on; state is HoldState.Releasable -> R.string.ready_decide; else -> R.string.cooling_off }), style = MaterialTheme.typography.labelLarge, color = ink)
            }
            val holdName = LocalContext.current.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).getString("user_name", "").orEmpty()
            Text(when {
                callActive -> if (holdName.isBlank()) s(R.string.put_down) else s(R.string.put_down_named, holdName)
                state is HoldState.Releasable -> s(R.string.wait_over_decide)
                else -> s(R.string.breathe)
            }, style = MaterialTheme.typography.headlineLarge, color = ink)
            Text(s(R.string.paused_line, "%,.0f".format(payment.amount), payment.name.ifBlank { payment.vpa }, s(if (demoMode) R.string.sample_data else R.string.no_money_left)), style = MaterialTheme.typography.titleMedium, color = ink)
            // The theme, where it actually happens: the two weapons every scam needs, each broken by one part of the hold.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(s(R.string.hurry_broken) to s(R.string.hurry_broken_sub), s(R.string.secrecy_broken) to s(R.string.secrecy_broken_sub, trustedName.ifBlank { s(R.string.my_trusted_person) }))
                    .forEach { (title, sub) ->
                        Column(Modifier.weight(1f).background(Color.White.copy(alpha = .7f), RoundedCornerShape(14.dp)).padding(10.dp)) {
                            Text(title, style = MaterialTheme.typography.labelLarge, color = Color(0xFF1E7A4F), fontWeight = FontWeight.Bold)
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = ink)
                        }
                    }
            }

            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(172.dp).border(7.dp, ink.copy(alpha = .75f), CircleShape).background(amber, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (callActive) s(R.string.call_word) else "%02d:%02d".format(remainingMinutes, remainingSeconds), style = MaterialTheme.typography.headlineSmall, color = ink)
                        Text(s(if (callActive) R.string.still_active else R.string.until_release), style = MaterialTheme.typography.bodyMedium, color = ink)
                    }
                }
            }

            val holdContext = LocalContext.current
            // Scammers win by isolating you. The first action is always to reach a real person.
            if (trustedPhone.isNotBlank()) {
                Button(onClick = { holdContext.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$trustedPhone"))) }, modifier = Modifier.fillMaxWidth().height(58.dp),
                    shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) {
                    Text(s(R.string.call_trusted_now, trustedName.ifBlank { s(R.string.my_trusted_person) }), style = MaterialTheme.typography.titleMedium)
                }
            }
            val ids = assessment.reasons.map { it.id }.toSet()
            // Built from what this phone actually saw, so the person reads their own situation, not a leaflet.
            val caller = remember { if (demoMode) null else app.thehro.telephony.CallGuard.recentCaller(holdContext) }
            val message = remember { if (demoMode) null else app.thehro.data.MessageInbox.load(holdContext).firstOrNull {
                System.currentTimeMillis() - it.at < 60 * 60_000 && it.verdict != "safe" &&
                    (it.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD || it.ai == "scam" || it.ai == "suspicious") } }
            val who = caller?.label?.ifBlank { null }
            val payee = payment.name.ifBlank { payment.vpa }
            val notToCaller = who != null && !payee.contains(who.substringBefore(' '), ignoreCase = true)
            val story = buildList {
                if (who != null) add(s(if (callActive) (if (caller!!.saved) R.string.st_on_call_saved else R.string.st_on_call_unsaved)
                    else (if (caller!!.saved) R.string.st_called_saved else R.string.st_called_unsaved), who))
                if (message != null) {
                    val same = caller != null && app.thehro.data.MessageInbox.senderKey(message.sender) in caller.keys
                    val text = app.thehro.data.MessageInbox.maskNumbers(message.text).let { if (it.length > 110) it.take(110) + "…" else it }
                    add(s(R.string.st_sent, if (same) s(R.string.st_then_they) else message.sender.ifBlank { s(R.string.st_someone) }, if (message.source == "whatsapp") "WhatsApp" else "SMS", text))
                }
                add(s(if ("new-payee" in ids) R.string.st_now_new else R.string.st_now, "%,.0f".format(payment.amount), payee, payment.vpa))
                if (notToCaller) add(s(R.string.st_not_to_caller, who!!, payee))
            }
            val advice = buildList {
                if (who != null && caller!!.saved) add(s(R.string.adv_saved, who))
                if (who != null && !caller!!.saved) add(s(R.string.adv_unknown))
                if (notToCaller) add(s(R.string.adv_not_to_caller, who!!))
                if (ids.any { it in setOf("caller-authority", "impersonation") }) add(s(R.string.adv_digital_arrest))
                if ("receive-trap" in ids) add(s(R.string.adv_receive))
                if ("qr-swap" in ids) add(s(R.string.adv_qr_swap))
                if ("vpa-in-message" in ids || "scam-words" in ids) add(s(R.string.adv_vpa_msg))
                if ("caller-stay-on" in ids) add(s(R.string.adv_hang_up))
                if ("remote" in ids) add(s(R.string.adv_remote))
                if (isEmpty()) add(s(if (state is HoldState.Cooling) R.string.adv_wait_30 else R.string.adv_wait))
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s(R.string.what_happening), style = MaterialTheme.typography.titleLarge, color = ink)
                    story.forEach { Text(it, style = MaterialTheme.typography.bodyLarge, color = ink) }
                    Text(s(R.string.what_now), style = MaterialTheme.typography.titleLarge, color = ink, modifier = Modifier.padding(top = 6.dp))
                    advice.take(3).forEach { Text("✓  $it", style = MaterialTheme.typography.bodyLarge, color = ink) }
                    // AI reads the same facts and explains them; it can't release or block anything.
                    if (!demoMode) {
                        val aiPrefs = holdContext.getSharedPreferences("thehro_call_hold", Context.MODE_PRIVATE)
                        var aiRead by remember(requestId) { mutableStateOf(aiPrefs.getString("ai_$requestId", null)) }
                        LaunchedEffect(requestId) {
                            if (aiRead != null || requestId.isBlank()) return@LaunchedEffect
                            val facts = org.json.JSONObject().put("pause_reasons", org.json.JSONArray(ids.toList()))
                                .put("amount_rupees", payment.amount.toLong()).put("first_payment_to_this_upi_id", "new-payee" in ids)
                                .put("call_live_now", callActive).put("waiting_for", if (state is HoldState.Cooling) "the wait after the call" else "the call to end")
                            val r = app.thehro.data.CommunityReports.explain(holdContext, app.thehro.data.MessageInbox.maskNumbers(story.joinToString(" ")), "hold", facts)
                            if (r != null) { aiRead = "${r.optString("reason")} ${r.optString("tip")}".trim(); aiPrefs.edit().putString("ai_$requestId", aiRead).apply() }
                        }
                        aiRead?.takeIf { it.isNotBlank() }?.let {
                            Text(s(R.string.thehro_ai, it), style = MaterialTheme.typography.bodyMedium, color = ink, modifier = Modifier.background(Color(0xFFFFF6D9), RoundedCornerShape(14.dp)).padding(12.dp))
                        }
                        TextButton(onClick = { holdContext.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            Text(s(R.string.report_1930_helpline))
                        }
                    }
                }
            }
            if (!demoMode) {
                var knowThem by remember { mutableStateOf(false) }
                var calledBack by remember { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(s(R.string.is_scam_q), style = MaterialTheme.typography.titleLarge, color = ink)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onScam, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318), contentColor = Color.White)) { Text(s(R.string.its_scam)) }
                            OutlinedButton(onClick = { knowThem = !knowThem }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text(s(R.string.i_know_them)) }
                        }
                        Text(s(R.string.scam_cancels, payee), style = MaterialTheme.typography.bodySmall, color = ink)
                        if (knowThem) {
                            if (callActive) Text(s(R.string.hang_up_first, who ?: s(R.string.them)), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB42318))
                            else {
                                Row(Modifier.fillMaxWidth().toggleable(value = calledBack, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { calledBack = it }), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = calledBack, onCheckedChange = null)
                                    Text(s(R.string.i_called_back, who ?: s(R.string.them)), style = MaterialTheme.typography.bodyMedium, color = ink)
                                }
                                Button(onClick = onOverride, enabled = calledBack, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text(s(R.string.pay_anyway)) }
                                Text(if (paired) s(R.string.told_paid_anyway, trustedName.ifBlank { s(R.string.your_trusted_person_cap) }) else s(R.string.note_paid_anyway), style = MaterialTheme.typography.bodySmall, color = ink)
                            }
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(s(R.string.why_stopped), style = MaterialTheme.typography.titleLarge, color = ink)
                        Text("${assessment.score} / 100", style = MaterialTheme.typography.titleMedium, color = ink)
                    }
                    assessment.reasons.map { if (callActive) it else RiskEngine.afterHangUp(it) }.sortedByDescending { it.points }.forEach { reason ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("+${reason.points}", style = MaterialTheme.typography.labelLarge, color = ink)
                            Text(reason.local(holdContext), style = MaterialTheme.typography.bodyMedium, color = ink)
                        }
                    }
                    OutlinedButton(onClick = speak, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text(s(R.string.hear_why)) }
                    if (demoMode && state !is HoldState.Releasable) {
                        Button(onClick = onSkipDemoWait, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text(s(R.string.skip_demo_wait)) }
                    }
                }
            }

            if (state is HoldState.Releasable) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val who = trustedName.ifBlank { s(R.string.your_trusted_person) }
                        when {
                            demoMode -> {
                                Text(s(R.string.priya_demo_approval), style = MaterialTheme.typography.titleLarge, color = ink)
                                Text(s(R.string.priya_demo_note), color = ink)
                                OutlinedButton(onClick = onGenerateCode, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text(s(R.string.show_priya_code)) }
                                if (trustedCode.isNotBlank()) Text(s(R.string.demo_code, trustedCode), style = MaterialTheme.typography.titleMedium, color = ink)
                            }
                            paired -> {
                                Text(s(R.string.get_ok, who), style = MaterialTheme.typography.titleLarge, color = ink)
                                Text(s(R.string.call_explain, who), color = ink)
                                Button(onClick = onAskTrusted, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text(s(R.string.send_details, who)) }
                            }
                            else -> {
                                Text(s(R.string.wait_over), style = MaterialTheme.typography.titleLarge, color = ink)
                                Text(s(R.string.wait_over_body), color = ink)
                            }
                        }
                        if (demoMode || paired) {
                            OutlinedTextField(value = enteredCode, onValueChange = onEnteredCode, label = { Text(s(R.string.six_digit_code)) }, modifier = Modifier.fillMaxWidth())
                            if (enteredCode.length == 6 && enteredCode != expectedCode) Text(s(R.string.code_mismatch), color = Color(0xFFB42318))
                        }
                        Button(onClick = onRelease, enabled = (!demoMode && !paired) || (enteredCode.length == 6 && enteredCode == expectedCode), modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text(s(if (demoMode) R.string.finish_demo else R.string.continue_upi)) }
                    }
                }
            } else {
                Text(s(if (callActive) R.string.wait_starts_hangup else R.string.wait_started), style = MaterialTheme.typography.titleMedium, color = ink)
                Button(onClick = onCancel, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text(s(R.string.cancel_payment)) }
                OutlinedButton(onClick = onAskTrusted, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text(s(if (demoMode) R.string.show_priya_local else R.string.ask_trusted)) }
                // The trusted person's code releases early once the call is over; never while the caller is still on the line.
                if (paired && state is HoldState.Cooling && !callActive) {
                    OutlinedTextField(value = enteredCode, onValueChange = onEnteredCode, label = { Text(s(R.string.six_digit_code)) }, modifier = Modifier.fillMaxWidth())
                    if (enteredCode.length == 6 && enteredCode != expectedCode) Text(s(R.string.code_mismatch), color = Color(0xFFB42318))
                    Button(onClick = onRelease, enabled = enteredCode.length == 6 && enteredCode == expectedCode, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text(s(R.string.continue_upi)) }
                }
            }
            if (!demoMode) TextButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.use_while_wait), color = ink) }
        }
    }
}

// The trusted person uses the web app: #pair= stores the shared secret on their phone, #help= shows a held payment and makes its code.
private fun pairUrl(kind: String, payload: org.json.JSONObject): String =
    "https://affan-cybersecuritist.github.io/thehro/#$kind=" + android.util.Base64.encodeToString(payload.toString().toByteArray(), android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING)

private fun hasExternalUpiApp(context: Context): Boolean =
    upiIntents(context, Uri.parse("upi://pay?pa=check%40thehro&am=1.00&cu=INR")).isNotEmpty()

// GPay (and others) can switch off their standard upi://pay handler; their own link schemes still open the same payment.
private fun upiIntents(context: Context, link: Uri): List<Intent> =
    (listOf(link) + listOf("tez://upi/pay", "phonepe://pay", "paytmmp://pay").map { Uri.parse("$it?${link.encodedQuery}") })
        .map { Intent(Intent.ACTION_VIEW, it) }
        .filter { intent -> context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.packageName != context.packageName } }

/** "Someone on the phone wants money": the person says who the caller claims to be and what they want, and gets a straight answer. */
/** What Thehro knows about the caller, from this phone and from other Thehro users. */
@Composable
private fun CallerFacts(caller: app.thehro.telephony.CallGuard.RecentCaller) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val number = caller.keys.firstOrNull { it.length == 10 && it.all(Char::isDigit) }
    val since = System.currentTimeMillis() - 60 * 60_000
    val calls = remember { app.thehro.data.CallBook.load(ctx).count { it.key in caller.keys && it.at > since } }
    val scamMessage = remember { app.thehro.data.MessageInbox.load(ctx).any { app.thehro.data.MessageInbox.senderKey(it.sender) in caller.keys && it.at > since && it.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD } }
    var reports by remember { mutableStateOf<Int?>(null) }
    var reported by remember { mutableStateOf(false) }
    LaunchedEffect(number) { if (number != null) reports = app.thehro.data.CommunityReports.count(number, "phone") ?: -1 }
    val bad = Color(0xFFB42318); val good = Color(0xFF1E7A4F); val ink = Color(0xFF14213D)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s(R.string.cc_facts_title), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
            @Composable fun fact(ok: Boolean, text: String) = Text((if (ok) "✓  " else "⚠  ") + text, style = MaterialTheme.typography.bodyMedium, color = if (ok) good else bad)
            fact(caller.saved, s(if (caller.saved) R.string.cc_saved else R.string.cc_unsaved))
            if (calls >= 2) fact(false, s(R.string.cc_called_n, calls))
            if (scamMessage) fact(false, s(R.string.cc_sent_scam))
            if (number != null) when (val n = reports) {
                null -> Text(s(R.string.cc_reports_checking), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
                -1 -> Text(s(R.string.cc_reports_offline), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
                0 -> fact(true, s(R.string.cc_reports_none))
                else -> if (app.thehro.core.Reports.confirmed(n)) fact(false, s(R.string.cc_reports_n, n))
                    else Text("⚠  " + s(R.string.cc_reports_few, n), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF8A5A00))
            }
            if (number != null && !caller.saved && !reported) TextButton(onClick = {
                scope.launch {
                    val ok = app.thehro.data.CommunityReports.report(ctx, number, "phone")
                    reported = ok
                    if (ok) reports = app.thehro.data.CommunityReports.count(number, "phone") ?: reports
                    Toast.makeText(ctx, ctx.getString(if (ok) R.string.cc_reported_ok else R.string.cc_report_failed), Toast.LENGTH_SHORT).show()
                }
            }) { Text(s(R.string.cc_report_btn), color = bad) }
        }
    }
}

/** Instant checks on a typed UPI ID, before the full payment review. */
@Composable
private fun PayeeQuickCheck(vpa: String, demoMode: Boolean) {
    val ctx = LocalContext.current
    val handle = "@" + vpa.substringAfter('@')
    var reports by remember(vpa) { mutableStateOf<Int?>(null) }
    LaunchedEffect(vpa) { if (!demoMode) { kotlinx.coroutines.delay(700); reports = app.thehro.data.CommunityReports.count(vpa) ?: -1 } }
    val inScam = remember(vpa) { !demoMode && app.thehro.data.MessageInbox.load(ctx).any { it.score >= app.thehro.core.AutomaticMessageMonitor.ALERT_THRESHOLD && it.verdict != "safe" && it.text.contains(vpa, ignoreCase = true) } }
    val caller = remember(vpa) { if (demoMode) null else app.thehro.telephony.CallGuard.recentUnknownCaller(ctx) }
    val handleOk = app.thehro.core.UpiHandles.isKnown(handle.drop(1))
    val lookAlike = app.thehro.core.UpiHandles.isLookAlike(handle.drop(1))
    val bad = Color(0xFFB42318); val good = Color(0xFF1E7A4F)
    Column(Modifier.fillMaxWidth().background(Color(0xFFF4F6FA), RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(s(R.string.qc_title), style = MaterialTheme.typography.labelLarge, color = Color(0xFF384660))
        when {
            handleOk -> Text("✓  " + s(R.string.qc_handle_ok, handle), style = MaterialTheme.typography.bodySmall, color = good)
            lookAlike -> Text("⚠  " + s(R.string.qc_handle_bad, handle), style = MaterialTheme.typography.bodySmall, color = bad)
            else -> Text("•  " + s(R.string.qc_handle_unknown, handle), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
        }
        if (inScam) Text("⚠  " + s(R.string.qc_in_scam), style = MaterialTheme.typography.bodySmall, color = bad)
        if (caller != null && vpa.substringBefore('@').filter(Char::isDigit).contains(caller)) Text("⚠  " + s(R.string.qc_caller), style = MaterialTheme.typography.bodySmall, color = bad)
        if (!demoMode) when (val n = reports) {
            null -> Text(s(R.string.qc_checking), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
            -1 -> Text(s(R.string.qc_offline), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
            0 -> Text("✓  " + s(R.string.qc_not_reported), style = MaterialTheme.typography.bodySmall, color = good)
            else -> if (n >= app.thehro.core.Reports.CONFIRMED) Text("⚠  " + s(R.string.qc_reported, n), style = MaterialTheme.typography.bodySmall, color = bad)
                else Text("⚠  " + s(R.string.qc_reported_few, n), style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00))
        }
    }
}

@Composable
private fun CallCheckSection(callActive: Boolean, demoMode: Boolean, answers: Set<String>, hasPayment: Boolean, onUse: (Set<String>) -> Unit) {
    val ink = Color(0xFF14213D)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val caller = remember { if (demoMode) null else app.thehro.telephony.CallGuard.recentCaller(ctx) }
    val name = caller?.label?.ifBlank { null }
    var who by remember { mutableStateOf(if ("authority" in answers) "police" else "") }
    var asks by remember { mutableStateOf(answers.intersect(setOf("asks-pay", "stay-on"))) }
    var said by remember { mutableStateOf("") }
    var ai by remember { mutableStateOf<String?>(null) }
    var aiScript by remember { mutableStateOf<app.thehro.core.ScamScript?>(null) }
    Text(s(R.string.check_call), style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
    Text(when {
        name != null && callActive -> s(if (caller!!.saved) R.string.cc_on_call_saved else R.string.cc_on_call_unsaved, name)
        callActive -> s(R.string.cc_on_call)
        else -> s(R.string.cc_called)
    }, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
    if (caller != null) CallerFacts(caller)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(s(R.string.who_say), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
            listOf("police" to s(R.string.who_police), "bank" to s(R.string.who_bank), "family" to s(R.string.who_family),
                "company" to s(R.string.who_company), "stranger" to s(R.string.who_stranger)).forEach { (id, label) ->
                Row(Modifier.fillMaxWidth().toggleable(value = who == id, role = androidx.compose.ui.semantics.Role.RadioButton, onValueChange = { who = id; ai = null }), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = who == id, onClick = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = ink, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 10.dp))
                }
            }
            Text(s(R.string.what_asking), style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
            listOf("asks-pay" to s(R.string.ask_pay), "safe" to s(R.string.ask_safe), "otp" to s(R.string.ask_otp),
                "app" to s(R.string.ask_app), "stay-on" to s(R.string.ask_stay)).forEach { (id, label) ->
                Row(Modifier.fillMaxWidth().toggleable(value = id in asks, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { asks = if (id in asks) asks - id else asks + id }), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = id in asks, onCheckedChange = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = ink, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 10.dp))
                }
            }
            OutlinedTextField(value = said, onValueChange = { said = it.take(500); ai = null; aiScript = null }, label = { Text(s(R.string.what_said)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2)
        }
    }
    val them = name ?: s(R.string.them)
    val lines = buildList {
        if (who == "police") add(s(R.string.cl_police))
        if (who == "bank") add(s(R.string.cl_bank))
        if ("safe" in asks) add(s(R.string.cl_safe))
        if ("otp" in asks) add(s(R.string.cl_otp))
        if ("app" in asks) add(s(R.string.cl_app))
        if ("stay-on" in asks) add(s(R.string.cl_stay))
        if (who == "family" && ("asks-pay" in asks || "safe" in asks)) add(s(R.string.cl_family, them))
        if (who == "company") add(s(R.string.cl_company))
        if (who == "stranger" && "asks-pay" in asks) add(s(R.string.cl_stranger))
    }
    val keywordScript = app.thehro.core.ScamScripts.match(who, asks, said)
    // Keywords miss a script described in other words or languages: then Thehro AI reads what they said and the same 8 scripts are matched on its reading.
    // AI only names the script; the payment decision stays with the rules engine.
    val askAi: () -> Unit = {
        ai = ctx.getString(R.string.asking_thehro_ai)
        scope.launch {
            // The caller's words go as text; who they claim to be and what they ask go as facts, so the AI reads the whole call.
            val facts = org.json.JSONObject().put("caller_claims_to_be", who.ifBlank { "not said" })
                .put("caller_asks", org.json.JSONArray(asks.toList())).put("call_live_now", callActive)
            val r = app.thehro.data.CommunityReports.explain(ctx, app.thehro.data.MessageInbox.maskNumbers(said), "call", facts)
            ai = if (r == null) ctx.getString(R.string.ai_no_answer_short) else "${r.optString("reason")} ${r.optString("tip")}".trim()
            // The AI names the script directly; older servers don't, and then its wording is matched as before.
            aiScript = r?.let { reply -> app.thehro.core.ScamScripts.all.firstOrNull { it.id == reply.optString("script") }
                ?: app.thehro.core.ScamScripts.fromAiReading(reply.optString("reason") + " " + reply.optString("tip")) }
        }
    }
    LaunchedEffect(said, keywordScript) {
        if (!demoMode && keywordScript == null && said.trim().length >= 15 && ai == null) { kotlinx.coroutines.delay(1500); askAi() }
    }
    val script = keywordScript ?: aiScript
    val hurry = app.thehro.core.ScamScripts.hurrySigns(asks, said)
    val secrecy = app.thehro.core.ScamScripts.secrecySigns(asks, said)
    val danger = script != null || who == "police" || who == "bank" || asks.any { it in setOf("safe", "otp", "app", "stay-on") }
    if (who.isNotBlank() || asks.isNotEmpty() || said.isNotBlank()) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (danger) Color(0xFFFFEAE6) else Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s(if (danger) R.string.scam_hang_up else if (lines.isEmpty()) R.string.nothing_wrong_yet else R.string.check_before_pay),
                    style = MaterialTheme.typography.titleLarge, color = if (danger) Color(0xFFB42318) else Color(0xFF8A5A00), fontWeight = FontWeight.Bold)
                // The named script: how this exact scam usually ends, so the user sees where the call is heading.
                val scriptText = script?.let { sc -> scriptStrings[sc.id]?.let { (n, e, a) -> Triple(s(n), s(e), s(a)) } ?: Triple(sc.name, sc.ending, sc.action) }
                if (scriptText != null) Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s(R.string.cc_script, scriptText.first), style = MaterialTheme.typography.titleMedium, color = Color(0xFFB42318), fontWeight = FontWeight.Bold)
                    if (keywordScript == null) Text(s(R.string.cc_named_by_ai), style = MaterialTheme.typography.labelMedium, color = Color(0xFF536079))
                    Text(s(R.string.cc_how_ends) + " " + scriptText.second, style = MaterialTheme.typography.bodyMedium, color = ink)
                    Text("→ " + scriptText.third, style = MaterialTheme.typography.bodyMedium, color = ink, fontWeight = FontWeight.SemiBold)
                }
                lines.forEach { Text("•  $it", style = MaterialTheme.typography.bodyLarge, color = ink) }
                if (lines.isEmpty() && script == null) Text(s(R.string.still_never_pay), style = MaterialTheme.typography.bodyMedium, color = ink)
                // Hurry and secrecy are the scammer's two weapons; the way to break secrecy is to tell someone now.
                Text(s(R.string.cc_weapons), style = MaterialTheme.typography.labelLarge, color = Color(0xFF536079), modifier = Modifier.padding(top = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(s(R.string.cc_hurry) to hurry, s(R.string.cc_secrecy) to secrecy).forEach { (label, seen) ->
                        Text("$label: ${s(if (seen) R.string.cc_seen else R.string.cc_not_seen)}", style = MaterialTheme.typography.labelLarge,
                            color = if (seen) Color(0xFFB42318) else Color(0xFF1E7A4F), modifier = Modifier.background(if (seen) Color(0xFFFFD9D2) else Color(0xFFDDF3E6), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
                val trusted = ctx.getSharedPreferences("trusted_person", Context.MODE_PRIVATE)
                val trustedName = trusted.getString("name", "").orEmpty(); val trustedPhone = trusted.getString("phone", "").orEmpty()
                if (!demoMode && (hurry || secrecy || danger) && trustedPhone.isNotBlank()) Button(onClick = {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + trustedPhone.filter { it.isDigit() || it == '+' }))) }
                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E7A4F))) { Text(s(R.string.cc_break_secrecy, trustedName.ifBlank { trustedPhone })) }
                if (!demoMode && said.isNotBlank()) {
                    if (ai == null) TextButton(onClick = askAi) { Text(s(R.string.ask_ai_said)) }
                    else Text(s(R.string.thehro_ai, ai!!), style = MaterialTheme.typography.bodyMedium, color = ink, modifier = Modifier.background(Color.White, RoundedCornerShape(14.dp)).padding(12.dp))
                }
                if (callActive) Button(onClick = {
                    onUse(buildSet { if ("asks-pay" in asks || "safe" in asks) add("asks-pay"); if (who == "police" || who == "bank") add("authority"); if ("stay-on" in asks) add("stay-on") })
                }, modifier = Modifier.fillMaxWidth()) { Text(s(if (hasPayment) R.string.add_to_payment else R.string.remember_when_pay)) }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) } }, modifier = Modifier.fillMaxWidth()) { Text(s(R.string.report_fraud_1930)) }
            }
        }
    }
}

private fun Modifier.tourTarget(id: String, targets: MutableMap<String, androidx.compose.ui.geometry.Rect>) =
    this.then(Modifier.onGloballyPositioned { targets[id] = it.boundsInRoot() })

private data class TourStep(val target: String, val title: Int, val body: Int)

private val HOME_TOUR = listOf(
    TourStep("shield", R.string.tour_shield_t, R.string.tour_shield_b),
    TourStep("trusted", R.string.tour_trusted_t, R.string.tour_trusted_b),
    TourStep("scan", R.string.tour_scan_t, R.string.tour_scan_b),
    TourStep("calls", R.string.tour_calls_t, R.string.tour_calls_b),
    TourStep("messages", R.string.tour_messages_t, R.string.tour_messages_b),
    TourStep("nav-scan", R.string.tour_pay_t, R.string.tour_pay_b),
    TourStep("nav-activity", R.string.tour_activity_t, R.string.tour_activity_b),
    TourStep("nav-settings", R.string.tour_settings_t, R.string.tour_settings_b),
)

/** Dims the screen, cuts a hole around one real control, and explains it, one step at a time. */
@Composable
private fun SpotlightTour(steps: List<TourStep>, targets: Map<String, androidx.compose.ui.geometry.Rect>, scroll: androidx.compose.foundation.ScrollState, onFinish: () -> Unit) {
    var i by rememberSaveable { mutableStateOf(0) }
    val step = steps[i]
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var height by remember { mutableStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // The home screen scrolls: bring the highlighted control into the upper part of the screen first.
    LaunchedEffect(i, height) {
        val r = targets[step.target] ?: return@LaunchedEffect
        if (step.target.startsWith("nav-") || height == 0) return@LaunchedEffect
        val top = r.top - origin.y; val margin = with(density) { 96.dp.toPx() }
        if (top < margin || r.bottom - origin.y > height * .55f) scroll.animateScrollTo((scroll.value + top - margin).toInt().coerceAtLeast(0))
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.boundsInRoot().topLeft; height = it.size.height }
        .pointerInput(Unit) { detectTapGestures { } }) {
        val r = targets[step.target]?.translate(-origin.x, -origin.y)
        val pad = with(density) { 6.dp.toPx() }
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
            drawRect(Color(0xD90B1426))
            if (r != null) {
                val tl = androidx.compose.ui.geometry.Offset(r.left - pad, r.top - pad)
                val sz = androidx.compose.ui.geometry.Size(r.width + 2 * pad, r.height + 2 * pad)
                val cr = androidx.compose.ui.geometry.CornerRadius(22.dp.toPx())
                drawRoundRect(Color.Black, tl, sz, cr, blendMode = androidx.compose.ui.graphics.BlendMode.Clear)
                drawRoundRect(Color(0xFFF2A900), tl, sz, cr, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
            }
        }
        val below = r == null || r.center.y < height / 2f
        val gap = with(density) { if (r == null) 0.dp else if (below) (r.bottom + pad).toDp() + 14.dp else (height - r.top + pad).toDp() + 14.dp }
        Card(Modifier.align(if (below) Alignment.TopCenter else Alignment.BottomCenter).padding(horizontal = 20.dp)
            .padding(top = if (below) gap else 0.dp, bottom = if (below) 0.dp else gap).widthIn(max = 520.dp).fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s(R.string.tour_step, i + 1, steps.size), style = MaterialTheme.typography.labelMedium, color = Color(0xFF8A5A00))
                Text(s(step.title), style = MaterialTheme.typography.titleLarge, color = Color(0xFF14213D), fontWeight = FontWeight.Bold)
                Text(s(step.body), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF384660))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (i < steps.lastIndex) TextButton(onClick = onFinish) { Text(s(R.string.skip)) }
                    Spacer(Modifier.weight(1f))
                    if (i > 0) TextButton(onClick = { i-- }) { Text(s(R.string.tour_back)) }
                    Button(onClick = { if (i < steps.lastIndex) i++ else onFinish() }) { Text(s(if (i < steps.lastIndex) R.string.next else R.string.tour_done)) }
                }
            }
        }
    }
}

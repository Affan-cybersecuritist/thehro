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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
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
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_REVIEW_SHARED_MESSAGE = "app.thehro.action.REVIEW_SHARED_MESSAGE"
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
    private var activeCallStartedAt: Long? = null
    private lateinit var store: LocalStore
    private var telephony: TelephonyManager? = null
    private var callback: TelephonyCallback? = null
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val callRoleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshCallAndMessageAccess()
    }
    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, "Message checks can still run locally, but Android will not show Thehro warning notifications. You can enable them in Settings.", Toast.LENGTH_LONG).show()
        refreshCallAndMessageAccess()
    }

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
            val preferred = engine.setLanguage(Locale("en", "IN"))
            val selected = if (preferred == TextToSpeech.LANG_MISSING_DATA || preferred == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            } else preferred
            ttsReady = selected != TextToSpeech.LANG_MISSING_DATA && selected != TextToSpeech.LANG_NOT_SUPPORTED
        }
        incomingPayment.value = intent?.data?.let(Upi::parse)
        sharedMessage.value = intent?.getStringExtra(EXTRA_SHARED_MESSAGE)
            ?: if (intent?.action == Intent.ACTION_SEND) intent?.getStringExtra(Intent.EXTRA_TEXT) else null
        reviewRecentMessage.value = if (intent?.action == ACTION_REVIEW_SHARED_MESSAGE) System.currentTimeMillis() else 0L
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
                    messageMonitoringEnabled.value, messageAlertsEnabled.value, reviewRecentMessage.value,
                    ::requestPermissionsAndRole, ::requestMessageMonitoring, ::requestMessageAlerts, store, speak = { text ->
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

    override fun onStart() {
        super.onStart()
        registerCallObserver()
        if (Build.VERSION.SDK_INT >= 31) {
            val audio = getSystemService(AudioManager::class.java)
            audioModeListener = AudioManager.OnModeChangedListener { checkInternetCall() }.also { audio.addOnModeChangedListener(mainExecutor, it) }
        }
    }

    // MODE_IN_COMMUNICATION is how Android reports a VoIP call (WhatsApp, Meet) to any app, no permission needed.
    private fun checkInternetCall() {
        val voip = getSystemService(AudioManager::class.java).mode == AudioManager.MODE_IN_COMMUNICATION
        val kind = observedCall.value.kind
        if (voip && kind == CallSignal.Kind.NONE) observedCall.value = CallSignal(CallSignal.Kind.INTERNET, System.currentTimeMillis())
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
        Thread { app.thehro.data.WebLink.sendHistoryOnce(applicationContext) }.start()
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            callStateKnown.value = false
            observedCall.value = CallSignal(CallSignal.Kind.NONE)
        }
        checkInternetCall()
    }

    override fun onStop() {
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
        val needed = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS, Manifest.permission.RECEIVE_SMS)
            .filter { ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (Manifest.permission.READ_PHONE_STATE in needed || (needed.isNotEmpty() && !getSharedPreferences("thehro_permissions", MODE_PRIVATE).getBoolean("asked_v2", false))) {
            getSharedPreferences("thehro_permissions", MODE_PRIVATE).edit().putBoolean("asked_v2", true).apply()
            requestPermissions(needed.toTypedArray(), 42)
            return
        }
        val roles = getSystemService(Context.ROLE_SERVICE) as RoleManager
        if (roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
            callRoleLauncher.launch(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
        } else if (!roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            Toast.makeText(this, "This Android build does not offer the call-screening role. Use the manual call signal; cellular call status may still be available while Thehro is open.", Toast.LENGTH_LONG).show()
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
            .onFailure { Toast.makeText(this, "Open Android Settings → Apps → Thehro → Notifications.", Toast.LENGTH_LONG).show() }
    }

    private fun openNotificationListenerSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { Toast.makeText(this, "Open Settings → Notification access and enable Thehro message safety.", Toast.LENGTH_LONG).show() }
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
                observedCall.value = CallSignal(CallSignal.Kind.NONE)
                checkInternetCall()
            }
            TelephonyManager.CALL_STATE_RINGING -> {
                activeCallStartedAt = null
                observedCall.value = CallSignal(CallSignal.Kind.RINGING)
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (activeCallStartedAt == null) activeCallStartedAt = System.currentTimeMillis()
                val callPrefs = getSharedPreferences("call_context", MODE_PRIVATE)
                val fresh = System.currentTimeMillis() - callPrefs.getLong("observed_at", 0L) < 120_000
                val saved = if (fresh && callPrefs.contains("saved_contact")) callPrefs.getBoolean("saved_contact", false) else null
                observedCall.value = CallSignal(CallSignal.Kind.UNKNOWN, activeCallStartedAt, saved, fresh && callPrefs.getBoolean("international", false))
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
                          messageMonitoringEnabled: Boolean, messageAlertsEnabled: Boolean, reviewRecentMessage: Long,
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
    var productScreen by remember { mutableStateOf(when { initial != null -> "review"; sharedText != null -> "message"; else -> "home" }) }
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
            amountInput = it.amount.takeIf { amount -> amount > 0 }?.let { amount -> "%.2f".format(Locale.US, amount) } ?: ""
            productScreen = "review"
        }
    }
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
            title = { Text("Sign in on this computer?") },
            text = { Text("The computer will see your calls, held payments and scam warnings from Thehro. Only do this with your own computer in front of you.\n\nIf anyone asked you to scan this code, stop: that is a scam.") },
            confirmButton = { Button(onClick = {
                pendingLink = null
                val trusted = trustedPrefs.getString("name", null)
                linkScope.launch {
                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        app.thehro.data.WebLink.link(context, raw, trusted, callScreeningEnabled, messageMonitoringEnabled)
                    }
                    Toast.makeText(context, if (ok) "Signed in. The computer now shows this phone's activity." else "Couldn't reach the computer. Check your internet and scan again.", Toast.LENGTH_LONG).show()
                }
            }) { Text("Sign in") } },
            dismissButton = { TextButton(onClick = { pendingLink = null }) { Text("Cancel") } },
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
            pairingSecret = null // a new person needs a new pairing link
            trustedPrefs.edit().putString("name", displayName).putString("phone", phone).remove("pair_secret").apply()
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
    // Block screenshots and screen sharing (AnyDesk, Meet) of real payment screens; demo stays recordable.
    val secureNeeded = !demoMode && (productScreen == "review" || hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable)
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
    val callActive = call.kind == CallSignal.Kind.UNKNOWN || call.kind == CallSignal.Kind.MANUAL || call.kind == CallSignal.Kind.INTERNET
    val paymentHistory = if (demoMode) emptyList() else store.history()
    val messageCheck = remember(message) { MessageHeuristics.analyze(message, context.scamTextModel()) }
    val gemmaResultForCurrentMessage = gemmaAnalyzedMessage == message && gemmaState.latencyMs != null
    val sharedMessageLinkedToPayment = messageChecked && (demoMode ||
        app.thehro.core.AutomaticMessageMonitor.appliesToPayment(sharedMessageLinkedVpa, payment.vpa))
    // Any warning message seen in the last 30 minutes applies automatically; no manual linking step.
    val riskMessageSignal = automaticMessageSignal?.takeIf { !demoMode }
    LaunchedEffect(callActive) { if (!callActive) callAnswers = emptySet() }
    val messageScore = maxOf(if (sharedMessageLinkedToPayment) messageCheck.score else 0.0, riskMessageSignal?.score ?: 0.0)
    val paymentMessageFindings = (if (sharedMessageLinkedToPayment) messageCheck.findings else emptyList())
        .plus(riskMessageSignal?.findings.orEmpty()).distinct().take(4)
    val messageFindings = if (messageChecked) messageCheck.findings else emptyList()
    var communityReports by remember { mutableStateOf(0) }
    var reportedVpa by remember { mutableStateOf<String?>(null) }
    var communityChecked by remember { mutableStateOf(false) }
    LaunchedEffect(payment.vpa, demoMode) {
        communityReports = 0
        communityChecked = false
        if (!demoMode && RiskEngine.isVpa(payment.vpa)) app.thehro.data.CommunityReports.count(payment.vpa).let { communityReports = it ?: 0; communityChecked = it != null }
    }
    val payeeIsCaller = !demoMode && app.thehro.telephony.CallGuard.recentUnknownCaller(context)?.let { payment.vpa.substringBefore('@').filter(Char::isDigit).contains(it) } == true
    val assessment = RiskEngine.assess(payment, PhoneSignals(payeeIsCaller = payeeIsCaller, communityReports = communityReports, call = call, remoteApp = if (demoMode) null else remoteApp, messageScore = messageScore, messageFindings = paymentMessageFindings,
        callAnswers = callAnswers, messageAt = riskMessageSignal?.observedAt ?: (if (sharedMessageLinkedToPayment) System.currentTimeMillis() else null),
        messageVpas = (riskMessageSignal?.vpas.orEmpty() + (if (messageChecked) messageCheck.vpas else emptyList())).toSet(), qrFromImage = qrFromImage), paymentHistory)

    fun startDemo() {
        // The demo replaces the on-screen payment and pauses message checks: never while a real payment is held.
        if (!demoMode && (hold is HoldState.OnCall || hold is HoldState.Cooling || hold is HoldState.Releasable)) {
            Toast.makeText(context, "Finish or cancel the payment on hold first, then try the demo.", Toast.LENGTH_LONG).show()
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
            onReal = { finishIntro(false); requestRole() }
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
            Toast.makeText(context, "A payment is already on hold. Cancel or finish it before starting another.", Toast.LENGTH_LONG).show()
        } else if (initial != null) {
            payment = initial
            amountInput = initial.amount.takeIf { it > 0 }?.let { "%.2f".format(Locale.US, it) } ?: ""
            message = ""
            messageChecked = false
            sharedMessageLinkedVpa = null
            sharedMessageArmed = false
            productScreen = "review"
            messageReturnScreen = "review"
        }
    }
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
            callStateKnown && (hold is HoldState.Cooling || hold is HoldState.Releasable) && callActive ->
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

    fun beginHold() {
        holdHidden = false
        val newSecret = secret ?: pairingSecret ?: ReleaseCode.randomSecret()
        val newRequest = requestId.ifBlank { java.util.UUID.randomUUID().toString().take(12) }
        holdCoolingMinutes = assessment.holdMinutes.coerceIn(1, 60)
        val initialHold = if (callActive) HoldState.OnCall else HoldMachine.onCallEnded(HoldState.OnCall, System.currentTimeMillis(), holdCoolingMinutes)
        holdTimingPrefs.edit().putLong("started_at", System.currentTimeMillis()).apply()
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

    fun openUpiApp(how: String = "Checked by Thehro, then opened in your UPI app · ${payment.vpa}"): Boolean {
        if (demoMode) {
            Toast.makeText(context, "This is a simulated demo. No UPI app will open.", Toast.LENGTH_LONG).show()
            return false
        }
        val upiIntent = upiIntents(context, Upi.build(payment)).firstOrNull() ?: Intent(Intent.ACTION_VIEW, Upi.build(payment))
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
            Toast.makeText(context, "Could not open a UPI app. Check that one is installed.", Toast.LENGTH_LONG).show()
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
        if (!openUpiApp()) return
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
        if (!openUpiApp("You paid anyway after Thehro held it: you said you called them back · ${payment.vpa}")) return
        if (pairedHold) scope.launch { app.thehro.data.CommunityReports.alertTrusted(context, "override", "Paid anyway: Rs $amount to ${payment.name.ifBlank { payment.vpa }}",
            "${payment.vpa}\nThehro held this payment. They said they called the person back and paid anyway. Please check on them.") }
        hold = HoldState.Released
        holdTimingPrefs.edit().remove("started_at").apply()
        store.clearHold()
        heldAssessment = null
    }

    fun cancelHold() {
        hold = HoldState.Cancelled
        holdTimingPrefs.edit().remove("started_at").apply()
        if (!demoMode) {
            store.clearHold()
            app.thehro.data.ActivityLog.add(context, "payment", false, "Cancelled the payment to ${payment.name.ifBlank { payment.vpa }}", "Good call. Nothing was paid.")
        }
        heldAssessment = null
    }

    fun pairTrusted() {
        if (hold != null && hold !is HoldState.Released && hold !is HoldState.Cancelled) {
            Toast.makeText(context, "You can pair again after this held payment is finished.", Toast.LENGTH_LONG).show(); return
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
                "${payment.vpa}\nCall them first. Only give the code if they really want this.", org.json.JSONObject().put("req", holdRequest()))
            val details = when {
                sent -> "$ask If you agree, your code is on your Thehro page: https://affan-cybersecuritist.github.io/thehro/"
                pairedHold -> "$ask If you agree it's safe, get the code here: ${pairUrl("help", holdRequest())}"
                else -> ask
            }
            if (trustedPhone.isNotBlank()) context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(trustedPhone)}")).putExtra("sms_body", details))
            else context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, details) }, "Ask someone I trust"))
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
            speak = { speak(humanWarning(payment, heldAssessment ?: assessment)) },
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

    androidx.activity.compose.BackHandler(enabled = productScreen != "home") {
        productScreen = if (productScreen == "message" && messageReturnScreen == "review") "review" else "home"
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
                Toast.makeText(context, if (ok) "Reported. Other Thehro users will be warned about $vpa." else "Couldn't report right now. Check your internet and try again.", Toast.LENGTH_LONG).show()
            }
        },
        onForgetPayees = { store.clearHistory(); Toast.makeText(context, "Thehro forgot every payee. Each one counts as new again.", Toast.LENGTH_LONG).show() },
        screen = productScreen,
        demoMode = demoMode,
        hold = hold,
        onStartDemo = ::startDemo,
        onExitDemo = ::exitDemo,
        heldNote = if (holdActive && !demoMode) "Rs ${"%.2f".format(Locale.US, payment.amount)} to ${payment.name} is on hold" else null,
        onOpenHold = { holdHidden = false },
        onScreenChange = { destination ->
            // Starting another payment while one is held would replace it: show the held one instead.
            if (holdActive && destination in setOf("scan", "upi", "review")) { holdHidden = false; return@FinalistHomeScreen }
            if (destination == "message") messageReturnScreen = if (productScreen == "review") "review" else "scan"
            productScreen = destination
        },
        onOpenGuide = { productScreen = "guide" },
        messageMonitoringEnabled = messageMonitoringEnabled && !demoMode,
        messageAlertsEnabled = messageAlertsEnabled && !demoMode,
        automaticMessageSignal = automaticMessageSignal.takeIf { !demoMode && messageMonitoringEnabled },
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
        trustedName = trustedName,
        trustedPhone = trustedPhone,
        onSelectTrusted = {
            if (hold != null && hold !is HoldState.Released && hold !is HoldState.Cancelled)
                Toast.makeText(context, "You can change your trusted person after this held payment is finished.", Toast.LENGTH_LONG).show()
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
        onContinue = { openUpiApp() },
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
        onSpeak = { speak(humanWarning(payment, assessment)) }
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
    Surface(color = Color(0xFFF4F6FA), modifier = Modifier.fillMaxSize().imePadding()) {
      Column(Modifier.fillMaxSize()) {
       Column(
        Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).align(Alignment.CenterHorizontally)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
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
            Surface(color = if (callActive || callRinging) Color(0xFFFFF3D4) else Color(0xFFE1F1E8), shape = RoundedCornerShape(50.dp)) {
        Text(when { manualCallActive -> "● MANUAL CALL"; callRinging -> "● RINGING"; callActive -> "● ON A CALL"; demoMode || callScreeningEnabled -> "● PROTECTED"; else -> "● PARTLY OFF" }, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium, color = if (callActive || callRinging) Color(0xFF8A5A00) else Color(0xFF1E7A4F), maxLines = 1)
            }
            }
        }
        if (demoMode) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D4)), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("DEMO · SIMULATED · NO REAL PAYMENT", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00))
                    TextButton(onClick = onExitDemo) { Text("Exit") }
                }
            }
        }
        when (screen) {
            "guide" -> {
                Text("How Thehro decides", style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                HowItDecidesCard()
                Button(onClick = { onScreenChange("home") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Back to Home") }
            }
            "home" -> {
                if (heldNote != null) Card(onClick = onOpenHold, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE8A3))) {
                    Column(Modifier.padding(16.dp)) { Text(heldNote, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("Tap to see the wait and ask your trusted person.") }
                }
                val ctx = LocalContext.current
                val namePrefs = remember { ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE) }
                var userName by remember { mutableStateOf(namePrefs.getString("user_name", "").orEmpty()) }
                var nameDraft by remember { mutableStateOf("") }
                val hour = remember { java.time.LocalTime.now().hour }
                val today = activity.filter { java.time.Instant.ofEpochMilli(it.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now() }
                Text("${when { hour < 12 -> "Good morning"; hour < 17 -> "Good afternoon"; else -> "Good evening" }}${if (userName.isBlank()) "" else ", $userName"}",
                    style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                if (demoMode && assessment.level == app.thehro.core.Level.HOLD) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("The demo is ready", style = MaterialTheme.typography.titleMedium, color = ink)
                            Text("A sample scam message, a new payee and a simulated call go through the same risk rules as a real payment.", color = Color(0xFF536079), style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { onScreenChange("review") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Open the sample payment") }
                        }
                    }
                }
                if (demoMode && hold == HoldState.Released) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE1F1E8)), shape = RoundedCornerShape(18.dp)) {
                        Text("Demo complete. No UPI app was opened and no payment was made.", Modifier.padding(14.dp), color = ink)
                    }
                }
                val batteryFree = ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
                val allOn = demoMode || (callScreeningEnabled && messageMonitoringEnabled && batteryFree)
                ShieldCard(
                    onCall = callActive || callRinging,
                    allOn = allOn,
                    title = when { callActive || callRinging -> "You're on a call"; allOn -> "Shield is on"; else -> "Shield is partly off" },
                    subtitle = when {
                        callActive || callRinging -> "Don't pay anyone or share an OTP until the call ends. Thehro is holding risky payments."
                        allOn -> "Every SMS, WhatsApp message and call on this phone is being checked."
                        else -> "Turn on the missing checks below so Thehro can see scams coming."
                    },
                    stats = listOf("${today.count { it.kind == "sms" || it.kind == "whatsapp" }}" to "messages", "${today.count { it.kind == "call" }}" to "calls", "${today.count { it.warning }}" to "warnings")
                ) {
                    MonitorRow("Calls", when { callActive -> "Live now"; callRinging -> "Ringing"; callScreeningEnabled -> "Watching"; else -> "Off" }, callScreeningEnabled || demoMode, if (demoMode) null else onRequestRole)
                    var listenerLive by remember { mutableStateOf(app.thehro.messages.ThehroMessageListenerService.connected) }
                    LaunchedEffect(Unit) { while (true) { listenerLive = app.thehro.messages.ThehroMessageListenerService.connected; kotlinx.coroutines.delay(3000) } }
                    MonitorRow("SMS & WhatsApp", when { demoMode -> "Simulated"; !messageMonitoringEnabled -> "Off"; !listenerLive -> "Paused by phone"; !batteryFree -> "Battery saver may stop it"; else -> "Watching" },
                        (messageMonitoringEnabled && listenerLive && batteryFree) || demoMode,
                        if (demoMode) null else if (!messageMonitoringEnabled) onSetupMessageMonitoring else { { openBackgroundSettings(ctx) } },
                        if (!messageMonitoringEnabled) "Turn on" else "Fix")
                    MonitorRow("Trusted person", if (demoMode) "Priya (demo)" else trustedName.ifBlank { "Not chosen" }, trustedName.isNotBlank() || demoMode, if (demoMode) null else { { onScreenChange("guardian") } }, "Choose")
                }
                if (!demoMode && automaticMessageSignal != null) {
                    val mins = ((System.currentTimeMillis() - automaticMessageSignal.observedAt) / 60_000).coerceAtLeast(0)
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF0C7)), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("⚠  Scam-style ${automaticMessageSignal.source} · ${if (mins == 0L) "just now" else "$mins min ago"}", style = MaterialTheme.typography.titleMedium, color = Color(0xFF6B4500), fontWeight = FontWeight.SemiBold)
                            automaticMessageSignal.findings.take(3).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF6B4500)) }
                            Text("Don't pay anyone because of this message. Any payment in the next 30 minutes gets an extra check.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00))
                            TextButton(onClick = onForgetMessageSignal, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("I know this sender, ignore it") }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickAction("Scan & pay", "Camera or photo", R.drawable.ic_nav_scan, Color(0xFFF2A900), Color(0xFF20180A), Modifier.weight(1f), onScan)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SmallAction("Calls", "☎") { onScreenChange("calls") }
                        SmallAction("Messages", "✉") { onScreenChange("message") }
                    }
                }
                // Home shows what needed you; the many clean messages become one line instead of filling the card.
                val clean = activity.count { !app.thehro.data.WebLink.worthSending(it) && System.currentTimeMillis() - it.at < 24 * 3_600_000 }
                ActivityCard(activity.filter(app.thehro.data.WebLink::worthSending).take(4), demoMode, onSeeAll = { onScreenChange("activity") },
                    footnote = if (clean > 0) "+ $clean more message${if (clean == 1) "" else "s"} checked today, nothing wrong" else null)
                if (!demoMode && userName.isBlank()) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("What should Thehro call you?", style = MaterialTheme.typography.titleMedium, color = ink)
                            Text("Warnings that use your name are harder to ignore under pressure.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = nameDraft, onValueChange = { nameDraft = it.take(24) }, label = { Text("Your first name") }, singleLine = true, modifier = Modifier.weight(1f))
                                Button(onClick = { userName = nameDraft.trim(); namePrefs.edit().putString("user_name", userName).apply() }, enabled = nameDraft.isNotBlank()) { Text("Save") }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    if (!demoMode) TextButton(onClick = onStartDemo) { Text("Try the demo") }
                    TextButton(onClick = onOpenGuide) { Text("How Thehro decides") }
                }
            }
            "activity" -> {
                val ctx = LocalContext.current
                Text("Activity", style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text("Everything Thehro checked on this phone.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                if (!demoMode) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onScreenChange("message") }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Messages") }
                    Button(onClick = { onScreenChange("calls") }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Calls") }
                    Button(onClick = { onScreenChange("payments") }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Payments") }
                }
                ActivityCard(activity, demoMode, onSeeAll = null)
                HowItDecidesCard()
            }
            "settings" -> {
                val ctx = LocalContext.current
                val prefs = remember { ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE) }
                var name by remember { mutableStateOf(prefs.getString("user_name", "").orEmpty()) }
                val batteryFree = ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
                Text("Settings", style = MaterialTheme.typography.headlineSmall, color = ink)
                SettingsSection("You") {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(24); prefs.edit().putString("user_name", name.trim()).apply() },
                        label = { Text("Your first name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Warnings and the hold screen speak to you by name.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                }
                SettingsSection("Protection") {
                    SettingsRow("Call protection", if (callScreeningEnabled) "On" else "Off", if (callScreeningEnabled) null else onRequestRole)
                    SettingsRow("SMS & WhatsApp checks", if (messageMonitoringEnabled) "On" else "Off", onSetupMessageMonitoring)
                    SettingsRow("Allow running in background", "Open") { openBackgroundSettings(ctx) }
                    SettingsRow("Warning notifications", if (messageAlertsEnabled) "On" else "Off", if (messageAlertsEnabled) null else onSetupMessageAlerts)
                }
                SettingsSection("Trusted person") {
                    SettingsRow(trustedName.ifBlank { "Not chosen yet" }, trustedPhone.ifBlank { "Choose" }) { onScreenChange("guardian") }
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
                SettingsSection("Computer") {
                    if (linkedAt == null) {
                        Text("See this phone's calls, held payments and scam warnings on a computer. Open affan-cybersecuritist.github.io/thehro on it, choose Sign in with your phone, and scan the code it shows.",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                        SettingsRow("Sign in on a computer", "Scan code", onScan)
                    } else {
                        Text("A computer is signed in since ${relativeTime(linkedAt!!)}. It gets calls, held payments and warnings, locked so only that browser can read them. Ordinary messages stay on this phone.",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                        SettingsRow("Sign the computer out", "Sign out") { app.thehro.data.WebLink.unlink(ctx) }
                    }
                }
                var aiOn by remember { mutableStateOf(app.thehro.data.MessageInbox.aiEnabled(ctx)) }
                SettingsSection("AI check") {
                    SettingsRow("AI checks messages that need it", if (aiOn) "On" else "Off") { aiOn = !aiOn; app.thehro.data.MessageInbox.setAiEnabled(ctx, aiOn) }
                    app.thehro.data.CommunityReports.aiStatus(ctx)?.takeIf { aiOn }?.let { status ->
                        Text("Status: $status", style = MaterialTheme.typography.bodySmall, color = Color(0xFF384660), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    Text("Thehro's own checks run on every message. Gemini (Groq as backup) is asked only about messages the checks aren't sure of: money, links, payment or OTP talk that isn't already flagged. Bank and operator texts from registered senders, ordinary chats and clear scams skip it. Numbers like OTPs and account numbers are masked first. It can only add a warning, never remove one. Each phone gets up to 100 AI checks a day.",
                        style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                val trustedSenders = remember { mutableStateOf(app.thehro.data.MessageInbox.trustedSenders(ctx)) }
                if (trustedSenders.value.isNotEmpty()) SettingsSection("Senders you trust") {
                    trustedSenders.value.sorted().forEach { sender ->
                        SettingsRow(sender, "Remove") { app.thehro.data.MessageInbox.setTrusted(ctx, sender, false); trustedSenders.value = app.thehro.data.MessageInbox.trustedSenders(ctx) }
                    }
                }
                SettingsSection("Learn") {
                    Button(onClick = onStartDemo, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text("See the demo · 1 minute, no real money") }
                    SettingsRow("Replay the welcome tour", "") {
                        prefs.edit().putBoolean("complete", false).apply()
                        (ctx as? android.app.Activity)?.recreate()
                    }
                    SettingsRow("How Thehro works", "") { onOpenGuide() }
                }
                SettingsSection("Privacy & security") {
                    listOf(
                        "Messages and calls are checked on this phone first. Ordinary messages never leave it.",
                        "Messages stay on this phone for 7 days. If AI check is on, new message text (numbers masked) is sent to Gemini or Groq to judge.",
                        "Payment screens are hidden from screenshots and screen-sharing apps like AnyDesk.",
                        "The trusted-person secret is encrypted with Android's hardware keystore.",
                        "Scam alerts and held payments go to your trusted person locked, so only their paired phone can read them.",
                        "Thehro never sees your UPI PIN and never holds your money."
                    ).forEach { Text("✓  $it", style = MaterialTheme.typography.bodyMedium, color = ink) }
                    SettingsRow("Forget payees Thehro has seen", "") { onForgetPayees() }
                    // Two taps: one stray tap must not wipe the user's message history.
                    var confirmClear by remember { mutableStateOf(false) }
                    SettingsRow(if (confirmClear) "Tap again to delete all activity, messages and calls" else "Clear activity, messages and calls", if (confirmClear) "Delete" else "") {
                        if (!confirmClear) confirmClear = true
                        else { app.thehro.data.ActivityLog.clear(ctx); app.thehro.data.MessageInbox.clear(ctx); app.thehro.data.CallBook.clear(ctx); confirmClear = false; Toast.makeText(ctx, "Activity, messages and calls deleted.", Toast.LENGTH_SHORT).show() }
                    }
                }
                Text("Thehro ${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()} · made in Chennai", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), modifier = Modifier.align(Alignment.CenterHorizontally))
            }
            "scan", "upi" -> {
                Text("Pay safely", style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text("Thehro checks who you are paying, and what is happening on your phone, before your UPI app opens.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                QuickAction("Scan a QR code", "Camera, or a photo from your gallery", R.drawable.ic_nav_scan, Color(0xFFF2A900), Color(0xFF20180A), Modifier.fillMaxWidth(), onScan)
                QuickAction("Check a call", if (callActive) "On a call and they want money? Tell Thehro what they said" else "Someone called asking for money? Check it here", R.drawable.ic_shield, Color(0xFF1B2A4A), Color.White, Modifier.fillMaxWidth()) { onScreenChange("callcheck") }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Or pay a UPI ID", style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(value = vpaInput, onValueChange = onVpaInput, label = { Text("UPI ID") }, placeholder = { Text("name@bank") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                        Button(onClick = onLoadVpa, enabled = RiskEngine.isVpa(vpaInput.trim()), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Check this payee") }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Remember", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00))
                        Text("You never scan a QR or enter a PIN to receive money. If someone says \"scan to receive\", it is a scam.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF4A3510))
                    }
                }
            }
            "calls" -> CallsSection(demoMode)
            "callcheck" -> CallCheckSection(callActive, demoMode, callAnswers, payment.vpa.isNotBlank()) {
                onSetCallAnswers(it); onScreenChange(if (payment.vpa.isNotBlank()) "review" else "scan")
            }
            "payments" -> {
                Text("Payments", style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text("Every payment Thehro checked: held, released, cancelled or paid.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                ActivityCard(activity.filter { it.kind == "payment" }, demoMode, onSeeAll = null, title = "Payment history",
                    empty = "No payments yet. When you scan a QR or pay a UPI ID through Thehro, it is listed here.")
            }
            "message" -> {
                Text("Messages", style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                if (!messageMonitoringEnabled && !demoMode) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF0C7)), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Automatic checks are off", style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                            Text("Allow notification access so Thehro can check every SMS and WhatsApp message as it arrives.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF384660))
                            Button(onClick = onSetupMessageMonitoring) { Text("Turn on") }
                        }
                    }
                }
                // A message the user just shared or checked comes first; otherwise the inbox does.
                if (!messageChecked) InboxSection(demoMode)
                Text("Check one yourself", style = MaterialTheme.typography.titleMedium, color = ink, modifier = Modifier.padding(top = 6.dp))
                Text("For a message from Telegram, email or anywhere else: paste it below, or long-press it and Share → Thehro.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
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
                            if (messageFindings.isNotEmpty()) Text("A warning sign, not proof. Check with the real bank or person yourself.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            if (!demoMode && messageFindings.isNotEmpty()) {
                                val linkedToThisPayment = app.thehro.core.AutomaticMessageMonitor.appliesToPayment(sharedMessageLinkedVpa, payment.vpa)
                                if (linkedToThisPayment) {
                                    Text("Counted in the check for this UPI ID.", style = MaterialTheme.typography.labelLarge, color = Color(0xFF1E7A4F))
                                } else if (sharedMessageArmed) {
                                    Text("It will count in your next payment check.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                } else {
                                    OutlinedButton(onClick = onLinkSharedMessage, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (messageReturnScreen == "review") "Use with this payment" else "Count it in my next payment")
                                    }
                                }
                            }
                        }
                    }
                }
                if (gemmaResult.isNotBlank()) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F3)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Gemma's explanation (it doesn't decide)", style = MaterialTheme.typography.titleMedium, color = ink)
                            Text(gemmaResult, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            gemmaLatency?.let { Text("On-device · ${it} ms", style = MaterialTheme.typography.labelLarge, color = Color(0xFF536079)) }
                        }
                    }
                } else if (gemmaError != null && gemmaAnalyzedMessage == message) {
                    Text(gemmaError, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                } else {
                    Text(if (gemmaAvailable) "Checked on this phone. It can't tell you who really sent the message." else "Checked on this phone by wording rules plus a model trained on about 3,900 real scam and normal messages.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF536079))
                }
                Button(onClick = { onScreenChange(messageReturnScreen) }, modifier = Modifier.fillMaxWidth()) { Text(if (messageReturnScreen == "review") "Return to payment" else "Back") }
                if (messageChecked) InboxSection(demoMode)
            }
            "review" -> {
                Text("Check before you pay", style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
                Text("Check the details before opening UPI. Thehro never receives your money or UPI PIN.", color = Color(0xFF536079), style = MaterialTheme.typography.bodyMedium)
                if (!demoMode && automaticMessageSignal != null) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D4)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val mins = ((System.currentTimeMillis() - automaticMessageSignal.observedAt) / 60_000).coerceAtLeast(0)
                            Text("Suspicious ${automaticMessageSignal.source} ${if (mins == 0L) "just now" else "$mins min ago"}", style = MaterialTheme.typography.titleMedium, color = ink)
                            Text("${automaticMessageSignal.findings.take(3).joinToString("; ")}.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            Text(if (automaticMessageSignal.vpas.any { it.equals(payment.vpa, true) }) "This message named this exact UPI ID." else "Thehro counts this message in any payment you make in the next 30 minutes.",
                                style = MaterialTheme.typography.bodyMedium, color = Color(0xFF8A5A00))
                            TextButton(onClick = onForgetMessageSignal, modifier = Modifier.fillMaxWidth()) { Text("This message has nothing to do with this payment") }
                        }
                    }
                }
                if (!demoMode && messageChecked && messageFindings.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F3)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Shared message context", style = MaterialTheme.typography.titleMedium, color = ink)
                            Text(if (sharedMessageLinkedToPayment) "This message is about this UPI ID." else if (sharedMessageArmed) "This message was about a different payment." else "This message doesn't count toward this payment unless you add it." , style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                            if (!sharedMessageLinkedToPayment) OutlinedButton(onClick = { onScreenChange("message") }, modifier = Modifier.fillMaxWidth()) { Text("Link or review message") }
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
                                Text("PAYING", style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
                                Text(payment.name.ifBlank { payment.vpa }, style = MaterialTheme.typography.titleLarge, color = ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(payment.vpa, style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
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
                        if (payment.amount <= 0.0) Text("Enter the amount. This QR only had the payee's details.", color = Color(0xFF9A3412), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text("Scan a different QR") }
                    }
                }
                if (payment.amount > 0) {
                    // Every check Thehro ran on this payee, passed or not, so the person sees the QR was actually examined.
                    val ids = assessment.reasons.associateBy { it.id }
                    val checks = buildList {
                        add(("new-payee" !in ids) to if ("new-payee" in ids) "First time you pay this UPI ID" else "You have paid this UPI ID before")
                        add(("qr-swap" !in ids) to (ids["qr-swap"]?.text ?: "Not a lookalike of anyone you paid before (swapped-sticker check)"))
                        if (communityChecked || "community" in ids) add(("community" !in ids) to (ids["community"]?.text ?: "No Thehro user has reported this UPI ID"))
                        add(("impersonation" !in ids) to if ("impersonation" in ids) "The name sounds official. Real offices never collect money on a personal UPI ID." else "The name doesn't pretend to be a bank, police or government")
                        add(("vpa-in-message" !in ids) to if ("vpa-in-message" in ids) "This UPI ID was in a scam-style message you got" else "Not in any scam message Thehro saw")
                        if ("receive-trap" in ids) add(false to (ids["receive-trap"]!!.text))
                    }
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Payee checks", style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
                            checks.forEach { (ok, text) -> Text("${if (ok) "✓" else "⚠"}  $text", style = MaterialTheme.typography.bodyMedium, color = if (ok) Color(0xFF1E7A4F) else Color(0xFFB42318)) }
                            Text("When your UPI app opens, it shows the name the bank has for this account. If it isn't ${payment.name.ifBlank { "who you expect" }}, stop: a QR can say any name.",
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
                        Text("THEHRO'S VERDICT", style = MaterialTheme.typography.labelMedium, color = Color(0xFF667085))
                        Text(when {
                            payment.amount <= 0 -> "ADD PAYMENT AMOUNT"
                            assessment.level == app.thehro.core.Level.BLOCK -> "PAYMENT DETAILS NEED REVIEW"
                            assessment.level == app.thehro.core.Level.HOLD -> "High risk: stop and wait"
                            assessment.level == app.thehro.core.Level.CHECK -> "CHECK BEFORE PAYING"
                            else -> "LOOKS OK"
                        }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = when {
                            payment.amount <= 0 -> ink
                            assessment.level == app.thehro.core.Level.HOLD || assessment.level == app.thehro.core.Level.BLOCK -> MaterialTheme.colorScheme.error
                            assessment.level == app.thehro.core.Level.CHECK -> Color(0xFF8A5A00)
                            else -> Color(0xFF1E7A4F)
                        })
                        if (payment.amount <= 0) {
                            Text("Enter the amount above and Thehro will check it.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
                        } else {
                            Text("Why Thehro says this", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
                            assessment.reasons.sortedByDescending { it.points }.forEach { reason -> Text("• ${reason.text}", style = MaterialTheme.typography.bodyMedium) }
                            if (assessment.reasons.isEmpty()) Text("Nothing looked wrong. That doesn't prove the person is genuine.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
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
                            callRinging -> "A ringing phone doesn't count as a call until you answer."
                            callActive && internetCall -> "A WhatsApp or internet call is live. Thehro sees that a call is on, never what is said."
                            callActive -> "A phone call is live. Thehro sees that a call is on, never what is said."
                            callScreeningEnabled -> "No call right now. Thehro will notice if one starts."
                            else -> "Call detection is off. If you're on a call, tap below."
                        }, style = MaterialTheme.typography.bodyMedium, color = ink)
                        if (callActive) {
                            if (callAnswers.isNotEmpty()) Text("You told Thehro: " + callAnswers.joinToString(", ") { mapOf("asks-pay" to "they want money", "authority" to "they claim to be police or a bank", "stay-on" to "they told you not to hang up")[it] ?: it } + ".", style = MaterialTheme.typography.bodyMedium, color = ink)
                            Button(onClick = { onScreenChange("callcheck") }, modifier = Modifier.fillMaxWidth()) { Text(if (callAnswers.isEmpty()) "Check this call: who is it, what do they want?" else "Change what you told Thehro") }
                        }
                        TextButton(onClick = onToggleCall, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(if (manualCallActive) "Clear manual signal" else "Add manual call context") }
                    }
                }
                if (!demoMode && payment.vpa.isNotBlank()) {
                    TextButton(onClick = onReportScam, enabled = !reportedThisPayee, modifier = Modifier.fillMaxWidth()) {
                        Text(if (reportedThisPayee) "✓ You reported this UPI ID" else "Report this UPI ID as a scam", color = if (reportedThisPayee) Color(0xFF1E7A4F) else Color(0xFFB42318))
                    }
                }
                OutlinedButton(onClick = { onScreenChange("message") }, modifier = Modifier.fillMaxWidth()) { Text(if (messageChecked) "Review checked message signals" else "Check a message about this payment") }
            }
            else -> {
                Text("Trusted person", style = MaterialTheme.typography.headlineSmall)
                Text(if (demoMode) "Priya is the sample trusted person in this simulation." else "Pick someone you trust. When Thehro stops a risky payment, they have to agree before it goes through.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (demoMode) {
                            Text("Priya · Thehro demo", style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                            Text("The demo uses no real contacts or numbers.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                        } else {
                            Text(if (trustedName.isBlank()) "No person selected" else trustedName, style = MaterialTheme.typography.titleLarge, color = Color(0xFF1B2A4A))
                            Text(if (trustedPhone.isBlank()) "Your choice stays on this phone." else trustedPhone, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Button(onClick = onSelectTrusted, modifier = Modifier.fillMaxWidth()) { Text(if (trustedName.isBlank()) "Choose from contacts" else "Change trusted person") }
                            if (trustedPhone.isNotBlank()) {
                                OutlinedButton(onClick = onPairTrusted, modifier = Modifier.fillMaxWidth()) { Text(if (trustedPaired) "Send the setup link again" else "Send ${trustedName.substringBefore(' ')} the setup link") }
                                Text(if (trustedPaired) "Link sent. Once they open it, only their phone can approve your held payments, and that page shows them your scam alerts." else "Not set up yet. Until they open the link, you can release a held payment yourself after the wait.",
                                    style = MaterialTheme.typography.bodySmall, color = if (trustedPaired) Color(0xFF1E7A4F) else Color(0xFF8A5A00))
                            }
                        }
                    }
                }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE3E9F2)), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("What happens next", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
                        Text("1. Send the setup link once. Your trusted person opens it on their phone; no app needed.\n2. If Thehro stops a risky payment, call them and tap \"Send the details\".\n3. If they agree, their phone shows a 6-digit code. You type it in to continue.\nThat page also shows them when Thehro flags a scam message or stops a payment, without the rest of your messages.\nYour phone never shows the code, so nobody on a call can rush you past this step.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53627C))
                    }
                }
            }
        }
       }
       Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
           val recentWarning = activity.any { it.warning && System.currentTimeMillis() - it.at < 60 * 60_000 }
           listOf(Triple(R.drawable.ic_nav_home, "Home", "home"), Triple(R.drawable.ic_nav_scan, "Pay", "scan"), Triple(R.drawable.ic_nav_activity, "Activity", "activity"), Triple(R.drawable.ic_nav_settings, "Settings", "settings")).forEach { (icon, label, destination) ->
               val selected = when (destination) { "scan" -> screen in setOf("scan", "review", "upi", "callcheck"); "home" -> screen in setOf("home", "guide"); "settings" -> screen in setOf("settings", "guardian"); "activity" -> screen in setOf("activity", "message", "calls", "payments"); else -> false }
               Column(
                   Modifier.weight(1f).clickable { onScreenChange(destination) }.padding(vertical = 2.dp).semantics { contentDescription = label },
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
    Toast.makeText(ctx, "Find Thehro and allow it to launch and run in the background.", Toast.LENGTH_LONG).show()
}

@Composable
private fun CallsSection(demoMode: Boolean) {
    val ctx = LocalContext.current
    Text("Calls", style = MaterialTheme.typography.headlineSmall, color = Color(0xFF1B2A4A), fontWeight = FontWeight.SemiBold)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("How Thehro judges a call", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A), fontWeight = FontWeight.SemiBold)
            Text("Thehro never hears your calls. It looks at who called (saved, unknown, international or hidden), whether other Thehro users reported the number, and what that number did next: a message asking for money, a link or an OTP, or a UPI ID you are asked to pay. While any call is on, risky payments are held.",
                style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
        }
    }
    if (demoMode) { Text("Your real calls are hidden during the demo.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085)); return }
    var calls by remember { mutableStateOf(app.thehro.data.CallBook.load(ctx)) }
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
        listOf("all" to "All", "phone" to "Phone", "whatsapp" to "WhatsApp").forEach { (key, label) ->
            val n = calls.count { key == "all" || it.source == key }
            Box(Modifier.background(if (filter == key) Color(0xFF14213D) else Color.White, RoundedCornerShape(50.dp)).clickable { filter = key }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                Text("$label  $n", color = if (filter == key) Color.White else Color(0xFF14213D), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    val shown = calls.filter { filter == "all" || it.source == filter }
    if (shown.isEmpty()) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Text("No calls yet. Every phone and WhatsApp call to you shows up here with Thehro's verdict. They stay on this phone for 7 days.",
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
        "scam" -> (if (c.verdict == "scam") "You marked: scam" else "Looks like a scam") to Color(0xFFB42318)
        "careful" -> "Be careful" to Color(0xFF8A5A00)
        "safe" -> "Not a scam" to Color(0xFF1E7A4F)
        else -> "Saved contact" to Color(0xFF1E7A4F)
    }
    val number = c.key.takeIf { it.length == 10 && it.all(Char::isDigit) }
    Card(Modifier.fillMaxWidth().clickable(onClick = onToggle), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(42.dp).background(color.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) {
                    Text(if (c.source == "whatsapp") "W" else "☎", color = color, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text(c.caller, style = MaterialTheme.typography.titleMedium, color = Color(0xFF14213D), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${if (c.source == "whatsapp") "WhatsApp" else "Phone"} · ${if (!c.answered) "missed" else if (c.minutes < 1) "under a minute" else "${c.minutes} min"} · ${relativeTime(c.at)}",
                        style = MaterialTheme.typography.labelSmall, color = Color(0xFF98A2B3))
                }
                Text(badge, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
            }
            if (!expanded) return@Column
            val signals = app.thehro.data.CallBook.signals(c, after, reports)
            if (signals.isEmpty()) Text("Nothing suspicious: a saved contact, and no scam message from them around this call.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E7A4F))
            signals.forEach { Text("⚠  $it", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { app.thehro.data.CallBook.mark(ctx, c.at, "scam"); app.thehro.data.MessageInbox.setTrusted(ctx, c.caller, false) },
                    modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318))) { Text("It was a scam") }
                OutlinedButton(onClick = { app.thehro.data.CallBook.mark(ctx, c.at, "safe") }, modifier = Modifier.weight(1f)) { Text("Not a scam") }
            }
            if (c.verdict != "scam" && !app.thehro.data.MessageInbox.isTrusted(ctx, c.caller)) TextButton(onClick = {
                app.thehro.data.CallBook.mark(ctx, c.at, "safe")
                app.thehro.data.MessageInbox.setTrusted(ctx, c.caller, true)
                Toast.makeText(ctx, "Thehro won't check ${c.caller}'s messages any more. Undo in Settings.", Toast.LENGTH_LONG).show()
            }, modifier = Modifier.fillMaxWidth()) { Text("I know ${c.caller}. Stop checking their messages") }
            if (c.verdict == "scam") {
                if (number != null && c.source == "phone") OutlinedButton(onClick = {
                    app.thehro.data.MessageInbox.setBlocked(ctx, number, true)
                    Toast.makeText(ctx, "Thehro will reject calls from this number.", Toast.LENGTH_LONG).show()
                }, modifier = Modifier.fillMaxWidth()) { Text(if (app.thehro.data.MessageInbox.isBlocked(ctx, number)) "Calls from this number are blocked" else "Block calls from this number") }
                else OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage("com.whatsapp")) }
                    Toast.makeText(ctx, "Open the chat with ${c.caller}, tap their name and choose Block.", Toast.LENGTH_LONG).show()
                }, modifier = Modifier.fillMaxWidth()) { Text("Block ${c.caller} in WhatsApp") }
                val details = "Caller: ${c.caller}\nWhen: ${java.time.Instant.ofEpochMilli(c.at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a"))}\nVia: ${if (c.source == "whatsapp") "WhatsApp call" else "Phone call"}"
                fun copyAndOpen(url: String) {
                    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Scam call details", details))
                    Toast.makeText(ctx, "Call details copied. Paste them into the form.", Toast.LENGTH_LONG).show()
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
                Button(onClick = { copyAndOpen("https://sancharsaathi.gov.in/sfc/") }, modifier = Modifier.fillMaxWidth()) { Text("Report to Govt (Sanchar Saathi Chakshu)") }
                OutlinedButton(onClick = { copyAndOpen("https://cybercrime.gov.in/") }, modifier = Modifier.fillMaxWidth()) { Text("File a cybercrime complaint") }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) } }, modifier = Modifier.fillMaxWidth()) { Text("Lost money? Call 1930 now") }
                if (number != null) TextButton(onClick = {
                    scope.launch {
                        val ok = app.thehro.data.CommunityReports.report(ctx, number, "phone")
                        Toast.makeText(ctx, if (ok) "Thanks. Other Thehro users will be warned about this number." else "Couldn't send the report. Check your internet.", Toast.LENGTH_LONG).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Warn other Thehro users") }
            }
        }
    }
}

@Composable
private fun InboxSection(demoMode: Boolean) {
    val ctx = LocalContext.current
    if (demoMode) {
        Text("Your real messages are hidden during the demo.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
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
        listOf("all" to "All", "whatsapp" to "WhatsApp", "sms" to "SMS").forEach { (key, label) ->
            val n = messages.count { key == "all" || it.source == key }
            Box(Modifier.background(if (filter == key) Color(0xFF14213D) else Color.White, RoundedCornerShape(50.dp)).clickable { filter = key }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                Text("$label  $n", color = if (filter == key) Color.White else Color(0xFF14213D), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    val shown = messages.filter { filter == "all" || it.source == filter }
    if (shown.isEmpty()) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
            Text("No messages yet. Every SMS and WhatsApp message that arrives shows up here within seconds, with Thehro's verdict. They stay on this phone for 7 days.",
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
        m.verdict == "scam" -> "You marked: scam" to Color(0xFFB42318)
        m.verdict == "safe" || m.verdict == "trusted" -> "Not a scam" to Color(0xFF1E7A4F)
        alert -> "Looks like a scam" to Color(0xFFB42318)
        m.findings.isNotEmpty() -> "Be careful" to Color(0xFF8A5A00)
        else -> "Looks normal" to Color(0xFF1E7A4F)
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
            if (m.ai != null) Text("AI: ${when (m.ai) { "scam" -> "looks like a scam"; "suspicious" -> "be careful"; else -> "looks safe" }}. ${m.aiReason.orEmpty()}",
                style = MaterialTheme.typography.bodySmall, color = if (m.ai == "safe") Color(0xFF1E7A4F) else Color(0xFFB42318), maxLines = if (expanded) 8 else 2, overflow = TextOverflow.Ellipsis)
            if (!expanded) return@Column
            m.findings.filterNot { it.startsWith("Thehro's AI: ") }.forEach { Text("⚠  $it", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00)) }
            var aiAnswer by remember(m.id) { mutableStateOf<String?>(null) }
            if (m.ai != null) Unit else if (aiAnswer == null) {
                TextButton(onClick = {
                    aiAnswer = "Asking Gemini…"
                    scope.launch {
                        val r = app.thehro.data.CommunityReports.explain(ctx, app.thehro.data.MessageInbox.maskNumbers(m.text))
                        aiAnswer = if (r == null) "AI couldn't answer right now (offline or busy). Thehro's own check above still stands."
                            else "AI says ${r.optString("verdict").uppercase()}: ${r.optString("reason")}\nTip: ${r.optString("tip")}"
                    }
                }) { Text("Ask AI to explain this message") }
            } else {
                Text(aiAnswer!!, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF14213D), modifier = Modifier.background(Color(0xFFEEF2FF), RoundedCornerShape(14.dp)).padding(12.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    app.thehro.data.MessageInbox.mark(ctx, m.id, "scam")
                    app.thehro.data.MessageInbox.setTrusted(ctx, m.sender, false)
                    // A message the user calls a scam counts in their next payments, like an automatic alert.
                    val vpas = app.thehro.core.MessageHeuristics.analyze(m.text).vpas
                    app.thehro.data.AutomaticMessageSignalStore.save(ctx, m.source, app.thehro.core.MessageCheck(.8, (m.findings + "You marked this message as a scam").distinct(), vpas))
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318))) { Text("It's a scam") }
                OutlinedButton(onClick = {
                    app.thehro.data.MessageInbox.mark(ctx, m.id, "safe")
                    if (alert) app.thehro.data.AutomaticMessageSignalStore.consume(ctx)
                }, modifier = Modifier.weight(1f)) { Text("Not a scam") }
            }
            val knownSender = app.thehro.data.MessageInbox.isTrusted(ctx, m.sender)
            if (!knownSender && m.verdict != "scam") TextButton(onClick = {
                app.thehro.data.MessageInbox.mark(ctx, m.id, "trusted")
                app.thehro.data.MessageInbox.setTrusted(ctx, m.sender, true)
                if (alert) app.thehro.data.AutomaticMessageSignalStore.consume(ctx)
                Toast.makeText(ctx, "Thehro won't check messages from ${m.sender} any more. Undo in Settings.", Toast.LENGTH_LONG).show()
            }, modifier = Modifier.fillMaxWidth()) { Text("I know ${m.sender}. Stop checking their messages") }
            if (m.verdict == "scam") {
                Text("Block", style = MaterialTheme.typography.labelLarge, color = Color(0xFF667085))
                if (number != null) {
                    OutlinedButton(onClick = {
                        app.thehro.data.MessageInbox.setBlocked(ctx, number, true)
                        Toast.makeText(ctx, "Thehro will reject calls from this number. Block their texts in Messages too.", Toast.LENGTH_LONG).show()
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))) }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (app.thehro.data.MessageInbox.isBlocked(ctx, number)) "Blocked in Thehro · open chat to block texts" else "Block calls from this number") }
                } else {
                    OutlinedButton(onClick = {
                        val pkg = if (m.source == "whatsapp") "com.whatsapp" else null
                        val intent = pkg?.let { ctx.packageManager.getLaunchIntentForPackage(it) } ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
                        runCatching { ctx.startActivity(intent) }
                        Toast.makeText(ctx, "Open the chat with ${m.sender}, tap their name and choose Block.", Toast.LENGTH_LONG).show()
                    }, modifier = Modifier.fillMaxWidth()) { Text("Block ${m.sender} in ${if (m.source == "whatsapp") "WhatsApp" else "Messages"}") }
                }
                Text("Report a complaint", style = MaterialTheme.typography.labelLarge, color = Color(0xFF667085))
                val details = "Sender: ${m.sender}\nReceived: ${java.time.Instant.ofEpochMilli(m.at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a"))}\nVia: ${if (m.source == "whatsapp") "WhatsApp" else "SMS"}\nMessage: ${m.text}"
                fun copyAndOpen(url: String) {
                    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Scam message details", details))
                    Toast.makeText(ctx, "Message details copied. Paste them into the form.", Toast.LENGTH_LONG).show()
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
                Button(onClick = { copyAndOpen("https://sancharsaathi.gov.in/sfc/") }, modifier = Modifier.fillMaxWidth()) { Text("Report to Govt (Sanchar Saathi Chakshu)") }
                OutlinedButton(onClick = { copyAndOpen("https://cybercrime.gov.in/") }, modifier = Modifier.fillMaxWidth()) { Text("File a cybercrime complaint") }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) } }, modifier = Modifier.fillMaxWidth()) { Text("Lost money? Call 1930 now") }
                TextButton(onClick = {
                    scope.launch {
                        val targets = app.thehro.core.MessageHeuristics.analyze(m.text).vpas.map { it to "upi" } + listOfNotNull(number?.let { it to "phone" })
                        val ok = targets.isNotEmpty() && targets.all { (value, kind) -> app.thehro.data.CommunityReports.report(ctx, value, kind) }
                        Toast.makeText(ctx, when { targets.isEmpty() -> "This message has no number or UPI ID to share."; ok -> "Thanks. Other Thehro users will be warned."; else -> "Couldn't send the report. Check your internet." }, Toast.LENGTH_LONG).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Warn other Thehro users") }
            } else if (knownSender) {
                Text("You know this sender. Thehro doesn't check their messages or use AI on them.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E7A4F))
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
            Text("CHECKED TODAY", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9FB0CC))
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

@Composable
private fun SmallAction(title: String, glyph: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(60.dp).background(Color.White, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp).semantics { contentDescription = title },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(32.dp).background(Color(0xFFEEF1F5), CircleShape), contentAlignment = Alignment.Center) { Text(glyph, color = Color(0xFF14213D), fontWeight = FontWeight.Bold) }
        Text(title, style = MaterialTheme.typography.titleSmall, color = Color(0xFF14213D), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun relativeTime(at: Long, now: Long = System.currentTimeMillis()): String {
    val mins = (now - at) / 60_000
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "$mins min ago"
        mins < 24 * 60 -> "${mins / 60} h ago"
        else -> java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM, h:mm a"))
    }
}

@Composable
private fun ActivityCard(events: List<app.thehro.data.ActivityEvent>, demoMode: Boolean, onSeeAll: (() -> Unit)?, title: String = "Live activity",
    footnote: String? = null,
    empty: String = "Nothing checked yet. When an SMS, WhatsApp message or call arrives, it shows up here within seconds with Thehro's verdict.") {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).background(Color(0xFF34C17E), CircleShape))
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFF14213D), fontWeight = FontWeight.SemiBold)
                }
                if (onSeeAll != null && events.isNotEmpty()) TextButton(onClick = onSeeAll) { Text("See all") }
            }
            if (demoMode) Text("Activity is paused in the demo. Your real calls and messages are not shown here.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
            else if (events.isEmpty()) Text(empty, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
            else events.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(38.dp).background(if (e.warning) Color(0xFFFFE4E0) else Color(0xFFE6F4EC), CircleShape), contentAlignment = Alignment.Center) {
                        Text(when (e.kind) { "call" -> "☎"; "whatsapp" -> "W"; "payment" -> "₹"; else -> "✉" }, color = if (e.warning) Color(0xFFB42318) else Color(0xFF1E7A4F), fontWeight = FontWeight.Bold)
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

@Composable
private fun HowItDecidesCard() {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("How Thehro spots a scam", style = MaterialTheme.typography.titleMedium, color = Color(0xFF14213D), fontWeight = FontWeight.SemiBold)
            listOf(
                "Messages" to "Fake police, RBI, CBI or courier claims; asking for an OTP, PIN or card; pressure like 'act now' or 'don't hang up'; 'send money to this UPI ID'; screen-sharing apps. A model trained on about 3,900 real messages adds a second opinion.",
                "Calls" to "Whether the caller is saved in your contacts, an international number, or a WhatsApp/internet call. Thehro never hears the call.",
                "Payments" to "A new payee, an unusually large amount, a payee name that pretends to be a bank or police, or a UPI ID that came in a scam message.",
                "Putting it together" to "One sign alone only warns you. When signs add up, for example a scam message plus a call plus a new payee, Thehro holds the payment until 30 minutes after the call ends. A call-back restarts the wait."
            ).forEach { (title, body) ->
                Text(title, style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A5A00))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF384660))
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
    data class Page(val bg: Color, val ink: Color, val art: String, val title: String, val body: String)
    val pages = listOf(
        Page(Color(0xFFF2A900), Color(0xFF20180A), "⏸", "Scammers keep you on the call.\nThehro waits it out.", "Risky payments pause while the call is on, and stay paused for 30 minutes after you hang up. If they call back, the clock restarts."),
        Page(Color(0xFF1B2A4A), Color.White, "📞💬", "Calls, messages and QR codes,\nchecked together.", "A fake \"RBI officer\" message during a call, then a new UPI ID to pay? Thehro connects the dots that a scammer hopes you won't."),
        Page(Color(0xFFE1F1E8), Color(0xFF12402B), "🤝", "Someone you trust has to agree.", "If Thehro stops a risky payment, your trusted person gets the details. Only their phone can give the code that lets it through, so a scammer on the line can't rush you."),
        Page(Color.White, Color(0xFF1B2A4A), "🔒", "Private by design.", "Checks run on your phone first. Only messages that need a second look go to AI, with numbers hidden. Thehro never hears your calls and never touches your UPI PIN or money.")
    )
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { pages.size + 1 })
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    val current = pages.getOrNull(pager.currentPage)
    androidx.activity.compose.BackHandler(enabled = pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
    Surface(color = current?.bg ?: Color(0xFFEEF1F5), modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 28.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("THEHRO", style = MaterialTheme.typography.titleMedium, color = current?.ink ?: Color(0xFF1B2A4A), fontWeight = FontWeight.Bold)
                if (pager.currentPage < pages.size) TextButton(onClick = { scope.launch { pager.animateScrollToPage(pages.size) } }) { Text("Skip", color = current?.ink ?: Color(0xFF1B2A4A)) }
            }
            androidx.compose.foundation.pager.HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { index ->
                val page = pages.getOrNull(index)
                if (page != null) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                        Box(Modifier.size(132.dp).background(page.ink.copy(alpha = .1f), CircleShape), contentAlignment = Alignment.Center) {
                            Text(page.art, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 44.sp), color = page.ink)
                        }
                        Spacer(Modifier.height(28.dp))
                        Text(page.title, style = MaterialTheme.typography.headlineLarge, color = page.ink)
                        Spacer(Modifier.height(14.dp))
                        Text(page.body, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 24.sp), color = page.ink.copy(alpha = .85f))
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                        Text("Let's set you up", style = MaterialTheme.typography.headlineLarge, color = Color(0xFF1B2A4A))
                        Text("Takes under a minute. You can change anything later in Settings.", style = MaterialTheme.typography.bodyLarge, color = Color(0xFF536079))
                        OutlinedTextField(value = name, onValueChange = { name = it.take(24) }, label = { Text("What should Thehro call you?") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            if (name.isNotBlank()) ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).edit().putString("user_name", name.trim()).apply()
                            onReal()
                        }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)) { Text("Turn on protection", style = MaterialTheme.typography.titleMedium) }
                        OutlinedButton(onClick = {
                            if (name.isNotBlank()) ctx.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).edit().putString("user_name", name.trim()).apply()
                            onDemo()
                        }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(18.dp)) { Text("See a 1-minute demo first") }
                        Text("No account, no phone number, no sign-up.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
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
                    colors = ButtonDefaults.buttonColors(containerColor = current?.ink ?: Color(0xFF1B2A4A), contentColor = current?.bg ?: Color.White)) { Text("Next") }
            }
        }
    }
}

@Composable
private fun GuideStepCard(title: String, description: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFF1B2A4A))
            Text(description, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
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
            color = when (value) { "On" -> Color(0xFF1E7A4F); "Off" -> Color(0xFF8A5A00); else -> Color(0xFF536079) })
    }
}

@Composable
private fun MonitorRow(label: String, status: String, on: Boolean, onFix: (() -> Unit)?, action: String = "Turn on") {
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
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (demoMode) "DEMO · SIMULATED HOLD" else "PAYMENT ON HOLD", style = MaterialTheme.typography.labelLarge, color = ink)
                Text(when { callActive -> "●  CALL STILL ON"; state is HoldState.Releasable -> "●  READY TO DECIDE"; else -> "●  COOLING OFF" }, style = MaterialTheme.typography.labelLarge, color = ink)
            }
            val holdName = LocalContext.current.getSharedPreferences("thehro_intro", Context.MODE_PRIVATE).getString("user_name", "").orEmpty()
            Text(when {
                callActive -> "${if (holdName.isBlank()) "" else "$holdName, "}put the phone down first."
                state is HoldState.Releasable -> "The wait is over. Decide calmly."
                else -> "Breathe. Call someone you trust before you pay."
            }.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.headlineLarge, color = ink)
            Text("₹${"%,.0f".format(payment.amount)} to ${payment.name} is paused. ${if (demoMode) "This is sample data; no money is involved." else "No money has left your account."}", style = MaterialTheme.typography.titleMedium, color = ink)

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

            val holdContext = LocalContext.current
            // Scammers win by isolating you. The first action is always to reach a real person.
            if (trustedPhone.isNotBlank()) {
                Button(onClick = { holdContext.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$trustedPhone"))) }, modifier = Modifier.fillMaxWidth().height(58.dp),
                    shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) {
                    Text("Call ${trustedName.ifBlank { "my trusted person" }} now", style = MaterialTheme.typography.titleMedium)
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
                if (who != null) add(if (callActive) "You are on a call with $who, ${if (caller!!.saved) "who is saved in your contacts" else "a number you haven't saved"}."
                    else "$who (${if (caller!!.saved) "saved in your contacts" else "not in your contacts"}) called you in the last hour.")
                if (message != null) {
                    val same = caller != null && app.thehro.data.MessageInbox.senderKey(message.sender) in caller.keys
                    val text = app.thehro.data.MessageInbox.maskNumbers(message.text).let { if (it.length > 110) it.take(110) + "…" else it }
                    add("${if (same) "Then they" else message.sender.ifBlank { "Someone" }} sent you a ${if (message.source == "whatsapp") "WhatsApp" else "SMS"}: \u201C$text\u201D")
                }
                add("Now ₹${"%,.0f".format(payment.amount)} would go to $payee (${payment.vpa})${if ("new-payee" in ids) ", someone you have never paid through Thehro" else ""}.")
                if (notToCaller) add("That money would not go to $who. It would go to $payee.")
            }
            val advice = buildList {
                if (who != null && caller!!.saved) add("$who is in your contacts, but WhatsApp accounts and SIM cards do get taken over. Hang up, call $who back on the number saved in your phone, and ask something only the real $who would know.")
                if (who != null && !caller!!.saved) add("You don't know this caller. Nobody genuine needs you to pay while they stay on the line.")
                if (notToCaller) add("Ask why the money can't go to $who's own UPI ID.")
                if (ids.any { it in setOf("caller-authority", "impersonation") })
                    add("There is no \"digital arrest\" in Indian law. Police, CBI, RBI and customs never ask you to pay, or to stay on a video call.")
                if ("receive-trap" in ids) add("Scanning a QR or entering your PIN only ever sends money. You never need either to receive money.")
                if ("qr-swap" in ids) add("Ask the shop to read out their UPI ID before you pay. A sticker can be pasted over their real QR.")
                if ("vpa-in-message" in ids || "scam-words" in ids) add("No real bank or government office sends a personal UPI ID to \"verify\" or \"protect\" your money.")
                if ("caller-stay-on" in ids) add("You are allowed to hang up. \"Don't disconnect, don't tell anyone\" is the scammer's main trick.")
                if ("remote" in ids) add("Uninstall any screen-sharing app a stranger asked you to install.")
                if (isEmpty()) add("Anyone genuine will wait. A payment that cannot wait ${(state as? HoldState.Cooling)?.let { "30 minutes" } ?: "a little while"} is a warning sign.")
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("What is happening", style = MaterialTheme.typography.titleLarge, color = ink)
                    story.forEach { Text(it, style = MaterialTheme.typography.bodyLarge, color = ink) }
                    Text("What to do now", style = MaterialTheme.typography.titleLarge, color = ink, modifier = Modifier.padding(top = 6.dp))
                    advice.take(3).forEach { Text("✓  $it", style = MaterialTheme.typography.bodyLarge, color = ink) }
                    // AI reads the same facts and explains them; it can't release or block anything.
                    if (!demoMode) {
                        val aiPrefs = holdContext.getSharedPreferences("thehro_call_hold", Context.MODE_PRIVATE)
                        var aiRead by remember(requestId) { mutableStateOf(aiPrefs.getString("ai_$requestId", null)) }
                        LaunchedEffect(requestId) {
                            if (aiRead != null || requestId.isBlank()) return@LaunchedEffect
                            val facts = "Not a message: this is what happened on the user's phone before Thehro paused a payment. " + story.joinToString(" ") +
                                " Explain the risk to this person and what they should do."
                            val r = app.thehro.data.CommunityReports.explain(holdContext, app.thehro.data.MessageInbox.maskNumbers(facts))
                            if (r != null) { aiRead = "${r.optString("reason")} ${r.optString("tip")}".trim(); aiPrefs.edit().putString("ai_$requestId", aiRead).apply() }
                        }
                        aiRead?.takeIf { it.isNotBlank() }?.let {
                            Text("Thehro AI: $it", style = MaterialTheme.typography.bodyMedium, color = ink, modifier = Modifier.background(Color(0xFFFFF6D9), RoundedCornerShape(14.dp)).padding(12.dp))
                        }
                        TextButton(onClick = { holdContext.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            Text("Report it: call 1930, the national cyber-fraud helpline")
                        }
                    }
                }
            }
            if (!demoMode) {
                var knowThem by remember { mutableStateOf(false) }
                var calledBack by remember { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Is this a scam?", style = MaterialTheme.typography.titleLarge, color = ink)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onScam, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318), contentColor = Color.White)) { Text("It's a scam") }
                            OutlinedButton(onClick = { knowThem = !knowThem }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text("I know them") }
                        }
                        Text("\"It's a scam\" cancels the payment and warns other Thehro users about $payee.", style = MaterialTheme.typography.bodySmall, color = ink)
                        if (knowThem) {
                            if (callActive) Text("Hang up first. Then call ${who ?: "them"} back on the number saved in your phone, not on WhatsApp.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB42318))
                            else {
                                Row(Modifier.fillMaxWidth().toggleable(value = calledBack, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { calledBack = it }), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = calledBack, onCheckedChange = null)
                                    Text("I called ${who ?: "them"} back on the number saved in my phone, and they asked for this money themselves.", style = MaterialTheme.typography.bodyMedium, color = ink)
                                }
                                Button(onClick = onOverride, enabled = calledBack, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text("Pay anyway") }
                                Text(if (paired) "${trustedName.ifBlank { "Your trusted person" }} will be told you paid anyway." else "Thehro keeps a note that you paid anyway.", style = MaterialTheme.typography.bodySmall, color = ink)
                            }
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Why Thehro stopped this", style = MaterialTheme.typography.titleLarge, color = ink)
                        Text("${assessment.score} / 100", style = MaterialTheme.typography.titleMedium, color = ink)
                    }
                    assessment.reasons.sortedByDescending { it.points }.forEach { reason ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("+${reason.points}", style = MaterialTheme.typography.labelLarge, color = ink)
                            Text(reason.text, style = MaterialTheme.typography.bodyMedium, color = ink)
                        }
                    }
                    OutlinedButton(onClick = speak, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text("Hear why") }
                    if (demoMode && state !is HoldState.Releasable) {
                        Button(onClick = onSkipDemoWait, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text("Skip the demo wait · continue to Priya") }
                    }
                }
            }

            if (state is HoldState.Releasable) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val who = trustedName.ifBlank { "your trusted person" }
                        when {
                            demoMode -> {
                                Text("Priya · demo approval", style = MaterialTheme.typography.titleLarge, color = ink)
                                Text("In real use, only Priya's phone can make this code, after she talks to you.", color = ink)
                                OutlinedButton(onClick = onGenerateCode, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text("Show Priya's demo code") }
                                if (trustedCode.isNotBlank()) Text("Demo code: $trustedCode", style = MaterialTheme.typography.titleMedium, color = ink)
                            }
                            paired -> {
                                Text("Get the OK from $who", style = MaterialTheme.typography.titleLarge, color = ink)
                                Text("Call $who and explain the payment. If they agree, their phone gives them a 6-digit code to read out to you.", color = ink)
                                Button(onClick = onAskTrusted, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text("Send $who the details") }
                            }
                            else -> {
                                Text("The wait is over", style = MaterialTheme.typography.titleLarge, color = ink)
                                Text("You haven't paired a trusted person, so you can continue yourself. If anyone is still telling you to pay, don't. Pair someone in Settings so next time they have to agree.", color = ink)
                            }
                        }
                        if (demoMode || paired) {
                            OutlinedTextField(value = enteredCode, onValueChange = onEnteredCode, label = { Text("6-digit code") }, modifier = Modifier.fillMaxWidth())
                            if (enteredCode.length == 6 && enteredCode != expectedCode) Text("That code doesn't match this payment.", color = Color(0xFFB42318))
                        }
                        Button(onClick = onRelease, enabled = (!demoMode && !paired) || (enteredCode.length == 6 && enteredCode == expectedCode), modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text(if (demoMode) "Finish demo" else "Continue to UPI") }
                    }
                }
            } else {
                Text(if (callActive) "The wait starts when you hang up." else "The wait has started. Another call restarts it.", style = MaterialTheme.typography.titleMedium, color = ink)
                Button(onClick = onCancel, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White)) { Text("Cancel payment") }
                OutlinedButton(onClick = onAskTrusted, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) { Text(if (demoMode) "Show Priya's local demo code" else "Ask someone I trust") }
            }
            if (!demoMode) TextButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text("Use Thehro while you wait. The payment stays on hold.", color = ink) }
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
    Text("Check a call", style = MaterialTheme.typography.headlineSmall, color = ink, fontWeight = FontWeight.SemiBold)
    Text(when {
        name != null && callActive -> "You're on a call with $name${if (caller!!.saved) "" else ", a number you haven't saved"}. Tell Thehro what they want. Thehro never hears the call."
        callActive -> "You're on a call. Tell Thehro what the caller wants. Thehro never hears the call."
        else -> "Someone called and wants money? Tell Thehro what they said."
    }, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF536079))
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Who do they say they are?", style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold)
            listOf("police" to "Police, CBI, customs or a court", "bank" to "A bank, RBI, KYC or customer care", "family" to "Family or a friend",
                "company" to "A company: job, delivery, refund, prize", "stranger" to "I don't know who they are").forEach { (id, label) ->
                Row(Modifier.fillMaxWidth().toggleable(value = who == id, role = androidx.compose.ui.semantics.Role.RadioButton, onValueChange = { who = id; ai = null }), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = who == id, onClick = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = ink, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 10.dp))
                }
            }
            Text("What are they asking you to do?", style = MaterialTheme.typography.titleMedium, color = ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
            listOf("asks-pay" to "Pay or send money", "safe" to "Move my money to a \"safe account\"", "otp" to "Tell them an OTP or PIN",
                "app" to "Install an app or share my screen", "stay-on" to "Stay on the call and tell no one").forEach { (id, label) ->
                Row(Modifier.fillMaxWidth().toggleable(value = id in asks, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { asks = if (id in asks) asks - id else asks + id }), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = id in asks, onCheckedChange = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = ink, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 10.dp))
                }
            }
            OutlinedTextField(value = said, onValueChange = { said = it.take(500); ai = null }, label = { Text("What did they say? (optional)") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2)
        }
    }
    val them = name ?: "them"
    val lines = buildList {
        if (who == "police") add("Police, CBI, customs and courts never ask for money or for you to stay on a call. There is no \"digital arrest\" in Indian law. Hang up.")
        if (who == "bank") add("Banks and RBI never ask you to pay, or for your OTP or PIN, on a call. Hang up and call the number printed on your card.")
        if ("safe" in asks) add("There is no \"safe account\". Money you move there is gone.")
        if ("otp" in asks) add("Never tell anyone an OTP or PIN. It lets them take money out, not check anything.")
        if ("app" in asks) add("Don't install anything a caller asks for. Screen-sharing apps let them watch you type your PIN.")
        if ("stay-on" in asks) add("\"Don't hang up, don't tell anyone\" is the main trick. Hang up and tell someone you trust.")
        if (who == "family" && ("asks-pay" in asks || "safe" in asks)) add("Hang up and call $them back on the number saved in your phone, not on WhatsApp. Ask something only the real person would know. Accounts get hacked and voices can be faked.")
        if (who == "company") add("Real companies never ask for a fee to give you a job, a refund, a parcel or a prize.")
        if (who == "stranger" && "asks-pay" in asks) add("You can't check who they are. Don't pay someone you can't check.")
    }
    val danger = who == "police" || who == "bank" || asks.any { it in setOf("safe", "otp", "app", "stay-on") }
    if (who.isNotBlank() || asks.isNotEmpty()) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (danger) Color(0xFFFFEAE6) else Color(0xFFFFF6D9)), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (danger) "This is how scams work. Hang up." else if (lines.isEmpty()) "Nothing here sounds wrong yet" else "Check before you pay",
                    style = MaterialTheme.typography.titleLarge, color = if (danger) Color(0xFFB42318) else Color(0xFF8A5A00), fontWeight = FontWeight.Bold)
                lines.forEach { Text("•  $it", style = MaterialTheme.typography.bodyLarge, color = ink) }
                if (lines.isEmpty()) Text("Still, never pay someone just because they are on the phone with you.", style = MaterialTheme.typography.bodyMedium, color = ink)
                if (!demoMode && said.isNotBlank()) {
                    if (ai == null) TextButton(onClick = {
                        ai = "Asking Thehro AI…"
                        scope.launch {
                            val r = app.thehro.data.CommunityReports.explain(ctx, app.thehro.data.MessageInbox.maskNumbers("A caller who says they are ${who.ifBlank { "someone" }} told the user on the phone: $said"))
                            ai = if (r == null) "AI couldn't answer right now. The advice above still stands." else "${r.optString("reason")} ${r.optString("tip")}".trim()
                        }
                    }) { Text("Ask Thehro AI about what they said") }
                    else Text("Thehro AI: $ai", style = MaterialTheme.typography.bodyMedium, color = ink, modifier = Modifier.background(Color.White, RoundedCornerShape(14.dp)).padding(12.dp))
                }
                if (callActive) Button(onClick = {
                    onUse(buildSet { if ("asks-pay" in asks || "safe" in asks) add("asks-pay"); if (who == "police" || who == "bank") add("authority"); if ("stay-on" in asks) add("stay-on") })
                }, modifier = Modifier.fillMaxWidth()) { Text(if (hasPayment) "Add this to my payment check" else "Remember this when I pay") }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) } }, modifier = Modifier.fillMaxWidth()) { Text("Report a fraud call: 1930") }
            }
        }
    }
}

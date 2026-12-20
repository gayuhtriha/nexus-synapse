package id.gayuh.nexus.synapse

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

@Immutable
data class SynapseTurn(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val meta: String = "",
    val memoryBadge: String = "",
    val visualBlocksJson: String = "",
    val artifactsJson: String = "",
    val androidActionsJson: String = "",
    val detectedLinksJson: String = ""
)

@Immutable
data class SynapseChatThread(
    val id: String,
    val title: String,
    val pinned: Boolean,
    val turns: List<SynapseTurn>
)

@Immutable
data class IncomingSharePayload(
    val nonce: Long,
    val text: String,
    val uri: Uri?,
    val startLive: Boolean,
    val autoSubmit: Boolean = false
)

class MainActivity : ComponentActivity() {
    private lateinit var cloud: SynapseCloudClient
    private var voice: SynapseDualNeuralVoiceEngine? = null
    private var liveVoiceState by mutableStateOf("IDLE")
    private var livePartialCaption by mutableStateOf("")
    private var liveAmplitude01 by mutableFloatStateOf(0f)
    private var speakingTurnId by mutableStateOf<String?>(null)
    private var onnxLiveDiag by mutableStateOf("Memeriksa runtime suara neural lokal...")
    private var onnxVerifiedReady by mutableStateOf(false)
    private var incomingVoiceDispatch: ((SttSpokenPayload) -> Unit)? = null
    private var incomingPayload by mutableStateOf<IncomingSharePayload?>(null)

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice?.startListening()
    }
    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Bind hardware volume keys directly to STREAM_MUSIC so Local Neural TTS volume is always controllable!
        volumeControlStream = AudioManager.STREAM_MUSIC

        cloud = SynapseCloudClient(this)
        cloud.sweepOldSharedCache()

        val prefs = try {
            val mk = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                this,
                "nexus_synapse_secure_store",
                mk,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            // B9 Fail-Closed: refuse plaintext SharedPreferences fallback for credentials
            throw SecurityException("EncryptedSharedPreferences unavailable; refusing insecure plaintext storage", e)
        }

        voice = SynapseDualNeuralVoiceEngine(
            context = this,
            onPartialCaption = { livePartialCaption = it },
            onFinalSpoken = { payload ->
                livePartialCaption = payload.bestTranscript
                incomingVoiceDispatch?.invoke(payload)
            },
            onStateChanged = { liveVoiceState = it },
            onAmplitudeChanged = { liveAmplitude01 = it },
            onSpeakingTurnChanged = { speakingTurnId = it }
        ).apply {
            onEngineDiagnosticsChanged = { diag, ready ->
                onnxLiveDiag = diag
                onnxVerifiedReady = ready
            }
            preferOnnxEngine = prefs.getBoolean("tts_prefer_onnx", true)
            speechRate = prefs.getFloat("tts_speech_rate", 1.04f)
            speechPitch = prefs.getFloat("tts_speech_pitch", 1.00f)
            preferredSystemVoiceId = prefs.getString("tts_sys_voice_id", "").orEmpty()
        }

        val proactiveEnabled = prefs.getBoolean("proactive_push_enabled", true)
        SynapseProactiveCoachWorker.ensureChannel(this)
        SynapseProactiveCoachWorker.scheduleAutonomousCoach(this, proactiveEnabled)
        val hasEnabledRules = SynapseNotificationRulesEngine.loadRules(prefs).any { it.enabled }
        SynapseProactiveCoachWorker.scheduleRulesPolling(this, hasEnabledRules)
        if (proactiveEnabled && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (savedInstanceState == null) {
            incomingPayload = extractIncomingIntent(intent)
        }

        setContent {
            val vEngine = voice
            NexusSynapseLiquidPearlApp(
                prefs = prefs,
                cloud = cloud,
                voiceEngine = vEngine,
                onnxLiveDiagnostics = onnxLiveDiag,
                onnxVerifiedReady = onnxVerifiedReady,
                incomingPayload = incomingPayload,
                onConsumeIncomingPayload = { incomingPayload = null },
                onSyncStatusBarLight = { isLight ->
                    runCatching {
                        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = isLight
                    }
                },
                voiceState = liveVoiceState,
                voiceAmplitude01 = liveAmplitude01,
                speakingTurnId = speakingTurnId,
                partialCaption = livePartialCaption,
                bindVoiceReceiver = { cb -> incomingVoiceDispatch = cb },
                onStartListening = {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        voice?.startListening()
                    } else {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onRequestNotifPermission = {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingIntent(intent)?.let { incomingPayload = it }
    }

    private fun extractIncomingIntent(i: Intent?): IncomingSharePayload? {
        if (i == null) return null
        val nonce = SystemClock.elapsedRealtimeNanos()
        val coachPrompt = i.getStringExtra(SynapseProactiveCoachWorker.EXTRA_COACH_PROMPT).orEmpty().trim()
        if (coachPrompt.isNotBlank()) {
            i.removeExtra(SynapseProactiveCoachWorker.EXTRA_COACH_PROMPT)
            return IncomingSharePayload(nonce, coachPrompt, null, startLive = false, autoSubmit = true)
        }
        return when (i.action) {
            Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND -> IncomingSharePayload(nonce, "", null, true)
            Intent.ACTION_PROCESS_TEXT -> {
                val sel = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty().trim()
                if (sel.isNotBlank()) IncomingSharePayload(nonce, "Jelaskan atau analisis teks berikut:\n$sel", null, false) else null
            }
            Intent.ACTION_SEND -> {
                val rawTxt = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
                val uri = if (Build.VERSION.SDK_INT >= 33) {
                    i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    i.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                val formattedTxt = if (rawTxt.startsWith("http://") || rawTxt.startsWith("https://")) {
                    "Baca isi link ini dan rangkum intinya dengan bahasa obrolan yang enak dibaca (kaitkan ke catatanku hanya kalau memang nyambung):\n$rawTxt"
                } else {
                    rawTxt
                }
                if (formattedTxt.isNotBlank() || uri != null) IncomingSharePayload(nonce, formattedTxt, uri, false) else null
            }
            else -> null
        }
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            voice?.stopAll()
            cloud.closeBackgroundSocketGracefully()
        }
        super.onStop()
    }

    override fun onDestroy() {
        voice?.shutdown()
        super.onDestroy()
    }
}


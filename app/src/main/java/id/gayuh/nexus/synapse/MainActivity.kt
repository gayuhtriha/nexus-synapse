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
        } catch (_: Exception) {
            getSharedPreferences("nexus_synapse_store", MODE_PRIVATE)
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

@Composable
fun NexusSynapseLiquidPearlApp(
    prefs: SharedPreferences,
    cloud: SynapseCloudClient,
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    onnxLiveDiagnostics: String,
    onnxVerifiedReady: Boolean,
    incomingPayload: IncomingSharePayload?,
    onConsumeIncomingPayload: () -> Unit,
    onSyncStatusBarLight: (Boolean) -> Unit,
    voiceState: String,
    voiceAmplitude01: Float,
    speakingTurnId: String?,
    partialCaption: String,
    bindVoiceReceiver: ((SttSpokenPayload) -> Unit) -> Unit,
    onStartListening: () -> Unit,
    onRequestNotifPermission: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var isDaylightTheme by rememberSaveable { mutableStateOf(prefs.getBoolean("daylight_pearl_v12", false)) }
    var baseUrl by rememberSaveable { mutableStateOf(prefs.getString("base_url", "https://tricore-nexus.pages.dev") ?: "https://tricore-nexus.pages.dev") }
    var secret by rememberSaveable { mutableStateOf(prefs.getString("hmac_secret", "") ?: "") }
    var selectedModel by rememberSaveable { mutableStateOf("auto") }
    var selectedGemIdx by rememberSaveable { mutableIntStateOf(0) }
    var incognito by rememberSaveable { mutableStateOf(false) }
    var requestPdfR2 by rememberSaveable { mutableStateOf(false) }
    var handsFreeLive by rememberSaveable { mutableStateOf(true) }
    var autoReadChatTts by rememberSaveable { mutableStateOf(prefs.getBoolean("tts_auto_read", false)) }
    var preferOnnxTts by rememberSaveable { mutableStateOf(prefs.getBoolean("tts_prefer_onnx", true)) }
    var ttsRate by rememberSaveable { mutableFloatStateOf(prefs.getFloat("tts_speech_rate", 1.04f)) }
    var ttsPitch by rememberSaveable { mutableFloatStateOf(prefs.getFloat("tts_speech_pitch", 1.00f)) }
    var proactivePushEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean("proactive_push_enabled", true)) }

    var onnxInstalled by remember { mutableStateOf(voiceEngine?.isOnnxModelInstalled() == true) }
    var onnxDownloadPct by remember { mutableIntStateOf(0) }
    var onnxDownloadStatus by remember { mutableStateOf("") }
    var isDownloadingOnnx by remember { mutableStateOf(false) }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var showGemsInDrawer by rememberSaveable { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    var showPlusSheet by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(secret.isBlank()) }
    var showMemoryExplorer by rememberSaveable { mutableStateOf(false) }
    var vaultInitialTab by rememberSaveable { mutableIntStateOf(0) }
    var showLiveOverlay by rememberSaveable { mutableStateOf(false) }
    var expandFocusCoachCard by rememberSaveable { mutableStateOf(true) }
    var modifyMenuTurnId by remember { mutableStateOf<String?>(null) }
    var canvasPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var forceExpandCanopy by rememberSaveable { mutableStateOf(false) }

    var pinDialogDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
    var vaultSnapshot by remember { mutableStateOf<VaultSnapshot?>(null) }
    var wikiGraphPayload by remember { mutableStateOf<WikiGraphPayloadUi?>(null) }
    var coachPulse by remember { mutableStateOf<ProactiveCoachPulse?>(null) }
    var isLoadingVault by remember { mutableStateOf(false) }
    var vaultSearchQuery by rememberSaveable { mutableStateOf("") }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var input by rememberSaveable { mutableStateOf("") }
    var pendingSttAlternatives by remember { mutableStateOf<List<String>>(emptyList()) }
    var isSending by remember { mutableStateOf(false) }
    var isReadingExternalLinks by remember { mutableStateOf(false) }
    var isCopyingAttachment by remember { mutableStateOf(false) }
    var uploadJob by remember { mutableStateOf<Job?>(null) }
    var pendingAttachment by remember { mutableStateOf<SynapseAttachment?>(null) }
    var vaultSummaryText by remember { mutableStateOf("Ketuk Muat Status untuk melihat sisa kuota & memori vektor 3-lapis.") }
    var toastMsg by remember { mutableStateOf("") }

    var threads by remember { mutableStateOf(listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList()))) }
    var activeThreadId by rememberSaveable { mutableStateOf("th_init") }
    var threadsLoaded by remember { mutableStateOf(false) }

    var stashedDeletedThread by remember { mutableStateOf<SynapseChatThread?>(null) }
    var undoDeadlineElapsedMs by rememberSaveable { mutableLongStateOf(0L) }
    var undoRemainingDecisec by rememberSaveable { mutableIntStateOf(0) }

    val activeThread = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
    val listState = rememberLazyListState()
    val liveComposerLinks = remember(input) { SynapseClientLinkPrefetcher.detectUrlsInText(input) }

    val isLightStatusBar = isDaylightTheme && !showLiveOverlay
    SideEffect { onSyncStatusBarLight(isLightStatusBar) }

    // Google Gemini-Inspired Adaptive Obsidian & Alabaster Surfaces
    val bgApp = if (isDaylightTheme) Color(0xFFF1F5FC) else Color(0xFF070B12)
    val bgDrawer = if (isDaylightTheme) Color(0xEBEEF3FB) else Color(0xE60D1321)
    val bgGlass = if (isDaylightTheme) Color(0xD8FFFFFF) else Color(0xC4141D30)
    val bgCard = if (isDaylightTheme) Color(0xE0FFFFFF) else Color(0xC9121A2B)
    val bgSubtle = if (isDaylightTheme) Color(0xCCE2E9F6) else Color(0xB81A2438)
    val ink1 = if (isDaylightTheme) Color(0xFF0F172A) else Color(0xFFF4F7FC)
    val ink2 = if (isDaylightTheme) Color(0xFF4E5E78) else Color(0xFF9AA8BE)
    val accent = if (isDaylightTheme) Color(0xFF1A56DB) else Color(0xFF60A5FA)
    val emerald = if (isDaylightTheme) Color(0xFF059669) else Color(0xFF34D399)
    val amber = if (isDaylightTheme) Color(0xFFD97706) else Color(0xFFFBBF24)
    val borderCol = if (isDaylightTheme) Color(0x1A0F172A) else Color(0x2894A3B8)

    fun showToast(msg: String) {
        toastMsg = msg
        scope.launch {
            delay(3800L)
            if (toastMsg == msg) toastMsg = ""
        }
    }

    fun persistThreadsAsync(onlyId: String? = null) {
        val snapshot = threads
        scope.launch { SynapseThreadStore.saveThreadsAsync(context, snapshot, onlyId) }
    }

    fun startFreshConversation() {
        val nId = "th_" + UUID.randomUUID().toString().take(8)
        threads = listOf(SynapseChatThread(nId, "Percakapan Baru", false, emptyList())) + threads
        activeThreadId = nId
        persistThreadsAsync(nId)
        scope.launch { drawerState.close() }
    }

    fun refreshVaultExplorer() {
        if (secret.isBlank()) {
            showSettings = true
            return
        }
        isLoadingVault = true
        scope.launch {
            val snapJob = launch {
                cloud.fetchVaultSnapshot(baseUrl, secret)
                    .onSuccess { snap ->
                        vaultSnapshot = snap
                        vaultSummaryText = snap.summaryLine
                        if (snap.proactiveCoach != null) coachPulse = snap.proactiveCoach
                    }
                    .onFailure { e -> showToast(e.message ?: "Gagal memuat brankas memori") }
            }
            val graphJob = launch {
                cloud.fetchWikiGraph(baseUrl, secret)
                    .onSuccess { g -> wikiGraphPayload = g }
            }
            snapJob.join()
            graphJob.join()
            isLoadingVault = false
        }
    }

    LaunchedEffect(Unit) {
        val loaded = SynapseThreadStore.loadThreadsAsync(context, prefs)
        threads = loaded
        if (loaded.none { it.id == activeThreadId }) {
            activeThreadId = loaded.first().id
        }
        threadsLoaded = true
    }

    LaunchedEffect(secret, baseUrl) {
        if (secret.isNotBlank()) {
            launch { cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).onSuccess { coachPulse = it } }
            launch { cloud.fetchWikiGraph(baseUrl, secret).onSuccess { wikiGraphPayload = it } }
        }
    }

    LaunchedEffect(undoDeadlineElapsedMs) {
        if (undoDeadlineElapsedMs <= 0L) {
            undoRemainingDecisec = 0
            return@LaunchedEffect
        }
        while (true) {
            val leftMs = undoDeadlineElapsedMs - SystemClock.elapsedRealtime()
            if (leftMs <= 0L) {
                undoRemainingDecisec = 0
                undoDeadlineElapsedMs = 0L
                stashedDeletedThread = null
                break
            }
            undoRemainingDecisec = ((leftMs + 99L) / 100L).toInt()
            delay(100L)
        }
    }

    fun startAttachmentUpload(uri: Uri) {
        uploadJob?.cancel()
        uploadJob = scope.launch {
            isCopyingAttachment = true
            try {
                pendingAttachment = cloud.copyAndPrepareAttachment(uri, baseUrl, secret)
                showToast("Lampiran siap dikirim")
            } catch (_: CancellationException) {
                pendingAttachment = null
                showToast("Unggahan dibatalkan")
            } catch (e: Throwable) {
                pendingAttachment = null
                showToast(e.message ?: "Gagal memproses lampiran")
            } finally {
                isCopyingAttachment = false
                uploadJob = null
            }
        }
    }

    val models = remember {
        listOf(
            "auto" to "Nexus Synapse · Otomatis",
            "claude-haiku-5-5" to "Claude Haiku 5.5",
            "gpt-6-luna" to "GPT-6 Luna",
            "gemini-3.5-flash-lite" to "Gemini 2.5 Lite (\$0)",
            "claude-sonnet-5-5" to "Claude Sonnet 5.5",
            "gpt-6.2-sol" to "GPT-6.2 Sol",
            "council" to "Sidang 3-Cortex"
        )
    }
    val gems = remember {
        listOf(
            "Utama · Holistik" to "",
            "Fokus Kerja" to "Korelasikan jadwal kerja, beban tugas kognitif, dan kesiapan fisiologiku hari ini secara praktis.",
            "Mitra Belajar" to "Bahas secara konseptual, sistematis, dengan analogi jernih dan contoh nyata untuk sesi diskusi belajar.",
            "Arsitek Kode" to "Fokus sebagai arsitek perangkat lunak senior: solusi bersih, efisien, dan teruji.",
            "Riset & Sidang" to "Bedah secara sistematis dengan angka konkret, tabel perbandingan bila relevan, trade-off, dan kesimpulan tegas."
        )
    }

    fun submitPrompt(
        rawQ: String,
        overrideModel: String? = null,
        modality: String = "text",
        skipUserBubble: Boolean = false,
        sttAlternatives: List<String> = emptyList()
    ) {
        val q = rawQ.trim()
        if (q.isEmpty() || isSending || isCopyingAttachment) return
        if (secret.isBlank()) {
            showSettings = true
            showToast("Masukkan kunci Cloud sekali saja.")
            return
        }
        voiceEngine?.stopAll()

        val useModel = SynapseCloudClient.sanitizeClientModelId(overrideModel ?: selectedModel)
        val att = pendingAttachment
        pendingAttachment = null
        val enrichedQ = if (att?.inlineText != null) "[Lampiran ${att.displayName}]:\n${att.inlineText}\n\nPertanyaan: $q" else q
        val detectedInQ = SynapseClientLinkPrefetcher.detectUrlsInText(q)

        val curTh = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
        val priorPairs = curTh.turns.map { it.isUser to it.text }
        val uTurn = SynapseTurn(
            id = "u_" + UUID.randomUUID().toString(),
            isUser = true,
            text = if (att != null) "Lampiran: ${att.displayName}\n$q" else q
        )
        val aId = "a_" + UUID.randomUUID().toString()
        val initialStatus = if (detectedInQ.isNotEmpty()) {
            "Membaca ${detectedInQ.first().label} & menyusun jawaban..."
        } else {
            SynapseCloudClient.friendlyModel(useModel) + " · Menyusun..."
        }
        val aTurn = SynapseTurn(aId, false, "", initialStatus)
        val nextTitle = if (curTh.turns.isEmpty()) q.replace(Regex("https?://\\S+"), "Analisis Link").trim().take(44).ifBlank { "Analisis Link" } else curTh.title
        val nextTurns = if (skipUserBubble) curTh.turns + aTurn else curTh.turns + uTurn + aTurn

        threads = threads.map { if (it.id == curTh.id) it.copy(title = nextTitle, turns = nextTurns) else it }
        persistThreadsAsync(curTh.id)
        isSending = true
        val shouldSpeakLive = showLiveOverlay || modality == "voice" || autoReadChatTts

        scope.launch {
            isReadingExternalLinks = detectedInQ.isNotEmpty()
            val (clientPreviewsArr, detectedBadgesJson) = if (detectedInQ.isNotEmpty()) {
                SynapseClientLinkPrefetcher.prefetchResidentialLinkPreviewsJson(q)
            } else {
                null to ""
            }
            isReadingExternalLinks = false

            val res = runCatching {
                cloud.streamOrAsk3Cortex(
                    baseUrl = baseUrl,
                    secret = secret,
                    question = enrichedQ,
                    model = useModel,
                    gemSystemHint = gems[selectedGemIdx].second,
                    history = priorPairs,
                    incognito = incognito,
                    requestPdfR2 = requestPdfR2,
                    r2Key = att?.r2Key,
                    modality = modality,
                    sttAlternatives = sttAlternatives,
                    clientLinkPreviews = clientPreviewsArr,
                    onStreamDelta = { partialClean ->
                        threads = threads.map { th ->
                            if (th.id == curTh.id) th.copy(turns = th.turns.map { m -> if (m.id == aId) m.copy(text = partialClean) else m }) else th
                        }
                    },
                    onStreamSentence = if (shouldSpeakLive) { sentence, idx ->
                        voiceEngine?.enqueueStreamSentence(aId, sentence, idx, showLiveOverlay || modality == "voice")
                    } else null
                )
            }.getOrElse { SynapseAskResult("Kendala jaringan: ${it.message}", "Offline") }

            val finalLinksJson = res.linksReadJson.ifBlank { detectedBadgesJson }
            threads = threads.map { th ->
                if (th.id == curTh.id) {
                    th.copy(
                        turns = th.turns.map { m ->
                            if (m.id == aId) {
                                m.copy(
                                    text = res.answer,
                                    meta = res.meta,
                                    memoryBadge = res.memoryBadge,
                                    visualBlocksJson = res.visualBlocksJson,
                                    artifactsJson = res.artifactsJson,
                                    androidActionsJson = res.androidActionsJson,
                                    detectedLinksJson = finalLinksJson
                                )
                            } else m
                        }
                    )
                } else th
            }
            persistThreadsAsync(curTh.id)
            isSending = false

            // Refresh constellation graph asynchronously in background when new knowledge was saved
            if (res.memoryBadge.isNotBlank() && secret.isNotBlank()) {
                launch { cloud.fetchWikiGraph(baseUrl, secret).onSuccess { wikiGraphPayload = it } }
            }

            val asksOnboardingFollowUp = res.answer.trimEnd().endsWith("?")
            if (shouldSpeakLive) {
                if (res.streamedSentencesCount > 0) {
                    voiceEngine?.markStreamComplete(aId, res.answer, showLiveOverlay || modality == "voice", asksOnboardingFollowUp)
                } else {
                    voiceEngine?.speakFullTurn(aId, res.answer, showLiveOverlay || modality == "voice", asksOnboardingFollowUp && showLiveOverlay)
                }
            }
        }
    }

    LaunchedEffect(incomingPayload?.nonce, threadsLoaded) {
        if (!threadsLoaded) return@LaunchedEffect
        val p = incomingPayload ?: return@LaunchedEffect
        if (p.startLive) showLiveOverlay = true
        if (p.uri != null) startAttachmentUpload(p.uri)
        if (p.text.isNotBlank()) {
            if (p.autoSubmit && secret.isNotBlank()) {
                submitPrompt(p.text)
            } else {
                input = p.text
            }
        }
        onConsumeIncomingPayload()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            showPlusSheet = false
            startAttachmentUpload(uri)
        }
    }

    SideEffect {
        bindVoiceReceiver { payload ->
            if (showLiveOverlay) {
                submitPrompt(payload.bestTranscript, modality = "voice", sttAlternatives = payload.alternatives)
            } else {
                pendingSttAlternatives = payload.alternatives
                input = if (input.isBlank()) payload.bestTranscript else "$input ${payload.bestTranscript}"
            }
        }
    }

    LaunchedEffect(activeThread.turns.size, threadsLoaded) {
        if (threadsLoaded && activeThread.turns.isNotEmpty()) {
            listState.animateScrollToItem(activeThread.turns.lastIndex)
        }
    }

    fun downloadAndOpenR2Artifact(art: SynapseR2Artifact) {
        showToast("Mengunduh ${art.fileName} dari Brankas R2...")
        scope.launch {
            cloud.downloadR2VaultFileToDownloads(baseUrl, secret, art.r2Key, art.downloadUrl, art.fileName)
                .onSuccess { (savedName, uri) ->
                    showToast("Tersimpan di Unduhan/NexusSynapse: $savedName")
                    runCatching {
                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, art.mimeType.ifBlank { "application/pdf" })
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(viewIntent, "Buka $savedName"))
                    }
                }
                .onFailure { e -> showToast(e.message ?: "Gagal mengunduh berkas R2") }
        }
    }

    val allowDrawerSwipe = !showLiveOverlay && !showMemoryExplorer && !showSettings && canvasPreview == null

    // FULL GOOGLE GEMINI SLIDE-OUT LEFT MODAL NAVIGATION DRAWER
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = allowDrawerSwipe,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = bgDrawer,
                drawerContentColor = ink1,
                modifier = Modifier
                    .width(326.dp)
                    .fillMaxHeight()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .systemBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    // Drawer Search Pill (Gemini Top Search)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .liquidGlassCapsule(isDaylight = isDaylightTheme, elevation = 5.dp)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text("Cari percakapan...", color = ink2, fontSize = 15.5.sp)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = ink1, fontSize = 15.5.sp),
                            cursorBrush = SolidColor(accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    // Prominent "+ Percakapan Baru" Gemini Button (52.dp height)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .liquidGlassCapsule(isDaylight = isDaylightTheme, tint = accent, elevation = 7.dp)
                            .clickable { startFreshConversation() }
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(13.dp)
                    ) {
                        SynapseVectorIcon(SynapseGlyph.PLUS, accent, size = 20.dp)
                        Text(
                            text = "Percakapan baru",
                            color = ink1,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    // Scrollable Middle Area: Constellation, Vault, Gems & Recent Threads
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Shortcut 1: Peta Konstelasi Ilmu 60fps
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        scope.launch { drawerState.close() }
                                        vaultInitialTab = 0
                                        showMemoryExplorer = true
                                        refreshVaultExplorer()
                                    }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    ConstellationGlyphIcon(accent, size = 21.dp)
                                    Text("Peta Konstelasi Ilmu", color = ink1, fontSize = 15.6.sp, fontWeight = FontWeight.SemiBold)
                                }
                                val nodeCnt = wikiGraphPayload?.totalNodes ?: 0
                                if (nodeCnt > 0) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(accent.copy(alpha = 0.16f))
                                            .padding(horizontal = 9.dp, vertical = 3.dp)
                                    ) {
                                        Text("$nodeCnt", color = accent, fontSize = 12.2.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        // Shortcut 2: Brankas Memori & Fisik 83H
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        scope.launch { drawerState.close() }
                                        vaultInitialTab = 1
                                        showMemoryExplorer = true
                                        refreshVaultExplorer()
                                    }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                SynapseVectorIcon(SynapseGlyph.VAULT, emerald, size = 20.dp)
                                Text("Brankas Memori & Fisik", color = ink1, fontSize = 15.6.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // Shortcut 3: Gems / Persona Fokus (Like Gemini's "Gems" drawer item!)
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { showGemsInDrawer = !showGemsInDrawer }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    GeminiGlyphIcon(GeminiGlyph.GEMS_DIAMOND, amber, size = 20.dp)
                                    Column {
                                        Text("Gems · Mode Fokus", color = ink1, fontSize = 15.6.sp, fontWeight = FontWeight.SemiBold)
                                        Text(gems[selectedGemIdx].first, color = accent, fontSize = 12.4.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                GeminiGlyphIcon(GeminiGlyph.CHEVRON_DOWN, ink2, size = 18.dp)
                            }
                        }

                        if (showGemsInDrawer) {
                            itemsIndexed(gems) { gIdx, (gLabel, _) ->
                                val isSel = gIdx == selectedGemIdx
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 24.dp)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isSel) accent.copy(alpha = 0.16f) else Color.Transparent)
                                        .clickable {
                                            selectedGemIdx = gIdx
                                            scope.launch { drawerState.close() }
                                        }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = gLabel,
                                        color = if (isSel) accent else ink1,
                                        fontSize = 14.8.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // Undo Deleted Thread Banner inside Drawer
                        if (stashedDeletedThread != null && undoRemainingDecisec > 0) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(bgSubtle)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Dihapus (${"%.1f".format(Locale.US, undoRemainingDecisec / 10f)} dtk)",
                                        color = ink2,
                                        fontSize = 13.5.sp
                                    )
                                    Text(
                                        text = "Urungkan",
                                        color = accent,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clickable {
                                            stashedDeletedThread?.let { restored ->
                                                threads = listOf(restored) + threads
                                                activeThreadId = restored.id
                                                persistThreadsAsync(restored.id)
                                            }
                                            stashedDeletedThread = null
                                            undoDeadlineElapsedMs = 0L
                                        }
                                    )
                                }
                            }
                        }

                        item {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Terkini",
                                color = ink2,
                                fontSize = 13.2.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                            )
                        }

                        val filteredThreads = threads
                            .filter { searchQuery.isBlank() || it.title.contains(searchQuery, true) }
                            .sortedByDescending { it.pinned }
                            .take(28)

                        items(filteredThreads, key = { "drw_${it.id}" }) { th ->
                            val isActiveTh = th.id == activeThread.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(if (isActiveTh) accent.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable {
                                        activeThreadId = th.id
                                        scope.launch { drawerState.close() }
                                    }
                                    .padding(horizontal = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    GeminiGlyphIcon(
                                        GeminiGlyph.CHAT_BUBBLE,
                                        if (isActiveTh) accent else ink2,
                                        size = 18.dp
                                    )
                                    Text(
                                        text = th.title,
                                        color = if (isActiveTh) accent else ink1,
                                        fontSize = 15.2.sp,
                                        fontWeight = if (isActiveTh) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                threads = threads.map { if (it.id == th.id) it.copy(pinned = !it.pinned) else it }
                                                persistThreadsAsync(th.id)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        SynapseVectorIcon(
                                            SynapseGlyph.STAR,
                                            if (th.pinned) amber else ink2,
                                            size = 16.dp,
                                            filled = th.pinned
                                        )
                                    }
                                    if (threads.size > 1) {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .clickable {
                                                    stashedDeletedThread = th
                                                    undoDeadlineElapsedMs = SystemClock.elapsedRealtime() + 4500L
                                                    val rem = threads.filterNot { it.id == th.id }
                                                    threads = rem
                                                    if (activeThreadId == th.id) activeThreadId = rem.first().id
                                                    persistThreadsAsync()
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            SynapseVectorIcon(SynapseGlyph.CLOSE, ink2, size = 15.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Sticky Bottom Footer (Theme & Settings/Voice Studio — Gemini Style)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 6.dp)
                            .padding(vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clickable {
                                    isDaylightTheme = !isDaylightTheme
                                    prefs.edit().putBoolean("daylight_pearl_v12", isDaylightTheme).apply()
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            SynapseVectorIcon(
                                if (isDaylightTheme) SynapseGlyph.MOON else SynapseGlyph.SUN,
                                ink1,
                                size = 20.dp
                            )
                            Text(
                                text = if (isDaylightTheme) "Tema: Terang Alabaster" else "Tema: Gelap Obsidian",
                                color = ink1,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .clickable {
                                    scope.launch { drawerState.close() }
                                    onnxInstalled = voiceEngine?.isOnnxModelInstalled() == true
                                    showSettings = true
                                    scope.launch { vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret) }
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            SynapseVectorIcon(SynapseGlyph.SETTINGS, accent, size = 20.dp)
                            Column {
                                Text(
                                    text = "Setelan & Studio Suara",
                                    color = ink1,
                                    fontSize = 15.2.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = voiceEngine?.activeEngineBadge() ?: "TTS Lokal \$0",
                                    color = emerald,
                                    fontSize = 12.2.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize().background(bgApp).imePadding()) {
            LiquidGlassAmbientBackdrop(isDaylightTheme = isDaylightTheme)
            LiquidTopDownHeroStage(
                bgColor = bgApp,
                compact = activeThread.turns.isNotEmpty() && !forceExpandCanopy,
                isActiveEnergy = isSending || voiceState == "LISTENING" || voiceState == "SPEAKING",
                liveAmplitude01 = voiceAmplitude01,
                isLightStatusBar = isLightStatusBar,
                expandedHeight = 290.dp,
                compactHeight = 68.dp,
                onClickCompact = { forceExpandCanopy = !forceExpandCanopy }
            )

            Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
                // 1. SPACIOUS GOOGLE GEMINI TOP HEADER (44.dp Buttons + 16.sp Model Switcher)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconCircleButton(bgGlass, borderCol, diameter = 44.dp, onClick = {
                        scope.launch {
                            if (drawerState.isClosed) drawerState.open() else drawerState.close()
                        }
                    }) {
                        SynapseVectorIcon(SynapseGlyph.MENU, ink1, size = 21.dp)
                    }

                    // Center Gemini Title + Model Selector Dropdown
                    Box {
                        Row(
                            modifier = Modifier
                                .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 10.dp)
                                .clickable { showModelMenu = true }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (secret.isNotBlank()) emerald else amber)
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = models.firstOrNull { it.first == selectedModel }?.second ?: "Nexus Synapse",
                                    color = ink1,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                if (selectedGemIdx != 0) {
                                    Text(
                                        text = gems[selectedGemIdx].first,
                                        color = accent,
                                        fontSize = 11.8.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                            GeminiGlyphIcon(GeminiGlyph.CHEVRON_DOWN, ink2, size = 16.dp)
                        }
                        DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                            models.forEach { (id, lbl) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = lbl,
                                            fontSize = 15.2.sp,
                                            fontWeight = if (id == selectedModel) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = { selectedModel = id; showModelMenu = false }
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassIconCircleButton(
                            bgGlass,
                            borderCol,
                            diameter = 44.dp,
                            onClick = {
                                vaultInitialTab = 0
                                showMemoryExplorer = true
                                refreshVaultExplorer()
                            }
                        ) {
                            ConstellationGlyphIcon(accent, size = 21.dp)
                        }
                        GlassIconCircleButton(
                            bgGlass,
                            borderCol,
                            diameter = 44.dp,
                            onClick = { startFreshConversation() }
                        ) {
                            SynapseVectorIcon(SynapseGlyph.PLUS, ink1, size = 21.dp)
                        }
                    }
                }

                // 2. MAIN GEMINI VIEWPORT (Spacious Welcome Stage or Large Readable Chat Stream)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) {
                    if (activeThread.turns.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 22.dp, vertical = 18.dp),
                            horizontalAlignment = Alignment.Start,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Spacer(Modifier.height(24.dp))
                            Text(
                                text = "Halo, Gayuh",
                                style = TextStyle(
                                    brush = Brush.linearGradient(
                                        listOf(Color(0xFF38BDF8), Color(0xFF818CF8), Color(0xFFC084FC))
                                    ),
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Mau atur ritme hari ini, bedah link, atau lanjut ngulik proyek?",
                                color = ink2,
                                fontSize = 21.sp,
                                lineHeight = 29.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(20.dp))

                            // Refractive Liquid Glass Readiness & Daily Context Brief Card
                            val pulse = coachPulse
                            if (pulse != null && !incognito) {
                                val isUnfit = pulse.trendCode.contains("KURANG_FIT", ignoreCase = true)
                                val badgeTone = if (isUnfit) amber else emerald
                                val cleanBadgeLabel = SynapseUiTextFormatter.tidyCardText(pulse.trendBadge.substringBefore("(").trim())
                                    .ifBlank { if (isUnfit) "Butuh Pemulihan" else "Siap Produktif" }
                                val briefParagraphs = remember(pulse.body) { SynapseUiTextFormatter.splitCleanParagraphs(pulse.body) }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 24.dp, tint = badgeTone, elevation = 10.dp)
                                        .clickable { expandFocusCoachCard = !expandFocusCoachCard }
                                        .padding(horizontal = 18.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(badgeTone.copy(alpha = 0.16f))
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.5.dp)
                                                        .clip(CircleShape)
                                                        .background(badgeTone)
                                                )
                                                Text(
                                                    text = "Kesiapan ${pulse.readinessIndex}/100",
                                                    color = badgeTone,
                                                    fontSize = 12.6.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            Text(
                                                text = cleanBadgeLabel,
                                                color = ink1,
                                                fontSize = 14.2.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = if (expandFocusCoachCard) "Ringkas" else "Buka",
                                            color = accent,
                                            fontSize = 13.2.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(start = 8.dp)
                                        )
                                    }
                                    if (expandFocusCoachCard) {
                                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                            briefParagraphs.forEach { para ->
                                                Text(
                                                    text = para,
                                                    color = ink1.copy(alpha = 0.90f),
                                                    fontSize = 14.8.sp,
                                                    lineHeight = 22.6.sp
                                                )
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .liquidGlassCapsule(isDaylight = isDaylightTheme, tint = accent, elevation = 4.dp)
                                                .clickable { submitPrompt(pulse.recommendedPrompt) }
                                                .padding(horizontal = 16.dp, vertical = 9.dp)
                                        ) {
                                            Text("Atur Ritme Hari Ini →", color = accent, fontSize = 13.8.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                            }

                            // Liquid Glass Action Suggestion Cards (Clean 2-line hierarchy, zero mid-word clipping)
                            val suggestionCards = listOf(
                                Triple(
                                    "Atur Ritme Kerja & Rencana Malam",
                                    "Kerja meja di kantor siang, dilanjut olahraga sore atau ngulik proyek AI malam",
                                    "Lihat kondisi tidur dan HRV-ku hari ini, lalu bantu atur ritme kerja meja di kantor sampai sore plus apakah malam nanti enak buat olahraga atau lanjut ngulik proyek AI."
                                ),
                                Triple(
                                    "Peta Konstelasi Ilmu 60fps",
                                    "Jelajahi jaringan Wiki Markdown, taksonomi Garmin & ekspor ZIP Obsidian",
                                    "__OPEN_GRAPH__"
                                ),
                                Triple(
                                    "Korelasi Tidur, HRV & Performa",
                                    "Evaluasi jam tidur WIB, tebing sirkadian & VO2Max Forerunner 965",
                                    "Korelasikan pola jam tidur WIB, HRV, dan beban olahragaku beberapa hari terakhir terhadap energi kerjaku minggu ini."
                                ),
                                Triple(
                                    "Pasang Timer & Agenda Proyek Malam",
                                    "Kartu aksi 1-ketuk langsung ke Jam & Kalender perangkat",
                                    "Pasang timer fokus 45 menit dan jadwalkan sesi ngulik proyek AI malam ini jam 19:30 sampai 21:00 di kalender."
                                )
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                suggestionCards.forEach { (cardTitle, cardSub, promptCmd) ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 7.dp)
                                            .clickable {
                                                if (promptCmd == "__OPEN_GRAPH__") {
                                                    vaultInitialTab = 0
                                                    showMemoryExplorer = true
                                                    refreshVaultExplorer()
                                                } else {
                                                    submitPrompt(promptCmd)
                                                }
                                            }
                                            .padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = cardTitle,
                                                color = ink1,
                                                fontSize = 15.6.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = cardSub,
                                                color = ink2,
                                                fontSize = 13.4.sp,
                                                lineHeight = 19.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .padding(start = 12.dp)
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(accent.copy(alpha = 0.13f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("→", color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds(),
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp),
                            verticalArrangement = Arrangement.spacedBy(24.dp)
                        ) {
                            itemsIndexed(activeThread.turns, key = { _, item -> item.id }) { idx, turn ->
                                if (turn.isUser) {
                                    val userLinks = remember(turn.text) { SynapseClientLinkPrefetcher.detectUrlsInText(turn.text) }
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.End
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .widthIn(max = 338.dp)
                                                .liquidGlassBubble(
                                                    isDaylight = isDaylightTheme,
                                                    shape = RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp),
                                                    tint = accent,
                                                    elevation = 6.dp
                                                )
                                                .padding(horizontal = 18.dp, vertical = 13.dp)
                                        ) {
                                            Text(
                                                text = turn.text.trim(),
                                                color = ink1,
                                                fontSize = 15.8.sp,
                                                lineHeight = 24.2.sp,
                                                letterSpacing = 0.1.sp
                                            )
                                        }
                                        if (userLinks.isNotEmpty()) {
                                            Spacer(Modifier.height(6.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(accent.copy(alpha = 0.14f))
                                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                                            ) {
                                                GeminiGlyphIcon(GeminiGlyph.LINK_GLOBE, accent, size = 14.dp)
                                                Text(
                                                    text = "Link terbaca: ${userLinks.joinToString(", ") { it.label }}",
                                                    color = accent,
                                                    fontSize = 12.6.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    val isThisTurnSpeaking = speakingTurnId == turn.id && voiceState == "SPEAKING"
                                    val r2Artifacts = remember(turn.artifactsJson) {
                                        SynapseCloudClient.parseArtifactsList(turn.artifactsJson)
                                    }
                                    val androidActions = remember(turn.androidActionsJson) {
                                        SynapseAndroidActionsParser.parseActions(turn.androidActionsJson)
                                    }
                                    val readLinks = remember(turn.detectedLinksJson) {
                                        SynapseAndroidActionsParser.parseDetectedLinks(turn.detectedLinksJson)
                                    }

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 2.dp)
                                    ) {
                                        // Gemini Assistant Sparkle Avatar + Larger Telemetry Header
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.weight(1f),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(30.dp)
                                                        .clip(CircleShape)
                                                        .background(accent.copy(alpha = 0.16f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    SynapseVectorIcon(SynapseGlyph.SPARKLE, accent, size = 16.dp, filled = true)
                                                }
                                                Text(
                                                    text = turn.meta.ifBlank { "Nexus Synapse · Multi-Agent" },
                                                    color = ink2,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (turn.memoryBadge.isNotBlank()) {
                                                Row(
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(emerald.copy(alpha = 0.15f))
                                                        .border(1.dp, emerald.copy(alpha = 0.42f), CircleShape)
                                                        .clickable {
                                                            vaultInitialTab = 0
                                                            showMemoryExplorer = true
                                                            refreshVaultExplorer()
                                                        }
                                                        .padding(horizontal = 11.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    ConstellationGlyphIcon(emerald, size = 13.dp)
                                                    Text(
                                                        text = turn.memoryBadge,
                                                        color = emerald,
                                                        fontSize = 12.2.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }

                                        if (readLinks.isNotEmpty()) {
                                            Spacer(Modifier.height(8.dp))
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                items(readLinks) { lnk ->
                                                    Row(
                                                        modifier = Modifier
                                                            .clip(CircleShape)
                                                            .background(bgSubtle)
                                                            .border(1.dp, borderCol, CircleShape)
                                                            .clickable {
                                                                runCatching {
                                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(lnk.url)))
                                                                }
                                                            }
                                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        GeminiGlyphIcon(GeminiGlyph.LINK_GLOBE, accent, size = 14.dp)
                                                        Text(
                                                            text = lnk.label.take(38),
                                                            color = ink1,
                                                            fontSize = 12.8.sp,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Spacer(Modifier.height(12.dp))

                                        if (turn.text.isBlank()) {
                                            Text(
                                                text = if (isReadingExternalLinks) "Mengekstrak isi link & menyusun sintesis..." else "Menyusun jawaban...",
                                                color = ink2,
                                                fontSize = 16.sp
                                            )
                                        } else {
                                            RichMarkdownAndVisualContent(
                                                rawMarkdown = SynapseUiTextFormatter.tidyMarkdownProse(turn.text),
                                                visualBlocksJson = turn.visualBlocksJson,
                                                ink1 = ink1,
                                                ink2 = ink2,
                                                accent = accent,
                                                bgCard = bgCard,
                                                bgSubtle = bgSubtle,
                                                borderCol = borderCol,
                                                onOpenCanvas = { lang, code -> canvasPreview = lang to code },
                                                onCopyText = { txt, msg ->
                                                    clipboard.setText(AnnotatedString(txt))
                                                    showToast(msg)
                                                }
                                            )
                                        }

                                        // 1-Tap Native Android Action Intent Cards (Alarm, Timer, Calendar)
                                        SynapseAndroidActionCardsSection(
                                            actions = androidActions,
                                            bgCard = bgCard,
                                            ink1 = ink1,
                                            ink2 = ink2,
                                            accent = accent,
                                            emerald = emerald,
                                            amber = amber,
                                            borderCol = borderCol,
                                            onTriggerAction = { act ->
                                                SynapseAndroidActionsParser.executeNativeAndroidAction(context, act) { msg ->
                                                    showToast(msg)
                                                }
                                            }
                                        )

                                        // 1-Tap Direct R2 Vault Artifact Download Pills
                                        if (r2Artifacts.isNotEmpty()) {
                                            Spacer(Modifier.height(12.dp))
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                items(r2Artifacts) { art ->
                                                    Row(
                                                        modifier = Modifier
                                                            .clip(CircleShape)
                                                            .background(accent.copy(alpha = 0.16f))
                                                            .border(1.dp, accent.copy(alpha = 0.45f), CircleShape)
                                                            .clickable { downloadAndOpenR2Artifact(art) }
                                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                                                    ) {
                                                        SynapseVectorIcon(SynapseGlyph.DOWNLOAD, accent, size = 15.dp)
                                                        Text(
                                                            text = "Unduh R2: ${art.fileName} (${art.sizeKb} KB)",
                                                            color = accent,
                                                            fontSize = 13.4.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        // Larger Gemini-Scale Action Row Below AI Response (40.dp touch targets, 13.5.sp text)
                                        if (turn.text.isNotBlank()) {
                                            Spacer(Modifier.height(14.dp))
                                            val prevUserQ = activeThread.turns.take(idx).lastOrNull { it.isUser }?.text.orEmpty()

                                            LazyRow(
                                                contentPadding = PaddingValues(end = 18.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                item {
                                                    VectorActionChip(
                                                        glyph = if (isThisTurnSpeaking) SynapseGlyph.STOP_AUDIO else SynapseGlyph.PLAY_AUDIO,
                                                        label = if (isThisTurnSpeaking) "Hentikan" else "Dengarkan",
                                                        textColor = if (isThisTurnSpeaking) emerald else ink1,
                                                        bgColor = if (isThisTurnSpeaking) emerald.copy(alpha = 0.18f) else bgSubtle,
                                                        bold = isThisTurnSpeaking
                                                    ) {
                                                        if (isThisTurnSpeaking) voiceEngine?.stopAll()
                                                        else voiceEngine?.speakFullTurn(turn.id, turn.text, false)
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.COPY, "Salin", ink1, bgSubtle) {
                                                        clipboard.setText(AnnotatedString(SynapseMarkdownAst.stripMarkdownPlain(turn.text)))
                                                        showToast("Jawaban disalin")
                                                    }
                                                }
                                                item {
                                                    Box {
                                                        VectorActionChip(SynapseGlyph.REFRESH, "Ubah Gaya", ink1, bgSubtle) {
                                                            modifyMenuTurnId = turn.id
                                                        }
                                                        DropdownMenu(expanded = modifyMenuTurnId == turn.id, onDismissRequest = { modifyMenuTurnId = null }) {
                                                            listOf(
                                                                "Lebih Ringkas" to "Ringkas jawaban di atas menjadi poin-poin inti yang padat.",
                                                                "Lebih Mendalam" to "Perdalam jawaban di atas dengan contoh, tabel, atau angka konkret.",
                                                                "Lebih Santai" to "Tulis ulang jawaban di atas dengan bahasa santai dan hangat.",
                                                                "Format Eksekutif" to "Tulis ulang jawaban di atas dengan gaya laporan eksekutif."
                                                            ).forEach { (lbl, instr) ->
                                                                DropdownMenuItem(
                                                                    text = { Text(lbl, fontSize = 15.sp) },
                                                                    onClick = { modifyMenuTurnId = null; submitPrompt(instr) }
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                if (prevUserQ.isNotBlank()) {
                                                    item {
                                                        VectorActionChip(SynapseGlyph.SPARKLE, "Sonnet 5.5", accent, accent.copy(alpha = 0.14f), bold = true) {
                                                            submitPrompt(prevUserQ, "claude-sonnet-5-5", skipUserBubble = true)
                                                        }
                                                    }
                                                    item {
                                                        VectorActionChip(SynapseGlyph.COUNCIL, "Sidang 3-Cortex", accent, accent.copy(alpha = 0.14f), bold = true) {
                                                            submitPrompt(prevUserQ, "council", skipUserBubble = true)
                                                        }
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.PIN, "Pin Memori", ink2, bgSubtle) {
                                                        pinDialogDraft = "GLOBAL" to SynapseAiCleaner.extractPinFact(turn.text)
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.PDF_DOC, "PDF", ink2, bgSubtle) {
                                                        scope.launch {
                                                            SynapsePdfExporter.exportTurnToPdfDownloads(context, activeThread.title, turn.text, turn.meta)
                                                                .onSuccess { fName -> showToast("Tersimpan di Unduhan: $fName") }
                                                                .onFailure { e -> showToast("Gagal ekspor PDF: ${e.message}") }
                                                        }
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.CANVAS_WIN, "Canvas", ink2, bgSubtle) {
                                                        canvasPreview = "md" to turn.text
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (toastMsg.isNotBlank()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(ink1)
                                .padding(horizontal = 18.dp, vertical = 9.dp)
                        ) {
                            Text(toastMsg, color = bgApp, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Gemini "+" Tools & Attachment Sheet
                AnimatedVisibility(visible = showPlusSheet) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 26.dp, elevation = 12.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { filePickerLauncher.launch("image/*") },
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Gambar / Foto", fontSize = 14.sp)
                            }
                            OutlinedButton(
                                onClick = { filePickerLauncher.launch("*/*") },
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("File / PDF / Kode", fontSize = 14.sp)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    requestPdfR2 = !requestPdfR2
                                    showToast(if (requestPdfR2) "Sintesis Laporan PDF Brankas R2 aktif" else "Sintesis PDF R2 dimatikan")
                                },
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text(
                                    text = if (requestPdfR2) "Laporan PDF R2: ON" else "Laporan PDF R2: OFF",
                                    fontSize = 13.8.sp,
                                    color = if (requestPdfR2) emerald else ink1
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    showPlusSheet = false
                                    vaultInitialTab = 0
                                    showMemoryExplorer = true
                                    refreshVaultExplorer()
                                },
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Peta Ilmu 60fps", fontSize = 14.sp)
                            }
                        }
                    }
                }

                // 3. LARGE GOOGLE GEMINI BOTTOM CAPSULE COMPOSER (17.sp Input + 46.dp Touch Buttons!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 30.dp, elevation = 14.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isCopyingAttachment) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(bgSubtle)
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Menyiapkan lampiran ke Brankas R2...", color = ink2, fontSize = 13.8.sp)
                            Text(
                                text = "Batal",
                                color = Color(0xFFE11D48),
                                fontSize = 13.8.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { uploadJob?.cancel() }
                            )
                        }
                    } else if (pendingAttachment != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(accent.copy(alpha = 0.14f))
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = pendingAttachment?.displayName.orEmpty(),
                                color = accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .padding(start = 10.dp)
                                    .clickable { pendingAttachment = null }
                            ) {
                                SynapseVectorIcon(SynapseGlyph.CLOSE, ink2, size = 16.dp)
                            }
                        }
                    }

                    // Live Link Reader Indicator inside Composer whenever a URL is pasted!
                    if (liveComposerLinks.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(accent.copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GeminiGlyphIcon(GeminiGlyph.LINK_GLOBE, accent, size = 16.dp)
                            Text(
                                text = "Siap membaca ${liveComposerLinks.first().label} otomatis",
                                color = accent,
                                fontSize = 13.2.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp)
                    ) {
                        if (input.isEmpty()) {
                            Text(
                                text = "Minta Nexus Synapse atau tempel link...",
                                color = ink2,
                                fontSize = 16.8.sp
                            )
                        }
                        BasicTextField(
                            value = input,
                            onValueChange = { input = it },
                            textStyle = TextStyle(color = ink1, fontSize = 17.sp, lineHeight = 24.sp),
                            cursorBrush = SolidColor(accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                val q = input
                                val alts = pendingSttAlternatives
                                input = ""
                                pendingSttAlternatives = emptyList()
                                submitPrompt(q, sttAlternatives = alts)
                            }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 32.dp, max = 136.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(bgSubtle)
                                    .clickable { showPlusSheet = !showPlusSheet },
                                contentAlignment = Alignment.Center
                            ) {
                                SynapseVectorIcon(SynapseGlyph.PLUS, ink1, size = 21.dp)
                            }

                            val memColor = if (incognito) amber else emerald
                            Row(
                                modifier = Modifier
                                    .height(40.dp)
                                    .clip(CircleShape)
                                    .background(memColor.copy(alpha = 0.15f))
                                    .border(1.dp, memColor.copy(alpha = 0.40f), CircleShape)
                                    .clickable {
                                        incognito = !incognito
                                        showToast(
                                            if (incognito) "Mode Tanpa Memori aktif"
                                            else "Memori Hibrida 3-Lapis aktif kembali"
                                        )
                                    }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                SynapseVectorIcon(
                                    if (incognito) SynapseGlyph.SHIELD_INCOG else SynapseGlyph.SHIELD_MEM,
                                    memColor,
                                    size = 16.dp
                                )
                                Text(
                                    text = if (incognito) "Incognito" else "Memori",
                                    color = memColor,
                                    fontSize = 13.6.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(if (voiceState == "LISTENING") accent.copy(alpha = 0.24f) else bgSubtle)
                                    .clickable { onStartListening() },
                                contentAlignment = Alignment.Center
                            ) {
                                SynapseVectorIcon(
                                    SynapseGlyph.MIC,
                                    if (voiceState == "LISTENING") accent else ink1,
                                    size = 21.dp
                                )
                            }

                            if (input.isNotBlank() || pendingAttachment != null) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .clickable(enabled = !isSending && !isCopyingAttachment) {
                                            val q = input.ifBlank { "Analisis lampiran ini." }
                                            val alts = pendingSttAlternatives
                                            input = ""
                                            pendingSttAlternatives = emptyList()
                                            submitPrompt(q, sttAlternatives = alts)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    SynapseVectorIcon(SynapseGlyph.SEND_UP, Color.White, size = 20.dp)
                                }
                            } else {
                                // Large Gemini Live Voice Pill (46.dp height)
                                Row(
                                    modifier = Modifier
                                        .height(46.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF0A0F1D))
                                        .border(
                                            1.2.dp,
                                            Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFFF97316), Color(0xFF8B5CF6))),
                                            CircleShape
                                        )
                                        .clickable {
                                            showLiveOverlay = true
                                            onStartListening()
                                        }
                                        .padding(start = 8.dp, end = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PrismaticThinFilmBubbleCanvas(
                                        voiceState = voiceState,
                                        amplitude01 = voiceAmplitude01,
                                        diameter = 30.dp,
                                        miniMode = true
                                    )
                                    Text("Live", color = Color.White, fontSize = 14.8.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // 4. FULL-SCREEN 60FPS PRISMATIC VOICE STAGE (SYNAPSE LIVE)
            if (showLiveOverlay) {
                val lastAssistantText = activeThread.turns.lastOrNull { !it.isUser }?.text
                    ?.let { SynapseMarkdownAst.stripMarkdownPlain(it) }
                    .orEmpty()
                val waitingForOnboardingReply = lastAssistantText.trimEnd().endsWith("?") && voiceState == "LISTENING"

                Box(modifier = Modifier.fillMaxSize().background(Color(0xFF05070C))) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .systemBarsPadding()
                            .padding(horizontal = 22.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Synapse Live · Multi-Agent", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(
                                    text = voiceEngine?.activeEngineBadge() ?: "TTS Neural Lokal (\$0)",
                                    color = Color(0xFF34D399),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFF11192B))
                                    .border(1.dp, Color(0x3338BDF8), CircleShape)
                                    .clickable {
                                        handsFreeLive = !handsFreeLive
                                        voiceEngine?.continuousHandsFree = handsFreeLive
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (handsFreeLive) "Hands-Free: ON" else "Hands-Free: OFF",
                                    color = if (handsFreeLive) Color(0xFF7DD3FC) else Color(0xFF94A3B8),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .padding(vertical = 8.dp)
                                .clickable { onStartListening() }
                        ) {
                            PrismaticThinFilmBubbleCanvas(
                                voiceState = voiceState,
                                amplitude01 = voiceAmplitude01,
                                diameter = 240.dp,
                                miniMode = false
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = when {
                                    waitingForOnboardingReply -> "Mendengarkan jawaban konteks hidupmu (otomatis disimpan)..."
                                    voiceState == "LISTENING" -> "Mendengarkan... silakan bicara santai"
                                    voiceState == "THINKING" || isSending -> "Multi-Agent sedang menyusun jawaban utuh..."
                                    voiceState == "SPEAKING" -> "Berbicara (ketuk gelembung atau Sela untuk memotong)"
                                    else -> "Ketuk gelembung prismatik atau Bicara untuk ngobrol"
                                },
                                color = if (waitingForOnboardingReply) Color(0xFF34D399) else Color(0xFF7DD3FC),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(10.dp))

                            if (partialCaption.isNotBlank() && (voiceState == "LISTENING" || voiceState == "THINKING")) {
                                Text(
                                    text = "\"$partialCaption\"",
                                    color = Color(0xFFF1F5F9),
                                    fontSize = 17.sp,
                                    lineHeight = 24.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                            }

                            if (lastAssistantText.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color(0xFF0C1220))
                                        .border(1.dp, Color(0x2494A3B8), RoundedCornerShape(20.dp))
                                        .verticalScroll(rememberScrollState())
                                        .padding(16.dp)
                                ) {
                                    Text(
                                        text = lastAssistantText,
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 16.sp,
                                        lineHeight = 24.sp
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = { onStartListening() },
                                modifier = Modifier.weight(1f).height(52.dp)
                            ) {
                                Text(if (voiceState == "SPEAKING") "Sela & Bicara" else "Bicara", fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { voiceEngine?.stopAll() },
                                modifier = Modifier.weight(1f).height(52.dp)
                            ) {
                                Text("Jeda", fontSize = 15.5.sp, color = Color.White)
                            }
                            OutlinedButton(
                                onClick = {
                                    voiceEngine?.stopAll()
                                    showLiveOverlay = false
                                },
                                modifier = Modifier.weight(1f).height(52.dp)
                            ) {
                                Text("Tutup", fontSize = 15.5.sp, color = Color(0xFFFB7185))
                            }
                        }
                    }
                }
            }

            // 5. CANVAS ARTIFACT PREVIEW
            if (canvasPreview != null) {
                val (lang, code) = canvasPreview!!
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgApp)
                        .systemBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Nexus Canvas (${lang.uppercase(Locale.US)})", color = ink1, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(code))
                                showToast("Isi Canvas disalin")
                            }) { Text("Salin", fontSize = 14.sp) }
                            Button(onClick = { canvasPreview = null }) { Text("Tutup", fontSize = 14.sp) }
                        }
                    }
                    if (lang.equals("html", true) || lang.equals("svg", true)) {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = false
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                                    }
                                    loadDataWithBaseURL(null, code, "text/html", "UTF-8", null)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(bgCard)
                                .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(18.dp)
                        ) {
                            RichMarkdownAndVisualContent(
                                rawMarkdown = code,
                                visualBlocksJson = "",
                                ink1 = ink1,
                                ink2 = ink2,
                                accent = accent,
                                bgCard = bgCard,
                                bgSubtle = bgSubtle,
                                borderCol = borderCol,
                                onOpenCanvas = { _, _ -> },
                                onCopyText = { txt, msg ->
                                    clipboard.setText(AnnotatedString(txt))
                                    showToast(msg)
                                }
                            )
                        }
                    }
                }
            }

            // 6. PIN MEMORY DIALOG
            if (pinDialogDraft != null) {
                var scopeSel by remember(pinDialogDraft) { mutableStateOf(pinDialogDraft!!.first) }
                var factText by remember(pinDialogDraft) { mutableStateOf(pinDialogDraft!!.second) }
                val scopes = listOf("GLOBAL", "BIOLAB", "SYSTEM_ARCH", "FINANCE", "CONTENT")
                AlertDialog(
                    onDismissRequest = { pinDialogDraft = null },
                    title = { Text("Sematkan ke Memori Vektor Global") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(scopes) { sc ->
                                    val sel = sc == scopeSel
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (sel) accent.copy(alpha = 0.16f) else bgSubtle)
                                            .border(1.dp, if (sel) accent else borderCol, CircleShape)
                                            .clickable { scopeSel = sc }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text(sc, color = if (sel) accent else ink2, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = factText,
                                onValueChange = { factText = it },
                                label = { Text("Fakta yang dikunci lintas semua agen") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pinDialogDraft = null }) { Text("Batal") }
                    },
                    confirmButton = {
                        Button(onClick = {
                            val toSave = factText.trim()
                            val targetScope = scopeSel
                            pinDialogDraft = null
                            scope.launch {
                                val ok = cloud.addOrPinHabit(baseUrl, secret, targetScope, toSave, pinned = true)
                                showToast(if (ok) "Tersimpan di Memori Global ($targetScope)" else "Gagal menyimpan memori")
                            }
                        }) {
                            Text("Simpan Global")
                        }
                    }
                )
            }

            // 7. 4-TAB KNOWLEDGE CONSTELLATION GRAPH 60FPS & HYBRID VAULT EXPLORER
            if (showMemoryExplorer) {
                ThreeLayerVaultExplorerSheet(
                    initialTab = vaultInitialTab,
                    snapshot = vaultSnapshot,
                    wikiGraph = wikiGraphPayload,
                    isDaylightTheme = isDaylightTheme,
                    isLoading = isLoadingVault,
                    searchQuery = vaultSearchQuery,
                    onSearchChange = { vaultSearchQuery = it },
                    bgApp = bgApp,
                    bgCard = bgCard,
                    bgSubtle = bgSubtle,
                    ink1 = ink1,
                    ink2 = ink2,
                    accent = accent,
                    emerald = emerald,
                    amber = amber,
                    borderCol = borderCol,
                    onClose = { showMemoryExplorer = false },
                    onRefresh = { refreshVaultExplorer() },
                    onAddMemory = { domain, fact -> pinDialogDraft = domain to fact },
                    onConsolidate = {
                        isLoadingVault = true
                        scope.launch {
                            val msg = cloud.consolidateVault(baseUrl, secret)
                            showToast(msg)
                            refreshVaultExplorer()
                        }
                    },
                    onTogglePin = { item ->
                        scope.launch {
                            if (cloud.togglePinHabit(baseUrl, secret, item.id, !item.pinned)) refreshVaultExplorer()
                        }
                    },
                    onEditHabit = { item, newFact ->
                        scope.launch {
                            if (cloud.editOrArchiveHabit(baseUrl, secret, item, newCleanFact = newFact, active = true)) {
                                showToast("Memori diperbarui ke v${item.version + 1}")
                                refreshVaultExplorer()
                            }
                        }
                    },
                    onDeleteHabit = { item ->
                        scope.launch {
                            if (cloud.editOrArchiveHabit(baseUrl, secret, item, active = false)) {
                                showToast("Memori dihapus")
                                refreshVaultExplorer()
                            }
                        }
                    },
                    onArchiveVector = { vec ->
                        scope.launch {
                            if (cloud.editOrArchiveVaultItem(baseUrl, secret, vec.id, isActive = false)) {
                                showToast("Vektor diarsipkan")
                                refreshVaultExplorer()
                            }
                        }
                    },
                    onDownloadR2Artifact = { art -> downloadAndOpenR2Artifact(art) },
                    onCompileNewWikiTopic = { topic, notes ->
                        isLoadingVault = true
                        showToast("Mengompilasi halaman Wiki & merajut Wikilinks...")
                        scope.launch {
                            cloud.compileWikiTopic(baseUrl, secret, topic, notes)
                                .onSuccess { g ->
                                    wikiGraphPayload = g
                                    showToast("Halaman [[$topic]] terhubung ke Peta Konstelasi!")
                                }
                                .onFailure { e -> showToast(e.message ?: "Gagal kompilasi Wiki") }
                            isLoadingVault = false
                        }
                    },
                    onSaveEditedWikiMarkdown = { node, newMd ->
                        isLoadingVault = true
                        scope.launch {
                            cloud.saveWikiMarkdown(baseUrl, secret, node, newMd)
                                .onSuccess { g ->
                                    wikiGraphPayload = g
                                    showToast("Halaman [[${node.title}]] & tautan diperbarui!")
                                }
                                .onFailure { e -> showToast(e.message ?: "Gagal menyimpan Markdown") }
                            isLoadingVault = false
                        }
                    },
                    onExportObsidianZip = { g ->
                        showToast("Mengekspor paket ZIP Vault Obsidian...")
                        scope.launch {
                            SynapseWikiGraphParser.exportObsidianVaultZip(context, g)
                                .onSuccess { (zipName, uri) ->
                                    showToast("Tersimpan di Unduhan/NexusSynapse: $zipName")
                                    runCatching {
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/zip"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(shareIntent, "Bagikan / Buka $zipName"))
                                    }
                                }
                                .onFailure { e -> showToast(e.message ?: "Gagal ekspor ZIP Obsidian") }
                        }
                    },
                    onSpeakWikiText = { id, mdText ->
                        voiceEngine?.speakFullTurn(id, mdText, false)
                    },
                    onAskChatAboutTopic = { promptText ->
                        showMemoryExplorer = false
                        submitPrompt(promptText)
                    },
                    onOpenCanvas = { lang, code -> canvasPreview = lang to code },
                    onCopyText = { txt, msg ->
                        clipboard.setText(AnnotatedString(txt))
                        showToast(msg)
                    }
                )
            }

            // 8. FULL-SCREEN SETTINGS & REPAIRED SHERPA-ONNX LOCAL NEURAL TTS STUDIO ($0)
            if (showSettings) {
                val sysVoices = remember(showSettings) { voiceEngine?.listOfflineIndonesianVoices().orEmpty() }
                var selectedSysVoice by remember { mutableStateOf(prefs.getString("tts_sys_voice_id", "").orEmpty()) }
                val needsOnnxRepair = voiceEngine?.onnxNeedsRepair == true
                val isTestingAudio = speakingTurnId == "tts_test" && voiceState == "SPEAKING"

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgApp)
                        .systemBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(15.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Nexus Synapse v1.3.1", color = ink1, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = "Liquid Glass UI · Humanizer Indonesia · Local ONNX TTS · 60fps Wiki Graph · Backend v1.8.2",
                                color = ink2,
                                fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            modifier = Modifier.height(46.dp),
                            onClick = {
                                prefs.edit()
                                    .putString("base_url", baseUrl.trim())
                                    .putString("hmac_secret", secret.trim())
                                    .putBoolean("tts_prefer_onnx", preferOnnxTts)
                                    .putBoolean("tts_auto_read", autoReadChatTts)
                                    .putFloat("tts_speech_rate", ttsRate)
                                    .putFloat("tts_speech_pitch", ttsPitch)
                                    .putString("tts_sys_voice_id", selectedSysVoice)
                                    .putBoolean("proactive_push_enabled", proactivePushEnabled)
                                    .apply()
                                voiceEngine?.preferOnnxEngine = preferOnnxTts
                                voiceEngine?.speechRate = ttsRate
                                voiceEngine?.speechPitch = ttsPitch
                                if (selectedSysVoice.isNotBlank()) voiceEngine?.selectSystemVoice(selectedSysVoice)
                                SynapseProactiveCoachWorker.scheduleAutonomousCoach(context, proactivePushEnabled)
                                showSettings = false
                                showToast("Konfigurasi tersimpan")
                            }
                        ) {
                            Text("Simpan", fontSize = 14.8.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Section A: Cloud & Wallet Telemetry
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 8.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("KONEKSI CLOUD & TELEMETRI KUOTA", color = accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = { Text("Endpoint TriCore Nexus") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = secret,
                            onValueChange = { secret = it },
                            label = { Text("DEVICE_HMAC_SECRET atau BIOLAB_SYNC_TOKEN") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(vaultSummaryText, fontSize = 13.8.sp, color = emerald, fontWeight = FontWeight.Medium)
                        OutlinedButton(
                            modifier = Modifier.height(46.dp),
                            onClick = {
                                scope.launch {
                                    vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret)
                                    cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).onSuccess { coachPulse = it }
                                }
                            }
                        ) {
                            Text("Uji Koneksi & Muat Status Memori", fontSize = 13.8.sp)
                        }
                    }

                    // Section B: Repaired Dual-Engine Local Neural TTS Studio ($0 / PCM-16 Media Stream)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 8.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("STUDIO TTS NEURAL LOKAL (\$0 / 0 TOKEN API)", color = emerald, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Mesin Aktif: ${voiceEngine?.activeEngineBadge() ?: "Neural Lokal"}",
                            color = ink1,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = onnxLiveDiagnostics,
                            color = if (onnxVerifiedReady) emerald else if (needsOnnxRepair) amber else ink2,
                            fontSize = 13.4.sp,
                            lineHeight = 19.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Prioritaskan Mesin Neural .ONNX Mandiri", color = ink1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("Sherpa-ONNX Piper VITS PCM-16 Media Stream + auto-fallback neural sistem", color = ink2, fontSize = 13.sp)
                            }
                            Switch(
                                checked = preferOnnxTts,
                                onCheckedChange = {
                                    preferOnnxTts = it
                                    voiceEngine?.preferOnnxEngine = it
                                }
                            )
                        }

                        // ONNX Model Pack Installer & 1-Tap Self-Repair Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(bgSubtle)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Text(
                                text = when {
                                    onnxInstalled && onnxVerifiedReady -> "Paket Suara Neural .ONNX Bahasa Indonesia: TERVERIFIKASI AKTIF (PCM-16 22.05 kHz)"
                                    onnxInstalled && needsOnnxRepair -> "Paket .ONNX Lama Perlu Diperbaiki (Tautan Fonem 0-Byte Terdeteksi)"
                                    onnxInstalled -> "Paket .ONNX Terpasang — Memuat & Memverifikasi Fonem..."
                                    else -> "Paket Suara Neural .ONNX Bahasa Indonesia (Piper VITS id_ID · ~64 MB)"
                                },
                                color = if (onnxInstalled && onnxVerifiedReady) emerald else if (needsOnnxRepair) amber else ink1,
                                fontSize = 14.2.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (onnxDownloadStatus.isNotBlank()) {
                                Text(onnxDownloadStatus, color = ink2, fontSize = 13.2.sp)
                            }
                            if (isDownloadingOnnx) {
                                LinearProgressIndicator(
                                    progress = { (onnxDownloadPct / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (!onnxInstalled || needsOnnxRepair) {
                                    Button(
                                        enabled = !isDownloadingOnnx,
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        onClick = {
                                            isDownloadingOnnx = true
                                            onnxDownloadPct = 1
                                            voiceEngine?.downloadIndonesianOnnxModel(
                                                onProgress = { pct, st ->
                                                    onnxDownloadPct = pct
                                                    onnxDownloadStatus = st
                                                },
                                                onDone = { ok, msg ->
                                                    isDownloadingOnnx = false
                                                    onnxInstalled = ok || (voiceEngine?.isOnnxModelInstalled() == true)
                                                    onnxDownloadStatus = msg
                                                    showToast(msg)
                                                }
                                            )
                                        }
                                    ) {
                                        Text(
                                            text = if (needsOnnxRepair) "Perbaiki Paket .ONNX" else "Unduh .ONNX Offline",
                                            fontSize = 13.8.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                } else {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        onClick = {
                                            voiceEngine?.deleteIndonesianOnnxModel()
                                            onnxInstalled = false
                                            onnxDownloadStatus = "Model .onnx dihapus; aktif memakai suara neural offline sistem."
                                        }
                                    ) {
                                        Text("Hapus .ONNX", fontSize = 13.5.sp)
                                    }
                                }

                                Button(
                                    modifier = Modifier.weight(1f).height(46.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isTestingAudio) Color(0xFFE11D48) else emerald
                                    ),
                                    onClick = {
                                        if (isTestingAudio) {
                                            voiceEngine?.stopAll()
                                        } else {
                                            voiceEngine?.speechRate = ttsRate
                                            voiceEngine?.speechPitch = ttsPitch
                                            voiceEngine?.speakFullTurn(
                                                "tts_test",
                                                "Halo Gayuh, suara neural lokal Nexus Synapse sekarang berjalan jernih melalui jalur media PCM enam belas bit tanpa memakan token cloud.",
                                                false
                                            )
                                        }
                                    }
                                ) {
                                    Text(
                                        text = if (isTestingAudio) "Hentikan Uji" else "Uji Suara Lokal",
                                        fontSize = 13.8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        Text("Kecepatan Bicara: ${"%.2f".format(Locale.US, ttsRate)}x", color = ink1, fontSize = 14.2.sp, fontWeight = FontWeight.Medium)
                        Slider(
                            value = ttsRate,
                            onValueChange = { ttsRate = it; voiceEngine?.speechRate = it },
                            valueRange = 0.85f..1.35f
                        )

                        Text("Nada Suara (Pitch Sistem): ${"%.2f".format(Locale.US, ttsPitch)}x", color = ink1, fontSize = 14.2.sp, fontWeight = FontWeight.Medium)
                        Slider(
                            value = ttsPitch,
                            onValueChange = { ttsPitch = it; voiceEngine?.speechPitch = it },
                            valueRange = 0.85f..1.15f
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Bacakan Jawaban Teks Otomatis", color = ink1, fontSize = 15.sp)
                            Switch(checked = autoReadChatTts, onCheckedChange = { autoReadChatTts = it })
                        }

                        if (sysVoices.isNotEmpty()) {
                            Text("Karakter Suara Neural Sistem (${sysVoices.size} tersedia):", color = ink2, fontSize = 13.4.sp)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(sysVoices.take(8)) { sv ->
                                    val sel = sv.id == selectedSysVoice
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (sel) accent.copy(alpha = 0.18f) else bgSubtle)
                                            .border(1.dp, if (sel) accent else borderCol, CircleShape)
                                            .clickable {
                                                selectedSysVoice = sv.id
                                                voiceEngine?.selectSystemVoice(sv.id)
                                            }
                                            .padding(horizontal = 14.dp, vertical = 8.dp)
                                    ) {
                                        Text(sv.label, color = if (sel) accent else ink1, fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            modifier = Modifier.height(46.dp),
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                                }.onFailure { showToast("Menu suara sistem tidak tersedia di perangkat ini") }
                            }
                        ) {
                            Text("Buka Paket Suara Offline Sistem Android", fontSize = 13.5.sp)
                        }
                    }

                    // Section C: Autonomous Morning Focus & Unfit Trend Push Notifications
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 8.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SynapseVectorIcon(SynapseGlyph.BELL, amber, size = 16.dp)
                            Text("NOTIFIKASI OTONOM FOKUS PAGI & TREN FISIOLOGI", color = amber, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Push Notification Fokus Kerja Otonom", color = ink1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("Rekomendasi jendela fokus 08:00 WIB & peringatan saat ada tren kurang fit", color = ink2, fontSize = 13.sp)
                            }
                            Switch(
                                checked = proactivePushEnabled,
                                onCheckedChange = {
                                    proactivePushEnabled = it
                                    if (it) onRequestNotifPermission()
                                    SynapseProactiveCoachWorker.scheduleAutonomousCoach(context, it)
                                }
                            )
                        }
                        OutlinedButton(
                            modifier = Modifier.height(46.dp),
                            onClick = {
                                onRequestNotifPermission()
                                prefs.edit().putString("base_url", baseUrl.trim()).putString("hmac_secret", secret.trim()).apply()
                                SynapseProactiveCoachWorker.triggerImmediateCoachTest(context)
                                showToast("Mengirim uji notifikasi fokus otonom...")
                            }
                        ) {
                            Text("Kirim Uji Push Notification Fokus Sekarang", fontSize = 13.8.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassIconCircleButton(
    bgColor: Color,
    borderColor: Color,
    diameter: androidx.compose.ui.unit.Dp = 44.dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val isDaylight = bgColor.red > 0.5f
    Box(
        modifier = Modifier
            .size(diameter)
            .liquidGlassCapsule(isDaylight = isDaylight, elevation = 8.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun VectorActionChip(
    glyph: SynapseGlyph,
    label: String,
    textColor: Color,
    bgColor: Color,
    bold: Boolean = false,
    onClick: () -> Unit
) {
    val isDaylight = bgColor.red > 0.5f
    Row(
        modifier = Modifier
            .height(40.dp)
            .liquidGlassCapsule(
                isDaylight = isDaylight,
                tint = if (bold) textColor else Color.Unspecified,
                elevation = 4.dp
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        SynapseVectorIcon(glyph, textColor, size = 16.dp, filled = bold)
        Text(
            text = label,
            color = textColor,
            fontSize = 13.6.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun ThreeLayerVaultExplorerSheet(
    initialTab: Int,
    snapshot: VaultSnapshot?,
    wikiGraph: WikiGraphPayloadUi?,
    isDaylightTheme: Boolean,
    isLoading: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    bgApp: Color,
    bgCard: Color,
    bgSubtle: Color,
    ink1: Color,
    ink2: Color,
    accent: Color,
    emerald: Color,
    amber: Color,
    borderCol: Color,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onAddMemory: (String, String) -> Unit,
    onConsolidate: () -> Unit,
    onTogglePin: (VaultHabitItem) -> Unit,
    onEditHabit: (VaultHabitItem, String) -> Unit,
    onDeleteHabit: (VaultHabitItem) -> Unit,
    onArchiveVector: (VaultVectorItem) -> Unit,
    onDownloadR2Artifact: (SynapseR2Artifact) -> Unit,
    onCompileNewWikiTopic: (String, String) -> Unit,
    onSaveEditedWikiMarkdown: (WikiGraphNodeUi, String) -> Unit,
    onExportObsidianZip: (WikiGraphPayloadUi) -> Unit,
    onSpeakWikiText: (String, String) -> Unit,
    onAskChatAboutTopic: (String) -> Unit,
    onOpenCanvas: (String, String) -> Unit,
    onCopyText: (String, String) -> Unit
) {
    var activeTab by rememberSaveable { mutableIntStateOf(initialTab) }
    var editingHabit by remember { mutableStateOf<VaultHabitItem?>(null) }
    var editDraft by remember { mutableStateOf("") }

    val filteredHabits = snapshot?.habits.orEmpty().filter {
        searchQuery.isBlank() || it.cleanFact.contains(searchQuery, true) || it.domainScope.contains(searchQuery, true)
    }
    val filteredEpisodic = snapshot?.episodicVectors.orEmpty().filter {
        searchQuery.isBlank() || it.summary.contains(searchQuery, true) || it.title.contains(searchQuery, true)
    }
    val filteredBiolab = snapshot?.biolabDailyVectors.orEmpty().filter {
        searchQuery.isBlank() || it.summary.contains(searchQuery, true) || it.title.contains(searchQuery, true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgApp)
            .systemBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Peta Konstelasi Ilmu & Brankas Memori", color = ink1, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("60fps Knowledge Graph · Wiki Markdown · Ekspor ZIP Obsidian", color = ink2, fontSize = 12.8.sp)
            }
            Button(onClick = onClose, modifier = Modifier.height(44.dp)) {
                Text("Tutup", fontSize = 14.5.sp)
            }
        }

        if (snapshot != null && activeTab != 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bgCard)
                    .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                    .padding(13.dp)
            ) {
                Text(snapshot.summaryLine, color = emerald, fontSize = 13.2.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        val tabs = listOf(
            "Peta Ilmu (${wikiGraph?.totalNodes ?: "•"})",
            "Profil (${filteredHabits.size})",
            "Belajar (${filteredEpisodic.size})",
            "Fisik (${snapshot?.biolabVectorizedDays ?: filteredBiolab.size}H)"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            tabs.forEachIndexed { idx, tLabel ->
                val sel = activeTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(if (sel) accent.copy(alpha = 0.18f) else bgCard)
                        .border(1.dp, if (sel) accent else borderCol, CircleShape)
                        .clickable { activeTab = idx }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tLabel,
                        color = if (sel) accent else ink2,
                        fontSize = 12.5.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (activeTab != 0) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onAddMemory("GLOBAL", "") }, modifier = Modifier.weight(1f).height(44.dp)) {
                    Text("+ Fakta", fontSize = 13.5.sp)
                }
                OutlinedButton(onClick = onConsolidate, enabled = !isLoading, modifier = Modifier.weight(1f).height(44.dp)) {
                    Text("Konsolidasi", fontSize = 13.5.sp)
                }
                OutlinedButton(onClick = onRefresh, enabled = !isLoading, modifier = Modifier.height(44.dp)) {
                    Text("Segarkan", fontSize = 13.5.sp)
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = {
                Text(
                    if (activeTab == 0) "Filter simpul ilmu, #tag, atau konsep di Peta Konstelasi..."
                    else "Cari jadwal, topik belajar, dokumen R2, atau tanggal kesehatan...",
                    fontSize = 14.sp
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (activeTab == 0) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                KnowledgeConstellation60FpsTab(
                    graph = wikiGraph,
                    isLoading = isLoading,
                    searchQuery = searchQuery,
                    isDaylightTheme = isDaylightTheme,
                    bgCard = bgCard,
                    bgSubtle = bgSubtle,
                    ink1 = ink1,
                    ink2 = ink2,
                    accent = accent,
                    emerald = emerald,
                    borderCol = borderCol,
                    onRefreshGraph = onRefresh,
                    onCompileNewTopic = onCompileNewWikiTopic,
                    onSaveEditedMarkdown = onSaveEditedWikiMarkdown,
                    onExportObsidianZip = onExportObsidianZip,
                    onSpeakWikiText = onSpeakWikiText,
                    onAskChatAboutTopic = onAskChatAboutTopic,
                    onOpenCanvas = onOpenCanvas,
                    onCopyText = onCopyText
                )
            }
        } else if (isLoading && snapshot == null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = accent)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (activeTab) {
                    1 -> {
                        items(filteredHabits, key = { "hab_${it.id}" }) { h ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 18.dp, elevation = 5.dp)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(accent.copy(alpha = 0.14f))
                                                .padding(horizontal = 9.dp, vertical = 3.dp)
                                        ) {
                                            Text(h.domainScope, color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text("v${h.version}", color = emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        if (h.pinned) {
                                            Text("PINNED", color = amber, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text(
                                            text = if (h.pinned) "Lepas Pin" else "Pin",
                                            color = accent,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.clickable { onTogglePin(h) }
                                        )
                                        Text(
                                            text = "Edit",
                                            color = ink2,
                                            fontSize = 13.sp,
                                            modifier = Modifier.clickable {
                                                editingHabit = h
                                                editDraft = h.cleanFact
                                            }
                                        )
                                        Text(
                                            text = "Hapus",
                                            color = Color(0xFFE11D48),
                                            fontSize = 13.sp,
                                            modifier = Modifier.clickable { onDeleteHabit(h) }
                                        )
                                    }
                                }
                                Text(SynapseUiTextFormatter.tidyCardText(h.cleanFact), color = ink1, fontSize = 15.2.sp, lineHeight = 23.2.sp)
                            }
                        }
                    }

                    2 -> {
                        items(filteredEpisodic, key = { "ep_${it.id}" }) { v ->
                            VaultVectorCardItem(
                                v = v,
                                bgCard = bgCard,
                                borderCol = borderCol,
                                ink1 = ink1,
                                ink2 = ink2,
                                accent = accent,
                                allowArchive = true,
                                onArchive = { onArchiveVector(v) },
                                onDownloadR2 = onDownloadR2Artifact
                            )
                        }
                    }

                    else -> {
                        items(filteredBiolab, key = { "bio_${it.id}" }) { v ->
                            VaultVectorCardItem(
                                v = v,
                                bgCard = bgCard,
                                borderCol = borderCol,
                                ink1 = ink1,
                                ink2 = ink2,
                                accent = emerald,
                                allowArchive = false,
                                onArchive = {},
                                onDownloadR2 = onDownloadR2Artifact
                            )
                        }
                    }
                }
            }
        }
    }

    if (editingHabit != null) {
        AlertDialog(
            onDismissRequest = { editingHabit = null },
            title = { Text("Edit Fakta Memori Global") },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = {
                TextButton(onClick = { editingHabit = null }) { Text("Batal") }
            },
            confirmButton = {
                Button(onClick = {
                    val target = editingHabit
                    val txt = editDraft.trim()
                    editingHabit = null
                    if (target != null && txt.isNotBlank()) onEditHabit(target, txt)
                }) {
                    Text("Perbarui Versi")
                }
            }
        )
    }
}

@Composable
private fun VaultVectorCardItem(
    v: VaultVectorItem,
    bgCard: Color,
    borderCol: Color,
    ink1: Color,
    ink2: Color,
    accent: Color,
    allowArchive: Boolean,
    onArchive: () -> Unit,
    onDownloadR2: (SynapseR2Artifact) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(isDaylight = bgCard.red > 0.5f, cornerRadius = 18.dp, elevation = 5.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = v.title,
                color = ink1,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (allowArchive) {
                Text(
                    text = "Arsipkan",
                    color = Color(0xFFE11D48),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 10.dp).clickable(onClick = onArchive)
                )
            }
        }
        Text(SynapseUiTextFormatter.tidyCardText(v.summary), color = ink2, fontSize = 14.6.sp, lineHeight = 22.4.sp)
        if (v.artifacts.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(v.artifacts) { art ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.15f))
                            .border(1.dp, accent.copy(alpha = 0.42f), CircleShape)
                            .clickable { onDownloadR2(art) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SynapseVectorIcon(SynapseGlyph.DOWNLOAD, accent, size = 14.dp)
                        Text("Unduh ${art.fileName}", color = accent, fontSize = 12.8.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

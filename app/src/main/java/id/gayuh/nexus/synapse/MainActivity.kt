package id.gayuh.nexus.synapse

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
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
    val artifactsJson: String = ""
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
    private var incomingVoiceDispatch: ((SttSpokenPayload) -> Unit)? = null
    private var incomingPayload by mutableStateOf<IncomingSharePayload?>(null)

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice?.startListening()
    }
    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                val txt = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
                val uri = if (Build.VERSION.SDK_INT >= 33) {
                    i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    i.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (txt.isNotBlank() || uri != null) IncomingSharePayload(nonce, txt, uri, false) else null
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

    // Default theme 0 = Obsidian Pearl (#05070C), theme 1 = Daylight Alabaster (#F2F4F8)
    var isDaylightTheme by rememberSaveable { mutableStateOf(prefs.getBoolean("daylight_pearl_v12", false)) }
    var baseUrl by rememberSaveable { mutableStateOf(prefs.getString("base_url", "https://tricore-nexus.pages.dev") ?: "https://tricore-nexus.pages.dev") }
    var secret by rememberSaveable { mutableStateOf(prefs.getString("hmac_secret", "") ?: "") }
    var selectedModel by rememberSaveable { mutableStateOf("auto") }
    var selectedGemIdx by rememberSaveable { mutableStateOf(0) }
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

    var showDrawer by rememberSaveable { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    var showPlusSheet by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(secret.isBlank()) }
    var showMemoryExplorer by rememberSaveable { mutableStateOf(false) }
    var showLiveOverlay by rememberSaveable { mutableStateOf(false) }
    var expandFocusCoachCard by rememberSaveable { mutableStateOf(false) }
    var modifyMenuTurnId by remember { mutableStateOf<String?>(null) }
    var canvasPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var forceExpandCanopy by rememberSaveable { mutableStateOf(false) }

    var pinDialogDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
    var vaultSnapshot by remember { mutableStateOf<VaultSnapshot?>(null) }
    var coachPulse by remember { mutableStateOf<ProactiveCoachPulse?>(null) }
    var isLoadingVault by remember { mutableStateOf(false) }
    var vaultSearchQuery by rememberSaveable { mutableStateOf("") }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var input by rememberSaveable { mutableStateOf("") }
    var pendingSttAlternatives by remember { mutableStateOf<List<String>>(emptyList()) }
    var isSending by remember { mutableStateOf(false) }
    var isCopyingAttachment by remember { mutableStateOf(false) }
    var uploadJob by remember { mutableStateOf<Job?>(null) }
    var pendingAttachment by remember { mutableStateOf<SynapseAttachment?>(null) }
    var vaultSummaryText by remember { mutableStateOf("Ketuk Muat Status untuk melihat sisa kuota & memori vektor 3-lapis.") }
    var toastMsg by remember { mutableStateOf("") }

    var threads by remember { mutableStateOf(listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList()))) }
    var activeThreadId by rememberSaveable { mutableStateOf("th_init") }
    var threadsLoaded by remember { mutableStateOf(false) }

    var stashedDeletedThread by remember { mutableStateOf<SynapseChatThread?>(null) }
    var undoDeadlineElapsedMs by rememberSaveable { mutableStateOf(0L) }
    var undoRemainingDecisec by rememberSaveable { mutableStateOf(0) }

    val activeThread = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
    val listState = rememberLazyListState()

    val isLightStatusBar = isDaylightTheme && !showLiveOverlay
    SideEffect { onSyncStatusBarLight(isLightStatusBar) }

    // Liquid Pearl OS Dual Palette: Obsidian Pearl (#05070C) & Daylight Alabaster (#F2F4F8)
    val bgApp = if (isDaylightTheme) Color(0xFFF2F4F8) else Color(0xFF05070C)
    val bgGlass = if (isDaylightTheme) Color(0xEAFFFFFF) else Color(0xD80D1320)
    val bgCard = if (isDaylightTheme) Color(0xFFFFFFFF) else Color(0xFF0E1422)
    val bgSubtle = if (isDaylightTheme) Color(0xFFE7ECF4) else Color(0xFF161F31)
    val ink1 = if (isDaylightTheme) Color(0xFF0B1220) else Color(0xFFF3F6FC)
    val ink2 = if (isDaylightTheme) Color(0xFF516079) else Color(0xFF94A3B8)
    val accent = if (isDaylightTheme) Color(0xFF0048FF) else Color(0xFF38BDF8)
    val emerald = if (isDaylightTheme) Color(0xFF059669) else Color(0xFF34D399)
    val amber = if (isDaylightTheme) Color(0xFFD97706) else Color(0xFFFBBF24)
    val borderCol = if (isDaylightTheme) Color(0x180F172A) else Color(0x2494A3B8)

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

    fun refreshVaultExplorer() {
        if (secret.isBlank()) {
            showSettings = true
            return
        }
        isLoadingVault = true
        scope.launch {
            cloud.fetchVaultSnapshot(baseUrl, secret)
                .onSuccess { snap ->
                    vaultSnapshot = snap
                    vaultSummaryText = snap.summaryLine
                    if (snap.proactiveCoach != null) coachPulse = snap.proactiveCoach
                }
                .onFailure { e -> showToast(e.message ?: "Gagal memuat brankas memori") }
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
            cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).onSuccess { coachPulse = it }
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
            "auto" to "Otomatis · Multi-Agent",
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

    fun submitPrompt(rawQ: String, overrideModel: String? = null, modality: String = "text", skipUserBubble: Boolean = false, sttAlternatives: List<String> = emptyList()) {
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

        val curTh = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
        val priorPairs = curTh.turns.map { it.isUser to it.text }
        val uTurn = SynapseTurn("u_" + UUID.randomUUID().toString(), true, if (att != null) "Lampiran: ${att.displayName}\n$q" else q)
        val aId = "a_" + UUID.randomUUID().toString()
        val aTurn = SynapseTurn(aId, false, "", SynapseCloudClient.friendlyModel(useModel) + " · Menyusun...")
        val nextTitle = if (curTh.turns.isEmpty()) q.take(42) else curTh.title
        val nextTurns = if (skipUserBubble) curTh.turns + aTurn else curTh.turns + uTurn + aTurn

        threads = threads.map { if (it.id == curTh.id) it.copy(title = nextTitle, turns = nextTurns) else it }
        persistThreadsAsync(curTh.id)
        isSending = true
        val shouldSpeakLive = showLiveOverlay || modality == "voice" || autoReadChatTts

        scope.launch {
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
                                    artifactsJson = res.artifactsJson
                                )
                            } else m
                        }
                    )
                } else th
            }
            persistThreadsAsync(curTh.id)
            isSending = false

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

    Box(modifier = Modifier.fillMaxSize().background(bgApp).imePadding()) {
        LiquidTopDownHeroStage(
            bgColor = bgApp,
            compact = activeThread.turns.isNotEmpty() && !forceExpandCanopy,
            isActiveEnergy = isSending || voiceState == "LISTENING" || voiceState == "SPEAKING",
            liveAmplitude01 = voiceAmplitude01,
            isLightStatusBar = isLightStatusBar,
            expandedHeight = 315.dp,
            compactHeight = 72.dp,
            onClickCompact = { forceExpandCanopy = !forceExpandCanopy }
        )

        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            // 1. Frameless Spatial Top Bar with Crisp Vector Canvas Icons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassIconCircleButton(bgGlass, borderCol, onClick = { showDrawer = !showDrawer }) {
                        SynapseVectorIcon(SynapseGlyph.MENU, ink1, size = 16.dp)
                    }
                    GlassIconCircleButton(
                        bgGlass,
                        borderCol,
                        onClick = {
                            val nId = "th_" + UUID.randomUUID().toString().take(8)
                            threads = listOf(SynapseChatThread(nId, "Percakapan Baru", false, emptyList())) + threads
                            activeThreadId = nId
                            showDrawer = false
                            persistThreadsAsync(nId)
                        }
                    ) {
                        SynapseVectorIcon(SynapseGlyph.PLUS, ink1, size = 16.dp)
                    }
                }

                Box {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bgGlass)
                            .border(1.dp, borderCol, CircleShape)
                            .clickable { showModelMenu = true }
                            .padding(horizontal = 13.dp, vertical = 7.5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (secret.isNotBlank()) emerald else amber)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = models.firstOrNull { it.first == selectedModel }?.second ?: "Nexus Synapse",
                            color = ink1,
                            fontSize = 12.4.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                        models.forEach { (id, lbl) ->
                            DropdownMenuItem(
                                text = { Text(lbl, fontWeight = if (id == selectedModel) FontWeight.Bold else FontWeight.Normal) },
                                onClick = { selectedModel = id; showModelMenu = false }
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassIconCircleButton(
                        bgGlass,
                        borderCol,
                        onClick = {
                            isDaylightTheme = !isDaylightTheme
                            prefs.edit().putBoolean("daylight_pearl_v12", isDaylightTheme).apply()
                        }
                    ) {
                        SynapseVectorIcon(if (isDaylightTheme) SynapseGlyph.MOON else SynapseGlyph.SUN, ink1, size = 16.dp)
                    }
                    GlassIconCircleButton(
                        bgGlass,
                        borderCol,
                        onClick = {
                            onnxInstalled = voiceEngine?.isOnnxModelInstalled() == true
                            showSettings = true
                            scope.launch { vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret) }
                        }
                    ) {
                        SynapseVectorIcon(SynapseGlyph.SETTINGS, ink1, size = 16.dp)
                    }
                }
            }

            // 2. Holistic Mode Pills Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 1.dp, bottom = 5.dp)
            ) {
                LazyRow(
                    contentPadding = PaddingValues(start = 14.dp, end = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(gems) { idx, (lbl, _) ->
                        val sel = idx == selectedGemIdx
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (sel) accent.copy(alpha = 0.18f) else bgGlass)
                                .border(1.dp, if (sel) accent.copy(alpha = 0.75f) else borderCol, CircleShape)
                                .clickable { selectedGemIdx = idx }
                                .padding(horizontal = 13.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = lbl,
                                color = if (sel) accent else ink2,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(24.dp)
                        .height(32.dp)
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, bgApp)))
                )
            }

            // 3. Collapsible Spatial Thread Drawer with 4.5s Soft-Delete Undo
            AnimatedVisibility(visible = showDrawer) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(bgCard)
                        .border(1.dp, borderCol, RoundedCornerShape(22.dp))
                        .padding(13.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Cari riwayat percakapan...", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (stashedDeletedThread != null && undoRemainingDecisec > 0) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(bgSubtle)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Percakapan dihapus (${"%.1f".format(Locale.US, undoRemainingDecisec / 10f)} dtk)",
                                color = ink2,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "Urungkan",
                                color = accent,
                                fontSize = 12.2.sp,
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
                    Spacer(Modifier.height(8.dp))
                    threads
                        .filter { searchQuery.isBlank() || it.title.contains(searchQuery, true) }
                        .sortedByDescending { it.pinned }
                        .take(12)
                        .forEach { th ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { activeThreadId = th.id; showDrawer = false }
                                    .padding(vertical = 7.dp, horizontal = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = th.title,
                                    color = if (th.id == activeThread.id) accent else ink1,
                                    fontSize = 13.3.sp,
                                    fontWeight = if (th.id == activeThread.id) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier.clickable {
                                            threads = threads.map { if (it.id == th.id) it.copy(pinned = !it.pinned) else it }
                                            persistThreadsAsync(th.id)
                                        }
                                    ) {
                                        SynapseVectorIcon(
                                            SynapseGlyph.STAR,
                                            if (th.pinned) amber else ink2,
                                            size = 14.dp,
                                            filled = th.pinned
                                        )
                                    }
                                    if (threads.size > 1) {
                                        Box(
                                            modifier = Modifier.clickable {
                                                stashedDeletedThread = th
                                                undoDeadlineElapsedMs = SystemClock.elapsedRealtime() + 4500L
                                                val rem = threads.filterNot { it.id == th.id }
                                                threads = rem
                                                if (activeThreadId == th.id) activeThreadId = rem.first().id
                                                persistThreadsAsync()
                                            }
                                        ) {
                                            SynapseVectorIcon(SynapseGlyph.CLOSE, ink2, size = 13.dp)
                                        }
                                    }
                                }
                            }
                        }
                }
            }

            // 4. Main Frameless Spatial Viewport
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
                            .padding(horizontal = 22.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Spacer(Modifier.height(115.dp))
                        Text(
                            text = "Halo, Gayuh",
                            color = ink2,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Fokus kerja, diskusi belajar,\natau evaluasi hari ini?",
                            color = ink1,
                            fontSize = 25.sp,
                            lineHeight = 32.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(14.dp))

                        // Calm 1-Line Holistic Bio-Work Whisper + Expandable Morning Focus Card
                        val pulse = coachPulse
                        if (pulse != null && !incognito) {
                            val isUnfit = pulse.trendCode.contains("KURANG_FIT", ignoreCase = true)
                            val badgeTone = if (isUnfit) amber else emerald
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(bgGlass)
                                    .border(1.dp, badgeTone.copy(alpha = 0.36f), RoundedCornerShape(20.dp))
                                    .clickable { expandFocusCoachCard = !expandFocusCoachCard }
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(badgeTone)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Kesiapan ${pulse.readinessIndex}/100 · ${pulse.trendBadge.substringBefore("(").trim()}",
                                            color = ink1,
                                            fontSize = 12.2.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = if (expandFocusCoachCard) "Ringkas" else "Detail Fokus",
                                        color = accent,
                                        fontSize = 11.2.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (expandFocusCoachCard) {
                                    Text(
                                        text = pulse.body,
                                        color = ink2,
                                        fontSize = 12.6.sp,
                                        lineHeight = 18.5.sp
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(accent.copy(alpha = 0.16f))
                                                .clickable { submitPrompt(pulse.recommendedPrompt) }
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text("Jalankan Rencana Fokus Pagi", color = accent, fontSize = 11.6.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        // Quick Holistic Action Pills
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 2.dp)
                        ) {
                            val quickPrompts = listOf(
                                "Susun Fokus Pagi" to "Susun urutan prioritas fokus kerjaku pagi ini (08:00-11:00 WIB) dan pembagian tugas sore sesuai kesiapan tubuhku.",
                                "Brief Hidupku" to "Apa saja konteks jadwal harian, pekerjaan, dan kebiasaan hidupku yang sudah tercatat, serta bagian apa yang belum pernah aku brief?",
                                "Lanjut Diskusi Belajar" to "Topik teknis atau konsep belajar apa yang terakhir kita bahas di memori episodik, dan apa langkah pendalaman berikutnya?",
                                "Korelasi 83H Kesehatan" to "Korelasikan tren tidur dan HRV Gayuh Health beberapa hari terakhir terhadap kapasitas kerjaku minggu ini."
                            )
                            items(quickPrompts) { (lbl, qText) ->
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(bgGlass)
                                        .border(1.dp, borderCol, CircleShape)
                                        .clickable { submitPrompt(qText) }
                                        .padding(horizontal = 13.dp, vertical = 7.5.dp)
                                ) {
                                    Text(lbl, color = ink1, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = if (incognito) "Mode Tanpa Memori aktif — obrolan tidak disimpan ke brankas."
                            else "Memori Hibrida 3-Lapis Aktif · ${voiceEngine?.activeEngineBadge() ?: "TTS Lokal \$0"}",
                            color = ink2,
                            fontSize = 11.6.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        itemsIndexed(activeThread.turns, key = { _, item -> item.id }) { idx, turn ->
                            if (turn.isUser) {
                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    Box(
                                        modifier = Modifier
                                            .widthIn(max = 318.dp)
                                            .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                                            .background(if (isDaylightTheme) Color(0xFFE3EAF6) else Color(0xFF151F33))
                                            .border(1.dp, borderCol, RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                                            .padding(horizontal = 15.dp, vertical = 10.5.dp)
                                    ) {
                                        Text(turn.text, color = ink1, fontSize = 15.sp, lineHeight = 22.sp)
                                    }
                                }
                            } else {
                                // Frameless Editorial Assistant Response (Zero heavy outer rectangle clutter!)
                                val isThisTurnSpeaking = speakingTurnId == turn.id && voiceState == "SPEAKING"
                                val r2Artifacts = remember(turn.artifactsJson) {
                                    SynapseCloudClient.parseArtifactsList(turn.artifactsJson)
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            SynapseVectorIcon(SynapseGlyph.SPARKLE, accent, size = 13.dp, filled = true)
                                            Spacer(Modifier.width(7.dp))
                                            Text(
                                                text = turn.meta.ifBlank { "Nexus Synapse · Multi-Agent" },
                                                color = ink2,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (turn.memoryBadge.isNotBlank()) {
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(emerald.copy(alpha = 0.14f))
                                                    .border(1.dp, emerald.copy(alpha = 0.40f), CircleShape)
                                                    .clickable {
                                                        showMemoryExplorer = true
                                                        refreshVaultExplorer()
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                SynapseVectorIcon(SynapseGlyph.VAULT, emerald, size = 11.dp)
                                                Text(
                                                    text = turn.memoryBadge,
                                                    color = emerald,
                                                    fontSize = 10.4.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(9.dp))

                                    if (turn.text.isBlank()) {
                                        Text("Menyusun sintesis...", color = ink2, fontSize = 14.6.sp)
                                    } else {
                                        RichMarkdownAndVisualContent(
                                            rawMarkdown = turn.text,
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

                                    // 1-Tap Direct R2 Vault Artifact Download Pills
                                    if (r2Artifacts.isNotEmpty()) {
                                        Spacer(Modifier.height(10.dp))
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(r2Artifacts) { art ->
                                                Row(
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(accent.copy(alpha = 0.15f))
                                                        .border(1.dp, accent.copy(alpha = 0.45f), CircleShape)
                                                        .clickable { downloadAndOpenR2Artifact(art) }
                                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    SynapseVectorIcon(SynapseGlyph.DOWNLOAD, accent, size = 13.dp)
                                                    Text(
                                                        text = "Unduh Brankas R2: ${art.fileName} (${art.sizeKb} KB)",
                                                        color = accent,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (turn.text.isNotBlank()) {
                                        Spacer(Modifier.height(11.dp))
                                        val prevUserQ = activeThread.turns.take(idx).lastOrNull { it.isUser }?.text.orEmpty()

                                        Box(modifier = Modifier.fillMaxWidth()) {
                                            LazyRow(
                                                contentPadding = PaddingValues(end = 22.dp),
                                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                item {
                                                    VectorActionChip(
                                                        glyph = if (isThisTurnSpeaking) SynapseGlyph.STOP_AUDIO else SynapseGlyph.PLAY_AUDIO,
                                                        label = if (isThisTurnSpeaking) "Hentikan" else "Suara Lokal",
                                                        textColor = if (isThisTurnSpeaking) emerald else ink2,
                                                        bgColor = if (isThisTurnSpeaking) emerald.copy(alpha = 0.16f) else bgSubtle,
                                                        bold = isThisTurnSpeaking
                                                    ) {
                                                        if (isThisTurnSpeaking) voiceEngine?.stopAll()
                                                        else voiceEngine?.speakFullTurn(turn.id, turn.text, false)
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.COPY, "Salin", ink2, bgSubtle) {
                                                        clipboard.setText(AnnotatedString(SynapseMarkdownAst.stripMarkdownPlain(turn.text)))
                                                        showToast("Jawaban disalin")
                                                    }
                                                }
                                                item {
                                                    Box {
                                                        VectorActionChip(SynapseGlyph.REFRESH, "Gaya", ink2, bgSubtle) {
                                                            modifyMenuTurnId = turn.id
                                                        }
                                                        DropdownMenu(expanded = modifyMenuTurnId == turn.id, onDismissRequest = { modifyMenuTurnId = null }) {
                                                            listOf(
                                                                "Lebih Ringkas" to "Ringkas jawaban di atas menjadi poin-poin inti yang padat.",
                                                                "Lebih Detail" to "Perdalam jawaban di atas dengan contoh, tabel, atau angka konkret.",
                                                                "Lebih Santai" to "Tulis ulang jawaban di atas dengan bahasa santai dan hangat.",
                                                                "Profesional" to "Tulis ulang jawaban di atas dengan gaya laporan eksekutif."
                                                            ).forEach { (lbl, instr) ->
                                                                DropdownMenuItem(
                                                                    text = { Text(lbl) },
                                                                    onClick = { modifyMenuTurnId = null; submitPrompt(instr) }
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                if (prevUserQ.isNotBlank()) {
                                                    item {
                                                        VectorActionChip(SynapseGlyph.SPARKLE, "Claude 5.5", accent, accent.copy(alpha = 0.12f), bold = true) {
                                                            submitPrompt(prevUserQ, "claude-sonnet-5-5", skipUserBubble = true)
                                                        }
                                                    }
                                                    item {
                                                        VectorActionChip(SynapseGlyph.SPARKLE, "GPT-6 Luna", accent, accent.copy(alpha = 0.12f), bold = true) {
                                                            submitPrompt(prevUserQ, "gpt-6-luna", skipUserBubble = true)
                                                        }
                                                    }
                                                    item {
                                                        VectorActionChip(SynapseGlyph.COUNCIL, "Sidang 3-Cortex", accent, accent.copy(alpha = 0.12f), bold = true) {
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
                                                    VectorActionChip(SynapseGlyph.PDF_DOC, "Simpan PDF", ink2, bgSubtle) {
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
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.CenterEnd)
                                                    .width(18.dp)
                                                    .height(28.dp)
                                                    .background(Brush.horizontalGradient(listOf(Color.Transparent, bgApp)))
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (toastMsg.isNotBlank()) {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ink1)
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                    ) {
                        Text(toastMsg, color = bgApp, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Glassmorphic Attachment & Vault Sheet
            AnimatedVisibility(visible = showPlusSheet) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(bgCard)
                        .border(1.dp, borderCol, RoundedCornerShape(24.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { filePickerLauncher.launch("image/*") }, modifier = Modifier.weight(1f)) {
                            Text("Gambar / Screenshot", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { filePickerLauncher.launch("*/*") }, modifier = Modifier.weight(1f)) {
                            Text("Dokumen / PDF / Kode", fontSize = 12.sp)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                requestPdfR2 = !requestPdfR2
                                showToast(if (requestPdfR2) "Sintesis Laporan PDF Brankas R2 aktif" else "Sintesis PDF R2 dimatikan")
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (requestPdfR2) "Artefak PDF R2: ON" else "Artefak PDF R2: OFF", fontSize = 12.sp, color = if (requestPdfR2) emerald else ink1)
                        }
                        OutlinedButton(
                            onClick = {
                                showPlusSheet = false
                                showMemoryExplorer = true
                                refreshVaultExplorer()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Brankas Memori 3-Tab", fontSize = 12.sp)
                        }
                    }
                }
            }

            // 5. Floating Glassmorphic Capsule Composer with Embedded Prismatic Thin-Film Voice Bubble
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(bgGlass)
                    .border(1.dp, borderCol, RoundedCornerShape(28.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isCopyingAttachment) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(bgSubtle)
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Menyiapkan lampiran ke Brankas R2...", color = ink2, fontSize = 12.2.sp)
                        Text(
                            text = "Batal",
                            color = Color(0xFFE11D48),
                            fontSize = 12.2.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { uploadJob?.cancel() }
                        )
                    }
                } else if (pendingAttachment != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(accent.copy(alpha = 0.12f))
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = pendingAttachment?.displayName.orEmpty(),
                            color = accent,
                            fontSize = 12.2.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clickable { pendingAttachment = null }
                        ) {
                            SynapseVectorIcon(SynapseGlyph.CLOSE, ink2, size = 13.dp)
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxWidth()) {
                    if (input.isEmpty()) {
                        Text("Diskusi kerja, belajar, atau tanya apa saja...", color = ink2, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = TextStyle(color = ink1, fontSize = 15.2.sp, lineHeight = 21.sp),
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
                            .heightIn(min = 26.dp, max = 114.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(bgSubtle)
                                .clickable { showPlusSheet = !showPlusSheet },
                            contentAlignment = Alignment.Center
                        ) {
                            SynapseVectorIcon(SynapseGlyph.PLUS, ink1, size = 15.dp)
                        }

                        val memColor = if (incognito) amber else emerald
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(memColor.copy(alpha = 0.14f))
                                .border(1.dp, memColor.copy(alpha = 0.38f), CircleShape)
                                .clickable {
                                    incognito = !incognito
                                    showToast(
                                        if (incognito) "Mode Tanpa Memori aktif"
                                        else "Memori Hibrida 3-Lapis aktif kembali"
                                    )
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            SynapseVectorIcon(
                                if (incognito) SynapseGlyph.SHIELD_INCOG else SynapseGlyph.SHIELD_MEM,
                                memColor,
                                size = 13.dp
                            )
                            Text(
                                text = if (incognito) "Incognito" else "Memori",
                                color = memColor,
                                fontSize = 11.8.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(bgSubtle)
                                .clickable {
                                    showMemoryExplorer = true
                                    refreshVaultExplorer()
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            SynapseVectorIcon(SynapseGlyph.VAULT, ink2, size = 13.dp)
                            Text("Brankas", color = ink2, fontSize = 11.6.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(35.dp)
                                .clip(CircleShape)
                                .background(if (voiceState == "LISTENING") accent.copy(alpha = 0.22f) else bgSubtle)
                                .clickable { onStartListening() },
                            contentAlignment = Alignment.Center
                        ) {
                            SynapseVectorIcon(SynapseGlyph.MIC, if (voiceState == "LISTENING") accent else ink1, size = 16.dp)
                        }

                        if (input.isNotBlank() || pendingAttachment != null) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(accent)
                                    .clickable(enabled = !isSending && !isCopyingAttachment) {
                                        val q = input.ifBlank { "Analisis lampiran ini." }
                                        val alts = pendingSttAlternatives
                                        input = ""
                                        pendingSttAlternatives = emptyList()
                                        submitPrompt(q, sttAlternatives = alts)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text("Kirim", color = Color.White, fontSize = 12.6.sp, fontWeight = FontWeight.Bold)
                                SynapseVectorIcon(SynapseGlyph.SEND_UP, Color.White, size = 14.dp)
                            }
                        } else {
                            // Prismatic Thin-Film Bubble Live Voice Pill
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFF0A0F1D))
                                    .border(
                                        1.dp,
                                        Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFFF97316), Color(0xFF8B5CF6))),
                                        CircleShape
                                    )
                                    .clickable {
                                        showLiveOverlay = true
                                        onStartListening()
                                    }
                                    .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PrismaticThinFilmBubbleCanvas(
                                    voiceState = voiceState,
                                    amplitude01 = voiceAmplitude01,
                                    diameter = 26.dp,
                                    miniMode = true
                                )
                                Text("Live", color = Color.White, fontSize = 12.4.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // 6. Full-Screen 60fps Prismatic Thin-Film Voice Focus Stage (Synapse Live)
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
                            Text("Synapse Live · Multi-Agent", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                text = voiceEngine?.activeEngineBadge() ?: "TTS Neural Lokal (\$0)",
                                color = Color(0xFF34D399),
                                fontSize = 11.4.sp,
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
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (handsFreeLive) "Hands-Free: ON" else "Hands-Free: OFF",
                                color = if (handsFreeLive) Color(0xFF7DD3FC) else Color(0xFF94A3B8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // 60fps Interactive Prismatic Thin-Film Bubble Centerpiece
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .padding(vertical = 8.dp)
                            .clickable {
                                if (voiceState == "SPEAKING") onStartListening() else onStartListening()
                            }
                    ) {
                        PrismaticThinFilmBubbleCanvas(
                            voiceState = voiceState,
                            amplitude01 = voiceAmplitude01,
                            diameter = 232.dp,
                            miniMode = false
                        )
                    }

                    // Full Scrollable Live Transcript (Zero 7-line cutoff!)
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
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(10.dp))

                        if (partialCaption.isNotBlank() && (voiceState == "LISTENING" || voiceState == "THINKING")) {
                            Text(
                                text = "\"$partialCaption\"",
                                color = Color(0xFF93C5FD),
                                fontSize = 13.5.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }

                        val liveDisplay = lastAssistantText.ifBlank {
                            "Percakapan suara dua arah Bahasa Indonesia dengan TTS Neural Lokal 0-token, korelasi fisiologi Gayuh Health 69 hari, dan Active Context Onboarding."
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0xFF0B111E))
                                .border(1.dp, Color(0x2294A3B8), RoundedCornerShape(18.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 13.dp)
                        ) {
                            Text(
                                text = liveDisplay,
                                color = Color(0xFFE2E8F0),
                                fontSize = 15.4.sp,
                                lineHeight = 23.5.sp,
                                textAlign = TextAlign.Start
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xFF2563EB))
                                .clickable { onStartListening() }
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            SynapseVectorIcon(SynapseGlyph.MIC, Color.White, size = 16.dp)
                            Text(if (voiceState == "SPEAKING") "Sela" else "Bicara", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        }

                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xFF151E30))
                                .border(1.dp, Color(0x3394A3B8), CircleShape)
                                .clickable { voiceEngine?.stopAll() }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SynapseVectorIcon(SynapseGlyph.PAUSE, Color(0xFFE2E8F0), size = 15.dp)
                            Text("Tahan", color = Color(0xFFE2E8F0), fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                        }

                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xFFE11D48))
                                .clickable {
                                    voiceEngine?.stopAll()
                                    showLiveOverlay = false
                                }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SynapseVectorIcon(SynapseGlyph.CLOSE, Color.White, size = 14.dp)
                            Text("Akhiri", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        }
                    }
                }
            }
        }

        // 7. Canvas Sandbox Preview
        if (canvasPreview != null) {
            val (lang, code) = canvasPreview!!
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgApp)
                    .systemBarsPadding()
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Canvas (${lang.uppercase()})", color = ink1, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                SynapsePdfExporter.exportTurnToPdfDownloads(context, activeThread.title, code, "Canvas ${lang.uppercase()}")
                                    .onSuccess { fName -> showToast("Tersimpan di Unduhan: $fName") }
                                    .onFailure { e -> showToast("Gagal ekspor PDF: ${e.message}") }
                            }
                        }) {
                            Text("Simpan PDF", fontSize = 12.sp)
                        }
                        Button(onClick = { canvasPreview = null }) { Text("Tutup") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (lang in listOf("html", "svg", "xml")) {
                    val safeHtml = remember(code) {
                        val csp = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:;\">"
                        val vp = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">"
                        if (code.contains("<head", ignoreCase = true)) {
                            code.replaceFirst(Regex("(?i)<head[^>]*>"), "$0$csp$vp")
                        } else {
                            "<!DOCTYPE html><html><head>$csp$vp</head><body style=\"margin:12px;font-family:sans-serif;\">$code</body></html>"
                        }
                    }
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.setSupportMultipleWindows(false)
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                                }
                                loadDataWithBaseURL("about:blank", safeHtml, "text/html", "UTF-8", null)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(bgCard)
                            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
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

        // 8. Pin Memory Dialog
        if (pinDialogDraft != null) {
            var scopeSel by remember(pinDialogDraft) { mutableStateOf(pinDialogDraft!!.first) }
            var factText by remember(pinDialogDraft) { mutableStateOf(pinDialogDraft!!.second) }
            val scopes = listOf("GLOBAL", "BIOLAB", "SYSTEM_ARCH", "FINANCE", "CONTENT")
            AlertDialog(
                onDismissRequest = { pinDialogDraft = null },
                title = { Text("Sematkan ke Memori Vektor Global") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(scopes) { sc ->
                                val sel = sc == scopeSel
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (sel) accent.copy(alpha = 0.16f) else bgSubtle)
                                        .border(1.dp, if (sel) accent else borderCol, CircleShape)
                                        .clickable { scopeSel = sc }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(sc, color = if (sel) accent else ink2, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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

        // 9. 3-Tab Hybrid Memory Vault Explorer (Profil & Rutinitas | Diskusi & Belajar | 69+ Hari Kesehatan)
        if (showMemoryExplorer) {
            ThreeLayerVaultExplorerSheet(
                snapshot = vaultSnapshot,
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
                onDownloadR2Artifact = { art -> downloadAndOpenR2Artifact(art) }
            )
        }

        // 10. Full-Screen Settings, Local Neural TTS Studio ($0) & Autonomous Focus Push Sheet
        if (showSettings) {
            val sysVoices = remember(showSettings) { voiceEngine?.listOfflineIndonesianVoices().orEmpty() }
            var selectedSysVoice by remember { mutableStateOf(prefs.getString("tts_sys_voice_id", "").orEmpty()) }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgApp)
                    .systemBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Nexus Synapse v1.2.1", color = ink1, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Liquid Pearl OS · Anti-Cutoff Neural TTS · Bilingual STT · Backend v1.7.1", color = ink2, fontSize = 11.8.sp)
                    }
                    Button(onClick = {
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
                    }) {
                        Text("Simpan & Tutup")
                    }
                }

                // Section A: Cloud & Wallet Telemetry
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(bgCard)
                        .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text("KONEKSI CLOUD & TELEMETRI KUOTA", color = accent, fontSize = 11.2.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Endpoint Tri-Core Nexus") },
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
                    Text(vaultSummaryText, fontSize = 12.2.sp, color = emerald, fontWeight = FontWeight.Medium)
                    OutlinedButton(onClick = {
                        scope.launch {
                            vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret)
                            cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).onSuccess { coachPulse = it }
                        }
                    }) {
                        Text("Uji Koneksi & Muat Status Memori", fontSize = 12.sp)
                    }
                }

                // Section B: Dual-Engine Local Neural TTS Studio ($0 / 0 Cloud Tokens)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(bgCard)
                        .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("STUDIO TTS NEURAL LOKAL (\$0 / 0 TOKEN API)", color = emerald, fontSize = 11.2.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Mesin Aktif: ${voiceEngine?.activeEngineBadge() ?: "Neural Lokal"}",
                        color = ink1,
                        fontSize = 13.2.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Prioritaskan Mesin Neural .ONNX Mandiri", color = ink1, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("Sherpa-ONNX Piper VITS Bahasa Indonesia + fallback neural sistem", color = ink2, fontSize = 11.4.sp)
                        }
                        Switch(
                            checked = preferOnnxTts,
                            onCheckedChange = {
                                preferOnnxTts = it
                                voiceEngine?.preferOnnxEngine = it
                            }
                        )
                    }

                    // ONNX Model Pack Installer Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(bgSubtle)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = if (onnxInstalled) "Paket Suara Neural .ONNX Bahasa Indonesia: TERPASANG (Offline Mandiri)"
                            else "Paket Suara Neural .ONNX Bahasa Indonesia (Piper VITS id_ID · ~64 MB)",
                            color = if (onnxInstalled) emerald else ink1,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (onnxDownloadStatus.isNotBlank()) {
                            Text(onnxDownloadStatus, color = ink2, fontSize = 11.6.sp)
                        }
                        if (isDownloadingOnnx) {
                            LinearProgressIndicator(
                                progress = { (onnxDownloadPct / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!onnxInstalled) {
                                Button(
                                    enabled = !isDownloadingOnnx,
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
                                    Text("Unduh Model .ONNX Offline", fontSize = 12.sp)
                                }
                            } else {
                                OutlinedButton(onClick = {
                                    voiceEngine?.deleteIndonesianOnnxModel()
                                    onnxInstalled = false
                                    onnxDownloadStatus = "Model .onnx dihapus; menggunakan suara neural offline sistem."
                                }) {
                                    Text("Hapus Model .ONNX", fontSize = 11.8.sp)
                                }
                            }
                            OutlinedButton(onClick = {
                                voiceEngine?.speechRate = ttsRate
                                voiceEngine?.speechPitch = ttsPitch
                                voiceEngine?.speakFullTurn(
                                    "tts_test",
                                    "Halo Gayuh, mesin suara neural lokal Nexus Synapse siap menemani fokus kerja dan diskusi belajarmu tanpa memakan token cloud.",
                                    false
                                )
                            }) {
                                Text("Uji Suara Lokal", fontSize = 12.sp)
                            }
                        }
                    }

                    Text("Kecepatan Bicara: ${"%.2f".format(Locale.US, ttsRate)}x", color = ink1, fontSize = 12.4.sp, fontWeight = FontWeight.Medium)
                    Slider(
                        value = ttsRate,
                        onValueChange = { ttsRate = it; voiceEngine?.speechRate = it },
                        valueRange = 0.85f..1.35f
                    )

                    Text("Nada Suara (Pitch): ${"%.2f".format(Locale.US, ttsPitch)}x", color = ink1, fontSize = 12.4.sp, fontWeight = FontWeight.Medium)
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
                        Text("Bacakan Jawaban Teks Otomatis", color = ink1, fontSize = 13.sp)
                        Switch(checked = autoReadChatTts, onCheckedChange = { autoReadChatTts = it })
                    }

                    if (sysVoices.isNotEmpty()) {
                        Text("Pilihan Karakter Suara Neural Sistem (${sysVoices.size} tersedia):", color = ink2, fontSize = 11.8.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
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
                                        .padding(horizontal = 11.dp, vertical = 6.dp)
                                ) {
                                    Text(sv.label, color = if (sel) accent else ink1, fontSize = 11.2.sp)
                                }
                            }
                        }
                    }

                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                        }.onFailure { showToast("Menu suara sistem tidak tersedia di perangkat ini") }
                    }) {
                        Text("Buka Paket Suara Offline Sistem Android", fontSize = 11.8.sp)
                    }
                }

                // Section C: Autonomous Morning Focus & Unfit Trend Push Notifications
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(bgCard)
                        .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SynapseVectorIcon(SynapseGlyph.BELL, amber, size = 14.dp)
                        Text("NOTIFIKASI OTONOM FOKUS PAGI & TREN FISIOLOGI", color = amber, fontSize = 11.2.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Push Notification Fokus Kerja Otonom", color = ink1, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("Rekomendasi jendela fokus 08:00 WIB & peringatan saat ada tren kurang fit/utang tidur", color = ink2, fontSize = 11.4.sp)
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
                    OutlinedButton(onClick = {
                        onRequestNotifPermission()
                        prefs.edit().putString("base_url", baseUrl.trim()).putString("hmac_secret", secret.trim()).apply()
                        SynapseProactiveCoachWorker.triggerImmediateCoachTest(context)
                        showToast("Mengirim uji notifikasi fokus otonom...")
                    }) {
                        Text("Kirim Uji Push Notification Fokus Sekarang", fontSize = 12.sp)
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
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, borderColor, CircleShape)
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
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        SynapseVectorIcon(glyph, textColor, size = 12.dp, filled = bold)
        Text(
            text = label,
            color = textColor,
            fontSize = 11.5.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun ThreeLayerVaultExplorerSheet(
    snapshot: VaultSnapshot?,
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
    onDownloadR2Artifact: (SynapseR2Artifact) -> Unit
) {
    var activeTab by rememberSaveable { mutableIntStateOf(0) }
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
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Brankas Memori Hibrida 3-Lapis", color = ink1, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Sinkron otomatis lintas Multi-Agent, percakapan & Gayuh Health", color = ink2, fontSize = 11.5.sp)
            }
            Button(onClick = onClose) { Text("Tutup") }
        }

        if (snapshot != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(bgCard)
                    .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                    .padding(11.dp)
            ) {
                Text(snapshot.summaryLine, color = emerald, fontSize = 11.8.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // 3-Tab Switcher
        val tabs = listOf(
            "Profil (${filteredHabits.size})",
            "Diskusi & Belajar (${filteredEpisodic.size})",
            "Kesehatan (${snapshot?.biolabVectorizedDays ?: filteredBiolab.size}H)"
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
                        .clip(CircleShape)
                        .background(if (sel) accent.copy(alpha = 0.18f) else bgCard)
                        .border(1.dp, if (sel) accent else borderCol, CircleShape)
                        .clickable { activeTab = idx }
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tLabel,
                        color = if (sel) accent else ink2,
                        fontSize = 11.2.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onAddMemory("GLOBAL", "") }, modifier = Modifier.weight(1f)) {
                Text("+ Tambah Fakta", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onConsolidate, enabled = !isLoading, modifier = Modifier.weight(1f)) {
                Text("Konsolidasi", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onRefresh, enabled = !isLoading) {
                Text("Muat Ulang", fontSize = 12.sp)
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Cari jadwal, topik belajar, dokumen R2, atau tanggal kesehatan...", fontSize = 12.8.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (isLoading && snapshot == null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = accent)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                when (activeTab) {
                    0 -> {
                        items(filteredHabits, key = { "hab_${it.id}" }) { h ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(bgCard)
                                    .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text(h.domainScope, color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text("v${h.version}", color = emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        if (h.pinned) {
                                            Text("PINNED", color = amber, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text(
                                            text = if (h.pinned) "Lepas Pin" else "Pin",
                                            color = accent,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.clickable { onTogglePin(h) }
                                        )
                                        Text(
                                            text = "Edit",
                                            color = ink2,
                                            fontSize = 11.5.sp,
                                            modifier = Modifier.clickable {
                                                editingHabit = h
                                                editDraft = h.cleanFact
                                            }
                                        )
                                        Text(
                                            text = "Hapus",
                                            color = Color(0xFFE11D48),
                                            fontSize = 11.5.sp,
                                            modifier = Modifier.clickable { onDeleteHabit(h) }
                                        )
                                    }
                                }
                                Text(h.cleanFact, color = ink1, fontSize = 13.8.sp, lineHeight = 20.sp)
                            }
                        }
                    }

                    1 -> {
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
            .clip(RoundedCornerShape(16.dp))
            .background(bgCard)
            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = v.title,
                color = ink1,
                fontSize = 12.8.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (allowArchive) {
                Text(
                    text = "Arsipkan",
                    color = Color(0xFFE11D48),
                    fontSize = 11.4.sp,
                    modifier = Modifier.padding(start = 8.dp).clickable(onClick = onArchive)
                )
            }
        }
        Text(v.summary, color = ink2, fontSize = 12.6.sp, lineHeight = 18.5.sp)
        if (v.artifacts.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(v.artifacts) { art ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.14f))
                            .border(1.dp, accent.copy(alpha = 0.40f), CircleShape)
                            .clickable { onDownloadR2(art) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        SynapseVectorIcon(SynapseGlyph.DOWNLOAD, accent, size = 12.dp)
                        Text("Unduh PDF R2: ${art.fileName}", color = accent, fontSize = 11.2.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

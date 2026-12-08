package id.gayuh.nexus.synapse

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
    val visualBlocksJson: String = ""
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
    val startLive: Boolean
)

class MainActivity : ComponentActivity() {
    private lateinit var cloud: SynapseCloudClient
    private var voice: SynapseMainLooperVoice? = null
    private var liveVoiceState by mutableStateOf("IDLE")
    private var livePartialCaption by mutableStateOf("")
    private var incomingVoiceDispatch: ((String) -> Unit)? = null
    private var incomingPayload by mutableStateOf<IncomingSharePayload?>(null)

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice?.startListening()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        cloud = SynapseCloudClient(this)
        cloud.sweepOldSharedCache()

        voice = SynapseMainLooperVoice(
            context = this,
            onPartialCaption = { livePartialCaption = it },
            onFinalSpoken = { spoken ->
                livePartialCaption = spoken
                incomingVoiceDispatch?.invoke(spoken)
            },
            onStateChanged = { liveVoiceState = it }
        )

        if (savedInstanceState == null) {
            incomingPayload = extractIncomingIntent(intent)
        }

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

        setContent {
            NexusSynapseGeminiApp(
                prefs = prefs,
                cloud = cloud,
                incomingPayload = incomingPayload,
                onConsumeIncomingPayload = { incomingPayload = null },
                onSyncStatusBarLight = { isLight ->
                    runCatching {
                        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = isLight
                    }
                },
                voiceState = liveVoiceState,
                partialCaption = livePartialCaption,
                bindVoiceReceiver = { cb -> incomingVoiceDispatch = cb },
                onStartListening = {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        voice?.startListening()
                    } else {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onSpeak = { txt, isLive -> voice?.speak(txt, isLive) },
                onStopVoice = { voice?.stopAll() },
                onSetHandsFree = { enabled -> voice?.continuousHandsFree = enabled }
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
fun NexusSynapseGeminiApp(
    prefs: SharedPreferences,
    cloud: SynapseCloudClient,
    incomingPayload: IncomingSharePayload?,
    onConsumeIncomingPayload: () -> Unit,
    onSyncStatusBarLight: (Boolean) -> Unit,
    voiceState: String,
    partialCaption: String,
    bindVoiceReceiver: ((String) -> Unit) -> Unit,
    onStartListening: () -> Unit,
    onSpeak: (String, Boolean) -> Unit,
    onStopVoice: () -> Unit,
    onSetHandsFree: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var themeIdx by rememberSaveable { mutableStateOf(prefs.getInt("theme_idx", 0)) }
    var baseUrl by rememberSaveable { mutableStateOf(prefs.getString("base_url", "https://tricore-nexus.pages.dev") ?: "https://tricore-nexus.pages.dev") }
    var secret by rememberSaveable { mutableStateOf(prefs.getString("hmac_secret", "") ?: "") }
    var selectedModel by rememberSaveable { mutableStateOf("auto") }
    var selectedGemIdx by rememberSaveable { mutableStateOf(0) }
    var incognito by rememberSaveable { mutableStateOf(false) }
    var requestPdfR2 by rememberSaveable { mutableStateOf(false) }
    var handsFreeLive by rememberSaveable { mutableStateOf(true) }

    var showDrawer by rememberSaveable { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    var showPlusSheet by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(secret.isBlank()) }
    var showMemoryExplorer by rememberSaveable { mutableStateOf(false) }
    var showLiveOverlay by rememberSaveable { mutableStateOf(false) }
    var modifyMenuTurnId by remember { mutableStateOf<String?>(null) }
    var canvasPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var forceExpandCanopy by rememberSaveable { mutableStateOf(false) }

    var pinDialogDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
    var vaultSnapshot by remember { mutableStateOf<VaultSnapshot?>(null) }
    var isLoadingVault by remember { mutableStateOf(false) }
    var vaultSearchQuery by rememberSaveable { mutableStateOf("") }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var input by rememberSaveable { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var isCopyingAttachment by remember { mutableStateOf(false) }
    var uploadJob by remember { mutableStateOf<Job?>(null) }
    var pendingAttachment by remember { mutableStateOf<SynapseAttachment?>(null) }
    var vaultSummaryText by remember { mutableStateOf("Ketuk Muat Status untuk melihat sisa kuota & memori vektor.") }
    var toastMsg by remember { mutableStateOf("") }

    var threads by remember { mutableStateOf(listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList()))) }
    var activeThreadId by rememberSaveable { mutableStateOf("th_init") }
    var threadsLoaded by remember { mutableStateOf(false) }

    // Rotation-safe soft-delete undo state (4.5 seconds)
    var stashedDeletedThread by remember { mutableStateOf<SynapseChatThread?>(null) }
    var undoDeadlineElapsedMs by rememberSaveable { mutableStateOf(0L) }
    var undoRemainingDecisec by rememberSaveable { mutableStateOf(0) }

    val activeThread = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
    val listState = rememberLazyListState()

    val isLightStatusBar = themeIdx != 2 && !showLiveOverlay
    SideEffect { onSyncStatusBarLight(isLightStatusBar) }

    fun showToast(msg: String) {
        toastMsg = msg
        scope.launch {
            delay(3600L)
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
                }
                .onFailure { e -> showToast(e.message ?: "Gagal memuat memori") }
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
                showToast("Unggahan lampiran dibatalkan")
            } catch (e: Throwable) {
                pendingAttachment = null
                showToast(e.message ?: "Gagal memproses lampiran")
            } finally {
                isCopyingAttachment = false
                uploadJob = null
            }
        }
    }

    LaunchedEffect(incomingPayload?.nonce) {
        val p = incomingPayload ?: return@LaunchedEffect
        if (p.startLive) showLiveOverlay = true
        if (p.text.isNotBlank()) input = p.text
        if (p.uri != null) startAttachmentUpload(p.uri)
        onConsumeIncomingPayload()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            showPlusSheet = false
            startAttachmentUpload(uri)
        }
    }

    val bgApp = when (themeIdx) { 1 -> Color(0xFFFAF8F5); 2 -> Color(0xFF0B0E14); else -> Color(0xFFF3F6FB) }
    val bgCard = when (themeIdx) { 1 -> Color(0xFFFFFFFF); 2 -> Color(0xFF131822); else -> Color(0xFFFFFFFF) }
    val bgSubtle = when (themeIdx) { 1 -> Color(0xFFF2EFE9); 2 -> Color(0xFF1B2230); else -> Color(0xFFEDF2F9) }
    val ink1 = when (themeIdx) { 1 -> Color(0xFF1C1917); 2 -> Color(0xFFF3F4F6); else -> Color(0xFF0F172A) }
    val ink2 = when (themeIdx) { 1 -> Color(0xFF57534E); 2 -> Color(0xFF9CA3AF); else -> Color(0xFF475569) }
    val accent = if (themeIdx == 2) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val emerald = if (themeIdx == 2) Color(0xFF34D399) else Color(0xFF059669)
    val borderCol = if (themeIdx == 2) Color(0x22FFFFFF) else Color(0x180F172A)

    val models = remember {
        listOf(
            "auto" to "Otomatis · 3-Cortex",
            "claude-haiku-5-5" to "Claude Haiku 5.5",
            "gpt-6-luna" to "GPT-6 Luna",
            "gemini-3.5-flash-lite" to "Gemini 3.5 Lite (Rp 0)",
            "claude-sonnet-5-5" to "Claude Sonnet 5.5",
            "gpt-6.2-sol" to "GPT-6.2 Sol",
            "council" to "Sidang 3-Cortex"
        )
    }
    val gems = remember {
        listOf(
            "✦ Utama" to "",
            "💻 Arsitek Kode" to "Fokus sebagai arsitek perangkat lunak senior: solusi bersih, efisien, dan teruji.",
            "❤️ Konteks Gayuh Health" to "Kaitkan analisis dengan kondisi fisiologi BioLab/Gayuh Health terbaru saya di memori.",
            "✍️ Editor" to "Tulis dan poles bahasa agar jernih, tajam, hangat, dan bebas basa-basi.",
            "🔬 Riset" to "Bedah secara sistematis dengan angka konkret, tabel perbandingan bila relevan, trade-off, dan kesimpulan tegas."
        )
    }

    fun submitPrompt(rawQ: String, overrideModel: String? = null, modality: String = "text", skipUserBubble: Boolean = false) {
        val q = rawQ.trim()
        if (q.isEmpty() || isSending || isCopyingAttachment) return
        if (secret.isBlank()) {
            showSettings = true
            showToast("Masukkan kunci Cloud sekali saja.")
            return
        }
        onStopVoice()

        val useModel = overrideModel ?: selectedModel
        val att = pendingAttachment
        pendingAttachment = null
        val enrichedQ = if (att?.inlineText != null) "[Lampiran ${att.displayName}]:\n${att.inlineText}\n\nPertanyaan: $q" else q

        val curTh = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
        val priorPairs = curTh.turns.map { it.isUser to it.text }
        val uTurn = SynapseTurn("u_" + UUID.randomUUID().toString(), true, if (att != null) "📎 ${att.displayName}\n$q" else q)
        val aId = "a_" + UUID.randomUUID().toString()
        val aTurn = SynapseTurn(aId, false, "", SynapseCloudClient.friendlyModel(useModel) + " · Menyusun...")
        val nextTitle = if (curTh.turns.isEmpty()) q.take(40) else curTh.title
        val nextTurns = if (skipUserBubble) curTh.turns + aTurn else curTh.turns + uTurn + aTurn

        threads = threads.map { if (it.id == curTh.id) it.copy(title = nextTitle, turns = nextTurns) else it }
        persistThreadsAsync(curTh.id)
        isSending = true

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
                    onStreamDelta = { partialClean ->
                        threads = threads.map { th ->
                            if (th.id == curTh.id) th.copy(turns = th.turns.map { m -> if (m.id == aId) m.copy(text = partialClean) else m }) else th
                        }
                    }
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
                                    visualBlocksJson = res.visualBlocksJson
                                )
                            } else m
                        }
                    )
                } else th
            }
            persistThreadsAsync(curTh.id)
            isSending = false
            if (showLiveOverlay || modality == "voice") onSpeak(res.answer, showLiveOverlay)
        }
    }

    SideEffect {
        bindVoiceReceiver { spoken ->
            if (showLiveOverlay) submitPrompt(spoken, modality = "voice")
            else input = if (input.isBlank()) spoken else "$input $spoken"
        }
    }

    LaunchedEffect(activeThread.turns.size, threadsLoaded) {
        if (threadsLoaded && activeThread.turns.isNotEmpty()) {
            listState.animateScrollToItem(activeThread.turns.lastIndex)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(bgApp).imePadding()) {
        LiquidTopDownHeroStage(
            bgColor = bgApp,
            compact = activeThread.turns.isNotEmpty() && !forceExpandCanopy,
            isActiveEnergy = isSending || voiceState == "LISTENING" || voiceState == "SPEAKING",
            isLightStatusBar = isLightStatusBar,
            expandedHeight = 365.dp,
            compactHeight = 88.dp,
            onClickCompact = { forceExpandCanopy = !forceExpandCanopy }
        )

        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            // 1. Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bgCard.copy(alpha = 0.85f))
                            .border(1.dp, borderCol, CircleShape)
                            .clickable { showDrawer = !showDrawer }
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Text("☰", color = ink1, fontSize = 16.sp)
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bgCard.copy(alpha = 0.85f))
                            .border(1.dp, borderCol, CircleShape)
                            .clickable {
                                val nId = "th_" + UUID.randomUUID().toString().take(8)
                                threads = listOf(SynapseChatThread(nId, "Percakapan Baru", false, emptyList())) + threads
                                activeThreadId = nId
                                showDrawer = false
                                persistThreadsAsync(nId)
                            }
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Text("+", color = ink1, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Box {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bgCard.copy(alpha = 0.88f))
                            .border(1.dp, borderCol, CircleShape)
                            .clickable { showModelMenu = true }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (secret.isNotBlank()) emerald else Color(0xFFF59E0B))
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = models.firstOrNull { it.first == selectedModel }?.second ?: "Nexus Synapse",
                            color = ink1,
                            fontSize = 12.4.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("▾", color = ink2, fontSize = 11.sp)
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

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bgCard.copy(alpha = 0.85f))
                            .border(1.dp, borderCol, CircleShape)
                            .clickable {
                                themeIdx = (themeIdx + 1) % 3
                                prefs.edit().putInt("theme_idx", themeIdx).apply()
                            }
                            .padding(horizontal = 9.dp, vertical = 7.dp)
                    ) {
                        Text(when (themeIdx) { 1 -> "📜"; 2 -> "☀"; else -> "☾" }, color = ink1, fontSize = 14.5.sp)
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bgCard.copy(alpha = 0.85f))
                            .border(1.dp, borderCol, CircleShape)
                            .clickable {
                                showSettings = true
                                scope.launch { vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret) }
                            }
                            .padding(horizontal = 9.dp, vertical = 7.dp)
                    ) {
                        Text("⚙", color = ink1, fontSize = 14.5.sp)
                    }
                }
            }

            // 2. Sticky Focus / Gem Chips Bar with smooth horizontal padding & right edge scroll fade
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 6.dp)
            ) {
                LazyRow(
                    contentPadding = PaddingValues(start = 14.dp, end = 34.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(gems) { idx, (lbl, _) ->
                        val sel = idx == selectedGemIdx
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (sel) accent.copy(alpha = 0.16f) else bgCard.copy(alpha = 0.90f))
                                .border(1.dp, if (sel) accent else borderCol, CircleShape)
                                .clickable { selectedGemIdx = idx }
                                .padding(horizontal = 13.dp, vertical = 6.5.dp)
                        ) {
                            Text(
                                text = lbl,
                                color = if (sel) accent else ink2,
                                fontSize = 12.2.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(26.dp)
                        .height(34.dp)
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, bgApp)))
                )
            }

            // 3. Collapsible Thread Drawer with Rotation-Safe 4.5s Soft-Delete Undo
            AnimatedVisibility(visible = showDrawer) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(bgCard)
                        .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                        .padding(13.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Cari riwayat obrolan...", fontSize = 13.sp) },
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
                                    text = (if (th.pinned) "★ " else "") + th.title,
                                    color = if (th.id == activeThread.id) accent else ink1,
                                    fontSize = 13.3.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "★",
                                        color = if (th.pinned) Color(0xFFD97706) else ink2,
                                        fontSize = 13.5.sp,
                                        modifier = Modifier.clickable {
                                            threads = threads.map { if (it.id == th.id) it.copy(pinned = !it.pinned) else it }
                                            persistThreadsAsync(th.id)
                                        }
                                    )
                                    if (threads.size > 1) {
                                        Text(
                                            text = "✕",
                                            color = ink2,
                                            fontSize = 13.5.sp,
                                            modifier = Modifier.clickable {
                                                stashedDeletedThread = th
                                                undoDeadlineElapsedMs = SystemClock.elapsedRealtime() + 4500L
                                                val rem = threads.filterNot { it.id == th.id }
                                                threads = rem
                                                if (activeThreadId == th.id) activeThreadId = rem.first().id
                                                persistThreadsAsync()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                }
            }

            // 4. Strictly Clipped Content Viewport (100% eliminates text slicing under Focus Chips or Bottom Composer!)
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
                            .padding(horizontal = 24.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Spacer(Modifier.height(170.dp))
                        Text(
                            text = "Halo, Gayuh!\nAda yang bisa dibantu?",
                            color = ink1,
                            fontSize = 28.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (incognito) "Mode Tanpa Memori aktif — obrolan ini tidak disimpan ke brankas vektor."
                            else "Terhubung ke Memori Vektor Global 1024-d lintas semua model & aplikasi.",
                            color = ink2,
                            fontSize = 12.6.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(18.dp))
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        itemsIndexed(activeThread.turns, key = { _, item -> item.id }) { idx, turn ->
                            if (turn.isUser) {
                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    Box(
                                        modifier = Modifier
                                            .widthIn(max = 315.dp)
                                            .clip(RoundedCornerShape(20.dp, 20.dp, 5.dp, 20.dp))
                                            .background(if (themeIdx == 2) Color(0xFF1E293B) else bgCard)
                                            .border(1.dp, borderCol, RoundedCornerShape(20.dp, 20.dp, 5.dp, 20.dp))
                                            .padding(horizontal = 15.dp, vertical = 11.dp)
                                    ) {
                                        Text(turn.text, color = ink1, fontSize = 15.sp, lineHeight = 22.sp)
                                    }
                                }
                            } else {
                                // Structured SynapseResponseCard
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(bgCard)
                                        .border(1.dp, borderCol, RoundedCornerShape(22.dp))
                                        .padding(horizontal = 15.dp, vertical = 14.dp)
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
                                            Box(
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .background(Brush.linearGradient(listOf(Color(0xFF60A5FA), Color(0xFF4F46E5))))
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = turn.meta.ifBlank { "Nexus Synapse" },
                                                color = ink2,
                                                fontSize = 11.4.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (turn.memoryBadge.isNotBlank()) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(emerald.copy(alpha = 0.14f))
                                                    .border(1.dp, emerald.copy(alpha = 0.45f), CircleShape)
                                                    .clickable {
                                                        showMemoryExplorer = true
                                                        refreshVaultExplorer()
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Text(
                                                    text = "🧠 " + turn.memoryBadge,
                                                    color = emerald,
                                                    fontSize = 10.4.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(10.dp))

                                    if (turn.text.isBlank()) {
                                        Text("Menyusun jawaban...", color = ink2, fontSize = 14.5.sp)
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

                                    if (turn.text.isNotBlank()) {
                                        Spacer(Modifier.height(12.dp))
                                        val prevUserQ = activeThread.turns.take(idx).lastOrNull { it.isUser }?.text.orEmpty()

                                        Box(modifier = Modifier.fillMaxWidth()) {
                                            LazyRow(
                                                contentPadding = PaddingValues(end = 22.dp),
                                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                item {
                                                    ActionChipPill("🔊 Suara", ink2, bgSubtle) { onSpeak(turn.text, false) }
                                                }
                                                item {
                                                    ActionChipPill("📋 Salin", ink2, bgSubtle) {
                                                        clipboard.setText(AnnotatedString(SynapseMarkdownAst.stripMarkdownPlain(turn.text)))
                                                        showToast("Jawaban disalin")
                                                    }
                                                }
                                                item {
                                                    Box {
                                                        ActionChipPill("🔄 Ubah Gaya", ink2, bgSubtle) { modifyMenuTurnId = turn.id }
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
                                                        ActionChipPill("✦ Tanya Claude", accent, accent.copy(alpha = 0.11f), bold = true) {
                                                            submitPrompt(prevUserQ, "claude-sonnet-5-5", skipUserBubble = true)
                                                        }
                                                    }
                                                    item {
                                                        ActionChipPill("✦ Tanya GPT", accent, accent.copy(alpha = 0.11f), bold = true) {
                                                            submitPrompt(prevUserQ, "gpt-6-luna", skipUserBubble = true)
                                                        }
                                                    }
                                                    item {
                                                        ActionChipPill("⚖️ Sidang 3-Cortex", accent, accent.copy(alpha = 0.11f), bold = true) {
                                                            submitPrompt(prevUserQ, "council", skipUserBubble = true)
                                                        }
                                                    }
                                                }
                                                item {
                                                    ActionChipPill("📌 Pin Memori", ink2, bgSubtle) {
                                                        pinDialogDraft = "GLOBAL" to SynapseAiCleaner.extractPinFact(turn.text)
                                                    }
                                                }
                                                item {
                                                    ActionChipPill("📄 Simpan PDF", ink2, bgSubtle) {
                                                        scope.launch {
                                                            SynapsePdfExporter.exportTurnToPdfDownloads(context, activeThread.title, turn.text, turn.meta)
                                                                .onSuccess { fName -> showToast("Tersimpan di Unduhan: $fName") }
                                                                .onFailure { e -> showToast("Gagal ekspor PDF: ${e.message}") }
                                                        }
                                                    }
                                                }
                                                item {
                                                    ActionChipPill("🪟 Canvas", ink2, bgSubtle) {
                                                        canvasPreview = "md" to turn.text
                                                    }
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.CenterEnd)
                                                    .width(20.dp)
                                                    .height(28.dp)
                                                    .background(Brush.horizontalGradient(listOf(Color.Transparent, bgCard)))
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
                        Text(toastMsg, color = bgCard, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            AnimatedVisibility(visible = showPlusSheet) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(bgCard)
                        .border(1.dp, borderCol, RoundedCornerShape(22.dp))
                        .padding(13.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { filePickerLauncher.launch("image/*") }, modifier = Modifier.weight(1f)) {
                            Text("🖼️ Galeri", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { filePickerLauncher.launch("*/*") }, modifier = Modifier.weight(1f)) {
                            Text("📄 Berkas / Kode", fontSize = 12.sp)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                showPlusSheet = false
                                selectedGemIdx = 2
                                if (input.isBlank()) input = "Berdasarkan data Gayuh Health terbaruku hari ini, "
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("❤️ Gayuh Health", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                showPlusSheet = false
                                showMemoryExplorer = true
                                refreshVaultExplorer()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("🧠 Kelola Memori", fontSize = 12.sp)
                        }
                    }
                }
            }

            // 5. Two-Row Ergonomic Bottom Composer Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(bgCard)
                    .border(1.dp, borderCol, RoundedCornerShape(26.dp))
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
                        Text("Mengunggah & menyiapkan lampiran...", color = ink2, fontSize = 12.2.sp)
                        Text(
                            text = "✕ Batal",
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
                            .background(accent.copy(alpha = 0.10f))
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "📎 ${pendingAttachment?.displayName}",
                            color = accent,
                            fontSize = 12.2.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "✕",
                            color = ink2,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clickable { pendingAttachment = null }
                        )
                    }
                }

                Box(modifier = Modifier.fillMaxWidth()) {
                    if (input.isEmpty()) {
                        Text("Tanya apa saja ke Nexus Synapse...", color = ink2, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = TextStyle(color = ink1, fontSize = 15.2.sp, lineHeight = 21.sp),
                        cursorBrush = SolidColor(accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            val q = input
                            input = ""
                            submitPrompt(q)
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 26.dp, max = 112.dp)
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
                            Text("+", color = ink1, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }

                        val memColor = if (incognito) Color(0xFFD97706) else emerald
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(memColor.copy(alpha = 0.14f))
                                .border(1.dp, memColor.copy(alpha = 0.40f), CircleShape)
                                .clickable {
                                    incognito = !incognito
                                    showToast(
                                        if (incognito) "Mode Tanpa Memori aktif (obrolan tidak disimpan)"
                                        else "Memori Vektor Global aktif kembali"
                                    )
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (incognito) "Tanpa Memori" else "Memori Aktif",
                                color = memColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(bgSubtle)
                                .clickable {
                                    showMemoryExplorer = true
                                    refreshVaultExplorer()
                                }
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                        ) {
                            Text("🧠 Brankas", color = ink2, fontSize = 11.6.sp, fontWeight = FontWeight.SemiBold)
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
                                .background(bgSubtle)
                                .clickable { onStartListening() },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("🎙", fontSize = 13.5.sp)
                        }

                        if (input.isNotBlank() || pendingAttachment != null) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(accent)
                                    .clickable(enabled = !isSending && !isCopyingAttachment) {
                                        val q = input.ifBlank { "Analisis lampiran ini." }
                                        input = ""
                                        submitPrompt(q)
                                    }
                                    .padding(horizontal = 15.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Kirim ↑", color = Color.White, fontSize = 12.6.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(accent)
                                    .clickable {
                                        showLiveOverlay = true
                                        onStartListening()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("✦ Live", color = Color.White, fontSize = 12.6.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (showLiveOverlay) {
            Box(modifier = Modifier.fillMaxSize().background(Color(0xFF080C14))) {
                LiquidTopDownHeroStage(
                    bgColor = Color(0xFF080C14),
                    compact = false,
                    isActiveEnergy = voiceState == "LISTENING" || voiceState == "SPEAKING" || isSending,
                    isLightStatusBar = false,
                    expandedHeight = 390.dp
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .systemBarsPadding()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("✦ Synapse Live · 3-Cortex", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            text = if (handsFreeLive) "Hands-Free: ON" else "Hands-Free: OFF",
                            color = Color(0xFF93C5FD),
                            fontSize = 12.5.sp,
                            modifier = Modifier.clickable {
                                handsFreeLive = !handsFreeLive
                                onSetHandsFree(handsFreeLive)
                            }
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.height(165.dp))
                        Text(
                            text = when (voiceState) {
                                "LISTENING" -> "Mendengarkan... silakan bicara"
                                "THINKING" -> "3-Cortex sedang memikirkan..."
                                "SPEAKING" -> "Berbicara (ketuk Bicara untuk sela / Tahan untuk jeda)"
                                else -> "Ketuk Bicara untuk mulai ngobrol"
                            },
                            color = Color(0xFF93C5FD),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        val liveTxt = activeThread.turns.lastOrNull { !it.isUser }?.text
                            ?.let { SynapseMarkdownAst.stripMarkdownPlain(it) }
                            ?.takeIf { it.isNotBlank() }
                            ?: partialCaption.ifBlank { "Diskusi suara dua arah Bahasa Indonesia dengan Memori Vektor Global 1024-d." }
                        Text(
                            text = liveTxt,
                            color = Color(0xFFE2E8F0),
                            fontSize = 15.5.sp,
                            lineHeight = 23.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 7,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { onStartListening() }) { Text("🎙 Bicara") }
                        OutlinedButton(onClick = { onStopVoice() }) { Text("⏸ Tahan") }
                        Button(
                            onClick = { onStopVoice(); showLiveOverlay = false },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48))
                        ) {
                            Text("✕ Akhiri")
                        }
                    }
                }
            }
        }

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
                    Text("🪟 Canvas (${lang.uppercase()})", color = ink1, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                SynapsePdfExporter.exportTurnToPdfDownloads(context, activeThread.title, code, "Canvas ${lang.uppercase()}")
                                    .onSuccess { fName -> showToast("Tersimpan di Unduhan: $fName") }
                                    .onFailure { e -> showToast("Gagal ekspor PDF: ${e.message}") }
                            }
                        }) {
                            Text("📄 PDF", fontSize = 12.sp)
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
                            label = { Text("Fakta yang dikunci lintas semua model") },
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

        if (showMemoryExplorer) {
            GlobalMemoryExplorerSheet(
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
                borderCol = borderCol,
                onClose = { showMemoryExplorer = false },
                onRefresh = { refreshVaultExplorer() },
                onAddMemory = { domain, fact ->
                    pinDialogDraft = domain to fact
                },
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
                        if (cloud.togglePinHabit(baseUrl, secret, item.id, !item.pinned)) {
                            refreshVaultExplorer()
                        }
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
                }
            )
        }

        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("Nexus Synapse v1.1 · Koneksi Cloud") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("Endpoint 3-Cortex") }, singleLine = true)
                        OutlinedTextField(
                            value = secret,
                            onValueChange = { secret = it },
                            label = { Text("DEVICE_HMAC_SECRET atau BIOLAB_SYNC_TOKEN") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true
                        )
                        Text(vaultSummaryText, fontSize = 12.sp, color = ink2)
                        OutlinedButton(onClick = { scope.launch { vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret) } }) {
                            Text("Uji & Muat Status Memori", fontSize = 12.sp)
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        prefs.edit().putString("base_url", baseUrl.trim()).putString("hmac_secret", secret.trim()).apply()
                        showSettings = false
                        showToast("Kunci Cloud tersimpan")
                    }) {
                        Text("Simpan")
                    }
                }
            )
        }
    }
}

@Composable
private fun ActionChipPill(
    label: String,
    textColor: Color,
    bgColor: Color,
    bold: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.6.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun GlobalMemoryExplorerSheet(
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
    borderCol: Color,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onAddMemory: (String, String) -> Unit,
    onConsolidate: () -> Unit,
    onTogglePin: (VaultHabitItem) -> Unit,
    onEditHabit: (VaultHabitItem, String) -> Unit,
    onDeleteHabit: (VaultHabitItem) -> Unit,
    onArchiveVector: (VaultVectorItem) -> Unit
) {
    var editingHabit by remember { mutableStateOf<VaultHabitItem?>(null) }
    var editDraft by remember { mutableStateOf("") }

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
                Text("🧠 Brankas Memori Vektor Global", color = ink1, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Berlaku lintas semua LLM, percakapan & aplikasi", color = ink2, fontSize = 11.6.sp)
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
                Text(snapshot.summaryLine, color = emerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onAddMemory("GLOBAL", "") }, modifier = Modifier.weight(1f)) {
                Text("+ Tambah Fakta", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onConsolidate, enabled = !isLoading, modifier = Modifier.weight(1f)) {
                Text("✨ Konsolidasi", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onRefresh, enabled = !isLoading) {
                Text("↻", fontSize = 13.sp)
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Cari jadwal, aturan, atau vektor 1024-d...", fontSize = 13.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (isLoading && snapshot == null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = accent)
            }
        } else {
            val filteredHabits = snapshot?.habits.orEmpty().filter {
                searchQuery.isBlank() || it.cleanFact.contains(searchQuery, true) || it.domainScope.contains(searchQuery, true)
            }
            val filteredVectors = snapshot?.vectors.orEmpty().filter {
                searchQuery.isBlank() || it.summary.contains(searchQuery, true) || it.title.contains(searchQuery, true)
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                item {
                    Text(
                        text = "FAKTA KANON TERVALIDASI (${filteredHabits.size})",
                        color = ink2,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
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
                                    Text("📌 PINNED", color = Color(0xFFD97706), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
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

                item {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "MEMORI VEKTOR SEMANTIK 1024-D (${filteredVectors.size})",
                        color = ink2,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(filteredVectors, key = { "vec_${it.id}" }) { v ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(bgCard)
                            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = v.title,
                                color = ink1,
                                fontSize = 12.6.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Arsipkan",
                                color = Color(0xFFE11D48),
                                fontSize = 11.4.sp,
                                modifier = Modifier.clickable { onArchiveVector(v) }
                            )
                        }
                        Text(v.summary, color = ink2, fontSize = 12.8.sp, lineHeight = 18.5.sp)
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

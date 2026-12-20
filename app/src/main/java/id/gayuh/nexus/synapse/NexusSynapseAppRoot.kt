package id.gayuh.nexus.synapse

import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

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

    var isDaylightTheme by rememberSaveable { mutableStateOf(prefs.getBoolean("daylight_pearl_v12", false)) }
    var baseUrl by rememberSaveable {
        val rawSaved = prefs.getString("base_url", PRODUCTION_NEXUS_URL)
        val normalized = normalizeProductionNexusUrl(rawSaved)
        if (rawSaved != null && rawSaved.trim().trimEnd('/') != normalized) {
            prefs.edit().putString("base_url", normalized).apply()
        }
        mutableStateOf(normalized)
    }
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
    var showNotificationRules by rememberSaveable { mutableStateOf(false) }
    var showMemoryExplorer by rememberSaveable { mutableStateOf(false) }
    var vaultInitialTab by rememberSaveable { mutableIntStateOf(0) }
    var showLiveOverlay by rememberSaveable { mutableStateOf(false) }
    var expandFocusCoachCard by rememberSaveable { mutableStateOf(false) }
    var modifyMenuTurnId by remember { mutableStateOf<String?>(null) }
    var canvasPreview by remember { mutableStateOf<Pair<String, String>?>(null) }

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
    var vaultSummaryText by remember { mutableStateOf("Ketuk Muat Status untuk memeriksa kuota dan memori vektor.") }
    var toastMsg by remember { mutableStateOf("") }

    var threads by remember { mutableStateOf(listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList()))) }
    var activeThreadId by rememberSaveable { mutableStateOf("th_init") }
    var threadsLoaded by remember { mutableStateOf(false) }

    var stashedDeletedThread by remember { mutableStateOf<SynapseChatThread?>(null) }
    var undoDeadlineElapsedMs by rememberSaveable { mutableLongStateOf(0L) }
    var undoRemainingDecisec by rememberSaveable { mutableIntStateOf(0) }

    val activeThread = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
    val isInActiveChat = activeThread.turns.isNotEmpty()
    val listState = rememberLazyListState()
    val liveComposerLinks = remember(input) { SynapseClientLinkPrefetcher.detectUrlsInText(input) }
    val opticalBackdrop = rememberSynapseOpticalBackdropState()

    SideEffect { onSyncStatusBarLight(isDaylightTheme) }

    val pal = remember(isDaylightTheme) { buildSynapseSurfacePalette(isDaylightTheme) }
    val materialScheme = remember(pal) { buildSynapseMaterialColorScheme(pal) }
    val models = SYNAPSE_MODELS_CATALOG
    val gems = SYNAPSE_GEMS_CATALOG

    fun showToast(msg: String) {
        toastMsg = msg
        scope.launch { delay(3600L); if (toastMsg == msg) toastMsg = "" }
    }

    fun persistThreadsAsync(onlyId: String? = null) {
        val snapshot = threads
        scope.launch { SynapseThreadStore.saveThreadsAsync(context, snapshot, onlyId) }
    }

    fun goToHomeStage() {
        voiceEngine?.stopAll()
        showMemoryExplorer = false
        showSettings = false
        showLiveOverlay = false
        showPlusSheet = false
        canvasPreview = null
        pinDialogDraft = null
        val existingEmpty = threads.firstOrNull { it.turns.isEmpty() }
        if (existingEmpty != null) {
            activeThreadId = existingEmpty.id
        } else {
            val nId = "th_" + UUID.randomUUID().toString().take(8)
            threads = listOf(SynapseChatThread(nId, "Percakapan Baru", false, emptyList())) + threads
            activeThreadId = nId
            persistThreadsAsync(nId)
        }
        scope.launch { drawerState.close() }
    }

    fun startFreshConversation() {
        goToHomeStage()
    }

    fun refreshVaultExplorer() {
        if (secret.isBlank()) { showSettings = true; return }
        refreshVaultAndGraphCoroutine(
            scope, cloud, baseUrl, secret, { isLoadingVault = it },
            { snap -> vaultSnapshot = snap; vaultSummaryText = snap.summaryLine; snap.proactiveCoach?.let { coachPulse = it } },
            { wikiGraphPayload = it }, { showToast(it) }
        )
    }

    // Native Android Predictive Back & Edge-Swipe Back Hierarchy
    val canInterceptBack = pinDialogDraft != null || canvasPreview != null || showLiveOverlay ||
        showNotificationRules || showSettings || showMemoryExplorer || showPlusSheet || drawerState.isOpen || isInActiveChat

    BackHandler(enabled = canInterceptBack) {
        when {
            pinDialogDraft != null -> pinDialogDraft = null
            canvasPreview != null -> canvasPreview = null
            showLiveOverlay -> { voiceEngine?.stopAll(); showLiveOverlay = false }
            showNotificationRules -> showNotificationRules = false
            showSettings -> showSettings = false
            showMemoryExplorer -> showMemoryExplorer = false
            showPlusSheet -> showPlusSheet = false
            drawerState.isOpen -> scope.launch { drawerState.close() }
            isInActiveChat -> goToHomeStage()
        }
    }

    LaunchedEffect(Unit) {
        val loaded = SynapseThreadStore.loadThreadsAsync(context, prefs)
        threads = loaded
        if (loaded.none { it.id == activeThreadId }) activeThreadId = loaded.first().id
        threadsLoaded = true
    }

    LaunchedEffect(secret, baseUrl) {
        if (secret.isNotBlank()) {
            launch { cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).onSuccess { coachPulse = it } }
            launch { cloud.fetchWikiGraph(baseUrl, secret).onSuccess { wikiGraphPayload = it } }
        }
    }

    LaunchedEffect(undoDeadlineElapsedMs) {
        if (undoDeadlineElapsedMs <= 0L) { undoRemainingDecisec = 0; return@LaunchedEffect }
        while (true) {
            val leftMs = undoDeadlineElapsedMs - SystemClock.elapsedRealtime()
            if (leftMs <= 0L) {
                undoRemainingDecisec = 0; undoDeadlineElapsedMs = 0L; stashedDeletedThread = null; break
            }
            undoRemainingDecisec = ((leftMs + 99L) / 100L).toInt()
            delay(100L)
        }
    }

    fun startAttachmentUpload(uri: Uri) {
        uploadJob?.cancel()
        uploadJob = uploadAttachmentToR2Coroutine(
            scope, cloud, uri, baseUrl, secret, { isCopyingAttachment = it },
            { pendingAttachment = it }, { uploadJob = null }, { showToast(it) }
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
        if (secret.isBlank()) { showSettings = true; showToast("Masukkan kunci Cloud sekali saja."); return }
        voiceEngine?.stopAll()

        val useModel = SynapseCloudClient.sanitizeClientModelId(overrideModel ?: selectedModel)
        val att = pendingAttachment
        pendingAttachment = null
        val enrichedQ = if (att?.inlineText != null) {
            val header = SynapseDocumentExtractor.buildPromptHeader(att.displayName, att.sizeBytes, att.isTruncated)
            "$header\n${att.inlineText}\n\nPertanyaan: $q"
        } else q
        val detectedInQ = SynapseClientLinkPrefetcher.detectUrlsInText(q)

        val curTh = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
        val priorPairs = curTh.turns.map { it.isUser to it.text }
        val uTurn = SynapseTurn("u_" + UUID.randomUUID().toString(), true, if (att != null) "Lampiran: ${att.displayName}\n$q" else q)
        val aId = "a_" + UUID.randomUUID().toString()
        val initialStatus = if (detectedInQ.isNotEmpty()) "Membaca ${detectedInQ.first().label}..." else SynapseCloudClient.friendlyModel(useModel) + " · Menyusun..."
        val aTurn = SynapseTurn(aId, false, "", initialStatus)
        val nextTitle = if (curTh.turns.isEmpty()) q.replace(Regex("https?://\\S+"), "Analisis Tautan").trim().take(44).ifBlank { "Analisis Tautan" } else curTh.title
        val nextTurns = if (skipUserBubble) curTh.turns + aTurn else curTh.turns + uTurn + aTurn

        threads = threads.map { if (it.id == curTh.id) it.copy(title = nextTitle, turns = nextTurns) else it }
        persistThreadsAsync(curTh.id)
        isSending = true
        val shouldSpeakLive = showLiveOverlay || modality == "voice" || autoReadChatTts

        executeSynapseTurnCoroutine(
            scope = scope, cloud = cloud, voiceEngine = voiceEngine, baseUrl = baseUrl, secret = secret,
            rawCleanedQuestion = q, enrichedQuestion = enrichedQ, useModel = useModel, gemSystemHint = gems[selectedGemIdx].second,
            priorPairs = priorPairs, incognito = incognito, requestPdfR2 = requestPdfR2, attachmentR2Key = att?.r2Key,
            modality = modality, sttAlternatives = sttAlternatives, detectedInQ = detectedInQ,
            targetThreadId = curTh.id, assistantTurnId = aId, shouldSpeakLive = shouldSpeakLive,
            isLiveVoiceMode = showLiveOverlay || modality == "voice",
            onSetReadingExternalLinks = { isReadingExternalLinks = it },
            onStreamPartialText = { partialClean ->
                threads = threads.map { th ->
                    if (th.id == curTh.id) th.copy(turns = th.turns.map { m -> if (m.id == aId) m.copy(text = partialClean) else m }) else th
                }
            },
            onFinalizeTurn = { res, finalLinksJson ->
                threads = threads.map { th ->
                    if (th.id == curTh.id) {
                        th.copy(turns = th.turns.map { m ->
                            if (m.id == aId) m.copy(
                                text = res.answer, meta = res.meta, memoryBadge = res.memoryBadge,
                                visualBlocksJson = res.visualBlocksJson, artifactsJson = res.artifactsJson,
                                androidActionsJson = res.androidActionsJson, detectedLinksJson = finalLinksJson
                            ) else m
                        })
                    } else th
                }
                persistThreadsAsync(curTh.id)
                isSending = false
            },
            onWikiGraphUpdated = { wikiGraphPayload = it }
        )
    }

    LaunchedEffect(incomingPayload?.nonce, threadsLoaded) {
        if (!threadsLoaded) return@LaunchedEffect
        val p = incomingPayload ?: return@LaunchedEffect
        if (p.startLive) showLiveOverlay = true
        if (p.uri != null) startAttachmentUpload(p.uri)
        if (p.text.isNotBlank()) {
            if (p.autoSubmit && secret.isNotBlank()) submitPrompt(p.text) else input = p.text
        }
        onConsumeIncomingPayload()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { showPlusSheet = false; startAttachmentUpload(uri) }
    }
    val docPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { showPlusSheet = false; startAttachmentUpload(uri) }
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
        if (threadsLoaded && activeThread.turns.isNotEmpty()) listState.scrollToItem(activeThread.turns.lastIndex)
    }

    fun downloadAndOpenR2Artifact(art: SynapseR2Artifact) {
        downloadAndOpenR2VaultFileCoroutine(context, scope, cloud, baseUrl, secret, art) { showToast(it) }
    }

    val noOverlayActive = !showLiveOverlay && !showMemoryExplorer && !showSettings && !showNotificationRules && canvasPreview == null
    val statusTopInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    MaterialTheme(colorScheme = materialScheme) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = noOverlayActive,
            drawerContent = {
                SynapseNavigationDrawerSheet(
                    pal = pal, searchQuery = searchQuery, onSearchQueryChange = { searchQuery = it },
                    showGemsInDrawer = showGemsInDrawer, onToggleGemsInDrawer = { showGemsInDrawer = !showGemsInDrawer },
                    selectedGemIdx = selectedGemIdx, onSelectGem = { idx -> selectedGemIdx = idx; scope.launch { drawerState.close() } },
                    gems = gems, wikiNodeCount = wikiGraphPayload?.totalNodes ?: 0, threads = threads, activeThreadId = activeThread.id,
                    stashedDeletedThread = stashedDeletedThread, undoRemainingDecisec = undoRemainingDecisec, voiceEngine = voiceEngine,
                    onGoHome = { goToHomeStage() },
                    onStartFreshConversation = { startFreshConversation() },
                    onOpenVaultTab = { tab -> scope.launch { drawerState.close() }; vaultInitialTab = tab; showMemoryExplorer = true; refreshVaultExplorer() },
                    onSelectThread = { id -> activeThreadId = id; scope.launch { drawerState.close() } },
                    onTogglePinThread = { id -> threads = threads.map { if (it.id == id) it.copy(pinned = !it.pinned) else it }; persistThreadsAsync(id) },
                    onDeleteThreadWithUndo = { th ->
                        stashedDeletedThread = th
                        undoDeadlineElapsedMs = SystemClock.elapsedRealtime() + 4500L
                        val rem = threads.filterNot { it.id == th.id }
                        if (rem.isEmpty()) {
                            val fresh = SynapseChatThread("th_" + UUID.randomUUID().toString().take(8), "Percakapan Baru", false, emptyList())
                            threads = listOf(fresh); activeThreadId = fresh.id
                        } else {
                            threads = rem; if (activeThreadId == th.id) activeThreadId = rem.first().id
                        }
                        persistThreadsAsync()
                    },
                    onUndoDeleteThread = {
                        stashedDeletedThread?.let { restored ->
                            threads = listOf(restored) + threads.filterNot { it.id == restored.id }
                            activeThreadId = restored.id; persistThreadsAsync(restored.id)
                        }
                        stashedDeletedThread = null; undoDeadlineElapsedMs = 0L
                    },
                    onToggleTheme = {
                        isDaylightTheme = !isDaylightTheme
                        prefs.edit().putBoolean("daylight_pearl_v12", isDaylightTheme).apply()
                    },
                    onOpenSettings = {
                        scope.launch { drawerState.close() }
                        onnxInstalled = voiceEngine?.isOnnxModelInstalled() == true
                        showSettings = true
                        scope.launch { vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret) }
                    }
                )
            }
        ) {
            Box(modifier = Modifier.fillMaxSize().background(pal.bgApp).imePadding()) {
                SynapseChatViewportContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .opticalBackdropSource(opticalBackdrop)
                        .horizontalMenuSwipe(
                            enabled = noOverlayActive && drawerState.isClosed,
                            onSwipeLeft = {
                                vaultInitialTab = 0
                                showMemoryExplorer = true
                                refreshVaultExplorer()
                            },
                            onSwipeRight = {
                                scope.launch { drawerState.open() }
                            }
                        ),
                    topContentPadding = statusTopInset + 72.dp,
                    bottomContentPadding = navBottomInset + 144.dp,
                    pal = pal, activeThread = activeThread, listState = listState, coachPulse = coachPulse,
                    incognito = incognito, expandFocusCoachCard = expandFocusCoachCard,
                    onToggleExpandFocusCoachCard = { expandFocusCoachCard = !expandFocusCoachCard },
                    speakingTurnId = speakingTurnId, voiceState = voiceState, isReadingExternalLinks = isReadingExternalLinks,
                    modifyMenuTurnId = modifyMenuTurnId, onModifyMenuTurnIdChange = { modifyMenuTurnId = it },
                    voiceEngine = voiceEngine,
                    onOpenVaultTab = { tab -> vaultInitialTab = tab; showMemoryExplorer = true; refreshVaultExplorer() },
                    onSubmitPrompt = { rawQ, ovModel, skipBubble -> submitPrompt(rawQ, overrideModel = ovModel, skipUserBubble = skipBubble) },
                    onOpenCanvas = { lang, code -> canvasPreview = lang to code },
                    onDownloadR2Artifact = { art -> downloadAndOpenR2Artifact(art) },
                    onPinDraft = { dom, fact -> pinDialogDraft = dom to fact },
                    onShowToast = { showToast(it) }
                )

                Box(modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()) {
                    SynapseTopHeaderBar(
                        backdrop = opticalBackdrop, pal = pal, secret = secret, models = models,
                        selectedModel = selectedModel, onSelectModel = { selectedModel = it },
                        showModelMenu = showModelMenu, onShowModelMenuChange = { showModelMenu = it },
                        gems = gems, selectedGemIdx = selectedGemIdx, isInActiveChat = isInActiveChat,
                        onToggleDrawer = { scope.launch { if (drawerState.isClosed) drawerState.open() else drawerState.close() } },
                        onGoHome = { goToHomeStage() },
                        onOpenVaultTab = { tab -> vaultInitialTab = tab; showMemoryExplorer = true; refreshVaultExplorer() },
                        onStartFreshConversation = { startFreshConversation() }
                    )
                }

                Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()) {
                    if (toastMsg.isNotBlank()) {
                        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                            Box(modifier = Modifier.clip(CircleShape).background(pal.ink1).padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(text = toastMsg, color = pal.bgApp, style = SynapseTypeTokens.LabelStrong)
                            }
                        }
                    }

                    SynapseBottomToolsAndComposer(
                        backdrop = opticalBackdrop, pal = pal, showPlusSheet = showPlusSheet,
                        onTogglePlusSheet = { showPlusSheet = !showPlusSheet }, onClosePlusSheet = { showPlusSheet = false },
                        requestPdfR2 = requestPdfR2,
                        onToggleRequestPdfR2 = {
                            requestPdfR2 = !requestPdfR2
                            showToast(if (requestPdfR2) "Sintesis Laporan PDF Brankas R2 aktif" else "Sintesis PDF R2 dimatikan")
                        },
                        isCopyingAttachment = isCopyingAttachment, onCancelAttachmentUpload = { uploadJob?.cancel() },
                        pendingAttachment = pendingAttachment, onClearPendingAttachment = { pendingAttachment = null },
                        liveComposerLinks = liveComposerLinks, input = input, onInputChange = { input = it },
                        incognito = incognito,
                        onToggleIncognito = {
                            incognito = !incognito
                            showToast(if (incognito) "Mode Tanpa Memori aktif" else "Memori Hibrida 3-Lapis aktif kembali")
                        },
                        voiceState = voiceState, isSending = isSending,
                        onPickImage = { filePickerLauncher.launch("image/*") },
                        onPickAnyFile = { docPickerLauncher.launch(SynapseDocumentExtractor.SUPPORTED_MIME_TYPES) },
                        onPickDocument = { docPickerLauncher.launch(SynapseDocumentExtractor.SUPPORTED_MIME_TYPES) },
                        onOpenConstellation = { vaultInitialTab = 0; showMemoryExplorer = true; refreshVaultExplorer() },
                        onStartListening = onStartListening,
                        onSendCurrentInput = {
                            val q = input.ifBlank { if (pendingAttachment != null) "Analisis lampiran ini." else "" }
                            if (q.isNotBlank()) {
                                val alts = pendingSttAlternatives; input = ""; pendingSttAlternatives = emptyList()
                                submitPrompt(q, sttAlternatives = alts)
                            }
                        },
                        onLaunchLiveVoiceStage = { showLiveOverlay = true; onStartListening() }
                    )
                }

                NexusSynapseOverlaysHost(
                    pal = pal, prefs = prefs, cloud = cloud, voiceEngine = voiceEngine,
                    baseUrl = baseUrl, onBaseUrlChange = { baseUrl = it }, secret = secret, onSecretChange = { secret = it },
                    activeThread = activeThread, isSending = isSending, voiceState = voiceState,
                    voiceAmplitude01 = voiceAmplitude01, speakingTurnId = speakingTurnId, partialCaption = partialCaption,
                    showLiveOverlay = showLiveOverlay, onCloseLiveOverlay = { showLiveOverlay = false },
                    onGoHome = { goToHomeStage() },
                    handsFreeLive = handsFreeLive, onToggleHandsFreeLive = { handsFreeLive = !handsFreeLive; voiceEngine?.continuousHandsFree = handsFreeLive },
                    onStartListening = onStartListening, canvasPreview = canvasPreview,
                    onOpenCanvas = { lang, code -> canvasPreview = lang to code }, onCloseCanvasPreview = { canvasPreview = null },
                    pinDialogDraft = pinDialogDraft, onSetPinDialogDraft = { pinDialogDraft = it },
                    showMemoryExplorer = showMemoryExplorer, onCloseMemoryExplorer = { showMemoryExplorer = false },
                    vaultInitialTab = vaultInitialTab, vaultSnapshot = vaultSnapshot, wikiGraphPayload = wikiGraphPayload,
                    onWikiGraphPayloadChange = { wikiGraphPayload = it }, isLoadingVault = isLoadingVault,
                    onIsLoadingVaultChange = { isLoadingVault = it }, vaultSearchQuery = vaultSearchQuery,
                    onVaultSearchQueryChange = { vaultSearchQuery = it }, onRefreshVaultExplorer = { refreshVaultExplorer() },
                    onDownloadR2Artifact = { art -> downloadAndOpenR2Artifact(art) },
                    onSubmitPromptSimple = { promptText -> submitPrompt(promptText) },
                    showSettings = showSettings, onCloseSettings = { showSettings = false },
                    vaultSummaryText = vaultSummaryText, onVaultSummaryTextChange = { vaultSummaryText = it },
                    onCoachPulseChange = { coachPulse = it }, preferOnnxTts = preferOnnxTts,
                    onPreferOnnxTtsChange = { preferOnnxTts = it }, autoReadChatTts = autoReadChatTts,
                    onAutoReadChatTtsChange = { autoReadChatTts = it }, ttsRate = ttsRate, onTtsRateChange = { ttsRate = it },
                    ttsPitch = ttsPitch, onTtsPitchChange = { ttsPitch = it }, onnxInstalled = onnxInstalled,
                    onOnnxInstalledChange = { onnxInstalled = it }, onnxVerifiedReady = onnxVerifiedReady,
                    onnxLiveDiagnostics = onnxLiveDiagnostics, isDownloadingOnnx = isDownloadingOnnx,
                    onIsDownloadingOnnxChange = { isDownloadingOnnx = it }, onnxDownloadPct = onnxDownloadPct,
                    onOnnxDownloadPctChange = { onnxDownloadPct = it }, onnxDownloadStatus = onnxDownloadStatus,
                    onOnnxDownloadStatusChange = { onnxDownloadStatus = it }, proactivePushEnabled = proactivePushEnabled,
                    onProactivePushEnabledChange = { proactivePushEnabled = it },
                    showNotificationRules = showNotificationRules,
                    onOpenNotificationRules = { showNotificationRules = true },
                    onCloseNotificationRules = { showNotificationRules = false },
                    onRequestNotifPermission = onRequestNotifPermission, onShowToast = { showToast(it) }
                )
            }
        }
    }
}

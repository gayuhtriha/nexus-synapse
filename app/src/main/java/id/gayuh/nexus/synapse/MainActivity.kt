package id.gayuh.nexus.synapse

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@Immutable
data class SynapseTurn(val id: String, val isUser: Boolean, val text: String, val meta: String = "")

@Immutable
data class SynapseChatThread(val id: String, val title: String, val pinned: Boolean, val turns: List<SynapseTurn>)

class MainActivity : ComponentActivity() {
    private lateinit var cloud: SynapseCloudClient
    private var voice: SynapseMainLooperVoice? = null
    private var liveVoiceState by mutableStateOf("IDLE")
    private var livePartialCaption by mutableStateOf("")
    private var incomingVoiceDispatch: ((String) -> Unit)? = null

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

        val (initialText, initialUri, launchLiveNow) = extractIncomingIntent(intent)
        val prefs = try {
            val mk = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                this, "nexus_synapse_secure_store", mk,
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
                initialSharedText = initialText,
                initialSharedUri = initialUri,
                startInLiveMode = launchLiveNow,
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

    private fun extractIncomingIntent(i: Intent?): Triple<String, Uri?, Boolean> {
        if (i == null) return Triple("", null, false)
        return when (i.action) {
            Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND -> Triple("", null, true)
            Intent.ACTION_PROCESS_TEXT -> {
                val sel = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
                Triple(if (sel.isNotBlank()) "Jelaskan atau analisis teks berikut:\n$sel" else "", null, false)
            }
            Intent.ACTION_SEND -> {
                val txt = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val uri = if (Build.VERSION.SDK_INT >= 33) {
                    i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    i.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                Triple(txt, uri, false)
            }
            else -> Triple("", null, false)
        }
    }

    override fun onStop() {
        if (!isChangingConfigurations) cloud.closeBackgroundSocketGracefully()
        super.onStop()
    }

    override fun onDestroy() {
        voice?.shutdown()
        super.onDestroy()
    }
}

private fun saveThreadsToPrefs(prefs: SharedPreferences, list: List<SynapseChatThread>) {
    val arr = JSONArray()
    list.take(25).forEach { th ->
        val tArr = JSONArray()
        th.turns.takeLast(40).forEach { m ->
            tArr.put(JSONObject().apply { put("id", m.id); put("u", m.isUser); put("t", m.text); put("m", m.meta) })
        }
        arr.put(JSONObject().apply { put("id", th.id); put("title", th.title); put("pin", th.pinned); put("turns", tArr) })
    }
    prefs.edit().putString("saved_threads_v1", arr.toString()).apply()
}

private fun loadThreadsFromPrefs(prefs: SharedPreferences): List<SynapseChatThread> {
    val raw = prefs.getString("saved_threads_v1", "").orEmpty()
    if (raw.isBlank()) return listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList()))
    return runCatching {
        val arr = JSONArray(raw)
        val out = mutableListOf<SynapseChatThread>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val tArr = o.optJSONArray("turns") ?: JSONArray()
            val turns = (0 until tArr.length()).map { j ->
                val mo = tArr.getJSONObject(j)
                SynapseTurn(mo.optString("id", "m_$j"), mo.optBoolean("u"), mo.optString("t"), mo.optString("m"))
            }
            out.add(SynapseChatThread(o.optString("id"), o.optString("title", "Percakapan"), o.optBoolean("pin"), turns))
        }
        out.ifEmpty { listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList())) }
    }.getOrElse { listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList())) }
}

@Composable
fun NexusSynapseGeminiApp(
    prefs: SharedPreferences,
    cloud: SynapseCloudClient,
    initialSharedText: String,
    initialSharedUri: Uri?,
    startInLiveMode: Boolean,
    voiceState: String,
    partialCaption: String,
    bindVoiceReceiver: ((String) -> Unit) -> Unit,
    onStartListening: () -> Unit,
    onSpeak: (String, Boolean) -> Unit,
    onStopVoice: () -> Unit,
    onSetHandsFree: (Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var themeIdx by remember { mutableIntStateOf(prefs.getInt("theme_idx", 0)) }
    var baseUrl by remember { mutableStateOf(prefs.getString("base_url", "https://tricore-nexus.pages.dev") ?: "https://tricore-nexus.pages.dev") }
    var secret by remember { mutableStateOf(prefs.getString("hmac_secret", "") ?: "") }
    var selectedModel by remember { mutableStateOf("auto") }
    var selectedGemIdx by remember { mutableIntStateOf(0) }
    var incognito by remember { mutableStateOf(false) }
    var requestPdfR2 by remember { mutableStateOf(false) }
    var handsFreeLive by remember { mutableStateOf(true) }

    var showDrawer by remember { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    var showPlusSheet by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(secret.isBlank()) }
    var showLiveOverlay by remember { mutableStateOf(startInLiveMode) }
    var modifyMenuTurnId by remember { mutableStateOf<String?>(null) }
    var canvasPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var forceExpandCanopy by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var input by remember { mutableStateOf(initialSharedText) }
    var isSending by remember { mutableStateOf(false) }
    var isCopyingAttachment by remember { mutableStateOf(false) }
    var pendingAttachment by remember { mutableStateOf<SynapseAttachment?>(null) }
    var vaultSummaryText by remember { mutableStateOf("Ketuk Muat Status untuk melihat sisa kuota & memori vektor.") }
    var toastMsg by remember { mutableStateOf("") }
    var undoDeletedThread by remember { mutableStateOf<SynapseChatThread?>(null) }

    var threads by remember { mutableStateOf(loadThreadsFromPrefs(prefs)) }
    var activeThreadId by remember { mutableStateOf(threads.first().id) }
    val activeThread = threads.firstOrNull { it.id == activeThreadId } ?: threads.first()
    val listState = rememberLazyListState()

    fun showToast(msg: String) {
        toastMsg = msg
        scope.launch { delay(3600L); if (toastMsg == msg) toastMsg = "" }
    }

    LaunchedEffect(initialSharedUri) {
        if (initialSharedUri != null) {
            isCopyingAttachment = true
            pendingAttachment = runCatching { cloud.copyAndPrepareAttachment(initialSharedUri, baseUrl, secret) }.getOrNull()
            isCopyingAttachment = false
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            showPlusSheet = false
            scope.launch {
                isCopyingAttachment = true
                pendingAttachment = runCatching { cloud.copyAndPrepareAttachment(uri, baseUrl, secret) }.getOrNull()
                isCopyingAttachment = false
            }
        }
    }

    val bgApp = when (themeIdx) { 1 -> Color(0xFFFAF8F5); 2 -> Color(0xFF0B0E14); else -> Color(0xFFF5F7FA) }
    val bgCard = when (themeIdx) { 1 -> Color(0xFFFFFFFF); 2 -> Color(0xFF131822); else -> Color(0xFFFFFFFF) }
    val bgSubtle = when (themeIdx) { 1 -> Color(0xFFF2EFE9); 2 -> Color(0xFF1B2230); else -> Color(0xFFF1F4F9) }
    val ink1 = when (themeIdx) { 1 -> Color(0xFF1C1917); 2 -> Color(0xFFF3F4F6); else -> Color(0xFF0F172A) }
    val ink2 = when (themeIdx) { 1 -> Color(0xFF57534E); 2 -> Color(0xFF9CA3AF); else -> Color(0xFF475569) }
    val accent = if (themeIdx == 2) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val borderCol = if (themeIdx == 2) Color(0x1FFFFFFF) else Color(0x160F172A)

    val models = listOf(
        "auto" to "Otomatis · 3-Cortex",
        "claude-haiku-5-5" to "Claude Haiku 5.5",
        "gpt-6-luna" to "GPT-6 Luna",
        "gemini-3.5-flash-lite" to "Gemini 3.5 Lite (Rp 0)",
        "claude-sonnet-5-5" to "Claude Sonnet 5.5",
        "gpt-6.2-sol" to "GPT-6.2 Sol",
        "council" to "Sidang 3-Cortex"
    )
    val gems = listOf(
        "✦ Utama" to "",
        "💻 Arsitek Kode" to "Fokus sebagai arsitek perangkat lunak senior: solusi bersih, efisien, dan teruji.",
        "❤️ Konteks Gayuh Health" to "Kaitkan analisis dengan kondisi fisiologi BioLab/Gayuh Health terbaru saya di memori.",
        "✍️ Editor" to "Tulis dan poles bahasa agar jernih, tajam, hangat, dan bebas basa-basi.",
        "🔬 Riset" to "Bedah secara sistematis dengan angka konkret, trade-off, dan kesimpulan tegas."
    )

    fun submitPrompt(rawQ: String, overrideModel: String? = null, modality: String = "text", skipUserBubble: Boolean = false) {
        val q = rawQ.trim()
        if (q.isEmpty() || isSending || isCopyingAttachment) return
        if (secret.isBlank()) { showSettings = true; showToast("Masukkan kunci Cloud sekali saja."); return }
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
        val nextTitle = if (curTh.turns.isEmpty()) q.take(38) else curTh.title
        val nextTurns = if (skipUserBubble) curTh.turns + aTurn else curTh.turns + uTurn + aTurn

        threads = threads.map { if (it.id == curTh.id) it.copy(title = nextTitle, turns = nextTurns) else it }
        saveThreadsToPrefs(prefs, threads)
        isSending = true

        scope.launch {
            val (ans, meta) = runCatching {
                cloud.streamOrAsk3Cortex(
                    baseUrl = baseUrl, secret = secret, question = enrichedQ, model = useModel,
                    gemSystemHint = gems[selectedGemIdx].second, history = priorPairs,
                    incognito = incognito, requestPdfR2 = requestPdfR2, r2Key = att?.r2Key, modality = modality,
                    onStreamDelta = { partialClean ->
                        threads = threads.map { th ->
                            if (th.id == curTh.id) th.copy(turns = th.turns.map { m -> if (m.id == aId) m.copy(text = partialClean) else m }) else th
                        }
                    }
                )
            }.getOrElse { ("Kendala jaringan: ${it.message}" to "Offline") }

            threads = threads.map { th ->
                if (th.id == curTh.id) th.copy(turns = th.turns.map { m -> if (m.id == aId) m.copy(text = ans, meta = meta) else m }) else th
            }
            saveThreadsToPrefs(prefs, threads)
            isSending = false
            if (showLiveOverlay || modality == "voice") onSpeak(ans, showLiveOverlay)
        }
    }

    SideEffect {
        bindVoiceReceiver { spoken ->
            if (showLiveOverlay) submitPrompt(spoken, modality = "voice")
            else input = if (input.isBlank()) spoken else "$input $spoken"
        }
    }

    LaunchedEffect(activeThread.turns.size) {
        if (activeThread.turns.isNotEmpty()) listState.animateScrollToItem(activeThread.turns.lastIndex)
    }

    Box(modifier = Modifier.fillMaxSize().background(bgApp).imePadding()) {
        // 120Hz Top-Half Flowing 3D Liquid Sapphire-Ember Stage (bleeds edge-to-edge from top bezel downward!)
        LiquidTopDownHeroStage(
            bgColor = bgApp,
            compact = activeThread.turns.isNotEmpty() && !forceExpandCanopy,
            isActiveEnergy = isSending || voiceState == "LISTENING" || voiceState == "SPEAKING",
            expandedHeight = 380.dp,
            compactHeight = 96.dp,
            onClickCompact = { forceExpandCanopy = !forceExpandCanopy }
        )

        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.clip(CircleShape).background(bgCard.copy(alpha = 0.78f)).clickable { showDrawer = !showDrawer }.padding(horizontal = 11.dp, vertical = 7.dp)) {
                        Text("☰", color = ink1, fontSize = 17.sp)
                    }
                    Box(modifier = Modifier.clip(CircleShape).background(bgCard.copy(alpha = 0.78f)).clickable {
                        val nId = "th_" + UUID.randomUUID().toString().take(8)
                        threads = listOf(SynapseChatThread(nId, "Percakapan Baru", false, emptyList())) + threads
                        activeThreadId = nId; showDrawer = false
                    }.padding(horizontal = 11.dp, vertical = 7.dp)) {
                        Text("+", color = ink1, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Box {
                    Row(
                        modifier = Modifier.clip(CircleShape).background(bgCard.copy(alpha = 0.82f)).border(1.dp, borderCol, CircleShape)
                            .clickable { showModelMenu = true }.padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(if (secret.isNotBlank()) Color(0xFF10B981) else Color(0xFFF59E0B)))
                        Spacer(Modifier.width(7.dp))
                        Text(models.firstOrNull { it.first == selectedModel }?.second ?: "Nexus Synapse", color = ink1, fontSize = 12.6.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(4.dp))
                        Text("▾", color = ink2, fontSize = 12.sp)
                    }
                    DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                        models.forEach { (id, lbl) ->
                            DropdownMenuItem(text = { Text(lbl, fontWeight = if (id == selectedModel) FontWeight.Bold else FontWeight.Normal) }, onClick = { selectedModel = id; showModelMenu = false })
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.clip(CircleShape).background(bgCard.copy(alpha = 0.78f)).clickable {
                        themeIdx = (themeIdx + 1) % 3
                        prefs.edit().putInt("theme_idx", themeIdx).apply()
                    }.padding(horizontal = 10.dp, vertical = 7.dp)) {
                        Text(when (themeIdx) { 1 -> "📜"; 2 -> "☀"; else -> "☾" }, color = ink1, fontSize = 15.sp)
                    }
                    Box(modifier = Modifier.clip(CircleShape).background(bgCard.copy(alpha = 0.78f)).clickable {
                        showSettings = true
                        scope.launch { vaultSummaryText = cloud.fetchVaultSummary(baseUrl, secret) }
                    }.padding(horizontal = 10.dp, vertical = 7.dp)) {
                        Text("⚙", color = ink1, fontSize = 15.sp)
                    }
                }
            }

            AnimatedVisibility(visible = showDrawer) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(20.dp)).background(bgCard).border(1.dp, borderCol, RoundedCornerShape(20.dp)).padding(13.dp)
                ) {
                    OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = { Text("Cari riwayat obrolan...", fontSize = 13.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (undoDeletedThread != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bgSubtle).padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Percakapan dihapus", color = ink2, fontSize = 12.sp)
                            Text("Urungkan", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                                undoDeletedThread?.let { r -> threads = listOf(r) + threads; activeThreadId = r.id; saveThreadsToPrefs(prefs, threads) }
                                undoDeletedThread = null
                            })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    threads.filter { searchQuery.isBlank() || it.title.contains(searchQuery, true) }.sortedByDescending { it.pinned }.take(10).forEach { th ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { activeThreadId = th.id; showDrawer = false }.padding(vertical = 7.dp, horizontal = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text((if (th.pinned) "★ " else "") + th.title, color = if (th.id == activeThread.id) accent else ink1, fontSize = 13.3.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("★", color = if (th.pinned) Color(0xFFD97706) else ink2, fontSize = 13.sp, modifier = Modifier.clickable {
                                    threads = threads.map { if (it.id == th.id) it.copy(pinned = !it.pinned) else it }; saveThreadsToPrefs(prefs, threads)
                                })
                                if (threads.size > 1) {
                                    Text("✕", color = ink2, fontSize = 13.sp, modifier = Modifier.clickable {
                                        undoDeletedThread = th
                                        val rem = threads.filterNot { it.id == th.id }
                                        threads = rem; if (activeThreadId == th.id) activeThreadId = rem.first().id
                                        saveThreadsToPrefs(prefs, threads)
                                        scope.launch { delay(4500L); if (undoDeletedThread?.id == th.id) undoDeletedThread = null }
                                    })
                                }
                            }
                        }
                    }
                }
            }

            if (activeThread.turns.isEmpty()) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Spacer(Modifier.height(250.dp))
                    Text("Halo, Gayuh!\nAda yang bisa dibantu?", color = ink1, fontSize = 29.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(14.dp))
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        gems.forEachIndexed { idx, (lbl, _) ->
                            val sel = idx == selectedGemIdx
                            Box(
                                modifier = Modifier.clip(CircleShape).background(if (sel) accent.copy(alpha = 0.14f) else bgCard)
                                    .border(1.dp, if (sel) accent else borderCol, CircleShape).clickable { selectedGemIdx = idx }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(lbl, color = if (sel) accent else ink2, fontSize = 11.8.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium)
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    itemsIndexed(activeThread.turns, key = { _, item -> item.id }) { idx, turn ->
                        if (turn.isUser) {
                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                Box(modifier = Modifier.widthIn(max = 310.dp).clip(RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)).background(bgSubtle).padding(horizontal = 15.dp, vertical = 11.dp)) {
                                    Text(turn.text, color = ink1, fontSize = 15.sp, lineHeight = 22.sp)
                                }
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.size(15.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF60A5FA), Color(0xFF4F46E5)))))
                                    Spacer(Modifier.width(8.dp))
                                    Text(turn.meta.ifBlank { "Nexus Synapse" }, color = ink2, fontSize = 11.4.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Spacer(Modifier.height(7.dp))
                                val segments = remember(turn.text) { SynapseAiCleaner.splitCodeSegments(turn.text) }
                                if (segments.isEmpty()) {
                                    Text("Menyusun jawaban...", color = ink2, fontSize = 14.5.sp)
                                } else {
                                    segments.forEach { seg ->
                                        if (seg.isCode) {
                                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF0F172A))) {
                                                Row(modifier = Modifier.fillMaxWidth().background(Color(0x14FFFFFF)).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text(seg.lang.uppercase(), color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                        if (seg.lang in listOf("html", "svg", "xml", "md")) {
                                                            Text("Buka Canvas", color = Color(0xFF60A5FA), fontSize = 11.5.sp, modifier = Modifier.clickable { canvasPreview = seg.lang to seg.content })
                                                        }
                                                        Text("Salin Kode", color = Color(0xFFE2E8F0), fontSize = 11.5.sp, modifier = Modifier.clickable {
                                                            clipboard.setText(AnnotatedString(seg.content)); showToast("Kode disalin")
                                                        })
                                                    }
                                                }
                                                Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp)) {
                                                    Text(seg.content, color = Color(0xFFF8FAFC), fontSize = 12.8.sp, fontFamily = FontFamily.Monospace, lineHeight = 19.sp)
                                                }
                                            }
                                        } else {
                                            Text(seg.content, color = ink1, fontSize = 15.2.sp, lineHeight = 23.2.sp, modifier = Modifier.padding(vertical = 2.dp))
                                        }
                                    }
                                }
                                if (turn.text.isNotBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    val prevUserQ = activeThread.turns.take(idx).lastOrNull { it.isUser }?.text.orEmpty()
                                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text("🔊 Suara", color = ink2, fontSize = 12.sp, modifier = Modifier.clickable { onSpeak(turn.text, false) })
                                        Text("📋 Salin", color = ink2, fontSize = 12.sp, modifier = Modifier.clickable { clipboard.setText(AnnotatedString(turn.text)); showToast("Jawaban disalin") })
                                        Box {
                                            Text("🔄 Ubah Gaya", color = ink2, fontSize = 12.sp, modifier = Modifier.clickable { modifyMenuTurnId = turn.id })
                                            DropdownMenu(expanded = modifyMenuTurnId == turn.id, onDismissRequest = { modifyMenuTurnId = null }) {
                                                listOf(
                                                    "Lebih Ringkas" to "Ringkas jawaban di atas menjadi poin-poin inti.",
                                                    "Lebih Detail" to "Perdalam jawaban di atas dengan contoh konkret.",
                                                    "Lebih Santai" to "Tulis ulang jawaban di atas dengan gaya santai.",
                                                    "Profesional" to "Tulis ulang jawaban di atas dengan gaya eksekutif."
                                                ).forEach { (lbl, instr) ->
                                                    DropdownMenuItem(text = { Text(lbl) }, onClick = { modifyMenuTurnId = null; submitPrompt(instr) })
                                                }
                                            }
                                        }
                                        if (prevUserQ.isNotBlank()) {
                                            Text("Tanya Claude", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { submitPrompt(prevUserQ, "claude-sonnet-5-5", skipUserBubble = true) })
                                            Text("Tanya GPT", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { submitPrompt(prevUserQ, "gpt-6-luna", skipUserBubble = true) })
                                            Text("Sidang 3-Cortex", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { submitPrompt(prevUserQ, "council", skipUserBubble = true) })
                                        }
                                        Text("📌 Pin Memori", color = ink2, fontSize = 12.sp, modifier = Modifier.clickable {
                                            scope.launch { showToast(if (cloud.pinMemoryRule(baseUrl, secret, turn.text.lineSequence().firstOrNull().orEmpty())) "Tersimpan ke memori vektor" else "Gagal menyimpan") }
                                        })
                                        Text("🪟 Canvas", color = ink2, fontSize = 12.sp, modifier = Modifier.clickable { canvasPreview = "md" to turn.text })
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (toastMsg.isNotBlank()) {
                Box(modifier = Modifier.fillMaxWidth().padding(4.dp), contentAlignment = Alignment.Center) {
                    Box(modifier = Modifier.clip(CircleShape).background(ink1).padding(horizontal = 16.dp, vertical = 7.dp)) {
                        Text(toastMsg, color = bgCard, fontSize = 12.2.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            AnimatedVisibility(visible = showPlusSheet) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(22.dp)).background(bgCard).border(1.dp, borderCol, RoundedCornerShape(22.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { filePickerLauncher.launch("image/*") }, modifier = Modifier.weight(1f)) { Text("🖼️ Galeri", fontSize = 12.sp) }
                        OutlinedButton(onClick = { filePickerLauncher.launch("*/*") }, modifier = Modifier.weight(1f)) { Text("📄 Berkas/Kode", fontSize = 12.sp) }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showPlusSheet = false; selectedGemIdx = 2; if (input.isBlank()) input = "Berdasarkan data Gayuh Health terbaruku hari ini, " }, modifier = Modifier.weight(1f)) { Text("❤️ Konteks Gayuh Health", fontSize = 12.sp) }
                        OutlinedButton(onClick = { incognito = !incognito; showPlusSheet = false }, modifier = Modifier.weight(1f)) { Text(if (incognito) "Incognito: ON" else "Memori Aktif", fontSize = 12.sp) }
                    }
                }
            }

            // Sleek Floating Pill Composer matching Video Reference
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(30.dp)).background(bgCard).border(1.dp, borderCol, RoundedCornerShape(30.dp))
                    .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.size(34.dp).clip(CircleShape).background(bgSubtle).clickable { showPlusSheet = !showPlusSheet }, contentAlignment = Alignment.Center) {
                    Text("+", color = ink1, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                Box(modifier = Modifier.weight(1f)) {
                    if (input.isEmpty()) Text(if (pendingAttachment != null) "📎 ${pendingAttachment?.displayName}" else "Tanya apa saja...", color = ink2, fontSize = 14.8.sp)
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = TextStyle(color = ink1, fontSize = 15.sp, lineHeight = 20.sp),
                        cursorBrush = SolidColor(accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { val q = input; input = ""; submitPrompt(q) }),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 110.dp)
                    )
                }
                Box(modifier = Modifier.size(34.dp).clip(CircleShape).background(bgSubtle).clickable { onStartListening() }, contentAlignment = Alignment.Center) {
                    Text("🎙", fontSize = 13.sp)
                }
                if (input.isNotBlank() || pendingAttachment != null) {
                    Box(
                        modifier = Modifier.size(38.dp).clip(CircleShape).background(accent)
                            .clickable(enabled = !isSending && !isCopyingAttachment) {
                                val q = input.ifBlank { "Analisis lampiran ini." }; input = ""; submitPrompt(q)
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("↑", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                } else {
                    Box(
                        modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0xFF1E1B4B))
                            .clickable { showLiveOverlay = true; onStartListening() },
                        contentAlignment = Alignment.Center
                    ) { Text("|||", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                }
            }
        }

        // Full-Screen Synapse Live Voice Mode with Top-Half Flowing 3D Liquid
        if (showLiveOverlay) {
            Box(modifier = Modifier.fillMaxSize().background(Color(0xFF080C14))) {
                LiquidTopDownHeroStage(
                    bgColor = Color(0xFF080C14),
                    compact = false,
                    isActiveEnergy = voiceState == "LISTENING" || voiceState == "SPEAKING" || isSending,
                    expandedHeight = 395.dp
                )
                Column(
                    modifier = Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("✦ Synapse Live · 3-Cortex", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(if (handsFreeLive) "Hands-Free: ON" else "Hands-Free: OFF", color = Color(0xFF93C5FD), fontSize = 12.5.sp, modifier = Modifier.clickable {
                            handsFreeLive = !handsFreeLive; onSetHandsFree(handsFreeLive)
                        })
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.height(170.dp))
                        Text(
                            text = when (voiceState) {
                                "LISTENING" -> "Mendengarkan... silakan bicara"
                                "THINKING" -> "3-Cortex sedang memikirkan..."
                                "SPEAKING" -> "Berbicara (ketuk Tahan untuk menyela)"
                                else -> "Ketuk Bicara untuk mulai ngobrol"
                            },
                            color = Color(0xFF93C5FD), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(12.dp))
                        val liveTxt = activeThread.turns.lastOrNull { !it.isUser }?.text?.takeIf { it.isNotBlank() }
                            ?: partialCaption.ifBlank { "Diskusi suara dua arah Bahasa Indonesia dengan ingatan vektor 1024-d." }
                        Text(liveTxt, color = Color(0xFFE2E8F0), fontSize = 15.5.sp, lineHeight = 23.sp, textAlign = TextAlign.Center, maxLines = 7, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { onStartListening() }) { Text("🎙 Bicara") }
                        OutlinedButton(onClick = { onStopVoice() }) { Text("⏸ Tahan") }
                        Button(onClick = { onStopVoice(); showLiveOverlay = false }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48))) { Text("✕ Akhiri") }
                    }
                }
            }
        }

        if (canvasPreview != null) {
            val (lang, code) = canvasPreview!!
            Column(modifier = Modifier.fillMaxSize().background(bgApp).systemBarsPadding().padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("🪟 Canvas (${lang.uppercase()})", color = ink1, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Button(onClick = { canvasPreview = null }) { Text("Tutup") }
                }
                Spacer(Modifier.height(10.dp))
                if (lang in listOf("html", "svg", "xml")) {
                    AndroidView(
                        factory = { ctx -> WebView(ctx).apply { settings.javaScriptEnabled = true; loadDataWithBaseURL(null, code, "text/html", "UTF-8", null) } },
                        modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    )
                } else {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bgCard).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        Text(code, color = ink1, fontSize = 14.5.sp, lineHeight = 22.sp)
                    }
                }
            }
        }

        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("Nexus Synapse · Koneksi Cloud") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("Endpoint 3-Cortex") }, singleLine = true)
                        OutlinedTextField(
                            value = secret, onValueChange = { secret = it },
                            label = { Text("DEVICE_HMAC_SECRET atau BIOLAB_SYNC_TOKEN") },
                            visualTransformation = PasswordVisualTransformation(), singleLine = true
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
                        showSettings = false; showToast("Kunci Cloud tersimpan")
                    }) { Text("Simpan") }
                }
            )
        }
    }
}

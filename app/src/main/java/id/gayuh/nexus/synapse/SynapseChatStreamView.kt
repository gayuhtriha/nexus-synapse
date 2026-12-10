package id.gayuh.nexus.synapse

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.speech.tts.TextToSpeech
import android.webkit.*
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.security.crypto.*
import kotlinx.coroutines.*
import java.util.*

@Composable
internal fun ColumnScope.SynapseTopHeaderAndChatViewport(
    pal: SynapseSurfacePalette,
    secret: String,
    models: List<Pair<String, String>>,
    selectedModel: String,
    onSelectModel: (String) -> Unit,
    showModelMenu: Boolean,
    onShowModelMenuChange: (Boolean) -> Unit,
    gems: List<Pair<String, String>>,
    selectedGemIdx: Int,
    activeThread: SynapseChatThread,
    listState: LazyListState,
    coachPulse: ProactiveCoachPulse?,
    incognito: Boolean,
    expandFocusCoachCard: Boolean,
    onToggleExpandFocusCoachCard: () -> Unit,
    speakingTurnId: String?,
    voiceState: String,
    isReadingExternalLinks: Boolean,
    modifyMenuTurnId: String?,
    onModifyMenuTurnIdChange: (String?) -> Unit,
    toastMsg: String,
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    onToggleDrawer: () -> Unit,
    onOpenVaultTab: (Int) -> Unit,
    onStartFreshConversation: () -> Unit,
    onSubmitPrompt: (rawQ: String, overrideModel: String?, skipUserBubble: Boolean) -> Unit,
    onOpenCanvas: (String, String) -> Unit,
    onDownloadR2Artifact: (SynapseR2Artifact) -> Unit,
    onPinDraft: (String, String) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val isDaylightTheme = pal.isDaylightTheme
    val bgApp = pal.bgApp
    val bgCard = pal.bgCard
    val bgSubtle = pal.bgSubtle
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val emerald = pal.emerald
    val amber = pal.amber
    val borderCol = pal.borderCol

    SynapseTopHeaderBar(
        pal = pal,
        secret = secret,
        models = models,
        selectedModel = selectedModel,
        onSelectModel = onSelectModel,
        showModelMenu = showModelMenu,
        onShowModelMenuChange = onShowModelMenuChange,
        gems = gems,
        selectedGemIdx = selectedGemIdx,
        onToggleDrawer = onToggleDrawer,
        onOpenVaultTab = onOpenVaultTab,
        onStartFreshConversation = onStartFreshConversation
    )

    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .clipToBounds()
    ) {
        if (activeThread.turns.isEmpty()) {
            SynapseWelcomeEmptyStage(
                pal = pal,
                coachPulse = coachPulse,
                incognito = incognito,
                expandFocusCoachCard = expandFocusCoachCard,
                onToggleExpandFocusCoachCard = onToggleExpandFocusCoachCard,
                onOpenVaultTab = onOpenVaultTab,
                onSubmitPrompt = onSubmitPrompt
            )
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
                                                            onOpenVaultTab(0)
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
                                                onOpenCanvas = onOpenCanvas,
                                                onCopyText = { txt, msg ->
                                                    clipboard.setText(AnnotatedString(txt))
                                                    onShowToast(msg)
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
                                                    onShowToast(msg)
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
                                                            .clickable { onDownloadR2Artifact(art) }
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
                                                        onShowToast("Jawaban disalin")
                                                    }
                                                }
                                                item {
                                                    Box {
                                                        VectorActionChip(SynapseGlyph.REFRESH, "Ubah Gaya", ink1, bgSubtle) {
                                                            onModifyMenuTurnIdChange(turn.id)
                                                        }
                                                        DropdownMenu(expanded = modifyMenuTurnId == turn.id, onDismissRequest = { onModifyMenuTurnIdChange(null) }) {
                                                            listOf(
                                                                "Lebih Ringkas" to "Ringkas jawaban di atas menjadi poin-poin inti yang padat.",
                                                                "Lebih Mendalam" to "Perdalam jawaban di atas dengan contoh, tabel, atau angka konkret.",
                                                                "Lebih Santai" to "Tulis ulang jawaban di atas dengan bahasa santai dan hangat.",
                                                                "Format Eksekutif" to "Tulis ulang jawaban di atas dengan gaya laporan eksekutif."
                                                            ).forEach { (lbl, instr) ->
                                                                DropdownMenuItem(
                                                                    text = { Text(lbl, fontSize = 15.sp) },
                                                                    onClick = { onModifyMenuTurnIdChange(null); onSubmitPrompt(instr, null, false) }
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                if (prevUserQ.isNotBlank()) {
                                                    item {
                                                        VectorActionChip(SynapseGlyph.SPARKLE, "Sonnet 5.5", accent, accent.copy(alpha = 0.14f), bold = true) {
                                                            onSubmitPrompt(prevUserQ, "claude-sonnet-5-5", true)
                                                        }
                                                    }
                                                    item {
                                                        VectorActionChip(SynapseGlyph.COUNCIL, "Sidang 3-Cortex", accent, accent.copy(alpha = 0.14f), bold = true) {
                                                            onSubmitPrompt(prevUserQ, "council", true)
                                                        }
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.PIN, "Pin Memori", ink2, bgSubtle) {
                                                        onPinDraft("GLOBAL", SynapseAiCleaner.extractPinFact(turn.text))
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.PDF_DOC, "PDF", ink2, bgSubtle) {
                                                        scope.launch {
                                                            SynapsePdfExporter.exportTurnToPdfDownloads(context, activeThread.title, turn.text, turn.meta)
                                                                .onSuccess { fName -> onShowToast("Tersimpan di Unduhan: $fName") }
                                                                .onFailure { e -> onShowToast("Gagal ekspor PDF: ${e.message}") }
                                                        }
                                                    }
                                                }
                                                item {
                                                    VectorActionChip(SynapseGlyph.CANVAS_WIN, "Canvas", ink2, bgSubtle) {
                                                        onOpenCanvas("md", turn.text)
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
}

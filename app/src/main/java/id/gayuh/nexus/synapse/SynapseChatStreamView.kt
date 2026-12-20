package id.gayuh.nexus.synapse

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun SynapseChatViewportContent(
    modifier: Modifier = Modifier,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    pal: SynapseSurfacePalette,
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
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    onOpenVaultTab: (Int) -> Unit,
    onSubmitPrompt: (rawQ: String, overrideModel: String?, skipUserBubble: Boolean) -> Unit,
    onOpenCanvas: (String, String) -> Unit,
    onDownloadR2Artifact: (SynapseR2Artifact) -> Unit,
    onPinDraft: (String, String) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    Box(modifier = modifier) {
        if (activeThread.turns.isEmpty()) {
            SynapseWelcomeEmptyStage(
                pal = pal,
                topPadding = topContentPadding,
                bottomPadding = bottomContentPadding,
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
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = topContentPadding + 8.dp,
                    bottom = bottomContentPadding
                ),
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
                                    .widthIn(max = 320.dp)
                                    .calmWellSurface(
                                        pal = pal,
                                        shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)
                                    )
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                val rawUserTxt = turn.text.trim()
                                val hasDocPrefix = rawUserTxt.startsWith("Lampiran: ") && rawUserTxt.contains("\n")
                                if (hasDocPrefix) {
                                    val firstLine = rawUserTxt.substringBefore("\n").removePrefix("Lampiran: ").trim()
                                    val bodyTxt = rawUserTxt.substringAfter("\n").trim()
                                    val docBadge = SynapseDocumentExtractor.resolveBadge(firstLine, null)
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(pal.bgCard)
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = docBadge,
                                                color = pal.accent,
                                                style = SynapseTypeTokens.MetaStrong
                                            )
                                            Text(
                                                text = firstLine,
                                                color = pal.ink2,
                                                style = SynapseTypeTokens.Meta,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (bodyTxt.isNotBlank()) {
                                            Text(
                                                text = bodyTxt,
                                                color = pal.ink1,
                                                style = SynapseTypeTokens.Body
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        text = rawUserTxt,
                                        color = pal.ink1,
                                        style = SynapseTypeTokens.Body
                                    )
                                }
                            }
                            if (userLinks.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(end = 4.dp)
                                ) {
                                    SynapseVectorIcon(glyph = SynapseGlyph.LINK_GLOBE, tint = pal.ink2, size = 14.dp)
                                    Text(
                                        text = userLinks.joinToString(", ") { it.label },
                                        color = pal.ink2,
                                        style = SynapseTypeTokens.Meta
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

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(pal.accent.copy(alpha = 0.12f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        SynapseVectorIcon(
                                            glyph = SynapseGlyph.SPARKLE,
                                            tint = pal.accent,
                                            size = 14.dp,
                                            filled = true
                                        )
                                    }
                                    Text(
                                        text = turn.meta.ifBlank { "Nexus Synapse" },
                                        color = pal.ink2,
                                        style = SynapseTypeTokens.Meta,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (turn.memoryBadge.isNotBlank()) {
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 32.dp)
                                            .clip(CircleShape)
                                            .background(pal.bgSubtle)
                                            .clickable { onOpenVaultTab(0) }
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        SynapseVectorIcon(glyph = SynapseGlyph.COUNCIL, tint = pal.emerald, size = 12.dp)
                                        Text(
                                            text = turn.memoryBadge,
                                            color = pal.ink2,
                                            style = SynapseTypeTokens.Meta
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
                                                .background(pal.bgSubtle)
                                                .clickable {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(lnk.url)))
                                                    }
                                                }
                                                .padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SynapseVectorIcon(glyph = SynapseGlyph.LINK_GLOBE, tint = pal.accent, size = 14.dp)
                                            Text(
                                                text = lnk.label.take(36),
                                                color = pal.ink1,
                                                style = SynapseTypeTokens.Meta
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            if (turn.text.isBlank()) {
                                Text(
                                    text = if (isReadingExternalLinks) "Membaca tautan dan menyusun sintesis..." else "Menyusun jawaban...",
                                    color = pal.ink2,
                                    style = SynapseTypeTokens.Body
                                )
                            } else {
                                RichMarkdownAndVisualContent(
                                    rawMarkdown = SynapseUiTextFormatter.tidyMarkdownProse(turn.text),
                                    visualBlocksJson = turn.visualBlocksJson,
                                    ink1 = pal.ink1,
                                    ink2 = pal.ink2,
                                    accent = pal.accent,
                                    bgCard = pal.bgCard,
                                    bgSubtle = pal.bgSubtle,
                                    borderCol = pal.borderCol,
                                    onOpenCanvas = onOpenCanvas,
                                    onCopyText = { txt, msg ->
                                        clipboard.setText(AnnotatedString(txt))
                                        onShowToast(msg)
                                    }
                                )
                            }

                            SynapseAndroidActionCardsSection(
                                pal = pal,
                                actions = androidActions,
                                onTriggerAction = { act ->
                                    SynapseAndroidActionsParser.executeNativeAndroidAction(context, act) { msg ->
                                        onShowToast(msg)
                                    }
                                }
                            )

                            if (r2Artifacts.isNotEmpty()) {
                                Spacer(Modifier.height(12.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(r2Artifacts) { art ->
                                        Row(
                                            modifier = Modifier
                                                .heightIn(min = 40.dp)
                                                .clip(CircleShape)
                                                .background(pal.bgSubtle)
                                                .border(1.dp, pal.borderCol, CircleShape)
                                                .clickable { onDownloadR2Artifact(art) }
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SynapseVectorIcon(glyph = SynapseGlyph.DOWNLOAD, tint = pal.accent, size = 16.dp)
                                            Text(
                                                text = "${art.fileName} · ${art.sizeKb} KB",
                                                color = pal.ink1,
                                                style = SynapseTypeTokens.MetaStrong
                                            )
                                        }
                                    }
                                }
                            }

                            if (turn.text.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                val prevUserQ = activeThread.turns.take(idx).lastOrNull { it.isUser }?.text.orEmpty()

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    QuietInlineActionButton(
                                        glyph = if (isThisTurnSpeaking) SynapseGlyph.STOP_AUDIO else SynapseGlyph.PLAY_AUDIO,
                                        label = if (isThisTurnSpeaking) "Hentikan" else "Suara",
                                        tint = if (isThisTurnSpeaking) pal.accent else pal.ink2,
                                        activeWellColor = if (isThisTurnSpeaking) pal.accent.copy(alpha = 0.12f) else pal.bgApp,
                                        filled = isThisTurnSpeaking
                                    ) {
                                        if (isThisTurnSpeaking) voiceEngine?.stopAll()
                                        else voiceEngine?.speakFullTurn(turn.id, turn.text, false)
                                    }

                                    QuietInlineActionButton(
                                        glyph = SynapseGlyph.COPY,
                                        label = "Salin",
                                        tint = pal.ink2
                                    ) {
                                        clipboard.setText(AnnotatedString(SynapseMarkdownAst.stripMarkdownPlain(turn.text)))
                                        onShowToast("Jawaban disalin")
                                    }

                                    QuietInlineActionButton(
                                        glyph = SynapseGlyph.PIN,
                                        label = "Pin",
                                        tint = pal.ink2
                                    ) {
                                        onPinDraft("GLOBAL", SynapseAiCleaner.extractPinFact(turn.text))
                                    }

                                    Box {
                                        Box(
                                            modifier = Modifier
                                                .size(SynapseSpaceTokens.minTouch)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { onModifyMenuTurnIdChange(turn.id) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            SynapseVectorIcon(
                                                glyph = SynapseGlyph.MORE_HORIZ,
                                                tint = pal.ink2,
                                                size = 18.dp
                                            )
                                        }

                                        DropdownMenu(
                                            expanded = modifyMenuTurnId == turn.id,
                                            onDismissRequest = { onModifyMenuTurnIdChange(null) }
                                        ) {
                                            listOf(
                                                "Ringkas jawaban" to "Ringkas jawaban di atas menjadi poin-poin inti yang padat.",
                                                "Perdalam dengan data" to "Perdalam jawaban di atas dengan contoh, tabel, atau angka konkret.",
                                                "Bahasa lebih santai" to "Tulis ulang jawaban di atas dengan bahasa santai dan hangat.",
                                                "Format laporan eksekutif" to "Tulis ulang jawaban di atas dengan gaya laporan eksekutif."
                                            ).forEach { (lbl, instr) ->
                                                DropdownMenuItem(
                                                    text = { Text(lbl, style = SynapseTypeTokens.Label, color = pal.ink1) },
                                                    onClick = {
                                                        onModifyMenuTurnIdChange(null)
                                                        onSubmitPrompt(instr, null, false)
                                                    }
                                                )
                                            }

                                            if (prevUserQ.isNotBlank()) {
                                                HorizontalDivider(color = pal.borderCol)
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = "Ulangi dengan Claude Sonnet 5.5",
                                                            style = SynapseTypeTokens.LabelStrong,
                                                            color = pal.accent
                                                        )
                                                    },
                                                    onClick = {
                                                        onModifyMenuTurnIdChange(null)
                                                        onSubmitPrompt(prevUserQ, "claude-sonnet-5-5", true)
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = "Jalankan Sidang 3-Cortex",
                                                            style = SynapseTypeTokens.LabelStrong,
                                                            color = pal.accent
                                                        )
                                                    },
                                                    onClick = {
                                                        onModifyMenuTurnIdChange(null)
                                                        onSubmitPrompt(prevUserQ, "council", true)
                                                    }
                                                )
                                            }

                                            HorizontalDivider(color = pal.borderCol)
                                            DropdownMenuItem(
                                                text = { Text("Buka di Nexus Canvas", style = SynapseTypeTokens.Label, color = pal.ink1) },
                                                onClick = {
                                                    onModifyMenuTurnIdChange(null)
                                                    onOpenCanvas("md", turn.text)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Simpan sebagai PDF", style = SynapseTypeTokens.Label, color = pal.ink1) },
                                                onClick = {
                                                    onModifyMenuTurnIdChange(null)
                                                    scope.launch {
                                                        SynapsePdfExporter.exportTurnToPdfDownloads(context, activeThread.title, turn.text, turn.meta)
                                                            .onSuccess { fName -> onShowToast("Tersimpan di Unduhan: $fName") }
                                                            .onFailure { e -> onShowToast("Gagal ekspor PDF: ${e.message}") }
                                                    }
                                                }
                                            )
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
}

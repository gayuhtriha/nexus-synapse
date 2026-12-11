package id.gayuh.nexus.synapse

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

@Composable
internal fun SynapseModalOverlays(
    pal: SynapseSurfacePalette,
    showLiveOverlay: Boolean,
    onCloseLiveOverlay: () -> Unit,
    onGoHome: () -> Unit,
    handsFreeLive: Boolean,
    onToggleHandsFreeLive: () -> Unit,
    activeThread: SynapseChatThread,
    voiceState: String,
    isSending: Boolean,
    voiceAmplitude01: Float,
    partialCaption: String,
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    onStartListening: () -> Unit,
    canvasPreview: Pair<String, String>?,
    onCloseCanvasPreview: () -> Unit,
    pinDialogDraft: Pair<String, String>?,
    onDismissPinDialog: () -> Unit,
    onConfirmPinGlobal: (String, String) -> Unit,
    onShowToast: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current

    // 1. Dedicated Full-Screen Voice Stage (Synapse Live) — Full Light/Dark Parity + Swipe Back
    if (showLiveOverlay) {
        val lastAssistantText = activeThread.turns.lastOrNull { !it.isUser }?.text
            ?.let { SynapseMarkdownAst.stripMarkdownPlain(it) }
            .orEmpty()
        val waitingForOnboardingReply = lastAssistantText.trimEnd().endsWith("?") && voiceState == "LISTENING"

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(pal.liveBg)
                .horizontalMenuSwipe(
                    onSwipeRight = {
                        voiceEngine?.stopAll()
                        onCloseLiveOverlay()
                    }
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(SynapseSpaceTokens.minTouch)
                                .clip(CircleShape)
                                .background(pal.liveSurface)
                                .border(1.dp, pal.borderCol, CircleShape)
                                .clickable {
                                    voiceEngine?.stopAll()
                                    onGoHome()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            SynapseVectorIcon(glyph = SynapseGlyph.HOME, tint = pal.liveInk, size = 20.dp)
                        }
                        Column {
                            Text(
                                text = "Synapse Live",
                                color = pal.liveInk,
                                style = SynapseTypeTokens.Title
                            )
                            Text(
                                text = voiceEngine?.activeEngineBadge() ?: "TTS Neural Lokal",
                                color = pal.liveMuted,
                                style = SynapseTypeTokens.Meta
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = SynapseSpaceTokens.minTouch)
                            .clip(CircleShape)
                            .background(pal.liveSurface)
                            .border(1.dp, pal.borderCol, CircleShape)
                            .clickable { onToggleHandsFreeLive() }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (handsFreeLive) "Hands-Free Aktif" else "Hands-Free Mati",
                            color = if (handsFreeLive) pal.accent else pal.liveMuted,
                            style = SynapseTypeTokens.LabelStrong
                        )
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(vertical = 12.dp)
                        .clickable { onStartListening() }
                ) {
                    PrismaticThinFilmBubbleCanvas(
                        voiceState = voiceState,
                        amplitude01 = voiceAmplitude01,
                        diameter = 224.dp,
                        miniMode = false,
                        isDaylight = pal.isDaylightTheme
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
                            waitingForOnboardingReply -> "Mendengarkan jawaban konteks pribadimu..."
                            voiceState == "LISTENING" -> "Mendengarkan, silakan bicara"
                            voiceState == "THINKING" || isSending -> "Menyusun jawaban..."
                            voiceState == "SPEAKING" -> "Berbicara (ketuk lingkaran untuk menyela)"
                            else -> "Ketuk lingkaran untuk mulai berbicara"
                        },
                        color = if (waitingForOnboardingReply) pal.emerald else pal.liveMuted,
                        style = SynapseTypeTokens.LabelStrong,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))

                    if (partialCaption.isNotBlank() && (voiceState == "LISTENING" || voiceState == "THINKING")) {
                        Text(
                            text = "\"$partialCaption\"",
                            color = pal.liveInk,
                            style = SynapseTypeTokens.BodyMedium,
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
                                .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp)
                        ) {
                            Text(
                                text = lastAssistantText,
                                color = pal.liveInk,
                                style = SynapseTypeTokens.Body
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
                        modifier = Modifier
                            .weight(1f)
                            .height(SynapseSpaceTokens.minTouch)
                    ) {
                        Text(
                            text = if (voiceState == "SPEAKING") "Sela" else "Bicara",
                            style = SynapseTypeTokens.LabelStrong
                        )
                    }
                    OutlinedButton(
                        onClick = { voiceEngine?.stopAll() },
                        modifier = Modifier
                            .weight(1f)
                            .height(SynapseSpaceTokens.minTouch)
                    ) {
                        Text("Jeda", style = SynapseTypeTokens.Label, color = pal.liveInk)
                    }
                    OutlinedButton(
                        onClick = {
                            voiceEngine?.stopAll()
                            onCloseLiveOverlay()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(SynapseSpaceTokens.minTouch)
                    ) {
                        Text("Tutup", style = SynapseTypeTokens.LabelStrong, color = pal.danger)
                    }
                }
            }
        }
    }

    // 2. Canvas Artifact Preview
    if (canvasPreview != null) {
        val (lang, code) = canvasPreview
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(pal.bgApp)
                .horizontalMenuSwipe(onSwipeRight = onCloseCanvasPreview)
                .systemBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Nexus Canvas (${lang.uppercase(Locale.US)})",
                    color = pal.ink1,
                    style = SynapseTypeTokens.Title
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        modifier = Modifier.height(SynapseSpaceTokens.minTouch),
                        onClick = {
                            clipboard.setText(AnnotatedString(code))
                            onShowToast("Isi Canvas disalin")
                        }
                    ) {
                        Text("Salin", style = SynapseTypeTokens.Label)
                    }
                    Button(
                        modifier = Modifier.height(SynapseSpaceTokens.minTouch),
                        onClick = onCloseCanvasPreview
                    ) {
                        Text("Tutup", style = SynapseTypeTokens.LabelStrong)
                    }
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
                        .clip(RoundedCornerShape(16.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    RichMarkdownAndVisualContent(
                        rawMarkdown = code,
                        visualBlocksJson = "",
                        ink1 = pal.ink1,
                        ink2 = pal.ink2,
                        accent = pal.accent,
                        bgCard = pal.bgCard,
                        bgSubtle = pal.bgSubtle,
                        borderCol = pal.borderCol,
                        onOpenCanvas = { _, _ -> },
                        onCopyText = { txt, msg ->
                            clipboard.setText(AnnotatedString(txt))
                            onShowToast(msg)
                        }
                    )
                }
            }
        }
    }

    // 3. Pin Memory Dialog
    if (pinDialogDraft != null) {
        var scopeSel by remember(pinDialogDraft) { mutableStateOf(pinDialogDraft.first) }
        var factText by remember(pinDialogDraft) { mutableStateOf(pinDialogDraft.second) }
        val scopes = listOf("GLOBAL", "BIOLAB", "SYSTEM_ARCH", "FINANCE", "CONTENT")
        AlertDialog(
            onDismissRequest = onDismissPinDialog,
            title = { Text("Sematkan ke Memori Global", style = SynapseTypeTokens.Title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(scopes) { sc ->
                            val sel = sc == scopeSel
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .clip(CircleShape)
                                    .background(if (sel) pal.accent.copy(alpha = 0.14f) else pal.bgSubtle)
                                    .border(1.dp, if (sel) pal.accent else pal.borderCol, CircleShape)
                                    .clickable { scopeSel = sc }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = sc,
                                    color = if (sel) pal.accent else pal.ink2,
                                    style = SynapseTypeTokens.MetaStrong
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = factText,
                        onValueChange = { factText = it },
                        label = { Text("Fakta permanen lintas agen", style = SynapseTypeTokens.Meta) },
                        textStyle = SynapseTypeTokens.Label,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPinDialog) {
                    Text("Batal", style = SynapseTypeTokens.Label)
                }
            },
            confirmButton = {
                Button(onClick = { onConfirmPinGlobal(scopeSel, factText.trim()) }) {
                    Text("Simpan", style = SynapseTypeTokens.LabelStrong)
                }
            }
        )
    }
}

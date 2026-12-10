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
internal fun SynapseModalOverlays(
    pal: SynapseSurfacePalette,
    showLiveOverlay: Boolean,
    onCloseLiveOverlay: () -> Unit,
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
    val bgApp = pal.bgApp
    val bgCard = pal.bgCard
    val bgSubtle = pal.bgSubtle
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val borderCol = pal.borderCol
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
                                        onToggleHandsFreeLive()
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
                                    onCloseLiveOverlay()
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
                                onShowToast("Isi Canvas disalin")
                            }) { Text("Salin", fontSize = 14.sp) }
                            Button(onClick = onCloseCanvasPreview) { Text("Tutup", fontSize = 14.sp) }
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
                                    onShowToast(msg)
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
                    onDismissRequest = onDismissPinDialog,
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
                        TextButton(onClick = onDismissPinDialog) { Text("Batal") }
                    },
                    confirmButton = {
                        Button(onClick = {
                            onConfirmPinGlobal(scopeSel, factText.trim())
                        }) {
                            Text("Simpan Global")
                        }
                    }
                )
            }
}

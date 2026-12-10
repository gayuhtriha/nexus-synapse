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
internal fun SynapseBottomToolsAndComposer(
    pal: SynapseSurfacePalette,
    showPlusSheet: Boolean,
    onTogglePlusSheet: () -> Unit,
    onClosePlusSheet: () -> Unit,
    requestPdfR2: Boolean,
    onToggleRequestPdfR2: () -> Unit,
    isCopyingAttachment: Boolean,
    onCancelAttachmentUpload: () -> Unit,
    pendingAttachment: SynapseAttachment?,
    onClearPendingAttachment: () -> Unit,
    liveComposerLinks: List<DetectedLinkUi>,
    input: String,
    onInputChange: (String) -> Unit,
    incognito: Boolean,
    onToggleIncognito: () -> Unit,
    voiceState: String,
    voiceAmplitude01: Float,
    isSending: Boolean,
    onPickImage: () -> Unit,
    onPickAnyFile: () -> Unit,
    onOpenConstellation: () -> Unit,
    onStartListening: () -> Unit,
    onSendCurrentInput: () -> Unit,
    onLaunchLiveVoiceStage: () -> Unit
) {
    val isDaylightTheme = pal.isDaylightTheme
    val bgSubtle = pal.bgSubtle
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val emerald = pal.emerald
    val amber = pal.amber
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
                                onClick = onPickImage,
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Gambar / Foto", fontSize = 14.sp)
                            }
                            OutlinedButton(
                                onClick = onPickAnyFile,
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("File / PDF / Kode", fontSize = 14.sp)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onToggleRequestPdfR2()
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
                                    onClosePlusSheet()
                                    onOpenConstellation()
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
                                modifier = Modifier.clickable { onCancelAttachmentUpload() }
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
                                    .clickable { onClearPendingAttachment() }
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
                            onValueChange = onInputChange,
                            textStyle = TextStyle(color = ink1, fontSize = 17.sp, lineHeight = 24.sp),
                            cursorBrush = SolidColor(accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                onSendCurrentInput()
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
                                    .clickable { onTogglePlusSheet() },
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
                                        onToggleIncognito()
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
                                            onSendCurrentInput()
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
                                            onLaunchLiveVoiceStage()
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

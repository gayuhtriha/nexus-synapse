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
internal fun SynapseNavigationDrawerSheet(
    pal: SynapseSurfacePalette,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    showGemsInDrawer: Boolean,
    onToggleGemsInDrawer: () -> Unit,
    selectedGemIdx: Int,
    onSelectGem: (Int) -> Unit,
    gems: List<Pair<String, String>>,
    wikiNodeCount: Int,
    threads: List<SynapseChatThread>,
    activeThreadId: String,
    stashedDeletedThread: SynapseChatThread?,
    undoRemainingDecisec: Int,
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    onStartFreshConversation: () -> Unit,
    onOpenVaultTab: (Int) -> Unit,
    onSelectThread: (String) -> Unit,
    onTogglePinThread: (String) -> Unit,
    onDeleteThreadWithUndo: (SynapseChatThread) -> Unit,
    onUndoDeleteThread: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val isDaylightTheme = pal.isDaylightTheme
    val bgDrawer = pal.bgDrawer
    val bgSubtle = pal.bgSubtle
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val emerald = pal.emerald
    val amber = pal.amber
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
                            onValueChange = onSearchQueryChange,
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
                            .clickable { onStartFreshConversation() }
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
                                        onOpenVaultTab(0)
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
                                val nodeCnt = wikiNodeCount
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
                                        onOpenVaultTab(1)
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
                                    .clickable { onToggleGemsInDrawer() }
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
                                            onSelectGem(gIdx)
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
                                            onUndoDeleteThread()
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
                            val isActiveTh = th.id == activeThreadId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(if (isActiveTh) accent.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable {
                                        onSelectThread(th.id)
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
                                                onTogglePinThread(th.id)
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
                                                    onDeleteThreadWithUndo(th)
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
                                    onToggleTheme()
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
                                    onOpenSettings()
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

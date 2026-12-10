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
internal fun ThreeLayerVaultExplorerSheet(
    initialTab: Int,
    snapshot: VaultSnapshot?,
    wikiGraph: WikiGraphPayloadUi?,
    isDaylightTheme: Boolean,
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
    onDownloadR2Artifact: (SynapseR2Artifact) -> Unit,
    onCompileNewWikiTopic: (String, String) -> Unit,
    onSaveEditedWikiMarkdown: (WikiGraphNodeUi, String) -> Unit,
    onExportObsidianZip: (WikiGraphPayloadUi) -> Unit,
    onSpeakWikiText: (String, String) -> Unit,
    onAskChatAboutTopic: (String) -> Unit,
    onOpenCanvas: (String, String) -> Unit,
    onCopyText: (String, String) -> Unit
) {
    var activeTab by rememberSaveable { mutableIntStateOf(initialTab) }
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Peta Konstelasi Ilmu & Brankas Memori", color = ink1, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("60fps Knowledge Graph · Wiki Markdown · Ekspor ZIP Obsidian", color = ink2, fontSize = 12.8.sp)
            }
            Button(onClick = onClose, modifier = Modifier.height(44.dp)) {
                Text("Tutup", fontSize = 14.5.sp)
            }
        }

        if (snapshot != null && activeTab != 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bgCard)
                    .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                    .padding(13.dp)
            ) {
                Text(snapshot.summaryLine, color = emerald, fontSize = 13.2.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        val tabs = listOf(
            "Peta Ilmu (${wikiGraph?.totalNodes ?: "•"})",
            "Profil (${filteredHabits.size})",
            "Belajar (${filteredEpisodic.size})",
            "Fisik (${snapshot?.biolabVectorizedDays ?: filteredBiolab.size}H)"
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
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(if (sel) accent.copy(alpha = 0.18f) else bgCard)
                        .border(1.dp, if (sel) accent else borderCol, CircleShape)
                        .clickable { activeTab = idx }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tLabel,
                        color = if (sel) accent else ink2,
                        fontSize = 12.5.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (activeTab != 0) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onAddMemory("GLOBAL", "") }, modifier = Modifier.weight(1f).height(44.dp)) {
                    Text("+ Fakta", fontSize = 13.5.sp)
                }
                OutlinedButton(onClick = onConsolidate, enabled = !isLoading, modifier = Modifier.weight(1f).height(44.dp)) {
                    Text("Konsolidasi", fontSize = 13.5.sp)
                }
                OutlinedButton(onClick = onRefresh, enabled = !isLoading, modifier = Modifier.height(44.dp)) {
                    Text("Segarkan", fontSize = 13.5.sp)
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = {
                Text(
                    if (activeTab == 0) "Filter simpul ilmu, #tag, atau konsep di Peta Konstelasi..."
                    else "Cari jadwal, topik belajar, dokumen R2, atau tanggal kesehatan...",
                    fontSize = 14.sp
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (activeTab == 0) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                KnowledgeConstellation60FpsTab(
                    graph = wikiGraph,
                    isLoading = isLoading,
                    searchQuery = searchQuery,
                    isDaylightTheme = isDaylightTheme,
                    bgCard = bgCard,
                    bgSubtle = bgSubtle,
                    ink1 = ink1,
                    ink2 = ink2,
                    accent = accent,
                    emerald = emerald,
                    borderCol = borderCol,
                    onRefreshGraph = onRefresh,
                    onCompileNewTopic = onCompileNewWikiTopic,
                    onSaveEditedMarkdown = onSaveEditedWikiMarkdown,
                    onExportObsidianZip = onExportObsidianZip,
                    onSpeakWikiText = onSpeakWikiText,
                    onAskChatAboutTopic = onAskChatAboutTopic,
                    onOpenCanvas = onOpenCanvas,
                    onCopyText = onCopyText
                )
            }
        } else if (isLoading && snapshot == null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = accent)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (activeTab) {
                    1 -> {
                        items(filteredHabits, key = { "hab_${it.id}" }) { h ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 18.dp, elevation = 5.dp)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                                .padding(horizontal = 9.dp, vertical = 3.dp)
                                        ) {
                                            Text(h.domainScope, color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text("v${h.version}", color = emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        if (h.pinned) {
                                            Text("PINNED", color = amber, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text(
                                            text = if (h.pinned) "Lepas Pin" else "Pin",
                                            color = accent,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.clickable { onTogglePin(h) }
                                        )
                                        Text(
                                            text = "Edit",
                                            color = ink2,
                                            fontSize = 13.sp,
                                            modifier = Modifier.clickable {
                                                editingHabit = h
                                                editDraft = h.cleanFact
                                            }
                                        )
                                        Text(
                                            text = "Hapus",
                                            color = Color(0xFFE11D48),
                                            fontSize = 13.sp,
                                            modifier = Modifier.clickable { onDeleteHabit(h) }
                                        )
                                    }
                                }
                                Text(SynapseUiTextFormatter.tidyCardText(h.cleanFact), color = ink1, fontSize = 15.2.sp, lineHeight = 23.2.sp)
                            }
                        }
                    }

                    2 -> {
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
internal fun VaultVectorCardItem(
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
            .liquidGlassSurface(isDaylight = bgCard.red > 0.5f, cornerRadius = 18.dp, elevation = 5.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = v.title,
                color = ink1,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (allowArchive) {
                Text(
                    text = "Arsipkan",
                    color = Color(0xFFE11D48),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 10.dp).clickable(onClick = onArchive)
                )
            }
        }
        Text(SynapseUiTextFormatter.tidyCardText(v.summary), color = ink2, fontSize = 14.6.sp, lineHeight = 22.4.sp)
        if (v.artifacts.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(v.artifacts) { art ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.15f))
                            .border(1.dp, accent.copy(alpha = 0.42f), CircleShape)
                            .clickable { onDownloadR2(art) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SynapseVectorIcon(SynapseGlyph.DOWNLOAD, accent, size = 14.dp)
                        Text("Unduh ${art.fileName}", color = accent, fontSize = 12.8.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

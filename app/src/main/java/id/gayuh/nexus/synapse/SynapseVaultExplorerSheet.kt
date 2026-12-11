package id.gayuh.nexus.synapse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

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
    onGoHome: () -> Unit,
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
    val pal = remember(isDaylightTheme) { buildSynapseSurfacePalette(isDaylightTheme) }
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = initialTab.coerceIn(0, 3)) { 4 }
    val activeTab = pagerState.currentPage
    var editingHabit by remember { mutableStateOf<VaultHabitItem?>(null) }
    var editDraft by remember { mutableStateOf("") }

    LaunchedEffect(initialTab) {
        val target = initialTab.coerceIn(0, 3)
        if (pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
        }
    }

    val filteredHabits = snapshot?.habits.orEmpty().filter {
        searchQuery.isBlank() || it.cleanFact.contains(searchQuery, true) || it.domainScope.contains(searchQuery, true)
    }
    val filteredEpisodic = snapshot?.episodicVectors.orEmpty().filter {
        searchQuery.isBlank() || it.summary.contains(searchQuery, true) || it.title.contains(searchQuery, true)
    }
    val filteredBiolab = snapshot?.biolabDailyVectors.orEmpty().filter {
        searchQuery.isBlank() || it.summary.contains(searchQuery, true) || it.title.contains(searchQuery, true)
    }

    fun stepTabLeft() {
        val next = (activeTab + 1).coerceAtMost(3)
        if (next != activeTab) scope.launch { pagerState.animateScrollToPage(next) }
    }

    fun stepTabRightOrBack() {
        if (activeTab > 0) {
            scope.launch { pagerState.animateScrollToPage(activeTab - 1) }
        } else {
            onClose()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgApp)
            .systemBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalMenuSwipe(
                    onSwipeLeft = { stepTabLeft() },
                    onSwipeRight = { stepTabRightOrBack() }
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(SynapseSpaceTokens.minTouch)
                            .calmCardSurface(pal = pal, cornerRadius = 24.dp)
                            .clickable { onClose() },
                        contentAlignment = Alignment.Center
                    ) {
                        SynapseVectorIcon(glyph = SynapseGlyph.ARROW_LEFT, tint = pal.ink1, size = 20.dp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Memori & Konstelasi",
                            color = pal.ink1,
                            style = SynapseTypeTokens.Title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Geser kanan-kiri pindah menu",
                            color = pal.ink2,
                            style = SynapseTypeTokens.Meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .height(SynapseSpaceTokens.minTouch)
                        .calmCardSurface(pal = pal, cornerRadius = 24.dp)
                        .clickable { onGoHome() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SynapseVectorIcon(glyph = SynapseGlyph.HOME, tint = pal.accent, size = 18.dp)
                    Text(
                        text = "Home",
                        color = pal.ink1,
                        style = SynapseTypeTokens.LabelStrong
                    )
                }
            }

            if (snapshot != null && activeTab != 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = snapshot.summaryLine,
                        color = pal.ink2,
                        style = SynapseTypeTokens.MetaStrong
                    )
                }
            }

            // Apple HIG Segmented Control inside a quiet tinted well (synced with HorizontalPager!)
            val tabs = listOf(
                "Ilmu (${wikiGraph?.totalNodes ?: 0})",
                "Profil (${filteredHabits.size})",
                "Belajar (${filteredEpisodic.size})",
                "Fisik (${snapshot?.biolabVectorizedDays ?: filteredBiolab.size}H)"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tabs.forEachIndexed { idx, tLabel ->
                    val sel = activeTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) pal.bgCard else Color.Transparent)
                            .clickable { scope.launch { pagerState.animateScrollToPage(idx) } }
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tLabel,
                            color = if (sel) pal.ink1 else pal.ink2,
                            style = if (sel) SynapseTypeTokens.MetaStrong else SynapseTypeTokens.Meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (activeTab != 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onAddMemory("GLOBAL", "") },
                        modifier = Modifier
                            .weight(1f)
                            .height(SynapseSpaceTokens.minTouch)
                    ) {
                        Text("+ Fakta", style = SynapseTypeTokens.LabelStrong)
                    }
                    OutlinedButton(
                        onClick = onConsolidate,
                        enabled = !isLoading,
                        modifier = Modifier
                            .weight(1f)
                            .height(SynapseSpaceTokens.minTouch)
                    ) {
                        Text("Konsolidasi", style = SynapseTypeTokens.Label)
                    }
                    OutlinedButton(
                        onClick = onRefresh,
                        enabled = !isLoading,
                        modifier = Modifier.height(SynapseSpaceTokens.minTouch)
                    ) {
                        Text("Segarkan", style = SynapseTypeTokens.Label)
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = {
                    Text(
                        text = if (activeTab == 0) "Cari simpul ilmu, tag, atau konsep..."
                        else "Cari fakta, topik diskusi, atau catatan fisik...",
                        style = SynapseTypeTokens.Label
                    )
                },
                textStyle = SynapseTypeTokens.Label,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Disable HorizontalPager direct drag ONLY on Page 0 body so 2D Constellation graph pan/zoom never fights tab paging;
        // top header/tabs/search still swipe cleanly from Page 0 -> Page 1, and Pages 1..3 have full finger-tracking pager physics!
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = activeTab != 0,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { pageIdx ->
            if (pageIdx == 0) {
                Box(modifier = Modifier.fillMaxSize()) {
                    KnowledgeConstellation60FpsTab(
                        graph = wikiGraph,
                        isLoading = isLoading,
                        searchQuery = searchQuery,
                        isDaylightTheme = isDaylightTheme,
                        bgCard = pal.bgCard,
                        bgSubtle = pal.bgSubtle,
                        ink1 = pal.ink1,
                        ink2 = pal.ink2,
                        accent = pal.accent,
                        emerald = pal.emerald,
                        borderCol = pal.borderCol,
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
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = pal.accent)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (pageIdx) {
                        1 -> {
                            items(filteredHabits, key = { "hab_${it.id}" }) { h ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(pal.bgSubtle)
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = h.domainScope,
                                                    color = pal.accent,
                                                    style = SynapseTypeTokens.MetaStrong
                                                )
                                            }
                                            Text(
                                                text = "v${h.version}",
                                                color = pal.ink2,
                                                style = SynapseTypeTokens.Meta
                                            )
                                            if (h.pinned) {
                                                Text(
                                                    text = " Terkunci",
                                                    color = pal.amber,
                                                    style = SynapseTypeTokens.MetaStrong
                                                )
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            TextButton(onClick = { onTogglePin(h) }) {
                                                Text(
                                                    text = if (h.pinned) "Lepas" else "Pin",
                                                    color = pal.accent,
                                                    style = SynapseTypeTokens.MetaStrong
                                                )
                                            }
                                            TextButton(onClick = {
                                                editingHabit = h
                                                editDraft = h.cleanFact
                                            }) {
                                                Text(
                                                    text = "Edit",
                                                    color = pal.ink2,
                                                    style = SynapseTypeTokens.MetaStrong
                                                )
                                            }
                                            TextButton(onClick = { onDeleteHabit(h) }) {
                                                Text(
                                                    text = "Hapus",
                                                    color = pal.danger,
                                                    style = SynapseTypeTokens.MetaStrong
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = SynapseUiTextFormatter.tidyCardText(h.cleanFact),
                                        color = pal.ink1,
                                        style = SynapseTypeTokens.Body
                                    )
                                }
                            }
                        }

                        2 -> {
                            items(filteredEpisodic, key = { "ep_${it.id}" }) { v ->
                                VaultVectorCardItem(
                                    pal = pal,
                                    v = v,
                                    allowArchive = true,
                                    onArchive = { onArchiveVector(v) },
                                    onDownloadR2 = onDownloadR2Artifact
                                )
                            }
                        }

                        else -> {
                            items(filteredBiolab, key = { "bio_${it.id}" }) { v ->
                                VaultVectorCardItem(
                                    pal = pal,
                                    v = v,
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
    }

    if (editingHabit != null) {
        AlertDialog(
            onDismissRequest = { editingHabit = null },
            title = { Text("Edit Fakta Memori", style = SynapseTypeTokens.Title) },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    textStyle = SynapseTypeTokens.Label,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = {
                TextButton(onClick = { editingHabit = null }) {
                    Text("Batal", style = SynapseTypeTokens.Label)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val target = editingHabit
                    val txt = editDraft.trim()
                    editingHabit = null
                    if (target != null && txt.isNotBlank()) onEditHabit(target, txt)
                }) {
                    Text("Simpan", style = SynapseTypeTokens.LabelStrong)
                }
            }
        )
    }
}

@Composable
internal fun VaultVectorCardItem(
    pal: SynapseSurfacePalette,
    v: VaultVectorItem,
    allowArchive: Boolean,
    onArchive: () -> Unit,
    onDownloadR2: (SynapseR2Artifact) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .calmCardSurface(pal = pal, cornerRadius = 16.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = v.title,
                color = pal.ink1,
                style = SynapseTypeTokens.BodyStrong,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (allowArchive) {
                TextButton(onClick = onArchive) {
                    Text(
                        text = "Arsipkan",
                        color = pal.danger,
                        style = SynapseTypeTokens.MetaStrong
                    )
                }
            }
        }
        Text(
            text = SynapseUiTextFormatter.tidyCardText(v.summary),
            color = pal.ink2,
            style = SynapseTypeTokens.Label
        )
        if (v.artifacts.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(v.artifacts) { art ->
                    Row(
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .clip(CircleShape)
                            .background(pal.bgSubtle)
                            .border(1.dp, pal.borderCol, CircleShape)
                            .clickable { onDownloadR2(art) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SynapseVectorIcon(glyph = SynapseGlyph.DOWNLOAD, tint = pal.accent, size = 14.dp)
                        Text(
                            text = "Unduh ${art.fileName}",
                            color = pal.ink1,
                            style = SynapseTypeTokens.MetaStrong
                        )
                    }
                }
            }
        }
    }
}

package id.gayuh.nexus.synapse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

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
    onGoHome: () -> Unit,
    onStartFreshConversation: () -> Unit,
    onOpenVaultTab: (Int) -> Unit,
    onSelectThread: (String) -> Unit,
    onTogglePinThread: (String) -> Unit,
    onDeleteThreadWithUndo: (SynapseChatThread) -> Unit,
    onUndoDeleteThread: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit
) {
    ModalDrawerSheet(
        drawerContainerColor = pal.bgDrawer,
        drawerContentColor = pal.ink1,
        modifier = Modifier
            .width(320.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SynapseSpaceTokens.minTouch)
                    .calmWellSurface(pal = pal, shape = CircleShape)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SynapseVectorIcon(glyph = SynapseGlyph.SEARCH, tint = pal.inkMuted, size = 18.dp)
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Cari percakapan...",
                            color = pal.inkMuted,
                            style = SynapseTypeTokens.Label
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = SynapseTypeTokens.Label.copy(color = pal.ink1),
                        cursorBrush = SolidColor(pal.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(SynapseSpaceTokens.minTouch)
                        .calmWellSurface(pal = pal, shape = CircleShape)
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
                Row(
                    modifier = Modifier
                        .weight(1.25f)
                        .height(SynapseSpaceTokens.minTouch)
                        .clip(CircleShape)
                        .background(pal.accent)
                        .clickable { onStartFreshConversation() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SynapseVectorIcon(glyph = SynapseGlyph.PLUS, tint = pal.onAccent, size = 18.dp)
                    Text(
                        text = "Chat Baru",
                        color = pal.onAccent,
                        style = SynapseTypeTokens.LabelStrong
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SynapseSpaceTokens.minTouch)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenVaultTab(0) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SynapseVectorIcon(glyph = SynapseGlyph.COUNCIL, tint = pal.ink2, size = 20.dp)
                            Text(
                                text = "Peta Konstelasi Ilmu",
                                color = pal.ink1,
                                style = SynapseTypeTokens.LabelStrong
                            )
                        }
                        if (wikiNodeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(pal.bgSubtle)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "$wikiNodeCount",
                                    color = pal.ink2,
                                    style = SynapseTypeTokens.MetaStrong
                                )
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SynapseSpaceTokens.minTouch)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenVaultTab(1) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SynapseVectorIcon(glyph = SynapseGlyph.VAULT, tint = pal.ink2, size = 20.dp)
                        Text(
                            text = "Brankas Memori & Fisik",
                            color = pal.ink1,
                            style = SynapseTypeTokens.LabelStrong
                        )
                    }
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SynapseSpaceTokens.minTouch)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onToggleGemsInDrawer() }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SynapseVectorIcon(glyph = SynapseGlyph.GEMS_DIAMOND, tint = pal.ink2, size = 20.dp)
                            Column {
                                Text(
                                    text = "Mode Fokus",
                                    color = pal.ink1,
                                    style = SynapseTypeTokens.LabelStrong
                                )
                                Text(
                                    text = gems[selectedGemIdx].first,
                                    color = pal.accent,
                                    style = SynapseTypeTokens.Meta
                                )
                            }
                        }
                        SynapseVectorIcon(glyph = SynapseGlyph.CHEVRON_DOWN, tint = pal.inkMuted, size = 16.dp)
                    }
                }

                if (showGemsInDrawer) {
                    itemsIndexed(gems) { gIdx, (gLabel, _) ->
                        val isSel = gIdx == selectedGemIdx
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 24.dp)
                                .height(SynapseSpaceTokens.minTouch)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSel) pal.accent.copy(alpha = 0.12f) else Color.Transparent)
                                .clickable { onSelectGem(gIdx) }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = gLabel,
                                color = if (isSel) pal.accent else pal.ink1,
                                style = if (isSel) SynapseTypeTokens.LabelStrong else SynapseTypeTokens.Label
                            )
                        }
                    }
                }

                if (stashedDeletedThread != null && undoRemainingDecisec > 0) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Dihapus (${"%.1f".format(Locale.US, undoRemainingDecisec / 10f)} dtk)",
                                color = pal.ink2,
                                style = SynapseTypeTokens.Meta
                            )
                            Text(
                                text = "Urungkan",
                                color = pal.accent,
                                style = SynapseTypeTokens.LabelStrong,
                                modifier = Modifier.clickable { onUndoDeleteThread() }
                            )
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Riwayat",
                        color = pal.inkMuted,
                        style = SynapseTypeTokens.MetaStrong,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }

                val filteredThreads = threads
                    .filter { (it.turns.isNotEmpty() || it.id == activeThreadId) && (searchQuery.isBlank() || it.title.contains(searchQuery, true)) }
                    .sortedByDescending { it.pinned }
                    .take(28)

                items(filteredThreads, key = { "drw_${it.id}" }) { th ->
                    val isActiveTh = th.id == activeThreadId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SynapseSpaceTokens.minTouch)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isActiveTh) pal.bgSubtle else Color.Transparent)
                            .clickable { onSelectThread(th.id) }
                            .padding(start = 12.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SynapseVectorIcon(
                                glyph = if (th.turns.isEmpty()) SynapseGlyph.HOME else SynapseGlyph.CHAT_BUBBLE,
                                tint = if (isActiveTh) pal.accent else pal.inkMuted,
                                size = 18.dp
                            )
                            Text(
                                text = if (th.turns.isEmpty()) "Home" else th.title,
                                color = pal.ink1,
                                style = if (isActiveTh) SynapseTypeTokens.LabelStrong else SynapseTypeTokens.Label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (th.turns.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(SynapseSpaceTokens.minTouch)
                                        .clip(CircleShape)
                                        .clickable { onTogglePinThread(th.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    SynapseVectorIcon(
                                        glyph = SynapseGlyph.STAR,
                                        tint = if (th.pinned) pal.amber else pal.inkMuted,
                                        size = 16.dp,
                                        filled = th.pinned
                                    )
                                }
                            }
                            if (threads.size > 1 && th.turns.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(SynapseSpaceTokens.minTouch)
                                        .clip(CircleShape)
                                        .clickable { onDeleteThreadWithUndo(th) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    SynapseVectorIcon(
                                        glyph = SynapseGlyph.CLOSE,
                                        tint = pal.inkMuted,
                                        size = 16.dp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .calmCardSurface(pal = pal, cornerRadius = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SynapseSpaceTokens.minTouch)
                        .clickable { onToggleTheme() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SynapseVectorIcon(
                        glyph = if (pal.isDaylightTheme) SynapseGlyph.MOON else SynapseGlyph.SUN,
                        tint = pal.ink2,
                        size = 18.dp
                    )
                    Text(
                        text = if (pal.isDaylightTheme) "Tema Terang" else "Tema Gelap",
                        color = pal.ink1,
                        style = SynapseTypeTokens.Label
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.5.dp,
                    color = pal.borderCol
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clickable { onOpenSettings() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SynapseVectorIcon(glyph = SynapseGlyph.SETTINGS, tint = pal.ink2, size = 18.dp)
                    Column {
                        Text(
                            text = "Setelan & Suara",
                            color = pal.ink1,
                            style = SynapseTypeTokens.LabelStrong
                        )
                        Text(
                            text = voiceEngine?.activeEngineBadge() ?: "TTS Neural Lokal",
                            color = pal.ink2,
                            style = SynapseTypeTokens.Meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

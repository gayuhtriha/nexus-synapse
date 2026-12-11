package id.gayuh.nexus.synapse

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun SynapseTopHeaderBar(
    backdrop: SynapseOpticalBackdropState?,
    pal: SynapseSurfacePalette,
    secret: String,
    models: List<Pair<String, String>>,
    selectedModel: String,
    onSelectModel: (String) -> Unit,
    showModelMenu: Boolean,
    onShowModelMenuChange: (Boolean) -> Unit,
    gems: List<Pair<String, String>>,
    selectedGemIdx: Int,
    isInActiveChat: Boolean,
    onToggleDrawer: () -> Unit,
    onGoHome: () -> Unit,
    onOpenVaultTab: (Int) -> Unit,
    onStartFreshConversation: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FloatingChromeIconButton(
                backdrop = backdrop,
                pal = pal,
                onClick = onToggleDrawer
            ) {
                SynapseVectorIcon(glyph = SynapseGlyph.MENU, tint = pal.ink1, size = 20.dp)
            }
            if (isInActiveChat) {
                FloatingChromeIconButton(
                    backdrop = backdrop,
                    pal = pal,
                    onClick = onGoHome
                ) {
                    SynapseVectorIcon(glyph = SynapseGlyph.HOME, tint = pal.accent, size = 20.dp)
                }
            }
        }

        Box(modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp)) {
            Row(
                modifier = Modifier
                    .widthIn(max = 216.dp)
                    .heightIn(min = SynapseSpaceTokens.minTouch)
                    .floatingOpticalGlass(backdrop = backdrop, pal = pal, shape = CircleShape)
                    .clickable { onShowModelMenuChange(true) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (secret.isNotBlank()) pal.emerald else pal.amber)
                )
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = models.firstOrNull { it.first == selectedModel }?.second ?: "Nexus Synapse",
                        color = pal.ink1,
                        style = SynapseTypeTokens.LabelStrong,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selectedGemIdx != 0) {
                        Text(
                            text = gems[selectedGemIdx].first,
                            color = pal.accent,
                            style = SynapseTypeTokens.Meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                SynapseVectorIcon(glyph = SynapseGlyph.CHEVRON_DOWN, tint = pal.ink2, size = 16.dp)
            }
            DropdownMenu(
                expanded = showModelMenu,
                onDismissRequest = { onShowModelMenuChange(false) }
            ) {
                models.forEach { (id, lbl) ->
                    val isSel = id == selectedModel
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = lbl,
                                color = if (isSel) pal.accent else pal.ink1,
                                style = if (isSel) SynapseTypeTokens.LabelStrong else SynapseTypeTokens.Label
                            )
                        },
                        onClick = {
                            onSelectModel(id)
                            onShowModelMenuChange(false)
                        }
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FloatingChromeIconButton(
                backdrop = backdrop,
                pal = pal,
                onClick = { onOpenVaultTab(0) }
            ) {
                SynapseVectorIcon(glyph = SynapseGlyph.COUNCIL, tint = pal.ink1, size = 20.dp)
            }
            if (!isInActiveChat) {
                FloatingChromeIconButton(
                    backdrop = backdrop,
                    pal = pal,
                    onClick = onStartFreshConversation
                ) {
                    SynapseVectorIcon(glyph = SynapseGlyph.PLUS, tint = pal.ink1, size = 20.dp)
                }
            }
        }
    }
}

@Composable
internal fun SynapseWelcomeEmptyStage(
    pal: SynapseSurfacePalette,
    topPadding: Dp,
    bottomPadding: Dp,
    coachPulse: ProactiveCoachPulse?,
    incognito: Boolean,
    expandFocusCoachCard: Boolean,
    onToggleExpandFocusCoachCard: () -> Unit,
    onOpenVaultTab: (Int) -> Unit,
    onSubmitPrompt: (rawQ: String, overrideModel: String?, skipUserBubble: Boolean) -> Unit
) {
    val suggestionItems = remember {
        listOf(
            Triple(
                "Atur ritme kerja & rencana malam",
                "Selaraskan fokus desain pagi, olahraga sore, dan batas ngoprek malam",
                "Lihat kondisi tidur dan HRV-ku hari ini, lalu bantu atur ritme kerja meja di kantor sampai sore plus apakah malam nanti enak buat olahraga atau lanjut ngulik proyek AI."
            ),
            Triple(
                "Peta Konstelasi Ilmu",
                "Jelajahi jaringan Wiki Markdown, relasi konsep, dan ekspor Obsidian",
                "__OPEN_GRAPH__"
            ),
            Triple(
                "Korelasi tidur, HRV & beban latihan",
                "Evaluasi tren pemulihan mingguan terhadap energi fokus harian",
                "Korelasikan pola jam tidur WIB, HRV, dan beban olahragaku beberapa hari terakhir terhadap energi kerjaku minggu ini."
            ),
            Triple(
                "Timer fokus & blok agenda malam",
                "Buat aksi satu ketuk langsung ke Jam dan Kalender sistem",
                "Pasang timer fokus 45 menit dan jadwalkan sesi ngulik proyek AI malam ini jam 19:30 sampai 21:00 di kalender."
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = topPadding + 24.dp,
                    bottom = bottomPadding
                )
            ),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.Top
    ) {
        Text(
            text = "Halo, Gayuh",
            color = pal.ink1,
            style = SynapseTypeTokens.Display
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Atur ritme hari ini, bedah tautan, atau lanjutkan proyekmu.",
            color = pal.ink2,
            style = SynapseTypeTokens.Body
        )
        Spacer(Modifier.height(24.dp))

        val pulse = coachPulse
        if (pulse != null && !incognito) {
            val isUnfit = pulse.trendCode.contains("KURANG_FIT", ignoreCase = true)
            val statusColor = if (isUnfit) pal.amber else pal.emerald
            val cleanBadgeLabel = SynapseUiTextFormatter.tidyCardText(pulse.trendBadge.substringBefore("(").trim())
                .ifBlank { if (isUnfit) "Butuh Pemulihan" else "Siap Fokus" }
            val briefParagraphs = remember(pulse.body) { SynapseUiTextFormatter.splitCleanParagraphs(pulse.body) }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                    .clickable { onToggleExpandFocusCoachCard() }
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(statusColor.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Text(
                                text = "Kesiapan ${pulse.readinessIndex}/100",
                                color = statusColor,
                                style = SynapseTypeTokens.MetaStrong
                            )
                        }
                        Text(
                            text = cleanBadgeLabel,
                            color = pal.ink1,
                            style = SynapseTypeTokens.LabelStrong,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    SynapseVectorIcon(
                        glyph = if (expandFocusCoachCard) SynapseGlyph.CHEVRON_DOWN else SynapseGlyph.CHEVRON_RIGHT,
                        tint = pal.inkMuted,
                        size = 18.dp,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }

                if (expandFocusCoachCard) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        briefParagraphs.forEach { para ->
                            Text(
                                text = para,
                                color = pal.ink1,
                                style = SynapseTypeTokens.Body
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .heightIn(min = SynapseSpaceTokens.minTouch)
                            .clip(CircleShape)
                            .background(pal.bgSubtle)
                            .clickable { onSubmitPrompt(pulse.recommendedPrompt, null, false) }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Susun rencana hari ini",
                            color = pal.accent,
                            style = SynapseTypeTokens.LabelStrong
                        )
                        SynapseVectorIcon(
                            glyph = SynapseGlyph.CHEVRON_RIGHT,
                            tint = pal.accent,
                            size = 16.dp
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .calmCardSurface(pal = pal, cornerRadius = 16.dp)
        ) {
            suggestionItems.forEachIndexed { index, (cardTitle, cardSub, promptCmd) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .clickable {
                            if (promptCmd == "__OPEN_GRAPH__") {
                                onOpenVaultTab(0)
                            } else {
                                onSubmitPrompt(promptCmd, null, false)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = cardTitle,
                            color = pal.ink1,
                            style = SynapseTypeTokens.BodyMedium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = cardSub,
                            color = pal.ink2,
                            style = SynapseTypeTokens.Label,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    SynapseVectorIcon(
                        glyph = SynapseGlyph.CHEVRON_RIGHT,
                        tint = pal.inkMuted,
                        size = 18.dp,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
                if (index < suggestionItems.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 0.5.dp,
                        color = pal.borderCol
                    )
                }
            }
        }
    }
}

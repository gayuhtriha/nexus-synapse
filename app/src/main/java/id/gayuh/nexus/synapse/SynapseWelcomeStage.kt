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
internal fun SynapseTopHeaderBar(
    pal: SynapseSurfacePalette,
    secret: String,
    models: List<Pair<String, String>>,
    selectedModel: String,
    onSelectModel: (String) -> Unit,
    showModelMenu: Boolean,
    onShowModelMenuChange: (Boolean) -> Unit,
    gems: List<Pair<String, String>>,
    selectedGemIdx: Int,
    onToggleDrawer: () -> Unit,
    onOpenVaultTab: (Int) -> Unit,
    onStartFreshConversation: () -> Unit
) {
    val isDaylightTheme = pal.isDaylightTheme
    val bgGlass = pal.bgGlass
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val emerald = pal.emerald
    val amber = pal.amber
    val borderCol = pal.borderCol
                // 1. SPACIOUS GOOGLE GEMINI TOP HEADER (44.dp Buttons + 16.sp Model Switcher)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconCircleButton(bgGlass, borderCol, diameter = 44.dp, onClick = {
                        onToggleDrawer()
                    }) {
                        SynapseVectorIcon(SynapseGlyph.MENU, ink1, size = 21.dp)
                    }

                    // Center Gemini Title + Model Selector Dropdown
                    Box {
                        Row(
                            modifier = Modifier
                                .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 10.dp)
                                .clickable { onShowModelMenuChange(true) }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (secret.isNotBlank()) emerald else amber)
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = models.firstOrNull { it.first == selectedModel }?.second ?: "Nexus Synapse",
                                    color = ink1,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                if (selectedGemIdx != 0) {
                                    Text(
                                        text = gems[selectedGemIdx].first,
                                        color = accent,
                                        fontSize = 11.8.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                            GeminiGlyphIcon(GeminiGlyph.CHEVRON_DOWN, ink2, size = 16.dp)
                        }
                        DropdownMenu(expanded = showModelMenu, onDismissRequest = { onShowModelMenuChange(false) }) {
                            models.forEach { (id, lbl) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = lbl,
                                            fontSize = 15.2.sp,
                                            fontWeight = if (id == selectedModel) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = { onSelectModel(id); onShowModelMenuChange(false) }
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassIconCircleButton(
                            bgGlass,
                            borderCol,
                            diameter = 44.dp,
                            onClick = {
                                onOpenVaultTab(0)
                            }
                        ) {
                            ConstellationGlyphIcon(accent, size = 21.dp)
                        }
                        GlassIconCircleButton(
                            bgGlass,
                            borderCol,
                            diameter = 44.dp,
                            onClick = { onStartFreshConversation() }
                        ) {
                            SynapseVectorIcon(SynapseGlyph.PLUS, ink1, size = 21.dp)
                        }
                    }
                }

}

@Composable
internal fun SynapseWelcomeEmptyStage(
    pal: SynapseSurfacePalette,
    coachPulse: ProactiveCoachPulse?,
    incognito: Boolean,
    expandFocusCoachCard: Boolean,
    onToggleExpandFocusCoachCard: () -> Unit,
    onOpenVaultTab: (Int) -> Unit,
    onSubmitPrompt: (rawQ: String, overrideModel: String?, skipUserBubble: Boolean) -> Unit
) {
    val isDaylightTheme = pal.isDaylightTheme
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val emerald = pal.emerald
    val amber = pal.amber
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 22.dp, vertical = 18.dp),
                            horizontalAlignment = Alignment.Start,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Spacer(Modifier.height(24.dp))
                            Text(
                                text = "Halo, Gayuh",
                                style = TextStyle(
                                    brush = Brush.linearGradient(
                                        listOf(Color(0xFF38BDF8), Color(0xFF818CF8), Color(0xFFC084FC))
                                    ),
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Mau atur ritme hari ini, bedah link, atau lanjut ngulik proyek?",
                                color = ink2,
                                fontSize = 21.sp,
                                lineHeight = 29.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(20.dp))

                            // Refractive Liquid Glass Readiness & Daily Context Brief Card
                            val pulse = coachPulse
                            if (pulse != null && !incognito) {
                                val isUnfit = pulse.trendCode.contains("KURANG_FIT", ignoreCase = true)
                                val badgeTone = if (isUnfit) amber else emerald
                                val cleanBadgeLabel = SynapseUiTextFormatter.tidyCardText(pulse.trendBadge.substringBefore("(").trim())
                                    .ifBlank { if (isUnfit) "Butuh Pemulihan" else "Siap Produktif" }
                                val briefParagraphs = remember(pulse.body) { SynapseUiTextFormatter.splitCleanParagraphs(pulse.body) }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 24.dp, tint = badgeTone, elevation = 10.dp)
                                        .clickable { onToggleExpandFocusCoachCard() }
                                        .padding(horizontal = 18.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(badgeTone.copy(alpha = 0.16f))
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.5.dp)
                                                        .clip(CircleShape)
                                                        .background(badgeTone)
                                                )
                                                Text(
                                                    text = "Kesiapan ${pulse.readinessIndex}/100",
                                                    color = badgeTone,
                                                    fontSize = 12.6.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            Text(
                                                text = cleanBadgeLabel,
                                                color = ink1,
                                                fontSize = 14.2.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = if (expandFocusCoachCard) "Ringkas" else "Buka",
                                            color = accent,
                                            fontSize = 13.2.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(start = 8.dp)
                                        )
                                    }
                                    if (expandFocusCoachCard) {
                                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                            briefParagraphs.forEach { para ->
                                                Text(
                                                    text = para,
                                                    color = ink1.copy(alpha = 0.90f),
                                                    fontSize = 14.8.sp,
                                                    lineHeight = 22.6.sp
                                                )
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .liquidGlassCapsule(isDaylight = isDaylightTheme, tint = accent, elevation = 4.dp)
                                                .clickable { onSubmitPrompt(pulse.recommendedPrompt, null, false) }
                                                .padding(horizontal = 16.dp, vertical = 9.dp)
                                        ) {
                                            Text("Atur Ritme Hari Ini →", color = accent, fontSize = 13.8.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                            }

                            // Liquid Glass Action Suggestion Cards (Clean 2-line hierarchy, zero mid-word clipping)
                            val suggestionCards = listOf(
                                Triple(
                                    "Atur Ritme Kerja & Rencana Malam",
                                    "Kerja meja di kantor siang, dilanjut olahraga sore atau ngulik proyek AI malam",
                                    "Lihat kondisi tidur dan HRV-ku hari ini, lalu bantu atur ritme kerja meja di kantor sampai sore plus apakah malam nanti enak buat olahraga atau lanjut ngulik proyek AI."
                                ),
                                Triple(
                                    "Peta Konstelasi Ilmu 60fps",
                                    "Jelajahi jaringan Wiki Markdown, taksonomi Garmin & ekspor ZIP Obsidian",
                                    "__OPEN_GRAPH__"
                                ),
                                Triple(
                                    "Korelasi Tidur, HRV & Performa",
                                    "Evaluasi jam tidur WIB, tebing sirkadian & VO2Max Forerunner 965",
                                    "Korelasikan pola jam tidur WIB, HRV, dan beban olahragaku beberapa hari terakhir terhadap energi kerjaku minggu ini."
                                ),
                                Triple(
                                    "Pasang Timer & Agenda Proyek Malam",
                                    "Kartu aksi 1-ketuk langsung ke Jam & Kalender perangkat",
                                    "Pasang timer fokus 45 menit dan jadwalkan sesi ngulik proyek AI malam ini jam 19:30 sampai 21:00 di kalender."
                                )
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                suggestionCards.forEach { (cardTitle, cardSub, promptCmd) ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 7.dp)
                                            .clickable {
                                                if (promptCmd == "__OPEN_GRAPH__") {
                                                    onOpenVaultTab(0)
                                                } else {
                                                    onSubmitPrompt(promptCmd, null, false)
                                                }
                                            }
                                            .padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = cardTitle,
                                                color = ink1,
                                                fontSize = 15.6.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = cardSub,
                                                color = ink2,
                                                fontSize = 13.4.sp,
                                                lineHeight = 19.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .padding(start = 12.dp)
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(accent.copy(alpha = 0.13f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("→", color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }
}

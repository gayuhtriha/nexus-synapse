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

@Immutable
data class SynapseSurfacePalette(
    val isDaylightTheme: Boolean,
    val bgApp: Color,
    val bgDrawer: Color,
    val bgGlass: Color,
    val bgCard: Color,
    val bgSubtle: Color,
    val ink1: Color,
    val ink2: Color,
    val accent: Color,
    val emerald: Color,
    val amber: Color,
    val borderCol: Color
)

fun buildSynapseSurfacePalette(isDaylightTheme: Boolean): SynapseSurfacePalette = SynapseSurfacePalette(
    isDaylightTheme = isDaylightTheme,
    bgApp = if (isDaylightTheme) Color(0xFFF1F5FC) else Color(0xFF070B12),
    bgDrawer = if (isDaylightTheme) Color(0xEBEEF3FB) else Color(0xE60D1321),
    bgGlass = if (isDaylightTheme) Color(0xD8FFFFFF) else Color(0xC4141D30),
    bgCard = if (isDaylightTheme) Color(0xE0FFFFFF) else Color(0xC9121A2B),
    bgSubtle = if (isDaylightTheme) Color(0xCCE2E9F6) else Color(0xB81A2438),
    ink1 = if (isDaylightTheme) Color(0xFF0F172A) else Color(0xFFF4F7FC),
    ink2 = if (isDaylightTheme) Color(0xFF4E5E78) else Color(0xFF9AA8BE),
    accent = if (isDaylightTheme) Color(0xFF1A56DB) else Color(0xFF60A5FA),
    emerald = if (isDaylightTheme) Color(0xFF059669) else Color(0xFF34D399),
    amber = if (isDaylightTheme) Color(0xFFD97706) else Color(0xFFFBBF24),
    borderCol = if (isDaylightTheme) Color(0x1A0F172A) else Color(0x2894A3B8)
)

val SYNAPSE_MODELS_CATALOG: List<Pair<String, String>> = listOf(
    "auto" to "Nexus Synapse · Otomatis",
    "claude-haiku-5-5" to "Claude Haiku 5.5",
    "gpt-6-luna" to "GPT-6 Luna",
    "gemini-3.5-flash-lite" to "Gemini 2.5 Lite ($0)",
    "claude-sonnet-5-5" to "Claude Sonnet 5.5",
    "gpt-6.2-sol" to "GPT-6.2 Sol",
    "council" to "Sidang 3-Cortex"
)

val SYNAPSE_GEMS_CATALOG: List<Pair<String, String>> = listOf(
    "Utama · Holistik" to "",
    "Fokus Kerja" to "Korelasikan jadwal kerja, beban tugas kognitif, dan kesiapan fisiologiku hari ini secara praktis.",
    "Mitra Belajar" to "Bahas secara konseptual, sistematis, dengan analogi jernih dan contoh nyata untuk sesi diskusi belajar.",
    "Arsitek Kode" to "Fokus sebagai arsitek perangkat lunak senior: solusi bersih, efisien, dan teruji.",
    "Riset & Sidang" to "Bedah secara sistematis dengan angka konkret, tabel perbandingan bila relevan, trade-off, dan kesimpulan tegas."
)

@Composable
internal fun GlassIconCircleButton(
    bgColor: Color,
    borderColor: Color,
    diameter: androidx.compose.ui.unit.Dp = 44.dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val isDaylight = bgColor.red > 0.5f
    Box(
        modifier = Modifier
            .size(diameter)
            .liquidGlassCapsule(isDaylight = isDaylight, elevation = 8.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
internal fun VectorActionChip(
    glyph: SynapseGlyph,
    label: String,
    textColor: Color,
    bgColor: Color,
    bold: Boolean = false,
    onClick: () -> Unit
) {
    val isDaylight = bgColor.red > 0.5f
    Row(
        modifier = Modifier
            .height(40.dp)
            .liquidGlassCapsule(
                isDaylight = isDaylight,
                tint = if (bold) textColor else Color.Unspecified,
                elevation = 4.dp
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        SynapseVectorIcon(glyph, textColor, size = 16.dp, filled = bold)
        Text(
            text = label,
            color = textColor,
            fontSize = 13.6.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}


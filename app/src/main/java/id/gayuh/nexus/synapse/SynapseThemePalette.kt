package id.gayuh.nexus.synapse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class SynapseSurfacePalette(
    val isDaylightTheme: Boolean,
    val bgApp: Color,
    val bgDrawer: Color,
    val bgGlass: Color,
    val glassEdge: Color,
    val bgCard: Color,
    val bgSubtle: Color,
    val ink1: Color,
    val ink2: Color,
    val inkMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val emerald: Color,
    val amber: Color,
    val danger: Color,
    val borderCol: Color,
    val liveBg: Color,
    val liveSurface: Color,
    val liveInk: Color,
    val liveMuted: Color
)

fun buildSynapseSurfacePalette(isDaylightTheme: Boolean): SynapseSurfacePalette =
    if (isDaylightTheme) {
        SynapseSurfacePalette(
            isDaylightTheme = true,
            bgApp = Color(0xFFF7F8FA),
            bgDrawer = Color(0xFFFDFDFE),
            bgGlass = Color(0xCCFFFFFF),
            glassEdge = Color(0x22111318),
            bgCard = Color(0xFFFFFFFF),
            bgSubtle = Color(0xFFEEF1F5),
            ink1 = Color(0xFF111318),
            ink2 = Color(0xFF5A6270),
            inkMuted = Color(0xFF848D9C),
            accent = Color(0xFF0066CC),
            onAccent = Color(0xFFFFFFFF),
            emerald = Color(0xFF059669),
            amber = Color(0xFFD97706),
            danger = Color(0xFFDC2626),
            borderCol = Color(0x14111318),
            liveBg = Color(0xFFF7F8FA),
            liveSurface = Color(0xFFFFFFFF),
            liveInk = Color(0xFF111318),
            liveMuted = Color(0xFF5A6270)
        )
    } else {
        SynapseSurfacePalette(
            isDaylightTheme = false,
            bgApp = Color(0xFF0B0D12),
            bgDrawer = Color(0xFF10131A),
            bgGlass = Color(0xC2131720),
            glassEdge = Color(0x24FFFFFF),
            bgCard = Color(0xFF131720),
            bgSubtle = Color(0xFF1A1F2B),
            ink1 = Color(0xFFF3F5F8),
            ink2 = Color(0xFF9BA3B2),
            inkMuted = Color(0xFF687080),
            accent = Color(0xFF3B82F6),
            onAccent = Color(0xFFFFFFFF),
            emerald = Color(0xFF34D399),
            amber = Color(0xFFFBBF24),
            danger = Color(0xFFF87171),
            borderCol = Color(0x14FFFFFF),
            liveBg = Color(0xFF0B0D12),
            liveSurface = Color(0xFF131720),
            liveInk = Color(0xFFF3F5F8),
            liveMuted = Color(0xFF9BA3B2)
        )
    }

fun buildSynapseMaterialColorScheme(pal: SynapseSurfacePalette): ColorScheme =
    if (pal.isDaylightTheme) {
        lightColorScheme(
            primary = pal.accent,
            onPrimary = pal.onAccent,
            primaryContainer = pal.bgSubtle,
            onPrimaryContainer = pal.ink1,
            secondary = pal.accent,
            onSecondary = pal.onAccent,
            background = pal.bgApp,
            onBackground = pal.ink1,
            surface = pal.bgCard,
            onSurface = pal.ink1,
            surfaceVariant = pal.bgSubtle,
            onSurfaceVariant = pal.ink2,
            surfaceContainer = pal.bgCard,
            surfaceContainerHigh = pal.bgCard,
            surfaceContainerHighest = pal.bgSubtle,
            outline = pal.borderCol,
            outlineVariant = pal.borderCol,
            error = pal.danger
        )
    } else {
        darkColorScheme(
            primary = pal.accent,
            onPrimary = pal.onAccent,
            primaryContainer = pal.bgSubtle,
            onPrimaryContainer = pal.ink1,
            secondary = pal.accent,
            onSecondary = pal.onAccent,
            background = pal.bgApp,
            onBackground = pal.ink1,
            surface = pal.bgCard,
            onSurface = pal.ink1,
            surfaceVariant = pal.bgSubtle,
            onSurfaceVariant = pal.ink2,
            surfaceContainer = pal.bgCard,
            surfaceContainerHigh = pal.bgCard,
            surfaceContainerHighest = pal.bgSubtle,
            outline = pal.borderCol,
            outlineVariant = pal.borderCol,
            error = pal.danger
        )
    }

fun Modifier.horizontalMenuSwipe(
    enabled: Boolean = true,
    thresholdDp: Dp = 72.dp,
    onSwipeLeft: (() -> Unit)? = null,
    onSwipeRight: (() -> Unit)? = null
): Modifier = composed {
    if (!enabled || (onSwipeLeft == null && onSwipeRight == null)) return@composed this
    val density = LocalDensity.current
    val thresholdPx = with(density) { thresholdDp.toPx() }
    val currentLeft by rememberUpdatedState(onSwipeLeft)
    val currentRight by rememberUpdatedState(onSwipeRight)
    var dragAccumPx by remember { mutableFloatStateOf(0f) }

    this.pointerInput(thresholdPx) {
        detectHorizontalDragGestures(
            onDragStart = { dragAccumPx = 0f },
            onHorizontalDrag = { _, dragAmount ->
                dragAccumPx += dragAmount
            },
            onDragCancel = { dragAccumPx = 0f },
            onDragEnd = {
                val total = dragAccumPx
                dragAccumPx = 0f
                if (total <= -thresholdPx) {
                    currentLeft?.invoke()
                } else if (total >= thresholdPx) {
                    currentRight?.invoke()
                }
            }
        )
    }
}

object SynapseTypeTokens {
    val allSizesSp: List<Int> = listOf(12, 14, 16, 18, 28)

    val Display = TextStyle(
        fontSize = 28.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.5).sp
    )
    val Title = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp
    )
    val Body = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal
    )
    val BodyMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium
    )
    val BodyStrong = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold
    )
    val Label = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium
    )
    val LabelStrong = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold
    )
    val Meta = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    )
    val MetaStrong = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum"
    )
}

object SynapseSpaceTokens {
    const val minTouchTargetDp: Int = 48
    val allGridDp: List<Int> = listOf(4, 8, 12, 16, 20, 24, 32, 48)

    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 20.dp
    val xxl: Dp = 24.dp
    val xxxl: Dp = 32.dp
    val minTouch: Dp = 48.dp
}

val SYNAPSE_MODELS_CATALOG: List<Pair<String, String>> = listOf(
    "auto" to "Nexus Synapse",
    "claude-haiku-5-5" to "Claude Haiku 5.5",
    "gpt-6-luna" to "GPT-6 Luna",
    "gemini-3.5-flash-lite" to "Gemini 2.5 Lite",
    "claude-sonnet-5-5" to "Claude Sonnet 5.5",
    "gpt-6.2-sol" to "GPT-6.2 Sol",
    "council" to "Sidang 3-Cortex"
)

val SYNAPSE_GEMS_CATALOG: List<Pair<String, String>> = listOf(
    "Utama" to "",
    "Fokus Kerja" to "Korelasikan jadwal kerja, beban tugas kognitif, dan kesiapan fisiologiku hari ini secara praktis.",
    "Mitra Belajar" to "Bahas secara konseptual, sistematis, dengan analogi jernih dan contoh nyata untuk sesi diskusi belajar.",
    "Arsitek Kode" to "Fokus sebagai arsitek perangkat lunak senior: solusi bersih, efisien, dan teruji.",
    "Riset & Sidang" to "Bedah secara sistematis dengan angka konkret, tabel perbandingan bila relevan, trade-off, dan kesimpulan tegas."
)

@Composable
internal fun FloatingChromeIconButton(
    backdrop: SynapseOpticalBackdropState?,
    pal: SynapseSurfacePalette,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(SynapseSpaceTokens.minTouch)
            .floatingOpticalGlass(backdrop = backdrop, pal = pal, shape = CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
internal fun QuietInlineActionButton(
    glyph: SynapseGlyph,
    label: String? = null,
    tint: Color,
    activeWellColor: Color = Color.Transparent,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .heightIn(min = SynapseSpaceTokens.minTouch)
            .clip(RoundedCornerShape(12.dp))
            .background(activeWellColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SynapseVectorIcon(glyph = glyph, tint = tint, size = 18.dp, filled = filled)
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                color = tint,
                style = if (filled) SynapseTypeTokens.MetaStrong else SynapseTypeTokens.Meta,
                maxLines = 1
            )
        }
    }
}

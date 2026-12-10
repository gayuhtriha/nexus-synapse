package id.gayuh.nexus.synapse

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Real GPU source-backed optical backdrop state (Compose 1.7 GraphicsLayer + RenderEffect blur).
 * Records only the scrolling viewport layer so floating navigation and composer bars blur live
 * content beneath them at 60-120fps without fake painted gradients or stacked content glass.
 */
@Stable
class SynapseOpticalBackdropState internal constructor(
    internal val contentLayer: GraphicsLayer
) {
    internal var sourceRootOffset by mutableStateOf(Offset.Zero)
    internal var hasRecordedContent by mutableStateOf(false)
}

@Composable
fun rememberSynapseOpticalBackdropState(): SynapseOpticalBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { SynapseOpticalBackdropState(layer) }
}

fun Modifier.opticalBackdropSource(state: SynapseOpticalBackdropState): Modifier = this
    .onGloballyPositioned { coords ->
        state.sourceRootOffset = coords.positionInRoot()
    }
    .drawWithContent {
        state.contentLayer.record {
            this@drawWithContent.drawContent()
        }
        state.hasRecordedContent = true
        drawLayer(state.contentLayer)
    }

/**
 * Apple HIG True Optical Liquid Glass: strictly reserved for floating functional chrome
 * (sticky top header, floating bottom composer capsule, transient attachment popover).
 */
fun Modifier.floatingOpticalGlass(
    backdrop: SynapseOpticalBackdropState?,
    pal: SynapseSurfacePalette,
    shape: Shape = CircleShape,
    blurRadius: Dp = 24.dp
): Modifier = composed {
    val density = LocalDensity.current
    var barRootOffset by remember { mutableStateOf(Offset.Zero) }
    val blurPx = with(density) { blurRadius.toPx().coerceAtLeast(1f) }
    val composeBlurEffect = remember(blurPx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AndroidRenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
        } else {
            null
        }
    }

    val fallbackFill = remember(pal) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pal.bgGlass
        } else {
            pal.bgCard.copy(alpha = 0.94f)
        }
    }

    val blurSamplingModifier = if (backdrop != null && composeBlurEffect != null) {
        Modifier
            .onGloballyPositioned { coords ->
                barRootOffset = coords.positionInRoot()
            }
            .graphicsLayer {
                clip = true
                this.shape = shape
                renderEffect = composeBlurEffect
            }
            .drawWithContent {
                drawRect(pal.bgApp)
                if (backdrop.hasRecordedContent) {
                    val dx = backdrop.sourceRootOffset.x - barRootOffset.x
                    val dy = backdrop.sourceRootOffset.y - barRootOffset.y
                    translate(left = dx, top = dy) {
                        drawLayer(backdrop.contentLayer)
                    }
                }
                drawContent()
            }
    } else {
        Modifier
    }

    this
        .clip(shape)
        .then(blurSamplingModifier)
        .background(fallbackFill, shape)
        .border(width = 0.5.dp, color = pal.glassEdge, shape = shape)
}

/**
 * Surface Ladder Step 4 (Card): Solid calm elevated surface with a 1.dp hairline border ONLY
 * (never border + drop shadow together, and never fake painted glass on content).
 */
fun Modifier.calmCardSurface(
    pal: SynapseSurfacePalette,
    cornerRadius: Dp = 16.dp
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    return this
        .clip(shape)
        .background(pal.bgCard, shape)
        .border(1.dp, pal.borderCol, shape)
}

/**
 * Surface Ladder Step 3 (Tinted Well): Quiet borderless background well for user chat prompts,
 * search inputs, code containers, and grouped controls.
 */
fun Modifier.calmWellSurface(
    pal: SynapseSurfacePalette,
    shape: Shape = RoundedCornerShape(16.dp)
): Modifier = this
    .clip(shape)
    .background(pal.bgSubtle, shape)

// Compatibility aliases for non-screen auxiliary canvas widgets (e.g. KnowledgeConstellation graph controls)
fun Modifier.liquidGlassSurface(
    isDaylight: Boolean,
    cornerRadius: Dp = 16.dp,
    tint: Color = Color.Unspecified,
    elevation: Dp = 0.dp
): Modifier {
    val pal = buildSynapseSurfacePalette(isDaylight)
    return calmCardSurface(pal, cornerRadius)
}

fun Modifier.liquidGlassCapsule(
    isDaylight: Boolean,
    tint: Color = Color.Unspecified,
    elevation: Dp = 0.dp
): Modifier {
    val pal = buildSynapseSurfacePalette(isDaylight)
    return this
        .clip(CircleShape)
        .background(pal.bgSubtle, CircleShape)
        .border(1.dp, pal.borderCol, CircleShape)
}

object SynapseUiTextFormatter {
    private val META_TAG_RE = Regex("(?i)^(?:\\[PINNED]\\s*|\\[topik:[^\\]]+]\\s*|\\[v\\d+]\\s*)+")
    private val WIKILINK_CLEAN_RE = Regex("\\[\\[([^\\]|#\\n]+)(?:\\|([^\\]\\n]+))?]]")
    private val MD_LINK_CLEAN_RE = Regex("\\[([^\\]]+)]\\([^)]+\\)")

    fun tidyCardText(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(META_TAG_RE, "")
            .replace(WIKILINK_CLEAN_RE) { mr ->
                val alias = mr.groupValues.getOrNull(2)?.trim().orEmpty()
                if (alias.isNotEmpty()) alias else mr.groupValues[1].trim()
            }
            .replace(MD_LINK_CLEAN_RE, "$1")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace(" -> ", " → ")
            .replace(" -- ", " — ")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    fun tidyMarkdownProse(raw: String): String {
        if (raw.isBlank()) return ""
        if (raw.contains("```")) return raw.trim()
        return raw
            .replace(" -> ", " → ")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    fun splitCleanParagraphs(raw: String): List<String> {
        val clean = tidyCardText(raw)
        if (clean.isBlank()) return emptyList()
        val explicit = clean.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        if (explicit.size >= 2) return explicit
        val sentences = clean.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (sentences.size <= 2) return listOf(clean)
        val mid = (sentences.size + 1) / 2
        return listOf(
            sentences.take(mid).joinToString(" "),
            sentences.drop(mid).joinToString(" ")
        ).filter { it.isNotBlank() }
    }
}

package id.gayuh.nexus.synapse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Ambient refractive caustic backdrop so translucent Liquid Glass cards pick up subtle depth & color
@Composable
fun LiquidGlassAmbientBackdrop(
    isDaylightTheme: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (isDaylightTheme) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x2438BDF8), Color.Transparent),
                    center = Offset(w * 0.16f, h * 0.24f),
                    radius = w * 0.72f
                ),
                radius = w * 0.72f,
                center = Offset(w * 0.16f, h * 0.24f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1E818CF8), Color.Transparent),
                    center = Offset(w * 0.86f, h * 0.54f),
                    radius = w * 0.68f
                ),
                radius = w * 0.68f,
                center = Offset(w * 0.86f, h * 0.54f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1834D399), Color.Transparent),
                    center = Offset(w * 0.28f, h * 0.84f),
                    radius = w * 0.64f
                ),
                radius = w * 0.64f,
                center = Offset(w * 0.28f, h * 0.84f)
            )
        } else {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x221D4ED8), Color.Transparent),
                    center = Offset(w * 0.15f, h * 0.26f),
                    radius = w * 0.76f
                ),
                radius = w * 0.76f,
                center = Offset(w * 0.15f, h * 0.26f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1A38BDF8), Color.Transparent),
                    center = Offset(w * 0.88f, h * 0.56f),
                    radius = w * 0.70f
                ),
                radius = w * 0.70f,
                center = Offset(w * 0.88f, h * 0.56f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x168B5CF6), Color.Transparent),
                    center = Offset(w * 0.30f, h * 0.86f),
                    radius = w * 0.66f
                ),
                radius = w * 0.66f,
                center = Offset(w * 0.30f, h * 0.86f)
            )
        }
    }
}

fun Modifier.liquidGlassSurface(
    isDaylight: Boolean,
    cornerRadius: Dp = 24.dp,
    tint: Color = Color.Unspecified,
    elevation: Dp = 8.dp
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    return this.liquidGlassStyledShape(
        isDaylight = isDaylight,
        shape = shape,
        cornerRadius = cornerRadius,
        tint = tint,
        elevation = elevation
    )
}

fun Modifier.liquidGlassCapsule(
    isDaylight: Boolean,
    tint: Color = Color.Unspecified,
    elevation: Dp = 6.dp
): Modifier {
    return this.liquidGlassStyledShape(
        isDaylight = isDaylight,
        shape = CircleShape,
        cornerRadius = 50.dp,
        tint = tint,
        elevation = elevation
    )
}

fun Modifier.liquidGlassBubble(
    isDaylight: Boolean,
    shape: Shape,
    tint: Color = Color.Unspecified,
    elevation: Dp = 6.dp
): Modifier {
    return this.liquidGlassStyledShape(
        isDaylight = isDaylight,
        shape = shape,
        cornerRadius = 24.dp,
        tint = tint,
        elevation = elevation
    )
}

private fun Modifier.liquidGlassStyledShape(
    isDaylight: Boolean,
    shape: Shape,
    cornerRadius: Dp,
    tint: Color,
    elevation: Dp
): Modifier {
    val hasTint = tint != Color.Unspecified
    val shadowMod = if (elevation > 0.dp) {
        Modifier.shadow(
            elevation = elevation,
            shape = shape,
            ambientColor = if (isDaylight) Color(0x160F172A) else Color(0x40000000),
            spotColor = if (isDaylight) Color(0x1C1E3A8A) else Color(0x48020617)
        )
    } else {
        Modifier
    }

    return this
        .then(shadowMod)
        .clip(shape)
        .drawWithCache {
            val crPx = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) * 0.5f)
            val strokePx = 1.15.dp.toPx()

            val baseTop = if (isDaylight) Color(0xECFFFFFF) else Color(0xDF1A2438)
            val baseMid = if (isDaylight) Color(0xD6F5F9FF) else Color(0xCC12192B)
            val baseBot = if (isDaylight) Color(0xC9E9F0FC) else Color(0xC20D1322)

            val fillTop = if (hasTint) lerp(baseTop, tint.copy(alpha = baseTop.alpha), if (isDaylight) 0.14f else 0.20f) else baseTop
            val fillMid = if (hasTint) lerp(baseMid, tint.copy(alpha = baseMid.alpha), if (isDaylight) 0.08f else 0.13f) else baseMid
            val fillBot = if (hasTint) lerp(baseBot, tint.copy(alpha = baseBot.alpha), if (isDaylight) 0.11f else 0.16f) else baseBot

            val bodyBrush = Brush.linearGradient(
                colors = listOf(fillTop, fillMid, fillBot),
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height)
            )

            val sheenHeight = (size.height * 0.38f).coerceAtLeast(12f)
            val topMeniscusBrush = Brush.verticalGradient(
                colors = listOf(
                    if (isDaylight) Color(0x80FFFFFF) else Color(0x24FFFFFF),
                    Color.Transparent
                ),
                startY = 0f,
                endY = sheenHeight
            )

            val rimTopLeft = when {
                hasTint && isDaylight -> lerp(Color(0xF5FFFFFF), tint.copy(alpha = 0.72f), 0.35f)
                hasTint -> lerp(Color(0x78FFFFFF), tint.copy(alpha = 0.78f), 0.48f)
                isDaylight -> Color(0xF5FFFFFF)
                else -> Color(0x5CFFFFFF)
            }
            val rimCenter = if (isDaylight) Color(0x1E0F172A) else Color(0x1894A3B8)
            val rimBotRight = when {
                hasTint -> tint.copy(alpha = if (isDaylight) 0.34f else 0.42f)
                isDaylight -> Color(0x3338BDF8)
                else -> Color(0x3638BDF8)
            }
            val fresnelBorderBrush = Brush.linearGradient(
                colors = listOf(rimTopLeft, rimCenter, rimBotRight),
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height)
            )

            onDrawBehind {
                drawRect(brush = bodyBrush)
                drawRect(brush = topMeniscusBrush, size = Size(size.width, sheenHeight))
                drawRoundRect(
                    brush = fresnelBorderBrush,
                    topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
                    size = Size(
                        (size.width - strokePx).coerceAtLeast(1f),
                        (size.height - strokePx).coerceAtLeast(1f)
                    ),
                    cornerRadius = CornerRadius(crPx, crPx),
                    style = Stroke(width = strokePx)
                )
            }
        }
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

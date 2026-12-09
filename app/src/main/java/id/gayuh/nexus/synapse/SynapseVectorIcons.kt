package id.gayuh.nexus.synapse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

enum class SynapseGlyph {
    MENU,
    PLUS,
    MOON,
    SUN,
    SETTINGS,
    VAULT,
    SHIELD_MEM,
    SHIELD_INCOG,
    MIC,
    SEND_UP,
    PLAY_AUDIO,
    STOP_AUDIO,
    COPY,
    REFRESH,
    SPARKLE,
    COUNCIL,
    PIN,
    PDF_DOC,
    DOWNLOAD,
    CANVAS_WIN,
    CLOSE,
    STAR,
    PAUSE,
    BELL
}

@Composable
fun SynapseVectorIcon(
    glyph: SynapseGlyph,
    tint: Color,
    size: Dp = 16.dp,
    strokeDp: Dp = 1.75.dp,
    filled: Boolean = false,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = strokeDp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val cx = w * 0.5f
        val cy = h * 0.5f

        when (glyph) {
            SynapseGlyph.MENU -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.28f), Offset(w * 0.82f, h * 0.28f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.50f), Offset(w * 0.68f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.72f), Offset(w * 0.82f, h * 0.72f), sw, StrokeCap.Round)
            }
            SynapseGlyph.PLUS -> {
                drawLine(tint, Offset(cx, h * 0.20f), Offset(cx, h * 0.80f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.20f, cy), Offset(w * 0.80f, cy), sw, StrokeCap.Round)
            }
            SynapseGlyph.MOON -> {
                val p = Path().apply {
                    addArc(
                        androidx.compose.ui.geometry.Rect(w * 0.18f, h * 0.18f, w * 0.82f, h * 0.82f),
                        35f,
                        255f
                    )
                }
                drawPath(p, tint, style = stroke)
                drawCircle(tint.copy(alpha = 0.35f), radius = w * 0.10f, center = Offset(w * 0.64f, h * 0.32f))
            }
            SynapseGlyph.SUN -> {
                drawCircle(tint, radius = w * 0.21f, center = Offset(cx, cy), style = stroke)
                for (i in 0 until 8) {
                    val a = (i * 45.0) * Math.PI / 180.0
                    val r1 = w * 0.32f
                    val r2 = w * 0.43f
                    drawLine(
                        tint,
                        Offset(cx + (cos(a) * r1).toFloat(), cy + (sin(a) * r1).toFloat()),
                        Offset(cx + (cos(a) * r2).toFloat(), cy + (sin(a) * r2).toFloat()),
                        sw * 0.85f,
                        StrokeCap.Round
                    )
                }
            }
            SynapseGlyph.SETTINGS -> {
                drawCircle(tint, radius = w * 0.16f, center = Offset(cx, cy), style = stroke)
                drawCircle(tint.copy(alpha = 0.55f), radius = w * 0.34f, center = Offset(cx, cy), style = Stroke(sw * 0.85f))
                for (i in 0 until 6) {
                    val a = (i * 60.0) * Math.PI / 180.0
                    drawLine(
                        tint,
                        Offset(cx + (cos(a) * w * 0.30f).toFloat(), cy + (sin(a) * h * 0.30f).toFloat()),
                        Offset(cx + (cos(a) * w * 0.43f).toFloat(), cy + (sin(a) * h * 0.43f).toFloat()),
                        sw,
                        StrokeCap.Round
                    )
                }
            }
            SynapseGlyph.VAULT -> {
                val p = Path().apply {
                    moveTo(cx, h * 0.14f)
                    lineTo(w * 0.84f, h * 0.32f)
                    lineTo(w * 0.84f, h * 0.68f)
                    lineTo(cx, h * 0.86f)
                    lineTo(w * 0.16f, h * 0.68f)
                    lineTo(w * 0.16f, h * 0.32f)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawCircle(tint, radius = w * 0.11f, center = Offset(cx, cy))
            }
            SynapseGlyph.SHIELD_MEM -> {
                val p = Path().apply {
                    moveTo(cx, h * 0.13f)
                    lineTo(w * 0.80f, h * 0.25f)
                    lineTo(w * 0.76f, h * 0.58f)
                    quadraticTo(cx, h * 0.86f, cx, h * 0.88f)
                    quadraticTo(cx, h * 0.86f, w * 0.24f, h * 0.58f)
                    lineTo(w * 0.20f, h * 0.25f)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawLine(tint, Offset(w * 0.38f, cy), Offset(w * 0.47f, h * 0.60f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.47f, h * 0.60f), Offset(w * 0.64f, h * 0.40f), sw, StrokeCap.Round)
            }
            SynapseGlyph.SHIELD_INCOG -> {
                drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.33f, h * 0.58f), style = stroke)
                drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.67f, h * 0.58f), style = stroke)
                drawLine(tint, Offset(w * 0.15f, h * 0.34f), Offset(w * 0.85f, h * 0.34f), sw, StrokeCap.Round)
            }
            SynapseGlyph.MIC -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.34f, h * 0.14f),
                    size = Size(w * 0.32f, h * 0.46f),
                    cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                    style = stroke
                )
                drawArc(
                    color = tint,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.22f, h * 0.34f),
                    size = Size(w * 0.56f, h * 0.40f),
                    style = stroke
                )
                drawLine(tint, Offset(cx, h * 0.74f), Offset(cx, h * 0.88f), sw, StrokeCap.Round)
            }
            SynapseGlyph.SEND_UP -> {
                drawLine(tint, Offset(cx, h * 0.80f), Offset(cx, h * 0.20f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.26f, h * 0.44f), Offset(cx, h * 0.20f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.74f, h * 0.44f), Offset(cx, h * 0.20f), sw, StrokeCap.Round)
            }
            SynapseGlyph.PLAY_AUDIO -> {
                val p = Path().apply {
                    moveTo(w * 0.28f, h * 0.22f)
                    lineTo(w * 0.78f, cy)
                    lineTo(w * 0.28f, h * 0.78f)
                    close()
                }
                drawPath(p, tint)
            }
            SynapseGlyph.STOP_AUDIO -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.24f, h * 0.24f),
                    size = Size(w * 0.52f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f)
                )
            }
            SynapseGlyph.COPY -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.32f, h * 0.30f),
                    Size(w * 0.48f, h * 0.52f),
                    CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.20f, h * 0.66f), Offset(w * 0.20f, h * 0.20f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.20f, h * 0.20f), Offset(w * 0.64f, h * 0.20f), sw, StrokeCap.Round)
            }
            SynapseGlyph.REFRESH -> {
                drawArc(
                    tint,
                    startAngle = -40f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.76f, h * 0.18f), Offset(w * 0.78f, h * 0.38f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.34f), Offset(w * 0.78f, h * 0.38f), sw, StrokeCap.Round)
            }
            SynapseGlyph.SPARKLE -> {
                val p = Path().apply {
                    moveTo(cx, h * 0.12f)
                    quadraticTo(cx, cy, w * 0.88f, cy)
                    quadraticTo(cx, cy, cx, h * 0.88f)
                    quadraticTo(cx, cy, w * 0.12f, cy)
                    quadraticTo(cx, cy, cx, h * 0.12f)
                    close()
                }
                if (filled) drawPath(p, tint) else drawPath(p, tint, style = stroke)
            }
            SynapseGlyph.COUNCIL -> {
                drawCircle(tint, radius = w * 0.12f, center = Offset(cx, h * 0.24f), style = stroke)
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.24f, h * 0.72f), style = stroke)
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.76f, h * 0.72f), style = stroke)
                drawLine(tint.copy(alpha = 0.65f), Offset(cx, h * 0.36f), Offset(w * 0.31f, h * 0.62f), sw * 0.8f)
                drawLine(tint.copy(alpha = 0.65f), Offset(cx, h * 0.36f), Offset(w * 0.69f, h * 0.62f), sw * 0.8f)
                drawLine(tint.copy(alpha = 0.65f), Offset(w * 0.36f, h * 0.72f), Offset(w * 0.64f, h * 0.72f), sw * 0.8f)
            }
            SynapseGlyph.PIN -> {
                drawCircle(tint, radius = w * 0.19f, center = Offset(cx, h * 0.34f), style = stroke)
                drawLine(tint, Offset(cx, h * 0.53f), Offset(cx, h * 0.86f), sw, StrokeCap.Round)
            }
            SynapseGlyph.PDF_DOC -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.22f, h * 0.14f),
                    Size(w * 0.56f, h * 0.72f),
                    CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.34f, h * 0.42f), Offset(w * 0.66f, h * 0.42f), sw * 0.85f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.58f), Offset(w * 0.58f, h * 0.58f), sw * 0.85f, StrokeCap.Round)
            }
            SynapseGlyph.DOWNLOAD -> {
                drawLine(tint, Offset(cx, h * 0.16f), Offset(cx, h * 0.64f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.30f, h * 0.46f), Offset(cx, h * 0.66f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.70f, h * 0.46f), Offset(cx, h * 0.66f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.22f, h * 0.82f), Offset(w * 0.78f, h * 0.82f), sw, StrokeCap.Round)
            }
            SynapseGlyph.CANVAS_WIN -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.16f, h * 0.20f),
                    Size(w * 0.68f, h * 0.60f),
                    CornerRadius(w * 0.09f, w * 0.09f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.16f, h * 0.38f), Offset(w * 0.84f, h * 0.38f), sw * 0.85f)
            }
            SynapseGlyph.CLOSE -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.76f, h * 0.76f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.24f, h * 0.76f), sw, StrokeCap.Round)
            }
            SynapseGlyph.STAR -> {
                val p = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) w * 0.40f else w * 0.18f
                    val a = ((i * 36.0) - 90.0) * Math.PI / 180.0
                    val x = cx + (cos(a) * r).toFloat()
                    val y = cy + (sin(a) * r).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                if (filled) drawPath(p, tint) else drawPath(p, tint, style = stroke)
            }
            SynapseGlyph.PAUSE -> {
                drawLine(tint, Offset(w * 0.36f, h * 0.24f), Offset(w * 0.36f, h * 0.76f), sw * 1.15f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.64f, h * 0.24f), Offset(w * 0.64f, h * 0.76f), sw * 1.15f, StrokeCap.Round)
            }
            SynapseGlyph.BELL -> {
                drawArc(
                    tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.24f, h * 0.18f),
                    size = Size(w * 0.52f, h * 0.50f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.24f, h * 0.43f), Offset(w * 0.20f, h * 0.68f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.43f), Offset(w * 0.80f, h * 0.68f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.68f), Offset(w * 0.82f, h * 0.68f), sw, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.07f, center = Offset(cx, h * 0.82f))
            }
        }
    }
}

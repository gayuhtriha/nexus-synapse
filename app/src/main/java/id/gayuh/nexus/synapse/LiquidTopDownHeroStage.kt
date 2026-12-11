package id.gayuh.nexus.synapse

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Operate surface restraint: top-down hero blob is retired from the daily workspace canvas
 * so typography, readiness cards, and optical floating glass carry visual hierarchy cleanly.
 */
@Composable
fun LiquidTopDownHeroStage(
    bgColor: Color,
    compact: Boolean,
    isActiveEnergy: Boolean,
    liveAmplitude01: Float = 0f,
    isLightStatusBar: Boolean = false,
    expandedHeight: Dp = 0.dp,
    compactHeight: Dp = 0.dp,
    onClickCompact: (() -> Unit)? = null
) {
    Spacer(modifier = Modifier.fillMaxWidth().height(0.dp))
}

/**
 * Calm optical cobalt-pearl voice interference ring reserved strictly for the dedicated
 * Synapse Live voice focus stage, honoring Light (Alabaster Pearl) & Dark (Obsidian) parity.
 */
@Composable
fun PrismaticThinFilmBubbleCanvas(
    voiceState: String,
    amplitude01: Float,
    diameter: Dp = 224.dp,
    miniMode: Boolean = false,
    isDaylight: Boolean = false,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, ev ->
            isResumed = ev == Lifecycle.Event.ON_RESUME || ev == Lifecycle.Event.ON_START
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val isActive = voiceState == "LISTENING" || voiceState == "SPEAKING" || voiceState == "THINKING"
    val smoothAmp by animateFloatAsState(
        targetValue = when {
            voiceState == "LISTENING" || voiceState == "SPEAKING" -> amplitude01.coerceIn(0.14f, 1f)
            voiceState == "THINKING" -> 0.30f
            else -> 0.05f
        },
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
        label = "opticalVoiceAmp"
    )

    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isResumed, isActive, miniMode) {
        if (!isResumed) return@LaunchedEffect
        val startNs = withFrameNanos { it }
        val basePhase = phase
        while (isResumed) {
            var keep = true
            withFrameNanos { now ->
                val dt = ((now - startNs) / 1_000_000_000.0).toFloat()
                val speed = if (isActive) 2.1f else 0.65f
                phase = basePhase + dt * speed
                if (miniMode && !isActive && dt > 3.0f) keep = false
            }
            if (!keep) break
        }
    }

    val glowPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            maskFilter = BlurMaskFilter(if (miniMode) 10f else 36f, BlurMaskFilter.Blur.NORMAL)
        }
    }

    val coreColors = if (isDaylight) {
        listOf(Color(0xFFFFFFFF), Color(0xFFEEF4FC), Color(0xFFDCE8FA))
    } else {
        listOf(Color(0xFF0B0D12), Color(0xFF101521), Color(0xFF162033))
    }

    val outerRingColors = if (isDaylight) {
        listOf(
            Color(0xFF0066CC),
            Color(0xFF2563EB),
            Color(0xFF60A5FA),
            Color(0xFF0284C7),
            Color(0xFF0066CC)
        )
    } else {
        listOf(
            Color(0xFF2563EB),
            Color(0xFF60A5FA),
            Color(0xFF93C5FD),
            Color(0xFF3B82F6),
            Color(0xFF2563EB)
        )
    }

    val crestRingColors = if (isDaylight) {
        listOf(
            Color(0xFF0066CC),
            Color(0x442563EB),
            Color(0xFF38BDF8),
            Color(0x440066CC),
            Color(0xFF0066CC)
        )
    } else {
        listOf(
            Color(0xFFEFF6FF),
            Color(0x3393C5FD),
            Color(0xFFFFFFFF),
            Color(0x3360A5FA),
            Color(0xFFEFF6FF)
        )
    }

    Canvas(modifier = modifier.size(diameter)) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val baseR = minOf(size.width, size.height) * (if (miniMode) 0.36f else 0.34f)
        val steps = if (miniMode) 48 else 96

        if (!miniMode) {
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                glowPaint.color = (if (isDaylight) Color(0x280066CC) else Color(0x403B82F6)).toArgb()
                nc.drawCircle(
                    cx - baseR * 0.10f * cos(phase),
                    cy - baseR * 0.10f * sin(phase),
                    baseR * (1.04f + smoothAmp * 0.14f),
                    glowPaint
                )
            }
        }

        drawCircle(
            brush = Brush.radialGradient(
                colors = coreColors,
                center = Offset(cx, cy),
                radius = baseR * 1.02f
            ),
            radius = baseR * 0.96f,
            center = Offset(cx, cy)
        )

        fun buildWaveRingPath(harmonicShift: Float, ampScale: Float, radiusScale: Float): Path {
            val p = Path()
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps.toFloat()) * (2f * PI.toFloat())
                val w1 = sin(theta * 3f + phase * 1.5f + harmonicShift) * 0.048f
                val w2 = cos(theta * 5f - phase * 2.0f + harmonicShift * 1.3f) * 0.032f
                val r = baseR * radiusScale * (1f + (w1 + w2) * (0.32f + smoothAmp * ampScale))
                val x = cx + cos(theta) * r
                val y = cy + sin(theta) * r
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            return p
        }

        val swOuter = if (miniMode) 2.0.dp.toPx() else 4.5.dp.toPx()
        val swCrest = if (miniMode) 1.2.dp.toPx() else 2.0.dp.toPx()

        drawPath(
            path = buildWaveRingPath(0.0f, 1.25f, 1.02f),
            brush = Brush.sweepGradient(colors = outerRingColors, center = Offset(cx, cy)),
            style = Stroke(width = swOuter, cap = StrokeCap.Round)
        )

        drawPath(
            path = buildWaveRingPath(1.8f, 1.05f, 0.99f),
            brush = Brush.sweepGradient(colors = crestRingColors, center = Offset(cx, cy)),
            style = Stroke(width = swCrest, cap = StrokeCap.Round)
        )
    }
}

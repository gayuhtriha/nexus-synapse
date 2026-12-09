package id.gayuh.nexus.synapse

import android.graphics.BlurMaskFilter
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val LIQUID_PEARL_TOUCH_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float3 uBg;
uniform float uEnergy;
uniform float2 uTouch;
uniform float uTouchAmp;
uniform float uDark;

float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

float liquidField(float2 p, float t, float energy, float2 touchPt, float touchAmp) {
    float flowY = p.y - t * 0.22;
    float w1 = sin(p.x * 5.0 + flowY * 6.2) * 0.030;
    float w2 = cos(p.x * 8.2 - flowY * 7.5 + t * 0.48) * 0.015;
    float2 q = p + float2(w2, w1);
    float d = q.y - (0.19 + 0.060 * sin(p.x * 3.0 + t * 0.62) + 0.032 * cos(p.x * 5.4 - t * 0.82));
    float2 cMain = float2(0.08 + 0.09 * sin(t * 0.50), 0.50 + 0.075 * sin(t * 0.66 - 0.7));
    d = smin(d, length(q - cMain) - (0.31 + 0.035 * energy), 0.25);
    float2 cLeft = float2(-0.23 + 0.08 * cos(t * 0.45), 0.30 + 0.085 * sin(t * 0.60 + 1.1));
    d = smin(d, length(q - cLeft) - 0.26, 0.24);
    float f1 = fract(t * 0.13);
    float2 s1 = float2(-0.08 + 0.14 * sin(f1 * 5.0 + 0.4), mix(-0.08, 0.56, f1));
    d = smin(d, length(q - s1) - 0.23 * sin(f1 * 3.14159265), 0.22);
    if (touchAmp > 0.01) {
        d = smin(d, length(q - touchPt) - (0.17 * touchAmp), 0.26);
    }
    return d;
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uRes, float2(1.0, 1.0));
    float aspect = clamp(uRes.x / max(uRes.y, 1.0), 0.55, 2.5);
    float2 p = float2((uv.x - 0.5) * aspect, uv.y);
    float2 tPt = float2((uTouch.x - 0.5) * aspect, uTouch.y);
    float t = uTime * (1.0 + 0.52 * uEnergy);
    float d = liquidField(p, t, uEnergy, tPt, uTouchAmp);
    float auraBoost = uDark > 0.5 ? 0.22 : 0.14;
    float outerAura = exp(-max(d, 0.0) * 17.5) * auraBoost * smoothstep(0.99, 0.56, uv.y);
    float3 bgWithAura = mix(uBg, float3(0.16, 0.46, 0.98), outerAura);
    if (d > 0.014) return half4(bgWithAura, 1.0);

    float eps = 0.0045;
    float dx = liquidField(p + float2(eps, 0.0), t, uEnergy, tPt, uTouchAmp) - liquidField(p - float2(eps, 0.0), t, uEnergy, tPt, uTouchAmp);
    float dy = liquidField(p + float2(0.0, eps), t, uEnergy, tPt, uTouchAmp) - liquidField(p - float2(0.0, eps), t, uEnergy, tPt, uTouchAmp);
    float foldWave = sin(p.x * 10.5 - (p.y - t * 0.28) * 9.0 + sin(p.y * 5.8 + t)) * 0.017;
    float3 N = normalize(float3(dx + foldWave, dy - foldWave * 0.8, 0.038));
    float3 V = float3(0.0, 0.0, 1.0);
    float thickness = clamp(-d * 3.4, 0.0, 1.0);
    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 2.3);

    float ridgeShade = clamp(0.5 + 0.5 * dot(N, normalize(float3(-0.45, -0.60, 0.66))), 0.0, 1.0);
    float3 deepBase = uDark > 0.5 ? float3(0.015, 0.045, 0.26) : float3(0.025, 0.14, 0.58);
    float3 col = mix(deepBase, float3(0.05, 0.34, 0.96), smoothstep(0.08, 0.68, ridgeShade));
    col = mix(col, float3(0.45, 0.80, 1.00), smoothstep(0.54, 0.95, ridgeShade) * 0.76);
    col = mix(col, float3(0.93, 0.97, 1.00), fresnel * 0.55);

    float2 cMain = mix(float2(0.08 + 0.09 * sin(t * 0.50), 0.50 + 0.075 * sin(t * 0.66 - 0.7)), tPt, uTouchAmp * 0.45);
    float2 emberPos = cMain + float2(0.06 + 0.03 * cos(t * 0.8), 0.04 + 0.03 * sin(t * 0.7));
    float2 ed = p - emberPos;
    float emberGlow = exp(-dot(ed, ed) * 18.5) * smoothstep(0.04, 0.55, thickness);
    col = mix(col, mix(float3(0.98, 0.34, 0.08), float3(0.95, 0.58, 0.78), ridgeShade * 0.58), clamp(emberGlow * 1.15, 0.0, 0.90));

    float3 L1 = normalize(float3(-0.42, -0.58, 0.70));
    float3 L2 = normalize(float3(0.48, -0.25, 0.84));
    float spec1 = pow(max(dot(reflect(-L1, N), V), 0.0), 28.0);
    float spec2 = pow(max(dot(reflect(-L2, N), V), 0.0), 46.0);
    col += float3(0.90, 0.96, 1.0) * (spec1 * 0.64 + spec2 * 0.40);

    float edgeAlpha = smoothstep(0.014, -0.016, d) * smoothstep(0.99, 0.80, uv.y);
    return half4(mix(bgWithAura, col, edgeAlpha), 1.0);
}
"""

@Composable
fun LiquidTopDownHeroStage(
    bgColor: Color,
    compact: Boolean,
    isActiveEnergy: Boolean,
    liveAmplitude01: Float = 0f,
    isLightStatusBar: Boolean = false,
    expandedHeight: Dp = 325.dp,
    compactHeight: Dp = 76.dp,
    onClickCompact: (() -> Unit)? = null
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(true) }
    var wakeTick by remember { mutableIntStateOf(0) }

    var rawTouchUv by remember { mutableStateOf(Offset(0.5f, 0.42f)) }
    var isTouching by remember { mutableStateOf(false) }

    val smoothTouchX by animateFloatAsState(
        targetValue = rawTouchUv.x,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "touchX"
    )
    val smoothTouchY by animateFloatAsState(
        targetValue = rawTouchUv.y,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "touchY"
    )
    val smoothTouchAmp by animateFloatAsState(
        targetValue = if (isTouching) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessLow),
        label = "touchAmp"
    )

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, ev ->
            isResumed = ev == Lifecycle.Event.ON_RESUME || ev == Lifecycle.Event.ON_START
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val stageHeight by animateDpAsState(
        targetValue = if (compact) compactHeight else expandedHeight,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow),
        label = "liquidHeight"
    )
    val targetEnergy = maxOf(if (isActiveEnergy) 0.88f else 0f, liveAmplitude01.coerceIn(0f, 1f))
    val energy by animateFloatAsState(
        targetValue = targetEnergy,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "liquidEnergy"
    )

    var timeSec by remember { mutableFloatStateOf(1.4f) }
    LaunchedEffect(isResumed, isActiveEnergy, isTouching, compact, wakeTick) {
        if (!isResumed) return@LaunchedEffect
        val burstStartNs = withFrameNanos { it }
        val startOffsetSec = timeSec
        val idleBudgetNs = 4_200_000_000L
        while (isResumed) {
            var keepRunning = true
            withFrameNanos { now ->
                val dtSec = ((now - burstStartNs) / 1_000_000_000.0).toFloat()
                timeSec = startOffsetSec + dtSec
                if (!isActiveEnergy && !isTouching && (now - burstStartNs) > idleBudgetNs) {
                    keepRunning = false
                }
            }
            if (!keepRunning) break
        }
    }

    val agslShader = remember {
        if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(LIQUID_PEARL_TOUCH_AGSL) }.getOrNull() else null
    }
    val shaderPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val blurBluePaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(72f, BlurMaskFilter.Blur.NORMAL) }
    }
    val blurCoralPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(54f, BlurMaskFilter.Blur.NORMAL) }
    }

    val touchModifier = Modifier.pointerInput(compact) {
        awaitEachGesture {
            val down = awaitPointerEvent().changes.firstOrNull()
            if (down != null && down.pressed) {
                isTouching = true
                wakeTick++
                rawTouchUv = Offset(
                    (down.position.x / size.width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f),
                    (down.position.y / size.height.coerceAtLeast(1)).coerceIn(0.05f, 0.92f)
                )
            }
            var moved = false
            while (true) {
                val event = awaitPointerEvent()
                val ch = event.changes.firstOrNull() ?: break
                if (!ch.pressed) break
                moved = true
                rawTouchUv = Offset(
                    (ch.position.x / size.width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f),
                    (ch.position.y / size.height.coerceAtLeast(1)).coerceIn(0.05f, 0.92f)
                )
            }
            isTouching = false
            if (!moved && compact && onClickCompact != null) {
                onClickCompact()
            }
        }
    }

    Canvas(modifier = Modifier.fillMaxWidth().height(stageHeight).then(touchModifier)) {
        val isDark = (bgColor.red + bgColor.green + bgColor.blue) < 1.2f
        if (Build.VERSION.SDK_INT >= 33 && agslShader != null && size.width > 4f && size.height > 4f) {
            agslShader.setFloatUniform("uRes", size.width, size.height)
            agslShader.setFloatUniform("uTime", timeSec)
            agslShader.setFloatUniform("uBg", bgColor.red, bgColor.green, bgColor.blue)
            agslShader.setFloatUniform("uEnergy", energy)
            agslShader.setFloatUniform("uTouch", smoothTouchX, smoothTouchY)
            agslShader.setFloatUniform("uTouchAmp", smoothTouchAmp)
            agslShader.setFloatUniform("uDark", if (isDark) 1f else 0f)
            drawIntoCanvas { c ->
                shaderPaint.shader = agslShader
                c.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaderPaint)
            }
        } else {
            drawRect(bgColor)
            val w = size.width
            val h = size.height
            val flow1 = (timeSec * 0.16f) % 1f
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                blurBluePaint.color = Color(0xFF1D4ED8).toArgb()
                nc.drawCircle(w * (0.36f + 0.08f * cos(timeSec * 0.5f)), h * 0.24f, h * 0.36f, blurBluePaint)
                blurBluePaint.color = Color(0xFF38BDF8).toArgb()
                nc.drawCircle(w * (0.56f + 0.09f * sin(timeSec * 0.55f)), h * (0.45f + 0.07f * sin(timeSec * 0.7f)), h * 0.32f, blurBluePaint)
                if (smoothTouchAmp > 0.02f) {
                    blurBluePaint.color = Color(0xFF7DD3FC).toArgb()
                    nc.drawCircle(w * smoothTouchX, h * smoothTouchY, h * 0.24f * smoothTouchAmp, blurBluePaint)
                }
                blurCoralPaint.color = Color(0xFFF97316).toArgb()
                nc.drawCircle(w * (0.61f + 0.04f * cos(timeSec * 0.8f)), h * (0.48f + 0.04f * sin(timeSec * 0.7f + flow1)), h * 0.17f, blurCoralPaint)
            }
        }

        val scrimHeight = minOf(size.height, 48.dp.toPx())
        val topScrimColor = if (isLightStatusBar) bgColor.copy(alpha = 0.78f) else Color(0xAA05070C)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(topScrimColor, Color.Transparent),
                startY = 0f,
                endY = scrimHeight
            ),
            size = Size(size.width, scrimHeight)
        )
    }
}

/**
 * 60fps Interactive Prismatic Thin-Film Bubble Voice Ring (Full Voice Focus Stage & Mini Capsule Orb).
 * Renders a hollow obsidian core surrounded by multi-layered chromatic thin-film interference waves
 * driven in real time by microphone rmsdB and Local Neural TTS PCM amplitude.
 */
@Composable
fun PrismaticThinFilmBubbleCanvas(
    voiceState: String,
    amplitude01: Float,
    diameter: Dp = 228.dp,
    miniMode: Boolean = false,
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
            voiceState == "THINKING" -> 0.34f
            else -> 0.06f
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "prismaticAmp"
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
                val speed = if (isActive) 2.35f else 0.72f
                phase = basePhase + dt * speed
                if (miniMode && !isActive && dt > 3.5f) keep = false
            }
            if (!keep) break
        }
    }

    val glowPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            maskFilter = BlurMaskFilter(if (miniMode) 12f else 42f, BlurMaskFilter.Blur.NORMAL)
        }
    }

    Canvas(modifier = modifier.size(diameter)) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val baseR = minOf(size.width, size.height) * (if (miniMode) 0.36f else 0.34f)
        val steps = if (miniMode) 48 else 96

        if (!miniMode) {
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                glowPaint.color = Color(0x5538BDF8).toArgb()
                nc.drawCircle(cx - baseR * 0.14f * cos(phase), cy - baseR * 0.14f * sin(phase), baseR * (1.06f + smoothAmp * 0.18f), glowPaint)
                glowPaint.color = Color(0x4DF97316).toArgb()
                nc.drawCircle(cx + baseR * 0.16f * sin(phase * 0.8f), cy + baseR * 0.12f * cos(phase * 0.9f), baseR * (0.98f + smoothAmp * 0.15f), glowPaint)
            }
        }

        // Dark hollow obsidian core
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF04060B), Color(0xFF070B14), Color(0xFF0E1729)),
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
                val w1 = sin(theta * 3f + phase * 1.6f + harmonicShift) * 0.055f
                val w2 = cos(theta * 5f - phase * 2.2f + harmonicShift * 1.4f) * 0.038f
                val w3 = sin(theta * 8f + phase * 3.1f) * 0.022f
                val r = baseR * radiusScale * (1f + (w1 + w2 + w3) * (0.35f + smoothAmp * ampScale))
                val x = cx + cos(theta) * r
                val y = cy + sin(theta) * r
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            return p
        }

        val swOuter = if (miniMode) 2.1.dp.toPx() else 5.2.dp.toPx()
        val swMid = if (miniMode) 1.7.dp.toPx() else 3.6.dp.toPx()
        val swCrest = if (miniMode) 1.2.dp.toPx() else 2.1.dp.toPx()

        // Layer 1: Cobalt-Violet lower interference arc
        drawPath(
            path = buildWaveRingPath(0.0f, 1.35f, 1.03f),
            brush = Brush.sweepGradient(
                colors = listOf(
                    Color(0xFF2563EB),
                    Color(0xFF8B5CF6),
                    Color(0xFF38BDF8),
                    Color(0xFFF97316),
                    Color(0xFF2563EB)
                ),
                center = Offset(cx, cy)
            ),
            style = Stroke(width = swOuter, cap = StrokeCap.Round)
        )

        // Layer 2: Warm Amber-Coral inner interference film
        drawPath(
            path = buildWaveRingPath(1.15f, 1.55f, 0.97f),
            brush = Brush.sweepGradient(
                colors = listOf(
                    Color(0x00F97316),
                    Color(0xCCF59E0B),
                    Color(0xDDFF6B4A),
                    Color(0x55EC4899),
                    Color(0x00F97316)
                ),
                center = Offset(cx, cy)
            ),
            style = Stroke(width = swMid, cap = StrokeCap.Round)
        )

        // Layer 3: Electric Cyan-White specular crest
        drawPath(
            path = buildWaveRingPath(2.35f, 1.15f, 1.00f),
            brush = Brush.sweepGradient(
                colors = listOf(
                    Color(0xFFE0F2FE),
                    Color(0x337DD3FC),
                    Color(0xFFFFFFFF),
                    Color(0x3338BDF8),
                    Color(0xFFE0F2FE)
                ),
                center = Offset(cx, cy)
            ),
            style = Stroke(width = swCrest, cap = StrokeCap.Round)
        )
    }
}

package id.gayuh.nexus.synapse

import android.graphics.BlurMaskFilter
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.cos
import kotlin.math.sin

private const val LIQUID_TOP_DOWN_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float3 uBg;
uniform float uEnergy;

float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

float liquidField(float2 p, float t, float energy) {
    float flowY = p.y - t * 0.24;
    float w1 = sin(p.x * 5.2 + flowY * 6.4) * 0.032;
    float w2 = cos(p.x * 8.5 - flowY * 7.8 + t * 0.5) * 0.016;
    float2 q = p + float2(w2, w1);
    float d = q.y - (0.20 + 0.065 * sin(p.x * 3.1 + t * 0.65) + 0.035 * cos(p.x * 5.6 - t * 0.85));
    float2 cMain = float2(0.09 + 0.09 * sin(t * 0.52), 0.52 + 0.075 * sin(t * 0.68 - 0.7));
    d = smin(d, length(q - cMain) - (0.31 + 0.025 * energy), 0.24);
    float2 cLeft = float2(-0.23 + 0.08 * cos(t * 0.46), 0.31 + 0.09 * sin(t * 0.61 + 1.1));
    d = smin(d, length(q - cLeft) - 0.27, 0.23);
    float f1 = fract(t * 0.14);
    float2 s1 = float2(-0.08 + 0.14 * sin(f1 * 5.0 + 0.4), mix(-0.08, 0.57, f1));
    d = smin(d, length(q - s1) - 0.24 * sin(f1 * 3.14159265), 0.22);
    float f2 = fract(t * 0.14 + 0.5);
    float2 s2 = float2(0.16 - 0.13 * cos(f2 * 4.6), mix(-0.08, 0.55, f2));
    d = smin(d, length(q - s2) - 0.23 * sin(f2 * 3.14159265), 0.22);
    return d;
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uRes, float2(1.0, 1.0));
    float aspect = clamp(uRes.x / max(uRes.y, 1.0), 0.55, 2.4);
    float2 p = float2((uv.x - 0.5) * aspect, uv.y);
    float t = uTime * (1.0 + 0.45 * uEnergy);
    float d = liquidField(p, t, uEnergy);
    float outerAura = exp(-max(d, 0.0) * 19.0) * 0.16 * smoothstep(0.98, 0.62, uv.y);
    float3 bgWithAura = mix(uBg, float3(0.18, 0.45, 0.98), outerAura);
    if (d > 0.012) return half4(bgWithAura, 1.0);

    float eps = 0.0045;
    float dx = liquidField(p + float2(eps, 0.0), t, uEnergy) - liquidField(p - float2(eps, 0.0), t, uEnergy);
    float dy = liquidField(p + float2(0.0, eps), t, uEnergy) - liquidField(p - float2(0.0, eps), t, uEnergy);
    float foldWave = sin(p.x * 11.0 - (p.y - t * 0.30) * 9.5 + sin(p.y * 6.0 + t)) * 0.018;
    float3 N = normalize(float3(dx + foldWave, dy - foldWave * 0.8, 0.036));
    float3 V = float3(0.0, 0.0, 1.0);
    float thickness = clamp(-d * 3.4, 0.0, 1.0);
    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 2.4);

    float ridgeShade = clamp(0.5 + 0.5 * dot(N, normalize(float3(-0.45, -0.60, 0.66))), 0.0, 1.0);
    float3 col = mix(float3(0.012, 0.045, 0.30), float3(0.020, 0.270, 0.96), smoothstep(0.08, 0.68, ridgeShade));
    col = mix(col, float3(0.360, 0.690, 1.00), smoothstep(0.55, 0.95, ridgeShade) * 0.72);
    col = mix(col, float3(0.910, 0.965, 1.00), fresnel * 0.52);

    float2 cMain = float2(0.09 + 0.09 * sin(t * 0.52), 0.52 + 0.075 * sin(t * 0.68 - 0.7));
    float2 emberPos = cMain + float2(0.07 + 0.03 * cos(t * 0.8), 0.04 + 0.03 * sin(t * 0.7));
    float2 ed = p - emberPos;
    float emberGlow = exp(-dot(ed, ed) * 19.5) * smoothstep(0.04, 0.55, thickness);
    col = mix(col, mix(float3(0.98, 0.31, 0.05), float3(1.00, 0.68, 0.42), ridgeShade * 0.65), clamp(emberGlow * 1.15, 0.0, 0.92));

    float3 L1 = normalize(float3(-0.42, -0.58, 0.70));
    float3 L2 = normalize(float3(0.48, -0.25, 0.84));
    float spec1 = pow(max(dot(reflect(-L1, N), V), 0.0), 26.0);
    float spec2 = pow(max(dot(reflect(-L2, N), V), 0.0), 44.0);
    col += float3(0.88, 0.95, 1.0) * (spec1 * 0.62 + spec2 * 0.38);

    float edgeAlpha = smoothstep(0.012, -0.014, d) * smoothstep(0.99, 0.84, uv.y);
    return half4(mix(bgWithAura, col, edgeAlpha), 1.0);
}
"""

@Composable
fun LiquidTopDownHeroStage(
    bgColor: Color,
    compact: Boolean,
    isActiveEnergy: Boolean,
    isLightStatusBar: Boolean = true,
    expandedHeight: Dp = 375.dp,
    compactHeight: Dp = 92.dp,
    onClickCompact: (() -> Unit)? = null
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(true) }
    var wakeTick by remember { mutableIntStateOf(0) }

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
    val energy by animateFloatAsState(
        targetValue = if (isActiveEnergy) 0.92f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow),
        label = "liquidEnergy"
    )

    // Auto-idle frame throttle: runs 120Hz smoothly when active/transitioning, suspends after 3.2s idle to save battery
    var timeSec by remember { mutableFloatStateOf(1.4f) }
    LaunchedEffect(isResumed, isActiveEnergy, compact, wakeTick) {
        if (!isResumed) return@LaunchedEffect
        val burstStartNs = withFrameNanos { it }
        val startOffsetSec = timeSec
        val idleBudgetNs = 3_200_000_000L
        while (isResumed) {
            var keepRunning = true
            withFrameNanos { now ->
                val dtSec = ((now - burstStartNs) / 1_000_000_000.0).toFloat()
                timeSec = startOffsetSec + dtSec
                if (!isActiveEnergy && (now - burstStartNs) > idleBudgetNs) {
                    keepRunning = false
                }
            }
            if (!keepRunning) break
        }
    }

    val agslShader = remember {
        if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(LIQUID_TOP_DOWN_AGSL) }.getOrNull() else null
    }
    val shaderPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val blurBluePaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(74f, BlurMaskFilter.Blur.NORMAL) }
    }
    val blurCoralPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(56f, BlurMaskFilter.Blur.NORMAL) }
    }
    val clickMod = if (compact && onClickCompact != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {
                wakeTick++
                onClickCompact()
            }
        )
    } else Modifier

    Canvas(modifier = Modifier.fillMaxWidth().height(stageHeight).then(clickMod)) {
        if (Build.VERSION.SDK_INT >= 33 && agslShader != null && size.width > 4f && size.height > 4f) {
            agslShader.setFloatUniform("uRes", size.width, size.height)
            agslShader.setFloatUniform("uTime", timeSec)
            agslShader.setFloatUniform("uBg", bgColor.red, bgColor.green, bgColor.blue)
            agslShader.setFloatUniform("uEnergy", energy)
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
                blurBluePaint.color = Color(0xFF0A49EE).toArgb()
                nc.drawCircle(w * (0.36f + 0.08f * cos(timeSec * 0.5f)), h * 0.22f, h * 0.36f, blurBluePaint)
                blurBluePaint.color = Color(0xFF2B7FFF).toArgb()
                nc.drawCircle(w * (0.56f + 0.09f * sin(timeSec * 0.55f)), h * (0.46f + 0.07f * sin(timeSec * 0.7f)), h * 0.34f, blurBluePaint)
                blurBluePaint.color = Color(0xFF8EC5FF).toArgb()
                nc.drawCircle(w * 0.48f, h * (0.06f + 0.48f * flow1), h * 0.22f * sin(flow1 * 3.14159f), blurBluePaint)
                blurCoralPaint.color = Color(0xFFFF5A1F).toArgb()
                nc.drawCircle(w * (0.61f + 0.04f * cos(timeSec * 0.8f)), h * (0.52f + 0.04f * sin(timeSec * 0.7f)), h * 0.17f, blurCoralPaint)
            }
        }

        // Top bezel readability scrim so status bar clock/icons stay razor-sharp over the liquid waves
        val scrimHeight = minOf(size.height, 44.dp.toPx())
        val topScrimColor = if (isLightStatusBar) bgColor.copy(alpha = 0.74f) else Color(0x99050811)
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

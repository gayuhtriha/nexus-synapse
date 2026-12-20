package id.gayuh.nexus.synapse

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class SynapseGlyph {
    MENU,
    HOME,
    ARROW_LEFT,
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
    BELL,
    MORE_HORIZ,
    WAVEFORM,
    SEARCH,
    CHEVRON_RIGHT,
    CHEVRON_DOWN,
    LINK_GLOBE,
    GEMS_DIAMOND,
    CHAT_BUBBLE,
    ALARM,
    TIMER,
    CALENDAR,
    REPAIR_WRENCH,
    PAPERCLIP
}

@Composable
fun SynapseVectorIcon(
    glyph: SynapseGlyph,
    tint: Color,
    size: Dp = 20.dp,
    strokeDp: Dp = 1.75.dp,
    filled: Boolean = false,
    modifier: Modifier = Modifier
) {
    val vector = remember(glyph, filled) { buildStudioImageVector(glyph, filled) }
    Icon(
        imageVector = vector,
        contentDescription = null,
        tint = tint,
        modifier = modifier.size(size)
    )
}

private fun studioIcon(
    name: String,
    filled: Boolean = false,
    strokeWidth: Float = 1.75f,
    block: PathBuilder.() -> Unit
): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    )
    builder.addPath(
        pathData = PathBuilder().apply(block).nodes,
        pathFillType = PathFillType.NonZero,
        fill = if (filled) SolidColor(Color.White) else null,
        stroke = if (filled) null else SolidColor(Color.White),
        strokeLineWidth = if (filled) 0f else strokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    )
    return builder.build()
}

internal fun buildStudioImageVector(glyph: SynapseGlyph, filled: Boolean = false): ImageVector = when (glyph) {
    SynapseGlyph.MENU -> studioIcon("menu") {
        moveTo(4f, 7f); lineTo(20f, 7f)
        moveTo(4f, 12f); lineTo(16f, 12f)
        moveTo(4f, 17f); lineTo(20f, 17f)
    }
    SynapseGlyph.HOME -> studioIcon("home") {
        moveTo(3.5f, 10.5f)
        lineTo(12f, 3.5f)
        lineTo(20.5f, 10.5f)
        moveTo(6f, 9.5f)
        lineTo(6f, 19.5f)
        lineTo(18f, 19.5f)
        lineTo(18f, 9.5f)
        moveTo(10f, 19.5f)
        lineTo(10f, 14f)
        lineTo(14f, 14f)
        lineTo(14f, 19.5f)
    }
    SynapseGlyph.ARROW_LEFT -> studioIcon("arrow_left") {
        moveTo(19f, 12f); lineTo(5f, 12f)
        moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f)
    }
    SynapseGlyph.PLUS -> studioIcon("plus") {
        moveTo(12f, 5f); lineTo(12f, 19f)
        moveTo(5f, 12f); lineTo(19f, 12f)
    }
    SynapseGlyph.MOON -> studioIcon("moon") {
        moveTo(21f, 12.79f)
        arcTo(9f, 9f, 0f, true, true, 11.21f, 3f)
        arcTo(7f, 7f, 0f, false, false, 21f, 12.79f)
        close()
    }
    SynapseGlyph.SUN -> studioIcon("sun") {
        moveTo(12f, 8f)
        arcTo(4f, 4f, 0f, true, true, 11.99f, 8f)
        close()
        moveTo(12f, 2f); lineTo(12f, 4f)
        moveTo(12f, 20f); lineTo(12f, 22f)
        moveTo(4.93f, 4.93f); lineTo(6.34f, 6.34f)
        moveTo(17.66f, 17.66f); lineTo(19.07f, 19.07f)
        moveTo(2f, 12f); lineTo(4f, 12f)
        moveTo(20f, 12f); lineTo(22f, 12f)
        moveTo(4.93f, 19.07f); lineTo(6.34f, 17.66f)
        moveTo(17.66f, 6.34f); lineTo(19.07f, 4.93f)
    }
    SynapseGlyph.SETTINGS -> studioIcon("settings") {
        moveTo(12f, 9f)
        arcTo(3f, 3f, 0f, true, true, 11.99f, 9f)
        close()
        moveTo(19.4f, 15f)
        arcTo(1.65f, 1.65f, 0f, false, false, 19.73f, 16.82f)
        lineTo(19.79f, 16.88f)
        arcTo(2f, 2f, 0f, true, true, 16.96f, 19.71f)
        lineTo(16.9f, 19.65f)
        arcTo(1.65f, 1.65f, 0f, false, false, 15.08f, 19.32f)
        arcTo(1.65f, 1.65f, 0f, false, false, 14f, 20.83f)
        lineTo(14f, 21f)
        arcTo(2f, 2f, 0f, true, true, 10f, 21f)
        lineTo(10f, 20.91f)
        arcTo(1.65f, 1.65f, 0f, false, false, 8.92f, 19.4f)
        arcTo(1.65f, 1.65f, 0f, false, false, 7.1f, 19.73f)
        lineTo(7.04f, 19.79f)
        arcTo(2f, 2f, 0f, true, true, 4.21f, 16.96f)
        lineTo(4.27f, 16.9f)
        arcTo(1.65f, 1.65f, 0f, false, false, 4.6f, 15.08f)
        arcTo(1.65f, 1.65f, 0f, false, false, 3.09f, 14f)
        lineTo(3f, 14f)
        arcTo(2f, 2f, 0f, true, true, 3f, 10f)
        lineTo(3.09f, 10f)
        arcTo(1.65f, 1.65f, 0f, false, false, 4.6f, 8.92f)
        arcTo(1.65f, 1.65f, 0f, false, false, 4.27f, 7.1f)
        lineTo(4.21f, 7.04f)
        arcTo(2f, 2f, 0f, true, true, 7.04f, 4.21f)
        lineTo(7.1f, 4.27f)
        arcTo(1.65f, 1.65f, 0f, false, false, 8.92f, 4.6f)
        lineTo(9f, 4.56f)
        arcTo(1.65f, 1.65f, 0f, false, false, 10f, 3.05f)
        lineTo(10f, 3f)
        arcTo(2f, 2f, 0f, true, true, 14f, 3f)
        lineTo(14f, 3.09f)
        arcTo(1.65f, 1.65f, 0f, false, false, 15.08f, 4.6f)
        arcTo(1.65f, 1.65f, 0f, false, false, 16.9f, 4.27f)
        lineTo(16.96f, 4.21f)
        arcTo(2f, 2f, 0f, true, true, 19.79f, 7.04f)
        lineTo(19.73f, 7.1f)
        arcTo(1.65f, 1.65f, 0f, false, false, 19.4f, 8.92f)
        lineTo(19.4f, 9f)
        arcTo(1.65f, 1.65f, 0f, false, false, 20.91f, 10f)
        lineTo(21f, 10f)
        arcTo(2f, 2f, 0f, true, true, 21f, 14f)
        lineTo(20.91f, 14f)
        arcTo(1.65f, 1.65f, 0f, false, false, 19.4f, 15f)
        close()
    }
    SynapseGlyph.VAULT -> studioIcon("vault") {
        moveTo(12f, 2.5f)
        lineTo(20f, 7f)
        lineTo(20f, 17f)
        lineTo(12f, 21.5f)
        lineTo(4f, 17f)
        lineTo(4f, 7f)
        close()
        moveTo(12f, 9.5f)
        arcTo(2.5f, 2.5f, 0f, true, true, 11.99f, 9.5f)
        close()
    }
    SynapseGlyph.SHIELD_MEM -> studioIcon("shield_mem") {
        moveTo(12f, 3f)
        lineTo(19f, 6f)
        lineTo(19f, 11.5f)
        curveTo(19f, 16.2f, 15.9f, 19.7f, 12f, 21f)
        curveTo(8.1f, 19.7f, 5f, 16.2f, 5f, 11.5f)
        lineTo(5f, 6f)
        close()
        moveTo(9f, 12f)
        lineTo(11f, 14f)
        lineTo(15.2f, 9.8f)
    }
    SynapseGlyph.SHIELD_INCOG -> studioIcon("shield_incog") {
        moveTo(3f, 10f); lineTo(21f, 10f)
        moveTo(6.5f, 10f); lineTo(8.2f, 5.5f); lineTo(15.8f, 5.5f); lineTo(17.5f, 10f)
        moveTo(7.5f, 13.5f)
        arcTo(3f, 3f, 0f, true, true, 7.49f, 13.5f)
        close()
        moveTo(16.5f, 13.5f)
        arcTo(3f, 3f, 0f, true, true, 16.49f, 13.5f)
        close()
        moveTo(10.5f, 16f); lineTo(13.5f, 16f)
    }
    SynapseGlyph.MIC -> studioIcon("mic") {
        moveTo(12f, 3f)
        arcTo(3f, 3f, 0f, false, true, 15f, 6f)
        lineTo(15f, 11f)
        arcTo(3f, 3f, 0f, false, true, 9f, 11f)
        lineTo(9f, 6f)
        arcTo(3f, 3f, 0f, false, true, 12f, 3f)
        close()
        moveTo(19f, 11f)
        arcTo(7f, 7f, 0f, false, true, 5f, 11f)
        moveTo(12f, 18f); lineTo(12f, 21f)
        moveTo(8.5f, 21f); lineTo(15.5f, 21f)
    }
    SynapseGlyph.SEND_UP -> studioIcon("send_up", strokeWidth = 2.0f) {
        moveTo(12f, 19f); lineTo(12f, 5f)
        moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f)
    }
    SynapseGlyph.PLAY_AUDIO -> studioIcon("play_audio", filled = filled) {
        moveTo(7f, 5.5f)
        lineTo(18.5f, 12f)
        lineTo(7f, 18.5f)
        close()
    }
    SynapseGlyph.STOP_AUDIO -> studioIcon("stop_audio", filled = true) {
        moveTo(6.5f, 6.5f)
        lineTo(17.5f, 6.5f)
        lineTo(17.5f, 17.5f)
        lineTo(6.5f, 17.5f)
        close()
    }
    SynapseGlyph.COPY -> studioIcon("copy") {
        moveTo(9f, 9f)
        lineTo(19f, 9f)
        lineTo(19f, 20f)
        lineTo(9f, 20f)
        close()
        moveTo(5f, 15f)
        lineTo(5f, 4f)
        lineTo(15f, 4f)
    }
    SynapseGlyph.REFRESH -> studioIcon("refresh") {
        moveTo(20f, 11f)
        arcTo(8f, 8f, 0f, true, false, 18.3f, 16.2f)
        moveTo(20f, 5f); lineTo(20f, 11f); lineTo(14f, 11f)
    }
    SynapseGlyph.SPARKLE -> studioIcon("sparkle", filled = filled) {
        moveTo(12f, 3f)
        curveTo(12.6f, 8.2f, 15.8f, 11.4f, 21f, 12f)
        curveTo(15.8f, 12.6f, 12.6f, 15.8f, 12f, 21f)
        curveTo(11.4f, 15.8f, 8.2f, 12.6f, 3f, 12f)
        curveTo(8.2f, 11.4f, 11.4f, 8.2f, 12f, 3f)
        close()
    }
    SynapseGlyph.COUNCIL -> studioIcon("council") {
        moveTo(12f, 4f)
        arcTo(2.3f, 2.3f, 0f, true, true, 11.99f, 4f)
        close()
        moveTo(6f, 15.5f)
        arcTo(2.3f, 2.3f, 0f, true, true, 5.99f, 15.5f)
        close()
        moveTo(18f, 15.5f)
        arcTo(2.3f, 2.3f, 0f, true, true, 17.99f, 15.5f)
        close()
        moveTo(10.7f, 8.2f); lineTo(7.3f, 15.6f)
        moveTo(13.3f, 8.2f); lineTo(16.7f, 15.6f)
        moveTo(8.5f, 17.8f); lineTo(15.5f, 17.8f)
    }
    SynapseGlyph.PIN -> studioIcon("pin", filled = filled) {
        moveTo(7f, 4f)
        lineTo(17f, 4f)
        lineTo(17f, 20f)
        lineTo(12f, 16.2f)
        lineTo(7f, 20f)
        close()
    }
    SynapseGlyph.PDF_DOC -> studioIcon("pdf_doc") {
        moveTo(6f, 3f)
        lineTo(14f, 3f)
        lineTo(19f, 8f)
        lineTo(19f, 21f)
        lineTo(6f, 21f)
        close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
        moveTo(9f, 13f); lineTo(16f, 13f)
        moveTo(9f, 17f); lineTo(14f, 17f)
    }
    SynapseGlyph.DOWNLOAD -> studioIcon("download") {
        moveTo(12f, 4f); lineTo(12f, 15f)
        moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
        moveTo(5f, 19.5f); lineTo(19f, 19.5f)
    }
    SynapseGlyph.CANVAS_WIN -> studioIcon("canvas_win") {
        moveTo(4f, 5f)
        lineTo(20f, 5f)
        lineTo(20f, 19f)
        lineTo(4f, 19f)
        close()
        moveTo(4f, 9.5f); lineTo(20f, 9.5f)
    }
    SynapseGlyph.CLOSE -> studioIcon("close") {
        moveTo(6f, 6f); lineTo(18f, 18f)
        moveTo(18f, 6f); lineTo(6f, 18f)
    }
    SynapseGlyph.STAR -> studioIcon("star", filled = filled) {
        moveTo(12f, 3.2f)
        lineTo(14.7f, 8.7f)
        lineTo(20.8f, 9.6f)
        lineTo(16.4f, 13.9f)
        lineTo(17.4f, 20f)
        lineTo(12f, 17.1f)
        lineTo(6.6f, 20f)
        lineTo(7.6f, 13.9f)
        lineTo(3.2f, 9.6f)
        lineTo(9.3f, 8.7f)
        close()
    }
    SynapseGlyph.PAUSE -> studioIcon("pause") {
        moveTo(9f, 6f); lineTo(9f, 18f)
        moveTo(15f, 6f); lineTo(15f, 18f)
    }
    SynapseGlyph.BELL -> studioIcon("bell") {
        moveTo(18f, 9f)
        arcTo(6f, 6f, 0f, false, false, 6f, 9f)
        curveTo(6f, 14.5f, 4f, 16.5f, 4f, 16.5f)
        lineTo(20f, 16.5f)
        curveTo(20f, 16.5f, 18f, 14.5f, 18f, 9f)
        close()
        moveTo(10.2f, 20f)
        arcTo(2f, 2f, 0f, false, false, 13.8f, 20f)
    }
    SynapseGlyph.MORE_HORIZ -> studioIcon("more_horiz", strokeWidth = 2.2f) {
        moveTo(5.5f, 12f); lineTo(5.6f, 12f)
        moveTo(12f, 12f); lineTo(12.1f, 12f)
        moveTo(18.5f, 12f); lineTo(18.6f, 12f)
    }
    SynapseGlyph.WAVEFORM -> studioIcon("waveform") {
        moveTo(4.5f, 10f); lineTo(4.5f, 14f)
        moveTo(8.2f, 7f); lineTo(8.2f, 17f)
        moveTo(12f, 4.5f); lineTo(12f, 19.5f)
        moveTo(15.8f, 7.5f); lineTo(15.8f, 16.5f)
        moveTo(19.5f, 10f); lineTo(19.5f, 14f)
    }
    SynapseGlyph.SEARCH -> studioIcon("search") {
        moveTo(11f, 5f)
        arcTo(6f, 6f, 0f, true, true, 10.99f, 5f)
        close()
        moveTo(15.5f, 15.5f); lineTo(20f, 20f)
    }
    SynapseGlyph.CHEVRON_RIGHT -> studioIcon("chevron_right") {
        moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f)
    }
    SynapseGlyph.CHEVRON_DOWN -> studioIcon("chevron_down") {
        moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f)
    }
    SynapseGlyph.LINK_GLOBE -> studioIcon("link_globe") {
        moveTo(12f, 3.5f)
        arcTo(8.5f, 8.5f, 0f, true, true, 11.99f, 3.5f)
        close()
        moveTo(3.8f, 12f); lineTo(20.2f, 12f)
        moveTo(12f, 3.5f)
        curveTo(14.8f, 6.2f, 14.8f, 17.8f, 12f, 20.5f)
        curveTo(9.2f, 17.8f, 9.2f, 6.2f, 12f, 3.5f)
    }
    SynapseGlyph.GEMS_DIAMOND -> studioIcon("gems_diamond") {
        moveTo(7f, 4.5f)
        lineTo(17f, 4.5f)
        lineTo(21f, 9.5f)
        lineTo(12f, 20f)
        lineTo(3f, 9.5f)
        close()
        moveTo(3.3f, 9.5f); lineTo(20.7f, 9.5f)
    }
    SynapseGlyph.CHAT_BUBBLE -> studioIcon("chat_bubble") {
        moveTo(5f, 5f)
        lineTo(19f, 5f)
        arcTo(2f, 2f, 0f, false, true, 21f, 7f)
        lineTo(21f, 15f)
        arcTo(2f, 2f, 0f, false, true, 19f, 17f)
        lineTo(9f, 17f)
        lineTo(4.5f, 20.5f)
        lineTo(4.5f, 7f)
        arcTo(2f, 2f, 0f, false, true, 5f, 5f)
        close()
    }
    SynapseGlyph.ALARM -> studioIcon("alarm") {
        moveTo(12f, 6f)
        arcTo(7.5f, 7.5f, 0f, true, true, 11.99f, 6f)
        close()
        moveTo(12f, 9.5f); lineTo(12f, 13.5f); lineTo(15f, 15.2f)
        moveTo(4.5f, 5.5f); lineTo(7.5f, 3.2f)
        moveTo(19.5f, 5.5f); lineTo(16.5f, 3.2f)
    }
    SynapseGlyph.TIMER -> studioIcon("timer") {
        moveTo(9.5f, 3f); lineTo(14.5f, 3f)
        moveTo(12f, 6.5f)
        arcTo(7.5f, 7.5f, 0f, true, true, 11.99f, 6.5f)
        close()
        moveTo(12f, 14f); lineTo(15.2f, 10.8f)
    }
    SynapseGlyph.CALENDAR -> studioIcon("calendar") {
        moveTo(4f, 6f)
        lineTo(20f, 6f)
        lineTo(20f, 20f)
        lineTo(4f, 20f)
        close()
        moveTo(4f, 10.5f); lineTo(20f, 10.5f)
        moveTo(8f, 3.5f); lineTo(8f, 7.5f)
        moveTo(16f, 3.5f); lineTo(16f, 7.5f)
    }
    SynapseGlyph.REPAIR_WRENCH -> studioIcon("repair_wrench") {
        moveTo(14.7f, 6.3f)
        arcTo(4.5f, 4.5f, 0f, false, false, 8.8f, 12.2f)
        lineTo(4f, 17f)
        lineTo(7f, 20f)
        lineTo(11.8f, 15.2f)
        arcTo(4.5f, 4.5f, 0f, false, false, 17.7f, 9.3f)
        lineTo(15.2f, 11.8f)
        lineTo(12.2f, 8.8f)
        close()
    }
    SynapseGlyph.PAPERCLIP -> studioIcon("paperclip") {
        moveTo(18.5f, 11.5f)
        lineTo(10.5f, 19.5f)
        curveTo(8.5f, 21.5f, 5.2f, 21.5f, 3.2f, 19.5f)
        curveTo(1.2f, 17.5f, 1.2f, 14.2f, 3.2f, 12.2f)
        lineTo(13.2f, 2.2f)
        curveTo(14.5f, 0.9f, 16.7f, 0.9f, 18.0f, 2.2f)
        curveTo(19.3f, 3.5f, 19.3f, 5.7f, 18.0f, 7.0f)
        lineTo(8.2f, 16.8f)
        curveTo(7.5f, 17.5f, 6.4f, 17.5f, 5.7f, 16.8f)
        curveTo(5.0f, 16.1f, 5.0f, 15.0f, 5.7f, 14.3f)
        lineTo(14.0f, 6.0f)
    }
}

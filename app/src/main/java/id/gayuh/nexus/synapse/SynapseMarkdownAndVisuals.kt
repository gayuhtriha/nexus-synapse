package id.gayuh.nexus.synapse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import java.util.Locale
import kotlin.math.roundToInt

@Immutable
data class MarkdownTableData(
    val title: String,
    val headers: List<String>,
    val rows: List<List<String>>
)

@Immutable
data class KpiMetricItem(
    val label: String,
    val valueText: String,
    val ratio01: Float?,
    val subNote: String
)

@Immutable
data class ScheduleSlotItem(
    val dayOrSlot: String,
    val timeWindow: String,
    val durationHours: Float?,
    val detail: String
)

@Immutable
data class ChartPointItem(
    val label: String,
    val value: Float,
    val displayValue: String
)

@Immutable
data class AutoChartData(
    val title: String,
    val unit: String,
    val isTrendLine: Boolean,
    val points: List<ChartPointItem>
)

@Immutable
data class ParsedVisualSuite(
    val kpis: List<KpiMetricItem>,
    val schedule: List<ScheduleSlotItem>,
    val charts: List<AutoChartData>
)

sealed interface MdAstBlock {
    data class Heading(val level: Int, val text: String) : MdAstBlock
    data class BulletItem(val indent: Int, val text: String) : MdAstBlock
    data class NumberedItem(val badge: String, val indent: Int, val text: String) : MdAstBlock
    data class CalloutQuote(val text: String) : MdAstBlock
    data class Table(val data: MarkdownTableData) : MdAstBlock
    data class CodeFence(val lang: String, val code: String) : MdAstBlock
    data class Paragraph(val text: String) : MdAstBlock
}

object SynapseMarkdownAst {
    private val HEADING_RE = Regex("^(#{1,4})\\s+(.+)$")
    private val STANDALONE_BOLD_HEADING_RE = Regex("^\\*\\*([^*]{3,72})\\*\\*:?$")
    private val BULLET_RE = Regex("^(\\s*)[-*•]\\s+(.+)$")
    private val NUMBERED_RE = Regex("^(\\s*)(\\d+[.)])\\s+(.+)$")
    private val TABLE_ROW_RE = Regex("^\\s*\\|.+\\|\\s*$")
    private val TABLE_SEP_RE = Regex("^\\s*\\|[\\s\\-:|]+\\|\\s*$")

    private val INLINE_TOKEN_RE = Regex(
        "(`[^`\\n]+`)|(\\[\\[[^\\]\\n]+]])|(\\*\\*[^*\\n]+?\\*\\*)|(__[^_\\n]+?__)|(~~[^~\\n]+?~~)|(\\[[^\\]\\n]+]\\([^)\\n]+\\))|((?<!\\*)\\*[^*\\s][^*\\n]*?\\*(?!\\*))"
    )

    fun stripMarkdownPlain(text: String): String {
        return text
            .replace(Regex("\\[\\[([^\\]|#\\n]+)(?:\\|([^\\]\\n]+))?]]")) { mr ->
                val alias = mr.groupValues.getOrNull(2)?.trim().orEmpty()
                if (alias.isNotEmpty()) alias else mr.groupValues[1].trim()
            }
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace("**", "")
            .replace("__", "")
            .replace("~~", "")
            .replace("`", "")
            .trim()
    }

    fun toRichAnnotatedString(
        raw: String,
        ink1: Color,
        accent: Color,
        codeBg: Color
    ): AnnotatedString {
        if (raw.isEmpty()) return AnnotatedString("")
        return buildAnnotatedString {
            var cursor = 0
            for (m in INLINE_TOKEN_RE.findAll(raw)) {
                if (m.range.first > cursor) {
                    append(raw.substring(cursor, m.range.first).replace("**", ""))
                }
                val tok = m.value
                when {
                    tok.startsWith("[[") && tok.endsWith("]]") && tok.length > 4 -> {
                        val inner = tok.substring(2, tok.length - 2)
                        val label = inner.substringAfter('|', inner).trim()
                        withStyle(
                            SpanStyle(
                                color = accent,
                                background = accent.copy(alpha = 0.12f),
                                fontWeight = FontWeight.SemiBold
                            )
                        ) {
                            append(" $label ")
                        }
                    }
                    tok.startsWith("`") && tok.endsWith("`") && tok.length >= 2 -> {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 14.sp,
                                color = ink1,
                                background = codeBg,
                                fontWeight = FontWeight.Medium
                            )
                        ) {
                            append(" " + tok.substring(1, tok.length - 1) + " ")
                        }
                    }
                    (tok.startsWith("**") && tok.endsWith("**")) || (tok.startsWith("__") && tok.endsWith("__")) -> {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ink1)) {
                            append(tok.substring(2, tok.length - 2))
                        }
                    }
                    tok.startsWith("~~") && tok.endsWith("~~") -> {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                            append(tok.substring(2, tok.length - 2))
                        }
                    }
                    tok.startsWith("[") && tok.contains("](") && tok.endsWith(")") -> {
                        val closeBracket = tok.indexOf("](")
                        val label = tok.substring(1, closeBracket)
                        withStyle(
                            SpanStyle(
                                color = accent,
                                fontWeight = FontWeight.Medium,
                                textDecoration = TextDecoration.Underline
                            )
                        ) {
                            append(label)
                        }
                    }
                    tok.startsWith("*") && tok.endsWith("*") && tok.length >= 3 -> {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(tok.substring(1, tok.length - 1))
                        }
                    }
                    else -> append(tok.replace("**", ""))
                }
                cursor = m.range.last + 1
            }
            if (cursor < raw.length) {
                append(raw.substring(cursor).replace("**", ""))
            }
        }
    }

    fun parseBlocks(rawMarkdown: String): List<MdAstBlock> {
        val segments = SynapseAiCleaner.splitCodeSegments(rawMarkdown)
        if (segments.isEmpty()) return emptyList()
        val blocks = mutableListOf<MdAstBlock>()

        for (seg in segments) {
            if (seg.isCode) {
                blocks.add(MdAstBlock.CodeFence(seg.lang, seg.content))
                continue
            }
            val lines = seg.content.lines()
            var i = 0
            val paraBuf = mutableListOf<String>()

            fun flushPara() {
                if (paraBuf.isNotEmpty()) {
                    val sb = StringBuilder()
                    for (idxLine in paraBuf.indices) {
                        val piece = paraBuf[idxLine]
                        if (idxLine > 0) {
                            val prev = paraBuf[idxLine - 1]
                            if (prev.endsWith(":") || prev.endsWith("  ")) sb.append('\n') else sb.append(' ')
                        }
                        sb.append(piece.trim())
                    }
                    val joined = sb.toString().replace(Regex("[ \\t]{2,}"), " ").trim()
                    if (joined.isNotEmpty()) blocks.add(MdAstBlock.Paragraph(joined))
                    paraBuf.clear()
                }
            }

            while (i < lines.size) {
                val rawLine = lines[i]
                val trimmed = rawLine.trim()

                if (trimmed.isEmpty() || Regex("^[-*_]{3,}$").matches(trimmed)) {
                    flushPara()
                    i++
                    continue
                }

                if (i + 1 < lines.size && TABLE_ROW_RE.matches(trimmed) && TABLE_SEP_RE.matches(lines[i + 1].trim())) {
                    flushPara()
                    val headers = splitPipeRow(trimmed)
                    val rows = mutableListOf<List<String>>()
                    var j = i + 2
                    while (j < lines.size && TABLE_ROW_RE.matches(lines[j].trim())) {
                        val rowCells = splitPipeRow(lines[j].trim())
                        if (!TABLE_SEP_RE.matches(lines[j].trim())) {
                            rows.add(rowCells)
                        }
                        j++
                    }
                    if (headers.size >= 2 && rows.isNotEmpty()) {
                        blocks.add(MdAstBlock.Table(MarkdownTableData("Tabel Data", headers, rows)))
                        i = j
                        continue
                    }
                }

                val hMatch = HEADING_RE.matchEntire(trimmed)
                if (hMatch != null) {
                    flushPara()
                    blocks.add(MdAstBlock.Heading(hMatch.groupValues[1].length, stripMarkdownPlain(hMatch.groupValues[2])))
                    i++
                    continue
                }

                val boldHeadMatch = STANDALONE_BOLD_HEADING_RE.matchEntire(trimmed)
                if (boldHeadMatch != null) {
                    flushPara()
                    blocks.add(MdAstBlock.Heading(3, boldHeadMatch.groupValues[1].trim()))
                    i++
                    continue
                }

                if (trimmed.startsWith(">")) {
                    flushPara()
                    val quoteLines = mutableListOf<String>()
                    var j = i
                    while (j < lines.size && lines[j].trim().startsWith(">")) {
                        quoteLines.add(lines[j].trim().removePrefix(">").trim())
                        j++
                    }
                    blocks.add(MdAstBlock.CalloutQuote(quoteLines.joinToString("\n")))
                    i = j
                    continue
                }

                val bMatch = BULLET_RE.matchEntire(rawLine)
                if (bMatch != null) {
                    flushPara()
                    val indent = (bMatch.groupValues[1].length / 2).coerceIn(0, 2)
                    blocks.add(MdAstBlock.BulletItem(indent, bMatch.groupValues[2].trim()))
                    i++
                    continue
                }

                val nMatch = NUMBERED_RE.matchEntire(rawLine)
                if (nMatch != null) {
                    flushPara()
                    val indent = (nMatch.groupValues[1].length / 2).coerceIn(0, 2)
                    blocks.add(MdAstBlock.NumberedItem(nMatch.groupValues[2], indent, nMatch.groupValues[3].trim()))
                    i++
                    continue
                }

                paraBuf.add(trimmed)
                i++
            }
            flushPara()
        }
        return blocks
    }

    internal fun splitPipeRow(row: String): List<String> {
        return row.trim().removePrefix("|").removeSuffix("|").split("|").map { stripMarkdownPlain(it) }
    }
}

object SynapseVisualParser {
    private val DAY_SCHEDULE_RE = Regex(
        "(?i)^(?:[-*•]|\\d+\\.)?\\s*\\*{0,2}((?:Senin|Selasa|Rabu|Kamis|Jumat|Sabtu|Minggu)(?:\\s*[–\\-]|\\s+sampai\\s+|\\s*s/d\\s*)?(?:Senin|Selasa|Rabu|Kamis|Jumat|Sabtu|Minggu)?|\\d{1,2}[:.]\\d{2}\\s*[–\\-]\\s*\\d{1,2}[:.]\\d{2})\\*{0,2}\\s*[:\\-–]?\\s*(.+)$"
    )
    private val TIME_RANGE_RE = Regex("(\\d{1,2})[:.](\\d{2})\\s*(?:[–\\-]|sampai|s/d)\\s*(\\d{1,2})[:.](\\d{2})")
    private val SCORE_100_RE = Regex("(?i)(?:skor\\s+kesiapan|kesiapan(?:\\s+fisik\\w*)?|readiness|body\\s*battery|skor\\s+tidur)[^\\d\\n]{0,22}(\\d{1,3})\\s*/\\s*100")
    private val HRV_RE = Regex("(?i)\\bHRV\\b[^\\d\\n]{0,14}(\\d{2,3}(?:[.,]\\d+)?)\\s*ms\\b")
    private val RHR_RE = Regex("(?i)\\bRHR\\b[^\\d\\n]{0,14}(\\d{2,3})\\s*bpm\\b")
    private val WEEKLY_HOURS_RE = Regex("(?i)(\\d{1,3}(?:[.,]\\d+)?)\\s*jam\\s*(?:kerja\\s*)?(?:per\\s*minggu|/\\s*minggu)")
    private val BULLET_METRIC_RE = Regex("^(?:[-*•]|\\d+\\.)\\s*\\*{0,2}([^:*\\n]{2,26})\\*{0,2}\\s*:\\s*\\*{0,2}(-?\\d+(?:[.,]\\d+)?)\\s*(%|ms|bpm|jam|menit|km|kkal|rb|jt|USD|Rp)?\\*{0,2}(?:\\s+(.*))?$")
    private val TEMPORAL_LABEL_RE = Regex("(?i)^(?:sen|sel|rab|kam|jum|sab|min|h-?\\d+|hari\\s*\\d+|minggu\\s*\\d+|jan|feb|mar|apr|mei|jun|jul|agu|sep|okt|nov|des|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}/\\d{1,2}).*")

    private fun parseFloatClean(s: String): Float? {
        val norm = s.trim()
            .replace(Regex("[^0-9,.-]"), "")
            .let { raw ->
                if (raw.contains(",") && !raw.contains(".")) raw.replace(",", ".")
                else raw.replace(",", "")
            }
        return norm.toFloatOrNull()?.takeIf { it.isFinite() }
    }

    fun extractVisualSuite(rawMarkdown: String, visualBlocksJson: String): ParsedVisualSuite {
        if (rawMarkdown.length < 35) return ParsedVisualSuite(emptyList(), emptyList(), emptyList())
        val plain = rawMarkdown.replace("**", "")

        val kpis = mutableListOf<KpiMetricItem>()
        val seenKpiLabels = mutableSetOf<String>()

        SCORE_100_RE.find(plain)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 0..100) {
                seenKpiLabels.add("kesiapan")
                val status = when {
                    v >= 75 -> "Prima"
                    v >= 55 -> "Moderat"
                    else -> "Pemulihan"
                }
                kpis.add(KpiMetricItem("Skor Kesiapan", "$v/100", (v / 100f).coerceIn(0f, 1f), status))
            }
        }
        HRV_RE.find(plain)?.let { m ->
            seenKpiLabels.add("hrv")
            kpis.add(KpiMetricItem("HRV Malam", "${m.groupValues[1]} ms", null, "Variabilitas"))
        }
        RHR_RE.find(plain)?.let { m ->
            seenKpiLabels.add("rhr")
            kpis.add(KpiMetricItem("Detak Istirahat", "${m.groupValues[1]} bpm", null, "RHR"))
        }
        WEEKLY_HOURS_RE.find(plain)?.let { m ->
            seenKpiLabels.add("jam minggu")
            kpis.add(KpiMetricItem("Total Mingguan", "${m.groupValues[1]} jam", null, "Akumulasi"))
        }

        val schedule = mutableListOf<ScheduleSlotItem>()
        for (line in rawMarkdown.lines()) {
            val trimmed = line.trim()
            val sm = DAY_SCHEDULE_RE.matchEntire(trimmed) ?: continue
            val slotLabel = SynapseMarkdownAst.stripMarkdownPlain(sm.groupValues[1])
            val rest = SynapseMarkdownAst.stripMarkdownPlain(sm.groupValues[2])
            val tm = TIME_RANGE_RE.find(rest)
            if (tm != null) {
                val h1 = tm.groupValues[1].toIntOrNull() ?: 0
                val m1 = tm.groupValues[2].toIntOrNull() ?: 0
                val h2 = tm.groupValues[3].toIntOrNull() ?: 0
                val m2 = tm.groupValues[4].toIntOrNull() ?: 0
                val dur = ((h2 * 60 + m2) - (h1 * 60 + m1)).let { if (it > 0) it / 60f else null }
                val win = "%02d.%02d–%02d.%02d".format(Locale.US, h1, m1, h2, m2)
                schedule.add(ScheduleSlotItem(slotLabel, win, dur, rest))
            } else if (rest.contains("libur", ignoreCase = true) || rest.contains("istirahat", ignoreCase = true) || rest.contains("pemulihan", ignoreCase = true)) {
                schedule.add(ScheduleSlotItem(slotLabel, "Libur / Pemulihan", 0f, rest))
            }
        }

        val charts = mutableListOf<AutoChartData>()
        val astBlocks = SynapseMarkdownAst.parseBlocks(rawMarkdown)
        val tables = astBlocks.mapNotNull { (it as? MdAstBlock.Table)?.data }.toMutableList()

        if (tables.isEmpty() && visualBlocksJson.isNotBlank()) {
            runCatching {
                val arr = JSONArray(visualBlocksJson)
                for (idx in 0 until arr.length()) {
                    val o = arr.optJSONObject(idx) ?: continue
                    if (o.optString("type") == "COMPARISON_TABLE") {
                        val hArr = o.optJSONArray("headers") ?: continue
                        val rArr = o.optJSONArray("rows") ?: continue
                        val headers = (0 until hArr.length()).map { hArr.optString(it) }
                        val rows = (0 until rArr.length()).map { rIdx ->
                            val rowA = rArr.optJSONArray(rIdx) ?: JSONArray()
                            (0 until rowA.length()).map { rowA.optString(it) }
                        }
                        if (headers.size >= 2 && rows.isNotEmpty()) {
                            tables.add(MarkdownTableData(o.optString("title", "Tabel Data"), headers, rows))
                        }
                    }
                }
            }
        }

        for (tbl in tables) {
            if (tbl.rows.size >= 3 && tbl.headers.size >= 2) {
                for (colIdx in 1 until tbl.headers.size) {
                    val pts = tbl.rows.mapNotNull { r ->
                        val lbl = r.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val cell = r.getOrNull(colIdx) ?: return@mapNotNull null
                        val num = parseFloatClean(cell) ?: return@mapNotNull null
                        ChartPointItem(lbl.take(14), num, cell)
                    }
                    if (pts.size >= 3) {
                        val isTrend = pts.count { TEMPORAL_LABEL_RE.matches(it.label) } >= (pts.size / 2 + 1)
                        charts.add(
                            AutoChartData(
                                title = "${tbl.headers[colIdx]} per ${tbl.headers[0]}",
                                unit = tbl.headers[colIdx],
                                isTrendLine = isTrend,
                                points = pts.take(14)
                            )
                        )
                        break
                    }
                }
            }
        }

        if (charts.isEmpty()) {
            val bulletPoints = mutableListOf<ChartPointItem>()
            var detectedUnit = ""
            for (line in rawMarkdown.lines()) {
                val bm = BULLET_METRIC_RE.matchEntire(line.trim()) ?: continue
                val lbl = SynapseMarkdownAst.stripMarkdownPlain(bm.groupValues[1])
                val num = parseFloatClean(bm.groupValues[2]) ?: continue
                val unit = bm.groupValues[3].trim()
                if (detectedUnit.isEmpty()) detectedUnit = unit
                if (unit == detectedUnit) {
                    bulletPoints.add(ChartPointItem(lbl.take(14), num, "${bm.groupValues[2]}${if (unit.isNotEmpty()) " $unit" else ""}"))
                }
                if (kpis.size < 4 && lbl.lowercase() !in seenKpiLabels) {
                    seenKpiLabels.add(lbl.lowercase())
                    val pctRatio = if (unit == "%" && num in 0f..100f) num / 100f else null
                    kpis.add(KpiMetricItem(lbl.take(18), "${bm.groupValues[2]}${if (unit.isNotEmpty()) " $unit" else ""}", pctRatio, bm.groupValues[4].take(20)))
                }
            }
            if (bulletPoints.size >= 3) {
                val isTrend = bulletPoints.count { TEMPORAL_LABEL_RE.matches(it.label) } >= (bulletPoints.size / 2 + 1)
                charts.add(
                    AutoChartData(
                        title = if (detectedUnit.isNotEmpty()) "Visualisasi Metrik ($detectedUnit)" else "Perbandingan Nilai",
                        unit = detectedUnit,
                        isTrendLine = isTrend,
                        points = bulletPoints.take(12)
                    )
                )
            }
        }

        return ParsedVisualSuite(
            kpis = kpis.take(4),
            schedule = if (schedule.size >= 2) schedule.take(8) else emptyList(),
            charts = charts.take(2)
        )
    }
}

@Composable
fun RichMarkdownAndVisualContent(
    rawMarkdown: String,
    visualBlocksJson: String,
    ink1: Color,
    ink2: Color,
    accent: Color,
    bgCard: Color,
    bgSubtle: Color,
    borderCol: Color,
    onOpenCanvas: (String, String) -> Unit,
    onCopyText: (String, String) -> Unit
) {
    val visualSuite = remember(rawMarkdown, visualBlocksJson) {
        SynapseVisualParser.extractVisualSuite(rawMarkdown, visualBlocksJson)
    }
    val blocks = remember(rawMarkdown) {
        SynapseMarkdownAst.parseBlocks(rawMarkdown)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (visualSuite.kpis.size >= 2) {
            KpiSummaryGridCard(
                items = visualSuite.kpis,
                ink1 = ink1,
                ink2 = ink2,
                accent = accent,
                bgCard = bgCard,
                bgSubtle = bgSubtle,
                borderCol = borderCol
            )
        }

        if (visualSuite.schedule.isNotEmpty()) {
            ScheduleTimelineCard(
                slots = visualSuite.schedule,
                ink1 = ink1,
                ink2 = ink2,
                accent = accent,
                bgCard = bgCard,
                borderCol = borderCol
            )
        }

        visualSuite.charts.forEach { chart ->
            AutoMetricChartCard(
                chart = chart,
                ink1 = ink1,
                ink2 = ink2,
                accent = accent,
                bgCard = bgCard,
                bgSubtle = bgSubtle,
                borderCol = borderCol
            )
        }

        blocks.forEach { blk ->
            when (blk) {
                is MdAstBlock.Heading -> {
                    Text(
                        text = blk.text,
                        color = ink1,
                        style = if (blk.level <= 2) SynapseTypeTokens.Title else SynapseTypeTokens.BodyStrong,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                is MdAstBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (blk.indent * 16).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .width(20.dp)
                                .padding(top = 10.dp),
                            contentAlignment = Alignment.TopStart
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(ink2)
                            )
                        }
                        Text(
                            text = remember(blk.text, ink1, accent, bgSubtle) {
                                SynapseMarkdownAst.toRichAnnotatedString(blk.text, ink1, accent, bgSubtle)
                            },
                            color = ink1,
                            style = SynapseTypeTokens.Body,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdAstBlock.NumberedItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (blk.indent * 16).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = blk.badge,
                            color = ink2,
                            style = SynapseTypeTokens.BodyMedium,
                            modifier = Modifier.widthIn(min = 24.dp).padding(end = 8.dp)
                        )
                        Text(
                            text = remember(blk.text, ink1, accent, bgSubtle) {
                                SynapseMarkdownAst.toRichAnnotatedString(blk.text, ink1, accent, bgSubtle)
                            },
                            color = ink1,
                            style = SynapseTypeTokens.Body,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdAstBlock.CalloutQuote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(bgSubtle)
                            .padding(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .heightIn(min = 20.dp)
                                .clip(CircleShape)
                                .background(ink2)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = remember(blk.text, ink1, accent, bgCard) {
                                SynapseMarkdownAst.toRichAnnotatedString(blk.text, ink1, accent, bgCard)
                            },
                            color = ink1,
                            style = SynapseTypeTokens.Label
                        )
                    }
                }

                is MdAstBlock.Table -> {
                    MarkdownTableCard(
                        table = blk.data,
                        ink1 = ink1,
                        ink2 = ink2,
                        accent = accent,
                        bgCard = bgCard,
                        bgSubtle = bgSubtle,
                        borderCol = borderCol,
                        onCopyCsv = { csv -> onCopyText(csv, "Tabel CSV disalin") }
                    )
                }

                is MdAstBlock.CodeFence -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(bgSubtle)
                            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = blk.lang.ifBlank { "code" },
                                color = ink2,
                                style = SynapseTypeTokens.MetaStrong
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                if (blk.lang in listOf("html", "svg", "xml", "md")) {
                                    Text(
                                        text = "Canvas",
                                        color = accent,
                                        style = SynapseTypeTokens.MetaStrong,
                                        modifier = Modifier.clickable { onOpenCanvas(blk.lang, blk.code) }
                                    )
                                }
                                Text(
                                    text = "Salin",
                                    color = ink1,
                                    style = SynapseTypeTokens.MetaStrong,
                                    modifier = Modifier.clickable { onCopyText(blk.code, "Kode disalin") }
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = borderCol)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(16.dp)
                        ) {
                            Text(
                                text = blk.code,
                                color = ink1,
                                style = SynapseTypeTokens.Label.copy(fontFamily = FontFamily.Monospace)
                            )
                        }
                    }
                }

                is MdAstBlock.Paragraph -> {
                    Text(
                        text = remember(blk.text, ink1, accent, bgSubtle) {
                            SynapseMarkdownAst.toRichAnnotatedString(blk.text, ink1, accent, bgSubtle)
                        },
                        color = ink1,
                        style = SynapseTypeTokens.Body
                    )
                }
            }
        }
    }
}

@Composable
private fun KpiSummaryGridCard(
    items: List<KpiMetricItem>,
    ink1: Color,
    ink2: Color,
    accent: Color,
    bgCard: Color,
    bgSubtle: Color,
    borderCol: Color
) {
    val rows = items.chunked(2)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bgCard)
            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Ringkasan Metrik",
            color = ink2,
            style = SynapseTypeTokens.MetaStrong
        )
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { item ->
                    // Borderless tinted well inside card (zero nested bordered cards!)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(bgSubtle)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = item.label,
                            color = ink2,
                            style = SynapseTypeTokens.Meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.valueText,
                            color = ink1,
                            style = SynapseTypeTokens.Title.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1
                        )
                        if (item.subNote.isNotBlank()) {
                            Text(
                                text = item.subNote,
                                color = accent,
                                style = SynapseTypeTokens.Meta,
                                maxLines = 1
                            )
                        }
                    }
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ScheduleTimelineCard(
    slots: List<ScheduleSlotItem>,
    ink1: Color,
    ink2: Color,
    accent: Color,
    bgCard: Color,
    borderCol: Color
) {
    val maxDur = (slots.mapNotNull { it.durationHours }.maxOrNull() ?: 8f).coerceAtLeast(1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bgCard)
            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Linimasa Jadwal",
                color = ink2,
                style = SynapseTypeTokens.MetaStrong
            )
            val totalKnown = slots.mapNotNull { it.durationHours }.sum()
            if (totalKnown > 0f) {
                Text(
                    text = "${if (totalKnown % 1f == 0f) totalKnown.roundToInt().toString() else "%.1f".format(Locale.US, totalKnown)} jam",
                    color = accent,
                    style = SynapseTypeTokens.MetaStrong
                )
            }
        }

        slots.forEach { s ->
            val frac = ((s.durationHours ?: 0f) / maxDur).coerceIn(0.08f, 1f)
            val isRest = (s.durationHours ?: 1f) == 0f
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.dayOrSlot, color = ink1, style = SynapseTypeTokens.LabelStrong)
                    Text(s.timeWindow, color = ink2, style = SynapseTypeTokens.Meta)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(borderCol)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (isRest) 1f else frac)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(if (isRest) ink2.copy(alpha = 0.35f) else accent)
                    )
                }
            }
        }
    }
}

@Composable
private fun AutoMetricChartCard(
    chart: AutoChartData,
    ink1: Color,
    ink2: Color,
    accent: Color,
    bgCard: Color,
    bgSubtle: Color,
    borderCol: Color
) {
    val pts = chart.points
    if (pts.size < 2) return
    var selectedIdx by remember(pts) { mutableIntStateOf(pts.lastIndex) }
    val safeIdx = selectedIdx.coerceIn(0, pts.lastIndex)
    val selectedPt = pts[safeIdx]

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bgCard)
            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = chart.title,
                color = ink1,
                style = SynapseTypeTokens.LabelStrong,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(bgSubtle)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${selectedPt.label}: ${selectedPt.displayValue}",
                    color = accent,
                    style = SynapseTypeTokens.MetaStrong
                )
            }
        }

        val minV = pts.minOf { it.value }
        val maxV = pts.maxOf { it.value }
        val span = (maxV - minV).takeIf { it > 0.0001f } ?: 1f

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(128.dp)
                .pointerInput(pts) {
                    detectTapGestures { offset ->
                        val w = size.width.coerceAtLeast(1)
                        val idx = if (chart.isTrendLine) {
                            ((offset.x / w) * (pts.size - 1)).roundToInt()
                        } else {
                            ((offset.x / w) * pts.size).toInt()
                        }
                        selectedIdx = idx.coerceIn(0, pts.lastIndex)
                    }
                }
        ) {
            val padX = 12.dp.toPx()
            val padTop = 12.dp.toPx()
            val padBot = 12.dp.toPx()
            val usableW = (size.width - padX * 2).coerceAtLeast(1f)
            val usableH = (size.height - padTop - padBot).coerceAtLeast(1f)

            for (g in 0..2) {
                val gy = padTop + usableH * (g / 2f)
                drawLine(
                    color = borderCol,
                    start = Offset(padX, gy),
                    end = Offset(size.width - padX, gy),
                    strokeWidth = 1.dp.toPx()
                )
            }

            if (chart.isTrendLine) {
                val coords = pts.mapIndexed { idx, p ->
                    val x = padX + usableW * (idx.toFloat() / (pts.size - 1).coerceAtLeast(1))
                    val norm = ((p.value - minV) / span).coerceIn(0f, 1f)
                    val y = padTop + usableH * (1f - norm)
                    Offset(x, y)
                }
                val linePath = Path().apply {
                    coords.forEachIndexed { idx, c ->
                        if (idx == 0) moveTo(c.x, c.y) else lineTo(c.x, c.y)
                    }
                }
                val fillPath = Path().apply {
                    addPath(linePath)
                    lineTo(coords.last().x, padTop + usableH)
                    lineTo(coords.first().x, padTop + usableH)
                    close()
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(accent.copy(alpha = 0.18f), Color.Transparent),
                        startY = padTop,
                        endY = padTop + usableH
                    )
                )
                drawPath(
                    path = linePath,
                    color = accent,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
                coords.forEachIndexed { idx, c ->
                    val sel = idx == safeIdx
                    drawCircle(
                        color = if (sel) accent else accent.copy(alpha = 0.55f),
                        radius = if (sel) 5.dp.toPx() else 3.dp.toPx(),
                        center = c
                    )
                }
            } else {
                val baseMin = minOf(0f, minV)
                val barSpan = (maxV - baseMin).takeIf { it > 0.0001f } ?: 1f
                val slotW = usableW / pts.size
                val barW = (slotW * 0.56f).coerceIn(8.dp.toPx(), 32.dp.toPx())
                pts.forEachIndexed { idx, p ->
                    val cx = padX + slotW * idx + slotW * 0.5f
                    val frac = ((p.value - baseMin) / barSpan).coerceIn(0.06f, 1f)
                    val bh = usableH * frac
                    val topY = padTop + (usableH - bh)
                    val sel = idx == safeIdx
                    drawRoundRect(
                        color = if (sel) accent else accent.copy(alpha = 0.40f),
                        topLeft = Offset(cx - barW / 2f, topY),
                        size = Size(barW, bh),
                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(pts.first().label, color = ink2, style = SynapseTypeTokens.Meta, maxLines = 1)
            if (pts.size > 2) {
                Text(pts[pts.size / 2].label, color = ink2, style = SynapseTypeTokens.Meta, maxLines = 1)
            }
            Text(pts.last().label, color = ink2, style = SynapseTypeTokens.Meta, maxLines = 1)
        }
    }
}

@Composable
private fun MarkdownTableCard(
    table: MarkdownTableData,
    ink1: Color,
    ink2: Color,
    accent: Color,
    bgCard: Color,
    bgSubtle: Color,
    borderCol: Color,
    onCopyCsv: (String) -> Unit
) {
    val colCount = table.headers.size
    val colWidthsDp = remember(table) {
        (0 until colCount).map { col ->
            val maxChars = maxOf(
                table.headers.getOrNull(col)?.length ?: 6,
                table.rows.maxOfOrNull { it.getOrNull(col)?.length ?: 0 } ?: 6
            )
            (maxChars * 8f + 24f).coerceIn(88f, 224f).dp
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bgCard)
            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgSubtle)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${table.headers.size} kolom · ${table.rows.size} baris",
                color = ink2,
                style = SynapseTypeTokens.Meta
            )
            Text(
                text = "Salin CSV",
                color = accent,
                style = SynapseTypeTokens.MetaStrong,
                modifier = Modifier.clickable {
                    val csv = buildString {
                        appendLine(table.headers.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" })
                        table.rows.forEach { r ->
                            appendLine(r.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" })
                        }
                    }
                    onCopyCsv(csv)
                }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 10.dp)
            ) {
                table.headers.forEachIndexed { cIdx, h ->
                    Text(
                        text = h,
                        color = ink2,
                        style = SynapseTypeTokens.MetaStrong,
                        modifier = Modifier
                            .width(colWidthsDp[cIdx])
                            .padding(horizontal = 8.dp)
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = borderCol)
            table.rows.forEachIndexed { rIdx, row ->
                Row(
                    modifier = Modifier
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    for (cIdx in 0 until colCount) {
                        val cell = row.getOrNull(cIdx).orEmpty()
                        Text(
                            text = cell,
                            color = ink1,
                            style = SynapseTypeTokens.Label.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier
                                .width(colWidthsDp[cIdx])
                                .padding(horizontal = 8.dp)
                        )
                    }
                }
                if (rIdx < table.rows.lastIndex) {
                    HorizontalDivider(thickness = 0.5.dp, color = borderCol)
                }
            }
        }
    }
}

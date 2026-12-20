package id.gayuh.nexus.synapse

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*

@Immutable
data class WikiGraphNodeUi(
    val id: String,
    val vaultId: String?,
    val slug: String,
    val fileName: String,
    val title: String,
    val cluster: String,
    val clusterLabel: String,
    val tags: List<String>,
    val summary: String,
    val markdown: String,
    val obsidianMarkdown: String,
    val updatedAt: String,
    val pinned: Boolean,
    val editable: Boolean,
    val outboundLinks: List<String>,
    val inboundLinks: List<String>,
    val degree: Int
)

@Immutable
data class WikiGraphEdgeUi(
    val source: String,
    val target: String,
    val kind: String,
    val weight: Float,
    val label: String
)

@Immutable
data class WikiGraphExtraFileUi(
    val path: String,
    val content: String
)

@Immutable
data class WikiGraphPayloadUi(
    val totalNodes: Int,
    val totalEdges: Int,
    val wikilinkEdges: Int,
    val semanticEdges: Int,
    val dailyHealthFiles: Int,
    val nodes: List<WikiGraphNodeUi>,
    val edges: List<WikiGraphEdgeUi>,
    val indexMarkdown: String,
    val logMarkdown: String,
    val agentsMarkdown: String,
    val obsidianGraphJson: String,
    val extraFiles: List<WikiGraphExtraFileUi>
)

object SynapseWikiGraphParser {
    private val WIKILINK_RE = Regex("\\[\\[([^\\]|#\\n]{2,80})(?:\\|([^\\]\\n]+))?\\]\\]")

    fun extractWikilinks(markdown: String): List<String> {
        val out = mutableListOf<String>()
        for (m in WIKILINK_RE.findAll(markdown)) {
            val target = m.groupValues[1].trim()
            if (target.length >= 2 && out.none { it.equals(target, ignoreCase = true) }) {
                out.add(target)
            }
        }
        return out
    }

    fun replaceWikilinksForDisplay(markdown: String): String {
        return SynapseUiTextFormatter.tidyMarkdownProse(markdown)
    }

    fun clusterColor(cluster: String, isDaylight: Boolean): Color = when (cluster) {
        "ILMU_TEKNIS" -> if (isDaylight) Color(0xFF0284C7) else Color(0xFF38BDF8)
        "PROYEK_ARSITEKTUR" -> if (isDaylight) Color(0xFF7C3AED) else Color(0xFFA78BFA)
        "PROFIL_RUTINITAS" -> if (isDaylight) Color(0xFFD97706) else Color(0xFFFBBF24)
        "FISIOLOGI_KESEHATAN" -> if (isDaylight) Color(0xFF059669) else Color(0xFF34D399)
        "IDE_STRATEGI" -> if (isDaylight) Color(0xFFE11D48) else Color(0xFFFB7185)
        else -> if (isDaylight) Color(0xFF2563EB) else Color(0xFF60A5FA)
    }

    fun parseGraphJson(o: JSONObject): WikiGraphPayloadUi {
        val st = o.optJSONObject("stats")
        val nArr = o.optJSONArray("nodes") ?: JSONArray()
        val eArr = o.optJSONArray("edges") ?: JSONArray()
        val fArr = o.optJSONArray("obsidian_extra_files") ?: JSONArray()

        val nodes = mutableListOf<WikiGraphNodeUi>()
        for (i in 0 until nArr.length()) {
            val no = nArr.optJSONObject(i) ?: continue
            val tArr = no.optJSONArray("tags") ?: JSONArray()
            val outArr = no.optJSONArray("outbound_links") ?: JSONArray()
            val inArr = no.optJSONArray("inbound_links") ?: JSONArray()
            nodes.add(
                WikiGraphNodeUi(
                    id = no.optString("id"),
                    vaultId = no.optString("vault_id").takeIf { it.isNotBlank() && it != "null" },
                    slug = no.optString("slug"),
                    fileName = no.optString("file_name", "wiki/Catatan.md"),
                    title = no.optString("title", "Topik Ilmu"),
                    cluster = no.optString("cluster", "ILMU_TEKNIS"),
                    clusterLabel = no.optString("cluster_label", "Ilmu & Teknis"),
                    tags = (0 until tArr.length()).mapNotNull { tArr.optString(it).takeIf { s -> s.isNotBlank() } },
                    summary = no.optString("summary"),
                    markdown = no.optString("markdown"),
                    obsidianMarkdown = no.optString("obsidian_markdown").ifBlank { no.optString("markdown") },
                    updatedAt = no.optString("updated_at"),
                    pinned = no.optBoolean("pinned", false),
                    editable = no.optBoolean("editable", true),
                    outboundLinks = (0 until outArr.length()).mapNotNull { outArr.optString(it).takeIf { s -> s.isNotBlank() } },
                    inboundLinks = (0 until inArr.length()).mapNotNull { inArr.optString(it).takeIf { s -> s.isNotBlank() } },
                    degree = no.optInt("degree", 1)
                )
            )
        }

        val edges = mutableListOf<WikiGraphEdgeUi>()
        for (i in 0 until eArr.length()) {
            val eo = eArr.optJSONObject(i) ?: continue
            edges.add(
                WikiGraphEdgeUi(
                    source = eo.optString("source"),
                    target = eo.optString("target"),
                    kind = eo.optString("kind", "wikilink"),
                    weight = eo.optDouble("weight", 0.8).toFloat(),
                    label = eo.optString("label")
                )
            )
        }

        val extra = mutableListOf<WikiGraphExtraFileUi>()
        for (i in 0 until fArr.length()) {
            val fo = fArr.optJSONObject(i) ?: continue
            val p = fo.optString("path")
            val c = fo.optString("content")
            if (p.isNotBlank() && c.isNotBlank()) extra.add(WikiGraphExtraFileUi(p, c))
        }

        return WikiGraphPayloadUi(
            totalNodes = st?.optInt("total_nodes", nodes.size) ?: nodes.size,
            totalEdges = st?.optInt("total_edges", edges.size) ?: edges.size,
            wikilinkEdges = st?.optInt("wikilink_edges", 0) ?: 0,
            semanticEdges = st?.optInt("semantic_edges", 0) ?: 0,
            dailyHealthFiles = st?.optInt("daily_health_files", extra.size) ?: extra.size,
            nodes = nodes,
            edges = edges,
            indexMarkdown = o.optString("index_markdown"),
            logMarkdown = o.optString("log_markdown"),
            agentsMarkdown = o.optString("agents_markdown"),
            obsidianGraphJson = o.optString("obsidian_graph_json"),
            extraFiles = extra
        )
    }

    // Packages the complete Karpathy LLM Wiki + .obsidian/graph.json directly into Downloads/NexusSynapse ZIP archive
    suspend fun exportObsidianVaultZip(context: Context, graph: WikiGraphPayloadUi): Result<Pair<String, Uri>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("Asia/Jakarta")
                }.format(Date())
                val zipName = "Nexus_Obsidian_Wiki_$stamp.zip"
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, zipName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/NexusSynapse")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gagal membuat arsip ZIP di folder Unduhan.")

                val writtenPaths = HashSet<String>()
                fun writeEntry(zos: ZipOutputStream, entryPath: String, text: String) {
                    val safePath = sanitizeZipEntryPath(entryPath)
                    if (safePath.isBlank() || text.isBlank() || !writtenPaths.add(safePath)) return
                    val entry = ZipEntry(safePath)
                    zos.putNextEntry(entry)
                    zos.write(text.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }

                resolver.openOutputStream(uri)?.use { rawOut ->
                    ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
                        writeEntry(zos, "index.md", graph.indexMarkdown)
                        writeEntry(zos, "log.md", graph.logMarkdown)
                        writeEntry(zos, "AGENTS.md", graph.agentsMarkdown)
                        if (graph.obsidianGraphJson.isNotBlank()) {
                            writeEntry(zos, ".obsidian/graph.json", graph.obsidianGraphJson)
                        }
                        for (n in graph.nodes) {
                            val safePath = n.fileName.ifBlank { "wiki/${n.slug}.md" }
                            writeEntry(zos, safePath, n.obsidianMarkdown)
                        }
                        for (ef in graph.extraFiles) {
                            writeEntry(zos, ef.path, ef.content)
                        }
                    }
                } ?: error("Gagal menulis aliran ZIP Obsidian.")

                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                zipName to uri
            }
        }
}

@Composable
fun ConstellationGlyphIcon(color: Color, size: Dp = 14.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val p1 = Offset(w * 0.22f, h * 0.72f)
        val p2 = Offset(w * 0.50f, h * 0.22f)
        val p3 = Offset(w * 0.80f, h * 0.64f)
        val sw = (w * 0.09f).coerceAtLeast(1.4f)
        drawLine(color.copy(alpha = 0.75f), p1, p2, strokeWidth = sw)
        drawLine(color.copy(alpha = 0.75f), p2, p3, strokeWidth = sw)
        drawLine(color.copy(alpha = 0.45f), p1, p3, strokeWidth = sw * 0.8f)
        drawCircle(color, radius = w * 0.14f, center = p1)
        drawCircle(color, radius = w * 0.17f, center = p2)
        drawCircle(color, radius = w * 0.14f, center = p3)
    }
}

private class ForceBody(
    val id: String,
    val cluster: String,
    val radiusBase: Float,
    var x: Float,
    var y: Float,
    var vx: Float = 0f,
    var vy: Float = 0f
)

@Composable
fun KnowledgeConstellation60FpsTab(
    graph: WikiGraphPayloadUi?,
    isLoading: Boolean,
    searchQuery: String,
    isDaylightTheme: Boolean,
    bgCard: Color,
    bgSubtle: Color,
    ink1: Color,
    ink2: Color,
    accent: Color,
    emerald: Color,
    borderCol: Color,
    onRefreshGraph: () -> Unit,
    onCompileNewTopic: (String, String) -> Unit,
    onSaveEditedMarkdown: (WikiGraphNodeUi, String) -> Unit,
    onExportObsidianZip: (WikiGraphPayloadUi) -> Unit,
    onSpeakWikiText: (String, String) -> Unit,
    onAskChatAboutTopic: (String) -> Unit,
    onOpenCanvas: (String, String) -> Unit,
    onCopyText: (String, String) -> Unit
) {
    var selectedCluster by rememberSaveable { mutableStateOf("ALL") }
    var selectedNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    var readerStack by remember { mutableStateOf<List<WikiGraphNodeUi>>(emptyList()) }
    var editingNode by remember { mutableStateOf<WikiGraphNodeUi?>(null) }
    var editMarkdownDraft by remember { mutableStateOf("") }
    var showCompileDialog by remember { mutableStateOf(false) }
    var compileTopicDraft by remember { mutableStateOf("") }
    var compileNotesDraft by remember { mutableStateOf("") }

    // Camera Pan & Pinch-Zoom state
    var camScale by remember { mutableFloatStateOf(1.0f) }
    var camPan by remember { mutableStateOf(Offset.Zero) }
    var pulsePhase by remember { mutableFloatStateOf(0f) }
    var physicsTick by remember { mutableIntStateOf(0) }

    if (isLoading && graph == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(color = accent)
                Text("Merajut Peta Konstelasi Ilmu & Wikilinks...", color = ink2, fontSize = 12.6.sp)
            }
        }
        return
    }

    if (graph == null || graph.nodes.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Peta Konstelasi belum termuat.", color = ink2, fontSize = 13.5.sp)
                Button(onClick = onRefreshGraph) { Text("Muat Peta Konstelasi Ilmu") }
            }
        }
        return
    }

    val visibleNodes = remember(graph, selectedCluster, searchQuery) {
        graph.nodes.filter { n ->
            val matchCluster = selectedCluster == "ALL" || n.cluster == selectedCluster
            val matchSearch = searchQuery.isBlank() ||
                n.title.contains(searchQuery, true) ||
                n.summary.contains(searchQuery, true) ||
                n.tags.any { it.contains(searchQuery, true) }
            matchCluster && matchSearch
        }.ifEmpty { graph.nodes }
    }

    val visibleIdSet = remember(visibleNodes) { visibleNodes.map { it.id }.toHashSet() }
    val visibleEdges = remember(graph, visibleIdSet) {
        graph.edges.filter { it.source in visibleIdSet && it.target in visibleIdSet }
    }

    // Initialize deterministic organic spiral positions + 60fps Force-Directed Verlet Physics!
    val bodies = remember(visibleNodes) {
        val clusterAngles = mapOf(
            "PROYEK_ARSITEKTUR" to 0.0,
            "ILMU_TEKNIS" to 1.25,
            "PROFIL_RUTINITAS" to 2.50,
            "FISIOLOGI_KESEHATAN" to 3.75,
            "IDE_STRATEGI" to 5.00
        )
        visibleNodes.mapIndexed { idx, n ->
            val isHub = idx == 0 || n.slug.contains("ekosistem-sovereign")
            val baseAng = clusterAngles[n.cluster] ?: (idx * 0.9)
            val spread = baseAng + (idx % 7) * 0.36
            val dist = if (isHub) 0f else 110f + (idx % 5) * 46f
            val r = (10f + sqrt(n.degree.coerceAtLeast(1).toFloat()) * 3.8f).coerceIn(11f, 24f)
            ForceBody(
                id = n.id,
                cluster = n.cluster,
                radiusBase = if (isHub) 25f else r,
                x = (cos(spread) * dist).toFloat(),
                y = (sin(spread) * dist).toFloat()
            )
        }
    }

    // 60fps Force-Directed Relaxation + Living Constellation Energy Pulse
    LaunchedEffect(bodies, visibleEdges) {
        val byId = bodies.associateBy { it.id }
        var step = 0
        while (isActive) {
            withFrameNanos { nanos ->
                pulsePhase = ((nanos / 1_000_000_000.0) % 10.0).toFloat()
                if (step < 240) {
                    val alpha = (1f - step / 260f).coerceAtLeast(0.06f)
                    // 1. Coulomb Node-Node Repulsion (keeps labels spacious and non-overlapping)
                    for (i in bodies.indices) {
                        val bi = bodies[i]
                        for (j in i + 1 until bodies.size) {
                            val bj = bodies[j]
                            var dx = bi.x - bj.x
                            var dy = bi.y - bj.y
                            val d2 = (dx * dx + dy * dy).coerceAtLeast(36f)
                            val d = sqrt(d2)
                            val rep = (5400f * alpha) / d2
                            dx /= d
                            dy /= d
                            bi.vx += dx * rep
                            bi.vy += dy * rep
                            bj.vx -= dx * rep
                            bj.vy -= dy * rep
                        }
                    }
                    // 2. Hooke Edge Spring Attraction
                    for (e in visibleEdges) {
                        val s = byId[e.source] ?: continue
                        val t = byId[e.target] ?: continue
                        val dx = t.x - s.x
                        val dy = t.y - s.y
                        val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                        val idealLen = if (e.kind == "wikilink") 138f else 172f
                        val force = (dist - idealLen) * 0.032f * alpha * e.weight.coerceIn(0.5f, 1.1f)
                        val fx = (dx / dist) * force
                        val fy = (dy / dist) * force
                        s.vx += fx
                        s.vy += fy
                        t.vx -= fx
                        t.vy -= fy
                    }
                    // 3. Gentle Center Gravity & Velocity Damping
                    for (idx in bodies.indices) {
                        val b = bodies[idx]
                        if (idx == 0 && b.id.contains("ekosistem")) {
                            b.x *= 0.85f
                            b.y *= 0.85f
                            b.vx = 0f
                            b.vy = 0f
                        } else {
                            b.vx = (b.vx - b.x * 0.008f * alpha) * 0.78f
                            b.vy = (b.vy - b.y * 0.008f * alpha) * 0.78f
                            b.x = (b.x + b.vx).coerceIn(-680f, 680f)
                            b.y = (b.y + b.vy).coerceIn(-680f, 680f)
                        }
                    }
                    step++
                }
                physicsTick++
            }
        }
    }

    val selectedNode = remember(graph, selectedNodeId) {
        graph.nodes.firstOrNull { it.id == selectedNodeId }
    }

    val neighborIds = remember(selectedNodeId, visibleEdges) {
        if (selectedNodeId == null) emptySet()
        else {
            val s = HashSet<String>()
            s.add(selectedNodeId!!)
            for (e in visibleEdges) {
                if (e.source == selectedNodeId) s.add(e.target)
                if (e.target == selectedNodeId) s.add(e.source)
            }
            s
        }
    }

    fun resolveNodeByTitle(rawTitle: String): WikiGraphNodeUi? {
        val t = rawTitle.trim()
        return graph.nodes.firstOrNull { it.title.equals(t, ignoreCase = true) }
            ?: graph.nodes.firstOrNull { it.title.contains(t, ignoreCase = true) || t.contains(it.title, ignoreCase = true) }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Action Bar: Stats + AI Wiki Compiler + 1-Tap Obsidian ZIP Export
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${graph.totalNodes} Simpul Ilmu · ${graph.totalEdges} Relasi · ${graph.dailyHealthFiles}H Fisiologi",
                color = ink2,
                fontSize = 11.4.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.15f))
                        .border(1.dp, accent.copy(alpha = 0.45f), CircleShape)
                        .clickable { showCompileDialog = true }
                        .padding(horizontal = 10.dp, vertical = 5.5.dp)
                ) {
                    Text("+ Wiki AI", color = accent, fontSize = 11.3.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(emerald.copy(alpha = 0.15f))
                        .border(1.dp, emerald.copy(alpha = 0.45f), CircleShape)
                        .clickable { onExportObsidianZip(graph) }
                        .padding(horizontal = 10.dp, vertical = 5.5.dp)
                ) {
                    Text("ZIP Obsidian", color = emerald, fontSize = 11.3.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Cluster Filter Chips + Camera Reset
        val clusterFilters = remember {
            listOf(
                "ALL" to "Semua Klaster",
                "ILMU_TEKNIS" to "Ilmu & Teknis",
                "PROYEK_ARSITEKTUR" to "Proyek & Sistem",
                "PROFIL_RUTINITAS" to "Profil & Kerja",
                "FISIOLOGI_KESEHATAN" to "Fisiologi",
                "IDE_STRATEGI" to "Ide & Strategi"
            )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(clusterFilters) { (cid, lbl) ->
                val sel = selectedCluster == cid
                val chipCol = if (cid == "ALL") accent else SynapseWikiGraphParser.clusterColor(cid, isDaylightTheme)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (sel) chipCol.copy(alpha = 0.18f) else bgCard)
                        .border(1.dp, if (sel) chipCol else borderCol, CircleShape)
                        .clickable {
                            selectedCluster = cid
                            selectedNodeId = null
                            camPan = Offset.Zero
                            camScale = 1.0f
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = lbl,
                        color = if (sel) chipCol else ink2,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
            item {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bgSubtle)
                        .clickable {
                            camPan = Offset.Zero
                            camScale = 1.0f
                            selectedNodeId = null
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("Reset Kamera", color = ink1, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Interactive 60fps Multi-Touch Constellation Canvas Stage
        val canvasBg = if (isDaylightTheme) Color(0xFFF6F8FC) else Color(0xFF060913)
        var canvasCenter by remember { mutableStateOf(Offset.Zero) }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(canvasBg)
                .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                .clipToBounds()
        ) {
            val labelPaint = remember(isDaylightTheme) {
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = android.graphics.Paint.Align.CENTER
                    textSize = 27f
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
                    color = if (isDaylightTheme) android.graphics.Color.rgb(15, 23, 42) else android.graphics.Color.rgb(236, 242, 252)
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(bodies) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            camScale = (camScale * zoom).coerceIn(0.45f, 3.20f)
                            camPan += pan
                        }
                    }
                    .pointerInput(bodies, camScale, camPan) {
                        detectTapGestures { tapOffset ->
                            val cx = size.width * 0.5f + camPan.x
                            val cy = size.height * 0.5f + camPan.y
                            var hitId: String? = null
                            var bestDist = Float.MAX_VALUE
                            for (b in bodies) {
                                val sx = cx + b.x * camScale
                                val sy = cy + b.y * camScale
                                val hitR = (b.radiusBase * camScale + 22f).coerceAtLeast(32f)
                                val d = hypot(tapOffset.x - sx, tapOffset.y - sy)
                                if (d <= hitR && d < bestDist) {
                                    bestDist = d
                                    hitId = b.id
                                }
                            }
                            if (hitId != null) {
                                if (selectedNodeId == hitId) {
                                    // Second tap on already-focused node opens full Wiki Markdown Reader!
                                    visibleNodes.firstOrNull { it.id == hitId }?.let { readerStack = listOf(it) }
                                } else {
                                    selectedNodeId = hitId
                                }
                            } else {
                                selectedNodeId = null
                            }
                        }
                    }
            ) {
                // Read physicsTick so Compose redraws smoothly at 60fps
                val tick = physicsTick
                if (tick < 0) return@Canvas

                val cx = size.width * 0.5f + camPan.x
                val cy = size.height * 0.5f + camPan.y
                canvasCenter = Offset(size.width * 0.5f, size.height * 0.5f)

                // Subtle radial nebula grid rings
                val ringCol = if (isDaylightTheme) Color(0x120F172A) else Color(0x1638BDF8)
                for (rStep in listOf(140f, 280f, 440f)) {
                    drawCircle(
                        color = ringCol,
                        radius = rStep * camScale,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 12f)))
                    )
                }

                val bodyById = bodies.associateBy { it.id }
                val nodeById = visibleNodes.associateBy { it.id }

                // 1. Draw Constellation Edges + Traveling Energy Pulses
                for (e in visibleEdges) {
                    val sb = bodyById[e.source] ?: continue
                    val tb = bodyById[e.target] ?: continue
                    val p1 = Offset(cx + sb.x * camScale, cy + sb.y * camScale)
                    val p2 = Offset(cx + tb.x * camScale, cy + tb.y * camScale)

                    val isHighlighted = selectedNodeId != null && (e.source == selectedNodeId || e.target == selectedNodeId)
                    val isDimmed = selectedNodeId != null && !isHighlighted
                    val baseEdgeCol = if (e.kind == "wikilink") accent else ink2

                    val alpha = when {
                        isHighlighted -> 0.88f
                        isDimmed -> 0.10f
                        e.kind == "wikilink" -> 0.44f
                        else -> 0.24f
                    }
                    val strokeW = when {
                        isHighlighted -> 2.4.dp.toPx()
                        e.kind == "wikilink" -> 1.4.dp.toPx()
                        else -> 1.0.dp.toPx()
                    }

                    drawLine(
                        color = baseEdgeCol.copy(alpha = alpha),
                        start = p1,
                        end = p2,
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                        pathEffect = if (e.kind == "wikilink") null else PathEffect.dashPathEffect(floatArrayOf(7f, 7f))
                    )

                    if (isHighlighted) {
                        val tFrac = ((pulsePhase * 0.55f + (e.source.hashCode() and 255) / 255f) % 1f)
                        val px = p1.x + (p2.x - p1.x) * tFrac
                        val py = p1.y + (p2.y - p1.y) * tFrac
                        drawCircle(color = baseEdgeCol, radius = 3.6.dp.toPx(), center = Offset(px, py))
                    }
                }

                // 2. Draw Glowing Orb Nodes & Crisp Non-Overlapping Labels
                for (b in bodies) {
                    val n = nodeById[b.id] ?: continue
                    val center = Offset(cx + b.x * camScale, cy + b.y * camScale)
                    val cCol = SynapseWikiGraphParser.clusterColor(n.cluster, isDaylightTheme)
                    val isSel = b.id == selectedNodeId
                    val isNeighbor = selectedNodeId == null || b.id in neighborIds
                    val nodeAlpha = if (isNeighbor) 1f else 0.22f
                    val breath = 1f + 0.05f * sin(pulsePhase * 2.4f + (b.id.hashCode() and 15))
                    val rPx = (b.radiusBase * camScale.coerceIn(0.68f, 1.85f) * if (isSel) 1.24f else breath)

                    // Outer luminous halo
                    if (isNeighbor) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(cCol.copy(alpha = if (isSel) 0.52f else 0.26f), Color.Transparent),
                                center = center,
                                radius = rPx * 2.4f
                            ),
                            radius = rPx * 2.4f,
                            center = center
                        )
                    }

                    // Core sphere
                    drawCircle(
                        color = cCol.copy(alpha = nodeAlpha),
                        radius = rPx,
                        center = center
                    )
                    // Specular pearl highlight
                    drawCircle(
                        color = Color.White.copy(alpha = 0.55f * nodeAlpha),
                        radius = rPx * 0.34f,
                        center = Offset(center.x - rPx * 0.28f, center.y - rPx * 0.28f)
                    )
                    if (isSel) {
                        drawCircle(
                            color = Color.White,
                            radius = rPx + 3.dp.toPx(),
                            center = center,
                            style = Stroke(width = 1.8.dp.toPx())
                        )
                    }

                    // Draw label when zoomed in, hub/high-degree, or neighbor of selected node
                    if (isSel || (isNeighbor && (camScale >= 0.72f || n.degree >= 2))) {
                        val shortLbl = if (n.title.length > 26 && !isSel) n.title.take(24) + "…" else n.title
                        labelPaint.alpha = (nodeAlpha * 245).toInt().coerceIn(40, 255)
                        labelPaint.textSize = if (isSel) 30f else 25f
                        drawContext.canvas.nativeCanvas.drawText(
                            shortLbl,
                            center.x,
                            center.y + rPx + 28f,
                            labelPaint
                        )
                    }
                }
            }

            // Subtle top-left gesture hint
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(CircleShape)
                    .background(bgCard.copy(alpha = 0.82f))
                    .border(1.dp, borderCol, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (selectedNode == null) "Geser · Cubit Zoom · Ketuk Titik Ilmu"
                    else "Ketuk titik sekali lagi atau tekan Buka Wiki (.md)",
                    color = ink2,
                    fontSize = 10.6.sp
                )
            }
        }

        // Selected Node Bottom Glass Preview Card (with 1-tap Neighbor Fly-To & Open Full Wiki .md!)
        if (selectedNode != null) {
            val cCol = SynapseWikiGraphParser.clusterColor(selectedNode.cluster, isDaylightTheme)
            val allNeighbors = remember(selectedNode) {
                (selectedNode.outboundLinks + selectedNode.inboundLinks).distinct()
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 20.dp, tint = cCol, elevation = 8.dp)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(cCol))
                        Text(
                            text = selectedNode.title,
                            color = ink1,
                            fontSize = 14.2.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "${selectedNode.degree} tautan",
                        color = cCol,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = SynapseUiTextFormatter.tidyCardText(selectedNode.summary),
                    color = ink2,
                    fontSize = 12.4.sp,
                    lineHeight = 17.8.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (allNeighbors.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(allNeighbors) { nbTitle ->
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(bgSubtle)
                                    .clickable {
                                        val target = resolveNodeByTitle(nbTitle)
                                        if (target != null) {
                                            selectedNodeId = target.id
                                            val b = bodies.firstOrNull { it.id == target.id }
                                            if (b != null) {
                                                camPan = Offset(-b.x * camScale, -b.y * camScale)
                                            }
                                        }
                                    }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Text("[[${nbTitle.take(28)}]]", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { readerStack = listOf(selectedNode) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 7.dp, horizontal = 12.dp)
                    ) {
                        Text("Buka Wiki (.md)", fontSize = 12.2.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            onAskChatAboutTopic(
                                "Bedah lebih mendalam konsep [[${selectedNode.title}]] beserta hubungannya dengan konteks proyek, pembelajaran, dan kesiapan kerjaku."
                            )
                        },
                        contentPadding = PaddingValues(vertical = 7.dp, horizontal = 11.dp)
                    ) {
                        Text("Diskusi AI", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // Full-Screen Interlinked Karpathy Wiki Markdown Reader (with Breadcrumb [[Wikilink]] Hopping, TTS & Editor!)
    if (readerStack.isNotEmpty()) {
        val currentWiki = readerStack.last()
        val cCol = SynapseWikiGraphParser.clusterColor(currentWiki.cluster, isDaylightTheme)
        val inlineWikilinks = remember(currentWiki) {
            (SynapseWikiGraphParser.extractWikilinks(currentWiki.markdown) + currentWiki.outboundLinks).distinct()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isDaylightTheme) Color(0xFFF2F4F8) else Color(0xFF05070C))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (readerStack.size > 1) {
                        OutlinedButton(
                            onClick = { readerStack = readerStack.dropLast(1) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("← Kembali (${readerStack.size - 1})", fontSize = 11.5.sp)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(cCol.copy(alpha = 0.16f))
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(currentWiki.clusterLabel, color = cCol, fontSize = 10.8.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { onSpeakWikiText("wiki_${currentWiki.id}", currentWiki.markdown) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text("Suara", fontSize = 11.5.sp)
                    }
                    if (currentWiki.editable) {
                        OutlinedButton(
                            onClick = {
                                editingNode = currentWiki
                                editMarkdownDraft = currentWiki.markdown
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("Edit .md", fontSize = 11.5.sp)
                        }
                    }
                    Button(
                        onClick = { readerStack = emptyList() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text("Peta", fontSize = 11.5.sp)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(bgCard)
                    .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Metadata & Obsidian file path header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = currentWiki.fileName,
                        color = ink2,
                        fontSize = 11.2.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = currentWiki.updatedAt.take(10),
                        color = ink2,
                        fontSize = 11.2.sp
                    )
                }

                if (currentWiki.tags.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(currentWiki.tags) { tg ->
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(bgSubtle)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text("#$tg", color = ink2, fontSize = 10.8.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }

                // Rich Markdown Body
                RichMarkdownAndVisualContent(
                    rawMarkdown = SynapseWikiGraphParser.replaceWikilinksForDisplay(currentWiki.markdown),
                    visualBlocksJson = "",
                    ink1 = ink1,
                    ink2 = ink2,
                    accent = accent,
                    bgCard = bgCard,
                    bgSubtle = bgSubtle,
                    borderCol = borderCol,
                    onOpenCanvas = onOpenCanvas,
                    onCopyText = onCopyText
                )

                // Interactive Tappable [[Wikilinks]] Navigation Section!
                if (inlineWikilinks.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Tautan Keluar — Ketuk untuk Lompat Antar-Ilmu:", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        inlineWikilinks.forEach { linkTitle ->
                            val resolved = resolveNodeByTitle(linkTitle)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (resolved != null) accent.copy(alpha = 0.11f) else bgSubtle)
                                    .border(1.dp, if (resolved != null) accent.copy(alpha = 0.38f) else borderCol, RoundedCornerShape(12.dp))
                                    .clickable {
                                        if (resolved != null) {
                                            selectedNodeId = resolved.id
                                            readerStack = readerStack + resolved
                                        } else {
                                            // 1-Tap AI Compile for uncreated [[Concept]]!
                                            compileTopicDraft = linkTitle
                                            compileNotesDraft = "Hubungkan dengan [[${currentWiki.title}]]."
                                            showCompileDialog = true
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "[[$linkTitle]]",
                                        color = if (resolved != null) accent else ink1,
                                        fontSize = 12.8.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = resolved?.summary?.let { SynapseUiTextFormatter.tidyCardText(it) } ?: "Halaman belum dibuat — ketuk untuk kompilasi otomatis dengan AI",
                                        color = ink2,
                                        fontSize = 11.3.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = if (resolved != null) "Buka →" else "+ Buat AI",
                                    color = if (resolved != null) accent else emerald,
                                    fontSize = 11.4.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Backlinks Section ("Disebut Oleh")
                val backlinks = remember(currentWiki, inlineWikilinks) {
                    currentWiki.inboundLinks.filter { ib -> inlineWikilinks.none { it.equals(ib, ignoreCase = true) } }
                }
                if (backlinks.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Backlinks (Terhubung Dari Halaman Lain):", color = emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(backlinks) { blTitle ->
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(emerald.copy(alpha = 0.13f))
                                    .border(1.dp, emerald.copy(alpha = 0.38f), CircleShape)
                                    .clickable {
                                        resolveNodeByTitle(blTitle)?.let { target ->
                                            selectedNodeId = target.id
                                            readerStack = readerStack + target
                                        }
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp)
                            ) {
                                Text("← [[$blTitle]]", color = emerald, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }

    // Dialog 1: AI Karpathy Wiki Compiler (+ Wiki AI)
    if (showCompileDialog) {
        AlertDialog(
            onDismissRequest = { showCompileDialog = false },
            title = { Text("Kompilasi Halaman Wiki Ilmu Baru") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "AI akan menyusun halaman Markdown berstruktur Karpathy LLM Wiki lengkap dengan [[Wikilinks]] ke peta ilmumu.",
                        fontSize = 12.2.sp,
                        color = ink2
                    )
                    OutlinedTextField(
                        value = compileTopicDraft,
                        onValueChange = { compileTopicDraft = it },
                        label = { Text("Judul / Konsep Ilmu atau Proyek") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = compileNotesDraft,
                        onValueChange = { compileNotesDraft = it },
                        label = { Text("Catatan / poin khusus (opsional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCompileDialog = false }) { Text("Batal") }
            },
            confirmButton = {
                Button(onClick = {
                    val t = compileTopicDraft.trim()
                    val n = compileNotesDraft.trim()
                    if (t.length >= 2) {
                        showCompileDialog = false
                        compileTopicDraft = ""
                        compileNotesDraft = ""
                        readerStack = emptyList()
                        onCompileNewTopic(t, n)
                    }
                }) {
                    Text("Kompilasi ke Konstelasi")
                }
            }
        )
    }

    // Dialog 2: Direct Markdown + [[Wikilink]] Editor
    if (editingNode != null) {
        val targetNode = editingNode!!
        AlertDialog(
            onDismissRequest = { editingNode = null },
            title = { Text("Edit Markdown: ${targetNode.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        "Gunakan [[Judul Topik]] untuk menambah garis koneksi baru di Peta Konstelasi Ilmu.",
                        fontSize = 11.6.sp,
                        color = ink2
                    )
                    OutlinedTextField(
                        value = editMarkdownDraft,
                        onValueChange = { editMarkdownDraft = it },
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.6.sp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp, max = 340.dp)
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNode = null }) { Text("Batal") }
            },
            confirmButton = {
                Button(onClick = {
                    val newMd = editMarkdownDraft.trim()
                    editingNode = null
                    readerStack = emptyList()
                    if (newMd.length >= 12) {
                        onSaveEditedMarkdown(targetNode, newMd)
                    }
                }) {
                    Text("Simpan & Tautkan")
                }
            }
        )
    }
}

internal fun sanitizeZipEntryPath(rawPath: String): String {
    val norm = rawPath.replace('\\', '/').trim().trimStart('/')
    val parts = norm.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
    return parts.joinToString("/")
}

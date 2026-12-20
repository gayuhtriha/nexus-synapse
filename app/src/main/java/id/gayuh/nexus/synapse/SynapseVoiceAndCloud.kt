package id.gayuh.nexus.synapse

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Immutable
data class SynapseAttachment(
    val displayName: String,
    val inlineText: String?,
    val r2Key: String?,
    val fileTypeBadge: String = "",
    val sizeBytes: Long = 0L,
    val isTruncated: Boolean = false
)

@Immutable
data class SynapseR2Artifact(
    val kind: String,
    val fileName: String,
    val mimeType: String,
    val r2Key: String,
    val downloadUrl: String,
    val sizeKb: Int
)

@Immutable
data class SynapseAskResult(
    val answer: String,
    val meta: String,
    val memoryBadge: String = "",
    val visualBlocksJson: String = "",
    val artifactsJson: String = "",
    val androidActionsJson: String = "",
    val linksReadJson: String = "",
    val streamedSentencesCount: Int = 0
)

@Immutable
data class ProactiveCoachPulse(
    val id: String,
    val slot: String,
    val trendCode: String,
    val trendBadge: String,
    val readinessIndex: Int,
    val metricDate: String,
    val title: String,
    val body: String,
    val focusWindow: String,
    val recommendedPrompt: String
)

@Immutable
data class VaultHabitItem(
    val id: String,
    val domainScope: String,
    val rawStatement: String,
    val cleanFact: String,
    val topicKey: String,
    val version: Int,
    val pinned: Boolean,
    val confidence: Double
)

@Immutable
data class VaultVectorItem(
    val id: String,
    val category: String,
    val title: String,
    val summary: String,
    val r2Key: String = "",
    val artifacts: List<SynapseR2Artifact> = emptyList()
)

@Immutable
data class VaultSnapshot(
    val summaryLine: String,
    val habits: List<VaultHabitItem>,
    val episodicVectors: List<VaultVectorItem>,
    val biolabDailyVectors: List<VaultVectorItem>,
    val biolabVectorizedDays: Int,
    val proactiveCoach: ProactiveCoachPulse?
)

/** Non-blocking per-thread encrypted persistence on Dispatchers.IO with automatic v1.0 & v1.1 migration. */
object SynapseThreadStore {
    private const val DIR_NAME = "synapse_threads_v11"

    private fun masterKey(context: Context): MasterKey? = runCatching {
        MasterKey.Builder(context.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    }.getOrNull()

    private fun writeSecureText(context: Context, file: File, content: String) {
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        val mk = masterKey(context)
        if (mk != null) {
            val enc = runCatching {
                val ef = EncryptedFile.Builder(
                    context.applicationContext,
                    file,
                    mk,
                    EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
                ).build()
                ef.openFileOutput().use { it.write(content.toByteArray(Charsets.UTF_8)) }
                true
            }.getOrDefault(false)
            if (enc) return
            if (file.exists()) file.delete()
        }
        file.writeText(content, Charsets.UTF_8)
    }

    private fun readSecureText(context: Context, file: File): String? {
        if (!file.exists()) return null
        val mk = masterKey(context)
        if (mk != null) {
            val dec = runCatching {
                val ef = EncryptedFile.Builder(
                    context.applicationContext,
                    file,
                    mk,
                    EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
                ).build()
                ef.openFileInput().use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            if (dec != null) return dec
        }
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    private fun sanitizeFileId(id: String): String = id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(48)

    suspend fun loadThreadsAsync(context: Context, prefs: SharedPreferences): List<SynapseChatThread> = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, DIR_NAME)
        val indexFile = File(dir, "index.json")
        val indexRaw = readSecureText(context, indexFile)

        if (!indexRaw.isNullOrBlank()) {
            val loaded = runCatching {
                val arr = JSONArray(indexRaw)
                val list = mutableListOf<SynapseChatThread>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id")
                    if (id.isBlank()) continue
                    val tf = File(dir, "th_${sanitizeFileId(id)}.json")
                    val turnsRaw = readSecureText(context, tf)
                    val turns = mutableListOf<SynapseTurn>()
                    if (!turnsRaw.isNullOrBlank()) {
                        val tArr = JSONArray(turnsRaw)
                        for (j in 0 until tArr.length()) {
                            val mo = tArr.getJSONObject(j)
                            turns.add(
                                SynapseTurn(
                                    id = mo.optString("id", "m_$j"),
                                    isUser = mo.optBoolean("u"),
                                    text = mo.optString("t"),
                                    meta = mo.optString("m"),
                                    memoryBadge = mo.optString("mb"),
                                    visualBlocksJson = mo.optString("vb"),
                                    artifactsJson = mo.optString("ar"),
                                    androidActionsJson = mo.optString("aa"),
                                    detectedLinksJson = mo.optString("dl")
                                )
                            )
                        }
                    }
                    list.add(SynapseChatThread(id, o.optString("title", "Percakapan"), o.optBoolean("pin"), turns))
                }
                list
            }.getOrNull()
            if (!loaded.isNullOrEmpty()) return@withContext loaded
        }

        val legacyRaw = prefs.getString("saved_threads_v1", "").orEmpty()
        if (legacyRaw.isNotBlank()) {
            val migrated = runCatching {
                val arr = JSONArray(legacyRaw)
                val out = mutableListOf<SynapseChatThread>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val tArr = o.optJSONArray("turns") ?: JSONArray()
                    val turns = (0 until tArr.length()).map { j ->
                        val mo = tArr.getJSONObject(j)
                        SynapseTurn(mo.optString("id", "m_$j"), mo.optBoolean("u"), mo.optString("t"), mo.optString("m"))
                    }
                    out.add(SynapseChatThread(o.optString("id"), o.optString("title", "Percakapan"), o.optBoolean("pin"), turns))
                }
                out
            }.getOrNull()
            if (!migrated.isNullOrEmpty()) {
                saveThreadsAsync(context, migrated)
                return@withContext migrated
            }
        }

        listOf(SynapseChatThread("th_init", "Percakapan Baru", false, emptyList()))
    }

    suspend fun saveThreadsAsync(context: Context, list: List<SynapseChatThread>, onlyThreadId: String? = null) = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        val kept = list.take(40)
        val idxArr = JSONArray()
        val validFileNames = mutableSetOf("index.json")

        for (th in kept) {
            val fName = "th_${sanitizeFileId(th.id)}.json"
            validFileNames.add(fName)
            idxArr.put(JSONObject().apply {
                put("id", th.id)
                put("title", th.title)
                put("pin", th.pinned)
            })
            if (onlyThreadId == null || onlyThreadId == th.id || !File(dir, fName).exists()) {
                val tArr = JSONArray()
                th.turns.takeLast(55).forEach { m ->
                    tArr.put(JSONObject().apply {
                        put("id", m.id)
                        put("u", m.isUser)
                        put("t", m.text)
                        put("m", m.meta)
                        if (m.memoryBadge.isNotBlank()) put("mb", m.memoryBadge)
                        if (m.visualBlocksJson.isNotBlank()) put("vb", m.visualBlocksJson)
                        if (m.artifactsJson.isNotBlank()) put("ar", m.artifactsJson)
                        if (m.androidActionsJson.isNotBlank()) put("aa", m.androidActionsJson)
                        if (m.detectedLinksJson.isNotBlank()) put("dl", m.detectedLinksJson)
                    })
                }
                writeSecureText(context, File(dir, fName), tArr.toString())
            }
        }
        writeSecureText(context, File(dir, "index.json"), idxArr.toString())
        dir.listFiles()?.forEach { f ->
            if (f.name !in validFileNames) runCatching { f.delete() }
        }
    }
}

/** Native In-App PDF Exporter to MediaStore.Downloads/NexusSynapse (zero browser redirect). */
object SynapsePdfExporter {
    suspend fun exportTurnToPdfDownloads(context: Context, title: String, rawMarkdown: String, meta: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = PdfDocument()
                val pageW = 595
                val pageH = 842
                val margin = 44f
                val maxTextW = pageW - margin * 2

                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textSize = 15f
                    color = android.graphics.Color.rgb(15, 23, 42)
                }
                val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    textSize = 9.5f
                    color = android.graphics.Color.rgb(100, 116, 139)
                }
                val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    textSize = 11f
                    color = android.graphics.Color.rgb(30, 41, 59)
                }
                val boldBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textSize = 11.5f
                    color = android.graphics.Color.rgb(15, 23, 42)
                }

                fun wrapLine(text: String, paint: Paint): List<String> {
                    if (text.isBlank()) return listOf("")
                    val words = text.split(" ")
                    val out = mutableListOf<String>()
                    var cur = ""
                    for (w in words) {
                        val cand = if (cur.isEmpty()) w else "$cur $w"
                        if (paint.measureText(cand) <= maxTextW) {
                            cur = cand
                        } else {
                            if (cur.isNotEmpty()) out.add(cur)
                            cur = w
                        }
                    }
                    if (cur.isNotEmpty()) out.add(cur)
                    return out
                }

                var pageNum = 1
                var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                var y = margin + 12f

                page.canvas.drawText(title.take(64).ifBlank { "Laporan Nexus Synapse" }, margin, y, titlePaint)
                y += 18f
                page.canvas.drawText("Nexus Synapse v1.3 · ${meta.ifBlank { "3-Cortex Global Vector Memory" }}", margin, y, metaPaint)
                y += 24f

                val cleanLines = rawMarkdown.lines().map { SynapseMarkdownAst.stripMarkdownPlain(it) }
                for (rawL in cleanLines) {
                    val isHead = rawL.startsWith("#")
                    val display = rawL.replace(Regex("^#+\\s*"), "")
                    val p = if (isHead) boldBodyPaint else bodyPaint
                    val wrapped = wrapLine(display, p)
                    for (wl in wrapped) {
                        if (y > pageH - margin) {
                            doc.finishPage(page)
                            pageNum++
                            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                            y = margin + 12f
                        }
                        if (wl.isNotEmpty()) {
                            page.canvas.drawText(wl, margin, y, p)
                        }
                        y += if (wl.isEmpty()) 8f else 16.5f
                    }
                }
                doc.finishPage(page)

                val safeSlug = title.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(26).ifBlank { "Ringkasan" }
                val fileName = "NexusSynapse_${safeSlug}_${System.currentTimeMillis() % 100000}.pdf"
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/NexusSynapse")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gagal membuat berkas di folder Unduhan.")
                resolver.openOutputStream(uri)?.use { out -> doc.writeTo(out) }
                    ?: error("Gagal menyimpan aliran PDF.")
                doc.close()

                val doneValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, doneValues, null, null)
                fileName
            }
        }
}

class SynapseCloudClient(private val context: Context) {
    companion object {
        private const val MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024
        private val HABIT_META_RE = Regex("^(\\[PINNED]\\s*)?(?:\\[topik:([^\\]]+)]\\s*)?(?:\\[v(\\d+)]\\s*)?(.*)$", RegexOption.IGNORE_CASE)

        /** Client-side Retired-Model Firewall: guarantees zero legacy retired model IDs ever leave the device. */
        fun sanitizeClientModelId(raw: String): String {
            val m = raw.trim().lowercase(Locale.US)
            return when {
                m.isEmpty() || m == "auto" -> "auto"
                m == "council" -> "council"
                m.contains("sonnet") || m.contains("opus") -> "claude-sonnet-5-5"
                m.contains("claude") || m.contains("haiku") -> "claude-haiku-5-5"
                m.contains("6.2") || m.contains("sol") || (m.startsWith("gpt-4") && !m.contains("mini")) -> "gpt-6.2-sol"
                m.contains("gpt") || m.contains("luna") -> "gpt-6-luna"
                m.contains("gemini") -> "gemini-3.5-flash-lite"
                else -> "auto"
            }
        }

        fun friendlyModel(id: String): String = when {
            id.contains("haiku") && id.contains("luna") -> "Micro-Council (Haiku 5.5 × Luna)"
            id.contains("sonnet") && id.contains("sol") -> "Sidang Sonnet 5.5 × GPT-6.2 Sol"
            id.contains("haiku") -> "Claude Haiku 5.5"
            id.contains("sonnet") -> "Claude Sonnet 5.5"
            id.contains("6.2-sol") -> "GPT-6.2 Sol"
            id.contains("luna") -> "GPT-6 Luna"
            id.contains("gemini") -> "Gemini 2.5 Flash-Lite (\$0)"
            id.contains("llama") -> "Llama 3.3 70B (\$0)"
            else -> "3-Cortex Smart"
        }

        fun formatMemoryBadge(saved: Boolean, ops: JSONArray?): String {
            if (!saved) return ""
            if (ops != null && ops.length() > 0) {
                val first = ops.optString(0)
                val vMatch = Regex(":v(\\d+)").find(first)
                val ver = vMatch?.groupValues?.getOrNull(1)
                return if (ver != null) "Memori Global · v$ver" else "Memori Global"
            }
            return "Memori Global"
        }

        fun parseArtifactsList(rawJson: String): List<SynapseR2Artifact> {
            if (rawJson.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(rawJson)
                parseArtifactsJsonArray(arr)
            }.getOrDefault(emptyList())
        }

        fun parseArtifactsJsonArray(arr: JSONArray?): List<SynapseR2Artifact> {
            if (arr == null || arr.length() == 0) return emptyList()
            val out = mutableListOf<SynapseR2Artifact>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val key = o.optString("r2Key").ifBlank { o.optString("r2_key") }
                val dl = o.optString("downloadUrl").ifBlank { o.optString("download_url") }
                if (key.isBlank() && dl.isBlank()) continue
                out.add(
                    SynapseR2Artifact(
                        kind = o.optString("kind", "PDF_DOC"),
                        fileName = o.optString("fileName").ifBlank { key.substringAfterLast('/').ifBlank { "dokumen_brankas.pdf" } },
                        mimeType = o.optString("mimeType", "application/pdf"),
                        r2Key = key,
                        downloadUrl = dl,
                        sizeKb = o.optInt("sizeKb", 1)
                    )
                )
            }
            return out
        }

        fun parseProactiveCoachJson(o: JSONObject?): ProactiveCoachPulse? {
            if (o == null) return null
            val title = o.optString("title")
            val body = o.optString("body")
            if (title.isBlank() && body.isBlank()) return null
            return ProactiveCoachPulse(
                id = o.optString("id"),
                slot = o.optString("slot", "morning_focus"),
                trendCode = o.optString("trend_code", "TREN_MODERAT_TERKENDALI"),
                trendBadge = o.optString("trend_badge", "Stabil Moderat"),
                readinessIndex = o.optInt("readiness_index", 75),
                metricDate = o.optString("metric_date"),
                title = title,
                body = body,
                focusWindow = o.optString("focus_window", "08:00–11:00 WIB"),
                recommendedPrompt = o.optString(
                    "recommended_chat_prompt",
                    "Susun urutan prioritas fokus kerjaku pagi ini (08:00-11:30 WIB) berdasarkan tren kesiapan fisik dan topik proyek aktifku."
                )
            )
        }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var activeWs: WebSocket? = null

    fun sweepOldSharedCache() {
        val dir = File(context.cacheDir, "synapse_intake")
        if (!dir.exists()) return
        val cutoff = System.currentTimeMillis() - 24L * 3600L * 1000L
        dir.listFiles()?.forEach { f -> if (f.lastModified() < cutoff) runCatching { f.delete() } }
    }

    fun closeBackgroundSocketGracefully() {
        activeWs?.close(1000, "App backgrounded")
        activeWs = null
    }

    private fun sha256Hex(raw: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun hmacV2Hex(
        secret: String,
        method: String,
        pathWithQuery: String,
        ts: Long,
        nonce: String,
        rawBody: String
    ): String {
        val bodyHash = sha256Hex(rawBody)
        val canonical = "v2\n${method.uppercase()}\n$pathWithQuery\n$ts\n$nonce\n$bodyHash"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun extractPathWithQuery(urlStr: String): String {
        return try {
            val u = java.net.URI(urlStr)
            val path = if (u.rawPath.isNullOrEmpty()) "/" else u.rawPath
            if (u.rawQuery.isNullOrEmpty()) path else "$path?${u.rawQuery}"
        } catch (_: Exception) {
            "/"
        }
    }

    private suspend fun Call.awaitCancellable(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    private suspend fun executeAuthedCallAsync(url: String, secret: String, method: String, rawBody: String?): Response {
        val media = "application/json; charset=utf-8".toMediaType()
        val upperMethod = method.uppercase()
        val signedBody = if (upperMethod == "POST") (rawBody ?: "{}") else ""
        val pathWithQuery = extractPathWithQuery(url)
        val ts = System.currentTimeMillis()
        val nonce = java.util.UUID.randomUUID().toString().replace("-", "")
        val sig = hmacV2Hex(secret, upperMethod, pathWithQuery, ts, nonce, signedBody)
        val reqBuilder = Request.Builder().url(url)
            .header("X-Nexus-Timestamp", ts.toString())
            .header("X-Nexus-Nonce", nonce)
            .header("X-Nexus-Signature", sig)
        if (upperMethod == "POST") {
            reqBuilder.post(signedBody.toRequestBody(media))
        } else {
            reqBuilder.get()
        }
        // WO-7.1: Fail-closed — never fall back to sending raw DEVICE_HMAC_SECRET as Bearer token
        return http.newCall(reqBuilder.build()).awaitCancellable()
    }

    private suspend fun fetchSingleUseWsTicket(cleanBase: String, secret: String): String? {
        return try {
            val resp = executeAuthedCallAsync("$cleanBase/v1/ws-ticket", secret, "POST", "{}")
            resp.use {
                if (!it.isSuccessful) return null
                val bodyTxt = it.body?.string().orEmpty()
                val json = JSONObject(bodyTxt)
                json.optString("ticket").takeIf { t -> t.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Downloads an R2 Vault Document / PDF directly into MediaStore.Downloads/NexusSynapse in 1 tap. */
    suspend fun downloadR2VaultFileToDownloads(
        baseUrl: String,
        secret: String,
        r2Key: String,
        signedDownloadUrl: String = "",
        suggestedFileName: String = ""
    ): Result<Pair<String, Uri>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val targetUrl = when {
                r2Key.isNotBlank() -> "$cleanBase/v1/vault/file?key=${URLEncoder.encode(r2Key, "UTF-8")}"
                signedDownloadUrl.startsWith("http") -> signedDownloadUrl
                else -> error("Kunci berkas R2 tidak ditemukan.")
            }

            val resp = if (signedDownloadUrl.startsWith("http") && r2Key.isBlank()) {
                http.newCall(Request.Builder().url(signedDownloadUrl).get().build()).awaitCancellable()
            } else {
                val r = executeAuthedCallAsync(targetUrl, secret, "GET", null)
                if (!r.isSuccessful && signedDownloadUrl.startsWith("http")) {
                    r.close()
                    http.newCall(Request.Builder().url(signedDownloadUrl).get().build()).awaitCancellable()
                } else r
            }

            resp.use { r ->
                if (!r.isSuccessful) error("Gagal mengunduh dari Brankas R2 (HTTP ${r.code})")
                val bytes = r.body?.bytes() ?: error("Isi dokumen R2 kosong.")
                val rawName = suggestedFileName.ifBlank { r2Key.substringAfterLast('/') }.ifBlank { "Nexus_Vault_Dokumen.pdf" }
                val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val mime = when {
                    safeName.endsWith(".pdf", true) -> "application/pdf"
                    safeName.endsWith(".png", true) -> "image/png"
                    safeName.endsWith(".zip", true) -> "application/zip"
                    else -> r.header("Content-Type") ?: "application/octet-stream"
                }

                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/NexusSynapse")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gagal menyiapkan ruang penyimpanan Unduhan.")
                resolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
                    ?: error("Gagal menulis dokumen ke Unduhan.")
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                safeName to uri
            }
        }
    }

    suspend fun fetchProactiveCoach(baseUrl: String, secret: String, refresh: Boolean = false): Result<ProactiveCoachPulse> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(secret.isNotBlank()) { "Kunci Cloud belum diatur." }
                val q = if (refresh) "?refresh=1" else ""
                executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/proactive-coach$q", secret, "GET", null).use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    val o = JSONObject(r.body?.string().orEmpty())
                    parseProactiveCoachJson(o) ?: error("Feed fokus belum tersedia.")
                }
            }
        }

    suspend fun copyAndPrepareAttachment(uri: Uri, baseUrl: String, secret: String): SynapseAttachment = withContext(Dispatchers.IO) {
        val ioScope = this
        sweepOldSharedCache()
        val cr = context.contentResolver
        val mime = cr.getType(uri) ?: "application/octet-stream"
        var name = "lampiran_${UUID.randomUUID().toString().take(6)}"
        var declaredSize = -1L
        cr.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0) name = c.getString(nIdx) ?: name
                if (sIdx >= 0 && !c.isNull(sIdx)) declaredSize = c.getLong(sIdx)
            }
        }
        require(declaredSize <= MAX_ATTACHMENT_BYTES) { "Ukuran lampiran melebihi batas aman 10 MB." }

        val dir = File(context.cacheDir, "synapse_intake").apply { mkdirs() }
        val safeFile = File(dir, "${System.currentTimeMillis()}_${name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
        var totalRead = 0
        try {
            cr.openInputStream(uri)?.use { input ->
                safeFile.outputStream().use { out ->
                    val buf = ByteArray(8192)
                    while (true) {
                        ioScope.ensureActive()
                        val r = input.read(buf)
                        if (r == -1) break
                        totalRead += r
                        if (totalRead > MAX_ATTACHMENT_BYTES) {
                            throw IllegalArgumentException("Ukuran lampiran melebihi batas aman 10 MB.")
                        }
                        out.write(buf, 0, r)
                    }
                }
            }
        } catch (e: Throwable) {
            runCatching { safeFile.delete() }
            throw e
        }

        val bytes = safeFile.readBytes()
        val extracted = SynapseDocumentExtractor.extractFromBytes(name, mime, bytes)
        if (!extracted.needsBinaryUpload && extracted.extractedText.isNotBlank()) {
            return@withContext SynapseAttachment(
                displayName = extracted.displayName,
                inlineText = extracted.extractedText,
                r2Key = null,
                fileTypeBadge = extracted.badge,
                sizeBytes = extracted.sizeBytes,
                isTruncated = extracted.isTruncated
            )
        }
        if (secret.isBlank()) {
            return@withContext SynapseAttachment(
                displayName = extracted.displayName,
                inlineText = extracted.extractedText.ifBlank { "[Berkas ${extracted.displayName} (${SynapseDocumentExtractor.formatSizeHuman(extracted.sizeBytes)})]" },
                r2Key = null,
                fileTypeBadge = extracted.badge,
                sizeBytes = extracted.sizeBytes,
                isTruncated = extracted.isTruncated
            )
        }

        ioScope.ensureActive()
        val cleanBase = baseUrl.trim().trimEnd('/')
        val uploadMime = extracted.safePresignMime
        val preBody = JSONObject().apply {
            put("fileName", extracted.displayName)
            put("mimeType", uploadMime)
            put("sizeBytes", bytes.size)
        }.toString()

        val preObj = executeAuthedCallAsync("$cleanBase/v1/presign-upload", secret, "POST", preBody).use { r ->
            runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
        }
        val uploadUrl = preObj?.optString("uploadUrl").orEmpty()
        val r2Key = preObj?.optString("r2Key").orEmpty()
        if (uploadUrl.isNotBlank() && r2Key.isNotBlank()) {
            val putReq = Request.Builder().url(uploadUrl).put(bytes.toRequestBody(uploadMime.toMediaType())).build()
            val ok = http.newCall(putReq).awaitCancellable().use { it.isSuccessful }
            if (ok) {
                return@withContext SynapseAttachment(
                    displayName = extracted.displayName,
                    inlineText = extracted.extractedText.ifBlank { null },
                    r2Key = r2Key,
                    fileTypeBadge = extracted.badge,
                    sizeBytes = extracted.sizeBytes,
                    isTruncated = extracted.isTruncated
                )
            }
        }
        SynapseAttachment(
            displayName = extracted.displayName,
            inlineText = extracted.extractedText.ifBlank { "[Lampiran ${extracted.displayName} (${SynapseDocumentExtractor.formatSizeHuman(extracted.sizeBytes)})]" },
            r2Key = null,
            fileTypeBadge = extracted.badge,
            sizeBytes = extracted.sizeBytes,
            isTruncated = extracted.isTruncated
        )
    }

    suspend fun streamOrAsk3Cortex(
        baseUrl: String,
        secret: String,
        question: String,
        model: String,
        gemSystemHint: String,
        history: List<Pair<Boolean, String>>,
        incognito: Boolean,
        requestPdfR2: Boolean,
        r2Key: String?,
        modality: String,
        sttAlternatives: List<String> = emptyList(),
        clientLinkPreviews: JSONArray? = null,
        onStreamDelta: (String) -> Unit,
        onStreamSentence: ((String, Int) -> Unit)? = null
    ): SynapseAskResult = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val safeModel = sanitizeClientModelId(model)
        val allowCode = SynapseAiCleaner.userAskedForCodeOrJson(question)
        val finalPrompt = if (gemSystemHint.isNotBlank()) "[$gemSystemHint]\n$question" else question
        val targetSurface = if (incognito) "incognito_zero_pii" else "nexus_synapse"

        val histArr = JSONArray()
        history.takeLast(10).forEach { (isUser, txt) ->
            if (txt.isNotBlank()) {
                histArr.put(JSONObject().apply {
                    put("role", if (isUser) "user" else "assistant")
                    put("content", SynapseAiCleaner.cleanOutput(txt, false, false))
                })
            }
        }

        if (safeModel == "council" || requestPdfR2) {
            val body = JSONObject().apply {
                put("prompt", finalPrompt)
                put("force_council", safeModel == "council")
                put("surface", targetSurface)
                if (requestPdfR2) put("requested_artifacts", JSONArray().put("PDF"))
                if (!r2Key.isNullOrBlank()) put("r2_source_key", r2Key)
            }.toString()
            executeAuthedCallAsync("$cleanBase/v1/nexus-stream", secret, "POST", body).use { resp ->
                val lines = resp.body?.string().orEmpty().lines()
                var finalCard: JSONObject? = null
                for (l in lines) {
                    val o = runCatching { JSONObject(l) }.getOrNull() ?: continue
                    if (o.optString("phase") == "FINAL_CARD") finalCard = o
                }
                if (finalCard == null) {
                    return@withContext SynapseAskResult("Gagal memuat Sidang 3-Cortex (HTTP ${resp.code}).", "Sidang 3-Cortex")
                }
                val surf = finalCard.optJSONObject("surface")
                val head = surf?.optString("headline").orEmpty()
                val arr = surf?.optJSONArray("bullets") ?: JSONArray()
                val bul = (0 until arr.length()).joinToString("\n") { "- " + arr.optString(it) }
                val deepMd = extractFirstDeepAccordionMarkdown(finalCard.optJSONArray("deep_layers"))
                val leadRaw = finalCard.optString("lead_model", "").trim().takeIf { it.isNotBlank() && it != "null" }
                val criticRaw = finalCard.optString("critic_model", "").trim().takeIf { it.isNotBlank() && it != "null" }
                val councilLabel = when {
                    leadRaw != null && criticRaw != null -> "Sidang ${friendlyModel(leadRaw)} × ${friendlyModel(criticRaw)}"
                    leadRaw != null -> "Sidang ${friendlyModel(leadRaw)}"
                    criticRaw != null -> "Sidang ${friendlyModel(criticRaw)}"
                    else -> "Sidang 3-Cortex"
                }
                val lat = finalCard.optLong("latency_ms", 0L).let { if (it > 0) " · ${it} ms" else "" }
                val memBadge = if (incognito) "" else formatMemoryBadge(finalCard.optBoolean("memory_saved", false), finalCard.optJSONArray("memory_ops"))
                val artArrStr = finalCard.optJSONArray("artifacts")?.toString().orEmpty()
                val combined = listOf(head, bul, deepMd).filter { it.isNotBlank() }.joinToString("\n\n")
                return@withContext SynapseAskResult(
                    answer = SynapseAiCleaner.cleanOutput(combined, allowCode, false),
                    meta = "$councilLabel$lat",
                    memoryBadge = memBadge,
                    artifactsJson = artArrStr
                )
            }
        }

        if (!incognito && r2Key.isNullOrBlank()) {
            val wsAttempt = runCatching {
                streamViaWebSocket(cleanBase, secret, finalPrompt, safeModel, modality, targetSurface, histArr, sttAlternatives, clientLinkPreviews, allowCode, onStreamDelta, onStreamSentence)
            }.getOrNull()
            if (wsAttempt != null && wsAttempt.answer.isNotBlank()) return@withContext wsAttempt

            val ndjsonAttempt = runCatching {
                streamViaHttpNdjson(cleanBase, secret, finalPrompt, safeModel, modality, targetSurface, histArr, sttAlternatives, clientLinkPreviews, allowCode, onStreamDelta, onStreamSentence)
            }.getOrNull()
            if (ndjsonAttempt != null && ndjsonAttempt.answer.isNotBlank()) return@withContext ndjsonAttempt
        }

        val body = JSONObject().apply {
            put("prompt", finalPrompt)
            put("question", finalPrompt)
            put("raw_question", finalPrompt)
            put("preferred_model", safeModel)
            put("history", histArr)
            put("unhinged", true)
            put("source", modality)
            put("surface", targetSurface)
            if (sttAlternatives.isNotEmpty()) {
                val altArr = JSONArray()
                sttAlternatives.take(5).forEach { altArr.put(it) }
                put("stt_alternatives", altArr)
            }
            if (clientLinkPreviews != null && clientLinkPreviews.length() > 0) {
                put("client_link_previews", clientLinkPreviews)
            }
            if (!r2Key.isNullOrBlank()) put("r2_key", r2Key)
        }.toString()

        executeAuthedCallAsync("$cleanBase/v1/biolab-chat", secret, "POST", body).use { resp ->
            val rawTxt = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(rawTxt) }.getOrNull()
            if (resp.isSuccessful && obj != null && obj.optString("answer").isNotBlank()) {
                val ans = SynapseAiCleaner.cleanOutput(obj.optString("answer"), allowCode, false)
                val lead = friendlyModel(obj.optString("lead_model", safeModel))
                val cache = if (obj.optInt("cached_tokens", 0) > 0) " · Cache Hit" else ""
                val lat = obj.optLong("latency_ms", 0L).let { if (it > 0) " · ${it} ms" else "" }
                val memBadge = if (incognito) "" else formatMemoryBadge(obj.optBoolean("memory_saved", false), obj.optJSONArray("memory_ops"))
                val vb = obj.optJSONArray("visual_blocks")?.toString().orEmpty()
                val aa = obj.optJSONArray("android_actions")?.toString().orEmpty()
                val lr = obj.optJSONArray("links_read")?.toString().orEmpty()
                return@withContext SynapseAskResult(ans, lead + cache + lat, memBadge, vb, "", aa, lr)
            }

            if (resp.code == 401 || resp.code == 404) {
                val bioBody = JSONObject().apply {
                    put("action", "askAi")
                    put("args", JSONObject().apply {
                        put("question", finalPrompt)
                        put("history", histArr)
                        put("modelId", safeModel)
                        put("unhinged", true)
                    })
                }.toString()
                val bioReq = Request.Builder()
                    .url("https://gayuh-biolab.pages.dev/actions")
                    .header("X-Biolab-Token", secret)
                    .post(bioBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                val bioTry = runCatching {
                    http.newCall(bioReq).awaitCancellable().use { br ->
                        val bo = JSONObject(br.body?.string().orEmpty())
                        val ba = bo.optString("answer").ifBlank { bo.optString("message") }
                        if (br.isSuccessful && ba.isNotBlank()) {
                            SynapseAskResult(SynapseAiCleaner.cleanOutput(ba, allowCode, false), friendlyModel(bo.optString("modelId", safeModel)))
                        } else null
                    }
                }.getOrNull()
                if (bioTry != null) return@withContext bioTry
            }

            return@withContext SynapseAskResult(
                answer = "Gangguan koneksi (HTTP ${resp.code}): ${obj?.optString("error") ?: rawTxt.take(120)}",
                meta = "Info"
            )
        }
    }

    private suspend fun streamViaHttpNdjson(
        cleanBase: String,
        secret: String,
        prompt: String,
        model: String,
        modality: String,
        surface: String,
        histArr: JSONArray,
        sttAlternatives: List<String>,
        clientLinkPreviews: JSONArray?,
        allowCode: Boolean,
        onStreamDelta: (String) -> Unit,
        onStreamSentence: ((String, Int) -> Unit)?
    ): SynapseAskResult? {
        val streamBody = JSONObject().apply {
            put("prompt", prompt)
            put("question", prompt)
            put("preferred_model", model)
            put("source", modality)
            put("surface", surface)
            put("history", histArr)
            if (sttAlternatives.isNotEmpty()) {
                val altArr = JSONArray()
                sttAlternatives.take(5).forEach { altArr.put(it) }
                put("stt_alternatives", altArr)
            }
            if (clientLinkPreviews != null && clientLinkPreviews.length() > 0) {
                put("client_link_previews", clientLinkPreviews)
            }
            put("unhinged", true)
        }.toString()

        executeAuthedCallAsync("$cleanBase/v1/chat-stream", secret, "POST", streamBody).use { resp ->
            if (!resp.isSuccessful) return null
            val src = resp.body?.source() ?: return null
            val rawBuf = StringBuilder()
            var nonShrinkingDisplay = ""
            var streamedSentences = 0
            var doneObj: JSONObject? = null

            while (!src.exhausted()) {
                val rawLine = src.readUtf8Line()?.trim() ?: break
                val jsonLine = if (rawLine.startsWith("data:")) rawLine.removePrefix("data:").trim() else rawLine
                if (!jsonLine.startsWith("{")) continue
                val f = runCatching { JSONObject(jsonLine) }.getOrNull() ?: continue
                when (f.optString("type")) {
                    "TOKEN_DELTA" -> {
                        rawBuf.append(f.optString("delta"))
                        val clean = SynapseAiCleaner.cleanOutput(rawBuf.toString(), allowCode, true)
                        if (clean.length >= nonShrinkingDisplay.length) {
                            nonShrinkingDisplay = clean
                            onStreamDelta(nonShrinkingDisplay)
                        }
                    }
                    "TTS_SENTENCE" -> {
                        val s = f.optString("sentence").ifBlank { f.optString("text") }.trim()
                        val idx = f.optInt("index", streamedSentences)
                        if (s.isNotBlank() && onStreamSentence != null) {
                            streamedSentences++
                            onStreamSentence(s, idx)
                        }
                    }
                    "DONE", "TURN_DONE" -> {
                        doneObj = f
                        break
                    }
                    "ERROR" -> return null
                }
            }

            val finalObj = doneObj ?: return null
            val ans = SynapseAiCleaner.cleanOutput(finalObj.optString("answer").ifBlank { rawBuf.toString() }, allowCode, false)
            if (ans.isBlank()) return null
            val lead = friendlyModel(finalObj.optString("lead_model", model))
            val cache = if (finalObj.optInt("cached_tokens", 0) > 0) " · Cache Hit" else ""
            val lat = finalObj.optLong("latency_ms", 0L).let { if (it > 0) " · ${it} ms" else "" }
            val memBadge = if (surface == "incognito_zero_pii") "" else formatMemoryBadge(finalObj.optBoolean("memory_saved", false), finalObj.optJSONArray("memory_ops"))
            val vb = finalObj.optJSONArray("visual_blocks")?.toString().orEmpty()
            val aa = finalObj.optJSONArray("android_actions")?.toString().orEmpty()
            val lr = finalObj.optJSONArray("links_read")?.toString().orEmpty()
            return SynapseAskResult(
                answer = ans,
                meta = lead + cache + lat,
                memoryBadge = memBadge,
                visualBlocksJson = vb,
                androidActionsJson = aa,
                linksReadJson = lr,
                streamedSentencesCount = streamedSentences
            )
        }
    }

    private suspend fun streamViaWebSocket(
        cleanBase: String,
        secret: String,
        prompt: String,
        model: String,
        modality: String,
        surface: String,
        histArr: JSONArray,
        sttAlternatives: List<String>,
        clientLinkPreviews: JSONArray?,
        allowCode: Boolean,
        onStreamDelta: (String) -> Unit,
        onStreamSentence: ((String, Int) -> Unit)?
    ): SynapseAskResult? {
        val ticket = fetchSingleUseWsTicket(cleanBase, secret) ?: return null
        val encTicket = URLEncoder.encode(ticket, "UTF-8")
        return suspendCancellableCoroutine { cont ->
        val ts = System.currentTimeMillis()
        val wsUrl = cleanBase.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/v1/biolab-live?ticket=$encTicket"
        val turnId = "nx_" + ts
        val rawBuf = StringBuilder()
        var nonShrinkingDisplay = ""
        var streamedSentences = 0
        var finished = false

        val ws = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeWs = webSocket
                webSocket.send(JSONObject().apply {
                    put("type", "ASK")
                    put("turn_id", turnId)
                    put("question", prompt)
                    put("preferred_model", model)
                    put("source", modality)
                    put("surface", surface)
                    put("history", histArr)
                    if (sttAlternatives.isNotEmpty()) {
                        val altArr = JSONArray()
                        sttAlternatives.take(5).forEach { altArr.put(it) }
                        put("stt_alternatives", altArr)
                    }
                    if (clientLinkPreviews != null && clientLinkPreviews.length() > 0) {
                        put("client_link_previews", clientLinkPreviews)
                    }
                    put("unhinged", true)
                }.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val f = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (f.optString("turn_id") != turnId) return
                when (f.optString("type")) {
                    "TOKEN_DELTA" -> {
                        rawBuf.append(f.optString("delta"))
                        val clean = SynapseAiCleaner.cleanOutput(rawBuf.toString(), allowCode, true)
                        if (clean.length >= nonShrinkingDisplay.length) {
                            nonShrinkingDisplay = clean
                            onStreamDelta(nonShrinkingDisplay)
                        }
                    }
                    "TTS_SENTENCE" -> {
                        val s = f.optString("sentence").ifBlank { f.optString("text") }.trim()
                        val idx = f.optInt("index", streamedSentences)
                        if (s.isNotBlank() && onStreamSentence != null) {
                            streamedSentences++
                            onStreamSentence(s, idx)
                        }
                    }
                    "TURN_DONE" -> if (!finished) {
                        finished = true
                        val ans = SynapseAiCleaner.cleanOutput(f.optString("answer").ifBlank { rawBuf.toString() }, allowCode, false)
                        val lead = friendlyModel(f.optString("lead_model", model))
                        val cache = if (f.optInt("cached_tokens", 0) > 0) " · Cache Hit" else ""
                        val lat = f.optLong("latency_ms", 0L).let { if (it > 0) " · ${it} ms" else "" }
                        val memBadge = if (surface == "incognito_zero_pii") "" else formatMemoryBadge(f.optBoolean("memory_saved", false), f.optJSONArray("memory_ops"))
                        val vb = f.optJSONArray("visual_blocks")?.toString().orEmpty()
                        val aa = f.optJSONArray("android_actions")?.toString().orEmpty()
                        val lr = f.optJSONArray("links_read")?.toString().orEmpty()
                        webSocket.close(1000, "done")
                        if (activeWs === webSocket) activeWs = null
                        if (cont.isActive) {
                            cont.resume(
                                SynapseAskResult(
                                    answer = ans,
                                    meta = lead + cache + lat,
                                    memoryBadge = memBadge,
                                    visualBlocksJson = vb,
                                    androidActionsJson = aa,
                                    linksReadJson = lr,
                                    streamedSentencesCount = streamedSentences
                                )
                            )
                        }
                    }
                    "ERROR" -> if (!finished) {
                        finished = true
                        webSocket.close(1000, "err")
                        if (activeWs === webSocket) activeWs = null
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeWs === webSocket) activeWs = null
                if (!finished) {
                    finished = true
                    if (cont.isActive) cont.resume(null)
                }
            }
        })
        cont.invokeOnCancellation {
            if (activeWs === ws) activeWs = null
            ws.close(1000, "cancelled")
        }
        }
    }

    private fun parseVaultVectorArray(arr: JSONArray?): List<VaultVectorItem> {
        if (arr == null) return emptyList()
        val list = mutableListOf<VaultVectorItem>()
        for (i in 0 until arr.length()) {
            val vo = arr.optJSONObject(i) ?: continue
            val sum = vo.optString("distilled_summary")
            if (sum.isBlank()) continue
            val r2Key = vo.optString("r2_source_key")
            val arts = parseArtifactsJsonArray(vo.optJSONArray("deliverable_manifest")).toMutableList()
            if (arts.isEmpty() && r2Key.isNotBlank()) {
                arts.add(
                    SynapseR2Artifact(
                        kind = "R2_FILE",
                        fileName = r2Key.substringAfterLast('/'),
                        mimeType = if (r2Key.endsWith(".pdf", true)) "application/pdf" else "application/octet-stream",
                        r2Key = r2Key,
                        downloadUrl = "",
                        sizeKb = 1
                    )
                )
            }
            list.add(
                VaultVectorItem(
                    id = vo.optString("id"),
                    category = vo.optString("category", "NOTE"),
                    title = vo.optString("title", "Memori Vektor"),
                    summary = sum,
                    r2Key = r2Key,
                    artifacts = arts
                )
            )
        }
        return list
    }

    suspend fun fetchVaultSnapshot(baseUrl: String, secret: String): Result<VaultSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            require(secret.isNotBlank()) { "Masukkan kunci akses Cloud terlebih dahulu." }
            executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "GET", null).use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}: periksa kunci akses Cloud.")
                val o = JSONObject(r.body?.string().orEmpty())
                val wt = o.optJSONObject("wallet_telemetry")
                val ant = wt?.optDouble("anthropic_remaining_usd", 5.0) ?: 5.0
                val oai = wt?.optDouble("openai_remaining_usd", 5.0) ?: 5.0
                val hit = wt?.optInt("overall_cache_hit_pct", 0) ?: 0

                val hArr = o.optJSONArray("habits") ?: JSONArray()
                val habits = mutableListOf<VaultHabitItem>()
                for (i in 0 until hArr.length()) {
                    val ho = hArr.optJSONObject(i) ?: continue
                    val rawStmt = ho.optString("rule_statement")
                    if (rawStmt.isBlank()) continue
                    val m = HABIT_META_RE.matchEntire(rawStmt.trim())
                    val pinned = m?.groupValues?.getOrNull(1)?.isNotBlank() == true || rawStmt.contains("[PINNED]", true)
                    val topic = m?.groupValues?.getOrNull(2).orEmpty()
                    val ver = m?.groupValues?.getOrNull(3)?.toIntOrNull() ?: 1
                    val clean = m?.groupValues?.getOrNull(4)?.trim().takeUnless { it.isNullOrBlank() } ?: rawStmt
                    habits.add(
                        VaultHabitItem(
                            id = ho.optString("id"),
                            domainScope = ho.optString("domain_scope", "GLOBAL"),
                            rawStatement = rawStmt,
                            cleanFact = clean,
                            topicKey = topic,
                            version = ver,
                            pinned = pinned,
                            confidence = ho.optDouble("confidence", 0.95)
                        )
                    )
                }

                val allVecs = parseVaultVectorArray(o.optJSONArray("vault_items"))
                val epExplicit = parseVaultVectorArray(o.optJSONArray("episodic_vault_items"))
                val bioExplicit = parseVaultVectorArray(o.optJSONArray("biolab_daily_vectors"))

                val episodic = if (epExplicit.isNotEmpty()) epExplicit else allVecs.filter { it.category != "BIOLAB_REPORT" }
                val biolabDaily = if (bioExplicit.isNotEmpty()) bioExplicit else allVecs.filter { it.category == "BIOLAB_REPORT" }
                val bioDaysCount = o.optInt("biolab_vectorized_days", biolabDaily.size).coerceAtLeast(biolabDaily.size)
                val coach = parseProactiveCoachJson(o.optJSONObject("proactive_coach_latest"))

                val summary = "Anthropic: US$%.2f · OpenAI: US$%.2f · Cache Hit: %d%%\n%d Profil Kanon · %d Episodik · %d Hari Kesehatan Vektor"
                    .format(Locale.US, ant, oai, hit, habits.size, episodic.size, bioDaysCount)

                VaultSnapshot(
                    summaryLine = summary,
                    habits = habits,
                    episodicVectors = episodic,
                    biolabDailyVectors = biolabDaily,
                    biolabVectorizedDays = bioDaysCount,
                    proactiveCoach = coach
                )
            }
        }
    }

    suspend fun fetchVaultSummary(baseUrl: String, secret: String): String {
        return fetchVaultSnapshot(baseUrl, secret).fold(
            onSuccess = { it.summaryLine },
            onFailure = { "Gagal memuat vault: ${it.message}" }
        )
    }

    suspend fun addOrPinHabit(baseUrl: String, secret: String, domainScope: String, statement: String, pinned: Boolean = true): Boolean =
        withContext(Dispatchers.IO) {
            if (secret.isBlank() || statement.isBlank()) return@withContext false
            val clean = statement.trim().take(280)
            val body = JSONObject().apply {
                put("action", "ADD_HABIT")
                put("domain_scope", domainScope)
                put("rule_statement", if (pinned) "[PINNED] $clean" else clean)
            }.toString()
            runCatching {
                executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "POST", body).use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun togglePinHabit(baseUrl: String, secret: String, id: String, pinned: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val body = JSONObject().apply {
                put("action", "TOGGLE_PIN_HABIT")
                put("id", id)
                put("pinned", pinned)
            }.toString()
            runCatching {
                executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "POST", body).use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun editOrArchiveHabit(
        baseUrl: String,
        secret: String,
        item: VaultHabitItem,
        newCleanFact: String? = null,
        newScope: String? = null,
        active: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("action", "EDIT_HABIT")
            put("id", item.id)
            put("active", active)
            if (newScope != null) put("domain_scope", newScope)
            if (newCleanFact != null) {
                val nextVer = item.version + 1
                val pinPrefix = if (item.pinned) "[PINNED] " else ""
                val topicPrefix = if (item.topicKey.isNotBlank()) "[topik:${item.topicKey}] " else ""
                put("rule_statement", "${pinPrefix}${topicPrefix}[v$nextVer] ${newCleanFact.trim()}")
            }
        }.toString()
        runCatching {
            executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "POST", body).use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun editOrArchiveVaultItem(
        baseUrl: String,
        secret: String,
        id: String,
        title: String? = null,
        summary: String? = null,
        isActive: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("action", "EDIT_VAULT_ITEM")
            put("id", id)
            put("is_active", isActive)
            if (title != null) put("title", title.trim())
            if (summary != null) put("distilled_summary", summary.trim())
        }.toString()
        runCatching {
            executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "POST", body).use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun fetchWikiGraph(baseUrl: String, secret: String): Result<WikiGraphPayloadUi> = withContext(Dispatchers.IO) {
        runCatching {
            require(secret.isNotBlank()) { "Masukkan kunci akses Cloud terlebih dahulu." }
            executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/wiki-graph", secret, "GET", null).use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}: gagal memuat Peta Konstelasi Ilmu.")
                val o = JSONObject(r.body?.string().orEmpty())
                SynapseWikiGraphParser.parseGraphJson(o)
            }
        }
    }

    suspend fun compileWikiTopic(baseUrl: String, secret: String, topic: String, notes: String): Result<WikiGraphPayloadUi> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject().apply {
                    put("action", "COMPILE_TOPIC")
                    put("topic", topic.trim())
                    if (notes.isNotBlank()) put("notes", notes.trim())
                }.toString()
                executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/wiki-graph", secret, "POST", body).use { r ->
                    val o = JSONObject(r.body?.string().orEmpty())
                    if (!r.isSuccessful || !o.optBoolean("ok", false)) {
                        error(o.optString("error").ifBlank { "Gagal mengompilasi halaman Wiki (HTTP ${r.code})" })
                    }
                    val gObj = o.optJSONObject("graph") ?: error("Grafik konstelasi kosong.")
                    SynapseWikiGraphParser.parseGraphJson(gObj)
                }
            }
        }

    suspend fun saveWikiMarkdown(baseUrl: String, secret: String, node: WikiGraphNodeUi, newMarkdown: String): Result<WikiGraphPayloadUi> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject().apply {
                    put("action", "SAVE_MARKDOWN")
                    if (!node.vaultId.isNullOrBlank()) put("vault_id", node.vaultId)
                    put("title", node.title)
                    put("cluster", node.cluster)
                    put("markdown", newMarkdown)
                }.toString()
                executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/wiki-graph", secret, "POST", body).use { r ->
                    val o = JSONObject(r.body?.string().orEmpty())
                    if (!r.isSuccessful || !o.optBoolean("ok", false)) {
                        error(o.optString("error").ifBlank { "Gagal menyimpan Markdown Wiki (HTTP ${r.code})" })
                    }
                    val gObj = o.optJSONObject("graph") ?: error("Grafik konstelasi kosong.")
                    SynapseWikiGraphParser.parseGraphJson(gObj)
                }
            }
        }

    suspend fun consolidateVault(baseUrl: String, secret: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject().apply { put("action", "CONSOLIDATE_MEMORY_VAULT") }.toString()
        runCatching {
            executeAuthedCallAsync("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "POST", body).use { r ->
                val o = JSONObject(r.body?.string().orEmpty())
                val dh = o.optInt("deduplicated_habits", 0)
                val dv = o.optInt("deduplicated_vectors", 0)
                val rem = o.optInt("remaining_active_habits", 0)
                "Konsolidasi selesai: $dh duplikat kanon & $dv vektor dibersihkan ($rem memori aktif)."
            }
        }.getOrElse { "Gagal konsolidasi: ${it.message}" }
    }
}

internal fun extractFirstDeepAccordionMarkdown(layers: JSONArray?): String {
    if (layers == null) return ""
    for (i in 0 until layers.length()) {
        val lo = layers.optJSONObject(i)
        if (lo?.optString("type") == "DEEP_ACCORDION") {
            return lo.optString("markdown")
        }
    }
    return ""
}

internal const val PRODUCTION_NEXUS_URL = "https://tricore-nexus.pages.dev"

internal fun normalizeProductionNexusUrl(raw: String?): String {
    val cleaned = raw?.trim()?.trimEnd('/').orEmpty()
    if (cleaned.isBlank()) return PRODUCTION_NEXUS_URL
    return try {
        val uri = java.net.URI(cleaned)
        val host = uri.host?.lowercase().orEmpty()
        if (host.endsWith(".tricore-nexus.pages.dev") && host != "tricore-nexus.pages.dev") {
            PRODUCTION_NEXUS_URL
        } else {
            cleaned
        }
    } catch (_: Exception) {
        PRODUCTION_NEXUS_URL
    }
}

package id.gayuh.nexus.synapse

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    val r2Key: String?
)

@Immutable
data class SynapseAskResult(
    val answer: String,
    val meta: String,
    val memoryBadge: String = "",
    val visualBlocksJson: String = ""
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
    val summary: String
)

@Immutable
data class VaultSnapshot(
    val summaryLine: String,
    val habits: List<VaultHabitItem>,
    val vectors: List<VaultVectorItem>
)

class SynapseMainLooperVoice(
    private val context: Context,
    private val onPartialCaption: (String) -> Unit,
    private val onFinalSpoken: (String) -> Unit,
    private val onStateChanged: (String) -> Unit
) : TextToSpeech.OnInitListener {
    private val appCtx = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = TextToSpeech(appCtx, this)
    private var receiverRegistered = false
    private var lastListenTriggerElapsed = 0L

    var continuousHandsFree: Boolean = true
    var isPausedHold: Boolean = false

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                stopAll()
            }
        }
        .build()

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                stopAll()
            }
        }
    }

    init {
        runCatching {
            appCtx.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            receiverRegistered = true
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("id", "ID")
            tts?.setSpeechRate(1.04f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post { onStateChanged("SPEAKING") }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
                        onStateChanged("IDLE")
                        if (utteranceId == "synapse_live_utt" && continuousHandsFree && !isPausedHold) {
                            mainHandler.postDelayed({ if (!isPausedHold) startListening() }, 360L)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
                        onStateChanged("IDLE")
                    }
                }
            })
        }
    }

    fun startListening() {
        mainHandler.post {
            val now = SystemClock.elapsedRealtime()
            if (now - lastListenTriggerElapsed < 220L) return@post
            lastListenTriggerElapsed = now

            isPausedHold = false
            tts?.stop()
            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { recognizer?.destroy() }
            recognizer = null

            if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                onStateChanged("IDLE")
                return@post
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(appCtx)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { onStateChanged("LISTENING") }
                override fun onBeginningOfSpeech() { onStateChanged("LISTENING") }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { onStateChanged("THINKING") }
                override fun onError(error: Int) { onStateChanged("IDLE") }
                override fun onPartialResults(partialResults: Bundle?) {
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (p.isNotBlank()) onPartialCaption(p)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                    if (spoken.isNotEmpty()) {
                        onStateChanged("THINKING")
                        onFinalSpoken(spoken)
                    } else {
                        onStateChanged("IDLE")
                    }
                }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            sr.startListening(intent)
        }
    }

    fun speak(rawText: String, isLiveSession: Boolean) {
        val clean = SynapseAiCleaner.cleanForSpeech(rawText)
        if (clean.isEmpty()) return
        mainHandler.post {
            runCatching { audioManager.requestAudioFocus(focusRequest) }
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, if (isLiveSession) "synapse_live_utt" else "synapse_msg_utt")
        }
    }

    fun stopAll() {
        mainHandler.post {
            isPausedHold = true
            mainHandler.removeCallbacksAndMessages(null)
            tts?.stop()
            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
            runCatching { recognizer?.cancel() }
            onStateChanged("IDLE")
        }
    }

    fun shutdown() {
        mainHandler.post {
            mainHandler.removeCallbacksAndMessages(null)
            if (receiverRegistered) {
                runCatching { appCtx.unregisterReceiver(noisyReceiver) }
                receiverRegistered = false
            }
            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
            runCatching { recognizer?.destroy() }
            recognizer = null
            runCatching { tts?.stop(); tts?.shutdown() }
            tts = null
        }
    }
}

/** Non-blocking per-thread encrypted persistence on Dispatchers.IO with automatic v1.0 migration. */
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
                                    visualBlocksJson = mo.optString("vb")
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

        // Seamless migration from v1.0 single SharedPreferences string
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
        val kept = list.take(35)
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
                th.turns.takeLast(50).forEach { m ->
                    tArr.put(JSONObject().apply {
                        put("id", m.id)
                        put("u", m.isUser)
                        put("t", m.text)
                        put("m", m.meta)
                        if (m.memoryBadge.isNotBlank()) put("mb", m.memoryBadge)
                        if (m.visualBlocksJson.isNotBlank()) put("vb", m.visualBlocksJson)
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
                page.canvas.drawText("Nexus Synapse · ${meta.ifBlank { "3-Cortex Global Vector Memory" }}", margin, y, metaPaint)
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
        private const val MAX_ATTACHMENT_BYTES = 15 * 1024 * 1024
        private val HABIT_META_RE = Regex("^(\\[PINNED]\\s*)?(?:\\[topik:([^\\]]+)]\\s*)?(?:\\[v(\\d+)]\\s*)?(.*)$", RegexOption.IGNORE_CASE)

        fun friendlyModel(id: String): String = when {
            id.contains("haiku") && id.contains("luna") -> "Micro-Council (Haiku + Luna)"
            id.contains("haiku") -> "Claude Haiku 5.5"
            id.contains("sonnet") -> "Claude Sonnet 5.5"
            id.contains("6.2-sol") -> "GPT-6.2 Sol"
            id.contains("luna") -> "GPT-6 Luna"
            id.contains("gemini") -> "Gemini 3.5 Lite"
            id.contains("llama") -> "Llama 3.3 70B"
            else -> "3-Cortex Smart"
        }

        fun formatMemoryBadge(saved: Boolean, ops: JSONArray?): String {
            if (!saved) return ""
            if (ops != null && ops.length() > 0) {
                val first = ops.optString(0)
                val vMatch = Regex(":v(\\d+)").find(first)
                val ver = vMatch?.groupValues?.getOrNull(1)
                return if (ver != null) "Tersimpan di Memori Global · v$ver" else "Tersimpan di Memori Global"
            }
            return "Tersimpan di Memori Global"
        }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(55, TimeUnit.SECONDS)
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

    private fun hmacHex(secret: String, ts: Long, rawBody: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal("$ts.$rawBody".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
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

    /** Dual-Auth Request Executor (Cancellable): tries X-Nexus-Signature HMAC first, falls back to X-Biolab-Token. */
    private suspend fun executeAuthedCallAsync(url: String, secret: String, method: String, rawBody: String?): Response {
        val media = "application/json; charset=utf-8".toMediaType()
        val ts = System.currentTimeMillis()
        val b1 = Request.Builder().url(url)
            .header("X-Nexus-Timestamp", ts.toString())
            .header("X-Nexus-Signature", hmacHex(secret, ts, rawBody.orEmpty()))
        if (method == "POST") b1.post((rawBody ?: "{}").toRequestBody(media)) else b1.get()
        val r1 = http.newCall(b1.build()).awaitCancellable()
        if (r1.code != 401 && r1.code != 403) return r1
        r1.close()

        val b2 = Request.Builder().url(url)
            .header("X-Biolab-Token", secret)
            .header("Authorization", "Bearer $secret")
        if (method == "POST") b2.post((rawBody ?: "{}").toRequestBody(media)) else b2.get()
        return http.newCall(b2.build()).awaitCancellable()
    }

    /** Immediately copies ephemeral content:// URI to internal cache on IO & supports mid-upload cancellation. */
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
        require(declaredSize <= MAX_ATTACHMENT_BYTES) { "Ukuran lampiran melebihi batas aman 15 MB." }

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
                            throw IllegalArgumentException("Ukuran lampiran melebihi batas aman 15 MB.")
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
        val isText = mime.startsWith("text/") || Regex("(?i)\\.(txt|md|json|csv|kt|py|ts|js|sql|html|css|xml|yaml|yml|log)$").containsMatchIn(name)
        if (isText && bytes.size <= 300_000) {
            return@withContext SynapseAttachment(name, bytes.toString(Charsets.UTF_8).take(14000), null)
        }
        if (secret.isBlank()) {
            return@withContext SynapseAttachment(name, "[Berkas $name (${bytes.size / 1024} KB)]", null)
        }

        ioScope.ensureActive()
        val cleanBase = baseUrl.trim().trimEnd('/')
        val preBody = JSONObject().apply {
            put("fileName", name)
            put("mimeType", mime)
            put("sizeBytes", bytes.size)
        }.toString()

        val preObj = executeAuthedCallAsync("$cleanBase/v1/presign-upload", secret, "POST", preBody).use { r ->
            runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
        }
        val uploadUrl = preObj?.optString("uploadUrl").orEmpty()
        val r2Key = preObj?.optString("r2Key").orEmpty()
        if (uploadUrl.isNotBlank() && r2Key.isNotBlank()) {
            val putReq = Request.Builder().url(uploadUrl).put(bytes.toRequestBody(mime.toMediaType())).build()
            val ok = http.newCall(putReq).awaitCancellable().use { it.isSuccessful }
            if (ok) return@withContext SynapseAttachment(name, null, r2Key)
        }
        SynapseAttachment(name, "[Lampiran $name (${bytes.size / 1024} KB)]", null)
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
        onStreamDelta: (String) -> Unit
    ): SynapseAskResult = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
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

        if (model == "council" || requestPdfR2) {
            val body = JSONObject().apply {
                put("prompt", finalPrompt)
                put("force_council", model == "council")
                put("surface", targetSurface)
                if (requestPdfR2) put("requested_artifacts", JSONArray().put("PDF"))
                if (!r2Key.isNullOrBlank()) put("r2_object_key", r2Key)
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
                val layers = finalCard.optJSONArray("deep_layers") ?: JSONArray()
                var deepMd = ""
                for (i in 0 until layers.length()) {
                    val lo = layers.optJSONObject(i)
                    if (lo?.optString("type") == "DEEP_ACCORDION") deepMd = lo.optString("markdown")
                }
                val combined = listOf(head, bul, deepMd).filter { it.isNotBlank() }.joinToString("\n\n")
                return@withContext SynapseAskResult(
                    answer = SynapseAiCleaner.cleanOutput(combined, allowCode, false),
                    meta = "Sidang Sonnet 5.5 × GPT-6.2 Sol"
                )
            }
        }

        if (!incognito && r2Key.isNullOrBlank()) {
            val wsAttempt = runCatching {
                streamViaWebSocket(cleanBase, secret, finalPrompt, model, modality, targetSurface, histArr, allowCode, onStreamDelta)
            }.getOrNull()
            if (wsAttempt != null && wsAttempt.answer.isNotBlank()) return@withContext wsAttempt
        }

        val body = JSONObject().apply {
            put("prompt", finalPrompt)
            put("question", finalPrompt)
            put("raw_question", finalPrompt)
            put("preferred_model", model)
            put("history", histArr)
            put("unhinged", true)
            put("source", modality)
            put("surface", targetSurface)
            if (!r2Key.isNullOrBlank()) put("extra_context", "R2_OBJECT_KEY=$r2Key")
        }.toString()

        executeAuthedCallAsync("$cleanBase/v1/biolab-chat", secret, "POST", body).use { resp ->
            val rawTxt = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(rawTxt) }.getOrNull()
            if (resp.isSuccessful && obj != null && obj.optString("answer").isNotBlank()) {
                val ans = SynapseAiCleaner.cleanOutput(obj.optString("answer"), allowCode, false)
                val lead = friendlyModel(obj.optString("lead_model", model))
                val cache = if (obj.optInt("cached_tokens", 0) > 0) " · Cache Hit" else ""
                val lat = obj.optLong("latency_ms", 0L).let { if (it > 0) " · ${it} ms" else "" }
                val memBadge = if (incognito) "" else formatMemoryBadge(obj.optBoolean("memory_saved", false), obj.optJSONArray("memory_ops"))
                val vb = obj.optJSONArray("visual_blocks")?.toString().orEmpty()
                return@withContext SynapseAskResult(ans, lead + cache + lat, memBadge, vb)
            }

            if (resp.code == 401 || resp.code == 404) {
                val bioBody = JSONObject().apply {
                    put("action", "askAi")
                    put("args", JSONObject().apply {
                        put("question", finalPrompt)
                        put("history", histArr)
                        put("modelId", model)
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
                            SynapseAskResult(SynapseAiCleaner.cleanOutput(ba, allowCode, false), friendlyModel(bo.optString("modelId", model)))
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

    private suspend fun streamViaWebSocket(
        cleanBase: String,
        secret: String,
        prompt: String,
        model: String,
        modality: String,
        surface: String,
        histArr: JSONArray,
        allowCode: Boolean,
        onStreamDelta: (String) -> Unit
    ): SynapseAskResult? = suspendCancellableCoroutine { cont ->
        val ts = System.currentTimeMillis()
        val sig = hmacHex(secret, ts, "")
        val encTok = URLEncoder.encode(secret, "UTF-8")
        val wsUrl = cleanBase.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/v1/biolab-live?ts=$ts&sig=$sig&token=$encTok"
        val turnId = "nx_" + ts
        val rawBuf = StringBuilder()
        var nonShrinkingDisplay = ""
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
                    "TURN_DONE" -> if (!finished) {
                        finished = true
                        val ans = SynapseAiCleaner.cleanOutput(f.optString("answer").ifBlank { rawBuf.toString() }, allowCode, false)
                        val lead = friendlyModel(f.optString("lead_model", model))
                        val cache = if (f.optInt("cached_tokens", 0) > 0) " · Cache Hit" else ""
                        val lat = f.optLong("latency_ms", 0L).let { if (it > 0) " · ${it} ms" else "" }
                        val memBadge = if (surface == "incognito_zero_pii") "" else formatMemoryBadge(f.optBoolean("memory_saved", false), f.optJSONArray("memory_ops"))
                        val vb = f.optJSONArray("visual_blocks")?.toString().orEmpty()
                        webSocket.close(1000, "done")
                        if (activeWs === webSocket) activeWs = null
                        if (cont.isActive) cont.resume(SynapseAskResult(ans, lead + cache + lat, memBadge, vb))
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

                val vArr = o.optJSONArray("vault_items") ?: JSONArray()
                val vectors = mutableListOf<VaultVectorItem>()
                for (i in 0 until vArr.length()) {
                    val vo = vArr.optJSONObject(i) ?: continue
                    val sum = vo.optString("distilled_summary")
                    if (sum.isBlank()) continue
                    vectors.add(
                        VaultVectorItem(
                            id = vo.optString("id"),
                            category = vo.optString("category", "NOTE"),
                            title = vo.optString("title", "Memori Vektor"),
                            summary = sum
                        )
                    )
                }

                val summary = "Anthropic: US$%.2f · OpenAI: US$%.2f · Cache Hit: %d%%\n%d Memori Kanon + %d Vektor 1024-d Aktif"
                    .format(Locale.US, ant, oai, hit, habits.size, vectors.size)
                VaultSnapshot(summary, habits, vectors)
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

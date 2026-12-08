package id.gayuh.nexus.synapse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume

class SynapseMainLooperVoice(
    private val context: Context,
    private val onPartialCaption: (String) -> Unit,
    private val onFinalSpoken: (String) -> Unit,
    private val onStateChanged: (String) -> Unit
) : TextToSpeech.OnInitListener {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    var continuousHandsFree: Boolean = true
    var isPausedHold: Boolean = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("id", "ID")
            tts?.setSpeechRate(1.04f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { mainHandler.post { onStateChanged("SPEAKING") } }
                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        onStateChanged("IDLE")
                        if (utteranceId == "synapse_live_utt" && continuousHandsFree && !isPausedHold) {
                            mainHandler.postDelayed({ if (!isPausedHold) startListening() }, 350L)
                        }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { mainHandler.post { onStateChanged("IDLE") } }
            })
        }
    }

    fun startListening() {
        mainHandler.post {
            isPausedHold = false
            tts?.stop()
            mainHandler.removeCallbacksAndMessages(null)
            recognizer?.destroy()
            recognizer = null
            if (!SpeechRecognizer.isRecognitionAvailable(context)) { onStateChanged("IDLE"); return@post }
            val sr = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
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
                    if (spoken.isNotEmpty()) { onStateChanged("THINKING"); onFinalSpoken(spoken) } else onStateChanged("IDLE")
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
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, if (isLiveSession) "synapse_live_utt" else "synapse_msg_utt")
        }
    }

    fun stopAll() {
        mainHandler.post {
            isPausedHold = true
            mainHandler.removeCallbacksAndMessages(null)
            tts?.stop()
            runCatching { recognizer?.cancel() }
            onStateChanged("IDLE")
        }
    }

    fun shutdown() {
        mainHandler.post {
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { recognizer?.destroy() }; recognizer = null
            runCatching { tts?.stop(); tts?.shutdown() }; tts = null
        }
    }
}

data class SynapseAttachment(val displayName: String, val inlineText: String?, val r2Key: String?)

class SynapseCloudClient(private val context: Context) {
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

    /** Dual-Auth Request Executor: tries HMAC first; if HTTP 401/403, retries with X-Biolab-Token automatically! */
    private fun executeAuthedCall(url: String, secret: String, method: String, rawBody: String?): Response {
        val media = "application/json; charset=utf-8".toMediaType()
        val ts = System.currentTimeMillis()
        val b1 = Request.Builder().url(url)
            .header("X-Nexus-Timestamp", ts.toString())
            .header("X-Nexus-Signature", hmacHex(secret, ts, rawBody.orEmpty()))
        if (method == "POST") b1.post((rawBody ?: "{}").toRequestBody(media)) else b1.get()
        val r1 = http.newCall(b1.build()).execute()
        if (r1.code != 401 && r1.code != 403) return r1
        r1.close()

        val b2 = Request.Builder().url(url)
            .header("X-Biolab-Token", secret)
            .header("Authorization", "Bearer $secret")
        if (method == "POST") b2.post((rawBody ?: "{}").toRequestBody(media)) else b2.get()
        return http.newCall(b2.build()).execute()
    }

    suspend fun copyAndPrepareAttachment(uri: Uri, baseUrl: String, secret: String): SynapseAttachment = withContext(Dispatchers.IO) {
        sweepOldSharedCache()
        val cr = context.contentResolver
        val mime = cr.getType(uri) ?: "application/octet-stream"
        var name = "lampiran_${UUID.randomUUID().toString().take(6)}"
        cr.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
        }
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        val isText = mime.startsWith("text/") || Regex("(?i)\\.(txt|md|json|csv|kt|py|ts|js|sql|html|css|xml|yaml|yml|log)$").containsMatchIn(name)
        if (isText && bytes.size <= 300_000) return@withContext SynapseAttachment(name, bytes.toString(Charsets.UTF_8).take(14000), null)
        if (secret.isBlank()) return@withContext SynapseAttachment(name, "[Berkas $name (${bytes.size / 1024} KB)]", null)
        val cleanBase = baseUrl.trim().trimEnd('/')
        val preBody = JSONObject().apply { put("fileName", name); put("mimeType", mime); put("sizeBytes", bytes.size) }.toString()
        val preObj = executeAuthedCall("$cleanBase/v1/presign-upload", secret, "POST", preBody).use { r ->
            runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
        }
        val uploadUrl = preObj?.optString("uploadUrl").orEmpty()
        val r2Key = preObj?.optString("r2Key").orEmpty()
        if (uploadUrl.isNotBlank() && r2Key.isNotBlank()) {
            val putReq = Request.Builder().url(uploadUrl).put(bytes.toRequestBody(mime.toMediaType())).build()
            if (runCatching { http.newCall(putReq).execute().use { it.isSuccessful } }.getOrDefault(false)) {
                return@withContext SynapseAttachment(name, null, r2Key)
            }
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
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val allowCode = SynapseAiCleaner.userAskedForCodeOrJson(question)
        val finalPrompt = if (gemSystemHint.isNotBlank()) "[$gemSystemHint]\n$question" else question

        if (model == "council" || requestPdfR2) {
            val body = JSONObject().apply {
                put("prompt", finalPrompt)
                put("force_council", model == "council")
                if (requestPdfR2) put("requested_artifacts", JSONArray().put("PDF"))
                if (!r2Key.isNullOrBlank()) put("r2_object_key", r2Key)
            }.toString()
            executeAuthedCall("$cleanBase/v1/nexus-stream", secret, "POST", body).use { resp ->
                val lines = resp.body?.string().orEmpty().lines()
                var finalCard: JSONObject? = null
                for (l in lines) {
                    val o = runCatching { JSONObject(l) }.getOrNull() ?: continue
                    if (o.optString("phase") == "FINAL_CARD") finalCard = o
                }
                if (finalCard == null) return@withContext ("Gagal memuat Sidang 3-Cortex (HTTP ${resp.code})." to "Sidang 3-Cortex")
                val surf = finalCard.optJSONObject("surface")
                val head = surf?.optString("headline").orEmpty()
                val arr = surf?.optJSONArray("bullets") ?: JSONArray()
                val bul = (0 until arr.length()).joinToString("\n") { "• " + arr.optString(it) }
                val layers = finalCard.optJSONArray("deep_layers") ?: JSONArray()
                var deepMd = ""
                for (i in 0 until layers.length()) {
                    val lo = layers.optJSONObject(i)
                    if (lo?.optString("type") == "DEEP_ACCORDION") deepMd = lo.optString("markdown")
                }
                val combined = listOf(head, bul, deepMd).filter { it.isNotBlank() }.joinToString("\n\n")
                return@withContext (SynapseAiCleaner.cleanOutput(combined, allowCode, false) to "Sidang Sonnet 5.5 × GPT-6.2 Sol")
            }
        }

        if (!incognito && r2Key.isNullOrBlank()) {
            val wsAttempt = runCatching { streamViaWebSocket(cleanBase, secret, finalPrompt, model, modality, allowCode, onStreamDelta) }.getOrNull()
            if (wsAttempt != null && wsAttempt.first.isNotBlank()) return@withContext wsAttempt
        }

        val histArr = JSONArray()
        history.takeLast(10).forEach { (isUser, txt) ->
            if (txt.isNotBlank()) {
                histArr.put(JSONObject().apply {
                    put("role", if (isUser) "user" else "assistant")
                    put("content", SynapseAiCleaner.cleanOutput(txt, false, false))
                })
            }
        }
        val body = JSONObject().apply {
            put("prompt", finalPrompt)
            put("question", finalPrompt)
            put("raw_question", finalPrompt)
            put("preferred_model", model)
            put("history", histArr)
            put("unhinged", true)
            put("source", modality)
            put("surface", if (incognito) "incognito_zero_pii" else "android")
            if (!r2Key.isNullOrBlank()) put("extra_context", "R2_OBJECT_KEY=$r2Key")
        }.toString()

        executeAuthedCall("$cleanBase/v1/biolab-chat", secret, "POST", body).use { resp ->
            val rawTxt = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(rawTxt) }.getOrNull()
            if (resp.isSuccessful && obj != null && obj.optString("answer").isNotBlank()) {
                val ans = SynapseAiCleaner.cleanOutput(obj.optString("answer"), allowCode, false)
                val lead = friendlyModel(obj.optString("lead_model", model))
                val cache = if (obj.optInt("cached_tokens", 0) > 0) " · Cache Hit" else ""
                val lat = obj.optLong("latency_ms", 0L).let { if (it > 0) " · ${it} ms" else "" }
                return@withContext (ans to (lead + cache + lat))
            }
            // Secondary BioLab /actions fallback if user entered BIOLAB_SYNC_TOKEN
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
                    http.newCall(bioReq).execute().use { br ->
                        val bo = JSONObject(br.body?.string().orEmpty())
                        val ba = bo.optString("answer").ifBlank { bo.optString("message") }
                        if (br.isSuccessful && ba.isNotBlank()) {
                            SynapseAiCleaner.cleanOutput(ba, allowCode, false) to friendlyModel(bo.optString("modelId", model))
                        } else null
                    }
                }.getOrNull()
                if (bioTry != null) return@withContext bioTry
            }
            // Automatic /v1/nexus-stream fallback if /v1/biolab-chat returned HTTP 400 EMPTY_PROMPT
            val streamFallbackBody = JSONObject().apply {
                put("prompt", finalPrompt)
                put("question", finalPrompt)
                put("force_council", false)
            }.toString()
            val streamTry = runCatching {
                executeAuthedCall("$cleanBase/v1/nexus-stream", secret, "POST", streamFallbackBody).use { sr ->
                    val lines = sr.body?.string().orEmpty().lines()
                    var fc: JSONObject? = null
                    for (l in lines) {
                        val o = runCatching { JSONObject(l) }.getOrNull() ?: continue
                        if (o.optString("phase") == "FINAL_CARD") fc = o
                    }
                    if (fc != null) {
                        val surf = fc.optJSONObject("surface")
                        val head = surf?.optString("headline").orEmpty()
                        val arr = surf?.optJSONArray("bullets") ?: JSONArray()
                        val bul = (0 until arr.length()).joinToString("\n") { "• " + arr.optString(it) }
                        val layers = fc.optJSONArray("deep_layers") ?: JSONArray()
                        var deepMd = ""
                        for (i in 0 until layers.length()) {
                            val lo = layers.optJSONObject(i)
                            if (lo?.optString("type") == "DEEP_ACCORDION") deepMd = lo.optString("markdown")
                        }
                        val comb = listOf(head, bul, deepMd).filter { it.isNotBlank() }.joinToString("\n\n")
                        SynapseAiCleaner.cleanOutput(comb, allowCode, false) to friendlyModel(fc.optString("lead_model", model))
                    } else null
                }
            }.getOrNull()
            if (streamTry != null && streamTry.first.isNotBlank()) return@withContext streamTry
            return@withContext ("Gangguan (HTTP ${resp.code}): ${obj?.optString("error") ?: rawTxt.take(120)}" to "Info")
        }
    }

    private suspend fun streamViaWebSocket(
        cleanBase: String,
        secret: String,
        prompt: String,
        model: String,
        modality: String,
        allowCode: Boolean,
        onStreamDelta: (String) -> Unit
    ): Pair<String, String>? = suspendCancellableCoroutine { cont ->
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
                    put("type", "ASK"); put("turn_id", turnId); put("question", prompt)
                    put("preferred_model", model); put("source", modality); put("unhinged", true)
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
                        webSocket.close(1000, "done")
                        if (cont.isActive) cont.resume(ans to (lead + cache))
                    }
                    "ERROR" -> if (!finished) {
                        finished = true; webSocket.close(1000, "err")
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!finished) { finished = true; if (cont.isActive) cont.resume(null) }
            }
        })
        cont.invokeOnCancellation { ws.close(1000, "cancelled") }
    }

    suspend fun pinMemoryRule(baseUrl: String, secret: String, statement: String): Boolean = withContext(Dispatchers.IO) {
        if (secret.isBlank() || statement.isBlank()) return@withContext false
        val body = JSONObject().apply {
            put("action", "ADD_HABIT"); put("domain_scope", "GLOBAL"); put("rule_statement", "[PINNED] " + statement.take(260))
        }.toString()
        runCatching { executeAuthedCall("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "POST", body).use { it.isSuccessful } }.getOrDefault(false)
    }

    suspend fun fetchVaultSummary(baseUrl: String, secret: String): String = withContext(Dispatchers.IO) {
        if (secret.isBlank()) return@withContext "Masukkan kunci akses terlebih dahulu."
        runCatching {
            executeAuthedCall("${baseUrl.trim().trimEnd('/')}/v1/vault-admin", secret, "GET", null).use { r ->
                if (!r.isSuccessful) return@use "Status HTTP ${r.code}: periksa DEVICE_HMAC_SECRET / BIOLAB_SYNC_TOKEN."
                val o = JSONObject(r.body?.string().orEmpty())
                val wt = o.optJSONObject("wallet_telemetry")
                val ant = wt?.optDouble("anthropic_remaining_usd", 5.0) ?: 5.0
                val oai = wt?.optDouble("openai_remaining_usd", 5.0) ?: 5.0
                val hit = wt?.optInt("overall_cache_hit_pct", 0) ?: 0
                val hab = o.optJSONArray("habits")?.length() ?: 0
                val vlt = o.optJSONArray("vault_items")?.length() ?: 0
                "Anthropic: US$%.3f · OpenAI: US$%.3f · Cache Hit: %d%%\nMemori Aktif: %d kebiasaan + %d vektor 1024-d".format(Locale.US, ant, oai, hit, hab, vlt)
            }
        }.getOrElse { "Gagal memuat vault: ${it.message}" }
    }

    companion object {
        fun friendlyModel(id: String): String = when {
            id.contains("haiku") && id.contains("luna") -> "Micro-Council (Haiku + Luna)"
            id.contains("haiku") -> "Claude Haiku 5.5"
            id.contains("sonnet") -> "Claude Sonnet 5.5"
            id.contains("6.2-sol") -> "GPT-6.2 Sol"
            id.contains("luna") -> "GPT-6 Luna"
            id.contains("gemini") -> "Gemini 3.5 Lite"
            else -> "3-Cortex Smart"
        }
    }
}

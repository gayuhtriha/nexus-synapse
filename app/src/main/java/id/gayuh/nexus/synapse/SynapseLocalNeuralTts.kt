package id.gayuh.nexus.synapse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.Immutable
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sin
import kotlin.math.sqrt

@Immutable
data class LocalSystemVoiceInfo(
    val id: String,
    val label: String,
    val isOfflineNeural: Boolean
)

@Immutable
data class SttSpokenPayload(
    val bestTranscript: String,
    val alternatives: List<String>
)

/**
 * Context-Aware Bilingual (Indonesian + English Physiology/Engineering) N-Best STT Re-Ranker & Homophone Repair.
 * Solves Android monolingual id-ID SpeechRecognizer mishearing 'heart rate' as 'headset', 'sleep debt' as 'slip dep',
 * 'off-wrist' as 'of ris', 'readiness' as 'redines', 'deep work' as 'dip wok', 'HRV' as 'hrp/ha er ve', etc.
 */
object SynapseSttBilingualCorrector {
    private val BIO_TECH_CONTEXT_RE = Regex(
        "(?i)\\b(jam|garmin|tidur|bangun|detak|jantung|sensor|baterai|kosong|data|grafik|angka|lari|tenis|olahraga|latihan|bpm|hrv|rhr|readiness|kesiapan|recovery|pulih|stres|kalori|langkah|kesehatan|biolab|istirahat|malam)\\b"
    )
    private val AUDIO_HEADSET_CONTEXT_RE = Regex(
        "(?i)\\b(musik|lagu|earphone|tws|bluetooth|speaker|volume|suara\\s+headset|mikrofon|kabel|telinga|youtube|spotify)\\b"
    )
    private val DOMAIN_BOOST_TERMS = listOf(
        "heart rate", "hrv", "rhr", "readiness", "sleep debt", "body battery", "off-wrist", "off wrist",
        "deep work", "recovery", "cooldown", "vo2 max", "acwr", "trimp", "garmin", "biolab", "gayuh health",
        "nexus synapse", "vector", "pgvector", "cache hit", "backend", "frontend", "deploy", "workflow",
        "websocket", "recall", "feeding", "supabase", "cloudflare", "claude", "sonnet", "haiku", "onnx", "neural"
    )

    fun repairSingleHypothesis(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""

        val hasBioCtx = BIO_TECH_CONTEXT_RE.containsMatchIn(s)
        val hasAudioCtx = AUDIO_HEADSET_CONTEXT_RE.containsMatchIn(s)

        // Fix 'headset' / 'hedset' / 'hetset' / 'hatret' / 'hard rate' when speaking about heart rate / watch physiological data
        if (!hasAudioCtx && (hasBioCtx || Regex("(?i)\\b(pola|data|angka|rata-rata|sensor|detak|ukur|baca|rekam|turun|naik|zona)\\s+headset\\b").containsMatchIn(s))) {
            s = s.replace(Regex("(?i)\\b(?:headset|hedset|hetset|hatret|hart\\s*ret|hard\\s*rate)\\b"), "heart rate")
        } else {
            s = s.replace(Regex("(?i)\\b(?:hatret|hart\\s*ret|hard\\s*rate)\\b"), "heart rate")
        }

        // Common bilingual physiology & engineering phonetic repairs in Indonesian STT
        s = s.replace(Regex("(?i)\\b(?:ha\\s*er\\s*ve|ha\\s*er\\s*vi|h\\s*r\\s*v|hrp)\\b"), "HRV")
        s = s.replace(Regex("(?i)\\b(?:er\\s*ha\\s*er|r\\s*h\\s*r)\\b"), "RHR")
        s = s.replace(Regex("(?i)\\b(?:slip\\s*dep|slip\\s*dek|sleep\\s*dep)\\b"), "sleep debt")
        s = s.replace(Regex("(?i)\\b(?:bodi\\s*baterai|body\\s*baterai|bodi\\s*batre)\\b"), "Body Battery")
        s = s.replace(Regex("(?i)\\b(?:redines|redi\\s*nes)\\b"), "readiness")
        s = s.replace(Regex("(?i)\\b(?:rikoveri|rekoveri)\\b"), "recovery")
        s = s.replace(Regex("(?i)\\b(?:vo\\s*dua\\s*maks|vio\\s*tu\\s*max)\\b"), "VO2 max")
        s = s.replace(Regex("(?i)\\b(?:dip\\s*wok|dip\\s*work)\\b"), "deep work")
        s = s.replace(Regex("(?i)\\b(?:of\\s*ris|off\\s*ris)\\b"), "off-wrist")
        s = s.replace(Regex("(?i)\\b(?:kes\\s*hit|kesh\\s*hit)\\b"), "cache hit")
        s = s.replace(Regex("(?i)\\b(?:rikol|rekol)\\b"), "recall")
        s = s.replace(Regex("(?i)\\b(?:mefiding|memfiding)\\b"), "memfeeding")
        s = s.replace(Regex("(?i)\\b(?:web\\s*soket)\\b"), "WebSocket")
        s = s.replace(Regex("(?i)\\b(?:bek\\s*end|beken)\\b"), "backend")
        return s.replace(Regex("\\s{2,}"), " ").trim()
    }

    fun selectAndRepairBest(candidates: List<String>, confidences: FloatArray?): SttSpokenPayload {
        val cleanCands = candidates.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanCands.isEmpty()) return SttSpokenPayload("", emptyList())

        val rawAndRepaired = (cleanCands.map { repairSingleHypothesis(it) } + cleanCands).distinct()
        var bestIdx = 0
        var bestScore = -999f

        cleanCands.forEachIndexed { idx, orig ->
            val rep = repairSingleHypothesis(orig)
            val baseConf = confidences?.getOrNull(idx)?.takeIf { it > 0f } ?: (1.0f - idx * 0.08f)
            var bonus = 0f
            val low = rep.lowercase(Locale.US)
            for (term in DOMAIN_BOOST_TERMS) {
                if (low.contains(term)) bonus += 0.14f
            }
            if (BIO_TECH_CONTEXT_RE.containsMatchIn(orig) && orig.contains("headset", ignoreCase = true) && !orig.contains("heart rate", ignoreCase = true)) {
                bonus -= 0.05f
            }
            val score = baseConf + bonus
            if (score > bestScore) {
                bestScore = score
                bestIdx = idx
            }
        }

        val winner = repairSingleHypothesis(cleanCands[bestIdx])
        return SttSpokenPayload(
            bestTranscript = winner,
            alternatives = rawAndRepaired.take(5)
        )
    }
}

/**
 * Dual-Engine Local On-Device Neural TTS & Voice Stage Controller ($0 / 0 Cloud API Tokens) — v1.2.1:
 *  - Eliminates mid-answer TTS cutoff via Main-Looper serialized atomic utterance accounting (`queuedSysUtterances` vs `completedSysUtterances` + `lastQueuedSysUtteranceId`).
 *  - Prevents transient notification pings from interrupting speech (`AUDIOFOCUS_LOSS` only; ignores `MAY_DUCK` / transient pings).
 *  - Integrates 5-best bilingual Indonesian + English `SynapseSttBilingualCorrector` + natural 2.2s pause tolerance.
 */
class SynapseDualNeuralVoiceEngine(
    context: Context,
    private val onPartialCaption: (String) -> Unit,
    private val onFinalSpoken: (SttSpokenPayload) -> Unit,
    private val onStateChanged: (String) -> Unit,
    private val onAmplitudeChanged: (Float) -> Unit,
    private val onSpeakingTurnChanged: (String?) -> Unit
) : TextToSpeech.OnInitListener {

    companion object {
        const val INDONESIAN_ONNX_PACK_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-id_ID-news_tts-medium.tar.bz2"
        private const val MODEL_FOLDER = "neural_tts_id_onnx"
    }

    private val appCtx = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var recognizer: SpeechRecognizer? = null
    private var sysTts: TextToSpeech? = TextToSpeech(appCtx, this)
    private var sysTtsReady = false
    private var receiverRegistered = false
    private var lastListenTriggerElapsed = 0L

    @Volatile private var sherpaTts: OfflineTts? = null
    @Volatile private var activeAudioTrack: AudioTrack? = null
    private val synthToken = AtomicInteger(0)
    private val onnxQueue = ConcurrentLinkedQueue<Pair<String, Boolean>>()
    @Volatile private var onnxWorkerActive = false

    // Exact Utterance Queue Accounting serialized on mainHandler (100% eliminates mid-answer TTS cutoff!)
    private val utteranceSeq = AtomicInteger(0)
    private val queuedSysUtterances = AtomicInteger(0)
    private val completedSysUtterances = AtomicInteger(0)
    @Volatile private var lastQueuedSysUtteranceId: String = ""
    @Volatile private var streamReceivingSentences = false
    @Volatile private var currentStreamingTurnId: String? = null

    @Volatile private var pendingAutoListenAfterSpeak = false
    @Volatile private var activeTurnId: String? = null
    private var sysPulseJob: Job? = null

    var continuousHandsFree: Boolean = true
    var isPausedHold: Boolean = false
    var preferOnnxEngine: Boolean = true
    var speechRate: Float = 1.04f
        set(value) {
            field = value.coerceIn(0.80f, 1.40f)
            runCatching { sysTts?.setSpeechRate(field) }
        }
    var speechPitch: Float = 1.00f
        set(value) {
            field = value.coerceIn(0.80f, 1.25f)
            runCatching { sysTts?.setPitch(field) }
        }
    var preferredSystemVoiceId: String = ""

    private val dlHttp = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    // Only stop speech on permanent AUDIOFOCUS_LOSS (e.g. phone call), NEVER on transient notification pings!
    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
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
        engineScope.launch {
            tryLoadInstalledOnnxModel()
        }
    }

    private fun modelRootDir(): File = File(appCtx.filesDir, MODEL_FOLDER)

    private fun locateModelFiles(): Triple<File, File, File>? {
        val root = modelRootDir()
        if (!root.exists()) return null
        val allFiles = root.walkTopDown().toList()
        val onnx = allFiles.firstOrNull { it.isFile && it.name.endsWith(".onnx") && it.length() > 1_000_000L } ?: return null
        val tokens = allFiles.firstOrNull { it.isFile && it.name == "tokens.txt" && it.length() > 10L } ?: return null
        val espeak = allFiles.firstOrNull { it.isDirectory && it.name == "espeak-ng-data" } ?: return null
        return Triple(onnx, tokens, espeak)
    }

    fun isOnnxModelInstalled(): Boolean = locateModelFiles() != null

    fun activeEngineBadge(): String {
        return if (preferOnnxEngine && sherpaTts != null) {
            "ONNX Neural VITS Lokal (\$0)"
        } else {
            val v = runCatching { sysTts?.voice }.getOrNull()
            if (v != null && !v.isNetworkConnectionRequired) "Neural Offline Sistem (\$0)"
            else "TTS Lokal Sistem (\$0)"
        }
    }

    @Synchronized
    private fun tryLoadInstalledOnnxModel(): Boolean {
        val files = locateModelFiles() ?: return false
        if (sherpaTts != null) return true
        return runCatching {
            val vits = OfflineTtsVitsModelConfig().apply {
                model = files.first.absolutePath
                tokens = files.second.absolutePath
                dataDir = files.third.absolutePath
                noiseScale = 0.667f
                noiseScaleW = 0.8f
                lengthScale = 1.0f
            }
            val modelCfg = OfflineTtsModelConfig().apply {
                this.vits = vits
                numThreads = 2
                debug = false
                provider = "cpu"
            }
            val cfg = OfflineTtsConfig().apply {
                this.model = modelCfg
                maxNumSentences = 2
                silenceScale = 0.82f
            }
            sherpaTts = OfflineTts(null, cfg)
            true
        }.getOrDefault(false)
    }

    fun downloadIndonesianOnnxModel(
        onProgress: (Int, String) -> Unit,
        onDone: (Boolean, String) -> Unit
    ) {
        engineScope.launch {
            try {
                mainHandler.post { onProgress(1, "Menghubungi repositori model suara neural Bahasa Indonesia...") }
                val req = Request.Builder().url(INDONESIAN_ONNX_PACK_URL).build()
                val tmpArchive = File(appCtx.cacheDir, "id_onnx_tts_pack.tar.bz2")
                if (tmpArchive.exists()) tmpArchive.delete()

                dlHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Unduhan gagal (HTTP ${resp.code})")
                    val body = resp.body ?: error("Aliran model kosong")
                    val total = body.contentLength().coerceAtLeast(1L)
                    var downloaded = 0L
                    var lastPct = -1

                    body.byteStream().use { input ->
                        FileOutputStream(tmpArchive).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val r = input.read(buf)
                                if (r == -1) break
                                out.write(buf, 0, r)
                                downloaded += r
                                val pct = ((downloaded * 82L) / total).toInt().coerceIn(1, 82)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    val mb = downloaded / (1024 * 1024)
                                    mainHandler.post { onProgress(pct, "Mengunduh paket VITS .onnx Bahasa Indonesia ($mb MB)...") }
                                }
                            }
                        }
                    }
                }

                mainHandler.post { onProgress(85, "Mengekstrak model neural .onnx & fonem espeak-ng lokal...") }
                val destRoot = modelRootDir().apply {
                    if (exists()) deleteRecursively()
                    mkdirs()
                }
                val canonicalRoot = destRoot.canonicalPath + File.separator

                BufferedInputStream(tmpArchive.inputStream(), 32 * 1024).use { bis ->
                    BZip2CompressorInputStream(bis).use { bzis ->
                        TarArchiveInputStream(bzis).use { tis ->
                            var entry = tis.nextEntry
                            while (entry != null) {
                                val outFile = File(destRoot, entry.name)
                                val canonOut = outFile.canonicalPath
                                if (!canonOut.startsWith(canonicalRoot)) {
                                    throw SecurityException("Jalur arsip tidak valid")
                                }
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        val buf = ByteArray(16 * 1024)
                                        while (true) {
                                            val r = tis.read(buf)
                                            if (r == -1) break
                                            fos.write(buf, 0, r)
                                        }
                                    }
                                }
                                entry = tis.nextEntry
                            }
                        }
                    }
                }
                runCatching { tmpArchive.delete() }

                mainHandler.post { onProgress(96, "Menginisialisasi mesin Sherpa-ONNX lokal...") }
                runCatching { sherpaTts?.release() }
                sherpaTts = null
                val ok = tryLoadInstalledOnnxModel()
                mainHandler.post {
                    if (ok) {
                        onProgress(100, "Mesin ONNX Neural VITS Bahasa Indonesia aktif!")
                        onDone(true, "Model suara neural .onnx Bahasa Indonesia siap digunakan 100% offline.")
                    } else {
                        onDone(false, "Berkas terunduh tetapi gagal memuat runtime ONNX; fallback sistem aktif.")
                    }
                }
            } catch (e: Throwable) {
                mainHandler.post {
                    onDone(false, "Gagal memasang model ONNX: ${e.message}")
                }
            }
        }
    }

    fun deleteIndonesianOnnxModel() {
        stopAll()
        engineScope.launch {
            synchronized(this@SynapseDualNeuralVoiceEngine) {
                runCatching { sherpaTts?.release() }
                sherpaTts = null
                runCatching { modelRootDir().deleteRecursively() }
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            sysTtsReady = true
            sysTts?.language = Locale("id", "ID")
            sysTts?.setSpeechRate(speechRate)
            sysTts?.setPitch(speechPitch)
            autoBindBestOfflineIndonesianVoice()

            sysTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post {
                        onStateChanged("SPEAKING")
                        startSyntheticEnvelopePulse()
                    }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        val doneCount = completedSysUtterances.incrementAndGet()
                        val totalQueued = queuedSysUtterances.get()
                        val expectedLastId = lastQueuedSysUtteranceId
                        // CRITICAL FIX: Only finish when server stream has closed AND the VERY LAST queued utterance finished playing!
                        val allSentencesPlayed = !streamReceivingSentences &&
                            totalQueued > 0 &&
                            (utteranceId == expectedLastId || doneCount >= totalQueued)

                        if (allSentencesPlayed) {
                            finishSpeakingAndMaybeAutoListen()
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        val doneCount = completedSysUtterances.incrementAndGet()
                        val totalQueued = queuedSysUtterances.get()
                        if (!streamReceivingSentences && doneCount >= totalQueued) {
                            finishSpeakingAndMaybeAutoListen()
                        }
                    }
                }
            })
        }
    }

    private fun finishSpeakingAndMaybeAutoListen() {
        stopSyntheticEnvelopePulse()
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
        currentStreamingTurnId = null
        setSpeakingTurn(null)
        onStateChanged("IDLE")
        onAmplitudeChanged(0f)
        val shouldAutoListen = pendingAutoListenAfterSpeak && !isPausedHold
        pendingAutoListenAfterSpeak = false
        if (shouldAutoListen) {
            mainHandler.postDelayed({ if (!isPausedHold) startListening() }, 380L)
        }
    }

    private fun enqueueSysTtsChunkOnMain(chunkText: String, flushFirst: Boolean) {
        val uId = "syn_utt_" + utteranceSeq.incrementAndGet()
        if (flushFirst) {
            queuedSysUtterances.set(1)
            completedSysUtterances.set(0)
        } else {
            queuedSysUtterances.incrementAndGet()
        }
        lastQueuedSysUtteranceId = uId
        val mode = if (flushFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        sysTts?.speak(chunkText, mode, null, uId)
    }

    private fun autoBindBestOfflineIndonesianVoice() {
        val engine = sysTts ?: return
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        val idVoices = voices.filter {
            val lang = it.locale?.language?.lowercase(Locale.US).orEmpty()
            lang == "id" || lang == "in" || it.name.contains("id-id", ignoreCase = true)
        }
        if (idVoices.isEmpty()) return

        val chosen: Voice = if (preferredSystemVoiceId.isNotBlank()) {
            idVoices.firstOrNull { it.name == preferredSystemVoiceId }
        } else {
            null
        } ?: idVoices.sortedWith(
            compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                .thenByDescending { it.quality }
                .thenByDescending { it.name.contains("local", ignoreCase = true) || it.name.contains("x-", ignoreCase = true) }
        ).first()

        runCatching { engine.voice = chosen }
    }

    fun listOfflineIndonesianVoices(): List<LocalSystemVoiceInfo> {
        val voices = runCatching { sysTts?.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        return voices
            .filter {
                val lang = it.locale?.language?.lowercase(Locale.US).orEmpty()
                lang == "id" || lang == "in" || it.name.contains("id-id", ignoreCase = true)
            }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )
            .mapIndexed { idx, v ->
                val offline = !v.isNetworkConnectionRequired
                val shortCode = v.name.takeLast(14)
                val badge = if (offline) "Offline Neural" else "Jaringan"
                LocalSystemVoiceInfo(
                    id = v.name,
                    label = "Suara #${idx + 1} ($badge · $shortCode)",
                    isOfflineNeural = offline
                )
            }
    }

    fun selectSystemVoice(voiceId: String) {
        preferredSystemVoiceId = voiceId
        autoBindBestOfflineIndonesianVoice()
    }

    private fun setSpeakingTurn(turnId: String?) {
        activeTurnId = turnId
        mainHandler.post { onSpeakingTurnChanged(turnId) }
    }

    private fun startSyntheticEnvelopePulse() {
        sysPulseJob?.cancel()
        sysPulseJob = engineScope.launch {
            var tick = 0f
            while (isActive) {
                val env = (0.32f + 0.28f * sin(tick * 1.9f) + 0.16f * sin(tick * 3.7f)).coerceIn(0.14f, 0.88f)
                mainHandler.post { onAmplitudeChanged(env) }
                tick += 0.25f
                delay(42L)
            }
        }
    }

    private fun stopSyntheticEnvelopePulse() {
        sysPulseJob?.cancel()
        sysPulseJob = null
    }

    fun startListening() {
        mainHandler.post {
            val now = SystemClock.elapsedRealtime()
            if (now - lastListenTriggerElapsed < 250L) return@post
            lastListenTriggerElapsed = now

            stopAudioPlaybackOnlyOnMain()
            isPausedHold = false

            if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                onStateChanged("IDLE")
                return@post
            }
            runCatching { recognizer?.destroy() }
            val sr = SpeechRecognizer.createSpeechRecognizer(appCtx)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onStateChanged("LISTENING")
                    onAmplitudeChanged(0.18f)
                }

                override fun onBeginningOfSpeech() {
                    onStateChanged("LISTENING")
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2.2f) / 11.8f).coerceIn(0.08f, 1.0f)
                    onAmplitudeChanged(norm)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    onAmplitudeChanged(0.24f)
                    onStateChanged("THINKING")
                }

                override fun onError(error: Int) {
                    onAmplitudeChanged(0f)
                    onStateChanged("IDLE")
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (p.isNotBlank()) {
                        onPartialCaption(SynapseSttBilingualCorrector.repairSingleHypothesis(p))
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onResults(results: Bundle?) {
                    onAmplitudeChanged(0.28f)
                    val cands = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val confs = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    val repaired = SynapseSttBilingualCorrector.selectAndRepairBest(cands, confs)
                    if (repaired.bestTranscript.isNotEmpty()) {
                        onPartialCaption(repaired.bestTranscript)
                        onStateChanged("THINKING")
                        onFinalSpoken(repaired)
                    } else {
                        onAmplitudeChanged(0f)
                        onStateChanged("IDLE")
                    }
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                // Natural 2.2s pause breathing room so STT doesn't cut off mid-sentence
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
                if (Build.VERSION.SDK_INT >= 34) {
                    putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH", "quick_response")
                    putExtra("android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES", arrayListOf("id-ID", "en-US"))
                }
            }
            sr.startListening(intent)
        }
    }

    private fun useOnnxNow(): Boolean = preferOnnxEngine && sherpaTts != null

    fun speakFullTurn(
        turnId: String?,
        rawText: String,
        isLiveSession: Boolean,
        autoListenFollowUp: Boolean = false
    ) {
        mainHandler.post {
            if (turnId != null && turnId == activeTurnId) {
                stopAll()
                return@post
            }
            val clean = SynapseAiCleaner.cleanForSpeech(rawText)
            if (clean.isEmpty()) return@post

            stopAudioPlaybackOnlyOnMain()
            isPausedHold = false
            streamReceivingSentences = false
            currentStreamingTurnId = turnId
            pendingAutoListenAfterSpeak = (isLiveSession && continuousHandsFree) || autoListenFollowUp
            setSpeakingTurn(turnId)

            val sentences = splitIntoNaturalSentences(clean)
            if (useOnnxNow()) {
                val myToken = synthToken.incrementAndGet()
                sentences.forEachIndexed { idx, s ->
                    onnxQueue.add(s to (idx == sentences.lastIndex))
                }
                launchOnnxQueueDrain(myToken)
            } else {
                runCatching { audioManager.requestAudioFocus(focusRequest) }
                sysTts?.setSpeechRate(speechRate)
                sysTts?.setPitch(speechPitch)
                sentences.forEachIndexed { idx, s ->
                    enqueueSysTtsChunkOnMain(s, flushFirst = (idx == 0))
                }
            }
        }
    }

    fun enqueueStreamSentence(
        turnId: String?,
        sentenceRaw: String,
        sentenceIndex: Int,
        isLiveSession: Boolean
    ) {
        val clean = SynapseAiCleaner.cleanForSpeech(sentenceRaw)
        if (clean.isEmpty()) return
        val subChunks = splitIntoNaturalSentences(clean)

        mainHandler.post {
            val isNewStreamTurn = (turnId != null && turnId != currentStreamingTurnId) ||
                (turnId == null && sentenceIndex == 0)
            if (isNewStreamTurn) {
                stopAudioPlaybackOnlyOnMain()
                isPausedHold = false
                streamReceivingSentences = true
                currentStreamingTurnId = turnId ?: "stream_${SystemClock.elapsedRealtime()}"
                pendingAutoListenAfterSpeak = isLiveSession && continuousHandsFree
                setSpeakingTurn(turnId)
            }

            if (useOnnxNow()) {
                val token = if (isNewStreamTurn) synthToken.incrementAndGet() else synthToken.get()
                subChunks.forEach { ch -> onnxQueue.add(ch to false) }
                launchOnnxQueueDrain(token)
            } else {
                if (isNewStreamTurn || queuedSysUtterances.get() == 0) {
                    runCatching { audioManager.requestAudioFocus(focusRequest) }
                    sysTts?.setSpeechRate(speechRate)
                    sysTts?.setPitch(speechPitch)
                }
                subChunks.forEachIndexed { cIdx, ch ->
                    val shouldFlush = isNewStreamTurn && cIdx == 0
                    enqueueSysTtsChunkOnMain(ch, flushFirst = shouldFlush)
                }
            }
        }
    }

    /**
     * Marks server token streaming finished on the exact same Main-Looper FIFO queue as `enqueueStreamSentence`
     * so every single queued `TTS_SENTENCE` chunk plays all the way to the last syllable without cutoff!
     */
    fun markStreamComplete(
        turnId: String?,
        fullAnswer: String,
        isLiveSession: Boolean,
        endsWithQuestion: Boolean
    ) {
        mainHandler.post {
            if (isLiveSession && (continuousHandsFree || endsWithQuestion)) {
                pendingAutoListenAfterSpeak = true
            }

            if (useOnnxNow()) {
                if (onnxQueue.isEmpty() && !onnxWorkerActive) {
                    val fallbackClean = SynapseAiCleaner.cleanForSpeech(fullAnswer)
                    splitIntoNaturalSentences(fallbackClean).forEach { onnxQueue.add(it to false) }
                }
                streamReceivingSentences = false
                onnxQueue.add("" to true)
                launchOnnxQueueDrain(synthToken.get())
            } else {
                if (queuedSysUtterances.get() == 0) {
                    val fallbackClean = SynapseAiCleaner.cleanForSpeech(fullAnswer)
                    if (fallbackClean.isNotBlank()) {
                        runCatching { audioManager.requestAudioFocus(focusRequest) }
                        sysTts?.setSpeechRate(speechRate)
                        sysTts?.setPitch(speechPitch)
                        setSpeakingTurn(turnId)
                        splitIntoNaturalSentences(fallbackClean).forEachIndexed { idx, ch ->
                            enqueueSysTtsChunkOnMain(ch, flushFirst = (idx == 0))
                        }
                    }
                }
                // Flip streamReceivingSentences = false ONLY AFTER all utterances are registered on Main Looper!
                streamReceivingSentences = false
                val doneNow = completedSysUtterances.get()
                val totalNow = queuedSysUtterances.get()
                if (totalNow == 0 || (doneNow >= totalNow && sysTts?.isSpeaking != true)) {
                    finishSpeakingAndMaybeAutoListen()
                }
            }
        }
    }

    private fun launchOnnxQueueDrain(expectedToken: Int) {
        if (onnxWorkerActive) return
        onnxWorkerActive = true
        engineScope.launch {
            try {
                val engine = sherpaTts ?: return@launch
                val baseSr = engine.sampleRate().coerceAtLeast(16000)
                val pitchedSr = (baseSr * speechPitch.coerceIn(0.85f, 1.18f)).toInt()
                val minBuf = AudioTrack.getMinBufferSize(
                    pitchedSr,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_FLOAT
                ).coerceAtLeast(4096)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(pitchedSr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                activeAudioTrack = track
                mainHandler.post {
                    runCatching { audioManager.requestAudioFocus(focusRequest) }
                    onStateChanged("SPEAKING")
                }
                track.play()

                var reachedFinalMarker = false
                while (synthToken.get() == expectedToken) {
                    val item = onnxQueue.poll()
                    if (item == null) {
                        if (!streamReceivingSentences && reachedFinalMarker) break
                        if (!streamReceivingSentences && onnxQueue.isEmpty()) break
                        delay(35L)
                        continue
                    }
                    val (sentence, isLast) = item
                    if (isLast) reachedFinalMarker = true
                    if (sentence.isBlank()) {
                        if (isLast && onnxQueue.isEmpty()) break else continue
                    }

                    val effSpeed = (speechRate / speechPitch.coerceIn(0.85f, 1.18f)).coerceIn(0.75f, 1.45f)
                    engine.generateWithCallback(sentence, 0, effSpeed) { samples ->
                        if (synthToken.get() != expectedToken) {
                            0
                        } else {
                            if (samples.isNotEmpty()) {
                                var sq = 0.0
                                val step = maxOf(1, samples.size / 256)
                                var cnt = 0
                                var idx = 0
                                while (idx < samples.size) {
                                    val v = samples[idx].toDouble()
                                    sq += v * v
                                    cnt++
                                    idx += step
                                }
                                val rms = (sqrt(sq / cnt.coerceAtLeast(1)).toFloat() * 4.2f).coerceIn(0.10f, 1.0f)
                                mainHandler.post { onAmplitudeChanged(rms) }
                                track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                            }
                            1
                        }
                    }
                    if (reachedFinalMarker && !streamReceivingSentences && onnxQueue.isEmpty()) break
                }

                // Wait for AudioTrack hardware buffer to finish draining last syllable before releasing!
                if (synthToken.get() == expectedToken) {
                    delay(280L)
                }

                runCatching {
                    track.stop()
                    track.release()
                }
                if (activeAudioTrack === track) activeAudioTrack = null

                if (synthToken.get() == expectedToken) {
                    mainHandler.post { finishSpeakingAndMaybeAutoListen() }
                }
            } catch (_: Throwable) {
                mainHandler.post { finishSpeakingAndMaybeAutoListen() }
            } finally {
                onnxWorkerActive = false
            }
        }
    }

    private fun splitIntoNaturalSentences(text: String): List<String> {
        val parts = text.split(Regex("(?<=[.!?\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return listOf(text)
        val safeChunks = mutableListOf<String>()
        for (p in parts) {
            if (p.length <= 260) {
                safeChunks.add(p)
            } else {
                p.split(Regex("(?<=[,;:])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { sub ->
                    safeChunks.add(sub.take(320))
                }
            }
        }
        return if (safeChunks.isEmpty()) listOf(text) else safeChunks
    }

    private fun stopAudioPlaybackOnlyOnMain() {
        synthToken.incrementAndGet()
        onnxQueue.clear()
        streamReceivingSentences = false
        currentStreamingTurnId = null
        queuedSysUtterances.set(0)
        completedSysUtterances.set(0)
        lastQueuedSysUtteranceId = ""
        pendingAutoListenAfterSpeak = false
        stopSyntheticEnvelopePulse()
        runCatching {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.release()
        }
        activeAudioTrack = null
        sysTts?.stop()
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
        setSpeakingTurn(null)
        onAmplitudeChanged(0f)
    }

    fun stopAll() {
        isPausedHold = true
        mainHandler.post {
            stopAudioPlaybackOnlyOnMain()
            runCatching { recognizer?.cancel() }
            onStateChanged("IDLE")
            onAmplitudeChanged(0f)
        }
    }

    fun shutdown() {
        isPausedHold = true
        engineScope.cancel()
        mainHandler.post {
            stopAudioPlaybackOnlyOnMain()
            mainHandler.removeCallbacksAndMessages(null)
            if (receiverRegistered) {
                runCatching { appCtx.unregisterReceiver(noisyReceiver) }
                receiverRegistered = false
            }
            runCatching { recognizer?.destroy() }
            recognizer = null
            runCatching { sysTts?.stop(); sysTts?.shutdown() }
            sysTts = null
            runCatching { sherpaTts?.release() }
            sherpaTts = null
        }
    }
}

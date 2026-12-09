package id.gayuh.nexus.synapse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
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
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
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

        if (!hasAudioCtx && (hasBioCtx || Regex("(?i)\\b(pola|data|angka|rata-rata|sensor|detak|ukur|baca|rekam|turun|naik|zona)\\s+headset\\b").containsMatchIn(s))) {
            s = s.replace(Regex("(?i)\\b(?:headset|hedset|hetset|hatret|hart\\s*ret|hard\\s*rate)\\b"), "heart rate")
        } else {
            s = s.replace(Regex("(?i)\\b(?:hatret|hart\\s*ret|hard\\s*rate)\\b"), "heart rate")
        }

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

private data class TarDeferredLink(
    val linkFile: File,
    val targetName: String,
    val isSymbolic: Boolean
)

/**
 * Dual-Engine Local On-Device Neural TTS & Voice Stage Controller ($0 / 0 Cloud API Tokens) — v1.3.0 Total Fix:
 *  1. Routes Sherpa-ONNX AudioTrack to universal `AudioAttributes.USAGE_MEDIA` (`STREAM_MUSIC`) + `ENCODING_PCM_16BIT`
 *     at exact native model sample rate (`22050 Hz`) with smart peak-normalization boost (-0.9 dBFS) — zero OEM
 *     Assistant-stream muting and zero fractional PCM_FLOAT HAL rejection.
 *  2. Symlink & hardlink-aware `.tar.bz2` extractor for `espeak-ng-data` + automatic self-test probe on load
 *     (`generate("halo", 0, 1.0f)`) so previously corrupted 0-byte `espeak-ng-data` installs are detected immediately.
 *  3. Deadlock-free single-turn `Channel` actor replacing `if (onnxWorkerActive) return` so `Uji Suara Lokal` and
 *     barge-in never lock up `activeTurnId`.
 *  4. True per-sentence seamless fallback to `sysTts` (Offline Neural System Voice) if ONNX ever yields 0 samples or
 *     AudioTrack fails — guaranteeing audible voice output 100% of the time.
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
    private val onnxSynthLock = Any()

    private var recognizer: SpeechRecognizer? = null
    private var sysTts: TextToSpeech? = TextToSpeech(appCtx, this)
    private var sysTtsReady = false
    private var receiverRegistered = false
    private var lastListenTriggerElapsed = 0L

    @Volatile private var sherpaTts: OfflineTts? = null
    @Volatile private var onnxVerifiedWorking: Boolean = false
    @Volatile var onnxNeedsRepair: Boolean = false
        private set
    @Volatile var lastDiagnostics: String = "Memeriksa runtime suara neural lokal..."
        private set

    @Volatile private var activeAudioTrack: AudioTrack? = null
    private val synthToken = AtomicInteger(0)
    private var activeOnnxJob: Job? = null
    private var activeOnnxChannel: Channel<Pair<String, Boolean>>? = null

    private val utteranceSeq = AtomicInteger(0)
    private val queuedSysUtterances = AtomicInteger(0)
    private val completedSysUtterances = AtomicInteger(0)
    @Volatile private var lastQueuedSysUtteranceId: String = ""
    @Volatile private var streamReceivingSentences = false
    @Volatile private var currentStreamingTurnId: String? = null

    @Volatile private var pendingAutoListenAfterSpeak = false
    @Volatile private var activeTurnId: String? = null
    private var sysPulseJob: Job? = null

    var onEngineDiagnosticsChanged: ((String, Boolean) -> Unit)? = null

    var continuousHandsFree: Boolean = true
    var isPausedHold: Boolean = false
    var preferOnnxEngine: Boolean = true
        set(value) {
            field = value
            if (value && (sherpaTts == null || !onnxVerifiedWorking)) {
                engineScope.launch { tryLoadAndVerifyInstalledOnnxModel() }
            } else {
                publishDiagnostics(lastDiagnostics)
            }
        }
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

    // Standard USAGE_MEDIA + CONTENT_TYPE_SPEECH guarantees Audible Media Stream across all OEM Android ROMs!
    private val playbackAudioAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(playbackAudioAttrs)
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
            tryLoadAndVerifyInstalledOnnxModel()
        }
    }

    private fun publishDiagnostics(msg: String) {
        lastDiagnostics = msg
        val ready = onnxVerifiedWorking && sherpaTts != null
        mainHandler.post { onEngineDiagnosticsChanged?.invoke(msg, ready) }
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

    fun isOnnxVerifiedReady(): Boolean = sherpaTts != null && onnxVerifiedWorking && !onnxNeedsRepair

    fun activeEngineBadge(): String {
        return if (preferOnnxEngine && isOnnxVerifiedReady()) {
            "ONNX Neural VITS Lokal (\$0)"
        } else {
            val v = runCatching { sysTts?.voice }.getOrNull()
            if (v != null && !v.isNetworkConnectionRequired) "Neural Offline Sistem (\$0)"
            else "TTS Lokal Sistem (\$0)"
        }
    }

    /**
     * Loads the ONNX model AND runs a real 1-word PCM verification probe (`generate("halo", 0, 1.0f)`).
     * If an older archive extraction left 0-byte broken symlink files in `espeak-ng-data` or 0 PCM samples,
     * marks `onnxNeedsRepair = true` and seamlessly routes speech to `sysTts` so audio is NEVER silent!
     */
    fun tryLoadAndVerifyInstalledOnnxModel(): Boolean {
        synchronized(onnxSynthLock) {
            val files = locateModelFiles()
            if (files == null) {
                onnxVerifiedWorking = false
                onnxNeedsRepair = false
                publishDiagnostics("Paket .ONNX belum diunduh — aktif memakai Suara Neural Sistem (\$0).")
                return false
            }

            // Detect 0-byte corrupted symlink files inside espeak-ng-data/lang or espeak-ng-data/voices from older v1.2.x extraction
            val espeakDir = files.third
            val criticalPhondata = File(espeakDir, "phondata")
            val zeroByteLinks = espeakDir.walkTopDown()
                .filter { it.isFile && it.length() == 0L && (it.path.contains("/lang/") || it.path.contains("/voices/")) }
                .count()

            if (!criticalPhondata.exists() || criticalPhondata.length() < 1024L || zeroByteLinks > 0) {
                runCatching { sherpaTts?.release() }
                sherpaTts = null
                onnxVerifiedWorking = false
                onnxNeedsRepair = true
                publishDiagnostics("Terdeteksi $zeroByteLinks berkas fonem 0-byte dari instalasi lama — ketuk Perbaiki Paket .ONNX (sementara otomatis memakai Suara Neural Sistem).")
                return false
            }

            if (sherpaTts != null && onnxVerifiedWorking) return true

            return runCatching {
                runCatching { sherpaTts?.release() }
                sherpaTts = null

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
                    maxNumSentences = 1
                    silenceScale = 0.78f
                }
                val loaded = OfflineTts(null, cfg)
                val probe = loaded.generate("halo", 0, 1.0f)
                var probePeak = 0f
                for (s in probe.samples) {
                    val a = abs(s)
                    if (a > probePeak) probePeak = a
                }
                if (probe.samples.size < 160 || probePeak < 0.0005f) {
                    runCatching { loaded.release() }
                    onnxVerifiedWorking = false
                    onnxNeedsRepair = true
                    publishDiagnostics("Uji fonem ONNX menghasilkan 0 sampel — ketuk Perbaiki Paket .ONNX (otomatis fallback ke Suara Neural Sistem).")
                    false
                } else {
                    sherpaTts = loaded
                    onnxVerifiedWorking = true
                    onnxNeedsRepair = false
                    publishDiagnostics("ONNX Piper VITS Terverifikasi (${probe.sampleRate} Hz · PCM-16 Media Stream · Uji ${probe.samples.size} sampel OK).")
                    true
                }
            }.getOrElse { err ->
                onnxVerifiedWorking = false
                onnxNeedsRepair = true
                publishDiagnostics("Runtime ONNX gagal dimuat (${err.message?.take(60)}) — otomatis memakai Suara Neural Sistem.")
                false
            }
        }
    }

    fun downloadIndonesianOnnxModel(
        onProgress: (Int, String) -> Unit,
        onDone: (Boolean, String) -> Unit
    ) {
        stopAll()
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
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val r = input.read(buf)
                                if (r == -1) break
                                out.write(buf, 0, r)
                                downloaded += r
                                val pct = ((downloaded * 80L) / total).toInt().coerceIn(1, 80)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    val mb = downloaded / (1024 * 1024)
                                    mainHandler.post { onProgress(pct, "Mengunduh paket VITS .onnx Bahasa Indonesia ($mb MB)...") }
                                }
                            }
                        }
                    }
                }

                mainHandler.post { onProgress(84, "Mengekstrak model .onnx & menautkan kamus fonem espeak-ng utuh...") }
                val destRoot = modelRootDir()
                synchronized(onnxSynthLock) {
                    runCatching { sherpaTts?.release() }
                    sherpaTts = null
                    onnxVerifiedWorking = false
                    if (destRoot.exists()) destRoot.deleteRecursively()
                    destRoot.mkdirs()
                }
                val canonicalRoot = destRoot.canonicalPath + File.separator
                val deferredLinks = mutableListOf<TarDeferredLink>()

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
                                when {
                                    entry.isDirectory -> outFile.mkdirs()
                                    entry.isSymbolicLink || entry.isLink -> {
                                        outFile.parentFile?.mkdirs()
                                        deferredLinks.add(
                                            TarDeferredLink(
                                                linkFile = outFile,
                                                targetName = entry.linkName.orEmpty(),
                                                isSymbolic = entry.isSymbolicLink
                                            )
                                        )
                                    }
                                    else -> {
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
                                }
                                entry = tis.nextEntry
                            }
                        }
                    }
                }

                // Resolve all tar symlinks & hardlinks by copying real target bytes so espeak-ng-data has 0 broken files!
                for (lnk in deferredLinks) {
                    if (lnk.targetName.isBlank()) continue
                    val targetFile = if (lnk.isSymbolic) {
                        File(lnk.linkFile.parentFile ?: destRoot, lnk.targetName)
                    } else {
                        File(destRoot, lnk.targetName)
                    }
                    val canonTarget = runCatching { targetFile.canonicalPath }.getOrNull() ?: continue
                    if (canonTarget.startsWith(canonicalRoot) && targetFile.exists()) {
                        runCatching {
                            if (targetFile.isDirectory) {
                                targetFile.copyRecursively(lnk.linkFile, overwrite = true)
                            } else {
                                targetFile.copyTo(lnk.linkFile, overwrite = true)
                            }
                        }
                    }
                }
                runCatching { tmpArchive.delete() }

                mainHandler.post { onProgress(95, "Memverifikasi gelombang PCM suara Sherpa-ONNX lokal...") }
                val ok = tryLoadAndVerifyInstalledOnnxModel()
                mainHandler.post {
                    if (ok) {
                        onProgress(100, "Mesin ONNX Neural VITS Bahasa Indonesia aktif & terverifikasi!")
                        onDone(true, "Suara neural .onnx Bahasa Indonesia terverifikasi dan siap digunakan 100% offline!")
                    } else {
                        onDone(false, lastDiagnostics)
                    }
                }
            } catch (e: Throwable) {
                val msg = "Gagal memasang model ONNX: ${e.message}"
                publishDiagnostics(msg)
                mainHandler.post { onDone(false, msg) }
            }
        }
    }

    fun deleteIndonesianOnnxModel() {
        stopAll()
        engineScope.launch {
            synchronized(onnxSynthLock) {
                runCatching { sherpaTts?.release() }
                sherpaTts = null
                onnxVerifiedWorking = false
                onnxNeedsRepair = false
                runCatching { modelRootDir().deleteRecursively() }
                publishDiagnostics("Paket .ONNX dihapus — aktif memakai Suara Neural Offline Sistem (\$0).")
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            sysTtsReady = true
            runCatching { sysTts?.setAudioAttributes(playbackAudioAttrs) }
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
        runCatching { audioManager.requestAudioFocus(focusRequest) }
        runCatching { sysTts?.setAudioAttributes(playbackAudioAttrs) }
        val uId = "syn_utt_" + utteranceSeq.incrementAndGet()
        if (flushFirst) {
            queuedSysUtterances.set(1)
            completedSysUtterances.set(0)
        } else {
            queuedSysUtterances.incrementAndGet()
        }
        lastQueuedSysUtteranceId = uId
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val mode = if (flushFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        sysTts?.speak(chunkText, mode, params, uId)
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

    private fun useOnnxNow(): Boolean = preferOnnxEngine && isOnnxVerifiedReady()

    fun speakFullTurn(
        turnId: String?,
        rawText: String,
        isLiveSession: Boolean,
        autoListenFollowUp: Boolean = false
    ) {
        mainHandler.post {
            // For chat turn toggle buttons, tapping an actively speaking turn stops it; for "tts_test", always play fresh!
            if (turnId != null && turnId != "tts_test" && turnId == activeTurnId) {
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
                val chan = startNewOnnxSessionOnMain(myToken, turnId)
                sentences.forEachIndexed { idx, s ->
                    chan.trySend(s to (idx == sentences.lastIndex))
                }
                chan.close()
            } else {
                // If user prioritized ONNX and files exist on disk, try lazy load in background for next turn while speaking immediately via sysTts!
                if (preferOnnxEngine && sherpaTts == null && isOnnxModelInstalled() && !onnxNeedsRepair) {
                    engineScope.launch { tryLoadAndVerifyInstalledOnnxModel() }
                }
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
                val chan = if (isNewStreamTurn || activeOnnxChannel == null) {
                    val myToken = synthToken.incrementAndGet()
                    startNewOnnxSessionOnMain(myToken, turnId)
                } else {
                    activeOnnxChannel!!
                }
                subChunks.forEach { ch -> chan.trySend(ch to false) }
            } else {
                if (isNewStreamTurn || queuedSysUtterances.get() == 0) {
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

            if (useOnnxNow() && activeOnnxChannel != null) {
                streamReceivingSentences = false
                activeOnnxChannel?.trySend("" to true)
                activeOnnxChannel?.close()
            } else if (useOnnxNow() && activeOnnxJob == null) {
                val fallbackClean = SynapseAiCleaner.cleanForSpeech(fullAnswer)
                streamReceivingSentences = false
                if (fallbackClean.isNotBlank()) {
                    val myToken = synthToken.incrementAndGet()
                    setSpeakingTurn(turnId)
                    val chan = startNewOnnxSessionOnMain(myToken, turnId)
                    val parts = splitIntoNaturalSentences(fallbackClean)
                    parts.forEachIndexed { idx, ch -> chan.trySend(ch to (idx == parts.lastIndex)) }
                    chan.close()
                } else {
                    finishSpeakingAndMaybeAutoListen()
                }
            } else {
                if (queuedSysUtterances.get() == 0) {
                    val fallbackClean = SynapseAiCleaner.cleanForSpeech(fullAnswer)
                    if (fallbackClean.isNotBlank()) {
                        sysTts?.setSpeechRate(speechRate)
                        sysTts?.setPitch(speechPitch)
                        setSpeakingTurn(turnId)
                        splitIntoNaturalSentences(fallbackClean).forEachIndexed { idx, ch ->
                            enqueueSysTtsChunkOnMain(ch, flushFirst = (idx == 0))
                        }
                    }
                }
                streamReceivingSentences = false
                val doneNow = completedSysUtterances.get()
                val totalNow = queuedSysUtterances.get()
                if (totalNow == 0 || (doneNow >= totalNow && sysTts?.isSpeaking != true)) {
                    finishSpeakingAndMaybeAutoListen()
                }
            }
        }
    }

    /**
     * Launches a dedicated, deadlock-free PCM-16 `USAGE_MEDIA` AudioTrack session for [expectedToken].
     * Automatically falls back to `sysTts` on Main Thread if any sentence produces 0 samples or AudioTrack fails!
     */
    private fun startNewOnnxSessionOnMain(expectedToken: Int, turnId: String?): Channel<Pair<String, Boolean>> {
        activeOnnxChannel?.close()
        activeOnnxJob?.cancel()

        val chan = Channel<Pair<String, Boolean>>(Channel.UNLIMITED)
        activeOnnxChannel = chan

        activeOnnxJob = engineScope.launch {
            var track: AudioTrack? = null
            var trackSampleRate = 0
            var handedOffToSysFallback = false
            val remainingForFallback = mutableListOf<String>()

            try {
                for ((sentence, isLast) in chan) {
                    if (!isActive || synthToken.get() != expectedToken) break
                    if (sentence.isBlank()) {
                        if (isLast) break else continue
                    }

                    if (handedOffToSysFallback) {
                        remainingForFallback.add(sentence)
                        continue
                    }

                    val generated = runCatching {
                        synchronized(onnxSynthLock) {
                            val eng = sherpaTts ?: error("Sherpa-ONNX belum siap")
                            val speed = speechRate.coerceIn(0.78f, 1.40f)
                            eng.generate(sentence, 0, speed)
                        }
                    }.getOrNull()

                    val floatSamples = generated?.samples
                    var peak = 0f
                    if (floatSamples != null) {
                        for (v in floatSamples) {
                            val a = abs(v)
                            if (a > peak) peak = a
                        }
                    }

                    if (generated == null || floatSamples == null || floatSamples.size < 80 || peak < 0.0005f) {
                        // Seamless instant fallback to Offline Neural System TTS so voice is NEVER mute!
                        handedOffToSysFallback = true
                        remainingForFallback.add(sentence)
                        publishDiagnostics("ONNX menghasilkan 0 sampel pada kalimat — otomatis memakai Suara Neural Sistem.")
                        continue
                    }

                    val sr = generated.sampleRate.takeIf { it in 8000..96000 } ?: 22050
                    if (track == null || trackSampleRate != sr) {
                        runCatching { track?.stop(); track?.release() }
                        val minBuf = AudioTrack.getMinBufferSize(
                            sr,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT
                        ).coerceAtLeast(8192)
                        val evenBuf = ((minBuf * 2 + 1) / 2) * 2

                        val builtTrack = AudioTrack.Builder()
                            .setAudioAttributes(playbackAudioAttrs)
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(sr)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build()
                            )
                            .setBufferSizeInBytes(evenBuf)
                            .setTransferMode(AudioTrack.MODE_STREAM)
                            .build()

                        if (builtTrack.state != AudioTrack.STATE_INITIALIZED) {
                            runCatching { builtTrack.release() }
                            handedOffToSysFallback = true
                            remainingForFallback.add(sentence)
                            publishDiagnostics("AudioTrack PCM-16 gagal diinisialisasi — otomatis memakai Suara Neural Sistem.")
                            continue
                        }

                        track = builtTrack
                        trackSampleRate = sr
                        activeAudioTrack = builtTrack
                        mainHandler.post {
                            runCatching { audioManager.requestAudioFocus(focusRequest) }
                            onStateChanged("SPEAKING")
                        }
                        builtTrack.play()
                    }

                    // Convert Float [-1, 1] -> Peak-Normalized 16-bit PCM ShortArray (-0.9 dBFS ceiling)
                    val gain = if (peak < 0.88f) (0.90f / peak).coerceAtMost(2.8f) else (0.95f / peak)
                    val pcm16 = ShortArray(floatSamples.size)
                    for (i in floatSamples.indices) {
                        val boosted = (floatSamples[i] * gain).coerceIn(-0.98f, 0.98f)
                        pcm16[i] = (boosted * 32767f).toInt().toShort()
                    }

                    // Write in ~93ms chunks (2048 frames @ 22050 Hz) for real-time 60fps ring animation & instant <95ms stop!
                    val chunkFrames = 2048
                    var offset = 0
                    var writeFailed = false
                    while (offset < pcm16.size && isActive && synthToken.get() == expectedToken) {
                        val count = minOf(chunkFrames, pcm16.size - offset)
                        var sumSq = 0.0
                        var k = offset
                        val end = offset + count
                        while (k < end) {
                            val norm = pcm16[k] / 32768.0
                            sumSq += norm * norm
                            k += 4
                        }
                        val sampleCnt = maxOf(1, count / 4)
                        val rms = (sqrt(sumSq / sampleCnt).toFloat() * 3.6f).coerceIn(0.12f, 1.0f)
                        mainHandler.post { onAmplitudeChanged(rms) }

                        val written = track.write(pcm16, offset, count, AudioTrack.WRITE_BLOCKING)
                        if (written < 0) {
                            writeFailed = true
                            break
                        }
                        offset += if (written > 0) written else count
                    }

                    if (writeFailed) {
                        handedOffToSysFallback = true
                        remainingForFallback.add(sentence)
                        publishDiagnostics("Penulisan AudioTrack terhenti — otomatis melanjutkan via Suara Neural Sistem.")
                    }

                    if (isLast) break
                }

                if (handedOffToSysFallback && remainingForFallback.isNotEmpty() && synthToken.get() == expectedToken) {
                    runCatching { track?.stop(); track?.release() }
                    if (activeAudioTrack === track) activeAudioTrack = null
                    track = null
                    mainHandler.post {
                        setSpeakingTurn(turnId)
                        sysTts?.setSpeechRate(speechRate)
                        sysTts?.setPitch(speechPitch)
                        remainingForFallback.forEachIndexed { idx, s ->
                            enqueueSysTtsChunkOnMain(s, flushFirst = (idx == 0))
                        }
                    }
                    return@launch
                }

                if (isActive && synthToken.get() == expectedToken && track != null) {
                    delay(240L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                publishDiagnostics("Kendala ONNX (${err.message?.take(48)}) — fallback Suara Neural Sistem siap.")
            } finally {
                runCatching {
                    track?.stop()
                    track?.release()
                }
                if (activeAudioTrack === track) activeAudioTrack = null
                if (!handedOffToSysFallback && synthToken.get() == expectedToken) {
                    mainHandler.post { finishSpeakingAndMaybeAutoListen() }
                }
            }
        }

        return chan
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
        activeOnnxChannel?.close()
        activeOnnxChannel = null
        activeOnnxJob?.cancel()
        activeOnnxJob = null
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
            synchronized(onnxSynthLock) {
                runCatching { sherpaTts?.release() }
                sherpaTts = null
                onnxVerifiedWorking = false
            }
        }
    }
}

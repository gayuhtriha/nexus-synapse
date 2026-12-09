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

/**
 * Dual-Engine Local On-Device Neural TTS & Voice Stage Controller ($0 / 0 Cloud API Tokens):
 *  - Tier 1: Sherpa-ONNX Native VITS Bahasa Indonesia (.onnx) running 100% offline on CPU/NPU with chunked PCM streaming & real-time RMS waveform envelope.
 *  - Tier 2: Android High-Definition Local Offline Neural Voice Auto-Binder (!isNetworkConnectionRequired) with instant sentence queue (< 800 ms).
 */
class SynapseDualNeuralVoiceEngine(
    context: Context,
    private val onPartialCaption: (String) -> Unit,
    private val onFinalSpoken: (String) -> Unit,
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
    @Volatile private var streamReceivingSentences = false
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
                        val isFinalUtt = utteranceId?.endsWith("_final") == true || (!streamReceivingSentences && utteranceId?.startsWith("syn_") == true)
                        if (isFinalUtt) {
                            stopSyntheticEnvelopePulse()
                            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
                            setSpeakingTurn(null)
                            onStateChanged("IDLE")
                            onAmplitudeChanged(0f)
                            val shouldAutoListen = pendingAutoListenAfterSpeak && !isPausedHold
                            pendingAutoListenAfterSpeak = false
                            if (shouldAutoListen) {
                                mainHandler.postDelayed({ if (!isPausedHold) startListening() }, 320L)
                            }
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        stopSyntheticEnvelopePulse()
                        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
                        setSpeakingTurn(null)
                        onStateChanged("IDLE")
                        onAmplitudeChanged(0f)
                    }
                }
            })
        }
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
            if (now - lastListenTriggerElapsed < 220L) return@post
            lastListenTriggerElapsed = now

            stopAudioPlaybackOnly()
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
                    if (p.isNotBlank()) onPartialCaption(p)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onResults(results: Bundle?) {
                    onAmplitudeChanged(0.28f)
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                    if (spoken.isNotEmpty()) {
                        onStateChanged("THINKING")
                        onFinalSpoken(spoken)
                    } else {
                        onAmplitudeChanged(0f)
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

    private fun useOnnxNow(): Boolean = preferOnnxEngine && sherpaTts != null

    fun speakFullTurn(
        turnId: String?,
        rawText: String,
        isLiveSession: Boolean,
        autoListenFollowUp: Boolean = false
    ) {
        if (turnId != null && turnId == activeTurnId) {
            stopAll()
            return
        }
        val clean = SynapseAiCleaner.cleanForSpeech(rawText)
        if (clean.isEmpty()) return

        stopAudioPlaybackOnly()
        isPausedHold = false
        streamReceivingSentences = false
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
            mainHandler.post {
                runCatching { audioManager.requestAudioFocus(focusRequest) }
                sysTts?.setSpeechRate(speechRate)
                sysTts?.setPitch(speechPitch)
                sentences.forEachIndexed { idx, s ->
                    val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    val uId = if (idx == sentences.lastIndex) "syn_full_final" else "syn_full_$idx"
                    sysTts?.speak(s, mode, null, uId)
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

        if (sentenceIndex == 0) {
            stopAudioPlaybackOnly()
            isPausedHold = false
            streamReceivingSentences = true
            pendingAutoListenAfterSpeak = isLiveSession && continuousHandsFree
            setSpeakingTurn(turnId)
        }

        if (useOnnxNow()) {
            val token = if (sentenceIndex == 0) synthToken.incrementAndGet() else synthToken.get()
            onnxQueue.add(clean to false)
            launchOnnxQueueDrain(token)
        } else {
            mainHandler.post {
                if (sentenceIndex == 0) {
                    runCatching { audioManager.requestAudioFocus(focusRequest) }
                    sysTts?.setSpeechRate(speechRate)
                    sysTts?.setPitch(speechPitch)
                }
                val mode = if (sentenceIndex == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                sysTts?.speak(clean, mode, null, "syn_stream_$sentenceIndex")
            }
        }
    }

    fun markStreamComplete(isLiveSession: Boolean, endsWithQuestion: Boolean) {
        streamReceivingSentences = false
        if (isLiveSession && (continuousHandsFree || endsWithQuestion)) {
            pendingAutoListenAfterSpeak = true
        }
        if (useOnnxNow()) {
            onnxQueue.add("" to true)
            launchOnnxQueueDrain(synthToken.get())
        } else {
            mainHandler.post {
                if (sysTts?.isSpeaking != true) {
                    stopSyntheticEnvelopePulse()
                    setSpeakingTurn(null)
                    onStateChanged("IDLE")
                    onAmplitudeChanged(0f)
                    if (pendingAutoListenAfterSpeak && !isPausedHold) {
                        pendingAutoListenAfterSpeak = false
                        mainHandler.postDelayed({ if (!isPausedHold) startListening() }, 320L)
                    }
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
                        if (!streamReceivingSentences || reachedFinalMarker) break
                        delay(35L)
                        continue
                    }
                    val (sentence, isLast) = item
                    if (isLast) reachedFinalMarker = true
                    if (sentence.isBlank()) {
                        if (isLast) break else continue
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
                    if (isLast && !streamReceivingSentences) break
                }

                runCatching {
                    track.stop()
                    track.release()
                }
                if (activeAudioTrack === track) activeAudioTrack = null

                if (synthToken.get() == expectedToken) {
                    mainHandler.post {
                        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
                        setSpeakingTurn(null)
                        onAmplitudeChanged(0f)
                        onStateChanged("IDLE")
                        val autoListen = pendingAutoListenAfterSpeak && !isPausedHold
                        pendingAutoListenAfterSpeak = false
                        if (autoListen) {
                            mainHandler.postDelayed({ if (!isPausedHold) startListening() }, 320L)
                        }
                    }
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    setSpeakingTurn(null)
                    onAmplitudeChanged(0f)
                    onStateChanged("IDLE")
                }
            } finally {
                onnxWorkerActive = false
            }
        }
    }

    private fun splitIntoNaturalSentences(text: String): List<String> {
        val parts = text.split(Regex("(?<=[.!?\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return if (parts.isEmpty()) listOf(text) else parts
    }

    private fun stopAudioPlaybackOnly() {
        synthToken.incrementAndGet()
        onnxQueue.clear()
        streamReceivingSentences = false
        pendingAutoListenAfterSpeak = false
        stopSyntheticEnvelopePulse()
        runCatching {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.release()
        }
        activeAudioTrack = null
        mainHandler.post {
            sysTts?.stop()
            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
            setSpeakingTurn(null)
            onAmplitudeChanged(0f)
        }
    }

    fun stopAll() {
        isPausedHold = true
        stopAudioPlaybackOnly()
        mainHandler.post {
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { recognizer?.cancel() }
            onStateChanged("IDLE")
            onAmplitudeChanged(0f)
        }
    }

    fun shutdown() {
        stopAll()
        engineScope.cancel()
        mainHandler.post {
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

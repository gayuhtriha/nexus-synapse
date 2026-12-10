package id.gayuh.nexus.synapse

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.speech.tts.TextToSpeech
import android.webkit.*
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.security.crypto.*
import kotlinx.coroutines.*
import java.util.*

import android.content.Context

internal fun executeSynapseTurnCoroutine(
    scope: CoroutineScope,
    cloud: SynapseCloudClient,
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    baseUrl: String,
    secret: String,
    rawCleanedQuestion: String,
    enrichedQuestion: String,
    useModel: String,
    gemSystemHint: String,
    priorPairs: List<Pair<Boolean, String>>,
    incognito: Boolean,
    requestPdfR2: Boolean,
    attachmentR2Key: String?,
    modality: String,
    sttAlternatives: List<String>,
    detectedInQ: List<DetectedLinkUi>,
    targetThreadId: String,
    assistantTurnId: String,
    shouldSpeakLive: Boolean,
    isLiveVoiceMode: Boolean,
    onSetReadingExternalLinks: (Boolean) -> Unit,
    onStreamPartialText: (String) -> Unit,
    onFinalizeTurn: (SynapseAskResult, String) -> Unit,
    onWikiGraphUpdated: (WikiGraphPayloadUi) -> Unit
) {
    scope.launch {
        onSetReadingExternalLinks(detectedInQ.isNotEmpty())
        val (clientPreviewsArr, detectedBadgesJson) = if (detectedInQ.isNotEmpty()) {
            SynapseClientLinkPrefetcher.prefetchResidentialLinkPreviewsJson(rawCleanedQuestion)
        } else {
            null to ""
        }
        onSetReadingExternalLinks(false)

        val res = runCatching {
            cloud.streamOrAsk3Cortex(
                baseUrl = baseUrl,
                secret = secret,
                question = enrichedQuestion,
                model = useModel,
                gemSystemHint = gemSystemHint,
                history = priorPairs,
                incognito = incognito,
                requestPdfR2 = requestPdfR2,
                r2Key = attachmentR2Key,
                modality = modality,
                sttAlternatives = sttAlternatives,
                clientLinkPreviews = clientPreviewsArr,
                onStreamDelta = onStreamPartialText,
                onStreamSentence = if (shouldSpeakLive) { sentence, idx ->
                    voiceEngine?.enqueueStreamSentence(assistantTurnId, sentence, idx, isLiveVoiceMode)
                } else null
            )
        }.getOrElse { SynapseAskResult("Kendala jaringan: ${it.message}", "Offline") }

        val finalLinksJson = res.linksReadJson.ifBlank { detectedBadgesJson }
        onFinalizeTurn(res, finalLinksJson)

        if (res.memoryBadge.isNotBlank() && secret.isNotBlank()) {
            launch { cloud.fetchWikiGraph(baseUrl, secret).onSuccess { onWikiGraphUpdated(it) } }
        }

        val asksOnboardingFollowUp = res.answer.trimEnd().endsWith("?")
        if (shouldSpeakLive) {
            if (res.streamedSentencesCount > 0) {
                voiceEngine?.markStreamComplete(assistantTurnId, res.answer, isLiveVoiceMode, asksOnboardingFollowUp)
            } else {
                voiceEngine?.speakFullTurn(assistantTurnId, res.answer, isLiveVoiceMode, asksOnboardingFollowUp && (isLiveVoiceMode && modality != "voice" || isLiveVoiceMode))
            }
        }
    }
}

internal fun downloadAndOpenR2VaultFileCoroutine(
    context: Context,
    scope: CoroutineScope,
    cloud: SynapseCloudClient,
    baseUrl: String,
    secret: String,
    art: SynapseR2Artifact,
    onShowToast: (String) -> Unit
) {
    onShowToast("Mengunduh ${art.fileName} dari Brankas R2...")
    scope.launch {
        cloud.downloadR2VaultFileToDownloads(baseUrl, secret, art.r2Key, art.downloadUrl, art.fileName)
            .onSuccess { (savedName, uri) ->
                onShowToast("Tersimpan di Unduhan/NexusSynapse: $savedName")
                runCatching {
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, art.mimeType.ifBlank { "application/pdf" })
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(viewIntent, "Buka $savedName"))
                }
            }
            .onFailure { e -> onShowToast(e.message ?: "Gagal mengunduh berkas R2") }
    }
}

internal fun refreshVaultAndGraphCoroutine(
    scope: CoroutineScope,
    cloud: SynapseCloudClient,
    baseUrl: String,
    secret: String,
    onSetLoading: (Boolean) -> Unit,
    onSnapshotLoaded: (VaultSnapshot) -> Unit,
    onGraphLoaded: (WikiGraphPayloadUi) -> Unit,
    onShowToast: (String) -> Unit
) {
    onSetLoading(true)
    scope.launch {
        val snapJob = launch {
            cloud.fetchVaultSnapshot(baseUrl, secret)
                .onSuccess { onSnapshotLoaded(it) }
                .onFailure { e -> onShowToast(e.message ?: "Gagal memuat brankas memori") }
        }
        val graphJob = launch {
            cloud.fetchWikiGraph(baseUrl, secret).onSuccess { onGraphLoaded(it) }
        }
        snapJob.join()
        graphJob.join()
        onSetLoading(false)
    }
}

internal fun uploadAttachmentToR2Coroutine(
    scope: CoroutineScope,
    cloud: SynapseCloudClient,
    uri: Uri,
    baseUrl: String,
    secret: String,
    onSetCopying: (Boolean) -> Unit,
    onAttachmentReady: (SynapseAttachment?) -> Unit,
    onJobFinished: () -> Unit,
    onShowToast: (String) -> Unit
): Job = scope.launch {
    onSetCopying(true)
    try {
        onAttachmentReady(cloud.copyAndPrepareAttachment(uri, baseUrl, secret))
        onShowToast("Lampiran siap dikirim")
    } catch (_: CancellationException) {
        onAttachmentReady(null)
        onShowToast("Unggahan dibatalkan")
    } catch (e: Throwable) {
        onAttachmentReady(null)
        onShowToast(e.message ?: "Gagal memproses lampiran")
    } finally {
        onSetCopying(false)
        onJobFinished()
    }
}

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

@Composable
internal fun NexusSynapseOverlaysHost(
    pal: SynapseSurfacePalette,
    prefs: SharedPreferences,
    cloud: SynapseCloudClient,
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    secret: String,
    onSecretChange: (String) -> Unit,
    activeThread: SynapseChatThread,
    isSending: Boolean,
    voiceState: String,
    voiceAmplitude01: Float,
    speakingTurnId: String?,
    partialCaption: String,
    showLiveOverlay: Boolean,
    onCloseLiveOverlay: () -> Unit,
    onGoHome: () -> Unit,
    handsFreeLive: Boolean,
    onToggleHandsFreeLive: () -> Unit,
    onStartListening: () -> Unit,
    canvasPreview: Pair<String, String>?,
    onOpenCanvas: (String, String) -> Unit,
    onCloseCanvasPreview: () -> Unit,
    pinDialogDraft: Pair<String, String>?,
    onSetPinDialogDraft: (Pair<String, String>?) -> Unit,
    showMemoryExplorer: Boolean,
    onCloseMemoryExplorer: () -> Unit,
    vaultInitialTab: Int,
    vaultSnapshot: VaultSnapshot?,
    wikiGraphPayload: WikiGraphPayloadUi?,
    onWikiGraphPayloadChange: (WikiGraphPayloadUi) -> Unit,
    isLoadingVault: Boolean,
    onIsLoadingVaultChange: (Boolean) -> Unit,
    vaultSearchQuery: String,
    onVaultSearchQueryChange: (String) -> Unit,
    onRefreshVaultExplorer: () -> Unit,
    onDownloadR2Artifact: (SynapseR2Artifact) -> Unit,
    onSubmitPromptSimple: (String) -> Unit,
    showSettings: Boolean,
    onCloseSettings: () -> Unit,
    vaultSummaryText: String,
    onVaultSummaryTextChange: (String) -> Unit,
    onCoachPulseChange: (ProactiveCoachPulse) -> Unit,
    preferOnnxTts: Boolean,
    onPreferOnnxTtsChange: (Boolean) -> Unit,
    autoReadChatTts: Boolean,
    onAutoReadChatTtsChange: (Boolean) -> Unit,
    ttsRate: Float,
    onTtsRateChange: (Float) -> Unit,
    ttsPitch: Float,
    onTtsPitchChange: (Float) -> Unit,
    onnxInstalled: Boolean,
    onOnnxInstalledChange: (Boolean) -> Unit,
    onnxVerifiedReady: Boolean,
    onnxLiveDiagnostics: String,
    isDownloadingOnnx: Boolean,
    onIsDownloadingOnnxChange: (Boolean) -> Unit,
    onnxDownloadPct: Int,
    onOnnxDownloadPctChange: (Int) -> Unit,
    onnxDownloadStatus: String,
    onOnnxDownloadStatusChange: (String) -> Unit,
    proactivePushEnabled: Boolean,
    onProactivePushEnabledChange: (Boolean) -> Unit,
    showNotificationRules: Boolean = false,
    onOpenNotificationRules: () -> Unit = {},
    onCloseNotificationRules: () -> Unit = {},
    onRequestNotifPermission: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val isDaylightTheme = pal.isDaylightTheme
    val bgApp = pal.bgApp
    val bgCard = pal.bgCard
    val bgSubtle = pal.bgSubtle
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val emerald = pal.emerald
    val amber = pal.amber
    val borderCol = pal.borderCol

    SynapseModalOverlays(
        pal = pal,
        showLiveOverlay = showLiveOverlay,
        onCloseLiveOverlay = onCloseLiveOverlay,
        onGoHome = onGoHome,
        handsFreeLive = handsFreeLive,
        onToggleHandsFreeLive = onToggleHandsFreeLive,
        activeThread = activeThread,
        voiceState = voiceState,
        isSending = isSending,
        voiceAmplitude01 = voiceAmplitude01,
        partialCaption = partialCaption,
        voiceEngine = voiceEngine,
        onStartListening = onStartListening,
        canvasPreview = canvasPreview,
        onCloseCanvasPreview = onCloseCanvasPreview,
        pinDialogDraft = pinDialogDraft,
        onDismissPinDialog = { onSetPinDialogDraft(null) },
        onConfirmPinGlobal = { targetScope, toSave ->
            onSetPinDialogDraft(null)
            scope.launch {
                val ok = cloud.addOrPinHabit(baseUrl, secret, targetScope, toSave, pinned = true)
                onShowToast(if (ok) "Tersimpan di Memori Global ($targetScope)" else "Gagal menyimpan memori")
            }
        },
        onShowToast = onShowToast
    )

    if (showMemoryExplorer) {
        ThreeLayerVaultExplorerSheet(
            initialTab = vaultInitialTab,
            snapshot = vaultSnapshot,
            wikiGraph = wikiGraphPayload,
            isDaylightTheme = isDaylightTheme,
            isLoading = isLoadingVault,
            searchQuery = vaultSearchQuery,
            onSearchChange = onVaultSearchQueryChange,
            bgApp = bgApp,
            bgCard = bgCard,
            bgSubtle = bgSubtle,
            ink1 = ink1,
            ink2 = ink2,
            accent = accent,
            emerald = emerald,
            amber = amber,
            borderCol = borderCol,
            onClose = onCloseMemoryExplorer,
            onGoHome = onGoHome,
            onRefresh = onRefreshVaultExplorer,
            onAddMemory = { domain, fact -> onSetPinDialogDraft(domain to fact) },
            onConsolidate = {
                onIsLoadingVaultChange(true)
                scope.launch {
                    val msg = cloud.consolidateVault(baseUrl, secret)
                    onShowToast(msg)
                    onRefreshVaultExplorer()
                }
            },
            onTogglePin = { item ->
                scope.launch {
                    if (cloud.togglePinHabit(baseUrl, secret, item.id, !item.pinned)) onRefreshVaultExplorer()
                }
            },
            onEditHabit = { item, newFact ->
                scope.launch {
                    if (cloud.editOrArchiveHabit(baseUrl, secret, item, newCleanFact = newFact, active = true)) {
                        onShowToast("Memori diperbarui ke v${item.version + 1}")
                        onRefreshVaultExplorer()
                    }
                }
            },
            onDeleteHabit = { item ->
                scope.launch {
                    if (cloud.editOrArchiveHabit(baseUrl, secret, item, active = false)) {
                        onShowToast("Memori dihapus")
                        onRefreshVaultExplorer()
                    }
                }
            },
            onArchiveVector = { vec ->
                scope.launch {
                    if (cloud.editOrArchiveVaultItem(baseUrl, secret, vec.id, isActive = false)) {
                        onShowToast("Vektor diarsipkan")
                        onRefreshVaultExplorer()
                    }
                }
            },
            onDownloadR2Artifact = onDownloadR2Artifact,
            onCompileNewWikiTopic = { topic, notes ->
                onIsLoadingVaultChange(true)
                onShowToast("Mengompilasi halaman Wiki & merajut Wikilinks...")
                scope.launch {
                    cloud.compileWikiTopic(baseUrl, secret, topic, notes)
                        .onSuccess { g ->
                            onWikiGraphPayloadChange(g)
                            onShowToast("Halaman [[$topic]] terhubung ke Peta Konstelasi!")
                        }
                        .onFailure { e -> onShowToast(e.message ?: "Gagal kompilasi Wiki") }
                    onIsLoadingVaultChange(false)
                }
            },
            onSaveEditedWikiMarkdown = { node, newMd ->
                onIsLoadingVaultChange(true)
                scope.launch {
                    cloud.saveWikiMarkdown(baseUrl, secret, node, newMd)
                        .onSuccess { g ->
                            onWikiGraphPayloadChange(g)
                            onShowToast("Halaman [[${node.title}]] & tautan diperbarui!")
                        }
                        .onFailure { e -> onShowToast(e.message ?: "Gagal menyimpan Markdown") }
                    onIsLoadingVaultChange(false)
                }
            },
            onExportObsidianZip = { g ->
                onShowToast("Mengekspor paket ZIP Vault Obsidian (+ Konstelasi.canvas & Brankas.base)...")
                scope.launch {
                    SynapseWikiGraphParser.exportObsidianVaultZip(context, g)
                        .onSuccess { (zipName, uri) ->
                            onShowToast("Tersimpan di Unduhan/NexusSynapse: $zipName")
                            runCatching {
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/zip"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "Bagikan / Buka $zipName"))
                            }
                        }
                        .onFailure { e -> onShowToast(e.message ?: "Gagal ekspor ZIP Obsidian") }
                }
            },
            onSpeakWikiText = { id, mdText ->
                voiceEngine?.speakFullTurn(id, mdText, false)
            },
            onAskChatAboutTopic = { promptText ->
                onCloseMemoryExplorer()
                onSubmitPromptSimple(promptText)
            },
            onOpenCanvas = onOpenCanvas,
            onCopyText = { txt, msg ->
                clipboard.setText(AnnotatedString(txt))
                onShowToast(msg)
            }
        )
    }

    SynapseSettingsStudioOverlay(
        pal = pal,
        showSettings = showSettings,
        onCloseSettings = onCloseSettings,
        prefs = prefs,
        cloud = cloud,
        voiceEngine = voiceEngine,
        baseUrl = baseUrl,
        onBaseUrlChange = onBaseUrlChange,
        secret = secret,
        onSecretChange = onSecretChange,
        vaultSummaryText = vaultSummaryText,
        onVaultSummaryTextChange = onVaultSummaryTextChange,
        onCoachPulseChange = onCoachPulseChange,
        preferOnnxTts = preferOnnxTts,
        onPreferOnnxTtsChange = onPreferOnnxTtsChange,
        autoReadChatTts = autoReadChatTts,
        onAutoReadChatTtsChange = onAutoReadChatTtsChange,
        ttsRate = ttsRate,
        onTtsRateChange = onTtsRateChange,
        ttsPitch = ttsPitch,
        onTtsPitchChange = onTtsPitchChange,
        onnxInstalled = onnxInstalled,
        onOnnxInstalledChange = onOnnxInstalledChange,
        onnxVerifiedReady = onnxVerifiedReady,
        onnxLiveDiagnostics = onnxLiveDiagnostics,
        isDownloadingOnnx = isDownloadingOnnx,
        onIsDownloadingOnnxChange = onIsDownloadingOnnxChange,
        onnxDownloadPct = onnxDownloadPct,
        onOnnxDownloadPctChange = onOnnxDownloadPctChange,
        onnxDownloadStatus = onnxDownloadStatus,
        onOnnxDownloadStatusChange = onOnnxDownloadStatusChange,
        speakingTurnId = speakingTurnId,
        voiceState = voiceState,
        proactivePushEnabled = proactivePushEnabled,
        onProactivePushEnabledChange = onProactivePushEnabledChange,
        onRequestNotifPermission = onRequestNotifPermission,
        onOpenNotificationRules = onOpenNotificationRules,
        onShowToast = onShowToast
    )

    if (showNotificationRules) {
        SynapseNotificationRulesOverlay(
            pal = pal,
            prefs = prefs,
            onClose = onCloseNotificationRules,
            onRequestNotifPermission = onRequestNotifPermission,
            onShowToast = onShowToast
        )
    }
}

package id.gayuh.nexus.synapse

import android.content.Intent
import android.content.SharedPreferences
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun SynapseSettingsStudioOverlay(
    pal: SynapseSurfacePalette,
    showSettings: Boolean,
    onCloseSettings: () -> Unit,
    prefs: SharedPreferences,
    cloud: SynapseCloudClient,
    voiceEngine: SynapseDualNeuralVoiceEngine?,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    secret: String,
    onSecretChange: (String) -> Unit,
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
    speakingTurnId: String?,
    voiceState: String,
    proactivePushEnabled: Boolean,
    onProactivePushEnabledChange: (Boolean) -> Unit,
    onRequestNotifPermission: () -> Unit,
    onOpenNotificationRules: () -> Unit = {},
    onShowToast: (String) -> Unit
) {
    if (!showSettings) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sysVoices = remember(showSettings) { voiceEngine?.listOfflineIndonesianVoices().orEmpty() }
    var selectedSysVoice by remember { mutableStateOf(prefs.getString("tts_sys_voice_id", "").orEmpty()) }
    val needsOnnxRepair = voiceEngine?.onnxNeedsRepair == true
    val isTestingAudio = speakingTurnId == "tts_test" && voiceState == "SPEAKING"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgApp)
            .horizontalMenuSwipe(onSwipeRight = onCloseSettings)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(SynapseSpaceTokens.minTouch)
                        .calmCardSurface(pal = pal, cornerRadius = 24.dp)
                        .clickable { onCloseSettings() },
                    contentAlignment = Alignment.Center
                ) {
                    SynapseVectorIcon(glyph = SynapseGlyph.ARROW_LEFT, tint = pal.ink1, size = 20.dp)
                }
                Column {
                    Text(
                        text = "Setelan",
                        color = pal.ink1,
                        style = SynapseTypeTokens.Display
                    )
                    Text(
                        text = "Nexus Synapse v1.4.1 · Backend v2.0.0",
                        color = pal.ink2,
                        style = SynapseTypeTokens.Meta
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Button(
                modifier = Modifier.height(SynapseSpaceTokens.minTouch),
                colors = ButtonDefaults.buttonColors(
                    containerColor = pal.accent,
                    contentColor = pal.onAccent
                ),
                onClick = {
                    prefs.edit()
                        .putString("base_url", baseUrl.trim())
                        .putString("hmac_secret", secret.trim())
                        .putBoolean("tts_prefer_onnx", preferOnnxTts)
                        .putBoolean("tts_auto_read", autoReadChatTts)
                        .putFloat("tts_speech_rate", ttsRate)
                        .putFloat("tts_speech_pitch", ttsPitch)
                        .putString("tts_sys_voice_id", selectedSysVoice)
                        .putBoolean("proactive_push_enabled", proactivePushEnabled)
                        .apply()
                    voiceEngine?.preferOnnxEngine = preferOnnxTts
                    voiceEngine?.speechRate = ttsRate
                    voiceEngine?.speechPitch = ttsPitch
                    if (selectedSysVoice.isNotBlank()) voiceEngine?.selectSystemVoice(selectedSysVoice)
                    SynapseProactiveCoachWorker.scheduleAutonomousCoach(context, proactivePushEnabled)
                    onCloseSettings()
                    onShowToast("Konfigurasi tersimpan")
                }
            ) {
                Text("Simpan", style = SynapseTypeTokens.LabelStrong)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Koneksi Cloud & Kuota",
                color = pal.ink1,
                style = SynapseTypeTokens.Title
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = onBaseUrlChange,
                label = { Text("Endpoint TriCore Nexus", style = SynapseTypeTokens.Meta) },
                textStyle = SynapseTypeTokens.Label,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = secret,
                onValueChange = onSecretChange,
                label = { Text("Kunci perangkat Cloud", style = SynapseTypeTokens.Meta) },
                textStyle = SynapseTypeTokens.Label,
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = vaultSummaryText,
                style = SynapseTypeTokens.Label,
                color = pal.ink2
            )
            OutlinedButton(
                modifier = Modifier.height(SynapseSpaceTokens.minTouch),
                onClick = {
                    scope.launch {
                        onVaultSummaryTextChange(cloud.fetchVaultSummary(baseUrl, secret))
                        cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).onSuccess { onCoachPulseChange(it) }
                    }
                }
            ) {
                Text("Uji koneksi & muat status", style = SynapseTypeTokens.LabelStrong)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Suara Neural Lokal",
                color = pal.ink1,
                style = SynapseTypeTokens.Title
            )
            Text(
                text = "Mesin aktif: ${voiceEngine?.activeEngineBadge() ?: "Neural Lokal"}",
                color = pal.ink1,
                style = SynapseTypeTokens.LabelStrong
            )
            Text(
                text = onnxLiveDiagnostics,
                color = if (onnxVerifiedReady) pal.emerald else if (needsOnnxRepair) pal.amber else pal.ink2,
                style = SynapseTypeTokens.Label
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Prioritaskan mesin .ONNX mandiri",
                        color = pal.ink1,
                        style = SynapseTypeTokens.BodyMedium
                    )
                    Text(
                        text = "Sherpa-ONNX Piper VITS offline dengan fallback suara sistem",
                        color = pal.ink2,
                        style = SynapseTypeTokens.Meta
                    )
                }
                Switch(
                    checked = preferOnnxTts,
                    onCheckedChange = {
                        onPreferOnnxTtsChange(it)
                        voiceEngine?.preferOnnxEngine = it
                    }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = when {
                        onnxInstalled && onnxVerifiedReady -> "Paket suara .ONNX Bahasa Indonesia aktif (22.05 kHz)"
                        onnxInstalled && needsOnnxRepair -> "Paket .ONNX perlu diperbaiki"
                        onnxInstalled -> "Memverifikasi paket .ONNX..."
                        else -> "Paket suara .ONNX Bahasa Indonesia (~64 MB)"
                    },
                    color = if (onnxInstalled && onnxVerifiedReady) pal.emerald else if (needsOnnxRepair) pal.amber else pal.ink1,
                    style = SynapseTypeTokens.LabelStrong
                )
                if (onnxDownloadStatus.isNotBlank()) {
                    Text(onnxDownloadStatus, color = pal.ink2, style = SynapseTypeTokens.Meta)
                }
                if (isDownloadingOnnx) {
                    LinearProgressIndicator(
                        progress = { (onnxDownloadPct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!onnxInstalled || needsOnnxRepair) {
                        Button(
                            enabled = !isDownloadingOnnx,
                            modifier = Modifier.weight(1f).height(SynapseSpaceTokens.minTouch),
                            onClick = {
                                onIsDownloadingOnnxChange(true)
                                onOnnxDownloadPctChange(1)
                                voiceEngine?.downloadIndonesianOnnxModel(
                                    onProgress = { pct, st ->
                                        onOnnxDownloadPctChange(pct)
                                        onOnnxDownloadStatusChange(st)
                                    },
                                    onDone = { ok, msg ->
                                        onIsDownloadingOnnxChange(false)
                                        onOnnxInstalledChange(ok || (voiceEngine?.isOnnxModelInstalled() == true))
                                        onOnnxDownloadStatusChange(msg)
                                        onShowToast(msg)
                                    }
                                )
                            }
                        ) {
                            Text(
                                text = if (needsOnnxRepair) "Perbaiki .ONNX" else "Unduh .ONNX",
                                style = SynapseTypeTokens.LabelStrong
                            )
                        }
                    } else {
                        OutlinedButton(
                            modifier = Modifier.weight(1f).height(SynapseSpaceTokens.minTouch),
                            onClick = {
                                voiceEngine?.deleteIndonesianOnnxModel()
                                onOnnxInstalledChange(false)
                                onOnnxDownloadStatusChange("Model .onnx dihapus; aktif memakai suara offline sistem.")
                            }
                        ) {
                            Text("Hapus .ONNX", style = SynapseTypeTokens.Label)
                        }
                    }

                    Button(
                        modifier = Modifier.weight(1f).height(SynapseSpaceTokens.minTouch),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isTestingAudio) pal.danger else pal.accent,
                            contentColor = pal.onAccent
                        ),
                        onClick = {
                            if (isTestingAudio) {
                                voiceEngine?.stopAll()
                            } else {
                                voiceEngine?.speechRate = ttsRate
                                voiceEngine?.speechPitch = ttsPitch
                                voiceEngine?.speakFullTurn(
                                    "tts_test",
                                    "Halo Gayuh, suara neural lokal Nexus Synapse berjalan jernih tanpa memakai kuota cloud.",
                                    false
                                )
                            }
                        }
                    ) {
                        Text(
                            text = if (isTestingAudio) "Hentikan" else "Uji suara",
                            style = SynapseTypeTokens.LabelStrong
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Kecepatan bicara", color = pal.ink1, style = SynapseTypeTokens.Label)
                Text("${"%.2f".format(Locale.US, ttsRate)}x", color = pal.ink2, style = SynapseTypeTokens.MetaStrong)
            }
            Slider(
                value = ttsRate,
                onValueChange = { onTtsRateChange(it); voiceEngine?.speechRate = it },
                valueRange = 0.85f..1.35f
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Nada suara sistem", color = pal.ink1, style = SynapseTypeTokens.Label)
                Text("${"%.2f".format(Locale.US, ttsPitch)}x", color = pal.ink2, style = SynapseTypeTokens.MetaStrong)
            }
            Slider(
                value = ttsPitch,
                onValueChange = { onTtsPitchChange(it); voiceEngine?.speechPitch = it },
                valueRange = 0.85f..1.15f
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Bacakan jawaban otomatis", color = pal.ink1, style = SynapseTypeTokens.BodyMedium)
                Switch(checked = autoReadChatTts, onCheckedChange = onAutoReadChatTtsChange)
            }

            if (sysVoices.isNotEmpty()) {
                Text(
                    text = "Suara offline sistem (${sysVoices.size})",
                    color = pal.ink2,
                    style = SynapseTypeTokens.MetaStrong
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sysVoices.take(8)) { sv ->
                        val sel = sv.id == selectedSysVoice
                        Box(
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .clip(CircleShape)
                                .background(if (sel) pal.accent.copy(alpha = 0.14f) else pal.bgSubtle)
                                .border(1.dp, if (sel) pal.accent else pal.borderCol, CircleShape)
                                .clickable {
                                    selectedSysVoice = sv.id
                                    voiceEngine?.selectSystemVoice(sv.id)
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = sv.label,
                                color = if (sel) pal.accent else pal.ink1,
                                style = if (sel) SynapseTypeTokens.MetaStrong else SynapseTypeTokens.Meta
                            )
                        }
                    }
                }
            }

            OutlinedButton(
                modifier = Modifier.height(SynapseSpaceTokens.minTouch),
                onClick = {
                    runCatching {
                        context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                    }.onFailure { onShowToast("Menu suara sistem tidak tersedia di perangkat ini") }
                }
            ) {
                Text("Kelola suara offline sistem", style = SynapseTypeTokens.Label)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SynapseVectorIcon(glyph = SynapseGlyph.BELL, tint = pal.ink2, size = 18.dp)
                Text(
                    text = "Notifikasi Fokus Harian",
                    color = pal.ink1,
                    style = SynapseTypeTokens.Title
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Ringkasan fokus pagi otonom",
                        color = pal.ink1,
                        style = SynapseTypeTokens.BodyMedium
                    )
                    Text(
                        text = "Saran ritme 08:00 WIB dan pengingat pemulihan saat kelelahan naik",
                        color = pal.ink2,
                        style = SynapseTypeTokens.Meta
                    )
                }
                Switch(
                    checked = proactivePushEnabled,
                    onCheckedChange = {
                        onProactivePushEnabledChange(it)
                        if (it) onRequestNotifPermission()
                        SynapseProactiveCoachWorker.scheduleAutonomousCoach(context, it)
                    }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    modifier = Modifier.weight(1f).height(SynapseSpaceTokens.minTouch),
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent),
                    onClick = onOpenNotificationRules
                ) {
                    Text("Kelola Aturan Notifikasi", style = SynapseTypeTokens.LabelStrong)
                }
                OutlinedButton(
                    modifier = Modifier.height(SynapseSpaceTokens.minTouch),
                    onClick = {
                        onRequestNotifPermission()
                        prefs.edit().putString("base_url", baseUrl.trim()).putString("hmac_secret", secret.trim()).apply()
                        SynapseProactiveCoachWorker.triggerImmediateCoachTest(context)
                        onShowToast("Mengirim uji notifikasi fokus...")
                    }
                ) {
                    Text("Uji Fokus", style = SynapseTypeTokens.Label)
                }
            }
        }
    }
}

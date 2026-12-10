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
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDaylightTheme = pal.isDaylightTheme
    val bgApp = pal.bgApp
    val bgSubtle = pal.bgSubtle
    val ink1 = pal.ink1
    val ink2 = pal.ink2
    val accent = pal.accent
    val emerald = pal.emerald
    val amber = pal.amber
    val borderCol = pal.borderCol
            // 8. FULL-SCREEN SETTINGS & REPAIRED SHERPA-ONNX LOCAL NEURAL TTS STUDIO ($0)
            if (showSettings) {
                val sysVoices = remember(showSettings) { voiceEngine?.listOfflineIndonesianVoices().orEmpty() }
                var selectedSysVoice by remember { mutableStateOf(prefs.getString("tts_sys_voice_id", "").orEmpty()) }
                val needsOnnxRepair = voiceEngine?.onnxNeedsRepair == true
                val isTestingAudio = speakingTurnId == "tts_test" && voiceState == "SPEAKING"

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgApp)
                        .systemBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(15.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Nexus Synapse v1.3.2", color = ink1, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = "Liquid Glass UI · Humanizer Indonesia · Local ONNX TTS · 60fps Wiki Graph · Backend v1.9.0",
                                color = ink2,
                                fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            modifier = Modifier.height(46.dp),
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
                            Text("Simpan", fontSize = 14.8.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Section A: Cloud & Wallet Telemetry
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 8.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("KONEKSI CLOUD & TELEMETRI KUOTA", color = accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = onBaseUrlChange,
                            label = { Text("Endpoint TriCore Nexus") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = secret,
                            onValueChange = onSecretChange,
                            label = { Text("DEVICE_HMAC_SECRET atau BIOLAB_SYNC_TOKEN") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(vaultSummaryText, fontSize = 13.8.sp, color = emerald, fontWeight = FontWeight.Medium)
                        OutlinedButton(
                            modifier = Modifier.height(46.dp),
                            onClick = {
                                scope.launch {
                                    onVaultSummaryTextChange(cloud.fetchVaultSummary(baseUrl, secret))
                                    cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).onSuccess { onCoachPulseChange(it) }
                                }
                            }
                        ) {
                            Text("Uji Koneksi & Muat Status Memori", fontSize = 13.8.sp)
                        }
                    }

                    // Section B: Repaired Dual-Engine Local Neural TTS Studio ($0 / PCM-16 Media Stream)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 8.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("STUDIO TTS NEURAL LOKAL (\$0 / 0 TOKEN API)", color = emerald, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Mesin Aktif: ${voiceEngine?.activeEngineBadge() ?: "Neural Lokal"}",
                            color = ink1,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = onnxLiveDiagnostics,
                            color = if (onnxVerifiedReady) emerald else if (needsOnnxRepair) amber else ink2,
                            fontSize = 13.4.sp,
                            lineHeight = 19.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Prioritaskan Mesin Neural .ONNX Mandiri", color = ink1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("Sherpa-ONNX Piper VITS PCM-16 Media Stream + auto-fallback neural sistem", color = ink2, fontSize = 13.sp)
                            }
                            Switch(
                                checked = preferOnnxTts,
                                onCheckedChange = {
                                    onPreferOnnxTtsChange(it)
                                    voiceEngine?.preferOnnxEngine = it
                                }
                            )
                        }

                        // ONNX Model Pack Installer & 1-Tap Self-Repair Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(bgSubtle)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Text(
                                text = when {
                                    onnxInstalled && onnxVerifiedReady -> "Paket Suara Neural .ONNX Bahasa Indonesia: TERVERIFIKASI AKTIF (PCM-16 22.05 kHz)"
                                    onnxInstalled && needsOnnxRepair -> "Paket .ONNX Lama Perlu Diperbaiki (Tautan Fonem 0-Byte Terdeteksi)"
                                    onnxInstalled -> "Paket .ONNX Terpasang — Memuat & Memverifikasi Fonem..."
                                    else -> "Paket Suara Neural .ONNX Bahasa Indonesia (Piper VITS id_ID · ~64 MB)"
                                },
                                color = if (onnxInstalled && onnxVerifiedReady) emerald else if (needsOnnxRepair) amber else ink1,
                                fontSize = 14.2.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (onnxDownloadStatus.isNotBlank()) {
                                Text(onnxDownloadStatus, color = ink2, fontSize = 13.2.sp)
                            }
                            if (isDownloadingOnnx) {
                                LinearProgressIndicator(
                                    progress = { (onnxDownloadPct / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (!onnxInstalled || needsOnnxRepair) {
                                    Button(
                                        enabled = !isDownloadingOnnx,
                                        modifier = Modifier.weight(1f).height(46.dp),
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
                                            text = if (needsOnnxRepair) "Perbaiki Paket .ONNX" else "Unduh .ONNX Offline",
                                            fontSize = 13.8.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                } else {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        onClick = {
                                            voiceEngine?.deleteIndonesianOnnxModel()
                                            onOnnxInstalledChange(false)
                                            onOnnxDownloadStatusChange("Model .onnx dihapus; aktif memakai suara neural offline sistem.")
                                        }
                                    ) {
                                        Text("Hapus .ONNX", fontSize = 13.5.sp)
                                    }
                                }

                                Button(
                                    modifier = Modifier.weight(1f).height(46.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isTestingAudio) Color(0xFFE11D48) else emerald
                                    ),
                                    onClick = {
                                        if (isTestingAudio) {
                                            voiceEngine?.stopAll()
                                        } else {
                                            voiceEngine?.speechRate = ttsRate
                                            voiceEngine?.speechPitch = ttsPitch
                                            voiceEngine?.speakFullTurn(
                                                "tts_test",
                                                "Halo Gayuh, suara neural lokal Nexus Synapse sekarang berjalan jernih melalui jalur media PCM enam belas bit tanpa memakan token cloud.",
                                                false
                                            )
                                        }
                                    }
                                ) {
                                    Text(
                                        text = if (isTestingAudio) "Hentikan Uji" else "Uji Suara Lokal",
                                        fontSize = 13.8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        Text("Kecepatan Bicara: ${"%.2f".format(Locale.US, ttsRate)}x", color = ink1, fontSize = 14.2.sp, fontWeight = FontWeight.Medium)
                        Slider(
                            value = ttsRate,
                            onValueChange = { onTtsRateChange(it); voiceEngine?.speechRate = it },
                            valueRange = 0.85f..1.35f
                        )

                        Text("Nada Suara (Pitch Sistem): ${"%.2f".format(Locale.US, ttsPitch)}x", color = ink1, fontSize = 14.2.sp, fontWeight = FontWeight.Medium)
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
                            Text("Bacakan Jawaban Teks Otomatis", color = ink1, fontSize = 15.sp)
                            Switch(checked = autoReadChatTts, onCheckedChange = onAutoReadChatTtsChange)
                        }

                        if (sysVoices.isNotEmpty()) {
                            Text("Karakter Suara Neural Sistem (${sysVoices.size} tersedia):", color = ink2, fontSize = 13.4.sp)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(sysVoices.take(8)) { sv ->
                                    val sel = sv.id == selectedSysVoice
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (sel) accent.copy(alpha = 0.18f) else bgSubtle)
                                            .border(1.dp, if (sel) accent else borderCol, CircleShape)
                                            .clickable {
                                                selectedSysVoice = sv.id
                                                voiceEngine?.selectSystemVoice(sv.id)
                                            }
                                            .padding(horizontal = 14.dp, vertical = 8.dp)
                                    ) {
                                        Text(sv.label, color = if (sel) accent else ink1, fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            modifier = Modifier.height(46.dp),
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                                }.onFailure { onShowToast("Menu suara sistem tidak tersedia di perangkat ini") }
                            }
                        ) {
                            Text("Buka Paket Suara Offline Sistem Android", fontSize = 13.5.sp)
                        }
                    }

                    // Section C: Autonomous Morning Focus & Unfit Trend Push Notifications
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(isDaylight = isDaylightTheme, cornerRadius = 22.dp, elevation = 8.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SynapseVectorIcon(SynapseGlyph.BELL, amber, size = 16.dp)
                            Text("NOTIFIKASI OTONOM FOKUS PAGI & TREN FISIOLOGI", color = amber, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Push Notification Fokus Kerja Otonom", color = ink1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("Rekomendasi jendela fokus 08:00 WIB & peringatan saat ada tren kurang fit", color = ink2, fontSize = 13.sp)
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
                        OutlinedButton(
                            modifier = Modifier.height(46.dp),
                            onClick = {
                                onRequestNotifPermission()
                                prefs.edit().putString("base_url", baseUrl.trim()).putString("hmac_secret", secret.trim()).apply()
                                SynapseProactiveCoachWorker.triggerImmediateCoachTest(context)
                                onShowToast("Mengirim uji notifikasi fokus otonom...")
                            }
                        ) {
                            Text("Kirim Uji Push Notification Fokus Sekarang", fontSize = 13.8.sp)
                        }
                    }
                }
            }
}

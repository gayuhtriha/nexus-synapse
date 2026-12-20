package id.gayuh.nexus.synapse

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import java.util.UUID

@Composable
internal fun SynapseNotificationRulesOverlay(
    pal: SynapseSurfacePalette,
    prefs: SharedPreferences,
    onClose: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    var rules by remember { mutableStateOf(SynapseNotificationRulesEngine.loadRules(prefs)) }
    var quietHours by remember { mutableStateOf(SynapseNotificationRulesEngine.loadQuietHours(prefs)) }
    var editingRule by remember { mutableStateOf<NotificationRule?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    fun persistRules(next: List<NotificationRule>) {
        rules = next
        SynapseNotificationRulesEngine.saveRules(prefs, next)
        val hasEnabled = next.any { it.enabled }
        SynapseProactiveCoachWorker.scheduleRulesPolling(context, hasEnabled)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgApp)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Editorial Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(SynapseSpaceTokens.minTouch)
                            .clip(CircleShape)
                            .background(pal.bgSubtle)
                            .clickable { onClose() },
                        contentAlignment = Alignment.Center
                    ) {
                        SynapseVectorIcon(glyph = SynapseGlyph.ARROW_LEFT, tint = pal.ink1, size = 20.dp)
                    }
                    Column {
                        Text(
                            text = "Aturan Notifikasi",
                            color = pal.ink1,
                            style = SynapseTypeTokens.Title
                        )
                        Text(
                            text = "Otomasi proaktif · WIB (Asia/Jakarta)",
                            color = pal.ink2,
                            style = SynapseTypeTokens.Meta
                        )
                    }
                }
                Button(
                    modifier = Modifier.height(40.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    onClick = {
                        editingRule = null
                        showEditor = true
                    }
                ) {
                    Text("+ Tambah", style = SynapseTypeTokens.LabelStrong)
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Quiet Hours Card
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Jam Hening (Quiet Hours)",
                                color = pal.ink1,
                                style = SynapseTypeTokens.BodyMedium
                            )
                            Text(
                                text = "${quietHours.formatRange()} · Menahan polling pasca-aktivitas",
                                color = pal.ink2,
                                style = SynapseTypeTokens.Meta
                            )
                        }
                        Switch(
                            checked = quietHours.enabled,
                            onCheckedChange = {
                                val next = quietHours.copy(enabled = it)
                                quietHours = next
                                SynapseNotificationRulesEngine.saveQuietHours(prefs, next)
                            }
                        )
                    }
                }

                items(rules, key = { it.id }) { rule ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .calmCardSurface(pal = pal, cornerRadius = 16.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(pal.bgSubtle)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = rule.triggerType.labelId,
                                        color = if (rule.enabled) pal.accent else pal.ink2,
                                        style = SynapseTypeTokens.MetaStrong
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = rule.name,
                                    color = pal.ink1,
                                    style = SynapseTypeTokens.BodyMedium
                                )
                                Text(
                                    text = rule.formatScheduleSummary(),
                                    color = pal.ink2,
                                    style = SynapseTypeTokens.Meta
                                )
                            }
                            Switch(
                                checked = rule.enabled,
                                onCheckedChange = { checked ->
                                    if (checked) onRequestNotifPermission()
                                    val next = rules.map { if (it.id == rule.id) it.copy(enabled = checked) else it }
                                    persistRules(next)
                                }
                            )
                        }

                        if (rule.promptInstruction.isNotBlank()) {
                            Text(
                                text = rule.promptInstruction,
                                color = pal.ink2,
                                style = SynapseTypeTokens.Meta,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = if (rule.lastRunWib.isNotBlank()) "Terakhir jalan: ${rule.lastRunWib}" else "Terakhir jalan: Belum pernah",
                            color = pal.inkMuted,
                            style = SynapseTypeTokens.Meta
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f).height(38.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                onClick = {
                                    onRequestNotifPermission()
                                    SynapseProactiveCoachWorker.triggerRuleTestFire(context, rule.id)
                                    onShowToast("Menguji aturan \"${rule.name}\"...")
                                }
                            ) {
                                Text("Uji Sekarang", style = SynapseTypeTokens.MetaStrong)
                            }
                            OutlinedButton(
                                modifier = Modifier.height(38.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                onClick = {
                                    editingRule = rule
                                    showEditor = true
                                }
                            ) {
                                Text("Edit", style = SynapseTypeTokens.MetaStrong)
                            }
                            OutlinedButton(
                                modifier = Modifier.height(38.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                onClick = {
                                    val next = rules.filterNot { it.id == rule.id }
                                    persistRules(next)
                                    onShowToast("Aturan dihapus")
                                }
                            ) {
                                Text("Hapus", color = pal.danger, style = SynapseTypeTokens.MetaStrong)
                            }
                        }
                    }
                }
            }
        }

        if (showEditor) {
            NotificationRuleEditorModal(
                pal = pal,
                initial = editingRule,
                onDismiss = { showEditor = false },
                onSave = { saved ->
                    if (saved.enabled) onRequestNotifPermission()
                    val exists = rules.any { it.id == saved.id }
                    val next = if (exists) rules.map { if (it.id == saved.id) saved else it } else listOf(saved) + rules
                    persistRules(next)
                    showEditor = false
                    onShowToast(if (exists) "Aturan diperbarui" else "Aturan ditambahkan")
                }
            )
        }
    }
}

@Composable
private fun NotificationRuleEditorModal(
    pal: SynapseSurfacePalette,
    initial: NotificationRule?,
    onDismiss: () -> Unit,
    onSave: (NotificationRule) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var trigger by remember(initial) { mutableStateOf(initial?.triggerType ?: NotificationRuleTrigger.SCHEDULED_HABIT) }
    var days by remember(initial) { mutableStateOf(initial?.daysOfWeekWib ?: setOf(2)) }
    var hourText by remember(initial) { mutableStateOf(String.format(Locale.US, "%02d", initial?.hourWib ?: 8)) }
    var minText by remember(initial) { mutableStateOf(String.format(Locale.US, "%02d", initial?.minuteWib ?: 0)) }
    var keywords by remember(initial) { mutableStateOf(initial?.activityKeywords.orEmpty()) }
    var thresholdText by remember(initial) { mutableStateOf((initial?.readinessThreshold ?: 55).toString()) }
    var prompt by remember(initial) { mutableStateOf(initial?.promptInstruction.orEmpty()) }
    var allowQuiet by remember(initial) { mutableStateOf(initial?.allowInQuietHours ?: false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgApp.copy(alpha = 0.88f))
            .clickable { onDismiss() }
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .calmCardSurface(pal = pal, cornerRadius = 20.dp)
                .clickable(enabled = false) {}
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (initial == null) "Tambah Aturan Baru" else "Edit Aturan",
                color = pal.ink1,
                style = SynapseTypeTokens.Title
            )

            // Name
            RuleFieldBox(pal, "Nama aturan (mis. Pra-Tenis Selasa)", name) { name = it }

            // Trigger chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(NotificationRuleTrigger.entries) { t ->
                    val sel = t == trigger
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (sel) pal.accent.copy(alpha = 0.14f) else pal.bgSubtle)
                            .border(1.dp, if (sel) pal.accent else pal.borderCol, CircleShape)
                            .clickable { trigger = t }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = t.labelId,
                            color = if (sel) pal.accent else pal.ink1,
                            style = if (sel) SynapseTypeTokens.MetaStrong else SynapseTypeTokens.Meta
                        )
                    }
                }
            }

            if (trigger == NotificationRuleTrigger.POST_ACTIVITY_DETECTED) {
                RuleFieldBox(pal, "Kata kunci aktivitas (mis. tenis, tennis, lari, *)", keywords) { keywords = it }
            } else {
                // Day pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    (1..7).forEach { d ->
                        val sel = d in days
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (sel) pal.accent else pal.bgSubtle)
                                .clickable {
                                    days = if (sel && days.size > 1) days - d else days + d
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = SynapseNotificationRulesEngine.dayLabelShort(d),
                                color = if (sel) pal.onAccent else pal.ink2,
                                style = SynapseTypeTokens.MetaStrong
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.weight(1f)) {
                        RuleFieldBox(pal, "Jam WIB (00-23)", hourText) { hourText = it.filter(Char::isDigit).take(2) }
                    }
                    Box(Modifier.weight(1f)) {
                        RuleFieldBox(pal, "Menit (00-59)", minText) { minText = it.filter(Char::isDigit).take(2) }
                    }
                }
                if (trigger == NotificationRuleTrigger.BIOMETRIC_OR_CUSTOM) {
                    RuleFieldBox(pal, "Ambang skor kesiapan (mis. 55)", thresholdText) {
                        thresholdText = it.filter(Char::isDigit).take(3)
                    }
                }
            }

            RuleFieldBox(pal, "Instruksi insight / prompt custom", prompt, singleLine = false) { prompt = it }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Izinkan di Jam Hening", color = pal.ink2, style = SynapseTypeTokens.Meta)
                Switch(checked = allowQuiet, onCheckedChange = { allowQuiet = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    modifier = Modifier.weight(1f).height(42.dp),
                    onClick = onDismiss
                ) {
                    Text("Batal", style = SynapseTypeTokens.Label)
                }
                Button(
                    modifier = Modifier.weight(1f).height(42.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent),
                    onClick = {
                        val h = hourText.toIntOrNull()?.coerceIn(0, 23) ?: 8
                        val m = minText.toIntOrNull()?.coerceIn(0, 59) ?: 0
                        val th = thresholdText.toIntOrNull()?.coerceIn(1, 100) ?: 55
                        val saved = NotificationRule(
                            id = initial?.id ?: ("rule_" + UUID.randomUUID().toString().take(8)),
                            name = name.trim().ifBlank { trigger.labelId },
                            triggerType = trigger,
                            enabled = initial?.enabled ?: true,
                            daysOfWeekWib = days,
                            hourWib = h,
                            minuteWib = m,
                            allowInQuietHours = allowQuiet,
                            activityKeywords = keywords.trim(),
                            readinessThreshold = th,
                            promptInstruction = prompt.trim().ifBlank { "Buat insight ringkas berdasarkan kondisi terbaru hari ini." },
                            lastRunWib = initial?.lastRunWib.orEmpty(),
                            lastTriggeredEventKey = initial?.lastTriggeredEventKey.orEmpty(),
                            lastTriggeredDateWib = initial?.lastTriggeredDateWib.orEmpty()
                        )
                        onSave(saved)
                    }
                ) {
                    Text("Simpan", style = SynapseTypeTokens.LabelStrong)
                }
            }
        }
    }
}

@Composable
private fun RuleFieldBox(
    pal: SynapseSurfacePalette,
    placeholder: String,
    value: String,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = pal.inkMuted, style = SynapseTypeTokens.Meta)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = SynapseTypeTokens.Body.copy(color = pal.ink1),
            cursorBrush = SolidColor(pal.accent),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 20.dp else 56.dp)
        )
    }
}

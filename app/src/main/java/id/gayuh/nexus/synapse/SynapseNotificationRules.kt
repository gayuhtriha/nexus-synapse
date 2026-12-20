package id.gayuh.nexus.synapse

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

enum class NotificationRuleTrigger(val wireValue: String, val labelId: String) {
    SCHEDULED_HABIT("SCHEDULED_HABIT", "Jadwal Kebiasaan"),
    POST_ACTIVITY_DETECTED("POST_ACTIVITY_DETECTED", "Pasca-Aktivitas"),
    BIOMETRIC_OR_CUSTOM("BIOMETRIC_OR_CUSTOM", "Kesiapan / Custom");

    companion object {
        fun fromWire(raw: String?): NotificationRuleTrigger =
            entries.firstOrNull { it.wireValue.equals(raw, ignoreCase = true) } ?: SCHEDULED_HABIT
    }
}

data class QuietHoursConfig(
    val enabled: Boolean = true,
    val startHour: Int = 22,
    val startMinute: Int = 30,
    val endHour: Int = 6,
    val endMinute: Int = 0
) {
    fun formatRange(): String = String.format(
        Locale.US,
        "%02d:%02d–%02d:%02d WIB",
        startHour.coerceIn(0, 23),
        startMinute.coerceIn(0, 59),
        endHour.coerceIn(0, 23),
        endMinute.coerceIn(0, 59)
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("startHour", startHour)
        put("startMinute", startMinute)
        put("endHour", endHour)
        put("endMinute", endMinute)
    }

    companion object {
        fun fromJson(obj: JSONObject?): QuietHoursConfig {
            if (obj == null) return QuietHoursConfig()
            return QuietHoursConfig(
                enabled = obj.optBoolean("enabled", true),
                startHour = obj.optInt("startHour", 22).coerceIn(0, 23),
                startMinute = obj.optInt("startMinute", 30).coerceIn(0, 59),
                endHour = obj.optInt("endHour", 6).coerceIn(0, 23),
                endMinute = obj.optInt("endMinute", 0).coerceIn(0, 59)
            )
        }
    }
}

data class NotificationRule(
    val id: String = "rule_" + UUID.randomUUID().toString().take(8),
    val name: String,
    val triggerType: NotificationRuleTrigger,
    val enabled: Boolean = true,
    /** ISO day-of-week: 1=Senin, 2=Selasa, 3=Rabu, 4=Kamis, 5=Jumat, 6=Sabtu, 7=Minggu */
    val daysOfWeekWib: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7),
    val hourWib: Int = 8,
    val minuteWib: Int = 0,
    val allowInQuietHours: Boolean = false,
    val activityKeywords: String = "",
    val readinessThreshold: Int = 55,
    val promptInstruction: String,
    val lastRunWib: String = "",
    val lastTriggeredEventKey: String = "",
    val lastTriggeredDateWib: String = ""
) {
    fun formatScheduleSummary(): String = when (triggerType) {
        NotificationRuleTrigger.SCHEDULED_HABIT -> {
            val dayText = SynapseNotificationRulesEngine.formatDaysShort(daysOfWeekWib)
            val timeText = String.format(Locale.US, "%02d:%02d WIB", hourWib.coerceIn(0, 23), minuteWib.coerceIn(0, 59))
            "$dayText · $timeText"
        }
        NotificationRuleTrigger.POST_ACTIVITY_DETECTED -> {
            val kw = activityKeywords.trim().ifBlank { "*" }
            "Pasca aktivitas: $kw"
        }
        NotificationRuleTrigger.BIOMETRIC_OR_CUSTOM -> {
            val timeText = String.format(Locale.US, "%02d:%02d WIB", hourWib.coerceIn(0, 23), minuteWib.coerceIn(0, 59))
            "Kesiapan < $readinessThreshold atau $timeText"
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("triggerType", triggerType.wireValue)
        put("enabled", enabled)
        put("daysOfWeekWib", JSONArray(daysOfWeekWib.sorted()))
        put("hourWib", hourWib.coerceIn(0, 23))
        put("minuteWib", minuteWib.coerceIn(0, 59))
        put("allowInQuietHours", allowInQuietHours)
        put("activityKeywords", activityKeywords)
        put("readinessThreshold", readinessThreshold.coerceIn(1, 100))
        put("promptInstruction", promptInstruction)
        put("lastRunWib", lastRunWib)
        put("lastTriggeredEventKey", lastTriggeredEventKey)
        put("lastTriggeredDateWib", lastTriggeredDateWib)
    }

    companion object {
        fun fromJson(obj: JSONObject): NotificationRule {
            val daysArr = obj.optJSONArray("daysOfWeekWib")
            val days = mutableSetOf<Int>()
            if (daysArr != null) {
                for (i in 0 until daysArr.length()) {
                    val d = daysArr.optInt(i, -1)
                    if (d in 1..7) days.add(d)
                }
            }
            if (days.isEmpty()) days.addAll(1..7)
            return NotificationRule(
                id = obj.optString("id").ifBlank { "rule_" + UUID.randomUUID().toString().take(8) },
                name = obj.optString("name", "Aturan Baru"),
                triggerType = NotificationRuleTrigger.fromWire(obj.optString("triggerType")),
                enabled = obj.optBoolean("enabled", true),
                daysOfWeekWib = days,
                hourWib = obj.optInt("hourWib", 8).coerceIn(0, 23),
                minuteWib = obj.optInt("minuteWib", 0).coerceIn(0, 59),
                allowInQuietHours = obj.optBoolean("allowInQuietHours", false),
                activityKeywords = obj.optString("activityKeywords", ""),
                readinessThreshold = obj.optInt("readinessThreshold", 55).coerceIn(1, 100),
                promptInstruction = obj.optString("promptInstruction", ""),
                lastRunWib = obj.optString("lastRunWib", ""),
                lastTriggeredEventKey = obj.optString("lastTriggeredEventKey", ""),
                lastTriggeredDateWib = obj.optString("lastTriggeredDateWib", "")
            )
        }
    }
}

object SynapseNotificationRulesEngine {
    const val PREFS_KEY_RULES = "synapse_notif_rules_v1"
    const val QUIET_HOURS_STORAGE_SLOT = "synapse_notif_quiet_hours_v1"
    const val PREFS_KEY_SEEDED = "synapse_notif_rules_seeded_v1"

    private const val SCHEDULE_CATCHUP_WINDOW_MIN = 90
    val WIB_TIMEZONE: TimeZone = TimeZone.getTimeZone("Asia/Jakarta")

    fun starterRules(): List<NotificationRule> = listOf(
        NotificationRule(
            id = "starter_pre_tennis_tue",
            name = "Insight Pra-Tenis Selasa",
            triggerType = NotificationRuleTrigger.SCHEDULED_HABIT,
            enabled = true,
            daysOfWeekWib = setOf(2), // Selasa
            hourWib = 8,
            minuteWib = 0,
            allowInQuietHours = false,
            activityKeywords = "",
            readinessThreshold = 55,
            promptInstruction = "Evaluasi kesiapan, HRV, RHR, dan utang tidur terbaru untuk sesi tenis Selasa malam. Beri strategi pemanasan, intensitas aman, hidrasi, dan fokus pemulihan."
        ),
        NotificationRule(
            id = "starter_post_tennis_auto",
            name = "Analisis Otomatis Pasca-Tenis",
            triggerType = NotificationRuleTrigger.POST_ACTIVITY_DETECTED,
            enabled = true,
            daysOfWeekWib = setOf(1, 2, 3, 4, 5, 6, 7),
            hourWib = 20,
            minuteWib = 0,
            allowInQuietHours = false,
            activityKeywords = "tenis, tennis",
            readinessThreshold = 55,
            promptInstruction = "Analisis sesi tenis terbaru yang baru terdeteksi: beban kardio, saran rehidrasi elektrolit, peregangan singkat, dan target jam tidur malam ini agar HRV cepat pulih."
        ),
        NotificationRule(
            id = "starter_morning_readiness",
            name = "Briefing Kesiapan Pagi",
            triggerType = NotificationRuleTrigger.SCHEDULED_HABIT,
            enabled = false,
            daysOfWeekWib = setOf(1, 2, 3, 4, 5, 6, 7),
            hourWib = 7,
            minuteWib = 0,
            allowInQuietHours = false,
            activityKeywords = "",
            readinessThreshold = 55,
            promptInstruction = "Buat briefing singkat pagi ini: skor kesiapan, tren tidur/HRV 3 hari terakhir, dan 1 prioritas ritme kerja paling realistis hari ini."
        )
    )

    fun dayLabelShort(isoDay: Int): String = when (isoDay) {
        1 -> "Sen"
        2 -> "Sel"
        3 -> "Rab"
        4 -> "Kam"
        5 -> "Jum"
        6 -> "Sab"
        7 -> "Min"
        else -> "?"
    }

    fun formatDaysShort(days: Set<Int>): String {
        val sorted = days.filter { it in 1..7 }.sorted()
        if (sorted.size == 7) return "Setiap Hari"
        if (sorted == listOf(1, 2, 3, 4, 5)) return "Sen–Jum"
        if (sorted == listOf(6, 7)) return "Sab–Min"
        return sorted.joinToString(", ") { dayLabelShort(it) }.ifBlank { "Setiap Hari" }
    }

    fun isoDayOfWeekWib(nowMillis: Long): Int {
        val cal = Calendar.getInstance(WIB_TIMEZONE).apply { timeInMillis = nowMillis }
        return when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            Calendar.SUNDAY -> 7
            else -> 1
        }
    }

    fun dateKeyWib(nowMillis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = WIB_TIMEZONE }
        return sdf.format(Date(nowMillis))
    }

    fun formatTimestampWib(nowMillis: Long): String {
        val sdf = SimpleDateFormat("dd MMM HH:mm 'WIB'", Locale.US).apply { timeZone = WIB_TIMEZONE }
        return sdf.format(Date(nowMillis))
    }

    fun isInQuietHoursWib(nowMillis: Long, config: QuietHoursConfig): Boolean {
        if (!config.enabled) return false
        val cal = Calendar.getInstance(WIB_TIMEZONE).apply { timeInMillis = nowMillis }
        val currentMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val startMin = config.startHour * 60 + config.startMinute
        val endMin = config.endHour * 60 + config.endMinute
        return if (startMin <= endMin) {
            currentMin in startMin until endMin
        } else {
            // Spans midnight (e.g., 22:30 -> 06:00 WIB)
            currentMin >= startMin || currentMin < endMin
        }
    }

    fun matchesScheduledRule(
        rule: NotificationRule,
        nowMillis: Long,
        quietHours: QuietHoursConfig
    ): Boolean {
        if (!rule.enabled || rule.triggerType != NotificationRuleTrigger.SCHEDULED_HABIT) return false
        if (!rule.allowInQuietHours && isInQuietHoursWib(nowMillis, quietHours)) return false
        val todayKey = dateKeyWib(nowMillis)
        if (rule.lastTriggeredDateWib == todayKey) return false

        val isoDay = isoDayOfWeekWib(nowMillis)
        if (isoDay !in rule.daysOfWeekWib) return false

        val cal = Calendar.getInstance(WIB_TIMEZONE).apply { timeInMillis = nowMillis }
        val currentMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val targetMin = rule.hourWib * 60 + rule.minuteWib
        val diff = currentMin - targetMin
        return diff in 0..SCHEDULE_CATCHUP_WINDOW_MIN
    }

    fun matchesActivityKeywords(keywordsCsv: String, activityText: String): Boolean {
        val normText = activityText.lowercase(Locale.ROOT)
        val tokens = keywordsCsv.split(',', ';')
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
        if (tokens.isEmpty() || "*" in tokens) return normText.isNotBlank()
        return tokens.any { normText.contains(it) }
    }

    fun matchesPostActivityRule(
        rule: NotificationRule,
        eventKey: String,
        activityLabel: String,
        nowMillis: Long,
        quietHours: QuietHoursConfig
    ): Boolean {
        if (!rule.enabled || rule.triggerType != NotificationRuleTrigger.POST_ACTIVITY_DETECTED) return false
        if (eventKey.isBlank()) return false
        // Dedup watermark: never fire twice for the same event key
        if (eventKey == rule.lastTriggeredEventKey) return false
        // Quiet hours always hold passive post-activity notifications until active hours
        if (!rule.allowInQuietHours && isInQuietHoursWib(nowMillis, quietHours)) return false
        return matchesActivityKeywords(rule.activityKeywords, activityLabel)
    }

    fun matchesBiometricCustomRule(
        rule: NotificationRule,
        readinessIndex: Int?,
        nowMillis: Long,
        quietHours: QuietHoursConfig
    ): Boolean {
        if (!rule.enabled || rule.triggerType != NotificationRuleTrigger.BIOMETRIC_OR_CUSTOM) return false
        if (!rule.allowInQuietHours && isInQuietHoursWib(nowMillis, quietHours)) return false
        val todayKey = dateKeyWib(nowMillis)
        if (rule.lastTriggeredDateWib == todayKey) return false

        val belowThreshold = readinessIndex != null && readinessIndex in 1 until rule.readinessThreshold
        if (belowThreshold) return true

        val isoDay = isoDayOfWeekWib(nowMillis)
        if (isoDay !in rule.daysOfWeekWib) return false
        val cal = Calendar.getInstance(WIB_TIMEZONE).apply { timeInMillis = nowMillis }
        val currentMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val targetMin = rule.hourWib * 60 + rule.minuteWib
        return (currentMin - targetMin) in 0..SCHEDULE_CATCHUP_WINDOW_MIN
    }

    fun serializeRules(rules: List<NotificationRule>): String {
        val arr = JSONArray()
        rules.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun deserializeRules(rawJson: String?): List<NotificationRule> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let { NotificationRule.fromJson(it) }
            }
        }.getOrDefault(emptyList())
    }

    fun loadRules(prefs: SharedPreferences): List<NotificationRule> {
        val raw = prefs.getString(PREFS_KEY_RULES, null)
        val seeded = prefs.getBoolean(PREFS_KEY_SEEDED, false)
        if (raw.isNullOrBlank() && !seeded) {
            val starters = starterRules()
            saveRules(prefs, starters)
            prefs.edit().putBoolean(PREFS_KEY_SEEDED, true).apply()
            return starters
        }
        return deserializeRules(raw)
    }

    fun saveRules(prefs: SharedPreferences, rules: List<NotificationRule>) {
        prefs.edit()
            .putString(PREFS_KEY_RULES, serializeRules(rules))
            .putBoolean(PREFS_KEY_SEEDED, true)
            .apply()
    }

    fun loadQuietHours(prefs: SharedPreferences): QuietHoursConfig {
        val raw = prefs.getString(QUIET_HOURS_STORAGE_SLOT, null)
        if (raw.isNullOrBlank()) return QuietHoursConfig()
        return runCatching { QuietHoursConfig.fromJson(JSONObject(raw)) }.getOrDefault(QuietHoursConfig())
    }

    fun saveQuietHours(prefs: SharedPreferences, config: QuietHoursConfig) {
        prefs.edit().putString(QUIET_HOURS_STORAGE_SLOT, config.toJson().toString()).apply()
    }

    fun markRuleExecuted(
        rules: List<NotificationRule>,
        ruleId: String,
        nowMillis: Long,
        eventKey: String = ""
    ): List<NotificationRule> {
        val dateKey = dateKeyWib(nowMillis)
        val ts = formatTimestampWib(nowMillis)
        return rules.map { r ->
            if (r.id != ruleId) r
            else r.copy(
                lastRunWib = ts,
                lastTriggeredDateWib = dateKey,
                lastTriggeredEventKey = eventKey.ifBlank { r.lastTriggeredEventKey }
            )
        }
    }
}

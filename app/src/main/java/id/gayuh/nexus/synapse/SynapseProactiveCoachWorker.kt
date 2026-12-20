package id.gayuh.nexus.synapse

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class SynapseProactiveCoachWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val forceTest = inputData.getBoolean(KEY_FORCE_TEST, false)
        val testRuleId = inputData.getString(KEY_TEST_RULE_ID).orEmpty().trim()
        val runRulesOnly = inputData.getBoolean(KEY_RUN_RULES_ONLY, false)

        val prefs = try {
            openSecurePrefs(applicationContext)
        } catch (_: Exception) {
            Log.w(TAG, "Secure prefs unavailable; skipping notification cycle")
            return@withContext Result.success()
        }

        val rawBase = prefs.getString("base_url", PRODUCTION_NEXUS_URL)
        val baseUrl = normalizeProductionNexusUrl(rawBase)
        if (rawBase != null && rawBase.trim().trimEnd('/') != baseUrl) {
            prefs.edit().putString("base_url", baseUrl).apply()
        }
        val secret = prefs.getString("hmac_secret", "").orEmpty().trim()
        if (secret.isBlank()) return@withContext Result.success()

        val cloud = SynapseCloudClient(applicationContext)

        // 1. Test Fire a specific rule immediately
        if (testRuleId.isNotBlank()) {
            val rules = SynapseNotificationRulesEngine.loadRules(prefs)
            val target = rules.firstOrNull { it.id == testRuleId } ?: return@withContext Result.success()
            val coach = runCatching {
                cloud.fetchProactiveCoach(baseUrl, secret, refresh = true).getOrNull()
            }.getOrNull()
            val title = target.name
            val body = buildString {
                if (coach != null) {
                    append("Kesiapan: ${coach.readinessIndex}% (${coach.trendBadge}). ")
                    append(coach.body.take(180))
                } else {
                    append("Uji aturan berhasil dijadwalkan. Ketuk untuk membuka analisis penuh di Nexus Synapse.")
                }
            }
            val prompt = buildRuleDeepLinkPrompt(target, coach)
            val dispatched = postRuleNotification(
                context = applicationContext,
                channelId = RULES_CHANNEL_ID,
                notifId = (target.id.hashCode() and 0x7FFFFFFF) % 100000 + 2000,
                title = title,
                body = body,
                prompt = prompt
            )
            if (dispatched) {
                val updated = SynapseNotificationRulesEngine.markRuleExecuted(rules, target.id, System.currentTimeMillis())
                SynapseNotificationRulesEngine.saveRules(prefs, updated)
            }
            return@withContext Result.success()
        }

        // 2. Evaluate Push Notification Rules Engine (WIB-locked)
        val rules = SynapseNotificationRulesEngine.loadRules(prefs)
        val quietHours = SynapseNotificationRulesEngine.loadQuietHours(prefs)
        val hasEnabledRules = rules.any { it.enabled }
        val nowMs = System.currentTimeMillis()

        if (hasEnabledRules) {
            val coach = runCatching {
                cloud.fetchProactiveCoach(baseUrl, secret, refresh = false).getOrNull()
            }.getOrNull()
            val vaultSnap = if (rules.any { it.enabled && it.triggerType == NotificationRuleTrigger.POST_ACTIVITY_DETECTED }) {
                runCatching { cloud.fetchVaultSnapshot(baseUrl, secret).getOrNull() }.getOrNull()
            } else null

            // Find latest biolab daily/activity candidate from vault snapshot
            val latestActivityItem = vaultSnap?.biolabDailyVectors?.firstOrNull()
            val candidateEventKey = latestActivityItem?.id.orEmpty().ifBlank { coach?.id.orEmpty() }
            val candidateActivityLabel = listOfNotNull(
                latestActivityItem?.title,
                latestActivityItem?.summary,
                coach?.title,
                coach?.body
            ).joinToString(" ")

            var updatedRules = rules
            var anyRuleModified = false

            for (rule in rules) {
                if (!rule.enabled) continue
                val shouldFire = when (rule.triggerType) {
                    NotificationRuleTrigger.SCHEDULED_HABIT ->
                        SynapseNotificationRulesEngine.matchesScheduledRule(rule, nowMs, quietHours)
                    NotificationRuleTrigger.POST_ACTIVITY_DETECTED ->
                        SynapseNotificationRulesEngine.matchesPostActivityRule(
                            rule = rule,
                            eventKey = candidateEventKey,
                            activityLabel = candidateActivityLabel,
                            nowMillis = nowMs,
                            quietHours = quietHours
                        )
                    NotificationRuleTrigger.BIOMETRIC_OR_CUSTOM ->
                        SynapseNotificationRulesEngine.matchesBiometricCustomRule(
                            rule = rule,
                            readinessIndex = coach?.readinessIndex,
                            nowMillis = nowMs,
                            quietHours = quietHours
                        )
                }

                if (!shouldFire) continue

                val bodyText = buildString {
                    if (coach != null) {
                        append("Kesiapan ${coach.readinessIndex}% (${coach.trendBadge}). ")
                        append(coach.body.take(180))
                    } else {
                        append(rule.promptInstruction.take(180))
                    }
                }
                val prompt = buildRuleDeepLinkPrompt(rule, coach)
                val dispatched = postRuleNotification(
                    context = applicationContext,
                    channelId = RULES_CHANNEL_ID,
                    notifId = (rule.id.hashCode() and 0x7FFFFFFF) % 100000 + 2000,
                    title = rule.name,
                    body = bodyText,
                    prompt = prompt
                )
                // Only update dedup watermark AFTER notification actually succeeded
                if (dispatched) {
                    val eventKeyToStamp = if (rule.triggerType == NotificationRuleTrigger.POST_ACTIVITY_DETECTED) {
                        candidateEventKey
                    } else ""
                    updatedRules = SynapseNotificationRulesEngine.markRuleExecuted(
                        updatedRules,
                        rule.id,
                        nowMs,
                        eventKey = eventKeyToStamp
                    )
                    anyRuleModified = true
                }
            }

            if (anyRuleModified) {
                SynapseNotificationRulesEngine.saveRules(prefs, updatedRules)
            }
        }

        if (runRulesOnly) return@withContext Result.success()

        // 3. Preserve existing autonomous coach feed notification
        val enabled = prefs.getBoolean("proactive_push_enabled", true)
        if (!enabled && !forceTest) return@withContext Result.success()

        val coach = runCatching {
            cloud.fetchProactiveCoach(baseUrl, secret, refresh = forceTest).getOrNull()
        }.getOrNull() ?: return@withContext Result.retry()

        val lastNotifiedId = prefs.getString("last_notified_coach_id", "").orEmpty()
        if (!forceTest && coach.id.isNotBlank() && coach.id == lastNotifiedId) {
            return@withContext Result.success()
        }

        val dispatched = postRuleNotification(
            context = applicationContext,
            channelId = CHANNEL_ID,
            notifId = 1701,
            title = coach.title,
            body = coach.body,
            prompt = coach.recommendedPrompt
        )
        if (dispatched && !forceTest && coach.id.isNotBlank()) {
            prefs.edit().putString("last_notified_coach_id", coach.id).apply()
        }
        Result.success()
    }

    private fun buildRuleDeepLinkPrompt(rule: NotificationRule, coach: ProactiveCoachPulse?): String = buildString {
        append("[")
        append(rule.name)
        append("] ")
        append(rule.promptInstruction.ifBlank { coach?.recommendedPrompt.orEmpty() })
        if (coach != null) {
            append("\n\nKonteks terbaru: kesiapan ")
            append(coach.readinessIndex)
            append("%, tren ")
            append(coach.trendBadge)
            if (coach.focusWindow.isNotBlank()) {
                append(", jendela fokus ")
                append(coach.focusWindow)
            }
            append(".")
        }
    }.trim()

    private fun postRuleNotification(
        context: Context,
        channelId: String,
        notifId: Int,
        title: String,
        body: String,
        prompt: String
    ): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_COACH_PROMPT, prompt)
        }
        val pending = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_synapse_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notif)
            true
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "SynapseCoachWorker"
        const val CHANNEL_ID = "synapse_holistic_coach_v12"
        const val RULES_CHANNEL_ID = "synapse_proactive_rules"
        const val WORK_NAME = "synapse_autonomous_focus_coach"
        const val RULES_WORK_NAME = "synapse_proactive_rules_engine"
        const val KEY_FORCE_TEST = "force_test"
        const val KEY_TEST_RULE_ID = "test_rule_id"
        const val KEY_RUN_RULES_ONLY = "run_rules_only"
        const val EXTRA_COACH_PROMPT = "extra_coach_prompt"

        private fun openSecurePrefs(ctx: Context) = try {
            val mk = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                ctx,
                "nexus_synapse_secure_store",
                mk,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            throw SecurityException("EncryptedSharedPreferences unavailable; refusing insecure plaintext storage", e)
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val coachCh = NotificationChannel(
                CHANNEL_ID,
                "Fokus Kerja Pagi & Korelasi Fisiologi",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Rekomendasi otonom jendela fokus kerja pagi dan peringatan tren kurang fit dari Memori Holistik."
            }
            val rulesCh = NotificationChannel(
                RULES_CHANNEL_ID,
                "Aturan Notifikasi Proaktif",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Insight terjadwal pra-aktivitas, analisis otomatis pasca-olahraga, dan peringatan kesiapan custom."
            }
            nm.createNotificationChannel(coachCh)
            nm.createNotificationChannel(rulesCh)
        }

        fun scheduleAutonomousCoach(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SynapseProactiveCoachWorker>(3, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun scheduleRulesPolling(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                wm.cancelUniqueWork(RULES_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SynapseProactiveCoachWorker>(30, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_RUN_RULES_ONLY to true))
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(RULES_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun triggerImmediateCoachTest(context: Context) {
            val req = OneTimeWorkRequestBuilder<SynapseProactiveCoachWorker>()
                .setInputData(workDataOf(KEY_FORCE_TEST to true))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueue(req)
        }

        fun triggerRuleTestFire(context: Context, ruleId: String) {
            val req = OneTimeWorkRequestBuilder<SynapseProactiveCoachWorker>()
                .setInputData(workDataOf(KEY_TEST_RULE_ID to ruleId))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueue(req)
        }
    }
}

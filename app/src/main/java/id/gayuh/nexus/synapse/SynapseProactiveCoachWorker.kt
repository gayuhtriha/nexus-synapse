package id.gayuh.nexus.synapse

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
        val prefs = openSecurePrefs(applicationContext)
        val enabled = prefs.getBoolean("proactive_push_enabled", true)
        if (!enabled && !forceTest) return@withContext Result.success()

        val rawBase = prefs.getString("base_url", PRODUCTION_NEXUS_URL)
        val baseUrl = normalizeProductionNexusUrl(rawBase)
        if (rawBase != null && rawBase.trim().trimEnd('/') != baseUrl) {
            prefs.edit().putString("base_url", baseUrl).apply()
        }
        val secret = prefs.getString("hmac_secret", "").orEmpty().trim()
        if (secret.isBlank()) return@withContext Result.success()

        val cloud = SynapseCloudClient(applicationContext)
        val coach = cloud.fetchProactiveCoach(baseUrl, secret, refresh = forceTest).getOrNull()
            ?: return@withContext Result.retry()

        val lastNotifiedId = prefs.getString("last_notified_coach_id", "").orEmpty()
        if (!forceTest && coach.id.isNotBlank() && coach.id == lastNotifiedId) {
            return@withContext Result.success()
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext Result.success()
        }

        ensureChannel(applicationContext)
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_COACH_PROMPT, coach.recommendedPrompt)
        }
        val pending = PendingIntent.getActivity(
            applicationContext,
            1701,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_synapse_launcher)
            .setContentTitle(coach.title)
            .setContentText(coach.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(coach.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        runCatching {
            NotificationManagerCompat.from(applicationContext).notify(1701, notif)
            if (!forceTest && coach.id.isNotBlank()) {
                prefs.edit().putString("last_notified_coach_id", coach.id).apply()
            }
        }
        Result.success()
    }

    companion object {
        const val CHANNEL_ID = "synapse_holistic_coach_v12"
        const val WORK_NAME = "synapse_autonomous_focus_coach"
        const val KEY_FORCE_TEST = "force_test"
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
            // B9 Fail-Closed: refuse plaintext SharedPreferences fallback for credentials
            throw SecurityException("EncryptedSharedPreferences unavailable; refusing insecure plaintext storage", e)
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Fokus Kerja Pagi & Korelasi Fisiologi",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Rekomendasi otonom jendela fokus kerja pagi dan peringatan tren kurang fit dari Memori Holistik."
            }
            nm.createNotificationChannel(ch)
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

        fun triggerImmediateCoachTest(context: Context) {
            val req = OneTimeWorkRequestBuilder<SynapseProactiveCoachWorker>()
                .setInputData(workDataOf(KEY_FORCE_TEST to true))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueue(req)
        }
    }
}

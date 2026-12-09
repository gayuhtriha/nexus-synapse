package id.gayuh.nexus.synapse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class GeminiGlyph {
    ALARM,
    TIMER,
    CALENDAR,
    LINK_GLOBE,
    CHEVRON_DOWN,
    GEMS_DIAMOND,
    CHAT_BUBBLE,
    REPAIR_WRENCH
}

@Composable
fun GeminiGlyphIcon(glyph: GeminiGlyph, tint: Color, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = (w * 0.095f).coerceAtLeast(1.6f)
        val stroke = Stroke(width = sw, cap = StrokeCap.Round)

        when (glyph) {
            GeminiGlyph.ALARM -> {
                drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.50f, h * 0.54f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.54f), Offset(w * 0.50f, h * 0.36f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.54f), Offset(w * 0.64f, h * 0.62f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.24f), Offset(w * 0.30f, h * 0.14f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.84f, h * 0.24f), Offset(w * 0.70f, h * 0.14f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            GeminiGlyph.TIMER -> {
                drawLine(tint, Offset(w * 0.38f, h * 0.14f), Offset(w * 0.62f, h * 0.14f), strokeWidth = sw, cap = StrokeCap.Round)
                drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.50f, h * 0.56f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.56f), Offset(w * 0.64f, h * 0.42f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            GeminiGlyph.CALENDAR -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.16f, h * 0.22f),
                    size = Size(w * 0.68f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.16f, h * 0.40f), Offset(w * 0.84f, h * 0.40f), strokeWidth = sw)
                drawLine(tint, Offset(w * 0.34f, h * 0.13f), Offset(w * 0.34f, h * 0.28f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.13f), Offset(w * 0.66f, h * 0.28f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            GeminiGlyph.LINK_GLOBE -> {
                drawCircle(tint, radius = w * 0.37f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(tint, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.86f, h * 0.50f), strokeWidth = sw * 0.85f)
                drawOval(
                    color = tint,
                    topLeft = Offset(w * 0.32f, h * 0.14f),
                    size = Size(w * 0.36f, h * 0.72f),
                    style = Stroke(width = sw * 0.85f)
                )
            }
            GeminiGlyph.CHEVRON_DOWN -> {
                val p = Path().apply {
                    moveTo(w * 0.24f, h * 0.38f)
                    lineTo(w * 0.50f, h * 0.64f)
                    lineTo(w * 0.76f, h * 0.38f)
                }
                drawPath(p, tint, style = stroke)
            }
            GeminiGlyph.GEMS_DIAMOND -> {
                val p = Path().apply {
                    moveTo(w * 0.50f, h * 0.13f)
                    lineTo(w * 0.86f, h * 0.44f)
                    lineTo(w * 0.50f, h * 0.87f)
                    lineTo(w * 0.14f, h * 0.44f)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawLine(tint.copy(alpha = 0.7f), Offset(w * 0.16f, h * 0.44f), Offset(w * 0.84f, h * 0.44f), strokeWidth = sw * 0.8f)
            }
            GeminiGlyph.CHAT_BUBBLE -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.15f, h * 0.18f),
                    size = Size(w * 0.70f, h * 0.54f),
                    cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.28f, h * 0.72f), Offset(w * 0.20f, h * 0.86f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.20f, h * 0.86f), Offset(w * 0.42f, h * 0.72f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            GeminiGlyph.REPAIR_WRENCH -> {
                drawCircle(tint, radius = w * 0.22f, center = Offset(w * 0.65f, h * 0.35f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.50f), Offset(w * 0.18f, h * 0.82f), strokeWidth = sw * 1.25f, cap = StrokeCap.Round)
            }
        }
    }
}

@Immutable
data class AndroidActionCardUi(
    val id: String,
    val type: String,
    val title: String,
    val subtitle: String,
    val hour: Int = 7,
    val minute: Int = 0,
    val durationSeconds: Int = 1500,
    val startEpochMs: Long = 0L,
    val endEpochMs: Long = 0L,
    val notes: String = ""
)

@Immutable
data class DetectedLinkUi(
    val url: String,
    val platform: String,
    val label: String
)

object SynapseClientLinkPrefetcher {
    private val URL_RE = Regex("https?://[^\\s<>\"{}|\\\\^`\\[\\]]+", RegexOption.IGNORE_CASE)

    private val client = OkHttpClient.Builder()
        .connectTimeout(2200, TimeUnit.MILLISECONDS)
        .readTimeout(2600, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun detectUrlsInText(text: String): List<DetectedLinkUi> {
        val out = mutableListOf<DetectedLinkUi>()
        for (m in URL_RE.findAll(text)) {
            val clean = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '"', '\'')
            if (clean.length < 10 || out.any { it.url == clean }) continue
            val low = clean.lowercase()
            val (plat, lbl) = when {
                low.contains("instagram.com/") || low.contains("instagr.am/") -> "INSTAGRAM" to "Instagram Reel / Post"
                low.contains("youtube.com/") || low.contains("youtu.be/") -> "YOUTUBE" to "YouTube Video"
                low.contains("x.com/") || low.contains("twitter.com/") -> "X_TWITTER" to "Postingan X / Twitter"
                low.contains("github.com/") || low.contains("gist.github.com/") -> "GITHUB" to "Repositori / Gist GitHub"
                low.contains("reddit.com/") || low.contains("redd.it/") -> "REDDIT" to "Diskusi Reddit"
                low.contains("tiktok.com/") -> "TIKTOK" to "Video TikTok"
                else -> {
                    val host = runCatching { Uri.parse(clean).host?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { "Web" }
                    "WEB" to "Halaman $host"
                }
            }
            out.add(DetectedLinkUi(clean, plat, lbl))
            if (out.size >= 3) break
        }
        return out
    }

    private fun decodeHtml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("\\n", "\n")
        .replace("\\\"", "\"")
        .replace(Regex("&#x([0-9a-fA-F]+);")) {
            runCatching { String(Character.toChars(it.groupValues[1].toInt(16))) }.getOrDefault("")
        }
        .replace(Regex("&#(\\d+);")) {
            runCatching { String(Character.toChars(it.groupValues[1].toInt(10))) }.getOrDefault("")
        }

    /**
     * Prefetches social/web metadata directly from the phone's residential IP (bypasses datacenter blocks on Instagram & YouTube!)
     * within a strict 2.8s budget so chat remains snappy.
     */
    suspend fun prefetchResidentialLinkPreviewsJson(text: String): Pair<JSONArray?, String> = withContext(Dispatchers.IO) {
        val detected = detectUrlsInText(text)
        if (detected.isEmpty()) return@withContext (null to "")

        val badgeArr = JSONArray()
        detected.forEach { d ->
            badgeArr.put(JSONObject().apply {
                put("url", d.url)
                put("platform", d.platform)
                put("label", d.label)
            })
        }

        val jobs = detected.map { item ->
            async {
                withTimeoutOrNull(2800L) {
                    runCatching { fetchSinglePreviewFromPhoneIp(item) }.getOrNull()
                }
            }
        }
        val results = jobs.awaitAll().filterNotNull()
        if (results.isEmpty()) return@withContext (null to badgeArr.toString())

        val arr = JSONArray()
        results.forEach { arr.put(it) }
        arr to badgeArr.toString()
    }

    private fun fetchSinglePreviewFromPhoneIp(item: DetectedLinkUi): JSONObject? {
        if (item.platform == "INSTAGRAM") {
            val codeM = Regex("instagram\\.com/(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE).find(item.url)
            val embedUrl = if (codeM != null) "https://www.instagram.com/p/${codeM.groupValues[1]}/embed/captioned/" else item.url

            var title = ""
            var author = ""
            var caption = ""

            runCatching {
                val req = Request.Builder().url(embedUrl).header("User-Agent", MOBILE_UA).build()
                client.newCall(req).execute().use { r ->
                    if (r.isSuccessful) {
                        val html = r.body?.string().orEmpty()
                        val capHtml = Regex("class=[\"']Caption[\"'][^>]*>([\\s\\S]*?)</div>", RegexOption.IGNORE_CASE)
                            .find(html)?.groupValues?.getOrNull(1).orEmpty()
                        val userHtml = Regex("class=[\"']UsernameText[\"'][^>]*>([^<]+)<", RegexOption.IGNORE_CASE)
                            .find(html)?.groupValues?.getOrNull(1).orEmpty()
                        if (userHtml.isNotBlank()) author = "@" + userHtml.trim().removePrefix("@")
                        if (capHtml.isNotBlank()) {
                            caption = decodeHtml(
                                capHtml.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                                    .replace(Regex("<[^>]+>"), " ")
                            ).replace(Regex("\\s{2,}"), " ").trim()
                        }
                    }
                }
            }

            if (caption.length < 20) {
                runCatching {
                    val req2 = Request.Builder().url(item.url).header("User-Agent", MOBILE_UA).build()
                    client.newCall(req2).execute().use { r ->
                        if (r.isSuccessful) {
                            val html = r.body?.string().orEmpty()
                            title = Regex("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                                .find(html)?.groupValues?.getOrNull(1)?.let { decodeHtml(it) }.orEmpty()
                            val ogDesc = Regex("<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                                .find(html)?.groupValues?.getOrNull(1)?.let { decodeHtml(it) }.orEmpty()
                            if (ogDesc.length > caption.length) caption = ogDesc
                        }
                    }
                }
            }

            if (caption.isNotBlank() || title.isNotBlank()) {
                return JSONObject().apply {
                    put("url", item.url)
                    put("platform", "INSTAGRAM")
                    put("title", title.ifBlank { item.label })
                    put("author", author)
                    put("caption_or_body", caption.take(4500))
                }
            }
        }

        if (item.platform == "YOUTUBE") {
            val enc = URLEncoder.encode(item.url, "UTF-8")
            var ytTitle = ""
            var ytAuthor = ""
            var ytDesc = ""
            runCatching {
                client.newCall(Request.Builder().url("https://www.youtube.com/oembed?url=$enc&format=json").build()).execute().use { r ->
                    if (r.isSuccessful) {
                        val o = JSONObject(r.body?.string().orEmpty())
                        ytTitle = o.optString("title")
                        ytAuthor = o.optString("author_name")
                    }
                }
            }
            runCatching {
                client.newCall(Request.Builder().url(item.url).header("User-Agent", MOBILE_UA).build()).execute().use { r ->
                    if (r.isSuccessful) {
                        val html = r.body?.string().orEmpty()
                        ytDesc = Regex("\"shortDescription\":\"((?:\\\\.|[^\"\\\\]){10,2800})\"")
                            .find(html)?.groupValues?.getOrNull(1)?.let { decodeHtml(it) }.orEmpty()
                    }
                }
            }
            if (ytTitle.isNotBlank() || ytDesc.isNotBlank()) {
                return JSONObject().apply {
                    put("url", item.url)
                    put("platform", "YOUTUBE")
                    put("title", ytTitle.ifBlank { item.label })
                    put("author", ytAuthor)
                    put("caption_or_body", ytDesc.take(4200))
                }
            }
        }

        // Lightweight OpenGraph fallback from residential IP for general sites that block cloud IPs
        runCatching {
            client.newCall(Request.Builder().url(item.url).header("User-Agent", MOBILE_UA).build()).execute().use { r ->
                if (r.isSuccessful) {
                    val cType = r.header("Content-Type").orEmpty().lowercase()
                    if (cType.contains("html")) {
                        val html = r.body?.string().orEmpty().take(140_000)
                        val t = (
                            Regex("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
                                ?: Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
                            )?.let { decodeHtml(it).trim() }.orEmpty()
                        val d = (
                            Regex("<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
                                ?: Regex("<meta[^>]+name=[\"']description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
                            )?.let { decodeHtml(it).trim() }.orEmpty()
                        if (t.isNotBlank() || d.isNotBlank()) {
                            return JSONObject().apply {
                                put("url", item.url)
                                put("platform", item.platform)
                                put("title", t.take(180))
                                put("caption_or_body", d.take(2200))
                            }
                        }
                    }
                }
            }
        }
        return null
    }
}

object SynapseAndroidActionsParser {
    fun parseActions(rawJson: String): List<AndroidActionCardUi> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            val out = mutableListOf<AndroidActionCardUi>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = o.optString("type")
                if (type !in listOf("SET_ALARM", "SET_TIMER", "ADD_CALENDAR")) continue
                out.add(
                    AndroidActionCardUi(
                        id = o.optString("id", "act_$i"),
                        type = type,
                        title = o.optString("title", "Aksi Perangkat"),
                        subtitle = o.optString("subtitle"),
                        hour = o.optInt("hour", 7),
                        minute = o.optInt("minute", 0),
                        durationSeconds = o.optInt("duration_seconds", 1500),
                        startEpochMs = o.optLong("start_epoch_ms", System.currentTimeMillis() + 3600_000L),
                        endEpochMs = o.optLong("end_epoch_ms", System.currentTimeMillis() + 7200_000L),
                        notes = o.optString("notes")
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    fun parseDetectedLinks(rawJson: String): List<DetectedLinkUi> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val u = o.optString("url")
                if (u.isBlank()) null
                else DetectedLinkUi(
                    url = u,
                    platform = o.optString("platform", "WEB"),
                    label = o.optString("label").ifBlank { o.optString("title").ifBlank { u.take(42) } }
                )
            }
        }.getOrDefault(emptyList())
    }

    fun executeNativeAndroidAction(context: Context, act: AndroidActionCardUi, onFeedback: (String) -> Unit) {
        runCatching {
            when (act.type) {
                "SET_ALARM" -> {
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, act.hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, act.minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, act.notes.ifBlank { act.subtitle })
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    onFeedback("Membuka Jam Sistem untuk Alarm ${"%02d:%02d".format(act.hour, act.minute)}")
                }
                "SET_TIMER" -> {
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, act.durationSeconds)
                        putExtra(AlarmClock.EXTRA_MESSAGE, act.notes.ifBlank { act.subtitle })
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    onFeedback("Memulai Timer Sistem (${act.subtitle})")
                }
                "ADD_CALENDAR" -> {
                    val intent = Intent(Intent.ACTION_INSERT).apply {
                        data = CalendarContract.Events.CONTENT_URI
                        putExtra(CalendarContract.Events.TITLE, act.title)
                        putExtra(CalendarContract.Events.DESCRIPTION, act.notes)
                        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, act.startEpochMs)
                        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, act.endEpochMs)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    onFeedback("Membuka Kalender untuk menyimpan agenda: ${act.title}")
                }
            }
        }.onFailure {
            onFeedback("Aplikasi sistem terkait tidak ditemukan di perangkat ini.")
        }
    }
}

@Composable
fun SynapseAndroidActionCardsSection(
    actions: List<AndroidActionCardUi>,
    bgCard: Color,
    ink1: Color,
    ink2: Color,
    accent: Color,
    emerald: Color,
    amber: Color,
    borderCol: Color,
    onTriggerAction: (AndroidActionCardUi) -> Unit
) {
    if (actions.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        actions.forEach { act ->
            val (tone, glyph, btnLabel) = when (act.type) {
                "SET_ALARM" -> Triple(amber, GeminiGlyph.ALARM, "Pasang Alarm")
                "SET_TIMER" -> Triple(emerald, GeminiGlyph.TIMER, "Mulai Timer")
                else -> Triple(accent, GeminiGlyph.CALENDAR, "Buka Kalender")
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(bgCard)
                    .border(1.dp, tone.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                    .clickable { onTriggerAction(act) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(tone.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        GeminiGlyphIcon(glyph, tone, size = 22.dp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = act.title,
                            color = ink1,
                            fontSize = 15.8.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (act.subtitle.isNotBlank()) {
                            Text(
                                text = act.subtitle,
                                color = ink2,
                                fontSize = 13.6.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .clip(CircleShape)
                        .background(tone)
                        .padding(horizontal = 15.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = btnLabel,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

package id.gayuh.nexus.synapse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SynapseV150FeaturesTest {

    private fun buildMinimalDocx(xmlContent: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(xmlContent.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun buildMinimalPdf(streamBody: String): ByteArray {
        val pdf = """
            %PDF-1.4
            1 0 obj
            << /Type /Catalog /Pages 2 0 R >>
            endobj
            4 0 obj
            << /Length ${streamBody.length} >>
            stream
            $streamBody
            endstream
            endobj
            %%EOF
        """.trimIndent()
        return pdf.toByteArray(Charsets.ISO_8859_1)
    }

    private fun wibEpochMillis(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta")).apply {
            clear()
            set(year, month1Based - 1, day, hour, minute, 0)
        }
        return cal.timeInMillis
    }

    @Test
    fun documentExtractor_handlesMarkdownAndTruncationAndHeader() {
        val content = "Judul Catatan\n" + "a".repeat(200)
        val res = SynapseDocumentExtractor.extractFromBytes(
            rawFileName = "../../rencana minggu ini.md",
            mimeType = "text/markdown",
            bytes = content.toByteArray(Charsets.UTF_8),
            maxPromptChars = 80
        )
        assertEquals("rencana minggu ini.md", res.displayName)
        assertEquals("MD", res.badge)
        assertTrue(res.isTruncated)
        assertEquals(80, res.extractedText.length)
        assertFalse(res.needsBinaryUpload)
        val header = SynapseDocumentExtractor.buildPromptHeader(res.displayName, res.sizeBytes, res.isTruncated)
        assertTrue(header.contains("LAMPIRAN: rencana minggu ini.md"))
        assertTrue(header.contains("dipotong otomatis"))
    }

    @Test
    fun documentExtractor_extractsDocxWordDocumentXml() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Ringkasan &amp; Target</w:t></w:r></w:p>
                <w:p><w:r><w:t>Tenis Selasa pukul 19:00</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val docx = buildMinimalDocx(xml)
        val res = SynapseDocumentExtractor.extractFromBytes(
            rawFileName = "jadwal.docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            bytes = docx
        )
        assertEquals("DOCX", res.badge)
        assertFalse(res.needsBinaryUpload)
        assertTrue(res.extractedText.contains("Ringkasan & Target"))
        assertTrue(res.extractedText.contains("Tenis Selasa pukul 19:00"))
    }

    @Test
    fun documentExtractor_extractsPdfTextAndDetectsScanFallback() {
        val textPdf = buildMinimalPdf("BT /F1 12 Tf (Laporan HRV Mingguan Stabil 62 ms) Tj ET")
        val resText = SynapseDocumentExtractor.extractFromBytes("laporan.pdf", "application/pdf", textPdf)
        assertEquals("PDF", resText.badge)
        assertTrue(resText.needsBinaryUpload)
        assertFalse(resText.isScanPdfFallback)
        assertTrue(resText.extractedText.contains("Laporan HRV Mingguan Stabil 62 ms"))

        val scanPdf = "%PDF-1.4\n%%EOF".toByteArray(Charsets.ISO_8859_1)
        val resScan = SynapseDocumentExtractor.extractFromBytes("scan.pdf", "application/pdf", scanPdf)
        assertTrue(resScan.isScanPdfFallback)
        assertTrue(resScan.needsBinaryUpload)
    }

    @Test
    fun documentExtractor_handlesEmptyAndCorruptAndPresignMime() {
        val empty = SynapseDocumentExtractor.extractFromBytes("kosong.txt", "text/plain", ByteArray(0))
        assertEquals("", empty.extractedText)
        assertEquals(0L, empty.sizeBytes)

        val corruptDocx = SynapseDocumentExtractor.extractFromBytes("rusak.docx", null, "bukan zip".toByteArray())
        assertEquals("DOCX", corruptDocx.badge)
        assertEquals("", corruptDocx.extractedText)

        assertEquals("application/pdf", SynapseDocumentExtractor.resolveSafePresignMime("a.pdf", "application/pdf"))
        assertEquals("text/plain", SynapseDocumentExtractor.resolveSafePresignMime("a.xml", "application/xml"))
        assertEquals("application/octet-stream", SynapseDocumentExtractor.resolveSafePresignMime("a.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
    }

    @Test
    fun notificationRules_scheduledHabitLocksWibAcrossUtcJvm() {
        val origTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val quiet = QuietHoursConfig(enabled = true, startHour = 22, startMinute = 30, endHour = 6, endMinute = 0)
            val preTennis = SynapseNotificationRulesEngine.starterRules().first { it.id == "starter_pre_tennis_tue" }

            // Tuesday 2026-12-22 08:10 WIB (01:10 UTC)
            val tueMorning = wibEpochMillis(2026, 12, 22, 8, 10)
            assertTrue(SynapseNotificationRulesEngine.matchesScheduledRule(preTennis, tueMorning, quiet))

            // Wednesday 2026-12-23 08:10 WIB
            val wedMorning = wibEpochMillis(2026, 12, 23, 8, 10)
            assertFalse(SynapseNotificationRulesEngine.matchesScheduledRule(preTennis, wedMorning, quiet))

            // Dedup same day
            val stamped = preTennis.copy(lastTriggeredDateWib = SynapseNotificationRulesEngine.dateKeyWib(tueMorning))
            assertFalse(SynapseNotificationRulesEngine.matchesScheduledRule(stamped, tueMorning, quiet))
        } finally {
            TimeZone.setDefault(origTz)
        }
    }

    @Test
    fun notificationRules_postActivityWatermarkAndQuietHours() {
        val quiet = QuietHoursConfig(enabled = true, startHour = 22, startMinute = 30, endHour = 6, endMinute = 0)
        val postTennis = SynapseNotificationRulesEngine.starterRules().first { it.id == "starter_post_tennis_auto" }

        val activeTime = wibEpochMillis(2026, 12, 22, 20, 45)
        val quietTime = wibEpochMillis(2026, 12, 22, 23, 15)

        assertTrue(SynapseNotificationRulesEngine.isInQuietHoursWib(quietTime, quiet))
        assertFalse(SynapseNotificationRulesEngine.isInQuietHoursWib(activeTime, quiet))

        // Held during quiet hours
        assertFalse(SynapseNotificationRulesEngine.matchesPostActivityRule(postTennis, "evt_101", "Garmin Tennis Evening", quietTime, quiet))
        // Fires during active hours
        assertTrue(SynapseNotificationRulesEngine.matchesPostActivityRule(postTennis, "evt_101", "Garmin Tennis Evening", activeTime, quiet))
        // Non-matching keyword skipped
        assertFalse(SynapseNotificationRulesEngine.matchesPostActivityRule(postTennis, "evt_102", "Easy Run 5K", activeTime, quiet))
        // Dedup watermark blocks repeat for same event key
        val afterFire = SynapseNotificationRulesEngine.markRuleExecuted(listOf(postTennis), postTennis.id, activeTime, "evt_101").first()
        assertFalse(SynapseNotificationRulesEngine.matchesPostActivityRule(afterFire, "evt_101", "Garmin Tennis Evening", activeTime, quiet))
        // New event key fires again
        assertTrue(SynapseNotificationRulesEngine.matchesPostActivityRule(afterFire, "evt_103", "Latihan Tenis Pagi", activeTime, quiet))
    }

    @Test
    fun notificationRules_jsonCrudRoundTripAndBiometricThreshold() {
        val custom = NotificationRule(
            id = "custom_bio_1",
            name = "Alert Pemulihan Rendah",
            triggerType = NotificationRuleTrigger.BIOMETRIC_OR_CUSTOM,
            enabled = true,
            daysOfWeekWib = setOf(1, 3, 5),
            hourWib = 9,
            minuteWib = 30,
            activityKeywords = "",
            readinessThreshold = 55,
            promptInstruction = "Cek strategi pemulihan ringan hari ini."
        )
        val raw = SynapseNotificationRulesEngine.serializeRules(listOf(custom))
        val parsed = SynapseNotificationRulesEngine.deserializeRules(raw)
        assertEquals(1, parsed.size)
        assertEquals(custom.id, parsed[0].id)
        assertEquals(custom.triggerType, parsed[0].triggerType)
        assertEquals(custom.daysOfWeekWib, parsed[0].daysOfWeekWib)
        assertEquals(custom.readinessThreshold, parsed[0].readinessThreshold)

        val quiet = QuietHoursConfig(enabled = true)
        val dayTime = wibEpochMillis(2026, 12, 22, 11, 0)
        assertTrue(SynapseNotificationRulesEngine.matchesBiometricCustomRule(parsed[0], 48, dayTime, quiet))
        assertFalse(SynapseNotificationRulesEngine.matchesBiometricCustomRule(parsed[0], 72, dayTime, quiet))
    }
}

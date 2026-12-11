package id.gayuh.nexus.synapse

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class SynapseFoundationCoreTest {

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = fg.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun spokenIndonesianTtsNormalizesScoresClocksAndUnits() {
        val raw = "Kesiapan 82/100 pada 08:00–16:00 WIB, HRV 61 ms, RHR 50 bpm, SpO2 97%."
        val spoken = SynapseAiCleaner.cleanForSpeech(raw)
        assertTrue(spoken.contains("82 dari 100"))
        assertTrue(spoken.contains("jam 8 sampai jam 16 WIB"))
        assertTrue(spoken.contains("61 milidetik"))
        assertTrue(spoken.contains("50 detak per menit"))
        assertTrue(spoken.contains("saturasi oksigen 97 persen"))
    }

    @Test
    fun proseCleanerStripsInternalTelemetryAndTranslationese() {
        val dirty = """
            <deep_layers>{"internal":true}</deep_layers>
            Penting untuk dicatat bahwa jendela fokus emas Anda hari ini sangat stabil.
            ```memory_op
            {"op":"NOOP"}
            ```
        """.trimIndent()
        val clean = SynapseAiCleaner.cleanOutput(dirty, allowCode = false, isStreaming = false)
        assertFalse(clean.contains("deep_layers"))
        assertFalse(clean.contains("NOOP"))
        assertFalse(clean.contains("Penting untuk dicatat"))
        assertTrue(clean.contains("waktu pagi kamu"))
    }

    @Test
    fun uiTextFormatterStripsMetadataAndFormatsWikilinksCleanly() {
        val raw = "[PINNED] [topik:jadwal_kerja] [v2] Fokus pagi terhubung ke [[Pola Tidur WIB|Jam Tidur WIB]] -> stabil."
        val tidy = SynapseUiTextFormatter.tidyCardText(raw)
        assertFalse(tidy.contains("[PINNED]"))
        assertFalse(tidy.contains("[["))
        assertTrue(tidy.contains("Jam Tidur WIB"))
        assertTrue(tidy.contains("→"))
    }

    @Test
    fun retiredModelFirewallUpgradesLegacyIdsSafely() {
        assertEquals("auto", SynapseCloudClient.sanitizeClientModelId("auto"))
        assertEquals("claude-sonnet-5-5", SynapseCloudClient.sanitizeClientModelId("claude-sonnet-5-5"))
        assertEquals("gpt-6-luna", SynapseCloudClient.sanitizeClientModelId("gpt-4o-mini"))
        assertFalse(SynapseCloudClient.sanitizeClientModelId("claude-3-5-haiku").contains("3-5"))
    }

    @Test
    fun artifactAndActionParsersResistMalformedAndEmptyJson() {
        assertTrue(SynapseCloudClient.parseArtifactsList("").isEmpty())
        assertTrue(SynapseCloudClient.parseArtifactsList("not-json").isEmpty())
        val validArt = """[{"kind":"pdf","fileName":"brief.pdf","mimeType":"application/pdf","r2Key":"artifacts/brief.pdf","downloadUrl":"https://tricore-nexus.pages.dev/v1/vault/file?key=artifacts/brief.pdf","sizeKb":42}]"""
        val arts = SynapseCloudClient.parseArtifactsList(validArt)
        assertEquals(1, arts.size)
        assertEquals("brief.pdf", arts.first().fileName)
        assertEquals(42, arts.first().sizeKb)

        val validAct = """[{"id":"act_1","type":"SET_TIMER","title":"Timer Fokus","subtitle":"45 menit","duration_seconds":2700}]"""
        val acts = SynapseAndroidActionsParser.parseActions(validAct)
        assertEquals(1, acts.size)
        assertEquals("SET_TIMER", acts.first().type)
        assertEquals(2700, acts.first().durationSeconds)
    }

    @Test
    fun urlDetectorFindsExternalLinksCleanly() {
        val links = SynapseClientLinkPrefetcher.detectUrlsInText("Coba cek https://github.com/toon-format/toon sekarang.")
        assertEquals(1, links.size)
        assertNotNull(links.first().url)
        assertTrue(links.first().url.startsWith("https://github.com/toon-format/toon"))
    }

    @Test
    fun lightAndDarkPalettesMeetWcagContrastAndTranslucentGlassRules() {
        val light = buildSynapseSurfacePalette(isDaylightTheme = true)
        val dark = buildSynapseSurfacePalette(isDaylightTheme = false)

        assertTrue(light.bgApp.luminance() > 0.85f)
        assertTrue(dark.bgApp.luminance() < 0.05f)

        assertTrue(contrastRatio(light.ink1, light.bgApp) >= 12.0)
        assertTrue(contrastRatio(light.ink2, light.bgCard) >= 4.5)
        assertTrue(contrastRatio(dark.ink1, dark.bgApp) >= 12.0)
        assertTrue(contrastRatio(dark.ink2, dark.bgCard) >= 4.5)

        assertTrue(light.bgGlass.alpha in 0.65f..0.85f)
        assertTrue(dark.bgGlass.alpha in 0.65f..0.85f)
    }

    @Test
    fun synapseLiveAndMaterialColorSchemeHonorLightAndDarkThemeParity() {
        val light = buildSynapseSurfacePalette(isDaylightTheme = true)
        val dark = buildSynapseSurfacePalette(isDaylightTheme = false)

        assertEquals(light.bgApp, light.liveBg)
        assertEquals(light.bgCard, light.liveSurface)
        assertTrue(light.liveBg.luminance() > 0.85f)
        assertTrue(contrastRatio(light.liveInk, light.liveBg) >= 12.0)

        assertEquals(dark.bgApp, dark.liveBg)
        assertTrue(dark.liveBg.luminance() < 0.05f)
        assertTrue(contrastRatio(dark.liveInk, dark.liveBg) >= 12.0)

        val lightM3 = buildSynapseMaterialColorScheme(light)
        val darkM3 = buildSynapseMaterialColorScheme(dark)
        assertEquals(light.accent, lightM3.primary)
        assertEquals(dark.accent, darkM3.primary)
    }

    @Test
    fun typographyScaleLocksToFiveIntegerStepsWithoutFractions() {
        assertEquals(listOf(12, 14, 16, 18, 28), SynapseTypeTokens.allSizesSp)
        assertEquals(28, SynapseTypeTokens.Display.fontSize.value.toInt())
        assertEquals(18, SynapseTypeTokens.Title.fontSize.value.toInt())
        assertEquals(16, SynapseTypeTokens.Body.fontSize.value.toInt())
        assertEquals(14, SynapseTypeTokens.Label.fontSize.value.toInt())
        assertEquals(12, SynapseTypeTokens.Meta.fontSize.value.toInt())
        assertEquals("tnum", SynapseTypeTokens.Meta.fontFeatureSettings)
    }

    @Test
    fun spatialGridEnforcesFourPointMultiplesAndFortyEightDpTouchFloor() {
        assertEquals(48, SynapseSpaceTokens.minTouchTargetDp)
        assertTrue(SynapseSpaceTokens.allGridDp.all { it % 4 == 0 })
    }
}

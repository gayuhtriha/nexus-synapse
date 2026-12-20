package id.gayuh.nexus.synapse

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardHygieneAndQaTest {

    @Test
    fun extractFirstDeepAccordionMarkdownStopsAtFirstMatch() {
        val layers = JSONArray()
            .put(JSONObject().put("type", "METRIC_BENTO").put("markdown", "bento"))
            .put(JSONObject().put("type", "DEEP_ACCORDION").put("markdown", "### Poin Eksekutif Lanjutan\n- Poin pertama utuh."))
            .put(JSONObject().put("type", "DEEP_ACCORDION").put("markdown", "DUPLICATE_SHOULD_BE_IGNORED"))

        val out = extractFirstDeepAccordionMarkdown(layers)
        assertEquals("### Poin Eksekutif Lanjutan\n- Poin pertama utuh.", out)
    }

    @Test
    fun extractFirstDeepAccordionMarkdownHandlesNullAndEmptySafely() {
        assertEquals("", extractFirstDeepAccordionMarkdown(null))
        assertEquals("", extractFirstDeepAccordionMarkdown(JSONArray()))
        val noAccordion = JSONArray().put(JSONObject().put("type", "COPY_DECK").put("content", "x"))
        assertEquals("", extractFirstDeepAccordionMarkdown(noAccordion))
    }

    @Test
    fun synapseAiCleanerPreservesOverflowHeadingAndHandlesEmptyInput() {
        assertEquals("", SynapseAiCleaner.cleanOutput("", allowCode = false, isStreaming = false))
        val raw = "Ringkasan utama.\n\n### Poin Eksekutif Lanjutan\n- Poin 1 utuh sampai titik."
        val cleaned = SynapseAiCleaner.cleanOutput(raw, allowCode = false, isStreaming = false)
        assertTrue(cleaned.contains("Poin Eksekutif Lanjutan"))
        assertTrue(cleaned.contains("Poin 1 utuh sampai titik."))
    }

    @Test
    fun normalizeProductionNexusUrlMigratesPreviewSubdomains() {
        assertEquals(
            PRODUCTION_NEXUS_URL,
            normalizeProductionNexusUrl("https://refactor-gelombang-h-nexus-s.tricore-nexus.pages.dev/")
        )
        assertEquals(PRODUCTION_NEXUS_URL, normalizeProductionNexusUrl(""))
        assertEquals(PRODUCTION_NEXUS_URL, normalizeProductionNexusUrl("https://tricore-nexus.pages.dev"))
    }

    @Test
    fun sanitizeZipEntryPathBlocksTraversalAndBackslashes() {
        assertEquals("etc/passwd", sanitizeZipEntryPath("../../etc/passwd"))
        assertEquals("notes/daily.md", sanitizeZipEntryPath("\\notes\\./daily.md"))
        assertEquals("", sanitizeZipEntryPath("/../.."))
    }
}

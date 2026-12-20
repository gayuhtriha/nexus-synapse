package id.gayuh.nexus.synapse

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream

data class ExtractedDocumentResult(
    val displayName: String,
    val badge: String,
    val extractedText: String,
    val sizeBytes: Long,
    val isTruncated: Boolean,
    val needsBinaryUpload: Boolean = false,
    val isScanPdfFallback: Boolean = false,
    val safePresignMime: String = "application/octet-stream"
)

/**
 * Pure-Kotlin universal document extractor (zero external dependencies, R8-safe, JVM testable).
 * Supports Markdown, TXT, CSV, JSON, XML, LOG, DOCX (ZIP word/document.xml), and PDF (FlateDecode + literal/hex text streams).
 */
object SynapseDocumentExtractor {
    const val MAX_FILE_BYTES: Long = 10L * 1024L * 1024L // 10 MB hard cap
    const val MAX_PROMPT_CHARS: Int = 14_000
    private const val MAX_DOCX_XML_BYTES: Int = 4 * 1024 * 1024
    private const val MAX_PDF_INFLATE_BYTES: Int = 2 * 1024 * 1024
    private const val MAX_PDF_STREAMS: Int = 80

    val SUPPORTED_MIME_TYPES: Array<String> = arrayOf(
        "application/pdf",
        "text/markdown",
        "text/plain",
        "text/csv",
        "application/json",
        "application/xml",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "*/*"
    )

    private val TEXT_EXTENSIONS = setOf(
        "md", "markdown", "txt", "csv", "tsv", "json", "xml", "log",
        "yaml", "yml", "kt", "py", "ts", "js", "sql", "html", "css"
    )

    fun sanitizeDisplayName(rawName: String?): String {
        val base = rawName.orEmpty()
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .trim()
        val cleaned = base.replace(Regex("[^A-Za-z0-9._()\\- ]"), "_").trim()
        return cleaned.ifBlank { "dokumen.txt" }.take(96)
    }

    fun formatSizeHuman(bytes: Long): String {
        if (bytes < 0L) return "0 B"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${(bytes / 1024.0).let { if (it < 10.0) String.format(Locale.US, "%.1f", it) else "${it.toInt()}" }} KB"
            else -> "${String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))} MB"
        }
    }

    fun resolveBadge(fileName: String, mimeType: String?): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = mimeType.orEmpty().lowercase(Locale.ROOT).substringBefore(';').trim()
        return when {
            ext == "pdf" || mime == "application/pdf" -> "PDF"
            ext == "docx" || mime.contains("wordprocessingml") -> "DOCX"
            ext == "md" || ext == "markdown" || mime == "text/markdown" -> "MD"
            ext == "csv" || ext == "tsv" || mime == "text/csv" -> "CSV"
            ext == "json" || mime == "application/json" -> "JSON"
            ext == "xml" || mime == "application/xml" -> "XML"
            ext == "log" -> "LOG"
            ext == "txt" || mime == "text/plain" -> "TXT"
            ext in TEXT_EXTENSIONS -> ext.uppercase(Locale.ROOT).take(4)
            mime.startsWith("image/") -> "IMG"
            else -> "FILE"
        }
    }

    fun resolveSafePresignMime(fileName: String, declaredMime: String?): String {
        val badge = resolveBadge(fileName, declaredMime)
        val mime = declaredMime.orEmpty().lowercase(Locale.ROOT).substringBefore(';').trim()
        return when {
            badge == "PDF" -> "application/pdf"
            badge == "JSON" -> "application/json"
            badge == "MD" -> "text/markdown"
            badge == "CSV" -> "text/csv"
            badge == "TXT" || badge == "LOG" || badge == "XML" -> "text/plain"
            mime.startsWith("image/") && mime in setOf("image/png", "image/jpeg", "image/webp", "image/gif") -> mime
            else -> "application/octet-stream"
        }
    }

    fun buildPromptHeader(displayName: String, sizeBytes: Long, isTruncated: Boolean): String {
        val truncTag = if (isTruncated) " | dipotong otomatis" else ""
        return "[LAMPIRAN: $displayName | ${formatSizeHuman(sizeBytes)}$truncTag]"
    }

    fun isSupportedDocument(fileName: String, mimeType: String?): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = mimeType.orEmpty().lowercase(Locale.ROOT).substringBefore(';').trim()
        return ext == "pdf" ||
            ext == "docx" ||
            ext in TEXT_EXTENSIONS ||
            mime in setOf(
                "application/pdf",
                "text/markdown",
                "text/plain",
                "text/csv",
                "application/json",
                "application/xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            ) ||
            mime.startsWith("text/") ||
            mime.startsWith("image/")
    }

    fun extractFromBytes(
        rawFileName: String?,
        mimeType: String?,
        bytes: ByteArray,
        maxPromptChars: Int = MAX_PROMPT_CHARS
    ): ExtractedDocumentResult {
        val name = sanitizeDisplayName(rawFileName)
        val badge = resolveBadge(name, mimeType)
        val size = bytes.size.toLong()
        val safeMime = resolveSafePresignMime(name, mimeType)

        if (bytes.isEmpty()) {
            return ExtractedDocumentResult(
                displayName = name,
                badge = badge,
                extractedText = "",
                sizeBytes = 0L,
                isTruncated = false,
                safePresignMime = safeMime
            )
        }

        return when (badge) {
            "DOCX" -> {
                val rawDocxText = extractDocxText(bytes).trim()
                val truncated = rawDocxText.length > maxPromptChars
                val sliced = if (truncated) rawDocxText.take(maxPromptChars) else rawDocxText
                ExtractedDocumentResult(
                    displayName = name,
                    badge = badge,
                    extractedText = sliced,
                    sizeBytes = size,
                    isTruncated = truncated,
                    needsBinaryUpload = false,
                    safePresignMime = safeMime
                )
            }
            "PDF" -> {
                val rawPdfText = extractPdfTextSafe(bytes).trim()
                val isScan = rawPdfText.length < 24
                val truncated = rawPdfText.length > maxPromptChars
                val sliced = when {
                    isScan -> "[PDF ini tampak berisi gambar/scan tanpa lapisan teks lokal. Berkas dikirim ke R2 jika tersedia untuk analisis server.]"
                    truncated -> rawPdfText.take(maxPromptChars)
                    else -> rawPdfText
                }
                ExtractedDocumentResult(
                    displayName = name,
                    badge = badge,
                    extractedText = sliced,
                    sizeBytes = size,
                    isTruncated = truncated && !isScan,
                    needsBinaryUpload = true,
                    isScanPdfFallback = isScan,
                    safePresignMime = "application/pdf"
                )
            }
            else -> {
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val mime = mimeType.orEmpty().lowercase(Locale.ROOT)
                val isText = ext in TEXT_EXTENSIONS || mime.startsWith("text/") || mime in setOf("application/json", "application/xml")
                if (!isText) {
                    return ExtractedDocumentResult(
                        displayName = name,
                        badge = badge,
                        extractedText = "",
                        sizeBytes = size,
                        isTruncated = false,
                        needsBinaryUpload = true,
                        safePresignMime = safeMime
                    )
                }
                val decoded = bytes.toString(Charsets.UTF_8).replace("\r\n", "\n").trim()
                val truncated = decoded.length > maxPromptChars
                val sliced = if (truncated) decoded.take(maxPromptChars) else decoded
                ExtractedDocumentResult(
                    displayName = name,
                    badge = badge,
                    extractedText = sliced,
                    sizeBytes = size,
                    isTruncated = truncated,
                    needsBinaryUpload = false,
                    safePresignMime = safeMime
                )
            }
        }
    }

    /**
     * Extracts plain text from DOCX (`word/document.xml`) using standard ZipInputStream and pure Kotlin XML parsing.
     * Safe against ZIP bombs via hard byte cap.
     */
    internal fun extractDocxText(zipBytes: ByteArray): String {
        var xmlText = ""
        runCatching {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val norm = entry.name.replace('\\', '/').trimStart('/')
                    if (!entry.isDirectory && norm.equals("word/document.xml", ignoreCase = true)) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        var total = 0
                        while (true) {
                            val r = zis.read(buf)
                            if (r == -1) break
                            total += r
                            if (total > MAX_DOCX_XML_BYTES) break
                            out.write(buf, 0, r)
                        }
                        xmlText = out.toByteArray().toString(Charsets.UTF_8)
                        zis.closeEntry()
                        break
                    }
                    zis.closeEntry()
                }
            }
        }
        if (xmlText.isBlank()) return ""
        return parseWordDocumentXmlToText(xmlText)
    }

    internal fun parseWordDocumentXmlToText(xml: String): String {
        val sb = StringBuilder(minOf(xml.length, MAX_PROMPT_CHARS + 512))
        var i = 0
        var inTextNode = false
        val len = xml.length
        while (i < len && sb.length < MAX_PROMPT_CHARS * 2) {
            val ch = xml[i]
            if (ch == '<') {
                val closeIdx = xml.indexOf('>', i + 1)
                if (closeIdx == -1) break
                val rawTag = xml.substring(i + 1, closeIdx).trim()
                when {
                    rawTag.startsWith("w:t ") || rawTag == "w:t" -> inTextNode = true
                    rawTag == "/w:t" -> inTextNode = false
                    rawTag == "/w:p" || rawTag == "w:br" || rawTag.startsWith("w:br ") || rawTag.startsWith("w:br/") -> {
                        if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                    }
                    rawTag == "w:tab" || rawTag.startsWith("w:tab/") -> sb.append('\t')
                }
                i = closeIdx + 1
            } else {
                if (inTextNode) {
                    if (ch == '&') {
                        val semi = xml.indexOf(';', i + 1)
                        if (semi in (i + 2)..(i + 10)) {
                            val ent = xml.substring(i + 1, semi)
                            val decoded = when (ent) {
                                "lt" -> "<"
                                "gt" -> ">"
                                "amp" -> "&"
                                "quot" -> "\""
                                "apos" -> "'"
                                else -> if (ent.startsWith("#x")) {
                                    ent.removePrefix("#x").toIntOrNull(16)?.toChar()?.toString() ?: ""
                                } else if (ent.startsWith("#")) {
                                    ent.removePrefix("#").toIntOrNull(10)?.toChar()?.toString() ?: ""
                                } else ""
                            }
                            sb.append(decoded)
                            i = semi + 1
                            continue
                        }
                    }
                    sb.append(ch)
                }
                i++
            }
        }
        return sb.toString()
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    /**
     * Lightweight, OOM-safe PDF text extractor supporting uncompressed & FlateDecode content streams.
     * Extracts literal strings `(...) Tj`, array strings `[...] TJ`, and UTF-16BE / hex strings.
     */
    internal fun extractPdfTextSafe(pdfBytes: ByteArray): String {
        if (pdfBytes.size < 8) return ""
        val header = String(pdfBytes, 0, minOf(16, pdfBytes.size), Charsets.ISO_8859_1)
        if (!header.contains("%PDF-")) return ""

        val rawLatin = String(pdfBytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var cursor = 0
        var streamCount = 0

        while (cursor < rawLatin.length && streamCount < MAX_PDF_STREAMS && out.length < MAX_PROMPT_CHARS * 2) {
            val sIdx = rawLatin.indexOf("stream", cursor)
            if (sIdx == -1) break
            // Verify keyword boundary before "stream" (avoid matching "endstream")
            if (sIdx >= 3 && rawLatin.substring(sIdx - 3, sIdx) == "end") {
                cursor = sIdx + 6
                continue
            }
            var dataStart = sIdx + 6
            if (dataStart < rawLatin.length && rawLatin[dataStart] == '\r') dataStart++
            if (dataStart < rawLatin.length && rawLatin[dataStart] == '\n') dataStart++
            else {
                cursor = sIdx + 6
                continue
            }
            val eIdx = rawLatin.indexOf("endstream", dataStart)
            if (eIdx == -1) break
            cursor = eIdx + 9
            streamCount++

            var dataEnd = eIdx
            while (dataEnd > dataStart && (pdfBytes[dataEnd - 1] == '\n'.code.toByte() || pdfBytes[dataEnd - 1] == '\r'.code.toByte())) {
                dataEnd--
            }
            val dictWindowStart = maxOf(0, sIdx - 400)
            val dictHint = rawLatin.substring(dictWindowStart, sIdx)
            val isFlate = dictHint.contains("/FlateDecode")
            val isImage = dictHint.contains("/Subtype /Image") || dictHint.contains("/Subtype/Image")
            if (isImage) continue

            val sliceLen = dataEnd - dataStart
            if (sliceLen <= 0 || sliceLen > MAX_PDF_INFLATE_BYTES) continue

            val content = if (isFlate) {
                runCatching {
                    InflaterInputStream(ByteArrayInputStream(pdfBytes, dataStart, sliceLen)).use { inf ->
                        val baos = ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        var total = 0
                        while (true) {
                            val r = inf.read(buf)
                            if (r == -1) break
                            total += r
                            if (total > MAX_PDF_INFLATE_BYTES) break
                            baos.write(buf, 0, r)
                        }
                        baos.toByteArray().toString(Charsets.ISO_8859_1)
                    }
                }.getOrDefault("")
            } else {
                String(pdfBytes, dataStart, sliceLen, Charsets.ISO_8859_1)
            }

            if (content.contains("BT") && (content.contains("Tj") || content.contains("TJ"))) {
                val extracted = extractTextOperatorsFromStream(content)
                if (extracted.isNotBlank()) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(extracted)
                }
            }
        }
        return out.toString().replace(Regex("[ \\t]{2,}"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun extractTextOperatorsFromStream(content: String): String {
        val sb = StringBuilder()
        var i = 0
        val len = content.length
        while (i < len) {
            when (content[i]) {
                '(' -> {
                    val lit = StringBuilder()
                    var depth = 1
                    i++
                    while (i < len && depth > 0) {
                        val c = content[i]
                        if (c == '\\' && i + 1 < len) {
                            val n = content[++i]
                            when (n) {
                                'n' -> lit.append('\n')
                                'r' -> lit.append('\r')
                                't' -> lit.append('\t')
                                'b', 'f' -> lit.append(' ')
                                '(', ')', '\\' -> lit.append(n)
                                in '0'..'7' -> {
                                    var oct = n.toString()
                                    if (i + 1 < len && content[i + 1] in '0'..'7') oct += content[++i]
                                    if (i + 1 < len && content[i + 1] in '0'..'7') oct += content[++i]
                                    val code = oct.toIntOrNull(8) ?: 32
                                    if (code >= 32 || code == 10 || code == 9) lit.append(code.toChar())
                                }
                                else -> lit.append(n)
                            }
                        } else if (c == '(') {
                            depth++
                            lit.append(c)
                        } else if (c == ')') {
                            depth--
                            if (depth > 0) lit.append(c)
                        } else {
                            lit.append(c)
                        }
                        i++
                    }
                    if (lit.isNotEmpty()) sb.append(lit)
                }
                '<' -> {
                    if (i + 1 < len && content[i + 1] != '<') {
                        val close = content.indexOf('>', i + 1)
                        if (close > i + 1) {
                            val hex = content.substring(i + 1, close).replace(Regex("[^0-9A-Fa-f]"), "")
                            if (hex.length >= 2) {
                                val padded = if (hex.length % 2 == 1) hex + "0" else hex
                                val bs = ByteArray(padded.length / 2) { idx ->
                                    padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
                                }
                                if (bs.size >= 2 && bs[0] == 0xFE.toByte() && bs[1] == 0xFF.toByte()) {
                                    var p = 2
                                    while (p + 1 < bs.size) {
                                        val cp = ((bs[p].toInt() and 0xFF) shl 8) or (bs[p + 1].toInt() and 0xFF)
                                        if (cp >= 32 || cp == 10 || cp == 9) sb.append(cp.toChar())
                                        p += 2
                                    }
                                } else {
                                    for (b in bs) {
                                        val v = b.toInt() and 0xFF
                                        if (v >= 32 || v == 10 || v == 9) sb.append(v.toChar())
                                    }
                                }
                            }
                            i = close + 1
                            continue
                        }
                    }
                    i++
                }
                'T' -> {
                    if (i + 1 < len && (content[i + 1] == 'd' || content[i + 1] == 'D' || content[i + 1] == '*')) {
                        if (sb.isNotEmpty() && sb.last() != '\n') sb.append(' ')
                    }
                    i++
                }
                '\'' -> {
                    if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                    i++
                }
                else -> i++
            }
        }
        return sb.toString()
    }
}

package id.gayuh.nexus.synapse

data class SynapseSegment(val isCode: Boolean, val lang: String, val content: String)

object SynapseAiCleaner {
    private val INTERNAL_FENCES = setOf(
        "deep_layers", "thought", "thoughts", "thinking", "memory_op",
        "memory_patch", "memory_extract", "vault_ops", "telemetry",
        "internal_json", "logger", "context", "memory", "vault",
        "metadata", "structured_data"
    )
    private val XML_DEEP_RE = Regex("(?is)<(?:deep_layers|memory_extract|vault_ops|internal_thought)>.*?(?:</(?:deep_layers|memory_extract|vault_ops|internal_thought)>|$)")
    private val TRACE_RE = Regex("\\[Trace:\\s*[^\\]]+\\]", RegexOption.IGNORE_CASE)
    private val LOGGER_PFX_RE = Regex("(?i)\\b(?:logger|deep_layers|structured_data|context_patch|memory_extract|vault_ops)\\s*[:\\-]\\s*(?=\\{)")
    private val STIFF_INTRO_RE = Regex("(?i)(?:^(?:halo!?\\s*)?saya adalah 3-cortex,?[^.\\n]*\\.?\\s*|,?\\s*diintegrasikan dengan perangkat[^.\\n]*\\.?)")
    private val QUOTED_KEY_RE = Regex("\\x22[^\\x22]+\\x22\\s*:")
    private val LEAD_OBJ_RE = Regex("^\\{\\s*\\x22[^\\x22]+\\x22\\s*:")
    private val LEAD_ARR_RE = Regex("^\\[\\s*(?:\\{|\\x22[^\\x22]+\\x22\\s*,)")
    private val HOLDBACK_PREFIXES = listOf(
        "<deep_layers", "<memory_extract", "<vault_ops", "<internal_thought",
        "```deep_layers", "```memory", "```vault", "```telemetry", "```internal",
        "{\"deep_layers", "{\"memory_extract", "{\"vault_ops", "{\"memory_op", "[Trace:"
    )

    private val NEG_CLAUSE_RE = Regex(
        "(?i)\\b(?:jangan(?!\\s+lupa\\b)|tanpa|bukan|hindari|anti|dilarang|tidak\\s+(?:usah|perlu)|gak\\s+(?:usah|perlu)|no|without|avoid)\\b(?:(?!\\b(?:tapi|melainkan|langsung|cukup|tolong|buatkan|tuliskan)\\b)[^,.;!?\\n]){0,28}\\b(?:json|kode|code|script|typescript|javascript|kotlin|python|sql|pgvector|html|css|curl|yaml|xml|regex|bash|shell)\\b(?:\\s*(?:atau|dan|or|and|/)\\s*\\b(?:json|kode|code|script|typescript|javascript|kotlin|python|sql|pgvector|html|css|curl|yaml|xml|regex|bash|shell)\\b)*"
    )
    private val NON_PROG_RE = Regex(
        "(?i)\\bkode\\s+(?:pos|otp|promo|voucher|booking|etik|referral|unik|area|negara|telepon|akses|verifikasi|bayar|billing|tiket)\\b|\\bscript\\s+(?:video|iklan|konten|cerita|film|narasi|voice\\s*over|podcast|tiktok|reels|shorts)\\b"
    )
    private val POS_CODE_RE = Regex(
        "(?i)\\b(?:json|typescript|javascript|kotlin|sql|pgvector|html|css|curl|yaml|xml|regex|bash|shell|dockerfile)\\b|\\bpython\\b(?!\\s*(?:ular|reticulatus))|\\b(?:kode|code|script)\\s+(?:program|python|kotlin|ts|js|sql|html|css|api|backend|frontend|fungsi|function|class|worker)\\b|\\b(?:buatkan|tulis(?:kan)?|berikan|generate|contoh|tampilkan)\\s+(?:langsung\\s+)?(?:payload\\s+|format\\s+|struktur\\s+|snippet\\s+)?(?:json|kode|code|script)\\b"
    )

    private val FILLER_OPENERS_RE = Regex(
        "(?i)^(?:oke|baik|siap|tentu|nah|catatan|berikut(?:\\s+adalah)?|jadwalmu\\s+sudah\\s+kucatat(?:\\s+di\\s+memori\\s+global)?|sudah\\s+kucatat|saya\\s+catat)\\s*[,:.!\\-]*\\s*"
    )

    fun userAskedForCodeOrJson(prompt: String): Boolean {
        val cleaned = prompt.replace(NON_PROG_RE, " ").replace(NEG_CLAUSE_RE, " ")
        return POS_CODE_RE.containsMatchIn(cleaned)
    }

    private fun isStrictJson(s: String): Boolean {
        val t = s.trim()
        if (t.length < 2) return false
        if (t.first() == '{' && t.last() == '}') return QUOTED_KEY_RE.containsMatchIn(t) && LEAD_OBJ_RE.containsMatchIn(t)
        if (t.first() == '[' && t.last() == ']') return LEAD_ARR_RE.containsMatchIn(t)
        return false
    }

    private fun findPartialSuffixHoldback(text: String): Int? {
        for (marker in HOLDBACK_PREFIXES) {
            val maxCheck = minOf(text.length, marker.length - 1)
            for (len in maxCheck downTo 2) {
                if (text.endsWith(marker.substring(0, len), ignoreCase = true)) {
                    return text.length - len
                }
            }
        }
        return null
    }

    fun cleanOutput(raw: String, allowCode: Boolean, isStreaming: Boolean = false): String {
        if (raw.isBlank()) return ""
        val pre = raw.replace(XML_DEEP_RE, "").replace(TRACE_RE, "").replace(LOGGER_PFX_RE, "")
        val out0 = StringBuilder(pre.length)
        var i0 = 0
        val n0 = pre.length
        while (i0 < n0) {
            val ch = pre[i0]
            if ((ch == '`' || ch == '~') && i0 + 2 < n0 && pre[i0 + 1] == ch && pre[i0 + 2] == ch) {
                var fLen = 0
                var j = i0
                while (j < n0 && pre[j] == ch) { fLen++; j++ }
                var lineEnd = j
                while (lineEnd < n0 && pre[lineEnd] != '\n') lineEnd++
                val label = pre.substring(j, lineEnd).trim().lowercase().split(" ").firstOrNull().orEmpty()
                var k = if (lineEnd < n0) lineEnd + 1 else n0
                var closeStart = -1
                var closeEnd = n0
                while (k < n0) {
                    if (pre[k] == ch) {
                        var run = 0
                        val rs = k
                        while (k < n0 && pre[k] == ch) { run++; k++ }
                        if (run >= fLen) { closeStart = rs; closeEnd = k; break }
                    } else k++
                }
                val body = if (closeStart != -1) pre.substring(minOf(lineEnd + 1, closeStart), closeStart) else pre.substring(minOf(lineEnd + 1, n0))
                val isInternal = label in INTERNAL_FENCES || body.contains("deep_layers") || body.contains("memory_op") || body.contains("vault_ops")
                val isJsonFence = (label == "json" || label == "jsonc" || label.isEmpty()) && (label.startsWith("json") || isStrictJson(body))
                if (isInternal || (!allowCode && isJsonFence)) {
                    i0 = closeEnd
                    if (i0 < n0 && pre[i0] == '\r') i0++
                    if (i0 < n0 && pre[i0] == '\n') i0++
                    continue
                }
                out0.append(pre, i0, closeEnd)
                i0 = closeEnd
                continue
            }
            out0.append(ch)
            i0++
        }

        var text = out0.toString()
        if (!allowCode) {
            val n = text.length
            val out = StringBuilder(n)
            var i = 0
            while (i < n) {
                val ch = text[i]
                if ((ch == '`' || ch == '~') && i + 2 < n && text[i + 1] == ch && text[i + 2] == ch) {
                    var fLen = 0
                    while (i < n && text[i] == ch) { fLen++; out.append(text[i++]) }
                    while (i < n) {
                        if (text[i] == ch) {
                            var run = 0
                            while (i < n && text[i] == ch) { run++; out.append(text[i++]) }
                            if (run >= fLen) break
                        } else out.append(text[i++])
                    }
                    continue
                }
                if (ch == '{' || ch == '[') {
                    val stack = ArrayDeque<Char>()
                    stack.addLast(if (ch == '{') '}' else ']')
                    var j = i + 1
                    var inStr = false
                    var esc = false
                    var balEnd = -1
                    while (j < n) {
                        val c = text[j]
                        if (inStr) {
                            if (esc) esc = false
                            else if (c == '\\') esc = true
                            else if (c == '"') inStr = false
                        } else {
                            if (c == '"') inStr = true
                            else if (c == '{') stack.addLast('}')
                            else if (c == '[') stack.addLast(']')
                            else if (c == '}' || c == ']') {
                                if (stack.lastOrNull() == c) {
                                    stack.removeLast()
                                    if (stack.isEmpty()) { balEnd = j + 1; break }
                                } else break
                            }
                        }
                        j++
                    }
                    if (balEnd != -1) {
                        if (isStrictJson(text.substring(i, balEnd))) {
                            i = balEnd
                            continue
                        }
                    } else if (j == n && LEAD_OBJ_RE.containsMatchIn(text.substring(i).trimStart())) {
                        break
                    }
                }
                out.append(ch)
                i++
            }
            text = out.toString()
        }

        if (isStreaming && text.length > 2) {
            val holdAt = findPartialSuffixHoldback(text)
            if (holdAt != null) {
                text = text.substring(0, holdAt)
            } else if (!allowCode) {
                val tail = text.takeLast(minOf(32, text.length))
                val braceIdx = tail.lastIndexOf('{')
                if (braceIdx >= 0 && tail.substring(braceIdx).contains('"')) {
                    text = text.dropLast(tail.length - braceIdx)
                }
            }
        }
        val noIntro = text.replace(STIFF_INTRO_RE, "").trim()
        return if (isStreaming || noIntro.contains("```")) noIntro else humanizeProseSegment(noIntro)
    }

    fun humanizeProseSegment(text: String): String {
        if (text.isBlank()) return ""
        return text
            .replace(Regex("(?i)^(?:Tentu(?: saja)?!?\\s*|Baik,?\\s*|Pertanyaan (?:yang )?(?:bagus|menarik)[!.]?\\s*)?(?:Mari kita (?:bedah|bahas|analisis)[^.\\n]*\\.\\s*|Penting untuk dicatat bahwa\\s+|Perlu diketahui bahwa\\s+)"), "")
            .replace(Regex("(?i)\\bkeseimbangan\\s+segar-lelah(?:mu)?\\b"), "kondisi pemulihan (TSB)")
            .replace(Regex("(?i)\\bpilihan\\s+yang\\s+didukung\\s+bukti\\b"), "langkah yang paling masuk akal")
            .replace(Regex("(?i)\\bjendela\\s+(?:fokus\\s+)?emas\\b"), "waktu pagi")
            .replace(Regex("(?i)\\bketajaman\\s+korteks(?:\\s+pagi)?\\b"), "fokus pagi")
            .replace(Regex("(?i)\\bPenting\\s+untuk\\s+dicatat\\s+bahwa\\s+"), "")
            .replace(Regex("(?i)\\bHal\\s+ini\\s+menunjukkan\\s+bahwa\\s+"), "Artinya, ")
            .replace(Regex("\\bAnda\\b"), "kamu")
            .replace(Regex("(?i)\\bsaya\\s+(catat|simpan|rangkum|cek|bantu|sarankan)\\b"), "aku $1")
            .replace(" -> ", " → ")
            .replace(Regex("[ \\t]{2,}"), " ")
            .trim()
    }

    private fun fmtClockSpoken(hStr: String, mStr: String): String {
        val h = hStr.toIntOrNull() ?: return "$hStr:$mStr"
        val m = mStr.toIntOrNull() ?: return "$hStr:$mStr"
        return if (m == 0) "jam $h" else "jam $h lewat $m"
    }

    fun cleanForSpeech(raw: String): String {
        var s = humanizeProseSegment(
            cleanOutput(raw, allowCode = false, isStreaming = false)
                .replace(Regex("```[\\s\\S]*?```"), " ")
                .replace(Regex("(?m)^\\s*\\|[\\s\\-:|]+\\|\\s*$"), " ")
                .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
                .replace(Regex("\\[\\[([^\\]|]+)(?:\\|([^\\]]+))?]]"), "$1")
                .replace(Regex("[`#*_>~|✦•]"), " ")
        )
        s = Regex("\\b(\\d{1,2})[:.](\\d{2})\\s*(?:→|->|–|—|-|s/d|sampai)\\s*(\\d{1,2})[:.](\\d{2})(?:\\s*WIB)?\\b", RegexOption.IGNORE_CASE)
            .replace(s) { mr -> "${fmtClockSpoken(mr.groupValues[1], mr.groupValues[2])} sampai ${fmtClockSpoken(mr.groupValues[3], mr.groupValues[4])} WIB" }
        s = Regex("\\b(\\d{1,2})[:.](\\d{2})\\s*WIB\\b", RegexOption.IGNORE_CASE)
            .replace(s) { mr -> "${fmtClockSpoken(mr.groupValues[1], mr.groupValues[2])} WIB" }
        return s
            .replace(Regex("\\b(\\d{1,3})\\s*/\\s*100\\b"), "$1 dari 100")
            .replace(Regex("±\\s*(\\d+)"), "kurang lebih $1")
            .replace(Regex("(\\d+)\\s*%"), "$1 persen")
            .replace(Regex("\\b(\\d+),(\\d+)\\b"), "$1 koma $2")
            .replace(Regex("(?i)\\bSpO2\\b"), "saturasi oksigen")
            .replace(Regex("(?i)\\bVO2\\s*Max\\b"), "V O 2 maks")
            .replace(Regex("(?i)\\b(\\d+(?:\\s+koma\\s+\\d+)?)\\s*mnt\\b"), "$1 menit")
            .replace(Regex("(?i)\\b(\\d+(?:\\s+koma\\s+\\d+)?)\\s*dtk\\b"), "$1 detik")
            .replace(Regex("(?i)\\b(\\d+(?:\\s+koma\\s+\\d+)?)\\s*ms\\b"), "$1 milidetik")
            .replace(Regex("(?i)\\b(\\d+(?:\\s+koma\\s+\\d+)?)\\s*bpm\\b"), "$1 detak per menit")
            .replace(Regex("(?i)\\bkm/j\\b"), "kilometer per jam")
            .replace(Regex("(?i)\\bs/d\\b"), "sampai")
            .replace(Regex("(?i)\\bdll\\.?\\b"), "dan lain-lain")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(6500)
    }

    fun extractPinFact(raw: String): String {
        val cleaned = cleanOutput(raw, allowCode = false, isStreaming = false)
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
        val lines = cleaned.lines()
            .map { it.trim().removePrefix("- ").removePrefix("• ").replace(Regex("^\\d+\\.\\s+"), "").replace(Regex("^#+\\s+"), "").trim() }
            .filter { it.length >= 12 && !it.endsWith("?") && !it.startsWith("|") }

        val candidate = lines.firstOrNull { line ->
            val stripped = line.replace(FILLER_OPENERS_RE, "").trim()
            stripped.length >= 14 && (Regex("\\d").containsMatchIn(stripped) || stripped.contains(":"))
        } ?: lines.firstOrNull().orEmpty()

        val finalFact = candidate.replace(FILLER_OPENERS_RE, "").trim()
        return finalFact.ifBlank { cleaned.lineSequence().firstOrNull().orEmpty().trim() }.take(260)
    }

    fun splitCodeSegments(md: String): List<SynapseSegment> {
        if (md.isBlank()) return emptyList()
        val res = mutableListOf<SynapseSegment>()
        val re = Regex("```([a-zA-Z0-9_-]*)\\r?\\n([\\s\\S]*?)(?:```|$)")
        var last = 0
        for (m in re.findAll(md)) {
            if (m.range.first > last) {
                val prose = md.substring(last, m.range.first).trim()
                if (prose.isNotEmpty()) res.add(SynapseSegment(false, "", prose))
            }
            val lang = m.groupValues[1].ifBlank { "code" }.lowercase()
            res.add(SynapseSegment(true, lang, m.groupValues[2].trimEnd()))
            last = m.range.last + 1
        }
        if (last < md.length) {
            val tail = md.substring(last).trim()
            if (tail.isNotEmpty()) res.add(SynapseSegment(false, "", tail))
        }
        return res
    }
}

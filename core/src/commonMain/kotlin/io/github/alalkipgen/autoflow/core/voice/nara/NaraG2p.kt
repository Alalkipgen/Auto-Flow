package io.github.alalkipgen.autoflow.core.voice.nara

import io.github.alalkipgen.autoflow.core.voice.nara.NaraTables as T

/**
 * Nara Mini v1's Burmese letter-to-sound rules, ported line for line from its published `g2p_my.py` (Apache-2.0):
 * syllables → `onset-medial-rhyme-tone` parses, the exceptions lexicon, the mined voicing and schwa rules, and the
 * pause marks between words. Same output as the reference on the parity set (`NaraFrontendParityTest`).
 */
internal object NaraG2p {
    private const val KINZI = "\u1004\u103A\u1039"
    private const val AW = "\uE001" // ော် / ေါ် as one mark, as in the reference
    private const val ASAT = '\u103A'
    private val STACK = Regex("([\u1000-\u1021])\u1039")
    private const val MARKS = "\u102B\u102C\u102D\u102E\u102F\u1030\u1031\u1032\u1036\u1037\u1038\u103A\u103B\u103C\u103D\u103E\uE001"
    private const val MIDSYL = "\u102B\u102C\u102D\u102E\u102F\u1030\u1031\u1032\u1036\u1037\u1038\u103A\u103B\u103C\u103D\u103E"
    private const val VOWEL_OR_FINAL = "\u102B\u102C\u102D\u102E\u102F\u1030\u1031\u1032\u1036\u1037\u1038\u103A"
    private const val VOWEL_ORDER = "\u1031\u102D\u102E\u102F\u1030\u102C\u1032"
    private val SYLLABLE = Regex("([\u1000-\u1021])([\u103B\u103C\u103D\u103E]*)([\u102B\u102C\u102D\u102E\u102F\u1030\u1031\u1032]*)(?:([\u1000-\u1021])\u103A)?(\u1036?)(\u1037?)(\u1038?)(\u1037?)")
    private val EN_CHARS = Regex("[A-Za-z\u00E6\u00F0\u03B8\u014B\u0292\u0250-\u02AF\u1D7B\u02C8\u02CC\u02D0]")
    private val TERMINAL = setOf(".", "?", "!")
    private val PAUSES = setOf(",", ".", "?", "!")

    fun isCons(c: Char) = c in '\u1000'..'\u1021'
    private fun isIndep(c: Char) = c in '\u1023'..'\u1027' || c == '\u1029' || c == '\u102A'
    private fun startsSyllable(s: String) = s.isNotEmpty() && (isCons(s[0]) || isIndep(s[0]))

    fun normalize(input: String): String {
        var text = input.replace("\u200B", "").replace("\uFEFF", "")
        text = text.replace("\u1037\u103A", "\u103A\u1037")
        text = text.replace("\u101E\u103C\u1031\u102C\u103A", "\u102A")
        text = text.replace("\u101E\u103C", "\u1029")
        for ((a, b) in T.INDEP_TO_A) text = text.replace(a, b)
        text = text.replace(KINZI, "\u1004\u103A")
        text = STACK.replace(text) { it.groupValues[1] + ASAT }
        text = text.replace("\u103F", "\u101E\u103A\u101E")
        text = text.replace("\u104E\u1004\u103A\u1038", "\u101C\u100A\u103A\u1038\u1000\u1031\u102C\u1004\u103A\u1038")
        text = text.replace("\u104C", "\u1014\u103E\u102D\u102F\u1000\u103A").replace("\u104D", "\u101B\u103D\u1031\u1037").replace("\u104F", "\u1021\u102D")
        return text
    }

    fun splitSyllables(text: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (isCons(ch) || isIndep(ch)) {
                val isFinal = i + 1 < n && text[i + 1] == ASAT
                if (cur.isNotEmpty() && !isFinal) {
                    out += cur.toString(); cur.clear(); cur.append(ch)
                } else cur.append(ch)
                i++
            } else if (ch in MARKS) {
                cur.append(ch); i++
            } else {
                if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
                if (ch in 'A'..'Z' || ch in 'a'..'z') {
                    var j = i + 1
                    while (j < n && (text[j] in 'A'..'Z' || text[j] in 'a'..'z' || text[j] == '\'')) j++
                    out += text.substring(i, j); i = j
                    continue
                }
                out += ch.toString(); i++
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    private fun finalClass(c: String): String? = when {
        c.isEmpty() -> null
        c in T.F_K -> "F_K"
        c in T.F_S -> "F_S"
        c in T.F_T -> "F_T"
        c in T.F_N -> "F_N"
        c in T.F_NG -> "F_NG"
        c in T.F_NY -> "F_NY"
        else -> null
    }

    /** One syllable's parse, or null where the reference raises `SylParseError`. */
    fun parseSyllable(s: String): String? {
        T.INDEP_SYL[s]?.let { (o, r, t) -> return "$o-$r-$t" }
        val m = SYLLABLE.matchEntire(s) ?: return null
        val g = m.groupValues
        val base = g[1]; val meds = g[2]; var vows = g[3]; val fin = g[4]; val anusvara = g[5]
        val dot = g[6].isNotEmpty() || g[8].isNotEmpty()
        val visarga = g[7].isNotEmpty()
        var onset = T.ONSET.getValue(base)
        var medial = ""
        if ('\u103E' in meds) onset = T.ASPIRATE[onset] ?: onset
        if ('\u103B' in meds || '\u103C' in meds) {
            when {
                onset in T.VELAR_PAL -> onset = T.VELAR_PAL.getValue(onset)
                onset == "\u014B" -> onset = "\u0272"
                onset == "\u0283" || onset == "j" -> {}
                else -> medial = "j"
            }
        }
        var hasW = '\u103D' in meds
        vows = vows.replace('\u102B', '\u102C')
        // sorted by position in the order string; characters not in it (-1) first; stable like Python's sort
        val vkey = vows.toList().sortedBy { VOWEL_ORDER.indexOf(it) }.joinToString("")
        val rhyme: String
        var tone: String?
        if (fin.isNotEmpty() || anusvara.isNotEmpty()) {
            val fc = if (anusvara.isNotEmpty()) "F_N" else finalClass(fin)
            if (fin.isNotEmpty() && fin in "\u101A") {
                if (vkey == "\u102D\u102F") { rhyme = "o"; tone = "\u02E7" } else { rhyme = "\u025B"; tone = "\u02E7" }
            } else if (fin.isNotEmpty() && fin in "\u101C\u101F") {
                rhyme = T.V[vkey]?.first ?: return null
                tone = "\u02E7"
            } else if (fin.isNotEmpty() && fin == "\u100A") {
                if (vkey == "\u1031") { rhyme = "\u025B"; tone = "\u02E7" } else { rhyme = "e"; tone = "\u02E7" }
            } else if (fc != null) {
                val wkey = if (hasW && Pair("\u103D", fc) in T.RHYME_CLOSED && vkey.isEmpty()) "\u103D" else vkey
                if (wkey == "\u103D") hasW = false
                var r = T.RHYME_CLOSED[Pair(wkey, fc)] ?: return null
                if (base == "\u101D" && vkey.isEmpty()) r = when (r) { "a\u0294" -> "\u028A\u0294"; "a\u0274" -> "\u028A\u0274"; else -> r }
                rhyme = r
                tone = if (r.endsWith("\u0294")) null else "\u02E7"
            } else return null
        } else {
            val v = T.V[vkey] ?: return null
            rhyme = v.first; tone = v.second
        }
        if (tone != null) {
            if (visarga) tone = "\u02E5" else if (dot) tone = "\u02C0"
        }
        val parts = mutableListOf(onset)
        if (hasW) medial = if (medial.isNotEmpty()) medial + "w" else "w"
        if (medial.isNotEmpty()) parts += medial
        parts += rhyme
        if (tone != null) parts += tone
        return parts.joinToString("-")
    }

    /** The exceptions lexicon: normalised keys (ော် as one mark), longest first, ties in file order. */
    val lexicon: List<Pair<String, String>> by lazy {
        val map = LinkedHashMap<String, String>()
        for (line in T.LEXICON_TSV) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val f = line.split('\t')
            val k = normalize(f[0]).replace("\u1031\u102C\u103A", AW).replace("\u1031\u102B\u103A", AW)
            map[k] = f[1]
        }
        map.entries.map { it.key to it.value }.sortedByDescending { it.first.length }
    }

    /** The mined rules: voicing (previous syllable, syllable) and schwa (next syllable, syllable). */
    val mined: Pair<Set<Pair<String, String>>, Set<Pair<String, String>>> by lazy {
        val v = HashSet<Pair<String, String>>()
        val s = HashSet<Pair<String, String>>()
        for (line in T.MINED_TSV) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val f = line.split('\t')
            (if (f[0] == "voicing") v else s) += f[1] to f[2]
        }
        v to s
    }

    private fun titReduces(chunk: List<String>, i: Int): Boolean {
        val nxt = chunk[i + 1]
        if (nxt in T.CLASSIFIERS) return true
        if (i > 0) {
            val big = listOf(chunk[i - 1], chunk[i])
            if (chunk.subList(i + 1, minOf(i + 3, chunk.size)) == big) return false
            if (i >= 3 && chunk.subList(i - 3, i - 1) == big) return false
            if (chunk[i - 1] == nxt) return false
        }
        return true
    }

    private fun applyMined(chunk: List<String>, parses: List<String?>): List<String?> {
        val (minedV, minedS) = mined
        val out = parses.toMutableList()
        for (i in chunk.indices) {
            val p = out[i] ?: continue
            val syl = chunk[i]
            val parts = p.split('-').toMutableList()
            if (syl == "\u1010\u1005\u103A" && i + 1 < chunk.size && titReduces(chunk, i)) {
                out[i] = "t-\u0259"
                continue
            }
            if (i > 0 && Pair(chunk[i - 1], syl) in minedV && parts[0] in T.VOICE_MAP) {
                parts[0] = T.VOICE_MAP.getValue(parts[0])
                out[i] = parts.joinToString("-")
            }
            if (i + 1 < chunk.size && Pair(chunk[i + 1], syl) in minedS) out[i] = parts[0] + "-\u0259"
        }
        return out
    }

    private fun isEn(tok: String) = '-' !in tok && EN_CHARS.containsMatchIn(tok)

    /** The reference's `g2p(text)`: space-separated parses, punctuation and pass-through tokens; plus unparsed syllables. */
    fun g2p(input: String): Pair<String, List<String>> {
        var text = normalize(input)
        text = text.replace("\u1031\u102C\u103A", AW).replace("\u1031\u102B\u103A", AW)
        val out = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val keys = lexicon
        val buf = StringBuilder()

        fun flush(b: String) {
            val runsyl = mutableListOf<String>()
            fun closeRun() {
                if (runsyl.isEmpty()) return
                val parses = runsyl.map { s ->
                    val p = when {
                        s == AW -> "\u0294-\u0254-\u02E7"
                        AW in s -> parseSyllable(s.replace(AW, "\u1031\u102C"))?.let { if (it.endsWith("\u0254-\u02E5")) it.dropLast(1) + "\u02E7" else it }
                        else -> parseSyllable(s)
                    }
                    if (p == null) errors += s
                    p
                }
                for (p in applyMined(runsyl.toList(), parses)) if (p != null) out += p
                runsyl.clear()
            }
            for (syl in splitSyllables(b)) {
                if (startsSyllable(syl) || AW in syl) runsyl += syl
                else {
                    closeRun()
                    val punct = T.PUNCT[syl]
                    when {
                        punct != null -> out += punct
                        Py.strip(syl).isNotEmpty() -> out += syl
                        else -> out += " "
                    }
                }
            }
            closeRun()
        }

        var i = 0
        val n = text.length
        while (i < n) {
            var hit: Pair<String, String>? = null
            for (k in keys) {
                if (text.startsWith(k.first, i)) {
                    val j = i + k.first.length
                    if (j < n && text[j] in MIDSYL) continue
                    hit = k
                    break
                }
            }
            if (hit != null) {
                if (buf.isNotEmpty()) { flush(buf.toString()); buf.clear() }
                out += hit.second
                i += hit.first.length
            } else {
                buf.append(text[i]); i++
            }
        }
        if (buf.isNotEmpty()) flush(buf.toString())

        val merged = mutableListOf<String>()
        for ((idx, tok) in out.withIndex()) {
            if (tok == " ") {
                val nxt = out.subList(idx + 1, out.size).firstOrNull { it != " " }
                if (merged.isNotEmpty() && merged.last() !in PAUSES && !isEn(merged.last()) && (nxt == null || !isEn(nxt))) merged += ","
            } else if (tok in PAUSES) {
                when {
                    merged.isNotEmpty() && merged.last() == "," -> merged[merged.size - 1] = tok
                    merged.isNotEmpty() && merged.last() in TERMINAL -> if (tok != merged.last()) merged += tok
                    else -> merged += tok
                }
            } else merged += tok
        }
        while (merged.isNotEmpty() && merged.last() == ",") merged.removeAt(merged.size - 1)
        while (merged.isNotEmpty() && merged.first() in PAUSES) merged.removeAt(0)
        return merged.joinToString(" ") to errors
    }
}

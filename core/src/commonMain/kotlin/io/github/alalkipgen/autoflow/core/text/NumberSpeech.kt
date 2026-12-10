package io.github.alalkipgen.autoflow.core.text

import io.github.alalkipgen.autoflow.core.config.SpeechConfig

/**
 * Finds the numbers in a speech text and says which ones are safe to read as words:
 * - [Kind.SAFE] — converted in the speech text: plain integers (`,` groups allowed), decimals, `%`, currency symbols
 *   from `config/speech.json`, a number before a unit or counter word (the space between them is dropped);
 * - [Kind.AMBIGUOUS] — left as written, with a suggestion when one is clear: `1/2`, `2-1`, `10:30`, ranges, numbers
 *   above [MyNumberWords.MAX], a leading `0`, and dates (`30/11/2026`, `2026-11-30`, `30.11.2026`);
 * - [Kind.SKIP] — never touched: URLs, e-mails, `#tags`, `@names`, versions with two or more dots, IDs mixing letters
 *   and digits, phone numbers (≥ 7 digits starting with `0` or `+`).
 * Captions, subtitles and saved scripts keep their digits; only the effective speech text uses [speak].
 */
class NumberSpeech(private val config: SpeechConfig.Numbers = SpeechConfig.Numbers()) {
    enum class Kind { SAFE, AMBIGUOUS, SKIP }

    /**
     * One number in the text at [start] until [end] (exclusive). [spoken]: the words for a SAFE number, a suggestion
     * for an AMBIGUOUS one (null when there is none), null for SKIP. [joinEnd] > [end] when only spaces separate a
     * SAFE number from a unit word: speech drops them (`၅၀၀ ကျပ်` → `ငါးရာကျပ်`).
     */
    data class Token(val start: Int, val end: Int, val written: String, val kind: Kind, val spoken: String?, val reason: String,
        val joinEnd: Int = end)

    private val units = config.units.filter { it.isNotBlank() }.sortedByDescending { it.length }

    /** Every number in [text], left to right. */
    fun analyze(text: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < text.length) {
            if (!inRun(text[i])) { i++; continue }
            var j = i
            while (j < text.length && inRun(text[j])) j++
            // Sentence punctuation around a run is not part of the number.
            var s = i; var e = j
            while (s < e && text[s] in LEAD_TRIM) s++
            while (e > s && text[e - 1] in TAIL_TRIM) e--
            if (s < e && text.substring(s, e).any(MyNumberWords::isDigit)) out += classify(text, s, e)
            i = j
        }
        return out
    }

    /** [text] with every SAFE number read as words; everything else unchanged. */
    fun speak(text: String): String = speakMapped(text).spoken

    /** [speak], with where each number's words came from (Word timing maps their times back onto the digits). */
    fun speakMapped(text: String): SpokenMap {
        val safe = analyze(text).filter { it.kind == Kind.SAFE }
        if (safe.isEmpty()) return SpokenMap.same(text)
        val out = StringBuilder(text.length + 16)
        val pieces = mutableListOf<SpokenMap.Piece>()
        var at = 0
        for (t in safe) {
            out.append(text, at, t.start)
            val from = out.length
            out.append(t.spoken)
            pieces += SpokenMap.Piece(t.start, t.end, from, out.length)
            // The spaces before a unit word are dropped.
            if (t.joinEnd > t.end) pieces += SpokenMap.Piece(t.end, t.joinEnd, out.length, out.length)
            at = t.joinEnd
        }
        return SpokenMap(text, out.append(text, at, text.length).toString(), pieces)
    }

    private fun classify(text: String, start: Int, end: Int): Token {
        val written = text.substring(start, end)
        fun token(kind: Kind, reason: String, spoken: String? = null, joinEnd: Int = end) = Token(start, end, written, kind, spoken, reason, joinEnd)
        if ('@' in written) return token(Kind.SKIP, "email-or-name")
        if (written.startsWith("#")) return token(Kind.SKIP, "tag")
        if ("://" in written || written.startsWith("www.")) return token(Kind.SKIP, "url")
        // A currency key of more than one character (`Ks`, `USD`) written against the number, before or after it.
        val word = words.firstOrNull { k -> written.length > k.length && (written.startsWith(k) || written.endsWith(k)) }
        val body = when {
            word == null -> written
            written.startsWith(word) -> written.substring(word.length)
            else -> written.dropLast(word.length)
        }
        if (body.any { it in 'A'..'Z' || it in 'a'..'z' }) return token(Kind.SKIP, "id")
        val s = body.map(MyNumberWords::toAscii).joinToString("")
        if (word != null && PLAIN.matchEntire(s)?.let { it.groupValues[1].isEmpty() && it.groupValues[4].isEmpty() } != true) {
            return token(Kind.AMBIGUOUS, "currency")
        }
        val digitCount = s.count { it in '0'..'9' }
        if (digitCount >= 7 && (s.startsWith("+") || s.startsWith("0"))) return token(Kind.SKIP, "phone")
        date(s)?.let { return token(Kind.AMBIGUOUS, "date", it) }
        if (s.count { it == '.' } >= 2) return token(Kind.SKIP, "version")
        TIME.matchEntire(s)?.let { m ->
            val h = m.groupValues[1].toLong(); val min = m.groupValues[2].toLong()
            val say = if (h <= 24 && min < 60) words(h) + "နာရီ" + (if (min > 0) " " + words(min) + "မိနစ်" else "") else null
            return token(Kind.AMBIGUOUS, "time", say)
        }
        FRACTION.matchEntire(s)?.let { m ->
            val a = m.groupValues[1].toLongOrNull(); val b = m.groupValues[2].toLongOrNull()
            val say = if (a != null && b != null && b > 0 && a <= MyNumberWords.MAX && b <= MyNumberWords.MAX) words(b) + "ပုံ " + words(a) + "ပုံ" else null
            return token(Kind.AMBIGUOUS, "fraction", say)
        }
        RANGE.matchEntire(s)?.let { m ->
            val a = m.groupValues[1].toLongOrNull(); val b = m.groupValues[2].toLongOrNull()
            val say = if (a != null && b != null && a < b && b <= MyNumberWords.MAX) words(a) + " ကနေ " + words(b) else null
            return token(Kind.AMBIGUOUS, "range", say)
        }
        val m = PLAIN.matchEntire(s) ?: return token(Kind.AMBIGUOUS, "format")
        val (pre, whole, fraction, post) = m.destructured
        val digits = whole.replace(",", "")
        if (digits.length > 1 && digits.startsWith("0")) return token(Kind.AMBIGUOUS, "leading-zero", digits.map { MyNumberWords.digit(it - '0') }.joinToString(""))
        val value = digits.toLongOrNull()
        if (value == null || value > MyNumberWords.MAX) return token(Kind.AMBIGUOUS, "large")
        val currency = (word ?: pre.ifEmpty { null } ?: post.takeIf { it != "%" && it.isNotEmpty() })?.let { config.currency[it] ?: return token(Kind.AMBIGUOUS, "currency") }
        val number = if (fraction.isEmpty()) MyNumberWords.integer(value) else MyNumberWords.decimal(value, fraction)
        val say = number + (if (post == "%") config.percent else "") + (currency ?: "")
        return token(Kind.SAFE, "number", say, unitJoin(text, end))
    }

    /** The index after the spaces when a unit or counter word follows the number at [end]; else [end]. */
    private fun unitJoin(text: String, end: Int): Int {
        var k = end
        while (k < text.length && text[k] == ' ') k++
        if (k == end) return end
        return if (units.any { text.startsWith(it, k) && BurmeseSyllables.isBoundary(text, k + it.length) }) k else end
    }

    /** A date with a valid day and month and a four-digit year → its suggestion; else null. */
    private fun date(s: String): String? {
        DMY.matchEntire(s)?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt(); val y = m.groupValues[3].toLong()
            if (validDay(a) && validMonth(b)) return dateWords(y, b, a)
            if (validMonth(a) && validDay(b)) return dateWords(y, a, b)
        }
        YMD.matchEntire(s)?.let { m ->
            val y = m.groupValues[1].toLong(); val mo = m.groupValues[2].toInt(); val d = m.groupValues[3].toInt()
            if (validMonth(mo) && validDay(d)) return dateWords(y, mo, d)
        }
        return null
    }

    private fun dateWords(year: Long, month: Int, day: Int) = words(year) + "ခုနှစ် " + words(month.toLong()) + "လ " + words(day.toLong()) + "ရက်"
    private fun validDay(d: Int) = d in 1..31
    private fun validMonth(m: Int) = m in 1..12
    private fun words(n: Long): String = MyNumberWords.integer(n) ?: n.toString()

    private val symbols = config.currency.keys.filter { it.length == 1 }.map { it[0] }.toSet()
    /** Currency keys longer than one character, the longest first; written in letters and the run's marks they join a number. */
    private val words = config.currency.keys.filter { it.length > 1 }.sortedByDescending { it.length }
    private fun inRun(c: Char) = c in 'A'..'Z' || c in 'a'..'z' || MyNumberWords.isDigit(c) || c in RUN_PUNCT || c in symbols

    companion object {
        private const val RUN_PUNCT = ".,:/-+#@_%'&=?~"
        private const val LEAD_TRIM = ".,:/-'?&=~_"
        private const val TAIL_TRIM = ".,:/-'?&=~_+"
        private val TIME = Regex("""(\d{1,2}):(\d{2})""")
        private val FRACTION = Regex("""(\d+)/(\d+)""")
        private val RANGE = Regex("""(\d+)-(\d+)""")
        private val DMY = Regex("""(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{4})""")
        private val YMD = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
        /** Optional currency symbol, the number (`,` groups of three), optional decimals, optional `%` or symbol. */
        private val PLAIN = Regex("""([^\d.,%]?)(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d+))?(%|[^\d.,%]?)""")
    }
}

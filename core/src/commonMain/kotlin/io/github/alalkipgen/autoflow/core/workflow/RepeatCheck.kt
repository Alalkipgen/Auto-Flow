package io.github.alalkipgen.autoflow.core.workflow

import io.github.alalkipgen.autoflow.core.model.ShotSpec

/**
 * P10-8 (D-119): shots that look alike, found without AI. Compares the English model fields (the same whatever the
 * scene language): the words of subject, action and setting, ignoring small words and {{TOKENS}}. A warning only —
 * nothing is ever changed automatically.
 */
object RepeatCheck {
    /** Word overlap (Jaccard) at or above this marks two shots as similar. */
    const val THRESHOLD = 0.6

    private val small = setOf(
        "a", "an", "the", "and", "or", "of", "in", "on", "at", "to", "with", "by", "for", "from", "into", "onto", "over",
        "under", "is", "are", "her", "his", "their", "its", "up", "down", "while", "as", "through", "toward", "towards",
    )

    // Braces escaped: Android's ICU regex rejects a bare `}` (the JVM accepts it) — a crash on Android only.
    private val TOKEN = Regex("\\{\\{[^}]*\\}\\}")
    private val NON_WORD = Regex("[^a-z0-9]+")

    /** The words compared for [spec]; empty when it has no English fields. */
    fun words(spec: ShotSpec): Set<String> =
        listOf(spec.subjectEn, spec.actionEn, spec.settingEn).joinToString(" ")
            .replace(TOKEN, " ")
            .lowercase()
            .split(NON_WORD)
            .map { stem(it) }
            .filter { it.length > 1 && it !in small }
            .toSet()

    fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return (a intersect b).size.toDouble() / (a union b).size
    }

    /**
     * For each shot number, the most similar other shot at or above [THRESHOLD] (ties → the nearest earlier shot), or
     * no entry. Shots without English fields are never compared.
     */
    fun similar(specs: Map<Int, ShotSpec>, threshold: Double = THRESHOLD): Map<Int, Int> {
        val words = specs.mapValues { words(it.value) }.filterValues { it.size >= 2 }
        val numbers = words.keys.sorted()
        return numbers.mapNotNull { n ->
            numbers.filter { it != n }
                .map { m -> m to similarity(words.getValue(n), words.getValue(m)) }
                .filter { it.second >= threshold }
                .maxWithOrNull(compareBy<Pair<Int, Double>> { it.second }.thenBy { if (it.first < n) 1 else 0 }.thenBy { -kotlin.math.abs(it.first - n) })
                ?.let { n to it.first }
        }.toMap()
    }

    /** "walks" / "walking" / "walked" → "walk"; plural "s" dropped. Deliberately crude. */
    private fun stem(w: String): String = when {
        w.length > 5 && w.endsWith("ing") -> w.dropLast(3)
        w.length > 4 && w.endsWith("ed") -> w.dropLast(2)
        w.length > 3 && w.endsWith("es") && !w.endsWith("ses") -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }
}

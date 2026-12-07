package io.github.alalkipgen.autoflow.ui.recap

/** Reads the typed custom caption colour and size; null = the text is not a value the captions can use. */
internal object CaptionCustomInput {
    const val MIN_SIZE = 0.5f
    const val MAX_SIZE = 3.0f
    private val hex = Regex("#[0-9A-Fa-f]{6}")

    /** `#RRGGBB` or `RRGGBB` as `#RRGGBB`. */
    fun colour(text: String): String? = text.trim().let { if (it.startsWith("#")) it else "#$it" }.takeIf { it.matches(hex) }

    /** A finite number; a comma works as the decimal point and Burmese digits read as digits. */
    fun size(text: String): Float? = text.trim()
        .map { if (it in '\u1040'..'\u1049') '0' + (it - '\u1040') else it }.joinToString("")
        .replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }
}

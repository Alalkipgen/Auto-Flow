package io.github.alalkipgen.autoflow.core.voice.nara

import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The Kotlin frontend gives the same phonemes as Nara Mini v1's published Python frontend on the parity set
 * (`resources/nara/frontend-parity.tsv.gz.b64`, written by `tools/nara-frontend-reference.py`): every FLEURS Burmese
 * transcript and every Burmese UI string, Latin words taken out. Ships at ≥ 99.5 % identical lines; the target is all.
 */
class NaraFrontendParityTest {
    @Test
    fun theKotlinPortSpeaksLikeTheReference() {
        val packed = Base64.getMimeDecoder().decode(javaClass.getResourceAsStream("/nara/frontend-parity.tsv.gz.b64")!!.readBytes())
        val rows = GZIPInputStream(packed.inputStream()).bufferedReader().readLines()
            .filter { it.isNotEmpty() }.map { it.substringBefore('\t') to it.substringAfter('\t') }
        val frontend = NaraFrontend()
        val differ = rows.filter { (text, phon) -> frontend.passages(text).joinToString(" | ") { frontend.phonemes(it) } != phon }
        val same = 100.0 * (rows.size - differ.size) / rows.size
        println("Nara frontend parity: ${rows.size - differ.size}/${rows.size} lines identical (${"%.2f".format(same)} %)")
        for ((text, phon) in differ.take(20)) {
            println("  $text\n    reference: $phon\n    kotlin:    ${frontend.passages(text).joinToString(" | ") { frontend.phonemes(it) }}")
        }
        assertTrue(rows.size >= 2000, "the parity set has ${rows.size} lines")
        assertTrue(same >= 99.5, "only ${"%.2f".format(same)} % of lines are identical")
    }
}

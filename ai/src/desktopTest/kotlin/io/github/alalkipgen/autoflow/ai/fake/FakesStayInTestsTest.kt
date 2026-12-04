package io.github.alalkipgen.autoflow.ai.fake

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app has no offline AI mode: the fakes answer only in tests, so no app code outside this package uses them. */
class FakesStayInTestsTest {
    private val fakeUse = Regex("""\bFake[A-Z]\w*|ai\.fake\.""")

    @Test
    fun noAppCodeUsesTheFakes() {
        val sourceSets = File("..").listFiles().orEmpty().flatMap { module ->
            File(module, "src").listFiles().orEmpty().filter { it.name == "main" || it.name.endsWith("Main") }
        }
        val files = sourceSets.flatMap { dir ->
            dir.walk().filter { it.extension == "kt" && "/ai/fake/" !in it.invariantSeparatorsPath }.toList()
        }
        assertTrue(files.size > 100, "the app's sources were found (${files.size})")
        val uses = files.flatMap { file ->
            file.readLines().withIndex()
                .filter { (_, line) -> isCode(line) && fakeUse.containsMatchIn(line) }
                .map { "${file.invariantSeparatorsPath}:${it.index + 1}" }
        }
        assertEquals(emptyList(), uses)
    }

    private fun isCode(line: String) = line.trimStart().let { !it.startsWith("*") && !it.startsWith("/*") && !it.startsWith("//") }
}

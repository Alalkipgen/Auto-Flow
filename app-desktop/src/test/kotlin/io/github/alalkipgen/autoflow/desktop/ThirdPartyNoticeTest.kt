package io.github.alalkipgen.autoflow.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * F7 (D-228): the packaged app carries `licenses/THIRD-PARTY.md` (docs/THIRD-PARTY.md), and the list names every
 * on-device model with its licence and the pinned versions of the libraries whose licence decides the packages.
 */
class ThirdPartyNoticeTest {
    private val notice = assertNotNull(javaClass.getResource("/licenses/THIRD-PARTY.md"), "the app ships licenses/THIRD-PARTY.md").readText()

    @Test
    fun everyOnDeviceModelIsListedWithItsLicence() {
        val models = assertNotNull(javaClass.getResource("/config/models.json")).readText()
        val section = models.substringAfter("\"onDevice\"")
        val names = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").findAll(section).map { it.groupValues[1] }.filter { !it.contains('.') }.toList()
        val licences = Regex("\"license\"\\s*:\\s*\"([^\"]+)\"").findAll(section).map { it.groupValues[1] }.toList()
        assertTrue(licences.size >= 5, "on-device models found: $licences")
        licences.forEach { assertTrue(it in notice, "THIRD-PARTY.md misses the licence $it") }
        names.forEach { name -> assertTrue(name.substringBefore(' ') in notice, "THIRD-PARTY.md misses the model $name") }
        assertTrue(Regex("sherpa-onnx ([0-9.]+)").find(section)!!.groupValues[1] in notice, "the engine's version")
    }

    @Test
    fun theLibrariesThatDecideThePackagesLicenceAreListedAtTheirPinnedVersions() {
        val versions = File("../gradle/libs.versions.toml").readText()
        for (key in listOf("sherpa-onnx", "vlcj", "jna", "kotlin", "compose-multiplatform", "ktor", "koin", "media3")) {
            val v = assertNotNull(Regex("^$key = \"([^\"]+)\"", RegexOption.MULTILINE).find(versions), key).groupValues[1]
            assertTrue(v in notice, "THIRD-PARTY.md does not list $key $v")
        }
        listOf("GPL-3.0", "GPL-2.0-or-later", "SIL Open Font License 1.1", "BSD-3-Clause").forEach { assertTrue(it in notice, it) }
    }
}

package io.github.alalkipgen.autoflow.core.subtitles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Golden Burmese for the on-demand Zawgyi → Unicode conversion; Unicode Burmese is left exactly as it is. */
class ZawgyiConvertTest {
    private fun check(vararg pairs: Pair<String, String>) =
        pairs.forEach { (zawgyi, unicode) -> assertEquals(unicode, ZawgyiConvert.toUnicode(zawgyi), unicode) }

    @Test fun vowelSignEAndMedialRaMoveBehindTheirConsonant() = check(
        "\u1031\u1014\u1031\u1000\u102C\u1004\u1039\u1038\u101C\u102C\u1038" to "နေကောင်းလား",
        "\u103B\u1019\u1014\u1039\u1019\u102C" to "မြန်မာ",
        "\u1031\u107E\u1000\u102C\u1004\u1039" to "ကြောင်",
        "\u107F\u1015\u102E\u1038\u107F\u1015\u102E" to "ပြီးပြီ",
        "\u1080\u1000\u102D\u1033\u1038\u1005\u102C\u1038" to "ကြိုးစား",
        "\u1021\u102D\u1019\u1039\u1031\u101B\u103D\u1095" to "အိမ်ရှေ့",
        "\u1021\u1031\u1019" to "အမေ",
    )

    @Test fun kinziIsSpelledAfterItsConsonant() = check(
        "\u1019\u1002\u1064\u101C\u102C\u1015\u102B" to "မင်္ဂလာပါ",
        "\u101E\u1031\u1018\u1064\u102C" to "သင်္ဘော",
        "\u1021\u1000\u103A\u108C" to "အင်္ကျီ",
    )

    @Test fun theVisibleKillerAndStackedConsonants() = check(
        "\u101D\u1019\u1039\u1038\u101E\u102C\u1015\u102B\u1010\u101A\u1039" to "ဝမ်းသာပါတယ်",
        "\u1012\u102E\u100A \u1011\u103C\u1000\u1039\u101E\u103C\u102C\u1038\u101B\u1019\u101A\u1039\u104B" to "ဒီည ထွက်သွားရမယ်။",
        "\u1017\u102F\u1012\u1076" to "ဗုဒ္ဓ",
        "\u1012\u102F\u1000\u1061" to "ဒုက္ခ",
        "\u1010\u1000\u1060\u101E\u102D\u102F\u101C\u1039" to "တက္ကသိုလ်",
        "\u1025\u1005\u1065\u102C" to "ဥစ္စာ",
        "\u1019\u1091\u102D\u1033\u1004\u1039" to "မဏ္ဍိုင်",
        "\u101C\u102D\u1031\u1019\u107C\u102C\u1039" to "လိမ္မော်",
    )

    @Test fun zawgyiOnlyCodePointsAreAllMapped() {
        check(
            "\u1031\u1001\u105A" to "ခေါ်",
            "\u101D\u1010\u1073\u1033" to "ဝတ္ထု",
            "\u1031\u1090\u108A" to "ရွှေ",
            "\u108F\u103D\u1004\u1039\u1038" to "နှင်း",
            "\u1031\u1010\u103C\u1095\u1019\u101A\u1039" to "တွေ့မယ်",
        )
        val left = ('\u1060'..'\u1097').map { ZawgyiConvert.toUnicode("\u1000$it") }.joinToString("")
        assertTrue(left.none { it == '\u105A' || it in '\u1060'..'\u1097' }, left.map { it.code.toString(16) }.toString())
    }

    @Test fun numbersStayNumbers() = check("\u1042\u1040\u1042\u1044 \u1001\u102F\u108F\u103D\u1005\u1039" to "၂၀၂၄ ခုနှစ်")

    @Test fun unicodeBurmeseAndOtherTextAreUnchanged() {
        listOf(
            "မြန်မာ", "ကြောင်", "နေကောင်းလား", "မင်္ဂလာပါ", "သင်္ဘော", "သွား", "သွားမယ်", "ဒီည ထွက်သွားရမယ်။", "ကျွန်တော်",
            "လျှင်", "ဗုဒ္ဓ", "တက္ကသိုလ်", "ဝမ်းသာပါတယ်", "အိမ်ရှေ့", "ရွှေ", "ခေါ်", "၂၀၂၄ ခုနှစ်", "အင်္ကျီ", "ဂျပန်",
            "ဘာလဲ", "ကို", "မေမေ", "အမေ", "ပေး", "ပြော", "We have to leave tonight.", "[♪]",
        ).forEach { assertEquals(it, ZawgyiConvert.toUnicode(it), it) }
    }

    @Test fun aDocumentConvertsItsCuesAndKeepsFreshTranslationsFresh() {
        val zawgyi = "\u101E\u103C\u102C\u1038\u1019\u101A\u1039" // သွားမယ်
        val doc = SubtitleDoc(source = SubtitleDoc.SOURCE_SRT, nextId = 4, cues = listOf(
            SubtitleCue("c1", 0, 1000, zawgyi, textMy = "x", myFrom = myHash(zawgyi)),
            SubtitleCue("c2", 1000, 2000, "မြန်မာ"),
            SubtitleCue("c3", 2000, 3000, "OK."),
        ))
        val (out, changed) = ZawgyiConvert.convert(doc)
        assertEquals(1, changed)
        assertEquals(listOf("သွားမယ်", "မြန်မာ", "OK."), out.cues.map { it.text })
        assertEquals(myHash("သွားမယ်"), out.cues[0].myFrom)
    }
}

package io.github.alalkipgen.autoflow.core.subtitles

/**
 * Zawgyi → Unicode, on demand only: an import never converts, it only warns ([Zawgyi.likely]). The rules are the
 * Rabbit Converter's `zg2uni` set, applied in its order (docs/THIRD-PARTY.md).
 */
object ZawgyiConvert {
    /** [text] as Unicode. A line that is clearly Unicode already is returned as it is, since the rules would break it. */
    fun toUnicode(text: String): String =
        if (isUnicode(text)) text else RULES.fold(text) { t, (from, to) -> from.replace(t, to) }

    /**
     * Every cue's text converted, and how many changed. A Burmese translation made from a converted line stays
     * current, as only the encoding of its original changed.
     */
    fun convert(doc: SubtitleDoc): Pair<SubtitleDoc, Int> {
        var changed = 0
        val cues = doc.cues.map { cue ->
            val text = toUnicode(cue.text)
            if (text == cue.text) return@map cue
            changed++
            cue.copy(text = text, myFrom = if (cue.myFrom == myHash(cue.text)) myHash(text) else cue.myFrom)
        }
        return doc.copy(cues = cues) to changed
    }

    /** No Zawgyi-only spelling, and something only Unicode writes. */
    private fun isUnicode(text: String) = !Zawgyi.hasMarks(text) && UNICODE_ONLY.containsMatchIn(text)

    /**
     * Spellings Zawgyi never produces: medial HA U+103E; an asat after a letter that takes no ya-pin; U+103D after a
     * consonant that takes no ha-htoe (Zawgyi's ha); U+103B not before a consonant (Zawgyi's ya-yit comes first); a
     * stack under a letter that Burmese words never end in (there Zawgyi's U+1039 would be an asat); ိုလ်; ေ not before
     * a consonant, ya-yit or Zawgyi letter (Zawgyi types ေ first, so never at a word's end or before ာ, း or ့).
     */
    private val UNICODE_ONLY = Regex(
        "\u103E|[\u1004\u1009\u100A\u1010\u1014\u101A\u102B\u102C]\u103A|" +
            "[\u1000-\u1003\u1005-\u1008\u100B-\u100E\u1010-\u1013\u1015-\u1018\u101E\u101F\u1021]\u103D|" +
            "\u103B(?![\u1000-\u1021])|" +
            "[\u1002\u1003\u1006-\u1008\u100B-\u100F\u1012\u1013\u1016-\u1018\u101B-\u1021]\u1039[\u1000-\u1021]|" +
            "\u102D\u102F\u101C\u103A(?![\u102B-\u103E])|" +
            "\u1031(?![\u1000-\u1021\u103B\u103F\u1040\u1047\u107E-\u1084\u108F\u1090])",
    )

    private fun rule(from: String, to: String) = Regex(from) to to

    private val RULES = listOf(
        rule("([\u102D\u102E\u103D\u102F\u1037\u1095])\\1+", "\$1"),
        rule("\u200B", ""),
        rule("\u103D\u103C", "\u108A"),
        rule("(\u103D|\u1087)", "\u103E"),
        rule("\u103C", "\u103D"),
        rule("(\u103B|\u107E|\u107F|\u1080|\u1081|\u1082|\u1083|\u1084)", "\u103C"),
        rule("(\u103A|\u107D)", "\u103B"),
        rule("\u1039", "\u103A"),
        rule("(\u1066|\u1067)", "\u1039\u1006"),
        rule("\u106A", "\u1009"),
        rule("\u106B", "\u100A"),
        rule("\u106C", "\u1039\u100B"),
        rule("\u106D", "\u1039\u100C"),
        rule("\u106E", "\u100D\u1039\u100D"),
        rule("\u106F", "\u100D\u1039\u100E"),
        rule("\u1070", "\u1039\u100F"),
        rule("(\u1071|\u1072)", "\u1039\u1010"),
        rule("\u1060", "\u1039\u1000"),
        rule("\u1061", "\u1039\u1001"),
        rule("\u1062", "\u1039\u1002"),
        rule("\u1063", "\u1039\u1003"),
        rule("\u1065", "\u1039\u1005"),
        rule("\u1068", "\u1039\u1007"),
        rule("\u1069", "\u1039\u1008"),
        rule("(\u1073|\u1074)", "\u1039\u1011"),
        rule("\u1075", "\u1039\u1012"),
        rule("\u1076", "\u1039\u1013"),
        rule("\u1077", "\u1039\u1014"),
        rule("\u1078", "\u1039\u1015"),
        rule("\u1079", "\u1039\u1016"),
        rule("\u107A", "\u1039\u1017"),
        rule("\u107C", "\u1039\u1019"),
        rule("\u1085", "\u1039\u101C"),
        rule("\u1033", "\u102F"),
        rule("\u1034", "\u1030"),
        rule("\u103F", "\u1030"),
        rule("\u1086", "\u103F"),
        rule("\u1036\u1088", "\u1088\u1036"),
        rule("\u1088", "\u103E\u102F"),
        rule("\u1089", "\u103E\u1030"),
        rule("\u108A", "\u103D\u103E"),
        rule("\u103B\u1064", "\u1064\u103B"),
        rule("\u103C([\u1000-\u1021])([\u1064\u108B\u108D])", "\$1\u103C\$2"),
        rule("(\u1031)?([\u1000-\u1021\u1040-\u1049])(\u103C)?\u1064", "\u1004\u103A\u1039\$1\$2\$3"),
        rule("(\u1031)?([\u1000-\u1021])(\u103B|\u103C)?\u108B", "\u1004\u103A\u1039\$1\$2\$3\u102D"),
        rule("(\u1031)?([\u1000-\u1021])(\u103B)?\u108C", "\u1004\u103A\u1039\$1\$2\$3\u102E"),
        rule("(\u1031)?([\u1000-\u1021])([\u103B\u103C])?\u108D", "\u1004\u103A\u1039\$1\$2\$3\u1036"),
        rule("\u108E", "\u102D\u1036"),
        rule("\u108F", "\u1014"),
        rule("\u1090", "\u101B"),
        rule("\u1091", "\u100F\u1039\u100D"),
        rule("\u1092", "\u100B\u1039\u100C"),
        rule("\u1019\u102C(\u107B|\u1093)", "\u1019\u1039\u1018\u102C"),
        rule("(\u107B|\u1093)", "\u1039\u1018"),
        rule("(\u1094|\u1095)", "\u1037"),
        rule("([\u1000-\u1021])\u1037\u1032", "\$1\u1032\u1037"),
        rule("\u1096", "\u1039\u1010\u103D"),
        rule("\u1097", "\u100B\u1039\u100B"),
        rule("\u103C([\u1000-\u1021])([\u1000-\u1021])?", "\$1\u103C\$2"),
        rule("([\u1000-\u1021])\u103C\u103A", "\u103C\$1\u103A"),
        rule("\u1047(?=[\u102C-\u1030\u1032\u1036-\u1038\u103D\u1038])", "\u101B"),
        rule("\u1031\u1047", "\u1031\u101B"),
        rule("\u1040(\u102E|\u102F|\u102D\u102F|\u1030|\u1036|\u103D|\u103E)", "\u101D\$1"),
        rule("([^\u1040\u1041\u1042\u1043\u1044\u1045\u1046\u1047\u1048\u1049])\u1040\u102B", "\$1\u101D\u102B"),
        rule("([\u1040\u1041\u1042\u1043\u1044\u1045\u1046\u1047\u1048\u1049])\u1040\u102B(?!\u1038)", "\$1\u101D\u102B"),
        rule("^\u1040(?=\u102B)", "\u101D"),
        rule("\u1040\u102D(?! ?/)", "\u101D\u102D"),
        rule("([^\u1040-\u1049])\u1040([^\u1040-\u1049 ]|[\u104A\u104B])", "\$1\u101D\$2"),
        rule("([^\u1040-\u1049])\u1040(?=[\\f\\n\\r])", "\$1\u101D"),
        rule("([^\u1040-\u1049])\u1040\$", "\$1\u101D"),
        rule("\u1031([\u1000-\u1021\u103F])(\u103E)?(\u103B)?", "\$1\$2\$3\u1031"),
        rule("([\u1000-\u1021])\u1031([\u103B\u103C\u103D\u103E]+)", "\$1\$2\u1031"),
        rule("\u1032\u103D", "\u103D\u1032"),
        rule("([\u102D\u102E])\u103B", "\u103B\$1"),
        rule("\u103D\u103B", "\u103B\u103D"),
        rule("\u103A\u1037", "\u1037\u103A"),
        rule("\u102F(\u102D|\u102E|\u1036|\u1037)\u102F", "\u102F\$1"),
        rule("(\u102F|\u1030)(\u102D|\u102E)", "\$2\$1"),
        rule("(\u103E)(\u103B|\u103C)", "\$2\$1"),
        rule("\u1025(?=[\u1037]?[\u103A\u102C])", "\u1009"),
        rule("\u1025\u102E", "\u1026"),
        rule("\u1005\u103B", "\u1008"),
        rule("\u1036(\u102F|\u1030)", "\$1\u1036"),
        rule("\u1031\u1037\u103E", "\u103E\u1031\u1037"),
        rule("\u1031\u103E\u102C", "\u103E\u1031\u102C"),
        rule("\u105A", "\u102B\u103A"),
        rule("\u1031\u103B\u103E", "\u103B\u103E\u1031"),
        rule("(\u102D|\u102E)(\u103D|\u103E)", "\$2\$1"),
        rule("\u102C\u1039([\u1000-\u1021])", "\u1039\$1\u102C"),
        rule("\u1039\u103C\u103A\u1039([\u1000-\u1021])", "\u103A\u1039\$1\u103C"),
        rule("\u103C\u1039([\u1000-\u1021])", "\u1039\$1\u103C"),
        rule("\u1036\u1039([\u1000-\u1021])", "\u1039\$1\u1036"),
        rule("\u104E", "\u104E\u1004\u103A\u1038"),
        rule("\u1040(\u102B|\u102C|\u1036)", "\u101D\$1"),
        rule("\u1025\u1039", "\u1009\u1039"),
        rule("([\u1000-\u1021])\u103C\u1031\u103D", "\$1\u103C\u103D\u1031"),
        rule("([\u1000-\u1021])\u103B\u1031\u103D(\u103E)?", "\$1\u103B\u103D\$2\u1031"),
        rule("([\u1000-\u1021])\u103D\u1031\u103B", "\$1\u103B\u103D\u1031"),
        rule("([\u1000-\u1021])\u1031(\u1039[\u1000-\u1021]\u103D?)", "\$1\$2\u1031"),
        rule("\u1038\u103A", "\u103A\u1038"),
        rule("\u102D\u103A|\u103A\u102D", "\u102D"),
        rule("\u102D\u102F\u103A", "\u102D\u102F"),
        rule(" \u1037", "\u1037"),
        rule("\u1037\u1036", "\u1036\u1037"),
        rule("[\u102D]+", "\u102D"),
        rule("[\u103A]+", "\u103A"),
        rule("[\u103D]+", "\u103D"),
        rule("[\u1037]+", "\u1037"),
        rule("[\u102E]+", "\u102E"),
        rule("\u102D\u102E|\u102E\u102D", "\u102E"),
        rule("\u102F\u102D", "\u102D\u102F"),
        rule("\u1037\u1037", "\u1037"),
        rule("\u1032\u1032", "\u1032"),
        rule("\u1044\u1004\u103A\u1038", "\u104E\u1004\u103A\u1038"),
        rule("([\u102D\u102E])\u1039([\u1000-\u1021])", "\u1039\$2\$1"),
        rule("(\u103C\u1031)\u1039([\u1000-\u1021])", "\u1039\$2\$1"),
        rule("\u1036\u103D", "\u103D\u1036"),
        rule("\u1047((?=[\u1000-\u1021]\u103A)|(?=[\u102C-\u1030\u1032\u1036-\u1038\u103D\u103E]))", "\u101B"),
    )
}

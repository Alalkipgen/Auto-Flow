package io.github.alalkipgen.autoflow.core.model

/**
 * P10-2 (D-114): a shot's scene in each language. [ShotSpec.sceneMy] is in [ShotSpec.sceneLang] (null = Burmese) and
 * [ShotSpec.sceneAltMy] in the other, so switching the project between Burmese / English / Both never moves text.
 */
object SceneText {
    /** The language of `sceneMy`. */
    fun main(spec: ShotSpec): SceneLang = spec.sceneLang ?: SceneLang.BURMESE

    /** The other language (`sceneAltMy`). */
    fun other(lang: SceneLang): SceneLang = if (lang == SceneLang.ENGLISH) SceneLang.BURMESE else SceneLang.ENGLISH

    /** The languages a project setting shows: one, or Burmese and English for Both. */
    fun shown(setting: SceneLang): List<SceneLang> =
        if (setting == SceneLang.BOTH) listOf(SceneLang.BURMESE, SceneLang.ENGLISH) else listOf(setting)

    /** The scene in [lang] (Burmese or English); "" when the spec has none in it. */
    fun of(spec: ShotSpec, lang: SceneLang): String = if (main(spec) == lang) spec.sceneMy else spec.sceneAltMy

    /** [spec] with its [lang] scene set to [text] (`sceneLang` stamped when the spec had no scene yet). */
    fun with(spec: ShotSpec, lang: SceneLang, text: String): ShotSpec = when {
        main(spec) == lang -> spec.copy(sceneMy = text)
        spec.sceneMy.isBlank() && spec.sceneAltMy.isBlank() -> spec.copy(sceneMy = text, sceneLang = lang.takeIf { it == SceneLang.ENGLISH })
        else -> spec.copy(sceneAltMy = text)
    }

    /** The shown languages with no scene text yet ("✨ Add … scenes"). */
    fun missing(spec: ShotSpec, setting: SceneLang): List<SceneLang> = shown(setting).filter { of(spec, it).isBlank() }

    /**
     * The user's edit [edited] of [before]: when both scenes exist and only one changed, the other is marked out of date
     * ("✨ Re-sync"); editing the out-of-date one, or both, clears the mark. Never translates anything itself.
     */
    fun edit(before: ShotSpec, edited: ShotSpec): ShotSpec {
        val langs = listOf(SceneLang.BURMESE, SceneLang.ENGLISH)
        val changed = langs.filter { of(before, it).trim() != of(edited, it).trim() }
        val bothThere = langs.all { of(edited, it).isNotBlank() }
        val mark = when {
            !bothThere -> null
            changed.size == 1 -> if (changed.single() == before.sceneOutOfDate) null else other(changed.single())
            changed.isEmpty() -> before.sceneOutOfDate
            else -> null
        }
        return edited.copy(sceneOutOfDate = mark)
    }
}

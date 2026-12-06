package io.github.alalkipgen.autoflow.ui.library

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.core.library.BrandKit
import io.github.alalkipgen.autoflow.core.library.Library
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.library.Preset
import io.github.alalkipgen.autoflow.core.library.PresetKind
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.recap.LexiconSuggest
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class LibraryUiState(
    val library: Library = Library(),
    val message: String? = null,
    val messageOk: Boolean = false,
    val notice: UiNotice? = null,
    /** Lexicon indices with the "Matches changed" mark for the open project; read time only. */
    val lexiconChanged: Set<Int> = emptySet(),
    /** The open project's texts for ✨ Suggest pronunciations: what TTS reads before the Lexicon, and the transcript. */
    val speechTexts: List<String> = emptyList(),
    val transcriptTexts: List<String> = emptyList(),
)

/**
 * Library screen logic.
 * "Apply" actions copy library assets into the current project.
 * "Save" actions snapshot current project state into the Library (Brand Kit, caption preset).
 */
class LibraryModel(
    private val store: LibraryStore,
    private val session: ProjectSession,
    private val scope: CoroutineScope,
    private val fs: FileSystem? = null,
    /** The Edge voices' names for the voice card rows ("Nilar · Edge"); null = the voice ids. */
    val edgeVoices: () -> io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig? = { null },
) {
    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    init {
        scope.launch { refresh() }
    }

    fun refresh() {
        val library = store.load()
        val (speech, transcript) = projectTexts()
        _state.value = _state.value.copy(library = library,
            lexiconChanged = Lexicon(library.lexicon.toList()).matchesChanged(speech), speechTexts = speech, transcriptTexts = transcript)
    }

    // ── Lexicon ────────────────────────────────────────────────────────

    /**
     * Saves "Also inside words" for the entry at [index]: `true` = also inside words, `false` = whole words only (Keep
     * whole words). Either choice removes the "Matches changed" mark; takes whose spoken text changed show ⚠ Stale.
     */
    fun setLexiconInside(index: Int, inside: Boolean) {
        val lib = store.load()
        val entry = lib.lexicon.getOrNull(index) ?: return say(UiText.V3_LIBRARY_NOT_FOUND)
        runCatching { store.save(lib.copy(lexicon = lib.lexicon.toMutableList().also { it[index] = entry.copy(inside = inside) })) }
            .onSuccess { refresh() }
            .onFailure { say(UiNotice(UiText.SAVE_FAILED, "detail" to it.message)) }
    }

    /** Confirms the suggested entry at [index]: TTS uses it from now on; takes whose spoken text changed show ⚠ Stale. */
    fun confirmLexicon(index: Int) = changeLexicon(UiText.CONFIRMED) { LexiconSuggest.confirm(it, index) }

    /** Rejects (removes) the entry at [index]. */
    fun rejectLexicon(index: Int) = changeLexicon(null) { LexiconSuggest.reject(it, index) }

    /** Saves the user's [spoken] form for the entry at [index]; a suggestion stays suggested until Confirm. */
    fun editLexicon(index: Int, spoken: String) = changeLexicon(null) { LexiconSuggest.edit(it, index, spoken) }

    private fun changeLexicon(done: UiText?, change: (List<LexiconEntry>) -> List<LexiconEntry>?) {
        val lib = store.load()
        val next = change(lib.lexicon) ?: return say(UiText.V3_LIBRARY_NOT_FOUND)
        runCatching { store.save(lib.copy(lexicon = next)) }
            .onSuccess { refresh(); done?.let { say(UiNotice(it), ok = true) } }
            .onFailure { say(UiNotice(UiText.SAVE_FAILED, "detail" to it.message)) }
    }

    /**
     * The open project's texts: what it sends to TTS before the Lexicon (Recap blocks — speak-as or text — and the current
     * subtitle cues) and its transcript (the cues' original text).
     */
    private fun projectTexts(): Pair<List<String>, List<String>> {
        val open = session.open ?: return emptyList<String>() to emptyList()
        val files = fs ?: return emptyList<String>() to emptyList()
        val artifacts = ArtifactStore(files, open.dir)
        fun bytes(id: ArtifactId?): String? = id?.let { (artifacts.readBytes(it) as? CoreResult.Ok)?.value?.decodeToString() }
        val blocks = bytes(open.project.recap?.story)?.let { runCatching { CoreJson.decodeFromString(RecapStory.serializer(), it) }.getOrNull() }
            ?.blocks.orEmpty().map { it.speakMy?.takeIf { s -> s.isNotBlank() } ?: it.textMy }
        val cues = bytes(open.project.subtitles?.current)?.let { runCatching { CoreJson.decodeFromString(SubtitleDoc.serializer(), it) }.getOrNull() }
            ?.cues.orEmpty()
        return blocks + cues.map { DubRules.spoken(it) } to cues.map { it.text }
    }

    /** Where a Library file (`files/…`, e.g. a Brand Kit's watermark) is, to read it (Dubbing's watermark). */
    fun assetPath(relative: String): String = store.assetPath(relative)

    /** A Library file's bytes (a Brand Kit's watermark for its row picture); null when it cannot be read. */
    fun assetBytes(relative: String): ByteArray? = fs?.let { f -> runCatching { f.read(store.assetPath(relative)) }.getOrNull() }

    // ── Brand Kit ───────────────────────────────────────────────────────────────────────────────

    /**
     * Save the current project's Recap settings as a Brand Kit: copies logo/watermark from
     * the project's `library/` folder (if present) and stores caption style + visual preset strings.
     */
    fun saveBrandKit(name: String) {
        if (name.isBlank()) return say(UiText.V3_LIBRARY_NAME_REQUIRED)
        val open = session.open ?: return say(UiText.NO_PROJECT_IS_OPEN)
        val recap = open.project.recap ?: return say(UiText.V3_LIBRARY_NEEDS_RECAP)
        val id = savedId("bk")
        // Copy logo / watermark files from the project's library folder into the Library's files dir.
        fun copyIfExists(relative: String): String? {
            val src = joinPath(open.dir, relative)
            return runCatching { store.copyAssetFromPath(src, kitFileName(id, relative)) }.getOrNull()
        }
        val logoRel = copyIfExists("library/logo.png") ?: copyIfExists("library/logo.jpg")
        // Also try the watermark file from recap.visual.watermarkFile
        val wmFromVisual = recap.visual.watermarkFile?.substringAfterLast('/')
            ?.let { copyIfExists("library/$it") }
        val wmRel = wmFromVisual ?: copyIfExists("library/watermark.png") ?: copyIfExists("library/watermark.jpg")
        val captionJson = CoreJson.encodeToString(CaptionStyle.serializer(), recap.captionStyle)
        val kit = BrandKit(
            id = id,
            name = name,
            logo = logoRel,
            watermark = wmRel,
            colours = recap.visual.let { v ->
                listOfNotNull(
                    v.backgroundColour.takeIf { v.background == io.github.alalkipgen.autoflow.core.recap.FrameBackground.COLOUR },
                )
            },
            font = null, // font is a Settings-level choice; not per-project
            captionStyle = captionJson,
            watermarkWidthPercent = recap.visual.watermarkWidthPercent,
            captionPlace = recap.captionPlace ?: CaptionPlace(),
        )
        val lib = store.load()
        saveLibrary(lib.copy(brandKits = lib.brandKits + kit), UiNotice(UiText.V3_LIBRARY_SAVED, "name" to name))
    }

    /**
     * Save a Brand Kit from another tool's look (Dubbing's Style): [captionStyle], where the captions sit ([place]) and
     * the image at [imagePath] (copied into the Library) as its watermark, at [widthPercent]. The same kind Movie Recap
     * saves, so either can use it.
     */
    fun saveBrandKitFrom(name: String, captionStyle: CaptionStyle, imagePath: String?, widthPercent: Int?, place: CaptionPlace? = null) {
        if (name.isBlank()) return say(UiText.V3_LIBRARY_NAME_REQUIRED)
        val id = savedId("bk")
        val wm = imagePath?.let { p -> runCatching { store.copyAssetFromPath(p, kitFileName(id, p)) }.getOrNull() ?: return say(UiText.CANNOT_READ_FILE) }
        val kit = BrandKit(id = id, name = name.trim(), watermark = wm, captionStyle = CoreJson.encodeToString(CaptionStyle.serializer(), captionStyle),
            watermarkWidthPercent = widthPercent?.takeIf { wm != null }, captionPlace = place)
        val lib = store.load()
        saveLibrary(lib.copy(brandKits = lib.brandKits + kit), UiNotice(UiText.V3_LIBRARY_SAVED, "name" to name.trim()))
    }

    /**
     * Apply a Brand Kit to the current project:
     * - copies logo/watermark files into the project's `library/` folder
     * - restores `captionStyle` from the kit's JSON blob
     * The caller (LibraryModel or RecapModel) updates `project.recap` for captionStyle.
     * Returns the decoded [CaptionStyle] when present, so callers can apply it.
     */
    /** Delete a Brand Kit by id. */
    fun deleteBrandKit(id: String) {
        val lib = store.load()
        if (lib.brandKits.count { it.id == id } != 1) return say(UiText.V3_LIBRARY_NOT_FOUND)
        saveLibrary(lib.copy(brandKits = lib.brandKits.filter { it.id != id }), UiNotice(UiText.V3_LIBRARY_DELETED))
    }

    fun applyBrandKit(id: String): CaptionStyle? {
        val kit = _state.value.library.brandKits.find { it.id == id } ?: return run { say(UiText.V3_LIBRARY_NOT_FOUND); null }
        val open = session.open ?: return run { say(UiText.NO_PROJECT_IS_OPEN); null }
        val files = listOfNotNull(kit.logo, kit.watermark, kit.font)
        var copied = 0
        files.forEach { rel ->
            runCatching {
                val dest = joinPath(open.dir, "library")
                fs?.createDirectories(dest) // Existing UI-owned destination, as in RecapModel watermark import.
                store.copyAsset(rel, dest)
            }.onSuccess { copied++ }
        }
        // Apply captionStyle to the open recap
        val captionStyle = kit.captionStyle?.let {
            runCatching { CoreJson.decodeFromString(CaptionStyle.serializer(), it) }.getOrNull()
        }
        // Apply captionStyle and watermark layer to the open recap.
        val recap = open.project.recap
        if (recap != null) {
            var updatedRecap = recap
            if (captionStyle != null) updatedRecap = updatedRecap.copy(captionStyle = captionStyle)
            // The kit's caption place (a kit saved before positions keeps the project's).
            val place = kit.captionPlace
            if (place != null) updatedRecap = updatedRecap.copy(captionPlace = place.takeUnless { it.isDefault })
            // Wire watermark file into RecapVisual so RecapRender adds it as an IMAGE layer.
            val wmDestRel = kit.watermark?.substringAfterLast('/')?.let { name ->
                val destPath = joinPath("library", name)
                // The file was just copied into <project>/library/; store a relative path.
                destPath
            }
            updatedRecap = updatedRecap.copy(visual = updatedRecap.visual.copy(
                watermarkFile = wmDestRel, watermarkWidthPercent = kit.watermarkWidthPercent))
            if (updatedRecap != recap) {
                val result = session.save(open.project.copy(recap = updatedRecap))
                if (result is CoreResult.Err) { say(UiNotice(UiText.SAVE_FAILED, "detail" to result.error.message)); return captionStyle }
            }
        }
        val complete = copied == files.size && (kit.captionStyle == null || captionStyle != null)
        val key = if (!complete) UiText.V3_LIBRARY_PARTIAL else if (recap != null) UiText.V3_LIBRARY_KIT_APPLIED else UiText.V3_LIBRARY_KIT_COPIED
        say(UiNotice(key, "name" to kit.name, "done" to copied, "total" to files.size), ok = complete && (recap != null || copied > 0))
        return captionStyle
    }

    // ── Voices ──────────────────────────────────────────────────────────────────────────────────

    /**
     * Uses voice card [id] in the open project: Voice & Audio = its voice, style and speed; Dubbing = the
     * project voice and style (speed is a speaker's: Dubbing → Speakers); Movie Recap = the narrator's voice.
     */
    fun applyVoice(id: String) {
        val voice = _state.value.library.voices.find { it.id == id } ?: return say(UiText.V3_LIBRARY_NOT_FOUND)
        val open = session.open ?: return say(UiText.NO_PROJECT_IS_OPEN)
        val p = open.project
        val next = when {
            p.voice != null -> p.copy(voice = io.github.alalkipgen.autoflow.core.library.VoiceCards.apply(voice, p.voice!!))
            p.dubbing != null -> p.copy(dubbing = p.dubbing!!.copy(lock = voice.lock,
                tone = voice.tone?.takeIf { io.github.alalkipgen.autoflow.core.voice.VoiceTakes.offered(it, voice.lock) }))
            p.recap != null -> p.copy(recap = p.recap!!.copy(voiceLock = voice.lock))
            else -> return say(UiText.LIBRARY_VOICE_NEEDS_PROJECT)
        }
        when (val result = session.save(next)) {
            is CoreResult.Ok -> say(UiNotice(UiText.V3_LIBRARY_APPLIED, "name" to voice.name), ok = true)
            is CoreResult.Err -> say(UiNotice(UiText.SAVE_FAILED, "detail" to result.error.message))
        }
    }

    /** Deletes voice card [id]; projects that use its voice keep it. */
    fun deleteVoice(id: String) {
        val lib = store.load()
        if (lib.voices.none { it.id == id }) return say(UiText.V3_LIBRARY_NOT_FOUND)
        saveLibrary(io.github.alalkipgen.autoflow.core.library.VoiceCards.remove(lib, id), UiNotice(UiText.V3_LIBRARY_DELETED))
    }

    // ── Music ────────────────────────────────────────────────────────────────────────────────────

    /**
     * Copy the music file only. The existing Recap picker separately calls setBgmFromLibrary to
     * store/wire the BGM artifact; the standalone Library must not claim that step happened.
     */
    fun applyMusicAsBgm(id: String): String? {
        val music = _state.value.library.music.find { it.id == id } ?: return run { say(UiText.V3_LIBRARY_NOT_FOUND); null }
        val open = session.open ?: return run { say(UiText.NO_PROJECT_IS_OPEN); null }
        val destDir = joinPath(open.dir, "source")
        return runCatching {
            store.copyAsset(music.file, destDir)
        }.onSuccess { say(UiNotice(UiText.V3_LIBRARY_COPIED, "name" to music.name), ok = true) }
            .onFailure { say(UiNotice(UiText.COPY_FAILED, "detail" to it.message)) }
            .getOrNull()
    }

    fun applyMusic(id: String) {
        applyMusicAsBgm(id)
    }

    fun applyFont(id: String) {
        val font = _state.value.library.fonts.find { it.id == id } ?: return say(UiText.V3_LIBRARY_NOT_FOUND)
        val open = session.open ?: return say(UiText.NO_PROJECT_IS_OPEN)
        runCatching {
            val dest = joinPath(open.dir, "library")
            fs?.createDirectories(dest)
            store.copyAsset(font.file, dest)
        }
            .onSuccess { say(UiNotice(UiText.V3_LIBRARY_COPIED, "name" to font.name), ok = true) }
            .onFailure { say(UiNotice(UiText.COPY_FAILED, "detail" to it.message)) }
    }

    // ── Caption Presets ────────────────────────────────────────────────────────────

    /**
     * Save the current project's [CaptionStyle] as a CAPTION preset in the Library: a Movie Recap's, or a
     * Dubbing or Subtitles project's burned subtitles — the same preset any of them applies. Size, colour and box as
     * before, plus the custom colour, custom size and outline when they are set, and where the captions sit (`place`).
     */
    fun saveCaptionPreset(name: String) {
        if (name.isBlank()) return say(UiText.V3_LIBRARY_NAME_REQUIRED)
        val project = session.open?.project
        val style = project?.let(::captionStyleOf) ?: return say(UiText.LIBRARY_NEEDS_CAPTIONS)
        val id = savedId("cp")
        val value = buildJsonObject {
            put("size", style.size.name)
            put("colour", style.colour)
            put("box", style.box)
            style.customColour?.let { put("customColour", it) }
            style.customSizeFactor?.let { put("customSizeFactor", it) }
            if (style.strokeWidth > 0) {
                put("strokeWidth", style.strokeWidth)
                put("strokeColour", style.strokeColour)
            }
            put("place", CoreJson.encodeToJsonElement(CaptionPlace.serializer(), project?.let(::captionPlaceOf) ?: CaptionPlace()))
        }
        val preset = Preset(id = id, name = name, kind = PresetKind.CAPTION, value = value)
        val lib = store.load()
        saveLibrary(lib.copy(presets = lib.presets + preset), UiNotice(UiText.V3_LIBRARY_SAVED, "name" to name))
    }

    /** The caption style a project burns: Movie Recap's, or a Dubbing or Subtitles project's; null for other tools. */
    private fun captionStyleOf(project: io.github.alalkipgen.autoflow.core.model.Project): CaptionStyle? =
        project.recap?.captionStyle ?: when (project.mode) {
            io.github.alalkipgen.autoflow.core.model.Mode.DUBBING ->
                project.dubbing?.captionStyle ?: io.github.alalkipgen.autoflow.core.model.DubbingTool.DEFAULT_CAPTIONS
            io.github.alalkipgen.autoflow.core.model.Mode.SUBTITLES ->
                project.subtitles?.let { io.github.alalkipgen.autoflow.ui.subtitles.subtitlesBurnStyle(it) ?: CaptionStyle() }
            else -> null
        }

    /** Where those captions sit (null = the tool's own place). */
    private fun captionPlaceOf(project: io.github.alalkipgen.autoflow.core.model.Project): CaptionPlace? {
        project.recap?.let { return it.captionPlace }
        return when (project.mode) {
            io.github.alalkipgen.autoflow.core.model.Mode.DUBBING -> project.dubbing?.captionPlace
            io.github.alalkipgen.autoflow.core.model.Mode.SUBTITLES -> project.subtitles?.burnPlace
            else -> null
        }
    }

    /** Only the saved Library entry goes away, not style already copied into any project. */
    fun deletePreset(id: String) {
        val lib = store.load()
        if (lib.presets.count { it.id == id } != 1) return say(UiText.V3_LIBRARY_NOT_FOUND)
        saveLibrary(lib.copy(presets = lib.presets.filter { it.id != id }), UiNotice(UiText.LIBRARY_PRESET_DELETED))
    }

    /**
     * Apply a preset to the current project: for CAPTION presets, decodes and applies [CaptionStyle].
     */
    fun applyPreset(id: String) {
        val preset = _state.value.library.presets.find { it.id == id } ?: return say(UiText.V3_LIBRARY_NOT_FOUND)
        when (preset.kind) {
            PresetKind.CAPTION -> {
                val open = session.open ?: return say(UiText.NO_PROJECT_IS_OPEN)
                val current = captionStyleOf(open.project) ?: return say(UiText.LIBRARY_NEEDS_CAPTIONS)
                fun text(key: String) = (preset.value[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val sizeName = text("size") ?: return say(UiText.V3_LIBRARY_PRESET_INVALID)
                val colour = text("colour") ?: "#FFFFFF"
                val box = text("box")?.toBooleanStrictOrNull() ?: false
                val size = runCatching { io.github.alalkipgen.autoflow.core.recap.CaptionSize.valueOf(sizeName) }.getOrElse { io.github.alalkipgen.autoflow.core.recap.CaptionSize.M }
                // A preset saved before caption styles has only size / colour / box: the rest of the project's style stays.
                val full = preset.value.containsKey("customColour") || preset.value.containsKey("customSizeFactor") || preset.value.containsKey("strokeWidth")
                val newStyle = current.copy(size = size, colour = colour, box = box).let { s ->
                    if (!full) s else s.copy(customColour = text("customColour"),
                        customSizeFactor = text("customSizeFactor")?.toFloatOrNull(),
                        strokeWidth = text("strokeWidth")?.toIntOrNull() ?: 0,
                        strokeColour = text("strokeColour") ?: "#000000")
                }
                // Where the captions sit, when the preset has it (saved before positions = the project's place stays).
                val saved = (preset.value["place"] as? kotlinx.serialization.json.JsonObject)
                    ?.let { runCatching { CoreJson.decodeFromJsonElement(CaptionPlace.serializer(), it) }.getOrNull() }
                fun place(old: CaptionPlace?) = if (saved == null) old else saved.takeUnless { it.isDefault }
                val p = open.project
                val project = p.recap?.let { p.copy(recap = it.copy(captionStyle = newStyle, captionPlace = place(it.captionPlace))) }
                    ?: if (p.mode == io.github.alalkipgen.autoflow.core.model.Mode.SUBTITLES) p.copy(subtitles = p.subtitles?.let {
                        it.copy(burnStyle = newStyle, burnLook = "", burnSize = "", burnPlace = place(it.burnPlace))
                    })
                    else (p.dubbing ?: io.github.alalkipgen.autoflow.core.model.DubbingTool()).let {
                        p.copy(dubbing = it.copy(captionStyle = newStyle, captionPlace = place(it.captionPlace)))
                    }
                when (val result = session.save(project)) {
                    is CoreResult.Ok -> say(UiNotice(UiText.V3_LIBRARY_APPLIED, "name" to preset.name), ok = true)
                    is CoreResult.Err -> say(UiNotice(UiText.SAVE_FAILED, "detail" to result.error.message))
                }
            }
            else -> say(UiText.V3_LIBRARY_PRESET_UNSUPPORTED)
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────────────────────

    @OptIn(ExperimentalUuidApi::class)
    private fun savedId(prefix: String) = "${prefix}_${Uuid.random()}"


    private fun saveLibrary(library: Library, success: UiNotice) {
        runCatching { store.save(library); refresh() }
            .onSuccess { say(success, ok = true) }
            .onFailure { say(UiNotice(UiText.SAVE_FAILED, "detail" to it.message)) }
    }

    private fun say(key: UiText) = say(UiNotice(key))
    private fun say(notice: UiNotice, ok: Boolean = false) {
        _state.value = _state.value.copy(message = notice.text(UiLanguage.ENGLISH), notice = notice, messageOk = ok)
    }
}

/** The `bk_<id>_` prefixes a Brand Kit file name gets each time it is saved (a uuid id, or an older numeric one). */
private val KitFilePrefix = Regex("^(bk_([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[0-9]{10,})_)+")

/**
 * A Brand Kit file's name in the Library: the kit's [id] + the source file's name without the `bk_<id>_`
 * prefixes it already carries — applying a kit copies `bk_A_watermark.png` into the project and saving it again gave
 * `bk_B_bk_A_watermark.png`. An empty rest keeps the original name.
 */
internal fun kitFileName(id: String, source: String): String {
    val name = source.substringAfterLast('/').substringAfterLast('\\')
    return id + "_" + name.replace(KitFilePrefix, "").ifEmpty { name }
}

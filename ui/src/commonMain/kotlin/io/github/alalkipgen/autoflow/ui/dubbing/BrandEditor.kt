package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.core.dubbing.DubMarks
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubWatermark
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor
import io.github.alalkipgen.autoflow.core.recap.WatermarkSize
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.library.LibraryModel
import io.github.alalkipgen.autoflow.ui.library.LibraryUiState
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The watermark and Brand Kit cards' actions, shared by Dubbing (`dubbing.watermark`, its caption style)
 * and the Music Video (`settings.mvWatermark`, the lyric style). A model gives where the mark and the
 * style are saved ([watermark], [writeMark], [brandStyle], [brandPlace], [writeKitStyle]) and where notices go; the rest is here.
 */
interface BrandEditor {
    val brandSession: ProjectSession
    val brandFs: FileSystem
    val brandLibrary: LibraryModel?
    val brandPicker: FilePicker?
    val brandScope: CoroutineScope
    fun brandLanguage(): UiLanguage

    /** The watermark / logo saved in [open]; null = none. */
    fun watermark(open: OpenProject?): DubWatermark?
    /** Save a watermark change (none while the model is busy). */
    fun writeMark(f: (DubWatermark?) -> DubWatermark?)
    /** The caption / lyric style a Brand Kit saves. */
    fun brandStyle(open: OpenProject): CaptionStyle
    /** Where those captions sit, saved in a Brand Kit with the style. */
    fun brandPlace(open: OpenProject): io.github.alalkipgen.autoflow.core.recap.CaptionPlace
    /** Apply a kit: its style ([style] null = keep), its image ([mark] null = keep) and its caption place ([place] null = keep). */
    fun writeKitStyle(style: CaptionStyle?, mark: DubWatermark?, place: io.github.alalkipgen.autoflow.core.recap.CaptionPlace?)
    fun brandBusy(): Boolean = false
    fun markSaid(dir: String, notice: UiNotice?, ok: Boolean)
    fun kitSaid(dir: String, notice: UiNotice?, ok: Boolean)
    /** Applied a caption style while the captions are not shown (Dubbing: burned subtitles off). */
    fun captionsOff(): Boolean = false

    /** The Library (its Brand Kits) as it changes, for the Brand Kit card; null = no Library here. */
    val libraryState: StateFlow<LibraryUiState>? get() = brandLibrary?.state

    /** The Brand Kits that have a watermark or a logo image (Use … takes that image, nothing else of the kit). */
    fun kitImages(): List<DubKitImage> = brandLibrary?.state?.value?.library?.brandKits.orEmpty().flatMap { k ->
        listOfNotNull(k.watermark?.let { DubKitImage(k.id, k.name, false) }, k.logo?.let { DubKitImage(k.id, k.name, true) })
    }

    /** The Library's Brand Kits and what one tap sets here. */
    fun kits(): List<DubKit> = brandLibrary?.state?.value?.library?.brandKits.orEmpty().map { k ->
        DubKit(k.id, k.name, kitStyle(k.captionStyle) != null, k.watermark != null || k.logo != null, k.watermark == null && k.logo != null)
    }

    /**
     * Set watermark…: an image chosen with the file picker, copied into the project as
     * `library/watermark-<hash>.<ext>` (a new image = a new name, so the export is made again), size and place kept.
     */
    fun importWatermark(): Job? {
        val dir = brandSession.open?.dir ?: return null
        val p = brandPicker ?: return null.also { markSaid(dir, UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE), false) }
        if (brandBusy()) return null
        return brandScope.launch {
            val from = when (val r = p.pickFiles(UiText.PICK_RECAP_WATERMARK.text(brandLanguage()), DubMarks.EXTENSIONS)) {
                is PlatformResult.Ok -> r.value.firstOrNull() ?: return@launch
                is PlatformResult.Failed -> { markSaid(dir, UiNotice(UiText.WATERMARK_SAVE_FAILED, "detail" to r.reason), false); return@launch }
                is PlatformResult.Unsupported -> { markSaid(dir, UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE), false); return@launch }
            }
            val bytes = brandSession.readFile(from)?.takeIf { it.isNotEmpty() }
            if (bytes == null) { markSaid(dir, UiNotice(UiText.CANNOT_READ_FILE), false); return@launch }
            setWatermarkImage(dir, bytes, DubMarks.ext(from))
        }
    }

    /** Use a Brand Kit's watermark (or its [logo]) image as the watermark (only the image, and the kit's width). */
    fun useKitImage(kitId: String, logo: Boolean) {
        val dir = brandSession.open?.dir ?: return
        val lib = brandLibrary ?: return markSaid(dir, UiNotice(UiText.LIBRARY_UNAVAILABLE), false)
        val kit = lib.state.value.library.brandKits.firstOrNull { it.id == kitId } ?: return markSaid(dir, UiNotice(UiText.V3_LIBRARY_NOT_FOUND), false)
        val rel = (if (logo) kit.logo else kit.watermark) ?: return markSaid(dir, UiNotice(UiText.V3_LIBRARY_NOT_FOUND), false)
        val bytes = runCatching { brandFs.read(lib.assetPath(rel)) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: return markSaid(dir, UiNotice(UiText.CANNOT_READ_FILE), false)
        setWatermarkImage(dir, bytes, DubMarks.ext(rel), kit.watermarkWidthPercent.takeUnless { logo })
    }

    private fun setWatermarkImage(dir: String, bytes: ByteArray, ext: String, width: Int? = null) {
        if (brandSession.open?.dir != dir || brandBusy()) return
        val rel = DubMarks.file(Sha256.hex(bytes), ext)
        val failed = runCatching { brandFs.createDirectories(joinPath(dir, "library")); brandFs.writeDurably(joinPath(dir, rel), bytes) }.exceptionOrNull()
        if (failed != null) return markSaid(dir, UiNotice(UiText.WATERMARK_SAVE_FAILED, "detail" to failed.message), false)
        writeMark { old -> DubWatermark(rel, old?.anchor ?: WatermarkAnchor.BOTTOM_RIGHT, DubMarks.width(width ?: old?.widthPercent ?: WatermarkSize.MEDIUM)) }
        markSaid(dir, UiNotice(UiText.WATERMARK_SET, "name" to rel.substringAfterLast('/')), true)
    }

    fun removeWatermark() {
        writeMark { null }
        brandSession.open?.dir?.let { markSaid(it, null, false) }
    }

    fun setWatermarkWidth(percent: Int) = writeMark { it?.copy(widthPercent = DubMarks.width(percent)) }

    fun setWatermarkAnchor(anchor: WatermarkAnchor) = writeMark { it?.copy(anchor = anchor) }

    /** The watermark's image for the preview (null = none, or it cannot be read). */
    fun watermarkBytes(open: OpenProject?): ByteArray? = open?.let { o -> watermark(o)?.let { w ->
        runCatching { brandFs.read(joinPath(o.dir, w.file)) }.getOrNull()
    } }

    /**
     * Apply a Brand Kit in one tap: its caption style (and where the captions sit, when the kit has it) and its
     * watermark image (else its logo), copied into the project, at the kit's width; the watermark's place is kept. Font, colours, layers, intro / outro are Movie Recap's.
     */
    fun applyKit(id: String) {
        val open = brandSession.open ?: return
        val dir = open.dir
        if (brandBusy()) return
        val lib = brandLibrary ?: return kitSaid(dir, UiNotice(UiText.LIBRARY_UNAVAILABLE), false)
        val kit = lib.state.value.library.brandKits.firstOrNull { it.id == id } ?: return kitSaid(dir, UiNotice(UiText.V3_LIBRARY_NOT_FOUND), false)
        val style = kitStyle(kit.captionStyle)
        val image = kit.watermark ?: kit.logo
        val bytes = image?.let { runCatching { brandFs.read(lib.assetPath(it)) }.getOrNull()?.takeIf { b -> b.isNotEmpty() } }
        val rel = bytes?.let { DubMarks.file(Sha256.hex(it), DubMarks.ext(image)) }
        val wrote = rel != null && runCatching { brandFs.createDirectories(joinPath(dir, "library")); brandFs.writeDurably(joinPath(dir, rel), bytes!!) }.isSuccess
        if (style == null && !wrote) return kitSaid(dir, UiNotice(UiText.DUB_KIT_NOTHING, "name" to kit.name), false)
        val width = kit.watermarkWidthPercent.takeIf { kit.watermark != null }
        val old = watermark(open)
        writeKitStyle(style, if (!wrote) null else DubWatermark(rel!!, old?.anchor ?: WatermarkAnchor.BOTTOM_RIGHT,
            DubMarks.width(width ?: old?.widthPercent ?: WatermarkSize.MEDIUM)), kit.captionPlace.takeIf { style != null })
        // What it set, said in the language on screen when shown (nested notices).
        val parts = listOfNotNull(UiNotice(UiText.DUB_KIT_HAS_CAPTIONS).takeIf { style != null },
            UiNotice(if (kit.watermark != null) UiText.DUB_KIT_HAS_WATERMARK else UiText.DUB_KIT_HAS_LOGO).takeIf { wrote })
        val what = parts.singleOrNull() ?: UiNotice(UiText.DUB_KIT_BOTH, "a" to parts[0], "b" to parts[1])
        val partial = (kit.captionStyle != null && style == null) || (image != null && !wrote)
        val key = when { partial -> UiText.DUB_KIT_PARTIAL; style != null && captionsOff() -> UiText.DUB_KIT_APPLIED_SUBS_OFF; else -> UiText.DUB_KIT_APPLIED }
        kitSaid(dir, UiNotice(key, "name" to kit.name, "what" to what), !partial)
    }

    /** Save this look as a Brand Kit…: the caption style and the watermark image (with its width) into the Library. */
    fun saveKit(name: String) {
        val open = brandSession.open ?: return
        val lib = brandLibrary ?: return kitSaid(open.dir, UiNotice(UiText.LIBRARY_UNAVAILABLE), false)
        val mark = watermark(open)
        lib.saveBrandKitFrom(name, brandStyle(open), mark?.let { joinPath(open.dir, it.file) }, mark?.widthPercent, brandPlace(open))
        val answer = lib.state.value
        kitSaid(open.dir, answer.notice ?: UiNotice(UiText.LIBRARY_UNAVAILABLE), answer.messageOk)
    }
}

private fun kitStyle(json: String?): CaptionStyle? =
    json?.let { runCatching { CoreJson.decodeFromString(CaptionStyle.serializer(), it) }.getOrNull() }

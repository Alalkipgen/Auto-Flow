package io.github.alalkipgen.autoflow.ui.library

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.library.Library
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** UI clean-up 2 (D-128): a Brand Kit's files keep one `bk_<id>_` prefix, however often a kit is applied and saved again. */
class KitFileNameTest {
    private val a = "bk_7f3c2a1e-4b5d-4e6f-8a9b-0c1d2e3f4a5b"
    private val b = "bk_1c2d3e4f-5a6b-4c7d-8e9f-a0b1c2d3e4f5"

    @Test fun repeatedKitPrefixesAreDropped() {
        assertEquals("bk_new_watermark.png", kitFileName("bk_new", "/p/library/${a}_${b}_watermark.png"))
        assertEquals("bk_new_watermark.png", kitFileName("bk_new", "library/${a}_watermark.png"))
        assertEquals("bk_new_logo.png", kitFileName("bk_new", "C:\\p\\library\\bk_1730000000000_logo.png"))
        // Not a kit prefix: kept as it is.
        assertEquals("bk_new_bk_logo.png", kitFileName("bk_new", "bk_logo.png"))
        assertEquals("bk_new_watermark.png", kitFileName("bk_new", "watermark.png"))
        // A name that is only a prefix keeps it rather than becoming empty.
        assertEquals("bk_new_${a}_", kitFileName("bk_new", "${a}_"))
    }

    @Test fun savingAKitFromAnAppliedKitsWatermarkStoresOnePrefixAndTheRowReadsTheImage() {
        val fs = InMemoryFileSystem()
        val store = LibraryStore(fs, "/h/library").apply { save(Library()) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val model = LibraryModel(store, ProjectSession(fs, ProjectStore(fs), ProjectIndex(fs, "/h/index.json"), CurrentProject()), scope, fs)
        val png = byteArrayOf(1, 2, 3)
        fs.createDirectories("/h/p/library")
        fs.writeDurably("/h/p/library/${a}_${b}_watermark.png", png)
        model.saveBrandKitFrom("Dub kit", CaptionStyle(), "/h/p/library/${a}_${b}_watermark.png", null)
        val kit = store.load().brandKits.single()
        assertEquals("files/${kit.id}_watermark.png", kit.watermark)
        assertContentEquals(png, model.assetBytes(kit.watermark!!))
        assertNull(model.assetBytes("files/missing.png"))
        scope.cancel()
    }
}

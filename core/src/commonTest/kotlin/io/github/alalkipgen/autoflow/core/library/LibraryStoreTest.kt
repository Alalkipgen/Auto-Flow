package io.github.alalkipgen.autoflow.core.library

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.github.alalkipgen.autoflow.core.io.FileSystem

class LibraryStoreTest {

    private fun makeStore(): LibraryStore {
        return LibraryStore(InMemoryFileSystem(), "/library")
    }

    @Test
    fun load_missingFile_returnsDefaults() {
        val store = makeStore()
        val lib = store.load()
        assertEquals(Library.SCHEMA_VERSION, lib.schemaVersion)
        assertTrue(lib.brandKits.isEmpty())
        assertTrue(lib.voices.isEmpty())
        assertTrue(lib.lexicon.isEmpty())
    }

    @Test
    fun saveAndLoad_roundTrip() {
        val store = makeStore()
        val lib = Library(
            brandKits = listOf(BrandKit(id = "k_01", name = "My Brand", colours = listOf("#FF5500"))),
            voices = listOf(SavedVoice(id = "v_01", name = "Charon", lock = VoiceLock("gemini", "flash-tts", "Charon", "my"))),
            lexicon = listOf(LexiconEntry("ကျနော်", "ကျောင်")),
            music = listOf(MusicItem(id = "m_01", name = "Beat", file = "files/beat.m4a", durationMs = 60_000L)),
            fonts = listOf(FontItem(id = "f_01", name = "NotoMyanmar", file = "files/noto.ttf")),
        )
        store.save(lib)
        val loaded = store.load()
        assertEquals(lib, loaded)
    }

    @Test
    fun save_twice_overwritesFirst() {
        val store = makeStore()
        store.save(Library(voices = listOf(SavedVoice("v_01", "A", VoiceLock("gemini", "m", "v", "my")))))
        store.save(Library(voices = listOf(SavedVoice("v_02", "B", VoiceLock("gemini", "m", "w", "my")))))
        val loaded = store.load()
        assertEquals(1, loaded.voices.size)
        assertEquals("B", loaded.voices.first().name)
    }

    @Test
    fun copyAsset_copiesFileToDestination() {
        val fs = InMemoryFileSystem()
        val store = LibraryStore(fs, "/library")
        // Write a fake asset
        fs.createDirectories("/library/files")
        fs.writeDurably("/library/files/logo.png", byteArrayOf(0x89.toByte(), 0x50))
        fs.createDirectories("/project")
        val dest = store.copyAsset("files/logo.png", "/project")
        assertEquals("/project/logo.png", dest)
        assertEquals(2, fs.read(dest).size)
    }

    @Test
    fun presets_roundTrip() {
        val store = makeStore()
        val preset = Preset(
            id = "p_01",
            name = "1080p Export",
            kind = PresetKind.EXPORT,
            value = kotlinx.serialization.json.buildJsonObject { put("quality", kotlinx.serialization.json.JsonPrimitive("1080")) },
        )
        store.save(Library(presets = listOf(preset)))
        val loaded = store.load()
        assertEquals(1, loaded.presets.size)
        assertEquals("1080p Export", loaded.presets.first().name)
        assertEquals(PresetKind.EXPORT, loaded.presets.first().kind)
    }
}

/**
 * A `library.json` that cannot be read is never replaced: it shows an empty Library marked Damaged, saving is
 * refused, a readable file becomes `library.json.bak` on each save, and only Restore the last good copy or Start a new
 * Library changes it, keeping the damaged file as `library.json.damaged-<time>`.
 */
class LibraryStoreDamagedTest {
    private val fs = InMemoryFileSystem()
    private val clock = object : kotlin.time.Clock { override fun now() = kotlin.time.Instant.fromEpochMilliseconds(1_234) }
    private val a = Library(lexicon = listOf(LexiconEntry("AI", "အေအိုင်")))
    private val b = Library(lexicon = listOf(LexiconEntry("TV", "တီဗီ")))
    private val broken = "{ \"brandKits\": [".encodeToByteArray()

    private fun store() = LibraryStore(fs, "/library", clock)
    private fun damage() = fs.writeDurably("/library/library.json", broken)

    @Test fun aDamagedFileIsShownEmptyAndNeverOverwritten() {
        store().save(a)
        damage()
        val store = store()
        assertTrue(store.load().lexicon.isEmpty())
        assertTrue(store.lexicon.value.entries.isEmpty())
        val health = assertIs<LibraryHealth.Damaged>(store.health.value)
        assertFalse(health.backupAvailable, "the first save had nothing to back up")
        val refused = assertFailsWith<LibraryDamagedException> { store.save(b) }
        assertEquals("/library/library.json", refused.path)
        assertContentEquals(broken, fs.read("/library/library.json"))
        assertFalse(fs.exists("/library/library.json.bak"), "a damaged file never becomes the backup")
    }

    @Test fun aFileThatBreaksAfterLoadingIsStillNotOverwritten() {
        val store = store()
        store.save(a)
        damage()
        assertFailsWith<LibraryDamagedException> { store.save(b) }
        assertContentEquals(broken, fs.read("/library/library.json"))
        assertIs<LibraryHealth.Damaged>(store.health.value)
    }

    @Test fun eachSaveKeepsTheReadableFileItReplacesAndRestoreBringsItBack() {
        store().save(a)
        store().save(b)
        assertEquals(a, CoreJsonLibrary.decode(fs.read("/library/library.json.bak")))
        damage()
        val store = store()
        assertTrue(assertIs<LibraryHealth.Damaged>(store.health.value).backupAvailable)
        assertEquals("library.json.damaged-1234", store.restoreBackup())
        assertEquals(a, store.load())
        assertEquals(LibraryHealth.Ok, store.health.value)
        assertEquals(listOf(LexiconEntry("AI", "အေအိုင်")), store.lexicon.value.entries)
        assertContentEquals(broken, fs.read("/library/library.json.damaged-1234"))
    }

    @Test fun startANewLibraryKeepsTheDamagedFile() {
        store().save(a)
        damage()
        val store = store()
        assertNull(store.restoreBackup(), "no good copy: nothing changes")
        assertContentEquals(broken, fs.read("/library/library.json"))
        assertEquals("library.json.damaged-1234", store.startNew())
        assertEquals(LibraryHealth.Ok, store.health.value)
        assertEquals(Library(), store.load())
        store.save(b)
        assertEquals(b, store.load())
        assertContentEquals(broken, fs.read("/library/library.json.damaged-1234"))
    }

    @Test fun aReadableLibraryIsNeverMovedAside() {
        val store = store()
        store.save(a)
        assertNull(store.startNew())
        assertEquals(a, store.load())
    }

    private object CoreJsonLibrary {
        fun decode(bytes: ByteArray) = io.github.alalkipgen.autoflow.core.model.CoreJson.decodeFromString(Library.serializer(), bytes.decodeToString())
    }

    /** Fails any write, copy or move made without the Library folder's lock. */
    private class LockCheckedFs(private val disk: InMemoryFileSystem = InMemoryFileSystem()) : FileSystem by disk {
        var held = 0
        var changes = 0

        override fun <T> withFolderLock(dir: String, block: () -> T): T {
            assertEquals("/library", dir)
            held++
            try { return block() } finally { held-- }
        }

        private fun checked(path: String) { assertTrue(held > 0, "$path changed without the folder lock"); changes++ }
        override fun writeDurably(path: String, bytes: ByteArray) { checked(path); disk.writeDurably(path, bytes) }
        override fun copyDurably(from: String, to: String) { checked(to); disk.copyDurably(from, to) }
        override fun atomicMove(from: String, to: String) { checked(to); disk.atomicMove(from, to) }
        fun damage() = disk.writeDurably("/library/library.json", "{ not json".encodeToByteArray())
    }

    @Test
    fun everyChangeRunsUnderTheFolderLock() {
        val fs = LockCheckedFs()
        val store = LibraryStore(fs, "/library")
        store.save(Library())
        store.save(Library())
        fs.damage()
        assertTrue(store.restoreBackup() != null)
        fs.damage()
        assertTrue(store.startNew() != null)
        assertTrue(fs.changes >= 8, "save, restore and start new all wrote: ${fs.changes}")
        assertEquals(0, fs.held)
    }
}

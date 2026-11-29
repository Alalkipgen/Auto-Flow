package io.github.alalkipgen.autoflow.core.io

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-125: one table of audio / video types — saved MIME types, picked files without a name, picker filters. */
class MediaTypesTest {
    @Test
    fun savedFilesUseAndroidsOwnMimeNames() {
        assertEquals("audio/x-wav", MediaTypes.mime("wav"))
        assertEquals("audio/mp4", MediaTypes.mime("M4A"))
        assertEquals("audio/mpeg", MediaTypes.mime("mp3"))
        assertEquals("video/mp4", MediaTypes.mimeOf("/p/exports/clip.v2.mp4"))
        assertEquals("video/x-matroska", MediaTypes.mimeOf("exports/a.mkv"))
        assertEquals(MediaTypes.UNKNOWN, MediaTypes.mimeOf("exports/noext"))
        assertTrue(MediaTypes.AUDIO_EXTENSIONS.all(MediaTypes::isAudio))
        assertTrue(MediaTypes.VIDEO_EXTENSIONS.all(MediaTypes::isVideo))
        assertTrue("flac" in MediaTypes.AUDIO_EXTENSIONS)
    }

    @Test
    fun aPickedFileWithoutANameGetsItsExtensionFromItsType() {
        val songs = MediaTypes.AUDIO_EXTENSIONS
        assertEquals("m4a", MediaTypes.pickedExtension("m4a", "audio/mp4", songs))
        assertEquals("m4a", MediaTypes.pickedExtension("", "audio/x-m4a", songs))
        assertEquals("wav", MediaTypes.pickedExtension("", "audio/wav; codecs=1", songs))
        assertEquals("wav", MediaTypes.pickedExtension("", "audio/vnd.wave", songs))
        assertEquals("mp3", MediaTypes.pickedExtension("", "audio/mpeg", songs))
        assertEquals("flac", MediaTypes.pickedExtension("", "audio/x-flac", songs))
        // A name without an extension ("Voice 12") or an odd one ("1234") falls back to the type.
        assertEquals("aac", MediaTypes.pickedExtension("12 (copy)", "audio/aac", songs))
    }

    @Test
    fun anMp4WithSoundOnlyIsTakenAsM4aWhereOnlySoundIsWanted() {
        val songs = MediaTypes.AUDIO_EXTENSIONS
        // An older m4a (ftyp isom) that a provider reports as video/mp4 or names .mp4.
        assertEquals("m4a", MediaTypes.pickedExtension("", "video/mp4", songs))
        assertEquals("m4a", MediaTypes.pickedExtension("mp4", null, songs))
        // Where videos are wanted an mp4 stays mp4.
        assertEquals("mp4", MediaTypes.pickedExtension("mp4", "video/mp4", MediaTypes.AUDIO_EXTENSIONS + MediaTypes.VIDEO_EXTENSIONS))
        assertEquals("jpg", MediaTypes.pickedExtension("jpeg", "image/jpeg", setOf("png", "jpg")))
    }

    @Test
    fun anUnwantedFileIsRejectedAndAnyFileIsKeptWhenNothingIsAsked() {
        assertNull(MediaTypes.pickedExtension("txt", "text/plain", MediaTypes.AUDIO_EXTENSIONS))
        assertNull(MediaTypes.pickedExtension("", null, MediaTypes.AUDIO_EXTENSIONS))
        assertNull(MediaTypes.pickedExtension("png", "image/png", MediaTypes.VIDEO_EXTENSIONS))
        assertEquals("ttf", MediaTypes.pickedExtension("TTF", null, emptySet()))
        assertEquals("zip", MediaTypes.pickedExtension("", "application/zip", emptySet()))
        assertEquals("bin", MediaTypes.pickedExtension("", null, emptySet()))
    }

    @Test
    fun pickerFiltersShowAudioAndVideoForCleanUpSound() {
        assertEquals(listOf("audio/*"), MediaTypes.pickerFilters(MediaTypes.AUDIO_EXTENSIONS))
        assertEquals(listOf("video/*"), MediaTypes.pickerFilters(MediaTypes.VIDEO_EXTENSIONS))
        assertEquals(listOf("audio/*", "video/*"), MediaTypes.pickerFilters(MediaTypes.AUDIO_EXTENSIONS + MediaTypes.VIDEO_EXTENSIONS))
        assertEquals(listOf("video/*", "image/*"), MediaTypes.pickerFilters(setOf("mp4", "mov", "png", "jpg")))
        assertEquals(listOf("*/*"), MediaTypes.pickerFilters(setOf("srt")))
        assertEquals(listOf("*/*"), MediaTypes.pickerFilters(setOf("zip")))
        assertEquals(listOf("*/*"), MediaTypes.pickerFilters(emptySet()))
    }
}

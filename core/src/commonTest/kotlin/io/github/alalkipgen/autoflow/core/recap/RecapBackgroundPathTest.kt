package io.github.alalkipgen.autoflow.core.recap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A background picture an older version saved as a full path into the project's `library/` reads as `library/<name>`. */
class RecapBackgroundPathTest {
    private val here = setOf("library/sky.png")
    private fun fix(path: String?) = RecapVisuals.projectRelativeBackground(path) { it in here }

    @Test fun fullPathsIntoTheLibraryBecomeProjectRelative() {
        assertEquals("library/sky.png", fix("/home/me/Movies/R.autoflow/library/sky.png"))
        assertEquals("library/sky.png", fix("C:\\Users\\me\\R.autoflow\\library\\sky.png"))
        assertEquals("library/sky.png", fix("/storage/emulated/0/AutoFlow/Old.autoflow/library/sky.png"))
    }

    @Test fun otherPathsAreLeftAlone() {
        assertNull(fix(null))
        assertNull(fix("library/sky.png"))
        assertNull(fix("/home/me/Pictures/sky.png"))
        assertNull(fix("/home/me/R.autoflow/library/gone.png"))
        assertNull(fix("/home/me/R.autoflow/library/"))
        assertNull(fix("/library/.."))
    }
}

package io.github.alalkipgen.autoflow.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

/** The path box names the folder without its trailing separator and shows its parent from the same text. */
class PathPartsTest {
    @Test fun aTrailingSeparatorIsNotPartOfTheName() {
        assertEquals("Clip.autoflow" to "/home/u/Movies/", pathParts("/home/u/Movies/Clip.autoflow/"))
        assertEquals("Clip.autoflow" to "C:\\Users\\u\\", pathParts("C:\\Users\\u\\Clip.autoflow\\"))
        assertEquals("Clip.autoflow" to "/home/u/Movies/", pathParts("/home/u/Movies/Clip.autoflow"))
        assertEquals("Clip.autoflow" to null, pathParts("Clip.autoflow"))
        assertEquals("/" to null, pathParts("/"))
    }
}

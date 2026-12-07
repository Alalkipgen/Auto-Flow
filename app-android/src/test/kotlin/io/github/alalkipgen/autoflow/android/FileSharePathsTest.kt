package io.github.alalkipgen.autoflow.android

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/** The share provider covers both places AndroidModule may put projects, so an export can be shared from either. */
class FileSharePathsTest {
    @Test fun bothProjectFoldersAreShared() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/file_paths.xml"))
        val nodes = doc.documentElement.childNodes
        val paths = (0 until nodes.length).map { nodes.item(it) }.filter { it.nodeType == org.w3c.dom.Node.ELEMENT_NODE }
            .map { it.nodeName to it.attributes.getNamedItem("path").nodeValue }.toSet()
        assertEquals(setOf("external-files-path" to "projects/", "files-path" to "projects/"), paths)
    }
}

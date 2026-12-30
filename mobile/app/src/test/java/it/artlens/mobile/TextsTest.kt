package it.artlens.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** A missing translation appears in English, a wrong placeholder closes the app. */
class TextsTest {

    @Test
    fun `every text is in both languages, with the same placeholders`() {
        val english = texts("values").filterValues { it.getAttribute("translatable") != "false" }
        assertEquals(english.placeholders(), texts("values-it").placeholders())
    }

    private fun Map<String, Element>.placeholders() = mapValues { (_, text) ->
        Regex("%\\d\\$[sd]").findAll(text.textContent).map { it.value }.toSortedSet()
    }.toSortedMap()

    private fun texts(folder: String): Map<String, Element> {
        val file = File("src/main/res/$folder/strings.xml")
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
        return List(nodes.length) { nodes.item(it) as Element }.associateBy { it.getAttribute("name") }
    }
}

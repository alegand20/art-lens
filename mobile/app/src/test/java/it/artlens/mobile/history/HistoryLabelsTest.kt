package it.artlens.mobile.history

import it.artlens.mobile.R
import it.artlens.mobile.isWebPage
import it.artlens.mobile.network.contractJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HistoryLabelsTest {
    private val photo = example("history_entry").copy(mode = "on_site", status = "recognized")

    @Test
    fun `every type of the contract has its name and a new one is other`() {
        val types = listOf("monument", "statue", "fountain", "painting", "building", "other")
        assertEquals(types.size, types.map(::typeLabel).toSet().size)
        assertEquals(R.string.type_other, typeLabel("mosaic"))
    }

    @Test
    fun `who found the artwork, or only answered`() {
        val labels = listOf("mobile", "edge", "cloud").flatMap { listOf(foundLabel(photo.copy(resolvedBy = it)), answeredByLabel(it)) }
        assertEquals(6, labels.toSet().size)
        assertEquals(R.string.result_not_confirmed, foundLabel(photo.copy(status = "uncertain")))
    }

    @Test
    fun `an artwork marked by hand was seen by the user, not found by the phone`() {
        val marked = example("history_entry_itinerary")
        assertEquals("mobile", marked.resolvedBy)
        assertEquals(R.string.history_seen, foundLabel(marked))
        assertEquals(R.string.history_marked, whereLabel(marked))
        assertEquals(R.string.history_marked_away, whereLabel(marked.copy(mode = "image_only")))
        assertEquals("an origin of a future version", R.string.history_found_by_phone, foundLabel(marked.copy(origin = "audio")))
    }

    @Test
    fun `a photo says where it was taken only when it was not live`() {
        assertEquals(null, whereLabel(photo))
        assertEquals(R.string.history_not_live, whereLabel(photo.copy(mode = "image_only")))
    }

    @Test
    fun `only web pages can be opened`() {
        assertTrue(isWebPage("https://commons.wikimedia.org/wiki/File:Colosseo_2020.jpg"))
        listOf("", "tel:123", "javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/x", "not an address")
            .forEach { assertFalse(it, isWebPage(it)) }
    }

    private fun example(name: String) =
        contractJson.decodeFromString<HistoryEntryDto>(File("../../contracts/fixtures/$name.json").readText())
}

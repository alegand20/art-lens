package it.artlens.mobile.history

import it.artlens.mobile.R
import it.artlens.mobile.isWebPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryLabelsTest {
    @Test
    fun `every type of the contract has its name and a new one is other`() {
        val types = listOf("monument", "statue", "fountain", "painting", "building", "other")
        assertEquals(types.size, types.map(::typeLabel).toSet().size)
        assertEquals(R.string.type_other, typeLabel("mosaic"))
    }

    @Test
    fun `who found the artwork, or only answered`() {
        val labels = listOf("mobile", "edge", "cloud").flatMap { listOf(foundByLabel(it), answeredByLabel(it)) }
        assertEquals(6, labels.toSet().size)
    }

    @Test
    fun `only web pages can be opened`() {
        assertTrue(isWebPage("https://commons.wikimedia.org/wiki/File:Colosseo_2020.jpg"))
        listOf("", "tel:123", "javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/x", "not an address")
            .forEach { assertFalse(it, isWebPage(it)) }
    }
}

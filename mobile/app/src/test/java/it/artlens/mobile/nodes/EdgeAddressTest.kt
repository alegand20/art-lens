package it.artlens.mobile.nodes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EdgeAddressTest {
    @Test
    fun `an address is accepted as people write it`() {
        listOf(
            "https://edge.example.org",
            " https://edge.example.org/ ",
            "edge.example.org",
            "https://edge.example.org/v1/health",
            "https://user:secret@edge.example.org/?a=b#c",
        ).forEach { assertEquals(it, "https://edge.example.org/", parseEdgeAddress(it)?.toString()) }
        assertEquals("https://edge.example.org:8443/", parseEdgeAddress("edge.example.org:8443")?.toString())
    }

    @Test
    fun `plain http is only for this phone`() {
        assertEquals("http://localhost:8001/", parseEdgeAddress("http://localhost:8001")?.toString())
        assertNull(parseEdgeAddress("http://edge.example.org"))
        assertNull(parseEdgeAddress("http://192.168.1.10:8000"))
    }

    @Test
    fun `what is not an address is refused`() {
        listOf("", "  ", "https://", "the edge of rome", "ftp://edge.example.org").forEach { assertNull(it, parseEdgeAddress(it)) }
    }
}

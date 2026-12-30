package it.artlens.mobile.map

import it.artlens.mobile.catalog.PointDto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class DirectionsTest {
    private val language = Locale.getDefault()

    @After
    fun restoreLanguage() = Locale.setDefault(language)

    @Test
    fun `the map app receives the place and the name, also on an Italian phone`() {
        Locale.setDefault(Locale.ITALY)
        val place = PointDto(lat = 41.8902, lon = 12.4922)
        assertEquals("geo:41.890200,12.492200?q=41.890200,12.492200(Colosseo)", directionsAddress(place, "Colosseo"))
    }

    @Test
    fun `the name cannot change the address`() {
        val address = directionsAddress(PointDto(-1.5, 0.0), "Mosè (Roma) & altri + 1")
        assertEquals("geo:-1.500000,0.000000?q=-1.500000,0.000000(Mos%C3%A8%20%28Roma%29%20%26%20altri%20%2B%201)", address)
    }
}

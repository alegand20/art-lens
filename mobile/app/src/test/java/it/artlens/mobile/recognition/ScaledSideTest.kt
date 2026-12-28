package it.artlens.mobile.recognition

import org.junit.Assert.assertEquals
import org.junit.Test

/** The same cases are checked by the edge: a different size changes the vector. */
class ScaledSideTest {

    @Test
    fun `halves go up, also the ones lost by dividing first`() {
        assertEquals(32, scaledSide(45, longest = 320, target = 224))
        assertEquals(193, scaledSide(1650, longest = 1920, target = 224))
    }

    @Test
    fun `common photos and extreme shapes`() {
        assertEquals(168, scaledSide(1440, longest = 1920, target = 224))
        assertEquals(224, scaledSide(4000, longest = 4000, target = 224))
        assertEquals(1, scaledSide(1, longest = 4000, target = 224))
    }
}

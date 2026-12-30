package it.artlens.mobile.nearby

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.testtools.TestPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the first screen says and when the catalogue can be changed. */
class NearbyStateTest {
    private val here = NearbyState(loaded = true, testPlace = TestPlace.PANTHEON, artworks = emptyList())
    private val artwork = NearbyArtwork(
        ArtworkDto("a", "A", null, "monument", null, "verified", emptyList(), null, null, 1, emptyList()), 50.0, 0.0, side = null,
    )

    @Test
    fun `without a position nothing else matters`() {
        assertEquals(NearbyNotice.NO_POSITION, NearbyState(loaded = true, problem = ApiException.NoNode()).notice)
    }

    @Test
    fun `no artworks is said only when the catalogue of this area arrived`() {
        assertEquals("not read yet", NearbyNotice.LOADING, here.copy(artworks = null).notice)
        assertEquals(NearbyNotice.LOADING, here.copy(downloading = true).notice)
        assertEquals(NearbyNotice.NOT_DOWNLOADED, here.copy(problem = ApiException.NoNode()).notice)
        assertEquals("also while it tries again", NearbyNotice.NOT_DOWNLOADED, here.copy(problem = ApiException.NoNode(), downloading = true).notice)
        assertEquals(NearbyNotice.NOTHING_HERE, here.notice)
    }

    @Test
    fun `the saved artworks are shown, saying that they are saved`() {
        val found = here.copy(artworks = listOf(artwork))
        assertNull(found.notice)
        assertNull(found.copy(downloading = true).notice)
        assertEquals(NearbyNotice.SAVED_LIST, found.copy(problem = ApiException.NoNode()).notice)
    }

    @Test
    fun `one download at a time and never during an analysis`() {
        assertTrue(here.canChangeCatalog(analyzing = false))
        assertFalse(here.canChangeCatalog(analyzing = true))
        assertFalse(here.copy(downloading = true).canChangeCatalog(analyzing = false))
        assertFalse(NearbyState().canChangeCatalog(analyzing = false))
    }
}

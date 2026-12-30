package it.artlens.mobile.photo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoUiStateTest {

    /** The catalogue is not here on purpose: a download, also a slow one, never stops the photos. */
    @Test
    fun `photos need only the model and one analysis at a time`() {
        assertTrue(PhotoUiState(ready = true).canTakePhotos)
        assertFalse(PhotoUiState().canTakePhotos)
        assertFalse(PhotoUiState(ready = true, analyzing = true).canTakePhotos)
    }
}

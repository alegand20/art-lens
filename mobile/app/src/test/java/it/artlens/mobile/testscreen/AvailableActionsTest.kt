package it.artlens.mobile.testscreen

import org.junit.Assert.assertEquals
import org.junit.Test

class AvailableActionsTest {

    @Test
    fun `a download does not stop the photos`() {
        assertEquals(listOf(true, false), RecognitionTestUiState(ready = true, downloading = true).actions())
    }

    @Test
    fun `nothing is available without the model or during an analysis`() {
        assertEquals(listOf(false, false), RecognitionTestUiState().actions())
        assertEquals(listOf(false, false), RecognitionTestUiState(ready = true, analyzing = true).actions())
        assertEquals(listOf(true, true), RecognitionTestUiState(ready = true).actions())
    }

    private fun RecognitionTestUiState.actions() = listOf(canTakePhotos, canChangeCatalog)
}

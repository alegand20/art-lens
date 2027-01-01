package it.artlens.mobile

import it.artlens.mobile.Screen.ARTWORK
import it.artlens.mobile.Screen.CAMERA
import it.artlens.mobile.Screen.HISTORY
import it.artlens.mobile.Screen.ITINERARIES
import it.artlens.mobile.Screen.ITINERARY
import it.artlens.mobile.Screen.MAP
import it.artlens.mobile.Screen.PROFILE
import it.artlens.mobile.Screen.RESULT
import it.artlens.mobile.Screen.TEST_TOOLS
import it.artlens.mobile.Screen.VISIT
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreensTest {

    @Test
    fun `back closes one screen at a time, down to the first one`() {
        val tools = FIRST_SCREEN.open(PROFILE).open(TEST_TOOLS)
        assertEquals(listOf(MAP, PROFILE), tools.back())
        assertEquals(FIRST_SCREEN, tools.back().back())
        assertEquals(FIRST_SCREEN, FIRST_SCREEN.back())
    }

    @Test
    fun `the buttons below close whatever was open`() {
        assertEquals(listOf(MAP, HISTORY), openTab(HISTORY))
        assertEquals(FIRST_SCREEN, openTab(MAP))
    }

    @Test
    fun `after a photo back does not open the camera again`() {
        val fromHistory = openTab(HISTORY).open(CAMERA)
        assertEquals(listOf(MAP, HISTORY, RESULT), fromHistory.photoTaken())
        val again = fromHistory.photoTaken().open(CAMERA)
        assertEquals("closing the camera shows the old photo", listOf(MAP, HISTORY, RESULT), again.back())
        assertEquals("one result only", listOf(MAP, HISTORY, RESULT), again.photoTaken())
    }

    @Test
    fun `an artwork is over the screen where it was opened`() {
        assertEquals(openTab(HISTORY), openTab(HISTORY).open(ARTWORK).back())
        val photographed = FIRST_SCREEN.open(ARTWORK).open(CAMERA).photoTaken()
        assertEquals("the photo was taken from the artwork", listOf(MAP, ARTWORK), photographed.back())
        assertEquals("another artwork takes the place of the first", listOf(MAP, ARTWORK), photographed.open(ARTWORK))
    }

    @Test
    fun `after the start of an itinerary back goes to the list`() {
        val started = openTab(ITINERARIES).open(ITINERARY).visitStarted()
        assertEquals(listOf(MAP, ITINERARIES, VISIT), started)
        assertEquals("a photo of a stop goes back to the stops", started, started.open(CAMERA).photoTaken().back())
    }

    @Test
    fun `a screen is never open twice`() = assertEquals(listOf(MAP, RESULT), listOf(MAP, RESULT, CAMERA).open(RESULT))
}

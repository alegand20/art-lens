package it.artlens.mobile

import it.artlens.mobile.Screen.CAMERA
import it.artlens.mobile.Screen.HISTORY
import it.artlens.mobile.Screen.NEARBY
import it.artlens.mobile.Screen.PROFILE
import it.artlens.mobile.Screen.RESULT
import it.artlens.mobile.Screen.TEST_TOOLS
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreensTest {

    @Test
    fun `back closes one screen at a time, down to the first one`() {
        val tools = FIRST_SCREEN.open(PROFILE).open(TEST_TOOLS)
        assertEquals(listOf(NEARBY, PROFILE), tools.back())
        assertEquals(FIRST_SCREEN, tools.back().back())
        assertEquals(FIRST_SCREEN, FIRST_SCREEN.back())
    }

    @Test
    fun `the buttons below close whatever was open`() {
        assertEquals(listOf(NEARBY, HISTORY), openTab(HISTORY))
        assertEquals(FIRST_SCREEN, openTab(NEARBY))
    }

    @Test
    fun `after a photo back does not open the camera again`() {
        val fromHistory = openTab(HISTORY).open(CAMERA)
        assertEquals(listOf(NEARBY, HISTORY, RESULT), fromHistory.photoTaken())
        val again = fromHistory.photoTaken().open(CAMERA)
        assertEquals("closing the camera shows the old photo", listOf(NEARBY, HISTORY, RESULT), again.back())
        assertEquals("one result only", listOf(NEARBY, HISTORY, RESULT), again.photoTaken())
    }

    @Test
    fun `a screen is never open twice`() = assertEquals(listOf(NEARBY, RESULT), listOf(NEARBY, RESULT, CAMERA).open(RESULT))
}

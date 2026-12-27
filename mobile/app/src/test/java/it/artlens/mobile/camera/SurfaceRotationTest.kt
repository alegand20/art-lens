package it.artlens.mobile.camera

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class SurfaceRotationTest {

    @Test
    fun `the phone turned clockwise needs the opposite rotation of the surface`() {
        assertEquals(Surface.ROTATION_270, surfaceRotation(90, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_180, surfaceRotation(180, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_90, surfaceRotation(270, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_0, surfaceRotation(359, Surface.ROTATION_90))
    }

    @Test
    fun `near 45 degrees the rotation in use stays`() {
        listOf(44, 46, 60, 300, 314, 316).forEach {
            assertEquals(Surface.ROTATION_0, surfaceRotation(it, Surface.ROTATION_0))
        }
        listOf(44, 46, 30, 150).forEach {
            assertEquals(Surface.ROTATION_270, surfaceRotation(it, Surface.ROTATION_270))
        }
        assertEquals(Surface.ROTATION_270, surfaceRotation(61, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_90, surfaceRotation(299, Surface.ROTATION_0))
    }
}

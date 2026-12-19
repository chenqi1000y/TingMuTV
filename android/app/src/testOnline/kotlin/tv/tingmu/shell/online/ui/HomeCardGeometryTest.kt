package tv.tingmu.shell.online.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardGeometryTest {
    private val g = HomeCardGeometry

    @Test fun limitsFollowTheHandoffAt720pAndScaleUniformlyAt1080p() {
        val right = g.LEFT + g.WIDTH + g.GAP
        val lastEdge = right + g.WIDTH
        assertEquals(651, right)
        assertEquals(g.LEFT, g.SCREEN_WIDTH - lastEdge)
        assertEquals(619, g.TOP + g.HEIGHT)
        assertEquals(1920f, g.SCREEN_WIDTH * 1.5f, 0f)
        assertEquals(1080f, g.SCREEN_HEIGHT * 1.5f, 0f)
        assertEquals(1.63f, g.WIDTH.toFloat() / g.HEIGHT, .01f)
        assertEquals(.70f, g.ART_HEIGHT.toFloat() / g.HEIGHT, .005f)
    }

    @Test fun focusHaloAndPillDoNotReserveInputSpace() {
        assertTrue(g.FOCUS_STROKE < g.FOCUS_HALO_OUTSET)
        assertTrue(g.FOCUS_HALO_OUTSET < g.LEFT)
        assertTrue(g.FOCUS_HALO_OUTSET * 2 < g.GAP)
        assertEquals(131, g.PILL_WIDTH)
        assertEquals(53, g.PILL_HEIGHT)
    }
}

package tv.tingmu.shell.ui

import org.junit.Assert.*
import org.junit.Test

class TvGuideTest {
    @Test fun cardsFitSafeAreaExactlyAtBothSizes() {
        for ((w, h) in listOf(1280f to 720f, 1920f to 1080f)) {
            val s = TvGuide.scale(w, h)
            assertEquals(w, (TvGuide.SIDE * 2 + TvGuide.CARD_WIDTH * 2 + TvGuide.GAP) * s, .01f)
            assertTrue((TvGuide.CARD_Y + TvGuide.CARD_HEIGHT) * s < TvGuide.FOOTER_Y * s)
            assertTrue(TvGuide.LOGIN_REGION * s >= 420)
        }
    }
    @Test fun choiceOutlineAndItsGapScaleToBothResolutions() {
        assertEquals(5f, TvGuide.RING * TvGuide.scale(1920f, 1080f), .01f)
        assertEquals(10f / 3, TvGuide.RING * TvGuide.scale(1280f, 720f), .01f)
        assertTrue(TvGuide.RING < TvGuide.CHOICE_INSET)
        assertTrue(TvGuide.CHOICE_INSET < TvGuide.CHOICE_RADIUS)
    }
    @Test fun letterboxesAndHandlesNoSpace() {
        assertEquals(.5f, TvGuide.scale(1200f, 540f), 0f)
        assertEquals(.5f, TvGuide.scale(960f, 800f), 0f)
        for (bad in listOf(-1f, 0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, TvGuide.scale(bad, 1080f), 0f)
            assertEquals(0f, TvGuide.scale(1920f, bad), 0f)
        }
    }
    @Test fun aHundredCyclesKeepTheSettingsReturnTarget() {
        var card = Spot.Left
        repeat(100) {
            val other = if (card == Spot.Left) Spot.Right else Spot.Left
            val move = if (card == Spot.Left) Direction.Right else Direction.Left
            assertEquals(other, target(card, move, card))
            card = other
            assertEquals(Spot.Settings, target(card, Direction.Up, card))
            assertEquals(card, target(Spot.Settings, Direction.Down, card))
        }
    }
    @Test fun noExtraTargetsOrHorizontalWrap() {
        assertNull(target(Spot.Left, Direction.Left, Spot.Left))
        assertNull(target(Spot.Right, Direction.Right, Spot.Right))
        assertNull(target(Spot.Left, Direction.Down, Spot.Left))
        assertNull(target(Spot.Settings, Direction.Left, Spot.Right))
        assertNull(target(Spot.Settings, Direction.Right, Spot.Right))
        assertNull(target(Spot.Settings, Direction.Up, Spot.Right))
    }
}

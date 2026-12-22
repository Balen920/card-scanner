package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlinkerTest {
    private val blinker = Blinker()
    private var time = 5_000L
    private var litFor = 0

    /** Plays pictures at 30 a second and counts those that are taken in other light. */
    private fun play(ms: Int, resting: Long?): Int = (0 until ms / 33).count {
        val card = blinker.onPicture(time, resting)
        if (blinker.card != null) litFor += 33
        time += 33
        card != null
    }

    @Test fun `blinks for a card that was asked about, once it is left lying`() {
        blinker.ask(3)
        assertEquals(0, play(500, null))
        assertNull(blinker.card)
        assertTrue(play(1000, 3) in 3..6)
        assertNull(blinker.card)
        assertTrue("on for $litFor ms", litFor in 300..650)
    }

    @Test fun `stops as soon as it has seen enough`() {
        blinker.ask(3)
        assertTrue((1..60).any { time += 33; blinker.onPicture(time, 3) != null })
        blinker.enough(3)
        time += 33
        assertEquals(null, blinker.onPicture(time, 3))
        assertNull(blinker.card)
    }

    @Test fun `stops when somebody reaches for the next card`() {
        blinker.ask(3)
        play(200, 3)
        assertEquals(3L, blinker.card)
        play(33, null)
        assertNull(blinker.card)
        assertEquals("and doesn't start again", 0, play(1000, 3))
    }

    @Test fun `blinks only once for a card`() {
        blinker.ask(3); play(1000, 3)
        blinker.ask(3)
        assertEquals(0, play(1000, 3))
        blinker.ask(4)
        assertTrue(play(1000, 4) >= 3)
    }

    @Test fun `not for a card that is gone, and never without being asked`() {
        assertEquals(0, play(1000, 2))
        blinker.ask(3)
        assertEquals(0, play(1000, 4))
        assertEquals(0, litFor)
    }
}

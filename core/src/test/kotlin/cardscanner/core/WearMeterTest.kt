package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearMeterTest {
    private fun measure(photo: TestCard.Photo): Wear? = CardFrame.find(photo.picture, photo.outline)?.let { WearMeter.measure(photo.picture, it) }

    private fun assertFresh(photo: TestCard.Photo, what: String) {
        val wear = measure(photo)
        assertNotNull("$what: not measured", wear)
        assertEquals("$what: stretches ${wear!!.stretches}, spots ${wear.spots}", 0, wear.points)
    }

    @Test
    fun `a fresh card shows no wear, whatever its border`() {
        for ((name, border) in listOf("black" to TestCard.BLACK, "yellow" to TestCard.YELLOW, "silver" to TestCard.SILVER)) {
            assertFresh(TestCard(border).photograph(), name)
            assertFresh(TestCard(border).photograph(dx = 1.5f, dy = -1f, turn = 2f, tilt = 0.02f, noise = 5f, seed = 2), "$name, tilted")
        }
        assertFresh(TestCard(table = TestCard.DARK_MAT).photograph(turn = -1f), "black on a dark mat")
        assertFresh(TestCard(TestCard.WHITE, TestCard.DARK_MAT).photograph(turn = 1f), "white on a dark mat")
    }

    @Test
    fun `other corners and softer pictures aren't wear`() {
        for (corner in listOf(2.5f, 3f, 3.4f)) assertFresh(TestCard(corner = corner).photograph(), "corners of $corner mm")
        assertFresh(TestCard().photograph(blur = 1.8f, noise = 5f), "soft")
    }

    @Test
    fun `uneven light isn't wear`() {
        val card = TestCard(TestCard.YELLOW)
        card.scene.light { tone, x, y -> Tone(tone.light * (0.7f + 0.005f * x + 0.002f * y) + if (y < 20) 20 - y else 0f, tone.blue, tone.red) }
        assertFresh(card.photograph(), "light from the right, sheen at the top")
    }

    @Test
    fun `a corner that is bent isn't worn`() {
        assertFresh(TestCard(TestCard.YELLOW, Tone(150f)).photograph(bent = 0.8f), "bent corner")
    }

    @Test
    fun `a nick counts once`() {
        for (table in listOf(TestCard.PAPER, TestCard.DARK_MAT)) {
            val wear = measure(TestCard(table = table).chip(0f, 40f, 0.45f).photograph(turn = 1f))!!
            assertEquals(1, wear.stretches.size)
            assertEquals(0.9f, wear.stretches.single(), 0.5f)
            assertEquals(Condition.NM, wear.condition)
        }
    }

    @Test
    fun `four nicks apart from each other are too many for near mint`() {
        val card = TestCard(TestCard.YELLOW).chip(0f, 20f, 0.4f).chip(63f, 30f, 0.4f).chip(63f, 60f, 0.4f).chip(30f, 88f, 0.4f)
        val wear = measure(card.photograph(dx = 1f))!!
        assertEquals("${wear.stretches}", 4, wear.stretches.size)
        assertEquals(Condition.LP, wear.condition)
    }

    @Test
    fun `nicks close together are one stretch`() {
        val card = TestCard()
        for (y in listOf(20f, 24f, 28f, 32f, 36f, 40f, 44f)) card.chip(0f, y, 0.4f)
        val wear = measure(card.photograph())!!
        assertEquals(1, wear.stretches.size)
        assertEquals(24.8f, wear.stretches.single(), 1.5f)
        assertEquals(Condition.LP, wear.condition)
    }

    @Test
    fun `worn along half a side`() {
        val wear = measure(TestCard().wornLeft(20f, 55f, 0.3f).photograph(turn = -1f))!!
        assertEquals(35f, wear.stretches.sum(), 2.5f)
        assertTrue(wear.spots.isEmpty())
        assertEquals(Condition.LP, wear.condition)
    }

    @Test
    fun `a stretch goes round the corner`() {
        val card = TestCard()
        for (y in 0 until 12) card.chip(0f, 88 - 4 - 4f * y, 0.45f)
        for (x in 0 until 9) card.chip(4 + 4f * x, 88f, 0.45f)
        card.chip(0.9f, 87.1f, 0.5f)
        val wear = measure(card.photograph())!!
        assertEquals("${wear.stretches}", 1, wear.stretches.size)
        assertEquals(84f, wear.stretches.single(), 6f)
        assertEquals(Condition.MP, wear.condition)
    }

    @Test
    fun `deeper wear is measured by its area`() {
        val wear = measure(TestCard().chip(0f, 50f, 1.1f).photograph())!!
        assertEquals(1, wear.spots.size)
        assertEquals(1.9f, wear.spots.single(), 0.4f) // half a circle
        assertEquals(Condition.LP, wear.condition)
        // Rounded off and white: a worn corner.
        val corner = measure(TestCard().chip(0.6f, 0.6f, 1.6f).photograph())!!
        assertEquals(1, corner.spots.size)
        assertTrue(corner.condition >= Condition.LP)
    }

    @Test
    fun `no answer when the border can't be judged`() {
        assertNull("no border", measure(TestCard(borderWidth = 0f).photograph()))
        assertNull("out of focus", measure(TestCard().photograph(blur = 6f)))
        val alike = TestCard(TestCard.SILVER, Tone(172f, 129f, 127f)).photograph()
        assertNull("table like the border", WearMeter.measure(alike.picture, CardFrame(alike.corners.flatMap { listOf(it.first, it.second) }.toFloatArray())))
    }

    @Test
    fun `no answer when the frame isn't the card's edge`() {
        val photo = TestCard().photograph()
        val u = photo.scale
        val inner = photo.corners.zip(listOf(3f to 3f, -3f to 3f, -3f to -3f, 3f to -3f)).flatMap { (at, by) -> listOf(at.first + by.first * u, at.second + by.second * u) }
        val halfInner = floatArrayOf(inner[0], photo.corners[0].second, photo.corners[1].first, photo.corners[1].second, photo.corners[2].first, photo.corners[2].second, inner[6], photo.corners[3].second)
        assertNull(WearMeter.measure(photo.picture, CardFrame(halfInner)))
    }
}

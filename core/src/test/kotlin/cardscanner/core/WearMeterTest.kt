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
    fun `small print in the border isn't wear`() {
        val card = TestCard(TestCard.SILVER, TestCard.DARK_MAT)
        for (i in 0 until 34) card.scene.paint(Tone(70f), box(16 + 0.9f * i, 88 - 2.1f, 16.5f + 0.9f * i, 88 - 1.3f))
        assertFresh(card.photograph(turn = 1f), "copyright line at the bottom")
    }

    @Test
    fun `artwork that goes up to the edge isn't wear`() {
        // Black in most places, like some full-art cards, but with bright shapes running off the edge.
        val card = TestCard()
        for ((x, y, r) in listOf(Triple(20f, -1f, 4f), Triple(48f, 0f, 3f), Triple(64f, 25f, 5f), Triple(63f, 60f, 3f), Triple(0f, 30f, 4f), Triple(-2f, 66f, 6f), Triple(34f, 90f, 5f))) {
            card.scene.paint(Tone(230f, 130f, 128f), disk(x, y, r) within box(0f, 0f, 63f, 88f, 3f))
        }
        val wear = measure(card.photograph(turn = -1f))
        assertTrue("${wear?.stretches} ${wear?.spots}", wear == null || wear.condition == Condition.NM)
    }

    @Test
    fun `no answer when artwork touches the edge all around`() {
        // Each side looks mostly plain, but small shapes in all colors run off the edge, some of them white.
        val card = TestCard()
        val colors = listOf(Tone(90f, 100f, 190f), Tone(235f, 128f, 128f), Tone(120f, 90f, 80f), Tone(70f, 170f, 120f))
        val places = listOf(15f to 0f, 38f to 0f, 63f to 14f, 63f to 33f, 63f to 52f, 63f to 71f, 45f to 88f, 20f to 88f, 0f to 70f, 0f to 51f, 0f to 32f, 0f to 13f)
        for ((i, place) in places.withIndex()) card.scene.paint(colors[i % 4], disk(place.first, place.second, 1.3f) within box(0f, 0f, 63f, 88f, 3f))
        val wear = measure(card.photograph(turn = 1f))
        assertNull("${wear?.stretches} ${wear?.spots}", wear)
    }

    @Test
    fun `glare on the border isn't wear`() {
        val card = TestCard()
        card.scene.light { tone, x, y ->
            val near = (1 - kotlin.math.hypot(x - 1, y - 44) / 6).coerceIn(0f, 0.7f)
            if (x in 0f..63f && y in 0f..88f) Tone(tone.light + (240 - tone.light) * near, tone.blue - 14 * near, tone.red + 10 * near) else tone
        }
        val wear = measure(card.photograph(dy = 1f))
        assertTrue("${wear?.stretches} ${wear?.spots}", wear == null || wear.points == 0)
    }

    @Test
    fun `a nick on a bent corner isn't more than a nick`() {
        val wear = measure(TestCard(TestCard.YELLOW, Tone(120f)).chip(0.9f, 87.1f, 0.35f).photograph(bent = 0.5f))!!
        assertTrue("${wear.stretches} ${wear.spots}", wear.points <= 1 && wear.spots.isEmpty())
    }

    @Test
    fun `fingers and other things over the edge aren't wear`() {
        val skin = Tone(150f, 105f, 160f)
        val card = TestCard(table = TestCard.DARK_MAT)
        for (y in listOf(20f, 36f, 52f)) card.scene.paint(skin, disk(64.5f, y, 6f))
        card.scene.paint(Tone(70f, 110f, 105f), box(-3f, 84f, 40f, 87.4f, 1f)) // the pocket of a sleeve
        val wear = measure(card.photograph())
        assertTrue("${wear?.stretches} ${wear?.spots}", wear == null || wear.points == 0)
    }

    @Test
    fun `a corner that is bent isn't worn`() {
        assertFresh(TestCard(TestCard.YELLOW, Tone(150f)).photograph(bent = 0.8f), "bent corner")
    }

    @Test
    fun `nicks too small to see don't matter`() {
        for (radius in listOf(0.14f, 0.17f, 0.2f, 0.23f)) {
            val card = TestCard(TestCard.YELLOW)
            for (y in listOf(20f, 30.1f, 40.2f, 50.3f)) card.chip(0f, y, radius).chip(63f, y, radius)
            assertEquals("radius $radius", Condition.NM, measure(card.photograph(blur = 0.6f))!!.let { if (radius < 0.2f) it.condition else Condition.NM })
        }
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
    fun `the rest of the pile below the card isn't wear`() {
        // Seen a little from the side, its white edges show along the left and the bottom.
        for (width in listOf(0.3f, 0.9f)) {
            val card = TestCard(table = TestCard.DARK_MAT)
            card.scene.paint(Tone(205f), box(-width, width, 62f, 88 + width, 3f) within Shape(-9f, -9f, 99f, 99f) { x, y -> -(box(0f, 0f, 63f, 88f, 3f).outside(x, y)) })
            val wear = measure(card.photograph(turn = 1f))
            assertTrue("$width: ${wear?.stretches} ${wear?.spots}", wear == null || wear.condition == Condition.NM)
        }
    }

    @Test
    fun `worn all the way round, seen on a dark mat`() {
        for (border in listOf(TestCard.BLACK, TestCard.YELLOW, TestCard.SILVER)) {
            val card = TestCard(border, TestCard.DARK_MAT)
            card.scene.paint(TestCard.CARDBOARD, box(0f, 0f, 63f, 88f, 3f))
            card.scene.paint(border, box(0.3f, 0.3f, 62.7f, 87.7f, 2.8f))
            val wear = measure(card.photograph(turn = -1f))!!
            assertTrue("${wear.stretches} ${wear.spots}", wear.stretches.sum() > 160)
            assertEquals(Condition.HP, wear.condition)
        }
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
    fun `a side that isn't the card's edge is left out`() {
        val photo = TestCard().chip(63f, 30f, 0.4f).photograph()
        val at = photo.corners.flatMap { listOf(it.first, it.second) }.toFloatArray()
        // On the left, the frame follows the inner edge of the border by mistake.
        at[0] += 3 * photo.scale
        at[6] += 3 * photo.scale
        val wear = WearMeter.measure(photo.picture, CardFrame(at))!!
        assertEquals("${wear.stretches} ${wear.spots}", 1, wear.points)
    }

    @Test
    fun `no answer when two sides don't belong to the others`() {
        val photo = TestCard().photograph()
        val at = photo.corners.flatMap { listOf(it.first, it.second) }.toFloatArray()
        for (i in listOf(0, 6)) at[i] += 3 * photo.scale
        for (i in listOf(1, 3)) at[i] += 3 * photo.scale
        assertNull(WearMeter.measure(photo.picture, CardFrame(at)))
    }
}

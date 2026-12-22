package cardscanner.core

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardFrameTest {
    private val everyCorner = listOf(0f to 0f, 63f to 0f, 63f to 88f, 0f to 88f)

    /** How far the frame that was found is off at the worst corner, in millimeters. */
    private fun off(photo: TestCard.Photo): Float? = CardFrame.find(photo.picture, photo.outline)?.let { frame ->
        everyCorner.zip(photo.corners).maxOf { (corner, real) ->
            hypot(frame.x(corner.first, corner.second) - real.first, frame.y(corner.first, corner.second) - real.second) / photo.scale
        }
    }

    private fun assertFound(photo: TestCard.Photo, what: String) {
        val off = off(photo)
        assertNotNull("$what: not found", off)
        assertTrue("$what: off by $off mm", off!! < 0.4f)
    }

    @Test
    fun `positions on the card follow its corners`() {
        val frame = CardFrame(floatArrayOf(10f, 20f, 136f, 20f, 136f, 196f, 10f, 196f))
        assertEquals(10f, frame.x(0f, 0f), 0.01f)
        assertEquals(20f, frame.y(0f, 0f), 0.01f)
        assertEquals(73f, frame.x(31.5f, 44f), 0.01f)
        assertEquals(108f, frame.y(31.5f, 44f), 0.01f)
        val slanted = CardFrame(floatArrayOf(10f, 20f, 130f, 24f, 140f, 196f, 6f, 190f))
        for ((i, corner) in everyCorner.withIndex()) {
            assertEquals(floatArrayOf(10f, 130f, 140f, 6f)[i], slanted.x(corner.first, corner.second), 0.01f)
            assertEquals(floatArrayOf(20f, 24f, 196f, 190f)[i], slanted.y(corner.first, corner.second), 0.01f)
        }
        for ((across, down) in everyCorner + (20f to 70f)) {
            val x = slanted.x(across, down)
            val y = slanted.y(across, down)
            assertEquals("and back", across, slanted.across(x, y), 0.01f)
            assertEquals("and back", down, slanted.down(x, y), 0.01f)
        }
        with(slanted.bounds) { assertEquals(listOf(6f, 20f, 140f, 196f), listOf(left, top, right, bottom)) }
    }

    @Test
    fun `turned around, a card's top is at the bottom of the picture`() {
        val slanted = CardFrame(floatArrayOf(10f, 20f, 130f, 24f, 140f, 196f, 6f, 190f))
        val turned = slanted.turned()
        for ((across, down) in everyCorner + (20f to 70f)) {
            assertEquals(slanted.x(across, down), turned.x(63 - across, 88 - down), 0.01f)
            assertEquals(slanted.y(across, down), turned.y(63 - across, 88 - down), 0.01f)
        }
        with(turned.bounds) { assertEquals(listOf(6f, 20f, 140f, 196f), listOf(left, top, right, bottom)) }
    }

    @Test
    fun `finds a card that lies exactly right`() = assertFound(TestCard().photograph(), "straight")

    @Test
    fun `finds cards that are shifted, turned, nearer or seen from the side`() {
        for ((name, border) in listOf("black" to TestCard.BLACK, "yellow" to TestCard.YELLOW, "silver" to TestCard.SILVER)) {
            val card = TestCard(border)
            assertFound(card.photograph(dx = 2.5f, dy = -3f), "$name shifted")
            assertFound(card.photograph(turn = 2.5f), "$name turned")
            assertFound(card.photograph(turn = -2f, dx = -1.5f, size = 0.95f), "$name turned and farther")
            assertFound(card.photograph(size = 1.05f, dy = 1f), "$name nearer")
            assertFound(card.photograph(tilt = 0.03f, dx = 1f), "$name from the side")
        }
    }

    @Test
    fun `finds a card in a soft and noisy picture`() = assertFound(TestCard().photograph(dx = 1f, turn = 1f, blur = 2.2f, noise = 8f), "soft")

    @Test
    fun `finds a black card on a dark mat`() = assertFound(TestCard(table = TestCard.DARK_MAT).photograph(dx = -1f, turn = -1f), "dark mat")

    @Test
    fun `finds a card without a border`() = assertFound(TestCard(borderWidth = 0f).photograph(dy = 1f), "borderless")

    @Test
    fun `isn't fooled by the border's inner edge`() {
        for (width in listOf(1.5f, 2f, 2.5f, 3f, 4f)) assertFound(TestCard(TestCard.YELLOW, TestCard.SILVER, borderWidth = width).photograph(dx = 1f), "border $width mm")
    }

    @Test
    fun `finds the upper card of a stack`() {
        // One that sticks out in just the proportions of a card can't be told apart by its shape.
        for (beneath in listOf(2f to 1f, 3f to -1f, -3f to 1f, 0.5f to 3f)) {
            assertFound(TestCard(TestCard.YELLOW, beneath = beneath).photograph(), "yellow, one beneath at $beneath")
        }
    }

    @Test
    fun `a shadow under a bent card isn't its edge`() {
        for ((name, border) in listOf("yellow" to TestCard.YELLOW, "silver" to TestCard.SILVER)) for (shadow in listOf(0.8f, 1.5f)) {
            assertFound(TestCard(border, shadow = shadow).photograph(turn = 1f), "$name, shadow of $shadow mm")
        }
    }

    @Test
    fun `nothing there, nothing found`() {
        val empty = Scene(TestCard.PAPER).photograph(1200, 1600, 15.7f, noise = 5f)
        assertNull(CardFrame.find(empty, Box(105f, 109f, 1094f, 1490f)))
        val card = TestCard()
        assertNull("half outside", off(card.photograph(dx = 25f)))
        assertNull("no edge visible: black on black", off(TestCard(table = TestCard.BLACK, art = false).photograph()))
    }

    private fun softness(photo: TestCard.Photo): Float = CardFrame.find(photo.picture, photo.outline)!!.softness(photo.picture)

    @Test
    fun `says how blurred the edges are, whatever the card looks like`() {
        for ((blur, wide) in listOf(0.7f to 0.7f..1.6f, 1.5f to 1.7f..2.6f, 3f to 3.4f..5f)) {
            val soft = listOf(
                softness(TestCard().photograph(blur = blur)),
                softness(TestCard(TestCard.YELLOW, TestCard.DARK_MAT).photograph(dx = 1f, turn = 2f, blur = blur, noise = 5f)),
                softness(TestCard(borderWidth = 0f).photograph(turn = -1f, blur = blur)),
                softness(TestCard(TestCard.SILVER, shadow = 1.5f).photograph(blur = blur)),
            )
            assertTrue("blurred by $blur: $soft", soft.all { it in wide })
        }
    }

    @Test
    fun `sees blur in one direction, too`() {
        // Moving sideways only smears the left and the right edge.
        val soft = softness(TestCard().photograph(smear = 9f))
        assertTrue("$soft", soft > 3.5f)
    }
}

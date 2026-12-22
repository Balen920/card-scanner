package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExcerptTest {
    private fun frame(photo: TestCard.Photo) = CardFrame(photo.corners.flatMap { listOf(it.first, it.second) }.toFloatArray())

    @Test
    fun `shows the card as it is, and knows where everything was`() {
        for (rotation in listOf(0, 90, 270)) {
            val photo = TestCard(TestCard.YELLOW).photograph(dx = 2f, dy = -3f, turn = 3f, rotation = rotation)
            val frame = frame(photo)
            val excerpt = Excerpt.of(photo.picture, frame)
            assertEquals(excerpt.width * excerpt.height * 3 / 2, excerpt.pixels.size)
            assertTrue("${excerpt.width / photo.scale} mm wide", excerpt.width / photo.scale in 63f..76f)
            assertTrue("${excerpt.height / photo.scale} mm high", excerpt.height / photo.scale in 88f..100f)
            for ((across, down) in listOf(10f to 7f, 55f to 80f, 8f to 84f)) {
                val x = frame.x(across, down)
                val y = frame.y(across, down)
                // The same spot in the excerpt, by its brightness and by the place it gives for text there.
                val top = top(photo, excerpt)
                val left = (0 until 400).first { left ->
                    (0..40).all { photo.picture.light((left + it).toFloat(), 300f).toInt() == excerpt.at(it, 300 - top) }
                }
                val line = excerpt.line("x", Box(x - left - 3, y - top - 3, x - left + 3, y - top + 3), true)!!
                assertEquals(across / 63, (line.left + line.right) / 2, 0.002f)
                assertEquals(down / 88, line.middle, 0.002f)
                assertEquals(true, line.mark)
                // Upside-down text means that the whole card lies that way round.
                val turned = excerpt.line("x", Box(x - left - 3, y - top - 3, x - left + 3, y - top + 3), null, turned = true)!!
                assertEquals(1 - across / 63, (turned.left + turned.right) / 2, 0.002f)
                assertEquals(1 - down / 88, turned.middle, 0.002f)
                assertTrue(turned.turned && turned.left < turned.right && turned.top < turned.bottom)
            }
        }
    }

    @Test
    fun `turns a card around that lies upside down`() {
        val photo = TestCard(TestCard.YELLOW).photograph(dx = 2f, dy = -3f, turn = 3f)
        val upright = Excerpt.of(photo.picture, frame(photo))
        // The same card, if that were its bottom.
        val turned = Excerpt.of(photo.picture, frame(photo).turned())
        assertEquals(upright.width to upright.height, turned.width to turned.height)
        val size = upright.width * upright.height
        assertTrue((0 until size step 97).all { upright.pixels[it] == turned.pixels[size - 1 - it] })
        val box = Box(200f, 150f, 500f, 190f)
        val here = turned.line("x", box, null)!!
        val there = with(upright) { line("x", Box(width - box.right, height - box.bottom, width - box.left, height - box.top), null)!! }
        assertEquals(1 - there.right, here.left, 0.001f)
        assertEquals(1 - there.bottom, here.top, 0.001f)
        assertEquals(1 - there.left, here.right, 0.001f)
        assertEquals(1 - there.top, here.bottom, 0.001f)
        assertTrue(!here.turned)
    }

    private fun Excerpt.at(x: Int, y: Int) = pixels[y * width + x].toInt() and 0xFF

    /** The row of the photo in which the excerpt begins. */
    private fun top(photo: TestCard.Photo, excerpt: Excerpt): Int = (0 until 400).first { top ->
        (0 until 400).any { left ->
            (0 until 120 step 7).all { photo.picture.light((left + it).toFloat(), (top + it).toFloat()).toInt() == excerpt.at(it, it) }
        }
    }

    @Test
    fun `stays inside the picture`() {
        val photo = TestCard().photograph()
        val whole = Excerpt.of(photo.picture, CardFrame.of(Box(-20f, -20f, photo.picture.width + 20f, photo.picture.height + 20f)))
        assertEquals(photo.picture.width to photo.picture.height, whole.width to whole.height)
    }
}

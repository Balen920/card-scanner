package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloseUpTest {
    private fun frame(photo: TestCard.Photo) = CardFrame(photo.corners.flatMap { listOf(it.first, it.second) }.toFloatArray())

    /** Where dark ink stands in a part of an enlargement, in pixels. */
    private fun CloseUp.ink(rows: IntRange, columns: IntRange): List<Int>? {
        val dark = rows.flatMap { y -> columns.filter { x -> (pixels[y * width + x].toInt() and 0xFF) < 90 }.map { it to y } }
        return if (dark.isEmpty()) null else listOf(dark.minOf { it.first }, dark.minOf { it.second }, dark.maxOf { it.first }, dark.maxOf { it.second })
    }

    // The test card's title is a dark bar from 8 to 34 mm across and 6 to 8.6 mm down.
    private fun assertTitle(closeUp: CloseUp, what: String) {
        // Not as far down as the artwork, which is dark in places.
        val found = closeUp.ink(closeUp.height / 25..closeUp.height / 5, closeUp.width / 12..closeUp.width * 11 / 12)
        assertNotNull("$what: no title", found)
        val (left, top, right, bottom) = found!!
        val line = closeUp.line("title", Box(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()), null)!!
        assertEquals("$what: left", 8f / 63, line.left, 0.01f)
        assertEquals("$what: right", 34f / 63, line.right, 0.01f)
        assertEquals("$what: top", 6f / 88, line.top, 0.01f)
        assertEquals("$what: bottom", 8.6f / 88, line.bottom, 0.01f)
    }

    private val card get() = TestCard(TestCard.YELLOW)

    @Test
    fun `straightens and enlarges, and knows where everything was`() {
        for ((what, photo) in listOf(
            "straight" to card.photograph(), "turned" to card.photograph(dx = 2f, dy = -1f, turn = 4f),
            "from the side" to card.photograph(turn = -2f, tilt = 0.04f, size = 0.96f),
        )) {
            val closeUp = CloseUp.of(photo.picture, frame(photo))
            assertTrue("${closeUp.width}", closeUp.width > 1.4f * 63 * photo.scale)
            assertEquals(closeUp.width * closeUp.height * 3 / 2, closeUp.pixels.size)
            assertTitle(closeUp, what)
        }
    }

    @Test
    fun `turns a card around that lies upside down`() {
        val photo = card.photograph(turn = 181f)
        // The camera doesn't know, so its top left corner is the card's bottom right one.
        val seen = CardFrame((0 until 4).map { photo.corners[(it + 2) % 4] }.flatMap { listOf(it.first, it.second) }.toFloatArray())
        assertTitle(CloseUp.of(photo.picture, seen, upsideDown = true), "upside down")
    }

    @Test
    fun `shows the title, the middle and the small print`() {
        val card = card
        for (y in listOf(4.5f, 50f, 83.5f)) card.scene.paint(Tone(30f), box(45f, y - 0.8f, 55f, y + 0.8f))
        val photo = card.photograph()
        val closeUp = CloseUp.of(photo.picture, frame(photo))
        val columns = (46f / 63 * closeUp.width).toInt()..(54f / 63 * closeUp.width).toInt()
        val bars = (0 until closeUp.height).filter { y -> columns.count { (closeUp.pixels[y * closeUp.width + it].toInt() and 0xFF) < 90 } > columns.count() * 0.8 }
        val middles = bars.fold(ArrayList<ArrayList<Int>>()) { runs, y -> runs.apply { if (isEmpty() || last().last() < y - 1) add(arrayListOf(y)) else last().add(y) } }
            .map { run -> closeUp.line("bar", Box(columns.first.toFloat(), run.first().toFloat(), columns.last.toFloat(), run.last().toFloat()), null)!!.middle * 88 }
        for (y in listOf(4.5f, 50f, 83.5f)) assertTrue("$y mm in $middles", middles.any { it in y - 0.3f..y + 0.3f })
    }

    @Test
    fun `text that runs over the seam between two parts is ignored`() {
        val closeUp = card.photograph().let { CloseUp.of(it.picture, frame(it)) }
        assertNull(closeUp.line("nonsense", Box(10f, closeUp.height * 0.2f, 300f, closeUp.height * 0.6f), null))
    }
}

package cardscanner.core

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoilMarkTest {
    private val ink = Tone(190f)
    private val black = Tone(24f)

    /** Letters made of bars, one unit high, from [x] on; every letter is 0.7 wide with a gap of 0.15. */
    private fun letters(x: Float, count: Int): Array<Shape> = (0 until count).flatMap { i ->
        val left = x + 0.85f * i
        listOf(
            box(left, 0f, left + 0.13f, 1f), box(left, 0f, left + 0.7f, 0.13f),
            box(left, 0.43f, left + 0.6f, 0.56f), box(left, 0.87f, left + 0.7f, 1f),
        )
    }.toTypedArray()

    private val codeEnds = 2.4f
    private val languageStarts = 4.0f
    private val middle = 3.2f

    private fun line(mark: Shape?, text: Tone = ink, ground: Tone = black) = Scene(ground)
        .paint(text, *letters(0f, 3), *letters(languageStarts, 2), *letters(6.4f, 4)).apply { if (mark != null) paint(text, mark) }

    /** Reads the mark in a photo where capitals are [size] pixels high. [off] shifts the text boxes. */
    private fun read(
        scene: Scene, size: Float = 19f, blur: Float = 0.8f, noise: Float = 4f, tilt: Float = 0f, off: Float = 0f, seed: Long = 1,
        taller: Float = 0f, wider: Float = 0f,
    ): Boolean? {
        val c = cos(Math.toRadians(tilt.toDouble())).toFloat()
        val s = sin(Math.toRadians(tilt.toDouble())).toFloat()
        val picture = scene.photograph((size * 11).toInt() / 2 * 2, (size * 3).toInt() / 2 * 2, size, blur, noise, seed) { x, y ->
            val u = x / size - 0.5f
            val v = y / size - 1f
            c * u + s * v to -s * u + c * v
        }
        fun box(from: Float, to: Float): Box {
            val corners = listOf(from to 0f, to to 0f, from to 1f, to to 1f).map { (u, v) -> (c * u - s * v + 0.5f) * size to (s * u + c * v + 1f) * size }
            return Box(
                corners.minOf { it.first } + off - wider * size, corners.minOf { it.second } - taller * size,
                corners.maxOf { it.first } + off + wider * size, corners.maxOf { it.second } + taller * size,
            )
        }
        return FoilMark.read(picture, box(0f, codeEnds), box(languageStarts, languageStarts + 1.55f))
    }

    private val star = star(middle, 0.53f, 0.5f) // on real cards it is at least this big
    private val dot = disk(middle, 0.5f, 0.2f)

    @Test
    fun `a star means foil, a dot means it isn't`() {
        assertEquals(true, read(line(star)))
        assertEquals(false, read(line(dot)))
    }

    @Test
    fun `works on dark text, too`() {
        assertEquals(true, read(line(star, Tone(40f), Tone(200f))))
        assertEquals(false, read(line(dot, Tone(40f), Tone(200f))))
    }

    @Test
    fun `small, blurred, noisy and tilted pictures`() {
        for (size in listOf(14f, 19f, 25f)) for (blur in listOf(0.5f, 1.1f, 1.7f)) for (tilt in listOf(-3f, 0f, 3f)) for (off in listOf(-2f, 0f, 2f)) {
            val how = "size $size, blur $blur, tilt $tilt, boxes off by $off"
            val foil = read(line(star), size, blur, 5f, tilt, off)
            // On small and blurry pictures even people can't always tell. No answer is fine then.
            if (size > 15 || blur < 1) assertEquals("star: $how", true, foil)
            else if (blur < 1.5f) assertNotEquals("star: $how", false, foil)
            assertEquals("dot: $how", false, read(line(dot), size, blur, 5f, tilt, off))
        }
    }

    @Test
    fun `text boxes may be tight or generous`() {
        for (taller in listOf(-0.1f, 0f, 0.1f, 0.25f)) for (wider in listOf(-0.1f, 0f, 0.15f, 0.3f)) for (tilt in listOf(-2f, 2f)) {
            val how = "boxes $taller taller, $wider wider, tilt $tilt"
            assertEquals("star: $how", true, read(line(star), tilt = tilt, taller = taller, wider = wider))
            assertEquals("dot: $how", false, read(line(dot), tilt = tilt, taller = taller, wider = wider))
        }
    }

    @Test
    fun `no mark, no answer`() {
        for (seed in 1L..5L) assertNull(read(line(null), seed = seed))
    }

    @Test
    fun `no answer when the text hardly stands out`() {
        assertNull(read(line(star, Tone(36f)), noise = 6f))
    }

    @Test
    fun `no answer when the boxes aren't beside each other`() {
        val picture = line(star).photograph(200, 60, 19f)
        assertNull(FoilMark.read(picture, Box(0f, 20f, 40f, 40f), Box(41f, 20f, 60f, 40f)))
        assertNull(FoilMark.read(picture, Box(0f, 20f, 40f, 40f), Box(150f, 20f, 180f, 40f)))
        assertNull(FoilMark.read(picture, Box(60f, 20f, 90f, 40f), Box(0f, 20f, 40f, 40f)))
    }

    private fun place(text: String) = FoilMark.place(text)?.let { (code, language) -> text.substring(code) to text.substring(language) }

    @Test
    fun `knows where the mark must be in a line of text`() {
        assertEquals("OTJ" to "EN", place("OTJ • EN SCOTT MURPHY"))
        assertEquals("KLD" to "EN", place("KLD★EN SCOTT MURPHY"))
        assertEquals("BLB" to "DE", place("BLB * DE"))
        assertEquals("it is often not read at all", "DSK" to "EN", place("DSK EN Chris Rahn"))
        assertEquals("KLD" to "EN", place("235/264 R KLD • EN"))
        for (text in listOf("Flying, haste", "™ & © 2016 Wizards of the Coast", "", "146/249")) assertNull(text, place(text))
    }
}

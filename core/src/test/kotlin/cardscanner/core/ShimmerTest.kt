package cardscanner.core

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShimmerTest {
    private fun shimmer(light: (Tone, Float, Float) -> Tone = { tone, _, _ -> tone }): Float? {
        val card = TestCard(TestCard.YELLOW)
        // Under the text: clouds in shades of one color.
        card.scene.paint(box(4f, 50f, 59f, 84f)) { x, y -> (0.6f + 0.4f * sin(x / 7) * cos(y / 5)).let { Tone(190 - 40 * it, 128 - 30 * it, 128 + 45 * it) } }
        for (row in 0 until 4) for (word in 0 until 5) card.scene.paint(Tone(40f), box(8f + 9.5f * word, 55f + 6 * row, 15.5f + 9.5f * word, 56.6f + 6 * row))
        card.scene.light(light)
        val photo = card.photograph(scale = 8f, dx = 1f, turn = 1f)
        return Shimmer.of(CardColors.of(photo.picture, CardFrame(photo.corners.flatMap { listOf(it.first, it.second) }.toFloatArray())))
    }

    private fun Tone.times(gain: Float) = Tone(light * gain, 128 + (blue - 128) * gain, 128 + (red - 128) * gain)

    /** Direct light breaks up into all colors on foil. */
    private fun foil(where: (Float, Float) -> Boolean) = { tone: Tone, x: Float, y: Float ->
        if (!where(x, y)) tone else {
            val through = tone.light / 200
            val wave = (x * cos(0.6f) + y * sin(0.6f)) / 3
            Tone(tone.light + through * 30 * sin(wave), tone.blue + through * 35 * sin(wave * 1.3f), tone.red + through * 35 * cos(wave * 0.8f))
        }
    }

    private fun inPicture(x: Float, y: Float) = x in 5f..58f && y in 11f..48f

    @Test
    fun `an ordinary card has only one color under its text`() {
        assertTrue("${shimmer()}", shimmer()!! < 0.5f * Shimmer.FOIL)
        assertTrue(shimmer { tone, _, _ -> tone.times(0.4f) }!! < 0.5f * Shimmer.FOIL)
    }

    @Test
    fun `neither has it in light of two colors`() {
        val mixed = shimmer { tone, x, _ -> (x / 63).let { Tone(tone.light, tone.blue - 14 + 28 * it, tone.red + 10 - 20 * it) } }!!
        assertTrue("window and lamp: $mixed", mixed < 0.6f * Shimmer.FOIL)
        val lamp = shimmer { tone, x, y -> tone.times(0.6f + 0.6f / (1 + (hypot(x - 50, y - 70) / 30).let { it * it })) }!!
        assertTrue("a lamp close by: $lamp", lamp < 0.6f * Shimmer.FOIL)
    }

    @Test
    fun `foil around the picture shows`() {
        val reverse = shimmer(foil { x, y -> !inPicture(x, y) })!!
        assertTrue("$reverse", reverse > 1.2f * Shimmer.FOIL)
    }

    @Test
    fun `foil in the picture alone doesn't, because artwork has all kinds of colors anyway`() {
        val holo = shimmer(foil(::inPicture))!!
        assertTrue("$holo", holo < 0.6f * Shimmer.FOIL)
    }

    @Test
    fun `no answer when the text can't be seen`() {
        assertNull(shimmer { _, _, _ -> Tone(252f) })
        assertNull(shimmer { tone, _, _ -> tone.times(0.05f) })
    }
}

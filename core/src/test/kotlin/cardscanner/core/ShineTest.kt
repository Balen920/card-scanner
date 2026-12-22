package cardscanner.core

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShineTest {
    private fun colors(photo: TestCard.Photo): CardColors = with(photo.outline) {
        CardColors.of(photo.picture, CardFrame(floatArrayOf(left, top, right, top, right, bottom, left, bottom)))
    }

    private fun photograph(
        card: TestCard = TestCard(TestCard.YELLOW), dx: Float = 0f, dy: Float = 0f, turn: Float = 0f, tilt: Float = 0f,
        blur: Float = 0.6f, seed: Long = 1, light: (Tone, Float, Float) -> Tone = { tone, _, _ -> tone },
    ): CardColors {
        card.scene.light(light)
        return colors(card.photograph(scale = 8f, dx = dx, dy = dy, turn = turn, tilt = tilt, blur = blur, seed = seed))
    }

    /** Foil shimmers in patches of every color, which wander when the light comes from somewhere else. */
    private fun foil(angle: Float, where: (Float, Float) -> Boolean) = { tone: Tone, x: Float, y: Float ->
        if (!where(x, y) || x !in 0f..63f || y !in 0f..88f) tone else {
            val through = tone.light / 200 // dark ink covers it
            val wave = (x * cos(0.6f) + y * sin(0.6f)) / 5 + angle
            Tone(tone.light + through * 45 * sin(wave) * cos(y / 4 - angle), tone.blue + through * 28 * sin(wave * 1.3f), tone.red + through * 28 * cos(wave * 0.8f + angle))
        }
    }

    private fun inPicture(x: Float, y: Float) = x in 5f..58f && y in 11f..48f

    @Test
    fun `an ordinary card stays the same in other light`() {
        val before = photograph()
        val changes = mapOf<String, (Tone, Float, Float) -> Tone>(
            "darker" to { tone, _, _ -> Tone(tone.light * 0.5f, 128 + (tone.blue - 128) * 0.5f, 128 + (tone.red - 128) * 0.5f) },
            "light from the right" to { tone, x, _ -> (0.6f + 0.008f * x).let { Tone(tone.light * it, 128 + (tone.blue - 128) * it, 128 + (tone.red - 128) * it) } },
            "white gloss" to { tone, x, y -> (50 * exp(-(x + y) / 50)).let { Tone(tone.light + it, 128 + (tone.blue - 128) * (1 - it / 200), 128 + (tone.red - 128) * (1 - it / 200)) } },
            "warmer light" to { tone, _, _ -> Tone(tone.light * 0.9f, tone.blue - 9, tone.red + 8) },
        )
        for ((what, change) in changes) {
            val shine = Shine.between(before, photograph(dx = 2.5f, dy = -2f, turn = 1.5f, tilt = 0.015f, blur = 1f, seed = 2, light = change))
            assertNotNull(what, shine)
            assertTrue("$what: $shine", maxOf(shine!!.whole, shine.picture, shine.text) < Shine.ORDINARY)
        }
    }

    @Test
    fun `the reflection of the phone's light isn't foil`() {
        val shine = Shine.between(photograph(), photograph(dx = 1f, seed = 2) { tone, x, y ->
            val near = 1 / (1 + (hypot(x - 36, y - 40) / 9).let { it * it * it * it })
            Tone(tone.light * 1.15f + 260 * near, 128 + (tone.blue - 128) * (1 - near), 128 + (tone.red - 128) * (1 - near))
        })!!
        assertTrue("$shine", shine.whole < Shine.ORDINARY)
    }

    @Test
    fun `foil all over the card shines differently in other light`() {
        val everywhere = { _: Float, _: Float -> true }
        val shine = Shine.between(photograph(light = foil(0f, everywhere)), photograph(dx = -1f, turn = -1f, seed = 2, light = foil(1.2f, everywhere)))!!
        assertTrue("$shine", minOf(shine.whole, shine.picture, shine.text) > Shine.FOIL)
    }

    @Test
    fun `tells where the foil is`() {
        val around = { x: Float, y: Float -> !inPicture(x, y) }
        val reverse = Shine.between(photograph(light = foil(0f, around)), photograph(dy = 1f, seed = 2, light = foil(1.2f, around)))!!
        assertTrue("$reverse", reverse.text > Shine.FOIL && reverse.picture < Shine.ORDINARY)
        val holo = Shine.between(photograph(light = foil(0f, ::inPicture)), photograph(dy = 1f, seed = 2, light = foil(1.2f, ::inPicture)))!!
        assertTrue("$holo", holo.picture > Shine.FOIL && holo.text < Shine.ORDINARY)
    }

    @Test
    fun `foil hardly shows without a change of light`() {
        val everywhere = { _: Float, _: Float -> true }
        val shine = Shine.between(photograph(light = foil(0f, everywhere)), photograph(dx = 1f, seed = 2, light = foil(0.05f, everywhere)))!!
        assertTrue("$shine", shine.whole < Shine.FOIL)
    }

    @Test
    fun `tells whether other light fell on the card at all`() {
        val exposed = Shine.between(photograph(), photograph(dx = 1f, seed = 2) { tone, _, _ -> Tone(tone.light * 0.7f, 128 + (tone.blue - 128) * 0.7f, 128 + (tone.red - 128) * 0.7f) })!!
        assertTrue("only a change of exposure: ${exposed.light}", exposed.light < Shine.OTHER_LIGHT / 2)
        val lit = Shine.between(photograph(), photograph(dx = 1f, seed = 2) { tone, x, y ->
            (0.75f + 0.5f / (1 + (hypot(x - 30, y - 40) / 40).let { it * it })).let { Tone(tone.light * it, 128 + (tone.blue - 128) * it, 128 + (tone.red - 128) * it) }
        })!!
        assertTrue("a light above the card: ${lit.light}", lit.light > 1.5f * Shine.OTHER_LIGHT)
    }

    @Test
    fun `finds the card again when it has moved`() {
        val before = photograph()
        for ((dx, dy) in listOf(4f to 0f, -4f to 3f, 0f to -5f)) {
            val shine = Shine.between(before, photograph(dx = dx, dy = dy, turn = 2f, seed = 2))
            assertNotNull("$dx $dy", shine)
            assertTrue("$dx $dy: $shine", shine!!.whole < 0.6f * Shine.ORDINARY)
        }
    }

    @Test
    fun `no answer for two different cards, or when nothing can be seen`() {
        val other = TestCard(TestCard.YELLOW, art = false)
        other.scene.paint(box(4f, 4f, 59f, 84f)) { x, y -> Tone(120 + 60 * sin(x / 6 - y / 2.5f), 128 + 30 * sin(y / 4), 128 + 30 * cos(x / 5)) }
        assertNull(Shine.between(photograph(), photograph(other)))
        assertNull(Shine.between(photograph(), photograph { _, _, _ -> Tone(255f) }))
        assertNull(Shine.between(photograph { tone, _, _ -> Tone(tone.light * 0.02f) }, photograph()))
    }

    @Test
    fun `says when a result is clear`() {
        assertTrue(Shine(0.05f, 0.06f, 0.04f, 1f).isClear)
        assertTrue(Shine(0.05f, Float.NaN, 0.04f, 1f).isClear)
        assertTrue(Shine(0.09f, 0.05f, 0.15f, 1f).isClear)
        assertTrue(!Shine(0.08f, 0.09f, 0.05f, 1f).isClear)
        assertTrue(!Shine(0.11f, 0.12f, 0.09f, 1f).isClear)
    }

    @Test
    fun `too bright parts are left out`() {
        val shine = Shine.between(photograph(), photograph(seed = 2) { tone, x, _ -> if (x > 40) Tone(255f) else tone })!!
        assertTrue("$shine", shine.whole < Shine.ORDINARY)
    }
}

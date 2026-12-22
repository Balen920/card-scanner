package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** Plays little scenes in front of the scanner: 30 pictures a second, text recognition on every fifth. */
class ScanSessionTest {
    private val catalog = SampleCards.catalog

    private val copter = CardText.magic2016("Smuggler's Copter", "235/264", "KLD")
    private val bolt = CardText.magic2009("Lightning Bolt", "146/249")
    private val bolt11 = CardText.magic2009("Lightning Bolt", "149/249", "1993-2010")
    private val elsa = CardText.lorcana("ELSA", "Snow Queen", "41/204 • EN • 1")
    private val pikachu = CardText.pokemon("Pikachu", "G SVI EN 063/198")

    /** What the camera sees at one moment. Shifts are in cells of the brightness map (about 3 mm on a card). */
    private class View(
        val card: Int?, val text: List<OcrLine>?, val dx: Double = 0.0, val dy: Double = 0.0,
        val hand: Double = 0.0, val light: Double = 1.0, val glare: Boolean = false,
    )

    private inner class Stage {
        val session = ScanSession(catalog)
        val updates = ArrayList<ScanUpdate>()
        val added get() = updates.filterIsInstance<ScanUpdate.Added>().map { it.match.printing.id }
        val addedAt = ArrayList<Long>()
        var time = 10_000L
        private var frame = 0
        private val pending = ArrayDeque<Pair<Long, List<OcrLine>>>()

        fun play(ms: Int, view: (progress: Double) -> View) {
            val frames = ms / 33
            for (i in 0 until frames) {
                val now = view(i / frames.toDouble())
                session.onPicture(picture(now), time)
                // Text arrives four frames after the picture it was read from.
                if (frame % 5 == 0) pending += time to now.text.orEmpty()
                while (pending.isNotEmpty() && pending.first().first <= time - 130) {
                    val (taken, lines) = pending.removeFirst()
                    val update = session.onText(lines, taken)
                    updates += update
                    if (update is ScanUpdate.Added) addedAt += time
                }
                frame++
                time += 33
            }
        }

        fun rest(card: Int, text: List<OcrLine>, ms: Int = 1000) = play(ms) { View(card, text) }

        /** A hand comes in, takes the card away and leaves another in its place. */
        fun swap(from: Int?, to: Int?, ms: Int = 300) = play(ms) { p ->
            View(if (p < 0.5) from else to, null, dx = if (p < 0.5) p * 20 else (1 - p) * 20, hand = sin(p * PI))
        }

        /** Nothing is looked at for a while: a sheet is open, or the app is in the background. */
        fun pause(ms: Int) {
            pending.clear()
            time += ms
        }

        private fun picture(view: View): LumaGrid = LumaGrid.of { column, row ->
            val covered = row > LumaGrid.ROWS * (1 - view.hand)
            val spot = view.glare && column in 4..9 && row in 3..7
            val value = when {
                covered -> 150.0 + 25 * sin(column * 0.7 + frame * 0.9)
                spot -> 250.0
                view.card == null -> 90.0 + 4 * sin(column * 0.5)
                else -> texture(view.card, column + view.dx, row + view.dy)
            }
            (value * view.light).coerceIn(0.0, 255.0)
        }
    }

    /** Smooth random blotches, different for every card, like artwork seen from far away. */
    private fun texture(seed: Int, x: Double, y: Double): Double {
        var sum = 128.0
        for (wave in 0 until 7) {
            val r = java.util.Random(seed * 1000L + wave)
            sum += (18 + r.nextInt(22)) * sin(x * (r.nextDouble() * 1.1 - 0.55) + y * (r.nextDouble() * 1.1 - 0.55) + r.nextDouble() * 6)
        }
        return sum.coerceIn(10.0, 245.0)
    }

    private fun stage(script: Stage.() -> Unit) = Stage().apply(script)

    // --- Adding ----------------------------------------------------------------------------------

    @Test fun `a card is added once, quickly, however long it stays`() {
        val stage = stage { play(300) { View(null, null) }; rest(1, copter, 4000) }
        assertEquals(listOf(10), stage.added)
        assertTrue("took ${stage.addedAt[0] - 10_300} ms", stage.addedAt[0] - 10_300 < 700)
    }

    @Test fun `different cards are each added`() {
        val stage = stage { rest(1, copter); swap(1, 2); rest(2, elsa); swap(2, 3); rest(3, pikachu) }
        assertEquals(listOf(10, 201, 105), stage.added)
    }

    @Test fun `two copies in a row are both added`() {
        val stage = stage { rest(1, copter); swap(1, 1); rest(1, copter); swap(1, 1); rest(1, copter) }
        assertEquals(listOf(10, 10, 10), stage.added)
    }

    @Test fun `two copies in a row are both added when the second lands a little off`() {
        val stage = stage { rest(1, copter); swap(1, 1); play(1200) { View(1, copter, dx = 5.0, dy = -4.0) } }
        assertEquals(listOf(10, 10), stage.added)
    }

    @Test fun `two printings of the same card are both added`() {
        val stage = stage { rest(1, bolt); swap(1, 2); rest(2, bolt11) }
        assertEquals(listOf(4, 5), stage.added)
    }

    @Test fun `a different card is noticed even without seeing the swap`() {
        val stage = stage { rest(1, copter); rest(2, elsa) }
        assertEquals(listOf(10, 201), stage.added)
    }

    @Test fun `keeps up with a card every seven tenths of a second`() {
        val stage = stage {
            for ((id, text) in listOf(1 to copter, 2 to elsa, 3 to pikachu, 4 to bolt, 5 to bolt11)) {
                swap(id - 1, id, 200)
                rest(id, text, 500)
            }
            rest(5, bolt11, 300)
        }
        assertEquals(listOf(10, 201, 105, 4, 5), stage.added)
    }

    // --- After a break -------------------------------------------------------------------------------

    @Test fun `a card that is still there after a break is not added again, even seen from another angle`() {
        val stage = stage { rest(1, copter); pause(8_000); play(2500) { View(1, copter, dx = 9.0, dy = -8.0) } }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `another card put there during a break is added`() {
        val stage = stage { rest(1, copter); pause(8_000); rest(2, elsa) }
        assertEquals(listOf(10, 201), stage.added)
    }

    @Test fun `another copy that follows after a break is added`() {
        val stage = stage { rest(1, copter); pause(8_000); rest(1, copter); swap(1, 1); rest(1, copter) }
        assertEquals(listOf(10, 10), stage.added)
    }

    @Test fun `goes on when the camera restarts its clock`() {
        val stage = stage {
            rest(1, copter); swap(1, null); play(300) { View(null, null) }
            pause(-9_000)
            rest(2, elsa)
        }
        assertEquals(listOf(10, 201), stage.added)
    }

    // --- Not adding twice --------------------------------------------------------------------------

    @Test fun `a nudge after the beep does not add it again`() {
        val stage = stage {
            rest(1, copter)
            play(250) { p -> View(1, null, dx = 2 * p, dy = p) } // too blurred to read
            play(1500) { View(1, copter, dx = 2.0, dy = 1.0) }
        }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `a card read while it is still being slid into place is added once`() {
        val stage = stage {
            play(500) { p -> View(1, copter, dx = 10 * (1 - p), dy = 6 * (1 - p), hand = 0.2) }
            rest(1, copter, 1500)
        }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `a shaky hand does not add it again`() {
        val stage = stage { play(4000) { p -> View(1, copter, dx = 1.5 * sin(p * 60), dy = 1.2 * sin(p * 47)) } }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `slowly drifting over the card does not add it again`() {
        val stage = stage { rest(1, copter); play(5000) { p -> View(1, copter, dx = 9 * p, dy = 5 * p) } }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `glare or refocusing does not add it again`() {
        val stage = stage {
            rest(1, copter)
            play(3000) { View(1, null, glare = true) }
            rest(1, copter, 1500)
        }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `a change of light does not add it again`() {
        val stage = stage { rest(1, copter); play(1500) { p -> View(1, copter, light = 1 - 0.5 * p) }; play(500) { View(1, copter, light = 0.5) } }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `a finger resting on the card does not add it again`() {
        val stage = stage { rest(1, copter); play(800) { View(1, copter, hand = 0.2) }; rest(1, copter) }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `a card being taken away is not added again while its name is still visible`() {
        val stage = stage {
            rest(1, copter)
            play(500) { p -> View(1, copter, dx = 14 * p, hand = 0.3 + 0.5 * p) }
            play(1500) { View(null, null) }
        }
        assertEquals(listOf(10), stage.added)
    }

    @Test fun `an empty table adds nothing`() = assertEquals(emptyList<Int>(), stage { play(3000) { View(null, null) } }.added)

    // --- Unsure cards ------------------------------------------------------------------------------

    private val boltNoNumber = bolt.filterNot { "Wizards" in it.text }

    @Test fun `a card whose number can't be read is added as unsure after about a second`() {
        val stage = stage { rest(1, boltNoNumber, 2500) }
        assertEquals(1, stage.added.size)
        assertFalse(stage.updates.filterIsInstance<ScanUpdate.Added>().single().match.certain)
        assertTrue("took ${stage.addedAt[0] - 10_000} ms", stage.addedAt[0] - 10_000 in 900..1500)
    }

    @Test fun `when the number becomes readable the card is corrected, not added again`() {
        val stage = stage { rest(1, boltNoNumber, 1600); rest(1, bolt, 1000) }
        assertEquals(1, stage.added.size)
        val corrected = stage.updates.filterIsInstance<ScanUpdate.Corrected>()
        assertEquals(listOf(4), corrected.map { it.match.printing.id })
        assertTrue(corrected.single().match.certain)
    }

    @Test fun `a card in another language is added once, as a guess, however long it stays`() {
        val german = CardText.magic2016("Luftschiff der Diebe", "235/264", "KLD")
        val stage = stage { rest(1, german, 6000) }
        assertEquals(listOf(10), stage.added)
        assertFalse(stage.updates.filterIsInstance<ScanUpdate.Added>().single().match.certain)
        assertTrue("took ${stage.addedAt[0] - 10_000} ms", stage.addedAt[0] - 10_000 < 1_700)
    }

    @Test fun `the guess is confirmed, not added again, once the name can be read`() {
        val hidden = CardText.magic2016("~ ~ ~", "235/264", "KLD")
        val stage = stage { rest(1, hidden, 2500); rest(1, copter, 1500) }
        assertEquals(listOf(10), stage.added)
        val corrected = stage.updates.filterIsInstance<ScanUpdate.Corrected>()
        assertEquals(listOf(10), corrected.map { it.match.printing.id })
        assertTrue(corrected.single().match.certain)
    }

    @Test fun `says what it is looking at while it makes up its mind`() {
        val stage = stage { rest(1, boltNoNumber, 700) }
        assertTrue(stage.updates.filterIsInstance<ScanUpdate.Looking>().any { it.guess == "Lightning Bolt" })
    }

    @Test fun `only looks for the chosen game`() {
        val stage = Stage().apply { session.lock = Game.POKEMON; rest(1, copter); swap(1, 3); rest(3, pikachu) }
        assertEquals(listOf(105), stage.added)
    }
}

class LumaGridTest {
    private fun grid(light: Double = 1.0, dx: Int = 0, scene: Double = 0.0) = LumaGrid.of { c, r ->
        (128 + 60 * sin((c + dx) * 0.45 + scene) + 40 * sin(r * 0.6 + (c + dx) * 0.2 + scene * 2)) * light
    }

    @Test fun `the same picture has not changed`() = assertEquals(0f, grid().changeFrom(grid()), 0f)

    @Test fun `brighter or darker is not a change`() {
        assertTrue(grid(light = 0.6).changeFrom(grid()) < 0.05f)
    }

    @Test fun `another picture is a change even when it may shift`() {
        assertTrue(grid(scene = 2.0).changeFrom(grid(), shift = 3) > 0.35f)
    }

    @Test fun `a small shift counts as motion but not as a different picture`() {
        assertTrue(grid(dx = 2).changeFrom(grid()) > 0.2f)
        assertTrue(grid(dx = 2).changeFrom(grid(), shift = 3) < 0.05f)
    }

    @Test fun `samples only the wanted part of a camera picture with padded rows`() {
        val width = 200; val height = 160; val stride = 224
        val buffer = java.nio.ByteBuffer.allocateDirect(stride * height)
        for (y in 0 until height) for (x in 0 until stride) {
            val inside = x in 40 until 160 && y in 32 until 128
            buffer.put(y * stride + x, (if (x >= width) 255 else if (inside) (if (x < 100) 60 else 180) else 0).toByte())
        }
        val part = LumaGrid.sample(buffer, stride, 40, 32, 160, 128)
        val expected = LumaGrid.of { column, _ -> if (column < LumaGrid.COLUMNS / 2) 60.0 else 180.0 }
        assertEquals(0f, part.changeFrom(expected), 0.03f)
    }

    @Test fun `a camera mounted sideways gives the same cells as an upright picture`() {
        // Dark on the left, bright on the right of the sensor is top and bottom of the upright picture.
        val width = 240; val height = 180
        val buffer = java.nio.ByteBuffer.allocateDirect(width * height)
        for (y in 0 until height) for (x in 0 until width) buffer.put(y * width + x, (if (x < width / 2) 60 else 180).toByte())
        val grid = LumaGrid.sample(buffer, width, 0, 0, width, height, turned = true)
        val expected = LumaGrid.of { _, row -> if (row < LumaGrid.ROWS / 2) 60.0 else 180.0 }
        assertEquals(0f, grid.changeFrom(expected), 0f)
    }
}

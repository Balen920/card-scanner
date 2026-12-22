package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.hypot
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

        // A closer look at a picture takes this long, and only one is possible at a time.
        var lookTakes = 100
        var wear: (View) -> Wear? = { null }
        var shine: (View) -> Shine? = { null }
        private var look: Pair<Long, Found>? = null
        val looks = ArrayList<Wanted>()

        // The light reacts this much later.
        var lightTakes = 100
        val blinks = ArrayList<Long>()
        private var blinking = false
        private val switched = ArrayDeque<Pair<Long, Boolean>>()
        private var lit = false

        fun play(ms: Int, view: (progress: Double) -> View) {
            val frames = ms / 33
            for (i in 0 until frames) {
                val now = view(i / frames.toDouble())
                while (switched.isNotEmpty() && switched.first().first <= time) lit = switched.removeFirst().second
                note(session.onPicture(picture(now), time))
                look?.takeIf { it.first <= time }?.let { (_, found) -> look = null; note(session.onFound(found)) }
                if (look == null) session.wanted(time)?.let { wanted ->
                    looks += wanted
                    look = time + lookTakes to Found(wanted, wear(now), if (wanted.colors) blank else null, if (wanted.before != null && lit) shine(now) else null)
                }
                // Text arrives four frames after the picture it was read from.
                if (frame % 5 == 0) pending += time to now.text.orEmpty()
                while (pending.isNotEmpty() && pending.first().first <= time - 130) {
                    val (taken, lines) = pending.removeFirst()
                    note(session.onText(lines, taken))
                }
                if (session.blink != blinking) {
                    blinking = session.blink
                    if (blinking) blinks += time
                    switched += time + lightTakes to blinking
                }
                frame++
                time += 33
            }
        }

        private fun note(update: ScanUpdate?) {
            updates += update ?: return
            if (update is ScanUpdate.Added) addedAt += time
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
            // The phone's own light is much brighter in the middle.
            val flash = if (lit) 200 / (1 + hypot(column - 12.0, row - 16.0) / 5) else 0.0
            (value * view.light + flash).coerceIn(0.0, 255.0)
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

    // --- Foil and condition ----------------------------------------------------------------------------

    private val blank by lazy {
        val scene = Scene(Tone(128f)).photograph(64, 90, 1f)
        CardColors.of(scene, CardFrame(floatArrayOf(0f, 0f, 63f, 0f, 63f, 88f, 0f, 88f)))
    }
    private val foil = Shine(0.15f, 0.05f, 0.15f)
    private val plain = Shine(0.05f, 0.05f, 0.05f)
    private val fresh = Wear(emptyList(), emptyList())
    private val worn = Wear(listOf(30f, 30f), emptyList())

    private fun List<OcrLine>.marked(mark: Boolean?) = map { OcrLine(it.text, it.left, it.top, it.right, it.bottom, mark.takeIf { _ -> "KLD" in it.text }) }

    /** A stage on which everything is to be found out. */
    private fun curious(script: Stage.() -> Unit) = Stage().apply {
        session.wantsFinish = true
        session.wantsCondition = true
        session.mayBlink = true
        wear = { fresh }
        script()
    }

    private fun Stage.outcome(update: Int = 0): String {
        val (match, look) = updates.mapNotNull {
            when (it) {
                is ScanUpdate.Added -> it.match to it.look
                is ScanUpdate.Corrected -> it.match to it.look
                else -> null
            }
        }[update]
        return listOfNotNull(Finishes.guess(match.printing.prices, look)?.price?.finish, look.wear?.condition?.name).joinToString(" ")
    }

    @Test fun `a card that says itself whether it is foil is added as quickly as ever`() {
        for ((mark, finish) in listOf(false to "Normal", true to "Foil")) {
            val stage = curious { play(300) { View(null, null) }; rest(1, copter.marked(mark), 3000) }
            assertEquals(listOf(10), stage.added)
            assertEquals("$finish NM", stage.outcome())
            assertTrue("took ${stage.addedAt[0] - 10_300} ms", stage.addedAt[0] - 10_300 < 700)
            assertEquals("no need for the light", 0, stage.blinks.size)
        }
    }

    @Test fun `the light blinks once when only the shine can tell`() {
        for ((shine, finish) in listOf(foil to "Reverse Holofoil", plain to "Normal")) {
            val stage = curious { this.shine = { shine }; play(300) { View(null, null) }; rest(3, pikachu, 4000) }
            assertEquals(listOf(105), stage.added)
            assertEquals("$finish NM", stage.outcome())
            assertEquals(1, stage.blinks.size)
            assertFalse("the light goes back", stage.session.blink)
            assertTrue("took ${stage.addedAt[0] - 10_300} ms", stage.addedAt[0] - 10_300 < 1_100)
        }
    }

    @Test fun `two copies in a row are both added, however much the light changes the picture`() {
        val stage = curious { shine = { plain }; for (i in 1..3) { rest(3, pikachu, 1200); swap(3, 3) } }
        assertEquals(listOf(105, 105, 105), stage.added)
        assertEquals(3, stage.blinks.size)
    }

    @Test fun `a card taken away right after the beep is followed by the next one`() {
        val stage = curious {
            shine = { plain }
            repeat(3) {
                val before = added.size
                while (added.size == before && time < 30_000) rest(3, pikachu, 33)
                rest(3, pikachu, 150)
                swap(3, 3)
            }
        }
        assertEquals(listOf(105, 105, 105), stage.added)
    }

    @Test fun `no blinking for cards that are only sold one way, or when it isn't wanted`() {
        val lugia = CardText.pokemon("Lugia", "F SIT EN 138/195")
        assertEquals(0, curious { shine = { foil }; rest(4, lugia, 3000) }.blinks.size)
        val off = curious { session.mayBlink = false; shine = { foil }; rest(3, pikachu, 3000) }
        assertEquals(0, off.blinks.size)
        assertEquals("Normal NM", off.outcome())
        assertEquals(0, curious { session.wantsFinish = false; shine = { foil }; rest(3, pikachu, 3000) }.blinks.size)
    }

    @Test fun `a new Magic card only blinks when its mark can't be read`() {
        val stage = curious { shine = { Shine(0.15f, 0.15f, 0.15f) }; rest(1, copter.marked(null), 3000) }
        assertEquals("Foil NM", stage.outcome())
        assertEquals(1, stage.blinks.size)
        assertEquals("an old one has no mark", 1, curious { shine = { plain }; rest(1, bolt, 3000) }.blinks.size)
    }

    @Test fun `nothing holds up a card for long`() {
        // No light, and pictures that can't be judged.
        val stage = curious { wear = { null }; shine = { null }; play(300) { View(null, null) }; rest(3, pikachu, 4000) }
        assertEquals(listOf(105), stage.added)
        assertEquals("Normal", stage.outcome())
        assertTrue("took ${stage.addedAt[0] - 10_300} ms", stage.addedAt[0] - 10_300 < 1_200)
        assertFalse(stage.session.blink)
        // A phone that is much too slow for this.
        val slow = curious { lookTakes = 900; shine = { foil }; play(300) { View(null, null) }; rest(3, pikachu, 6000) }
        assertEquals(listOf(105), slow.added)
        assertTrue("took ${slow.addedAt[0] - 10_300} ms", slow.addedAt[0] - 10_300 < 1_200)
        assertFalse(slow.session.blink)
    }

    @Test fun `what is found out later is added later`() {
        val stage = curious { lookTakes = 500; wear = { worn }; rest(1, copter.marked(true), 4000) }
        assertEquals(listOf(10), stage.added)
        assertEquals("Foil", stage.outcome(0))
        assertEquals("Foil LP", stage.outcome(1))
    }

    @Test fun `wear has to be seen twice, in still pictures`() {
        var n = 0
        val stage = curious { wear = { if (n++ == 0) worn else fresh }; rest(1, copter.marked(false), 3000) }
        assertEquals("Normal NM", stage.outcome())
        val moving = curious { wear = { worn }; play(800) { p -> View(1, copter.marked(false), dx = 20 * p, dy = 9 * p) } }
        assertTrue(moving.looks.none { it.edges })
    }

    @Test fun `the wear of one card isn't blamed on the next`() {
        val stage = curious {
            wear = { if (it.card == 1) worn else fresh }
            rest(1, copter.marked(false), 700); swap(1, 2, 250); rest(2, elsa, 2500)
        }
        assertEquals(listOf(10, 201), stage.added)
        val elsas = stage.updates.mapNotNull { (it as? ScanUpdate.Added)?.takeIf { a -> a.match.printing.id == 201 }?.look ?: (it as? ScanUpdate.Corrected)?.look }
        assertTrue(elsas.isNotEmpty() && elsas.last().wear?.condition == Condition.NM)
        assertTrue(elsas.none { it.wear?.condition == Condition.LP })
    }

    @Test fun `once everything is known, it stops looking`() {
        val stage = curious { shine = { plain }; rest(3, pikachu, 6000) }
        assertTrue("${stage.looks.size} looks", stage.looks.size < 10)
        val table = curious { wear = { null }; play(5000) { View(null, null) } }
        assertTrue("${table.looks.size} looks at an empty table", table.looks.size < 4)
    }

    @Test fun `keeps up with a card a second, even when every card needs the light`() {
        val stage = curious {
            shine = { plain }
            for ((id, text) in listOf(3 to pikachu, 2 to elsa, 4 to bolt, 3 to pikachu, 5 to bolt11)) { swap(null, id, 250); rest(id, text, 850) }
            rest(5, bolt11, 300)
        }
        assertEquals(listOf(105, 201, 4, 105, 5), stage.added)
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

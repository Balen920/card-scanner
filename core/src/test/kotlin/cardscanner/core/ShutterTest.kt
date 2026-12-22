package cardscanner.core

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plays little scenes in front of the camera, 30 pictures a second, and sees when a picture is taken. */
class ShutterTest {
    /** What the camera sees at one moment. Shifts are in cells of the brightness map (about 3 mm on a card). */
    private class View(
        val card: Int?, val dx: Double = 0.0, val dy: Double = 0.0, val hand: Double = 0.0,
        val light: Double = 1.0, val glare: Boolean = false,
        /** Whether the card's edges stand out, and how blurred they are. */
        val edges: Boolean = true, val soft: Float = 1f,
    )

    private inner class Stage {
        val shutter = Shutter()
        val takes = ArrayList<Take>()
        val takenAt = ArrayList<Long>()

        /** Pictures that weren't sharp, but had to be kept in case nothing better follows. */
        val kept = ArrayList<Take>()
        var checks = 0
        var time = 10_000L
        private var frame = 0

        val new get() = takes.count { it.kind == Take.Kind.NEW }
        fun kinds() = takes.map { it.kind }

        fun play(ms: Int, view: (progress: Double) -> View) {
            val frames = ms / 33
            for (i in 0 until frames) {
                val now = view(i / frames.toDouble())
                val take = shutter.onPicture(picture(now), time) {
                    checks++
                    if (now.card != null && now.edges && now.hand < 0.15) now.soft else null
                }
                if (take?.kind == Take.Kind.KEEP) {
                    kept += take
                } else if (take != null) {
                    takes += take
                    takenAt += time
                }
                frame++
                time += 33
            }
        }

        fun rest(card: Int?, ms: Int = 1000) = play(ms) { View(card) }

        /** A hand comes in, takes the card away and leaves another in its place. */
        fun swap(from: Int?, to: Int?, ms: Int = 300, soft: Float = 1f) = play(ms) { p ->
            View(if (p < 0.5) from else to, dx = if (p < 0.5) p * 20 else (1 - p) * 20, hand = sin(p * PI), soft = soft)
        }

        /** Another card slides over the one lying there; no hand is seen. */
        fun slideOver(from: Int, to: Int, ms: Int) = play(ms) { p -> View(from, hand = -p, dx = to.toDouble()) }

        fun pause(ms: Int) { time += ms }

        private fun picture(view: View): LumaGrid = LumaGrid.of { column, row ->
            val covered = row > LumaGrid.ROWS * (1 - view.hand)
            val spot = view.glare && column in 4..9 && row in 3..7
            val value = when {
                view.hand < 0 -> texture(if (row < -view.hand * LumaGrid.ROWS) view.dx.toInt() else view.card!!, column.toDouble(), row.toDouble())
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

    // --- One picture for every card --------------------------------------------------------------------

    @Test fun `a card is taken once, at once, however long it stays`() {
        val stage = stage { rest(null, 300); swap(null, 1); rest(1, 5000) }
        assertEquals(1, stage.new)
        assertTrue("took ${stage.takenAt[0] - 10_600} ms", stage.takenAt[0] - 10_600 <= 100)
    }

    @Test fun `different cards are each taken`() {
        val stage = stage { rest(1); swap(1, 2); rest(2); swap(2, 3); rest(3) }
        assertEquals(3, stage.new)
        assertEquals("each is a card of its own", 3, stage.takes.map { it.card }.distinct().size)
    }

    @Test fun `copies in a row are each taken, even when they land a little off`() {
        val stage = stage { rest(1); swap(1, 1); rest(1); swap(1, 1); play(1200) { View(1, dx = 5.0, dy = -4.0) } }
        assertEquals(3, stage.new)
    }

    @Test fun `a different card is noticed even without seeing the swap`() = assertEquals(2, stage { rest(1); rest(2) }.new)

    @Test fun `a card that slides over the last one is taken once it has arrived`() {
        for (ms in listOf(150, 300, 1000)) {
            val stage = stage { rest(1); slideOver(1, 2, ms); rest(2) }
            assertEquals("within $ms ms", 2, stage.new)
        }
    }

    @Test fun `keeps up with more than two cards a second`() {
        for ((swap, rest) in listOf(200 to 200, 200 to 140, 300 to 140)) {
            val stage = stage {
                rest(null, 300)
                for (card in 1..10) { swap(card - 1, card, swap); rest(card, rest) }
                rest(10, 500)
            }
            assertEquals("$swap ms to swap, $rest ms at rest", 10, stage.new)
            assertEquals(10, stage.takes.filter { it.kind == Take.Kind.NEW }.distinctBy { it.card }.size)
        }
    }

    @Test fun `keeps up with copies of the same card, too`() {
        val stage = stage { for (copy in 1..8) { swap(7, 7, 270); rest(7, 200) } }
        assertEquals(8, stage.new)
    }

    // --- And only one ----------------------------------------------------------------------------------

    @Test fun `a nudge, a finger, glare or other light is not another card`() {
        assertEquals("nudge", 1, stage { rest(1); play(250) { p -> View(1, dx = 2 * p, dy = p) }; play(1500) { View(1, dx = 2.0, dy = 1.0) } }.new)
        assertEquals("finger", 1, stage { rest(1); play(800) { View(1, hand = 0.2) }; rest(1) }.new)
        assertEquals("glare", 1, stage { rest(1); play(2000) { View(1, glare = true) }; rest(1) }.new)
        assertEquals("light", 1, stage { rest(1); play(1500) { p -> View(1, light = 1 - 0.5 * p) }; play(500) { View(1, light = 0.5) } }.new)
    }

    @Test fun `a card that slides into place is taken once`() {
        val stage = stage { play(500) { p -> View(1, dx = 10 * (1 - p), dy = 6 * (1 - p), hand = 0.2) }; rest(1, 1500) }
        assertEquals(1, stage.new)
    }

    @Test fun `a shaky hand or slow drifting doesn't count twice`() {
        assertEquals(1, stage { play(4000) { p -> View(1, dx = 1.5 * sin(p * 60), dy = 1.2 * sin(p * 47)) } }.new)
        assertEquals(1, stage { rest(1); play(5000) { p -> View(1, dx = 9 * p, dy = 5 * p) } }.new)
    }

    @Test fun `a card taken away leaves nothing to take`() {
        val stage = stage { rest(1); play(500) { p -> View(1, dx = 14 * p, hand = 0.3 + 0.5 * p) }; rest(null, 1500) }
        assertEquals(1, stage.new)
    }

    @Test fun `an empty table is looked at once and then left alone`() {
        val stage = stage { rest(null, 6000) }
        assertEquals(0, stage.new)
        assertTrue("${stage.takes.size} pictures", stage.takes.size <= 1)
        assertTrue("${stage.checks} checks", stage.checks <= 8)
    }

    // --- Sharp ------------------------------------------------------------------------------------------

    @Test fun `waits for a sharp picture, but not for long`() {
        val focusing = stage { play(200) { View(1, soft = 9f) }; rest(1) }
        assertEquals(1, focusing.new)
        assertTrue("taken after ${focusing.takenAt[0] - 10_000} ms", focusing.takenAt[0] - 10_000 in 180..280)
        val blurry = stage { play(3000) { View(1, soft = 9f) } }
        assertEquals(1, blurry.new)
        assertTrue("taken after ${blurry.takenAt[0] - 10_000} ms", blurry.takenAt[0] - 10_000 in 250..450)
    }

    @Test fun `a card that is gone before it gets sharp counts all the same`() {
        for (rest in listOf(100, 165, 230)) {
            val stage = stage {
                rest(null, 300)
                for (card in 1..6) { swap(card - 1, card, 230, soft = 6f); play(rest) { View(card, soft = 6f) } }
                rest(null, 600)
            }
            assertEquals("$rest ms each", 6, stage.new)
            assertEquals("each is a card of its own", 6, stage.takes.filter { it.kind == Take.Kind.NEW }.map { it.card }.distinct().size)
            assertTrue("there is a picture for each", stage.takes.filter { it.useKept }.all { take -> stage.kept.any { it.card == take.card } })
        }
        val gone = stage { swap(null, 1, soft = 6f); play(130) { View(1, soft = 6f) }; swap(1, 2); rest(2) }
        assertEquals(listOf(true, false), gone.takes.map { it.useKept })
    }

    @Test fun `keeps the sharpest picture`() {
        val clearing = stage { play(99) { View(1, soft = 9f) }; play(66) { View(1, soft = 5f) }; play(500) { View(1, soft = 7f) } }
        assertEquals("first the blurred one, then the better one", 2, clearing.kept.size)
        assertTrue("it didn't get better than that", clearing.takes.single().useKept)
        val sharp = stage { play(99) { View(1, soft = 9f) }; rest(1) }
        assertFalse("a sharp one came after all", sharp.takes.single().useKept)
        assertEquals("nothing to keep when it is sharp at once", 0, stage { rest(1) }.kept.size)
    }

    @Test fun `gets used to pictures that are never quite sharp`() {
        val waited = ArrayList<Long>()
        stage {
            for (card in 1..5) {
                swap(card - 1, card, soft = 4f)
                val put = time
                play(700) { View(card, soft = 4f) }
                waited += takenAt.last() - put
            }
            assertEquals(5, new)
        }
        assertTrue("$waited", waited.first() > 200 && waited.drop(2).all { it <= 100 })
    }

    @Test fun `takes another picture when it gets sharper later`() {
        val stage = stage { play(600) { View(1, soft = 9f) }; rest(1, 1500) }
        assertEquals(listOf(Take.Kind.NEW, Take.Kind.MORE), stage.kinds())
        assertEquals(stage.takes[0].card, stage.takes[1].card)
    }

    // --- When the edges can't be seen -----------------------------------------------------------------------

    @Test fun `without edges a picture is taken silently, once`() {
        val stage = stage { play(3000) { View(1, edges = false) } }
        assertEquals(listOf(Take.Kind.SILENT), stage.kinds())
        assertTrue(stage.takenAt[0] - 10_000 < 400)
    }

    @Test fun `the same card counts as soon as its edges can be seen`() {
        val stage = stage { play(700) { View(1, edges = false) }; rest(1, 1000) }
        assertEquals(listOf(Take.Kind.SILENT, Take.Kind.NEW), stage.kinds())
        assertEquals("it is still the same card", 1, stage.takes.map { it.card }.distinct().size)
    }

    // --- More pictures of the same card --------------------------------------------------------------------------

    @Test fun `a card that was recognized without its edges doesn't count again`() {
        val stage = stage { play(600) { View(1, edges = false) } }
        assertEquals(listOf(Take.Kind.SILENT), stage.kinds())
        stage.shutter.recognized(stage.takes.single().card)
        stage.rest(1, 1500)
        assertEquals("now its edges can be seen", 0, stage.new)
        assertEquals("it lies there like any other", stage.takes[0].card, stage.shutter.restingCard(300))
        stage.swap(1, 2)
        stage.rest(2)
        assertEquals(1, stage.new)
    }

    @Test fun `takes more pictures of a card while they are wanted and it is there`() {
        val stage = stage { rest(1, 500); shutter.wantMore(takes[0].card); rest(1, 3000) }
        assertEquals(Take.Kind.NEW, stage.kinds()[0])
        val more = stage.kinds().drop(1)
        assertTrue("$more", more.all { it == Take.Kind.MORE } && more.size in 2..4)
        val gone = stage { rest(1, 300); swap(1, 2); shutter.wantMore(takes[0].card); rest(2, 1000) }
        assertTrue(gone.takes.none { it.kind == Take.Kind.MORE })
    }

    @Test fun `knows when a card is left lying`() {
        val stage = stage { rest(1, 200) }
        assertEquals("too early", null, stage.shutter.restingCard(250))
        stage.rest(1, 300)
        assertEquals(stage.takes.single().card, stage.shutter.restingCard(250))
        stage.swap(1, 2, 200)
        assertEquals("somebody is at it", null, stage.shutter.restingCard(250))
        assertEquals("that may not even be a card", null, stage { play(1500) { View(1, edges = false) } }.shutter.restingCard(250))
    }

    @Test fun `takes nothing while there is no room for pictures, and catches up afterwards`() {
        val stage = stage { shutter.ready = false; rest(1, 600) }
        assertEquals(0, stage.takes.size)
        stage.shutter.ready = true
        stage.rest(1, 200)
        assertEquals(1, stage.new)
    }

    // --- Breaks --------------------------------------------------------------------------------------------------

    @Test fun `after a break, a card in the same place is still the same`() {
        val stage = stage { rest(1); pause(8_000); rest(1, 1500) }
        assertEquals(1, stage.takes.size)
    }

    @Test fun `after a break, anything else may be the same card seen from another angle`() {
        val stage = stage { rest(1); pause(8_000); play(1500) { View(1, dx = 9.0, dy = -8.0) } }
        assertEquals(listOf(Take.Kind.NEW, Take.Kind.AFTER_BREAK), stage.kinds())
        // From then on, everything is as usual.
        val next = stage { rest(1); pause(8_000); rest(2); swap(2, 2); rest(2) }
        assertEquals(listOf(Take.Kind.NEW, Take.Kind.AFTER_BREAK, Take.Kind.NEW), next.kinds())
    }

    @Test fun `goes on when the camera restarts its clock`() {
        val stage = stage { rest(1); swap(1, null); rest(null, 300); pause(-9_000); rest(2, 1000) }
        assertEquals(2, stage.takes.count { it.kind == Take.Kind.NEW || it.kind == Take.Kind.AFTER_BREAK })
    }

    // --- Blinking -------------------------------------------------------------------------------------------------

    @Test fun `the blinking light isn't another card, and the next one isn't missed`() {
        val stage = stage {
            rest(1, 600)
            shutter.otherLight = true
            play(300) { View(4) } // it looks like something else entirely
            shutter.otherLight = false
            play(66) { View(4) } // the light takes a moment to go out
            rest(1, 300); swap(1, 1); rest(1, 600)
        }
        assertEquals(listOf(Take.Kind.NEW, Take.Kind.NEW), stage.kinds())
        assertFalse(stage.takes[0].card == stage.takes[1].card)
    }

    @Test fun `notices in the blinking light, too, when somebody reaches for the next card`() {
        val stage = stage { rest(1, 600) }
        stage.shutter.otherLight = true
        stage.play(99) { View(1, light = 0.5 + it) } // the light comes on
        stage.play(200) { View(1, light = 1.5, glare = true) }
        assertEquals(stage.takes.single().card, stage.shutter.restingCard(300))
        stage.play(200) { View(1, dx = it * 20, light = 1.5, hand = it) }
        assertEquals(null, stage.shutter.restingCard(300))
    }
}

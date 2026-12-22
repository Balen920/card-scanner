package cardscanner.core

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExaminationTest {
    private val identifier = Identifier(SampleCards.catalog)
    private val pikachu = CardText.pokemon("Pikachu", "G SVI EN 063/198")
    private val copter = CardText.magic2016("Smuggler's Copter", "235/264", "KLD")
    private val bolt = CardText.magic2009("Lightning Bolt", "146/249")
    private val boltNoNumber = bolt.filterNot { "Wizards" in it.text }

    private val near = Wear(emptyList(), emptyList())
    private val light = Wear(listOf(30f, 30f), emptyList())

    private fun start(switches: Switches = Switches()) = Examination(identifier.start(switches.game), switches)

    /** The card in the light of the room, or with the phone's light shining on it. Foil answers that with colors of its own. */
    private fun photograph(lit: Boolean = false, foil: Boolean = false, seed: Long = 1): TestCard.Photo {
        val card = TestCard(TestCard.YELLOW)
        card.scene.light { tone, x, y ->
            val angle = if (lit) 1.2f else 0f
            val through = if (foil && x in 0f..63f && y in 0f..88f) tone.light / 200 else 0f
            val wave = (x * cos(0.6f) + y * sin(0.6f)) / 5 + angle
            val gain = if (lit) 0.75f + 0.5f / (1 + (hypot(x - 30, y - 40) / 40).let { it * it }) else 1f
            Tone(
                (tone.light + through * 45 * sin(wave) * cos(y / 4 - angle)) * gain,
                128 + (tone.blue - 128 + through * 28 * sin(wave * 1.3f)) * gain, 128 + (tone.red - 128 + through * 28 * cos(wave * 0.8f + angle)) * gain,
            )
        }
        return card.photograph(scale = 8f, dx = 1f, blur = 0.6f, seed = seed)
    }

    /** Adds a picture in which text recognition always finds [text], and says what it was given to read. */
    private fun Examination.add(photo: TestCard.Photo, text: List<OcrLine>, wear: Wear? = near, frame: CardFrame? = CardFrame.of(photo.outline)): List<String> {
        val pages = ArrayList<String>()
        add(photo.picture, photo.outline, frame, { pages += if (it is CloseUp) "close-up" else "whole"; text }, { wear })
        return pages
    }

    @Test fun `one good picture is enough`() {
        val card = start()
        assertEquals(listOf("whole"), card.add(photograph(), CardText.magic2024("Zimone, All-Questioning", "0241", "DSK")))
        assertEquals(14, card.match?.printing?.id)
        assertEquals(Condition.NM, card.look.wear?.condition)
        assertFalse(card.wantsMore)
        assertFalse("it is only sold one way", card.wantsLight)
    }

    @Test fun `a doubtful card wants another picture, which then settles it`() {
        val card = start()
        assertTrue("close-up" in card.add(photograph(), boltNoNumber))
        assertFalse(card.match!!.certain)
        assertTrue(card.wantsMore)
        assertEquals(listOf("whole"), card.add(photograph(seed = 2), bolt))
        assertEquals(4, card.match?.printing?.id)
        assertTrue(card.match!!.certain)
        assertFalse(card.wantsMore)
    }

    @Test fun `once it is known, other pictures aren't read anymore`() {
        val card = start()
        card.add(photograph(), pikachu)
        assertEquals(emptyList<String>(), card.add(photograph(seed = 2), copter))
        assertEquals(105, card.match?.printing?.id)
    }

    @Test fun `wear needs a second look, unless it is set anyway`() {
        val card = start()
        card.add(photograph(), pikachu, light)
        assertEquals("better than nothing", Condition.LP, card.look.wear?.condition)
        assertTrue(card.wantsMore)
        card.add(photograph(seed = 2), pikachu, light)
        assertEquals(Condition.LP, card.look.wear?.condition)
        assertFalse(card.wantsMore)

        val fixed = start(Switches(condition = Condition.HP))
        fixed.add(photograph(), pikachu, light)
        assertNull(fixed.look.wear)
        assertFalse(fixed.wantsMore)
    }

    @Test fun `the phone's light tells foil from ordinary cards`() {
        for (foil in listOf(true, false)) {
            val card = start()
            card.add(photograph(foil = foil), pikachu)
            assertTrue(card.wantsLight)
            assertNull(card.look.shine)
            card.addLit(photograph(foil = foil, seed = 2).picture)
            assertNull("the light isn't on yet", card.look.shine)
            assertTrue(card.wantsLight)
            for (seed in 3L..4L) card.addLit(photograph(lit = true, foil = foil, seed = seed).picture)
            assertNotNull(card.look.shine)
            assertFalse(card.wantsLight)
            assertEquals(if (foil) "Reverse Holofoil" else "Normal", Finishes.guess(card.match!!.printing.prices, card.look)?.price?.finish)
        }
    }

    @Test fun `no light when it can't help`() {
        assertFalse("the switch decides", start(Switches(foil = false)).apply { add(photograph(), pikachu) }.wantsLight)
        assertFalse("nobody knows where the card is", start().apply { add(photograph(), pikachu, frame = null) }.wantsLight)
        val marked = copter.map { OcrLine(it.text, it.left, it.top, it.right, it.bottom, true.takeIf { _ -> "KLD" in it.text }) }
        val card = start().apply { add(photograph(), marked) }
        assertFalse("the card says so itself", card.wantsLight)
        assertEquals(true, card.look.mark)
        assertFalse("it wasn't recognized", start().apply { add(photograph(), emptyList()) }.wantsLight)
    }

    @Test fun `without edges it is only read`() {
        val card = start()
        card.add(photograph(), pikachu, frame = null)
        assertEquals(105, card.match?.printing?.id)
        assertNull(card.look.wear)
        assertFalse(card.wantsMore)
    }
}

package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentificationTest {
    private val identifier = Identifier(SampleCards.catalog)

    private fun List<OcrLine>.marked(mark: Boolean?) = map { OcrLine(it.text, it.left, it.top, it.right, it.bottom, mark.takeIf { _ -> "KLD" in it.text }) }
    private val copter = CardText.magic2016("Smuggler's Copter", "235/264", "KLD").marked(false)
    private val bolt = CardText.magic2009("Lightning Bolt", "146/249")
    private val boltNoNumber = bolt.filterNot { "Wizards" in it.text }
    private val pikachu = CardText.pokemon("Pikachu", "G SVI EN 063/198")

    /** Goes through all attempts, reading [text] in each of them, and says which ones there were. */
    private fun identify(pictures: Int = 1, lock: Game? = null, text: (Attempt) -> List<OcrLine>): Pair<Identification, List<Attempt>> {
        val card = identifier.start(lock)
        val attempts = ArrayList<Attempt>()
        while (true) {
            val attempt = card.next(pictures) ?: break
            attempts += attempt
            card.read(text(attempt))
            assertTrue("never comes to an end", attempts.size < 20)
        }
        return card to attempts
    }

    private fun Attempt.show() = "${kind.name.lowercase()} $picture"

    @Test fun `a card that can be read well needs one look`() {
        for ((text, id) in listOf(copter to 10, pikachu to 105)) {
            val (card, attempts) = identify { text }
            assertEquals(id, card.match?.printing?.id)
            assertTrue(card.isSure)
            assertEquals(1, attempts.size)
        }
    }

    @Test fun `small print that can't be read gets a closer look`() {
        val (card, attempts) = identify { if (it.kind == Attempt.Kind.WHOLE) boltNoNumber else bolt }
        assertEquals(listOf("whole 0", "close_up 0"), attempts.map { it.show() })
        assertEquals(4, card.match?.printing?.id)
        assertTrue(card.isSure)
    }

    @Test fun `another picture of the same card helps, too`() {
        val (card, attempts) = identify(pictures = 2) { if (it.picture == 0) boltNoNumber else bolt }
        assertEquals(listOf("whole 0", "close_up 0", "whole 1"), attempts.map { it.show() })
        assertTrue(card.isSure)
    }

    @Test fun `a picture that is taken later is used as well`() {
        val card = identifier.start(null)
        while (true) { card.next(1) ?: break; card.read(boltNoNumber) }
        assertFalse(card.isSure)
        assertEquals("whole 1", card.next(2)?.show())
        card.read(bolt)
        assertTrue(card.isSure)
        assertNull(card.next(2))
    }

    @Test fun `a card without a readable number is a guess`() {
        val (card, attempts) = identify { boltNoNumber }
        assertEquals("Lightning Bolt", card.match?.printing?.name?.display)
        assertFalse(card.isSure)
        assertEquals("the name was read, so it isn't upside down", listOf("whole 0", "close_up 0"), attempts.map { it.show() })
    }

    @Test fun `a card that lies upside down is turned around`() {
        val garbage = listOf(CardText.line("uoɐdo", 0.95f), CardText.line("ɟ/ɟ", 0.1f))
        val (card, attempts) = identify { if (it.kind == Attempt.Kind.UPSIDE_DOWN) copter else garbage }
        assertEquals(listOf("whole 0", "close_up 0", "upside_down 0"), attempts.map { it.show() })
        assertEquals(10, card.match?.printing?.id)
        assertTrue(card.isSure)
    }

    @Test fun `a foreign card is recognized by set and number, but only as a guess`() {
        val (card, _) = identify { CardText.magic2016("Luftschiff der Diebe", "235/264", "KLD") }
        assertEquals(10, card.match?.printing?.id)
        assertFalse(card.isSure)
    }

    @Test fun `nothing to read, nothing recognized`() {
        val (card, attempts) = identify { emptyList() }
        assertNull(card.match)
        assertFalse(card.isSure)
        assertEquals(3, attempts.size)
    }

    @Test fun `only looks for the chosen game`() {
        assertNull(identify(lock = Game.POKEMON) { copter }.first.match)
        assertEquals(105, identify(lock = Game.POKEMON) { pikachu }.first.match?.printing?.id)
    }

    @Test fun `passes on what the foil mark says`() {
        for (mark in listOf(true, false, null)) assertEquals(mark, identify { copter.marked(mark) }.first.mark)
    }

    @Test fun `a new Magic card gets a second look when only its mark can't be read`() {
        val (card, attempts) = identify { copter.marked(if (it.kind == Attempt.Kind.WHOLE) null else true) }
        assertEquals(listOf("whole 0", "close_up 0"), attempts.map { it.show() })
        assertEquals(true, card.mark)
    }
}

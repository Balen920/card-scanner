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

    private fun Attempt.show() = "${if (closeUp) "close-up" else "whole"} $picture${if (upsideDown) " upside down" else ""}"

    /** What text recognition makes of text that stands on its head. */
    private val garbage = listOf(CardText.line("uoɐdo", 0.95f), CardText.line("ɟ/ɟ", 0.1f))

    @Test fun `a card that can be read well needs one look`() {
        for ((text, id) in listOf(copter to 10, pikachu to 105)) {
            val (card, attempts) = identify { text }
            assertEquals(id, card.match?.printing?.id)
            assertTrue(card.isSure)
            assertEquals(1, attempts.size)
        }
    }

    @Test fun `small print that can't be read gets a closer look`() {
        val (card, attempts) = identify { if (it.closeUp) bolt else boltNoNumber }
        assertEquals(listOf("whole 0", "close-up 0"), attempts.map { it.show() })
        assertEquals(4, card.match?.printing?.id)
        assertTrue(card.isSure)
    }

    @Test fun `another picture of the same card helps, too`() {
        val (card, attempts) = identify(pictures = 2) { if (it.picture == 0) boltNoNumber else bolt }
        assertEquals(listOf("whole 0", "close-up 0", "whole 1"), attempts.map { it.show() })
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
        assertEquals("the name was read, so it isn't upside down", listOf("whole 0", "close-up 0"), attempts.map { it.show() })
    }

    @Test fun `a card that lies upside down is turned around`() {
        val (card, attempts) = identify { if (it.upsideDown) copter else garbage }
        assertEquals(listOf("whole 0", "whole 0 upside down"), attempts.map { it.show() })
        assertEquals(10, card.match?.printing?.id)
        assertTrue(card.isSure)
        assertTrue(card.isUpsideDown)
    }

    @Test fun `even if its text resembles a name that way`() {
        val (card, attempts) = identify { if (it.upsideDown) copter else listOf(CardText.line("P1kaebu", 0.05f)) }
        assertEquals(listOf("whole 0", "whole 0 upside down"), attempts.map { it.show() })
        assertEquals(10, card.match?.printing?.id)
        assertTrue(card.isUpsideDown)
    }

    @Test fun `a set code is enough to know that a foreign card isn't upside down`() {
        val foreign = CardText.magic2016("Luftschiff der Diebe", "235/264", "KLD")
        assertEquals(listOf("whole 0", "close-up 0"), identify { if (it.upsideDown) garbage else foreign }.second.map { it.show() })
        val (card, attempts) = identify { if (it.upsideDown) foreign else garbage }
        assertEquals(listOf("whole 0", "whole 0 upside down", "close-up 0 upside down"), attempts.map { it.show() })
        assertTrue(card.isUpsideDown)
        assertEquals(10, card.match?.printing?.id)
    }

    @Test fun `the next card probably lies the same way round`() {
        identify { if (it.upsideDown) copter else garbage }
        assertEquals(listOf("whole 0 upside down"), identify { if (it.upsideDown) pikachu else garbage }.second.map { it.show() })
        identify { emptyList() } // says nothing about it
        assertEquals(listOf("whole 0 upside down", "whole 0"), identify { if (it.upsideDown) garbage else pikachu }.second.map { it.show() })
        assertEquals(listOf("whole 0"), identify { if (it.upsideDown) garbage else copter }.second.map { it.show() })
    }

    @Test fun `text says which way round a card lies`() {
        assertFalse(identify { if (it.upsideDown) garbage else copter }.first.isUpsideDown)
        assertFalse("nobody knows", identify { garbage }.first.isUpsideDown)
        val turned = pikachu.map { OcrLine(it.text, it.left, it.top, it.right, it.bottom, turned = true) }
        assertTrue("some can read it like that, too", identify { turned }.first.isUpsideDown)
        assertFalse("one stray line doesn't matter", Identifier(SampleCards.catalog).start(null).apply { next(1); read(pikachu.drop(1) + turned.take(1)) }.isUpsideDown)
    }

    @Test fun `once that is known, it is only looked at that way`() {
        val (card, attempts) = identify(pictures = 2) { if (!it.upsideDown) garbage else if (it.closeUp && it.picture == 1) bolt else boltNoNumber }
        assertEquals(
            listOf("whole 0", "whole 0 upside down", "close-up 0 upside down", "whole 1 upside down", "close-up 1 upside down"), attempts.map { it.show() },
        )
        assertEquals(4, card.match?.printing?.id)
        val (marked, looks) = Identifier(SampleCards.catalog).let { other ->
            val copy = other.start(null)
            val tried = ArrayList<String>()
            while (true) {
                val attempt = copy.next(1) ?: break
                tried += attempt.show()
                copy.read(if (!attempt.upsideDown) garbage else copter.marked(if (attempt.closeUp) true else null))
            }
            copy to tried
        }
        assertEquals("for the foil mark", listOf("whole 0", "whole 0 upside down", "close-up 0 upside down"), looks)
        assertEquals(true, marked.mark)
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
        assertEquals(listOf("whole 0", "whole 0 upside down", "close-up 0", "close-up 0 upside down"), attempts.map { it.show() })
    }

    @Test fun `only looks for the chosen game`() {
        assertNull(identify(lock = Game.POKEMON) { copter }.first.match)
        assertEquals(105, identify(lock = Game.POKEMON) { pikachu }.first.match?.printing?.id)
    }

    @Test fun `passes on what the foil mark says`() {
        for (mark in listOf(true, false, null)) assertEquals(mark, identify { copter.marked(mark) }.first.mark)
    }

    @Test fun `a new Magic card gets a second look when only its mark can't be read`() {
        val (card, attempts) = identify { copter.marked(if (it.closeUp) true else null) }
        assertEquals(listOf("whole 0", "close-up 0"), attempts.map { it.show() })
        assertEquals(true, card.mark)
    }
}

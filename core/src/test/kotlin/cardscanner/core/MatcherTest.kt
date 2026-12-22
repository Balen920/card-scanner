package cardscanner.core

import cardscanner.core.CardText.line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatcherTest {
    private val catalog = SampleCards.catalog
    private val reader = CardReader(catalog)
    private val matcher = Matcher(catalog)

    private fun match(vararg pictures: List<OcrLine>, lock: Game? = null) =
        matcher.resolve(pictures.map { reader.read(it, lock) })

    private fun assertSure(id: Int, match: CardMatch?) {
        assertEquals(id, match?.printing?.id)
        assertTrue("should be sure about ${match?.printing}", match!!.certain)
    }

    private fun assertUnsure(id: Int, match: CardMatch?) {
        assertEquals(id, match?.printing?.id)
        assertFalse("should be unsure about ${match?.printing}", match!!.certain)
    }

    private fun without(lines: List<OcrLine>, vararg containing: String) =
        lines.filter { line -> containing.none { it in line.text } }

    // --- The card shows which printing it is ---------------------------------------------------

    @Test fun `set code and number tell a showcase version from the ordinary one`() {
        assertSure(12, match(CardText.magic2024("Come Back Wrong", "0309", "DSK")))
        assertSure(11, match(CardText.magic2024("Come Back Wrong", "0086", "DSK")))
    }

    @Test fun `the number alone is enough when only one printing has it`() {
        assertSure(11, match(without(CardText.magic2024("Come Back Wrong", "0086", "DSK"), "DSK")))
    }

    @Test fun `older Magic goes by number, not by The List reprint with the same number`() {
        assertSure(4, match(CardText.magic2009("Lightning Bolt", "146/249")))
        assertSure(5, match(CardText.magic2009("Lightning Bolt", "149/249")))
    }

    @Test fun `the set total tells apart two old printings with the same number`() {
        val noYear = CardText.magic2009("Dragonstorm", "85/143").map { OcrLine(it.text.replace("1993-2009 ", ""), it.left, it.top, it.right, it.bottom) }
        assertSure(20, match(noYear))
        assertSure(22, match(CardText.magic2009("Dragonstorm", "85/249")))
    }

    @Test fun `the number finds the right Pokemon when its logo word was not read`() {
        assertSure(103, match(CardText.pokemon("Charizard", "G OBF EN 125/197")))
        assertSure(107, match(CardText.pokemon("Lugia", "F 186/195")))
        assertSure(108, match(CardText.pokemon("Mew", "F TG17/TG30")))
    }

    // --- Only part of the name is read ---------------------------------------------------------------

    private val evolutions = { cards: CatalogText -> cards.set(Game.POKEMON, "EVO", "XY - Evolutions", "2016-11-02") }

    private fun matchAmong(name: String, bottom: String, cards: CatalogText.() -> Unit): CardMatch? {
        val own = CatalogText().apply(cards).build()
        val picture = CardReader(own).read(CardText.pokemon(name, bottom))
        return Matcher(own).resolve(listOf(picture, picture))
    }

    @Test fun `number and set total beat a perfect name that is only part of the card's own`() {
        // "Team Rocket's" is small print and "ex" a logo, so all that is read is "Mewtwo".
        assertSure(2, matchAmong("Mewtwo", "I DRI EN 081/182") {
            card(1, evolutions(this), "Mewtwo", "51/108", "Holofoil" to 300)
            val rivals = set(Game.POKEMON, "DRI", "SV10: Destined Rivals", "2025-05-30")
            card(2, rivals, "Team Rocket's Mewtwo ex", "081/182", "Holofoil" to 900, aliases = listOf("Team Rocket's Mewtwo"))
            card(3, rivals, "Team Rocket's Wobbuffet", "082/182", "Normal" to 10)
        })
    }

    @Test fun `a golden EX that isn't read doesn't turn a card into its neighbour`() {
        assertSure(2, matchAmong("Mewtwo", "52/108") {
            val set = evolutions(this)
            card(1, set, "Mewtwo", "51/108", "Holofoil" to 300)
            card(2, set, "Mewtwo EX", "52/108", "Holofoil" to 900)
        })
    }

    @Test fun `one digit off is not certain when a similar card has exactly that number`() {
        val match = matchAmong("Blastoise E", "21/108") {
            val set = evolutions(this)
            card(1, set, "Blastoise", "22/108", "Holofoil" to 300)
            card(2, set, "Blastoise GX", "21/108", "Holofoil" to 900)
        }!!
        assertFalse("was sure about ${match.printing}", match.certain && match.printing.id == 1)
    }

    @Test fun `one digit off is still good enough when the other card is nothing like it`() {
        assertSure(1, matchAmong("Blastoise", "21/108") {
            val set = evolutions(this)
            card(1, set, "Blastoise", "22/108", "Holofoil" to 300)
            card(2, set, "Voltorb", "21/108", "Normal" to 10)
        })
    }

    // --- The name can't be matched at all ------------------------------------------------------------

    private fun inGerman(lines: List<OcrLine>) =
        lines.map { OcrLine(it.text.replace("EN", "DE"), it.left, it.top, it.right, it.bottom) }

    @Test fun `a card in another language is found by its set and number, but flagged`() {
        val card = inGerman(CardText.magic2024("Falsch zurückgekehrt", "0086", "DSK"))
        assertUnsure(11, match(card, card))
        assertNull("once is not enough without a name", match(card))
    }

    @Test fun `so is a Lorcana card in another language`() {
        val card = CardText.lorcana("DIE EISKÖNIGIN", "Herrscherin", "41/204 • DE • 1")
        assertUnsure(201, match(card, card, card))
    }

    @Test fun `a clear name beats a number that belongs to another card`() {
        val card = CardText.magic2024("Lightning Bolt", "0086", "DSK")
        assertEquals("Lightning Bolt", match(card, card, card)!!.printing.name.display)
    }

    @Test fun `pictures that show different numbers settle nothing without a name`() {
        fun card(number: String) = inGerman(CardText.magic2024("Falsch zurückgekehrt", number, "DSK"))
        assertNull("two different cards", match(card("0086"), card("0241"), card("0086"), card("0241")))
        assertUnsure(11, match(card("0086"), card("0241"), card("0086")))
    }

    @Test fun `Pokemon promo number`() {
        assertSure(109, match(CardText.pokemon("Pikachu", "SWSH020")))
    }

    @Test fun `Lorcana number and set`() {
        assertSure(202, match(CardText.lorcana("ELSA", "Spirit of Winter", "42/204 • EN • 1")))
        assertSure(203, match(CardText.lorcana("ELSA", "Spirit of Winter", "207/204 • EN • 1")))
        assertSure(206, match(CardText.lorcana("ELSA", null, "42/204 • EN • 2")))
    }

    @Test fun `a card with only one printing needs no number`() {
        assertSure(10, match(without(CardText.magic2016("Smuggler's Copter", "235/264", "KLD"), "235", "KLD")))
    }

    @Test fun `a badly read name is rescued by set and number`() {
        assertSure(19, match(CardText.magic2024("Slxckshet Shaw-Qff", "0146", "OTJ")))
    }

    // --- Several pictures of the same card -----------------------------------------------------

    @Test fun `name from one picture, number from the next`() {
        val card = CardText.magic2024("Come Back Wrong", "0309", "DSK")
        assertSure(12, match(card.take(2), card.drop(6)))
    }

    @Test fun `one misread number is outvoted`() {
        val right = CardText.pokemon("Pikachu", "G SVI EN 063/198")
        val wrong = CardText.pokemon("Pikachu", "058/102")
        assertSure(105, match(right, wrong, right))
    }

    // --- The card doesn't show it, or it can't be read -------------------------------------------

    @Test fun `without a number the cheapest ordinary printing is the best guess, and marked unsure`() {
        assertUnsure(5, match(without(CardText.magic2009("Lightning Bolt", "146/249"), "Wizards")))
    }

    @Test fun `a number that fits no printing of the name is ignored`() {
        assertUnsure(105, match(CardText.pokemon("Pikachu", "777/778")))
    }

    @Test fun `old cards without a number are matched to sets without numbers`() {
        assertUnsure(3, match(CardText.magicOld("Lightning Bolt")))
    }

    @Test fun `the copyright year narrows it down`() {
        assertUnsure(3, match(CardText.magicOld("Lightning Bolt", "© 1995 Wizards of the Coast, Inc.")))
        assertUnsure(2, match(CardText.magicOld("Lightning Bolt", "© 1994 Wizards of the Coast, Inc.")))
    }

    @Test fun `two printings that look the same up close stay unsure`() {
        // Base Set and its rare Shadowless version share name and number.
        assertUnsure(101, match(CardText.pokemon("Charizard", "4/102 ★", copyright = "©1999 Wizards.")))
    }

    @Test fun `set code without a number is sure only when the set has one version`() {
        assertSure(16, match(without(CardText.magic2024("Dollmaker's Shop", "0004", "DSK"), "0004")))
        assertUnsure(11, match(without(CardText.magic2024("Come Back Wrong", "0086", "DSK"), "0086")))
    }

    // --- Not a card we know ------------------------------------------------------------------------

    @Test fun `text that is not a known card gives nothing`() {
        assertNull(match(emptyList()))
        assertNull(match(CardText.RULES.mapIndexed { i, text -> line(text, 0.3f + i * 0.1f) }))
        assertNull(match(listOf(line("Ultra PRO Deck Protector", 0.1f), line("100 count", 0.2f))))
        assertNull(match(CardText.magicOld("Black Lotus")))
        assertNull(match(listOf(line("Terr", 0.05f))))
    }

    @Test fun `a foreign card with a matching number is not mistaken for another card`() {
        assertNull(match(CardText.magic2024("Komm falsch zurück", "0086", "DSK")))
    }

    @Test fun `locking to a game never returns another game`() {
        assertNull(match(CardText.pokemon("Pikachu", "G SVI EN 063/198"), lock = Game.LORCANA))
        assertSure(105, match(CardText.pokemon("Pikachu", "G SVI EN 063/198"), lock = Game.POKEMON))
    }

    @Test fun `counts how many pictures agree`() {
        val card = CardText.magic2024("Come Back Wrong", "0309", "DSK")
        assertEquals(1, match(card)!!.sightings)
        assertEquals(3, match(card, card, emptyList(), card)!!.sightings)
    }
}

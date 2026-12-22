package cardscanner.core

import cardscanner.core.CardText.line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardReaderTest {
    private val reader = CardReader(SampleCards.catalog)

    private fun read(lines: List<OcrLine>, lock: Game? = null) = reader.read(lines, lock)
    private fun Reading.top() = names.firstOrNull()?.name?.display
    private fun Reading.has(number: String, total: String? = null, set: String? = null, strong: Boolean? = null) =
        numbers.any { it.number == number && it.total == total && it.setCode == set && (strong == null || it.strong == strong) }

    @Test fun `Magic since 2023`() {
        val card = read(CardText.magic2024("Come Back Wrong", "0086", "DSK"))
        assertEquals("Come Back Wrong", card.top())
        assertTrue(card.names.first().score > 0.95f)
        assertTrue(card.has("86", strong = true))
        assertEquals(setOf("DSK"), card.setCodes)
        assertEquals(2024, card.year)
        assertFalse(card.illus)
    }

    @Test fun `Magic 2014 to 2023`() {
        val card = read(CardText.magic2016("Smuggler's Copter", "235/264", "KLD"))
        assertEquals("Smuggler's Copter", card.top())
        assertTrue(card.has("235", "264", strong = true))
        assertEquals(setOf("KLD"), card.setCodes)
    }

    @Test fun `Magic 1998 to 2014`() {
        val card = read(CardText.magic2009("Lightning Bolt", "146/249"))
        assertEquals("Lightning Bolt", card.top())
        assertTrue(card.has("146", "249", strong = true))
        assertEquals(2009, card.year)
        assertTrue(card.setCodes.isEmpty())
    }

    @Test fun `Magic before 1998 has a credit line but no number`() {
        val card = read(CardText.magicOld("Lightning Bolt", "© 1995 Wizards of the Coast, Inc. All rights reserved."))
        assertEquals("Lightning Bolt", card.top())
        assertTrue(card.numbers.isEmpty())
        assertEquals(1995, card.year)
        assertTrue(card.illus)
    }

    @Test fun `set code with the dot missing or misread`() {
        for (text in listOf("DSK EN MIRANDA MEEKS", "DSK*EN MIRANDA MEEKS", "DSK. EN MIRANDA", "DSK ★ EN MIRANDA", "DSKEN MIRANDA")) {
            assertEquals(text, setOf("DSK"), read(listOf(line(text, 0.955f))).setCodes)
        }
    }

    @Test fun `Pokemon number out of total`() {
        val card = read(CardText.pokemon("Pikachu", "G SVI EN 063/198"))
        assertEquals("Pikachu", card.top())
        assertTrue(card.has("63", "198", strong = true))
        assertTrue((card.hints[Game.POKEMON] ?: 0) >= 3)
    }

    @Test fun `Pokemon with stage, name and hit points on one line`() {
        assertEquals("Pikachu", read(listOf(line("BASIC Pikachu HP 60", 0.05f))).top())
        assertEquals("Charizard", read(listOf(line("Charizard 120 HP", 0.05f))).top())
    }

    @Test fun `Pokemon evolves-from line is not the name`() {
        val card = read(listOf(line("Evolves from Pikachu", 0.09f), line("Made in Japan", 0.97f)))
        assertTrue(card.names.none { it.score > 0.6f })
    }

    @Test fun `Pokemon special numbers`() {
        assertTrue(read(CardText.pokemon("Mew V", "F TG17/TG30")).has("TG17", "TG30", strong = true))
        assertTrue(read(CardText.pokemon("Pikachu", "SWSH020")).numbers.any { it.number == "SWSH20" })
        assertTrue(read(CardText.pokemon("Pikachu", "SVP EN 027")).numbers.any { it.number == "27" })
        assertTrue(read(CardText.pokemon("Charizard", "4/102 ★", copyright = "©1995, 96, 98 Nintendo, Creatures, GAMEFREAK. ©1999 Wizards.")).run {
            has("4", "102", strong = true) && year == 1999
        })
    }

    @Test fun `digits read as letters`() {
        assertTrue(read(listOf(line("O63/l98", 0.955f))).has("63", "198"))
        assertTrue(read(listOf(line("I25 / I97", 0.955f))).has("125", "197"))
        assertTrue(read(listOf(line("R OO86", 0.935f))).has("86"))
        assertTrue(read(listOf(line("S8/102", 0.955f))).has("58", "102"))
    }

    @Test fun `set code when the artist's name sticks to the language`() {
        assertEquals(setOf("DSK"), read(listOf(line("DSK•ENDANMURAYAMASCOTT", 0.95f))).setCodes)
        assertEquals(setOf("KLD"), read(listOf(line("KLD★DEEYTANZANA", 0.95f))).setCodes)
    }

    @Test fun `slash read as a zero or not at all`() {
        assertTrue(read(CardText.pokemon("Pikachu", "PRE EN 0270131")).has("27", "131"))
        assertTrue(read(CardText.pokemon("Pikachu", "SVI EN 063198")).has("63", "198"))
    }

    @Test fun `a word made of letters that look like digits is not a number`() {
        assertTrue(read(listOf(line("SOLIDO", 0.95f), line("GOBBOS", 0.95f), line("BIOSOLID", 0.95f))).numbers.isEmpty())
    }

    @Test fun `slash read as a one`() {
        assertTrue(read(listOf(line("0631198", 0.955f))).has("63", "198"))
    }

    @Test fun `creature power and toughness are not strong numbers`() {
        for (text in listOf("3/3", "10/10", "1/1", "12/12")) {
            assertTrue(text, read(listOf(line(text, 0.91f, x = 0.85f))).numbers.none { it.strong })
        }
    }

    @Test fun `a copyright year is not a collector number`() {
        assertTrue(read(listOf(line("™ & © 2024 Wizards of the Coast", 0.95f))).numbers.isEmpty())
    }

    @Test fun `Lorcana name over version, with number and set`() {
        val card = read(CardText.lorcana("ELSA", "Snow Queen", "41/204 • EN • 1"))
        assertEquals("Elsa - Snow Queen", card.top())
        assertTrue(card.names.first().score > 0.95f)
        assertTrue(card.has("41", "204", "1", strong = true))
        assertTrue((card.hints[Game.LORCANA] ?: 0) >= 1)
    }

    @Test fun `Lorcana card without a version`() {
        val card = read(CardText.lorcana("BE PREPARED", null, "128/204 EN 1"))
        assertEquals("Be Prepared", card.top())
        assertTrue(card.has("128", "204", "1"))
    }

    @Test fun `a title in two pieces is put back together`() {
        val card = read(listOf(line("Slickshot", 0.055f, x = 0.06f), line("Show-Off", 0.057f, x = 0.3f)))
        assertEquals("Slickshot Show-Off", card.top())
        assertTrue(card.names.first().score > 0.95f)
    }

    @Test fun `a name deep in the rules text counts less than the title`() {
        val card = read(CardText.magic2024("Zimone, All-Questioning", "0241", "DSK", rules = listOf("Forest", "Exile", "Terror")))
        assertEquals("Zimone, All-Questioning", card.top())
        assertTrue(card.names.filter { it.name.display in setOf("Forest", "Exile", "Terror") }.all { it.score < 0.8f })
    }

    @Test fun `other games count less when the card says which game it is`() {
        val card = read(CardText.lorcana("SCAR", "Mastermind", "158/204 • EN • 1") + line("Terror", 0.05f))
        assertEquals("Scar - Mastermind", card.top())
        assertTrue(card.names.filter { it.name.game != Game.LORCANA }.all { it.score <= 0.8f })
    }

    @Test fun `locking to one game hides the others`() {
        val card = read(CardText.pokemon("Pikachu", "G SVI EN 063/198"), Game.MAGIC)
        assertTrue(card.names.none { it.name.game != Game.MAGIC })
    }

    @Test fun `an empty picture reads as nothing`() {
        val nothing = read(emptyList())
        assertTrue(nothing.names.isEmpty() && nothing.numbers.isEmpty() && nothing.setCodes.isEmpty())
        assertNull(nothing.year)
    }

    @Test fun `passes on what the mark beside the set code says`() {
        fun mark(line: OcrLine) = reader.read(listOf(CardText.line("Smuggler's Copter", 0.055f), line)).mark
        fun bottom(text: String, mark: Boolean?) = OcrLine(text, 0.06f, 0.95f, 0.5f, 0.96f, mark)
        assertEquals(true, mark(bottom("KLD ★ EN SCOTT MURPHY", true)))
        assertEquals(false, mark(bottom("KLD • EN SCOTT MURPHY", false)))
        assertEquals(null, mark(bottom("KLD EN SCOTT MURPHY", null)))
        assertEquals("not a set", null, mark(bottom("QQQ • EN SCOTT MURPHY", true)))
    }
}

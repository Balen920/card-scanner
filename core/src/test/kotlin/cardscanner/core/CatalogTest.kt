package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogTest {
    private val catalog = SampleCards.catalog

    @Test fun `reads a card with its set, version and prices`() {
        val card = catalog.printing(12)!!
        assertEquals("Come Back Wrong", card.name.display)
        assertEquals(Game.MAGIC, card.game)
        assertEquals("DSK", card.set.code)
        assertEquals("Duskmourn: House of Horror", card.set.name)
        assertEquals(2024, card.set.year)
        assertEquals("309", card.number)
        assertEquals("Showcase", card.variant)
        assertEquals(listOf("Normal" to 44, "Foil" to 95), card.prices.map { it.finish to it.cents })
    }

    @Test fun `a missing price stays missing`() {
        assertEquals(listOf("Normal" to null), catalog.printing(207)!!.prices.map { it.finish to it.cents })
    }

    @Test fun `an unknown card number is null`() = assertNull(catalog.printing(999_999))

    @Test fun `lists every printing of a name`() {
        val bolt = catalog.printing(4)!!.name
        assertEquals(setOf(1, 2, 3, 4, 5, 6), catalog.printingsOf(bolt).map { it.id }.toSet())
    }

    @Test fun `collector numbers compare without padding`() {
        assertEquals("4" to "102", catalog.printing(101)!!.let { it.numberKey to it.totalKey })
        assertEquals("TG17" to "TG30", catalog.printing(108)!!.let { it.numberKey to it.totalKey })
        assertEquals("SWSH20" to null, catalog.printing(109)!!.let { it.numberKey to it.totalKey })
        assertEquals("" to null, catalog.printing(2)!!.let { it.numberKey to it.totalKey })
    }

    @Test fun `finds cards by collector number within one game`() {
        assertEquals(setOf(101, 102), catalog.byNumber(Game.POKEMON, "4").map { it.id }.toSet())
        assertEquals(setOf(202, 206), catalog.byNumber(Game.LORCANA, "42").map { it.id }.toSet())
    }

    @Test fun `finds sets by printed code even when a letter is misread`() {
        assertEquals("Outlaws of Thunder Junction", catalog.setsByCode(Game.MAGIC, "0TJ").single().name)
        assertEquals("Duskmourn: House of Horror", catalog.setsByCode(Game.MAGIC, "D5K").single().name)
        assertTrue(catalog.setsByCode(Game.MAGIC, "XYZ").isEmpty())
    }

    @Test fun `refuses a file that was cut off`() {
        val whole = SampleCards.text()
        assertThrows(CatalogFormatException::class.java) { CatalogText.read(whole.text(end = false)) }
        assertThrows(CatalogFormatException::class.java) { CatalogText.read(whole.text(count = 3)) }
        val zipped = CatalogText.gzip(whole.text())
        assertThrows(CatalogFormatException::class.java) {
            Catalog.read(zipped.copyOf(zipped.size / 2).inputStream())
        }
    }

    @Test fun `refuses a newer format and things that are not a card file`() {
        assertThrows(CatalogFormatException::class.java) { CatalogText.read(SampleCards.text().text(format = 2)) }
        assertThrows(CatalogFormatException::class.java) { CatalogText.read("<html>Not Found</html>\n") }
        assertThrows(CatalogFormatException::class.java) { Catalog.read("plain".byteInputStream()) }
    }

    @Test fun `skips games and records this version does not know`() {
        val text = SampleCards.text().text()
            .replaceFirst("S\t0\t", "Z\tsomething new\nS\t0\t")
            .replace("\tlor\t", "\txyz\t")
        val other = CatalogText.read(text)
        assertNull(other.printing(201))
        assertEquals("Lightning Bolt", other.printing(4)!!.name.display)
    }

    // --- Folding ---------------------------------------------------------------------------

    @Test fun `accents, apostrophes and hyphens do not matter`() {
        assertEquals("flabebe", Fold.normalize("Flabébé"))
        assertEquals("urzas saga", Fold.normalize("Urza’s Saga"))
        assertEquals("zimone all questioning", Fold.normalize("Zimone, All-Questioning"))
        assertEquals("aether vial", Fold.normalize("Æther Vial"))
        assertEquals("pikachu and zekrom gx", Fold.normalize("Pikachu & Zekrom GX"))
    }

    @Test fun `letters that look alike fold together`() {
        assertEquals(Fold.fold("Lightning Bolt"), Fold.fold("L1ghtn1ng B0lt"))
        assertEquals(Fold.fold("Storm"), Fold.fold("St0rrn"))
        assertEquals(Fold.fold("Basilisk"), Fold.fold("8a5ilisk"))
        assertNotEquals(Fold.fold("Shock"), Fold.fold("Stock"))
    }

    // --- Finding names -----------------------------------------------------------------------

    private fun best(text: String, game: Game? = null) = catalog.findNames(text, game, 5).firstOrNull()

    private fun scoreOf(text: String, name: String) =
        catalog.findNames(text, null, 50).firstOrNull { it.name.display == name }?.score ?: 0f

    @Test fun `finds a clean name`() {
        val hit = best("Smuggler's Copter")!!
        assertEquals("Smuggler's Copter", hit.name.display)
        assertEquals(1f, hit.score, 0.001f)
    }

    @Test fun `finds a misread name with leftovers from the mana cost`() {
        val hit = best("Lightnlng Bo1t 0")!!
        assertEquals("Lightning Bolt", hit.name.display)
        assertTrue("score ${hit.score}", hit.score >= 0.85f)
    }

    @Test fun `tolerates several wrong letters in a long name`() {
        val hit = best("Slickshat Shaw-0ff")!!
        assertEquals("Slickshot Show-Off", hit.name.display)
        assertTrue("score ${hit.score}", hit.score >= 0.8f)
    }

    @Test fun `the longer name wins when both fit`() {
        assertEquals("Lightning Bolt", best("Lightning Bolt")!!.name.display)
        assertTrue(scoreOf("Lightning Bolt", "Lightning Bolt") > scoreOf("Lightning Bolt", "Lightning") + 0.05f)
    }

    @Test fun `a word inside a sentence is a weak match`() {
        assertTrue(scoreOf("Exile target creature. Its controller", "Exile") < 0.75f)
        assertTrue(scoreOf("Search your library for a basic Forest card", "Forest") < 0.75f)
    }

    @Test fun `part of a longer word is a weak match`() {
        assertTrue(scoreOf("Exiled", "Exile") < 0.85f)
        assertTrue(scoreOf("Terrorize", "Terror") < 0.8f)
    }

    @Test fun `unrelated text finds nothing convincing`() {
        for (text in listOf("Whenever you attack, draw a card", "www.example.com", "7", "", "Made in Japan")) {
            assertTrue("$text -> ${best(text)?.name?.display}", (best(text)?.score ?: 0f) < 0.7f)
        }
    }

    @Test fun `either half of a two part name works, slightly weaker than a full match`() {
        val hit = best("Porcelain Gallery")!!
        assertEquals("Dollmaker's Shop // Porcelain Gallery", hit.name.display)
        assertTrue(hit.score in 0.9f..0.99f)
    }

    @Test fun `an exact name beats the same word as someone else's short form`() {
        assertEquals("Charizard", best("Charizard")!!.name.display)
    }

    @Test fun `can be limited to one game`() {
        assertEquals(Game.LORCANA, best("Elsa", Game.LORCANA)!!.name.game)
        assertTrue(catalog.findNames("Elsa Snow Queen", Game.MAGIC, 5).none { it.score > 0.6f })
    }

    @Test fun `one letter names can be found`() {
        val small = CatalogText().apply {
            val set = set(Game.POKEMON, "NVI", "Noble Victories", "2011-11-16")
            card(1, set, "N", "092/101", "Normal" to 100)
            card(2, set, "Ninetales", "015/101", "Normal" to 100)
        }.build()
        assertEquals("N", small.findNames("N", null, 3).first().name.display)
        assertTrue(small.findNames("Ninetales", null, 3).first().name.display == "Ninetales")
    }

    // --- Typing a name -----------------------------------------------------------------------

    @Test fun `typing suggests names that start with it first`() {
        assertEquals(listOf("Lightning", "Lightning Bolt"), catalog.suggest("light", 5).map { it.display }.sorted())
        assertEquals("Zimone, All-Questioning", catalog.suggest("zimone all", 5).first().display)
        assertEquals("Smuggler's Copter", catalog.suggest("copter", 5).first().display)
        assertEquals("Farfetch'd", catalog.suggest("farfetchd", 5).first().display)
    }

    @Test fun `typing with a mistake still suggests something`() {
        assertEquals("Slickshot Show-Off", catalog.suggest("slikshot show off", 5).first().display)
    }

    @Test fun `typing nothing suggests nothing`() = assertTrue(catalog.suggest("  ", 5).isEmpty())
}

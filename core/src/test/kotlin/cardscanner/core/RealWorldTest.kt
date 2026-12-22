package cardscanner.core

import cardscanner.core.CardText.line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mix-ups found by running every real card through the recognizer. */
class RealWorldTest {
    private fun CatalogText.lorcana(id: Int, set: Int, name: String, number: String) =
        card(id, set, name, number, "Normal" to 100, aliases = name.split(" - "))

    private val crowded = CatalogText().apply {
        val sets = (1..10).map { set(Game.LORCANA, "$it", "Chapter $it", "2024-01-01") }
        val versions = listOf(
            "Brave Little Tailor", "Detective", "Wayward Sorcerer", "Steamboat Pilot", "Artful Rogue", "Musketeer",
            "Friendly Face", "Leader of the Band", "Trumpeter", "Playful Sorcerer", "Night Watch", "Expedition Leader",
            "Bob Cratchit", "Amber Champion", "Courageous Sailor", "Snowboard Ace", "Pirate Captain", "Inspirational Warrior",
            "Giant Mouse", "Food Fight Defender", "Enthusiastic Dancer", "Mouseketeer", "Tritons Heir", "Hero of Legend",
            "True Friend", "Ruler of the Game", "Royal Rival", "Counselor", "Standard Bearer", "Minuteman",
        )
        versions.forEachIndexed { i, version -> lorcana(100 + i, sets[i % 10], "Mickey Mouse - $version", "${160 + i}/204") }
    }.build()

    private fun match(catalog: Catalog, vararg pictures: List<OcrLine>) =
        CardReader(catalog).let { reader -> Matcher(catalog).resolve(pictures.map { reader.read(it) }) }

    @Test fun `one character with dozens of versions - a misread version still finds the right one`() {
        assertEquals("Mickey Mouse - Standard Bearer", crowded.findNames("MICKEY MOUSE Standard Bcarcr", null, 6).first().name.display)
    }

    @Test fun `one character with dozens of versions - the number finds it when the version is unreadable`() {
        val match = match(crowded, CardText.lorcana("MICKEY MOUSE", null, "188/204 • EN • 9"))!!
        assertEquals("Mickey Mouse - Standard Bearer", match.printing.name.display)
        assertTrue(match.certain)
    }

    @Test fun `the Pokedex number is not the collector number`() {
        val catalog = CatalogText().apply {
            val mew = set(Game.POKEMON, "MEW", "151", "2023-09-22")
            val promo = set(Game.POKEMON, "PR", "Promos", "2023-01-01")
            card(1, mew, "Pikachu", "025/165", "Normal" to 100)
            card(2, promo, "Pikachu", "027", "Normal" to 300)
        }.build()
        // The line under the picture says "NO. 0025 Mouse Pokémon"; here with a misread letter.
        val card = CardText.pokemon("Pikachu", "unreadable")
            .map { OcrLine(it.text.replace("Mouse Pokémon", "Mouse Pokcmcn"), it.left, it.top, it.right, it.bottom) }
        assertFalse(match(catalog, card)!!.certain)
        assertEquals(2, match(catalog, CardText.pokemon("Pikachu", "G SVP EN 027"))!!.printing.id)
    }

    @Test fun `set codes that look alike are told apart when read correctly`() {
        val catalog = CatalogText().apply {
            val c18 = set(Game.MAGIC, "C18", "Commander 2018", "2018-08-10")
            val clb = set(Game.MAGIC, "CLB", "Battle for Baldur's Gate", "2022-06-10")
            card(1, c18, "Mosswort Bridge", "267", "Normal" to 50)
            card(2, clb, "Mosswort Bridge", "902", "Normal" to 40)
        }.build()
        assertEquals(listOf("CLB"), catalog.setsByCode(Game.MAGIC, "CLB").map { it.code })
        assertEquals(setOf("C18", "CLB"), catalog.setsByCode(Game.MAGIC, "C1B").map { it.code }.toSet())
        for ((id, code, number) in listOf(Triple(1, "C18", "267/307"), Triple(2, "CLB", "902/361"), Triple(2, "C1B", "902/361"))) {
            val match = match(catalog, CardText.magic2016("Mosswort Bridge", number, code))!!
            assertEquals(id, match.printing.id)
            assertTrue(match.certain)
        }
    }

    // Heatran is 025/189 in Darkness Ablaze (2020); Heatran V is 025/189 in Astral Radiance (2022).
    private val heatran = CatalogText().apply {
        val daa = set(Game.POKEMON, "SWSH03", "SWSH03: Darkness Ablaze", "2020-08-14")
        val asr = set(Game.POKEMON, "SWSH10", "SWSH10: Astral Radiance", "2022-05-27")
        card(1, daa, "Heatran", "025/189", "Holofoil" to 50)
        card(2, asr, "Heatran V", "025/189", "Holofoil" to 150, aliases = listOf("Heatran"))
    }.build()

    private fun heatranCard(name: String, copyright: String) = CardText.pokemon(name, "F 025/189", copyright = copyright)

    @Test fun `two cards sharing name and number are told apart by the copyright year`() {
        val old = match(heatran, heatranCard("Heatran", "©2020 Pokémon / Nintendo"))!!
        assertTrue(old.printing.id == 1 && old.certain)
        val new = match(heatran, heatranCard("Heatran", "©2022 Pokémon / Nintendo"))!!
        assertTrue(new.printing.id == 2 && new.certain)
    }

    @Test fun `two cards sharing name and number are flagged when the year is unreadable`() {
        assertFalse(match(heatran, heatranCard("Heatran", "Pokémon / Nintendo"))!!.certain)
    }

    @Test fun `a logo word that was read settles it`() {
        val match = match(heatran, heatranCard("Heatran V", "Pokémon / Nintendo"))!!
        assertTrue(match.printing.id == 2 && match.certain)
    }

    @Test fun `a poorly read name is found through its number`() {
        val match = match(SampleCards.catalog, CardText.pokemon("Lvgiq", "F 138/195"))!!
        assertEquals(106, match.printing.id)
        assertTrue(match.certain)
    }

    @Test fun `a number alone never adds a card`() {
        assertEquals(null, match(SampleCards.catalog, CardText.pokemon("Bulbasaur", "F 138/195")))
        assertEquals(null, match(SampleCards.catalog, listOf(line("138/195", 0.955f))))
    }

    @Test fun `a Lorcana character's name alone is not enough to add a card`() {
        assertEquals(null, match(crowded, CardText.lorcana("MICKEY MOUSE", null, "unreadable")))
        assertEquals(null, match(SampleCards.catalog, CardText.lorcana("SCAR", null, "unreadable")))
    }

    @Test fun `a Lorcana name and version are enough, and the number makes it sure`() {
        assertEquals(128, match(crowded, CardText.lorcana("MICKEY MOUSE", "Standard Bearer", "unreadable"))!!.printing.id)
        assertTrue(match(crowded, CardText.lorcana("MICKEY MOUSE", "Standard Bearer", "188/204 • EN • 9"))!!.certain)
    }

    private val victini = CatalogText().apply {
        val nvi = set(Game.POKEMON, "NVI", "Noble Victories", "2011-11-16")
        val bst = set(Game.POKEMON, "BST", "Battle Styles", "2021-03-19")
        card(1, nvi, "Victini", "014/101", "Holofoil" to 300)
        card(2, bst, "Victini V", "144/163", "Holofoil" to 900, aliases = listOf("Victini"))
        card(3, bst, "Nest Ball", "150/163", "Normal" to 10)
    }.build()

    @Test fun `a number with a digit missing goes to the card with the right total`() {
        // 144/163 with a digit missing looks like number 14, which is an older Victini out of 101.
        val match = match(victini, CardText.pokemon("Victini", "E 14/163", copyright = "©2021 Pokémon"))!!
        assertEquals(2, match.printing.id)
        assertTrue(match.certain)
    }

    @Test fun `a number with a very different total is a hint, not proof`() {
        assertFalse(match(victini, CardText.pokemon("Victini", "E 14/250", copyright = "Pokémon"))!!.certain)
    }

    @Test fun `a number that contradicts the only known printing is flagged`() {
        assertTrue(match(victini, CardText.pokemon("Nest Ball", "unreadable"))!!.certain)
        assertFalse(match(victini, CardText.pokemon("Nest Ball", "E 777/163"))!!.certain)
    }

    @Test fun `with the number unreadable, a card that could be its V version is flagged`() {
        assertFalse(match(victini, CardText.pokemon("Victini", "unreadable"))!!.certain)
    }

    @Test fun `knows which other cards share a name`() {
        val catalog = SampleCards.catalog
        fun related(id: Int) = catalog.related(catalog.printing(id)!!.name).map { it.display }.toSet()
        assertEquals(setOf("Charizard", "Charizard ex"), related(101))
        assertEquals(setOf("Charizard", "Charizard ex"), related(103))
        assertEquals(setOf("Elsa - Snow Queen", "Elsa - Spirit of Winter", "Elsa - Gloves Off"), related(201))
        assertEquals(setOf("Smuggler's Copter"), related(10))
    }

    // Lugia V: 138/195 ordinary, 186/195 alternate art worth fifty times more.
    private fun lugia(number: String) = match(SampleCards.catalog, CardText.pokemon("Lugia V", number))!!

    @Test fun `one wrong digit in the total still proves the number`() {
        for (number in listOf("138/196", "138/19", "138/1951", "138/195H")) {
            val match = lugia(number)
            assertEquals(number, 106, match.printing.id)
            assertTrue(number, match.certain)
        }
    }

    @Test fun `one wrong digit in the number is fine when the set has one version`() {
        val match = match(SampleCards.catalog, CardText.pokemon("Archeops", "F 11/195"))!! // 110/195
        assertEquals(110, match.printing.id)
        assertTrue(match.certain)
        val elsa = match(SampleCards.catalog, CardText.lorcana("ELSA", "Snow Queen", "47/204 • EN • 1"))!! // 41/204
        assertEquals(201, elsa.printing.id)
        assertTrue(elsa.certain)
    }

    @Test fun `one wrong digit in the number is not enough when it could be either version`() {
        assertFalse(lugia("136/195").certain) // 138 or 186?
        assertFalse(lugia("18/195").certain)
    }

    @Test fun `the right number outweighs a near miss`() {
        val reader = CardReader(SampleCards.catalog)
        val pictures = listOf("186/195", "136/195").map { reader.read(CardText.pokemon("Lugia V", it)) }
        val match = Matcher(SampleCards.catalog).resolve(pictures)!!
        assertEquals(107, match.printing.id)
        assertTrue(match.certain)
    }

    @Test fun `a perfect fit rules out near misses in other sets`() {
        val catalog = CatalogText().apply {
            val svi = set(Game.POKEMON, "SV01", "Scarlet & Violet", "2023-03-31")
            val pal = set(Game.POKEMON, "SV02", "Paldea Evolved", "2023-06-09")
            card(1, svi, "Floragato", "014/198", "Normal" to 10)
            card(2, pal, "Floragato", "014/193", "Normal" to 12)
        }.build()
        val match = match(catalog, CardText.pokemon("Floragato", "G PAL EN 014/193", copyright = "Pokémon"))!!
        assertEquals(2, match.printing.id)
        assertTrue(match.certain)
    }

    @Test fun `a promo number after its series letters is proof`() {
        val catalog = CatalogText().apply {
            val promo = set(Game.POKEMON, "SVP", "Promos", "2023-01-01")
            val svi = set(Game.POKEMON, "SV01", "Scarlet & Violet", "2023-03-31")
            card(1, promo, "Melmetal ex", "104", "Holofoil" to 100, aliases = listOf("Melmetal"))
            card(2, svi, "Melmetal", "104/198", "Normal" to 10)
        }.build()
        val match = match(catalog, CardText.pokemon("Melmetal", "G SVP EN 104"))!!
        assertEquals(1, match.printing.id)
        assertTrue(match.certain)
    }
}

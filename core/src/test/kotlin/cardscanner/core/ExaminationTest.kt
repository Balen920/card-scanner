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

    /**
     * The card in the light of the room, or with the phone's light shining on it. Foil answers that with
     * colors of its own, more or less [vivid] ones.
     */
    private fun photograph(lit: Boolean = false, foil: Boolean = false, seed: Long = 1, turn: Float = 0f, vivid: Float = 1f): TestCard.Photo {
        val card = TestCard(TestCard.YELLOW)
        card.scene.light { tone, x, y ->
            val angle = if (lit) 1.2f else 0f
            val through = if (foil && x in 0f..63f && y in 0f..88f) tone.light / 200 else 0f
            val wave = (x * cos(0.6f) + y * sin(0.6f)) / 5 + angle
            val gain = if (lit) 0.75f + 0.5f / (1 + (hypot(x - 30, y - 40) / 40).let { it * it }) else 1f
            Tone(
                (tone.light + through * 45 * sin(wave) * cos(y / 4 - angle)) * gain,
                128 + (tone.blue - 128 + through * 28 * vivid * sin(wave * 1.3f)) * gain,
                128 + (tone.red - 128 + through * 28 * vivid * cos(wave * 0.8f + angle)) * gain,
            )
        }
        return card.photograph(scale = 8f, dx = 1f, blur = 0.6f, seed = seed, turn = turn)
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

    @Test fun `in direct light, a single picture can be enough to see foil`() {
        for (foil in listOf(true, false)) {
            val card = start()
            card.add(photograph(lit = true, foil = foil, vivid = 1.5f), pikachu)
            assertEquals(if (foil) "Reverse Holofoil" else "Normal", Finishes.guess(card.match!!.printing.prices, card.look)?.price?.finish)
            assertTrue("but two pictures tell more", card.wantsLight)
        }
    }

    @Test fun `a card that lies upside down is judged the right way round`() {
        for (foil in listOf(true, false)) {
            val card = Examination(Identifier(SampleCards.catalog).start(null), Switches()) // that hasn't seen another card yet
            val photo = photograph(lit = true, foil = foil, turn = 180f, vivid = 1.5f)
            var tries = 0
            card.add(photo.picture, photo.outline, CardFrame.of(photo.outline), { if (++tries == 2) pikachu else emptyList() }, { near })
            assertEquals(105, card.match?.printing?.id)
            // Otherwise the artwork, which has many colors, would be taken for the text.
            assertEquals(if (foil) "Reverse Holofoil" else "Normal", Finishes.guess(card.match!!.printing.prices, card.look)?.price?.finish)
        }
    }

    @Test fun `the clearest picture counts`() {
        val card = start()
        card.add(photograph(), pikachu)
        val before = card.shimmer!!
        assertTrue("$before", before < Shimmer.FOIL)
        card.addLit(photograph(lit = true, foil = true, seed = 2, vivid = 1.5f).picture)
        assertTrue("${card.shimmer}", card.shimmer!! > Shimmer.FOIL)
        card.addLit(photograph(seed = 3).picture)
        assertTrue("${card.shimmer}", card.shimmer!! > Shimmer.FOIL)
    }

    @Test fun `stray colors only count on cards that are plain under the text`() {
        val magic = start()
        magic.add(photograph(lit = true, foil = true, vivid = 1.5f), bolt)
        assertTrue("measured anyway", magic.shimmer!! > Shimmer.FOIL)
        assertNull(magic.look.shimmer)
        val withEnergy = SampleCards.text().apply {
            card(130, set(Game.POKEMON, "SVE", "SVE: Scarlet & Violet Energies", "2023-03-31"), "Basic Fire Energy", "002", "Normal" to 5, "Reverse Holofoil" to 40)
        }.build()
        val energy = Examination(Identifier(withEnergy).start(null), Switches())
        energy.add(photograph(lit = true, foil = true, vivid = 1.5f), CardText.pokemon("Basic Fire Energy", "SVE EN 002"))
        assertEquals("Basic Fire Energy", energy.match?.printing?.name?.display)
        assertTrue(energy.shimmer!! > Shimmer.FOIL)
        assertNull("it has a picture there", energy.look.shimmer)
        assertNull("the switch decides", start(Switches(foil = false)).apply { add(photograph(lit = true, foil = true, vivid = 1.5f), pikachu) }.shimmer)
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

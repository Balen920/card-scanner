package cardscanner.core

import cardscanner.core.Intake.News
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IntakeTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var store: InventoryStore
    private lateinit var intake: Intake
    private var time = 1_000L
    private var number = 0L

    @Before fun open() {
        store = InventoryStore(testDb(folder.root.resolve("inventory.db")))
        store.create()
        intake = Intake(store)
        intake.alertCents = 1000
    }

    private fun match(id: Int, certain: Boolean = true, name: Float = 1f) = CardMatch(SampleCards.catalog.printing(id)!!, certain, name, 1, certain)

    private fun take(kind: Take.Kind = Take.Kind.NEW, switches: Switches = Switches()): Long {
        time += 500
        intake.take(++number, kind, switches, time)
        return number
    }

    private fun find(card: Long, id: Int?, certain: Boolean = true, name: Float = 1f, look: Look = Look()): News {
        time += 200
        return intake.find(card, Finding(id?.let { match(it, certain, name) }, look, photo = "$card.jpg"), time)
    }

    /** Puts a card down and recognizes it. */
    private fun scan(
        id: Int?, kind: Take.Kind = Take.Kind.NEW, switches: Switches = Switches(), certain: Boolean = true, name: Float = 1f,
        look: Look = Look(),
    ) = find(take(kind, switches), id, certain, name, look)

    private fun batch() = store.batch().reversed().map { it.cardId to it.qty }
    private fun line() = store.batch().first()

    /** Finish and condition of the last card, and whether each is a guess. */
    private fun guesses() = line().let { listOf(it.finish, it.finishGuessed, it.condition, it.conditionGuessed) }

    private val copter = 10
    private val bolt = 4
    private val forest = 18
    private val terror = 21
    private val slickshot = 19 // $12.50
    private val pikachu = 105

    // --- From the picture to the batch -------------------------------------------------------------------

    @Test fun `a card joins the batch once it is known which one it is`() {
        val card = take()
        assertEquals(1, intake.reading)
        assertEquals(0, store.batch().size)
        assertEquals("it beeped when it was taken", News.NOTHING, find(card, copter))
        assertEquals(0, intake.reading)
        assertEquals(listOf(copter to 1), batch())
        assertFalse(line().unsure)
        assertNull("no picture is kept of it", line().photo)
    }

    @Test fun `cards may be taken much faster than they are recognized`() {
        val cards = List(4) { take() }
        assertEquals(4, intake.reading)
        listOf(copter, bolt, null, forest).forEachIndexed { i, id -> find(cards[i], id) }
        assertEquals(listOf(1, 2, 4), store.batch().reversed().map { it.place })
        assertEquals(3, store.unknowns().single().place)
    }

    @Test fun `a card that isn't recognized goes on the review pile`() {
        scan(null, switches = Switches(foil = true, condition = Condition.LP, language = "German"))
        val card = store.unknowns().single()
        assertEquals("1.jpg", card.photo)
        assertEquals(listOf(Condition.LP, false, "German", true), listOf(card.condition, card.conditionGuessed, card.language, card.foil))
        assertEquals(0, store.batch().size)
    }

    @Test fun `a guessed printing is marked and keeps its picture`() {
        scan(bolt, certain = false)
        assertTrue(line().unsure)
        assertEquals("1.jpg", line().photo)
    }

    @Test fun `without visible edges only a card that is recognized counts`() {
        assertEquals(News.NOTHING, scan(null, Take.Kind.SILENT))
        assertEquals("a few letters on the table", News.NOTHING, scan(terror, Take.Kind.SILENT, certain = false, name = 0.8f))
        assertEquals(0, store.batch().size + store.unknowns().size)
        assertEquals("it hasn't beeped yet", News.ADDED, scan(copter, Take.Kind.SILENT))
        assertEquals(News.ADDED, scan(bolt, Take.Kind.SILENT, certain = false, name = 0.95f))
        assertEquals(listOf(copter to 1, bolt to 1), batch())
        take(Take.Kind.SILENT)
        assertEquals("nobody has to wait for something that may not be a card", 0, intake.reading)
    }

    @Test fun `a card whose edges show up later is still one card`() {
        val card = take(Take.Kind.SILENT)
        assertEquals(News.ADDED, find(card, copter))
        intake.take(card, Take.Kind.NEW, Switches(), time)
        assertEquals("it isn't being read again", 0, intake.reading)
        find(card, copter)
        assertEquals(listOf(copter to 1), batch())

        val other = take(Take.Kind.SILENT)
        find(other, null)
        intake.take(other, Take.Kind.NEW, Switches(), time)
        assertEquals(1, intake.reading)
        find(other, bolt)
        assertEquals(listOf(copter to 1, bolt to 1), batch())
    }

    @Test fun `a card worth pulling out gets its own sound, once`() {
        val card = take()
        assertEquals(News.VALUABLE, find(card, slickshot))
        assertEquals(line().rowId, intake.valuable?.rowId)
        assertEquals(News.NOTHING, find(card, slickshot))
        assertEquals(News.VALUABLE, scan(slickshot))
    }

    @Test fun `knows how many cards have been put down`() {
        scan(slickshot)
        assertEquals(0, intake.count - line().place)
        scan(bolt); take()
        assertEquals("the one still being read counts, too", 2, intake.count - store.batch().last().place)
    }

    // --- Switches and looks ---------------------------------------------------------------------------------

    @Test fun `what is set for the whole stack isn't guessed`() {
        val untouched = Wear(emptyList(), emptyList())
        scan(copter, switches = Switches(foil = true, condition = Condition.MP, language = "French"), look = Look(mark = false, wear = untouched))
        assertEquals(listOf("Foil", false, Condition.MP, false), guesses())
        assertEquals("French", line().language)
        assertEquals(450, line().cents)
        scan(copter, switches = Switches(foil = false), look = Look(mark = true))
        assertEquals("Normal", line().finish)
    }

    @Test fun `otherwise the camera decides`() {
        scan(copter, look = Look(mark = true, wear = Wear(listOf(30f, 30f), emptyList())))
        assertEquals(listOf("Foil", false, Condition.LP, true), guesses())
        scan(pikachu)
        assertEquals(listOf("Normal", true, Condition.NM, true), guesses())
    }

    // --- Knowing better later ---------------------------------------------------------------------------------

    private val reverse = Look(shine = Shine(0.15f, 0.05f, 0.2f, 0.3f))

    @Test fun `foil can be found out later`() {
        val card = take()
        find(card, pikachu)
        assertEquals(News.NOTHING, find(card, pikachu, look = reverse))
        assertEquals(listOf("Reverse Holofoil", 60, 1), listOf(line().finish, line().cents, store.batch().size))
        intake.alertCents = 50
        val next = take()
        assertEquals(News.NOTHING, find(next, pikachu))
        assertEquals("only the foil is worth that much", News.VALUABLE, find(next, pikachu, look = reverse))
    }

    @Test fun `foil among several copies becomes a line of its own`() {
        scan(pikachu)
        val card = take()
        find(card, pikachu)
        assertEquals(listOf(pikachu to 2), batch())
        find(card, pikachu, look = reverse)
        assertEquals(listOf("Normal" to 1, "Reverse Holofoil" to 1), store.batch().reversed().map { it.finish to it.qty })
        find(card, pikachu, look = reverse)
        assertEquals("saying it again changes nothing", 2, store.batch().size)
        assertEquals("both keep their numbers", listOf(1, 2), store.batch().reversed().map { it.place })
    }

    @Test fun `so does foil that is further down among them`() {
        val card = take()
        find(card, pikachu)
        scan(pikachu); scan(pikachu)
        find(card, pikachu)
        assertEquals("nothing new about it", listOf(pikachu to 3), batch())
        find(card, pikachu, look = reverse)
        val lines = store.batch().reversed().map { listOf(it.finish, it.qty, it.place) }
        assertEquals(listOf(listOf("Reverse Holofoil", 1, 1), listOf("Normal", 2, 3)), lines)
    }

    @Test fun `a better picture settles the printing`() {
        val card = take()
        find(card, bolt, certain = false)
        scan(forest)
        find(card, 5)
        assertEquals(listOf(5 to 1, forest to 1), batch())
        val line = store.batch().last()
        assertFalse(line.unsure)
        assertNull(line.photo)
        assertEquals(1, line.place)

        val misread = take()
        find(misread, terror, certain = false)
        find(misread, copter)
        assertEquals("the same card again", News.NOTHING, scan(copter, Take.Kind.AFTER_BREAK))
        assertEquals(listOf(5 to 1, forest to 1, copter to 1), batch())
    }

    @Test fun `a better picture gets a card off the review pile`() {
        val card = take()
        find(card, null)
        scan(forest)
        assertEquals(News.VALUABLE, find(card, slickshot))
        assertEquals(0, store.unknowns().size)
        assertEquals(setOf(slickshot to 1, forest to 1), batch().toSet())
        assertEquals("it keeps its number", 1, store.batch().single { it.cardId == slickshot }.place)
    }

    @Test fun `a card that is recognized late takes its place among the others`() {
        val card = take()
        find(card, null)
        scan(copter); scan(forest)
        find(card, forest)
        assertEquals("not merged with the copy on top", listOf(forest to 1, copter to 1, forest to 1), batch())
        intake.undo()
        assertEquals("undo takes the one that was put down last", listOf(forest to 1, copter to 1), batch())
        scan(bolt)
        assertEquals(3, line().place)
    }

    @Test fun `a card can be added by hand`() {
        scan(copter)
        intake.add(SampleCards.catalog.printing(forest)!!, Switches(condition = Condition.LP, language = "Italian"), time)
        assertEquals(listOf("Normal", false, Condition.LP, false), guesses())
        assertEquals(listOf(forest, 2, "Italian", false), line().let { listOf(it.cardId, it.place, it.language, it.unsure) })
        scan(bolt)
        intake.undo(); intake.undo()
        assertEquals(listOf(copter to 1), batch())
    }

    @Test fun `a line that somebody changed is left alone`() {
        val card = take()
        find(card, bolt, certain = false)
        intake.update(line().withCondition(Condition.HP))
        find(card, 5)
        assertEquals(listOf(bolt to 1), batch())
        intake.remove(line())
        find(card, 5)
        assertEquals(0, store.batch().size)
    }

    @Test fun `undo takes back a card that is still being read`() {
        scan(copter)
        val card = take()
        intake.undo()
        assertEquals(0, intake.reading)
        assertEquals(News.NOTHING, find(card, slickshot))
        assertEquals(listOf(copter to 1), batch())
        intake.undo()
        assertEquals(0, store.batch().size)
    }

    @Test fun `what was removed can be put back`() {
        scan(copter); scan(null)
        val line = line()
        val card = store.unknowns().single()
        intake.remove(line); intake.remove(card)
        assertEquals(0, store.batch().size + store.unknowns().size)
        intake.putBack(line); intake.putBack(card)
        assertEquals(listOf(copter to 1), batch())
        assertEquals(listOf(2, "2.jpg"), store.unknowns().single().let { listOf(it.place, it.photo) })
    }

    @Test fun `a batch that is thrown away stays gone`() {
        scan(copter)
        val card = take()
        intake.discard()
        find(card, bolt)
        assertEquals(0, store.batch().size)
        assertEquals("the next batch starts at one", 1, scan(forest).let { line().place })
    }

    // --- The same card again ---------------------------------------------------------------------------------

    @Test fun `after a break the card that was there before doesn't count again`() {
        scan(copter)
        assertEquals(News.NOTHING, scan(copter, Take.Kind.AFTER_BREAK))
        assertEquals(News.NOTHING, scan(null, Take.Kind.AFTER_BREAK))
        assertEquals(listOf(copter to 1), batch())
        assertEquals(0, store.unknowns().size)
        assertEquals(News.ADDED, scan(bolt, Take.Kind.AFTER_BREAK))
        assertEquals("somebody chose another printing, but it is still that card", News.NOTHING, scan(5, Take.Kind.AFTER_BREAK))
        assertEquals(listOf(copter to 1, bolt to 1), batch())
    }

    @Test fun `after a break the camera may recognize a card it couldn't before`() {
        scan(null)
        assertEquals(News.NOTHING, scan(copter, Take.Kind.AFTER_BREAK))
        assertEquals(listOf(copter to 1), batch())
        assertEquals(0, store.unknowns().size)

        scan(null)
        intake.settle(store.unknowns().single(), SampleCards.catalog.printing(bolt)!!)
        assertEquals("somebody has looked it up meanwhile", News.NOTHING, scan(bolt, Take.Kind.AFTER_BREAK))
        assertEquals(listOf(copter to 1, bolt to 1), batch())
    }

    @Test fun `digging for a valuable card doesn't count the others again`() {
        scan(bolt); scan(forest); scan(slickshot); scan(terror)
        assertEquals(4, store.batch().sumOf { it.qty })
        scan(slickshot) // it comes to light when the one on top is lifted
        scan(null)      // fingers everywhere
        scan(forest)    // it is out, so this one is on top for a moment
        scan(terror)    // and back in place
        assertEquals("nothing was added", 4, store.batch().sumOf { it.qty })
        assertEquals(0, store.unknowns().size)
        scan(terror); scan(forest)
        assertEquals("from here on they count again", 6, store.batch().sumOf { it.qty })
    }

    @Test fun `a valuable card that is still on top uncovers the last one when it is taken`() {
        scan(bolt); scan(slickshot)
        scan(bolt)
        assertEquals(listOf(bolt to 1, slickshot to 1), batch())
        scan(slickshot)
        assertEquals("a second copy counts", listOf(bolt to 1, slickshot to 2), batch())
    }

    @Test fun `copies of a valuable card all count`() {
        repeat(4) { scan(slickshot) }
        assertEquals(listOf(slickshot to 4), batch())
    }

    @Test fun `another printing of the card below isn't that card`() {
        scan(bolt); scan(slickshot)
        scan(5) // also a Lightning Bolt
        assertEquals(listOf(bolt to 1, slickshot to 1, 5 to 1), batch())
    }

    @Test fun `nobody digs for it anymore once a few more cards lie on top`() {
        scan(bolt); scan(slickshot)
        scan(forest); scan(terror); scan(copter)
        scan(bolt)
        assertEquals("still one that has come to light", 5, store.batch().sumOf { it.qty })
        scan(copter) // everything is back in place
        scan(slickshot); scan(forest); scan(terror); scan(bolt); scan(14)
        assertEquals(10, store.batch().sumOf { it.qty })
        scan(slickshot)
        assertEquals("a second copy, further down the stack", 11, store.batch().sumOf { it.qty })
    }

    @Test fun `cards that were already on their way are not affected`() {
        scan(bolt)
        val valuable = take()
        val next = take()
        find(valuable, slickshot)
        find(next, bolt) // taken before anybody knew
        assertEquals(listOf(bolt to 1, slickshot to 1, bolt to 1), batch())
    }

    @Test fun `without a valuable card every swap counts`() {
        scan(bolt); scan(forest); scan(bolt); scan(forest)
        assertEquals(4, store.batch().size)
        scan(slickshot)
        time += 60_000
        scan(forest)
        assertEquals("nobody digs for it after a minute", 6, store.batch().size)
    }
}

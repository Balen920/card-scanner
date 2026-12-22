package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InventoryStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val catalog = SampleCards.catalog
    private lateinit var store: InventoryStore
    private var clock = 1_000L

    @Before fun open() {
        store = InventoryStore(testDb(folder.root.resolve("inventory.db")))
        store.create()
    }

    private fun scan(
        id: Int, foil: Boolean = false, condition: Condition = Condition.NM, language: String = "English", unsure: Boolean = false,
        finishGuessed: Boolean = false, conditionGuessed: Boolean = false, photo: String? = null,
    ): CardLine {
        val printing = catalog.printing(id)!!
        return store.add(
            CardLine.of(printing, Finishes.pick(printing.prices, foil), clock).copy(
                condition = condition, language = language, unsure = unsure, finishGuessed = finishGuessed,
                conditionGuessed = conditionGuessed, photo = photo, place = place++,
            ),
        ).also { clock++ }
    }

    private var place = 1

    private fun unknown(photo: String, condition: Condition = Condition.NM, foil: Boolean = false, language: String = "English") =
        store.add(Unknown(0, photo, place++, condition, conditionGuessed = true, language, foil, clock++))

    private fun batch() = store.batch().map { it.cardId to it.qty }
    private fun owned(filter: InventoryFilter = InventoryFilter()) = store.inventory(filter).map { it.cardId to it.qty }

    // --- The batch -----------------------------------------------------------------------------

    @Test fun `a scan keeps everything about the card`() {
        val line = scan(12, foil = true, condition = Condition.LP, language = "German", unsure = true)
        assertEquals(line, store.batch().single())
        assertEquals("Come Back Wrong", line.name)
        assertEquals(Game.MAGIC, line.game)
        assertEquals("DSK", line.setCode)
        assertEquals("Duskmourn: House of Horror", line.setName)
        assertEquals("309", line.number)
        assertEquals("Showcase", line.variant)
        assertEquals("Foil", line.finish)
        assertEquals(Condition.LP, line.condition)
        assertEquals("German", line.language)
        assertEquals(95, line.cents)
        assertTrue(line.unsure)
        assertEquals(1, line.qty)
    }

    @Test fun `newest first, and copies in a row become one line`() {
        scan(10); scan(4); scan(4); scan(4, foil = true); scan(10)
        assertEquals(listOf(10 to 1, 4 to 1, 4 to 2, 10 to 1), batch())
    }

    @Test fun `undo takes back one copy at a time`() {
        scan(10); scan(4); scan(4)
        store.undo()
        assertEquals(listOf(4 to 1, 10 to 1), batch())
        store.undo(); store.undo()
        assertTrue(batch().isEmpty())
        store.undo() // nothing left to take back
    }

    @Test fun `the running total skips cards without a price and says how many`() {
        scan(10); scan(4); scan(4); scan(207)
        assertEquals(Totals(cards = 4, cents = 210L + 110 + 110, unpriced = 1), store.batchTotals())
    }

    @Test fun `an unsaved batch survives closing the app`() {
        scan(10); scan(4)
        val reopened = InventoryStore(testDb(folder.root.resolve("inventory.db")))
        assertEquals(listOf(4 to 1, 10 to 1), reopened.batch().map { it.cardId to it.qty })
    }

    @Test fun `choosing another printing changes the card and its price and settles the doubt`() {
        val line = scan(5, unsure = true)
        val m10 = catalog.printing(4)!!
        val changed = store.update(line.withPrinting(m10, Finishes.pick(m10.prices, foil = false)))
        assertEquals(4, changed.cardId)
        assertEquals("146", changed.number)
        assertEquals(110, changed.cents)
        assertFalse(changed.unsure)
        assertEquals(changed, store.batch().single())
    }

    @Test fun `a batch can be thrown away without touching the inventory`() {
        scan(4); store.saveBatch()
        scan(4); scan(10); scan(10)
        store.discardBatch()
        assertEquals(emptyList<Pair<Int, Int>>(), batch())
        assertEquals(listOf(4 to 1), owned())
    }

    @Test fun `a removed line can be put back where it was`() {
        scan(4); scan(10); scan(201)
        val middle = store.batch()[1]
        store.remove(middle)
        store.putBack(middle)
        assertEquals(listOf(201 to 1, 10 to 1, 4 to 1), batch())
        assertEquals(middle, store.batch()[1])
    }

    @Test fun `putting a card back adds to the copies saved in the meantime`() {
        scan(4); store.saveBatch()
        val line = store.inventory(InventoryFilter()).single()
        store.remove(line)
        scan(4); store.saveBatch()
        store.putBack(line)
        assertEquals(listOf(4 to 2), owned())
    }

    @Test fun `quantity can be changed and a line removed`() {
        val bolt = scan(4)
        scan(10)
        store.update(bolt.copy(qty = 7))
        assertEquals(listOf(10 to 1, 4 to 7), batch())
        store.remove(bolt)
        assertEquals(listOf(10 to 1), batch())
    }

    @Test fun `a card read better later is corrected in place`() {
        val line = scan(5, unsure = true)
        val m10 = catalog.printing(4)!!
        val corrected = store.correct(line) { it.withPrinting(m10, m10.prices.first()) }!!
        assertEquals(line.rowId, corrected.rowId)
        assertEquals(listOf(4 to 1), batch())
        assertFalse(store.batch().single().unsure)
    }

    @Test fun `correcting the second of two copies leaves the first alone`() {
        scan(5, unsure = true)
        val both = scan(5, unsure = true)
        val m10 = catalog.printing(4)!!
        store.correct(both) { it.withPrinting(m10, m10.prices.first()) }
        assertEquals(listOf(4 to 1, 5 to 1), batch())
        assertEquals(listOf(false, true), store.batch().map { it.unsure })
    }

    @Test fun `a card that was undone meanwhile is not corrected back`() {
        val line = scan(5, unsure = true)
        store.undo()
        assertNull(store.correct(line) { it.withPrinting(catalog.printing(4)!!, null) })
        assertTrue(batch().isEmpty())
    }

    // --- The review pile ---------------------------------------------------------------------------

    @Test fun `a card that wasn't recognized waits with its picture`() {
        scan(4); unknown("a.jpg"); scan(10); unknown("b.jpg", Condition.LP, foil = true, language = "German")
        assertEquals(listOf("b.jpg", "a.jpg"), store.unknowns().map { it.photo })
        assertEquals(listOf(4, 2), store.unknowns().map { it.place })
        assertEquals("only recognized cards are in the batch", listOf(10 to 1, 4 to 1), batch())
        val second = store.unknowns().first()
        assertEquals(listOf(Condition.LP, true, "German", true), second.run { listOf(condition, conditionGuessed, language, foil) })
    }

    @Test fun `looking it up puts it into the batch`() {
        unknown("a.jpg"); val card = unknown("b.jpg", Condition.LP, foil = true, language = "German")
        val line = store.settle(card, catalog.printing(4)!!)
        assertEquals(listOf("a.jpg"), store.unknowns().map { it.photo })
        assertEquals(line, store.batch().single())
        assertEquals(listOf(4, "Foil", 900, Condition.LP, true, "German", 2), line.run { listOf(cardId, finish, cents, condition, conditionGuessed, language, place) })
        assertFalse(line.unsure)
        assertNull("the picture has done its job", line.photo)
    }

    @Test fun `unrecognized cards stay on the pile when the batch is saved, and go with it when it is thrown away`() {
        scan(4); unknown("a.jpg")
        store.saveBatch()
        assertEquals("a.jpg", store.unknowns().single().photo)
        assertEquals("its number belonged to that batch", 0, store.unknowns().single().place)
        scan(4); unknown("b.jpg")
        store.discardBatch()
        assertEquals("those cards may not even be yours", listOf("a.jpg"), store.unknowns().map { it.photo })
        store.remove(store.unknowns().single())
        assertTrue(store.unknowns().isEmpty())
    }

    @Test fun `undo takes back whatever was scanned last`() {
        scan(4); unknown("a.jpg"); scan(10)
        store.undo()
        assertEquals(listOf(4 to 1), batch())
        store.undo()
        assertTrue(store.unknowns().isEmpty())
        assertEquals(listOf(4 to 1), batch())
    }

    @Test fun `cards are numbered as they come`() {
        assertEquals(1, store.nextPlace())
        scan(4); scan(4); unknown("a.jpg")
        assertEquals(4, store.nextPlace())
        assertEquals("the last copy counts", 2, store.batch().single().place)
        store.saveBatch()
        assertEquals("every batch starts over", 1, store.nextPlace())
    }

    @Test fun `doubtful cards keep their pictures and stay apart`() {
        scan(5, unsure = true, photo = "a.jpg"); scan(5, unsure = true, photo = "b.jpg"); scan(5)
        assertEquals(listOf(5 to 1, 5 to 1, 5 to 1), batch())
        store.saveBatch()
        assertEquals(setOf(null, "a.jpg", "b.jpg"), store.inventory(InventoryFilter()).map { it.photo }.toSet())
        scan(5); store.saveBatch()
        assertEquals(listOf(1, 1, 2), owned().map { it.second }.sorted())
        // Once it is settled, it joins the others.
        val doubtful = store.inventory(InventoryFilter(unsureOnly = true)).first { it.photo == "a.jpg" }
        val settled = store.update(doubtful.settled())
        assertEquals(3, settled.qty)
        assertNull(settled.photo)
        assertEquals(setOf("b.jpg"), store.photos())
    }

    @Test fun `knows which pictures are still needed`() {
        scan(5, unsure = true, photo = "a.jpg"); unknown("b.jpg"); scan(4)
        assertEquals(setOf("a.jpg", "b.jpg"), store.photos())
        val line = store.batch().first { it.photo != null }
        val m10 = catalog.printing(4)!!
        store.update(line.withPrinting(m10, m10.prices.first()))
        assertEquals(setOf("b.jpg"), store.photos())
    }

    // --- Guesses -----------------------------------------------------------------------------------

    @Test fun `remembers what was only guessed`() {
        val line = scan(4, foil = true, condition = Condition.LP, finishGuessed = true, conditionGuessed = true)
        assertTrue(line.finishGuessed && line.conditionGuessed)
        assertEquals(line, store.batch().single())
        store.saveBatch()
        assertTrue(store.inventory(InventoryFilter()).single().run { finishGuessed && conditionGuessed })
    }

    @Test fun `what somebody chose is no longer a guess`() {
        val line = scan(4, foil = true, condition = Condition.LP, finishGuessed = true, conditionGuessed = true)
        assertFalse(line.withFinish(catalog.printing(4)!!.prices.first()).finishGuessed)
        val chosen = line.withCondition(Condition.LP)
        assertEquals(Condition.LP to false, chosen.condition to chosen.conditionGuessed)
        assertTrue("the finish is a guess all the same", chosen.finishGuessed)
    }

    @Test fun `a guessed copy doesn't join one that was chosen, until both are saved`() {
        scan(4, finishGuessed = true); scan(4)
        assertEquals(listOf(4 to 1, 4 to 1), batch())
        store.saveBatch()
        assertEquals(listOf(4 to 2), owned())
        assertTrue(store.inventory(InventoryFilter()).single().finishGuessed)
        scan(4, conditionGuessed = true); store.saveBatch()
        assertTrue(store.inventory(InventoryFilter()).single().run { finishGuessed && conditionGuessed && qty == 3 })
    }

    @Test fun `an inventory from the first version keeps everything`() {
        val old = testDb(folder.root.resolve("old.db"))
        old.run(
            "CREATE TABLE line (id INTEGER PRIMARY KEY AUTOINCREMENT, saved INTEGER NOT NULL, card_id INTEGER NOT NULL, game TEXT NOT NULL, " +
                "name TEXT NOT NULL, set_code TEXT NOT NULL, set_name TEXT NOT NULL, number TEXT NOT NULL, rarity TEXT NOT NULL, " +
                "variant TEXT NOT NULL, finish TEXT NOT NULL, condition TEXT NOT NULL, language TEXT NOT NULL, qty INTEGER NOT NULL, " +
                "cents INTEGER, unsure INTEGER NOT NULL, time INTEGER NOT NULL, search TEXT NOT NULL)",
        )
        old.run("CREATE INDEX line_card ON line (card_id, finish, condition, language, saved)")
        old.run("CREATE INDEX line_saved ON line (saved, time)")
        for (saved in 0..1) old.run(
            "INSERT INTO line (saved, card_id, game, name, set_code, set_name, number, rarity, variant, finish, condition, language, " +
                "qty, cents, unsure, time, search) VALUES ($saved, 4, 'm', 'Lightning Bolt', 'M10', 'Magic 2010 (M10)', '146', 'C', '', " +
                "'Foil', 'LP', 'English', 3, 900, 1, 77, 'lightning bolt magic 2010 m10 m10 146')",
        )
        store = InventoryStore(old)
        store.upgrade(from = 1)
        val line = store.inventory(InventoryFilter(text = "bolt")).single()
        assertEquals(listOf("Lightning Bolt", "Foil", Condition.LP, 3, 900, true, 77L), line.run { listOf(name, finish, condition, qty, cents, unsure, time) })
        assertFalse(line.finishGuessed || line.conditionGuessed)
        assertNull(line.photo)
        unknown("a.jpg")
        assertEquals(1, store.unknowns().size)
        scan(4, foil = true, condition = Condition.LP, conditionGuessed = true)
        store.saveBatch()
        assertEquals(7, store.inventory(InventoryFilter()).single().qty)
    }

    // --- The inventory ---------------------------------------------------------------------------

    @Test fun `saving moves the batch into the inventory`() {
        scan(10); scan(4); scan(4)
        assertTrue(owned().isEmpty())
        store.saveBatch()
        assertTrue(batch().isEmpty())
        assertEquals(setOf(10 to 1, 4 to 2), owned().toSet())
    }

    @Test fun `saving adds to cards already owned`() {
        scan(4); store.saveBatch()
        scan(4); scan(10); scan(4); store.saveBatch()
        assertEquals(setOf(4 to 3, 10 to 1), owned().toSet())
    }

    @Test fun `foil, condition and language keep cards apart`() {
        scan(4); scan(4, foil = true); scan(4, condition = Condition.MP); scan(4, language = "Japanese"); scan(4)
        store.saveBatch()
        assertEquals(listOf(1, 1, 1, 2), store.inventory(InventoryFilter()).map { it.qty }.sorted())
    }

    @Test fun `finds cards by any words of name, set, code or number`() {
        for (id in listOf(4, 10, 12, 105, 113, 201)) scan(id)
        store.saveBatch()
        fun find(text: String) = owned(InventoryFilter(text = text)).map { it.first }.toSet()
        assertEquals(setOf(4), find("bolt light"))
        assertEquals(setOf(10), find("kaladesh"))
        assertEquals(setOf(12), find("dsk 309"))
        assertEquals(setOf(105), find("63/198"))
        assertEquals(setOf(113), find("farfetch'd"))
        assertEquals(setOf(201), find("elsa snow"))
        assertTrue(find("100% nothing_like this").isEmpty())
        assertEquals(6, find("  ").size)
    }

    @Test fun `filters by game, set and doubt`() {
        for (id in listOf(4, 10, 105, 201)) scan(id, unsure = id == 4)
        store.saveBatch()
        assertEquals(setOf(4, 10), owned(InventoryFilter(game = Game.MAGIC)).map { it.first }.toSet())
        assertEquals(listOf(10), owned(InventoryFilter(setName = "Kaladesh")).map { it.first })
        assertEquals(listOf(4), owned(InventoryFilter(unsureOnly = true)).map { it.first })
        assertEquals(listOf("Kaladesh", "Magic 2010 (M10)"), store.setNames(Game.MAGIC))
        assertEquals(4, store.setNames(null).size)
    }

    @Test fun `sorts by value, name, set or most recent`() {
        for (id in listOf(4, 10, 207, 106)) scan(id) // 1.10, 2.10, no price, 4.20
        store.saveBatch()
        fun sorted(sort: Sort) = owned(InventoryFilter(sort = sort)).map { it.first }
        assertEquals(listOf(106, 10, 4, 207), sorted(Sort.PRICE))
        assertEquals(listOf(207, 4, 106, 10), sorted(Sort.NAME))
        assertEquals(listOf(106, 207, 10, 4), sorted(Sort.RECENT))
        assertEquals(listOf(10, 4, 207, 106), sorted(Sort.SET))
    }

    @Test fun `totals follow the filter`() {
        scan(4); scan(4); scan(105); scan(207)
        store.saveBatch()
        assertEquals(Totals(4, 232, 1), store.inventoryTotals(InventoryFilter()))
        assertEquals(Totals(2, 220, 0), store.inventoryTotals(InventoryFilter(game = Game.MAGIC)))
        assertEquals(Totals(0, 0, 0), store.inventoryTotals(InventoryFilter(text = "nothing")))
    }

    @Test fun `editing an owned card into one you already own merges them`() {
        scan(4); scan(5); store.saveBatch()
        val m11 = store.inventory(InventoryFilter(text = "m11")).single()
        val m10 = catalog.printing(4)!!
        val merged = store.update(m11.withPrinting(m10, Finishes.pick(m10.prices, false)))
        assertEquals(2, merged.qty)
        assertEquals(listOf(4 to 2), owned())
    }

    // --- New prices ------------------------------------------------------------------------------

    @Test fun `new prices apply to the batch and the inventory`() {
        scan(4); scan(10); store.saveBatch(); scan(4)
        val newer = CatalogText.read(SampleCards.text().text().replace("\t146\tC\t\t0:110;1:900", "\t146\tC\t\t0:175;1:950"))
        assertEquals(1, store.reprice(newer))
        assertEquals(175, store.batch().single().cents)
        assertEquals(175, store.inventory(InventoryFilter(text = "bolt")).single().cents)
        assertEquals(210, store.inventory(InventoryFilter(text = "copter")).single().cents)
    }

    @Test fun `a card missing from the new list, or without a price there, keeps its last price`() {
        scan(4); scan(10); store.saveBatch()
        val newer = CatalogText().apply {
            val set = set(Game.MAGIC, "M10", "Magic 2010 (M10)", "2009-07-17")
            card(4, set, "Lightning Bolt", "146", "Normal" to null)
        }.build()
        store.reprice(newer)
        assertEquals(setOf(110, 210), store.inventory(InventoryFilter()).map { it.cents }.toSet())
    }

    // --- Size ------------------------------------------------------------------------------------

    @Test fun `thousands of cards save in one go`() {
        val ids = (0 until catalog.size).map { catalog.at(it).id }
        store.inOneGo { repeat(5_000) { scan(ids[it % ids.size]) } }
        store.saveBatch()
        assertEquals(5_000, store.inventoryTotals(InventoryFilter()).cards)
        assertEquals(ids.size, owned().size)
        assertTrue(batch().isEmpty())
    }
}

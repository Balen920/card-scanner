package cardscanner.core

enum class Condition(val short: String, val title: String) {
    NM("NM", "Near Mint"),
    LP("LP", "Lightly Played"),
    MP("MP", "Moderately Played"),
    HP("HP", "Heavily Played"),
    DMG("DMG", "Damaged"),
}

/** Languages to choose from. Prices are always those of the English card. */
val LANGUAGES = listOf("English", "Japanese", "German", "French", "Italian", "Spanish", "Portuguese", "Korean", "Chinese")

/** One line of the batch or the inventory: some copies of one card in one finish, condition and language. */
data class CardLine(
    val rowId: Long,
    /** False while it is part of the batch being scanned. */
    val saved: Boolean,
    /** The TCGplayer product number. */
    val cardId: Int,
    val game: Game,
    val name: String,
    val setCode: String,
    val setName: String,
    val number: String,
    val rarity: String,
    val variant: String,
    val finish: String,
    val condition: Condition,
    val language: String,
    val qty: Int,
    /** Price of one copy; null when unknown. */
    val cents: Int?,
    /** The printing is a guess that nobody has confirmed yet. */
    val unsure: Boolean,
    val time: Long,
    /** The camera only guessed the finish, or the condition. */
    val finishGuessed: Boolean = false,
    val conditionGuessed: Boolean = false,
    /** The file with the picture that was taken of the card, as long as it is unsure. */
    val photo: String? = null,
    /** Its number in the batch, counting from 1. For several copies, that of the last one. */
    val place: Int = 0,
) {
    val totalCents: Long? get() = cents?.let { it.toLong() * qty }

    // What somebody chose is no longer a guess.

    fun withFinish(price: FinishPrice) = copy(finish = price.finish, cents = price.cents, finishGuessed = false)

    fun withCondition(condition: Condition) = copy(condition = condition, conditionGuessed = false)

    /** The same copies, as another printing. */
    fun withPrinting(printing: Printing, price: FinishPrice?) = copy(
        cardId = printing.id, game = printing.game, name = printing.name.display,
        setCode = printing.set.code, setName = printing.set.name, number = printing.number,
        rarity = printing.rarity, variant = printing.variant,
        finish = price?.finish ?: "Normal", cents = price?.cents,
    ).settled()

    /** Somebody has confirmed the printing, so the picture isn't needed anymore. */
    fun settled() = copy(unsure = false, photo = null)

    companion object {
        /** One copy of a card for the batch, near mint and in English. */
        fun of(printing: Printing, price: FinishPrice?, time: Long) = CardLine(
            0, false, printing.id, printing.game, printing.name.display, printing.set.code, printing.set.name,
            printing.number, printing.rarity, printing.variant, price?.finish ?: "Normal", Condition.NM, LANGUAGES.first(),
            1, price?.cents, unsure = false, time = time,
        )
    }
}

/** A card on the review pile: it wasn't recognized, so somebody has to look it up by its [photo]. */
data class Unknown(
    val rowId: Long,
    /** The file with the picture that was taken of it. */
    val photo: String,
    /** Its number in the current batch, or 0 if it comes from an earlier one. */
    val place: Int,
    val condition: Condition,
    val conditionGuessed: Boolean,
    val language: String,
    /** Whether the switch was set to foil when it was scanned. */
    val foil: Boolean,
    val time: Long,
)

enum class Sort(val title: String) { RECENT("Newest"), PRICE("Price"), NAME("Name"), SET("Set") }

data class InventoryFilter(
    val text: String = "",
    val game: Game? = null,
    val setName: String? = null,
    val unsureOnly: Boolean = false,
    val sort: Sort = Sort.RECENT,
)

/** [cents] leaves out the [unpriced] copies. */
data class Totals(val cards: Int, val cents: Long, val unpriced: Int)

/**
 * The batch being scanned and everything owned. Every change is written at once, so closing the
 * app in the middle of a stack loses nothing.
 */
class InventoryStore(private val db: Db) {

    /** Sets up an empty database. */
    fun create() {
        db.run(
            """
            CREATE TABLE line (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                saved INTEGER NOT NULL,
                card_id INTEGER NOT NULL,
                game TEXT NOT NULL,
                name TEXT NOT NULL,
                set_code TEXT NOT NULL,
                set_name TEXT NOT NULL,
                number TEXT NOT NULL,
                rarity TEXT NOT NULL,
                variant TEXT NOT NULL,
                finish TEXT NOT NULL,
                condition TEXT NOT NULL,
                language TEXT NOT NULL,
                qty INTEGER NOT NULL,
                cents INTEGER,
                unsure INTEGER NOT NULL,
                time INTEGER NOT NULL,
                search TEXT NOT NULL,
                finish_guessed INTEGER NOT NULL DEFAULT 0,
                condition_guessed INTEGER NOT NULL DEFAULT 0,
                photo TEXT,
                place INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.run("CREATE INDEX line_card ON line (card_id, finish, condition, language, saved)")
        db.run("CREATE INDEX line_saved ON line (saved, time)")
        createReviewPile()
    }

    /** Brings a database of an earlier version up to date. */
    fun upgrade(from: Int) {
        if (from >= 2) return
        db.run("ALTER TABLE line ADD COLUMN finish_guessed INTEGER NOT NULL DEFAULT 0")
        db.run("ALTER TABLE line ADD COLUMN condition_guessed INTEGER NOT NULL DEFAULT 0")
        db.run("ALTER TABLE line ADD COLUMN photo TEXT")
        db.run("ALTER TABLE line ADD COLUMN place INTEGER NOT NULL DEFAULT 0")
        createReviewPile()
    }

    private fun createReviewPile() {
        db.run(
            """
            CREATE TABLE unknown (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                photo TEXT NOT NULL,
                place INTEGER NOT NULL,
                condition TEXT NOT NULL,
                condition_guessed INTEGER NOT NULL,
                language TEXT NOT NULL,
                foil INTEGER NOT NULL,
                time INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    // --- The batch -------------------------------------------------------------------------------

    /** Adds a card to the batch. The same card twice in a row becomes one line with two copies. */
    fun add(line: CardLine): CardLine = db.transaction {
        val last = lines("WHERE saved = 0 ORDER BY place DESC, id DESC LIMIT 1").firstOrNull()
        if (last != null && last.place <= line.place && last.isLike(line)) {
            last.copy(qty = last.qty + line.qty, time = line.time, place = line.place).also(::write)
        } else {
            line.copy(rowId = insert(line))
        }
    }

    /** The number of the next card in this batch, counting from 1. */
    fun nextPlace(): Int = 1 + db.query(
        "SELECT MAX(COALESCE((SELECT MAX(place) FROM line WHERE saved = 0), 0), COALESCE((SELECT MAX(place) FROM unknown), 0))",
    ) { it.int(0) }.single()

    /** The current batch, newest first. */
    fun batch(): List<CardLine> = lines("WHERE saved = 0 ORDER BY place DESC, id DESC")

    fun batchTotals(): Totals = totals("WHERE saved = 0")

    /** Takes back the card that was scanned last, whether it was recognized or not. */
    fun undo(): Unit = db.transaction {
        val line = lines("WHERE saved = 0 ORDER BY place DESC, id DESC LIMIT 1").firstOrNull()
        val card = unknowns().firstOrNull { it.place > 0 }
        when {
            card != null && card.place > (line?.place ?: 0) -> remove(card)
            line == null -> Unit
            line.qty > 1 -> write(line.copy(qty = line.qty - 1))
            else -> remove(line)
        }
    }

    /**
     * More is known now about the card scanned last: makes the [change] to one copy on [line].
     * Returns null when the line has been removed in the meantime.
     */
    fun correct(line: CardLine, change: (CardLine) -> CardLine): CardLine? = db.transaction {
        val now = lines("WHERE saved = 0 AND id = ?", line.rowId).firstOrNull() ?: return@transaction null
        val better = change(now)
        when {
            better.copy(place = now.place) == now -> now
            now.qty == 1 -> better.also(::write)
            else -> {
                // The copies lie on top of each other. Without the last one, the line ends one card earlier.
                write(now.copy(qty = now.qty - 1, place = if (better.place == now.place) now.place - 1 else now.place))
                better.copy(qty = 1).let { it.copy(rowId = insert(it)) }
            }
        }
    }

    /** Moves the batch into the inventory, adding to what is already owned. */
    fun saveBatch(): Unit = db.transaction {
        // A card that is still in doubt stays apart, with its picture.
        db.run("UPDATE line SET saved = 1, place = 0 WHERE saved = 0 AND photo IS NOT NULL")
        db.run(
            """
            UPDATE line SET
                qty = qty + (SELECT SUM(b.qty) FROM line b WHERE b.saved = 0 AND $SAME_CARD),
                unsure = MAX(unsure, (SELECT MAX(b.unsure) FROM line b WHERE b.saved = 0 AND $SAME_CARD)),
                time = (SELECT MAX(b.time) FROM line b WHERE b.saved = 0 AND $SAME_CARD),
                finish_guessed = MAX(finish_guessed, (SELECT MAX(b.finish_guessed) FROM line b WHERE b.saved = 0 AND $SAME_CARD)),
                condition_guessed = MAX(condition_guessed, (SELECT MAX(b.condition_guessed) FROM line b WHERE b.saved = 0 AND $SAME_CARD))
            WHERE saved = 1 AND EXISTS (SELECT 1 FROM line b WHERE b.saved = 0 AND $SAME_CARD)
            """.trimIndent(),
        )
        db.run(
            """
            INSERT INTO line ($COLUMNS)
            SELECT 1, card_id, game, name, set_code, set_name, number, rarity, variant, finish, condition, language,
                   SUM(qty), cents, MAX(unsure), MAX(time), search, MAX(finish_guessed), MAX(condition_guessed), NULL, 0
            FROM line
            WHERE saved = 0 AND NOT EXISTS (SELECT 1 FROM line b WHERE b.saved = 1 AND $SAME_CARD)
            GROUP BY card_id, finish, condition, language
            """.trimIndent(),
        )
        db.run("UPDATE unknown SET place = 0")
        discardBatch()
    }

    /** Forgets the batch; for finding out what a stack is worth without owning it. */
    fun discardBatch(): Unit = db.transaction {
        db.run("DELETE FROM line WHERE saved = 0")
        db.run("DELETE FROM unknown WHERE place > 0")
    }

    // --- The review pile ---------------------------------------------------------------------------

    /** Puts a card there that wasn't recognized. */
    fun add(card: Unknown): Unknown = card.copy(
        rowId = db.insert(
            "INSERT INTO unknown (photo, place, condition, condition_guessed, language, foil, time) VALUES (?, ?, ?, ?, ?, ?, ?)",
            card.photo, card.place, card.condition.name, if (card.conditionGuessed) 1 else 0, card.language, if (card.foil) 1 else 0, card.time,
        ),
    )

    /** The cards nobody has looked up yet, newest first. */
    fun unknowns(): List<Unknown> =
        db.query("SELECT id, photo, place, condition, condition_guessed, language, foil, time FROM unknown ORDER BY id DESC") { row ->
            Unknown(
                row.long(0), row.text(1), row.int(2), condition(row.text(3)), row.int(4) == 1, row.text(5), row.int(6) == 1, row.long(7),
            )
        }

    /** Somebody has looked the card up: it joins the batch. */
    fun settle(card: Unknown, printing: Printing): CardLine = db.transaction {
        remove(card)
        add(
            CardLine.of(printing, Finishes.pick(printing.prices, card.foil), card.time).copy(
                condition = card.condition, conditionGuessed = card.conditionGuessed, language = card.language, place = card.place,
            ),
        )
    }

    fun remove(card: Unknown) {
        db.run("DELETE FROM unknown WHERE id = ?", card.rowId)
    }

    /** The files with pictures that are still needed. */
    fun photos(): Set<String> =
        db.query("SELECT photo FROM line WHERE photo IS NOT NULL UNION SELECT photo FROM unknown") { it.text(0) }.toSet()

    // --- The inventory -----------------------------------------------------------------------------

    fun inventory(filter: InventoryFilter): List<CardLine> {
        val (where, args) = where(filter)
        val order = when (filter.sort) {
            Sort.RECENT -> "time DESC, id DESC"
            Sort.PRICE -> "cents IS NULL, cents DESC, name"
            Sort.NAME -> "name COLLATE NOCASE, set_name, CAST(number AS INTEGER), number"
            Sort.SET -> "set_name, CAST(number AS INTEGER), number, name"
        }
        return lines("$where ORDER BY $order", *args)
    }

    fun inventoryTotals(filter: InventoryFilter): Totals = where(filter).let { (where, args) -> totals(where, *args) }

    /** Sets that something is owned from, in alphabetical order. */
    fun setNames(game: Game?): List<String> =
        if (game == null) {
            db.query("SELECT DISTINCT set_name FROM line WHERE saved = 1 ORDER BY set_name") { it.text(0) }
        } else {
            db.query("SELECT DISTINCT set_name FROM line WHERE saved = 1 AND game = ? ORDER BY set_name", game.code) { it.text(0) }
        }

    private fun where(filter: InventoryFilter): Pair<String, Array<Any?>> {
        val conditions = mutableListOf("saved = 1")
        val args = ArrayList<Any?>()
        filter.game?.let { conditions += "game = ?"; args += it.code }
        filter.setName?.let { conditions += "set_name = ?"; args += it }
        if (filter.unsureOnly) conditions += "unsure = 1"
        for (word in Fold.normalize(filter.text).split(' ').filter { it.isNotEmpty() }) {
            conditions += "search LIKE ?"
            args += "%$word%" // only letters and digits are left at this point
        }
        return "WHERE " + conditions.joinToString(" AND ") to args.toTypedArray()
    }

    // --- Both ------------------------------------------------------------------------------------------

    /**
     * Stores a changed line and returns it as it is now. When it has become the same as another
     * line in the inventory, the two are merged.
     */
    fun update(line: CardLine): CardLine = db.transaction {
        val twin = if (!line.saved || line.photo != null) null else {
            lines(
                "WHERE saved = 1 AND photo IS NULL AND id != ? AND card_id = ? AND finish = ? AND condition = ? AND language = ?",
                line.rowId, line.cardId, line.finish, line.condition.name, line.language,
            ).firstOrNull()
        }
        if (twin == null) {
            line.also(::write)
        } else {
            remove(twin)
            line.copy(
                qty = line.qty + twin.qty, unsure = line.unsure || twin.unsure,
                finishGuessed = line.finishGuessed || twin.finishGuessed, conditionGuessed = line.conditionGuessed || twin.conditionGuessed,
            ).also(::write)
        }
    }

    fun remove(line: CardLine) {
        db.run("DELETE FROM line WHERE id = ?", line.rowId)
    }

    /** Restores a line that was removed a moment ago. */
    fun putBack(line: CardLine): CardLine = db.transaction {
        db.run("INSERT INTO line ($COLUMNS, id) VALUES ($PLACES, ?)", *values(line), line.rowId)
        update(line) // the same card may have been saved since then
    }

    /**
     * Applies new prices and returns how many cards changed. A card that is no longer listed, or
     * has no price today, keeps the last one.
     */
    fun reprice(catalog: Catalog): Int = db.transaction {
        db.query("SELECT DISTINCT card_id, finish FROM line") { it.int(0) to it.text(1) }.count { (id, finish) ->
            val cents = catalog.printing(id)?.prices?.firstOrNull { it.finish == finish }?.cents
            cents != null &&
                db.run("UPDATE line SET cents = ? WHERE card_id = ? AND finish = ? AND cents IS NOT ?", cents, id, finish, cents) > 0
        }
    }

    /** Makes many changes much faster by writing them together. */
    fun <T> inOneGo(block: () -> T): T = db.transaction(block)

    /** Whether both can be one line. */
    private fun CardLine.isLike(other: CardLine) = photo == null && other.photo == null && traits() == other.traits()

    private fun CardLine.traits() = listOf(cardId, finish, condition, language, unsure, finishGuessed, conditionGuessed)

    private fun lines(rest: String, vararg args: Any?): List<CardLine> =
        db.query("SELECT id, $COLUMNS FROM line $rest", *args) { row ->
            CardLine(
                rowId = row.long(0), saved = row.int(1) == 1, cardId = row.int(2),
                game = Game.of(row.text(3)) ?: Game.MAGIC, name = row.text(4), setCode = row.text(5),
                setName = row.text(6), number = row.text(7), rarity = row.text(8), variant = row.text(9),
                finish = row.text(10), condition = condition(row.text(11)),
                language = row.text(12), qty = row.int(13), cents = if (row.isNull(14)) null else row.int(14),
                unsure = row.int(15) == 1, time = row.long(16), // 17 is only for searching
                finishGuessed = row.int(18) == 1, conditionGuessed = row.int(19) == 1,
                photo = if (row.isNull(20)) null else row.text(20), place = row.int(21),
            )
        }

    private fun condition(name: String) = Condition.entries.firstOrNull { it.name == name } ?: Condition.NM

    private fun totals(where: String, vararg args: Any?): Totals = db.query(
        "SELECT COALESCE(SUM(qty), 0), COALESCE(SUM(qty * cents), 0), " +
            "COALESCE(SUM(CASE WHEN cents IS NULL THEN qty ELSE 0 END), 0) FROM line $where",
        *args,
    ) { Totals(it.int(0), it.long(1), it.int(2)) }.single()

    private fun insert(line: CardLine): Long =
        db.insert("INSERT INTO line ($COLUMNS) VALUES ($PLACES)", *values(line))

    private fun write(line: CardLine) {
        db.run(
            "UPDATE line SET ${COLUMNS.split(", ").joinToString { "$it = ?" }} WHERE id = ?",
            *values(line), line.rowId,
        )
    }

    private fun values(line: CardLine): Array<Any?> = arrayOf(
        if (line.saved) 1 else 0, line.cardId, line.game.code, line.name, line.setCode, line.setName, line.number,
        line.rarity, line.variant, line.finish, line.condition.name, line.language, line.qty, line.cents,
        if (line.unsure) 1 else 0, line.time,
        Fold.normalize("${line.name} ${line.setName} ${line.setCode} ${line.number} ${line.variant}"),
        if (line.finishGuessed) 1 else 0, if (line.conditionGuessed) 1 else 0, line.photo, line.place,
    )

    companion object {
        const val VERSION = 2

        private const val COLUMNS = "saved, card_id, game, name, set_code, set_name, number, rarity, variant, " +
            "finish, condition, language, qty, cents, unsure, time, search, finish_guessed, condition_guessed, photo, place"
        private val PLACES = COLUMNS.split(", ").joinToString { "?" }
        private const val SAME_CARD = "b.card_id = line.card_id AND b.finish = line.finish " +
            "AND b.condition = line.condition AND b.language = line.language AND b.photo IS NULL AND line.photo IS NULL"
    }
}

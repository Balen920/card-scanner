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
        finish = price?.finish ?: "Normal", cents = price?.cents, unsure = false,
    )
}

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
                condition_guessed INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.run("CREATE INDEX line_card ON line (card_id, finish, condition, language, saved)")
        db.run("CREATE INDEX line_saved ON line (saved, time)")
    }

    /** Brings a database of an earlier version up to date. */
    fun upgrade(from: Int) {
        if (from < 2) for (column in listOf("finish_guessed", "condition_guessed")) {
            db.run("ALTER TABLE line ADD COLUMN $column INTEGER NOT NULL DEFAULT 0")
        }
    }

    // --- The batch -------------------------------------------------------------------------------

    /** Adds one copy. The same card twice in a row becomes one line with two copies. */
    fun addScan(
        printing: Printing, price: FinishPrice?, condition: Condition, language: String, unsure: Boolean, time: Long,
        finishGuessed: Boolean = false, conditionGuessed: Boolean = false,
    ): CardLine = db.transaction {
        val line = CardLine(
            0, false, printing.id, printing.game, printing.name.display, printing.set.code, printing.set.name,
            printing.number, printing.rarity, printing.variant, price?.finish ?: "Normal", condition, language,
            1, price?.cents, unsure, time, finishGuessed, conditionGuessed,
        )
        val last = lines("WHERE saved = 0 ORDER BY id DESC LIMIT 1").firstOrNull()
        if (last != null && last.key() == line.key() && last.doubts() == line.doubts()) {
            last.copy(qty = last.qty + 1, time = time).also(::write)
        } else {
            line.copy(rowId = insert(line))
        }
    }

    /** The current batch, newest first. */
    fun batch(): List<CardLine> = lines("WHERE saved = 0 ORDER BY id DESC")

    fun batchTotals(): Totals = totals("WHERE saved = 0")

    /** Takes back the last copy scanned and returns the line it was on, or null when the batch is empty. */
    fun undo(): CardLine? = db.transaction {
        val last = lines("WHERE saved = 0 ORDER BY id DESC LIMIT 1").firstOrNull()
        if (last != null) if (last.qty > 1) write(last.copy(qty = last.qty - 1)) else remove(last)
        last
    }

    /**
     * More is known now about the card scanned last: makes the [change] to one copy on [line].
     * Returns null when the line has been removed in the meantime.
     */
    fun correct(line: CardLine, change: (CardLine) -> CardLine): CardLine? = db.transaction {
        val now = lines("WHERE saved = 0 AND id = ?", line.rowId).firstOrNull()
        when {
            now == null -> null
            now.qty == 1 -> change(now).also(::write)
            else -> {
                write(now.copy(qty = now.qty - 1))
                change(now).copy(qty = 1).let { it.copy(rowId = insert(it)) }
            }
        }
    }

    /** Moves the batch into the inventory, adding to what is already owned. */
    fun saveBatch(): Unit = db.transaction {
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
                   SUM(qty), cents, MAX(unsure), MAX(time), search, MAX(finish_guessed), MAX(condition_guessed)
            FROM line
            WHERE saved = 0 AND NOT EXISTS (SELECT 1 FROM line b WHERE b.saved = 1 AND $SAME_CARD)
            GROUP BY card_id, finish, condition, language
            """.trimIndent(),
        )
        db.run("DELETE FROM line WHERE saved = 0")
        Unit
    }

    /** Forgets the batch; for finding out what a stack is worth without owning it. */
    fun discardBatch() {
        db.run("DELETE FROM line WHERE saved = 0")
    }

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
        val twin = if (!line.saved) null else {
            lines(
                "WHERE saved = 1 AND id != ? AND card_id = ? AND finish = ? AND condition = ? AND language = ?",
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

    private fun CardLine.key() = listOf(cardId, finish, condition, language)

    private fun CardLine.doubts() = listOf(unsure, finishGuessed, conditionGuessed)

    private fun lines(rest: String, vararg args: Any?): List<CardLine> =
        db.query("SELECT id, $COLUMNS FROM line $rest", *args) { row ->
            CardLine(
                rowId = row.long(0), saved = row.int(1) == 1, cardId = row.int(2),
                game = Game.of(row.text(3)) ?: Game.MAGIC, name = row.text(4), setCode = row.text(5),
                setName = row.text(6), number = row.text(7), rarity = row.text(8), variant = row.text(9),
                finish = row.text(10), condition = Condition.entries.firstOrNull { it.name == row.text(11) } ?: Condition.NM,
                language = row.text(12), qty = row.int(13), cents = if (row.isNull(14)) null else row.int(14),
                unsure = row.int(15) == 1, time = row.long(16), // 17 is only for searching
                finishGuessed = row.int(18) == 1, conditionGuessed = row.int(19) == 1,
            )
        }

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
        if (line.finishGuessed) 1 else 0, if (line.conditionGuessed) 1 else 0,
    )

    companion object {
        const val VERSION = 2

        private const val COLUMNS = "saved, card_id, game, name, set_code, set_name, number, rarity, variant, " +
            "finish, condition, language, qty, cents, unsure, time, search, finish_guessed, condition_guessed"
        private val PLACES = COLUMNS.split(", ").joinToString { "?" }
        private const val SAME_CARD = "b.card_id = line.card_id AND b.finish = line.finish " +
            "AND b.condition = line.condition AND b.language = line.language"
    }
}

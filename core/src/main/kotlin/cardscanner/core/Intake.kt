package cardscanner.core

/** The switches as they were when a card was put down. Null leaves it to the camera. */
data class Switches(
    val game: Game? = null,
    val foil: Boolean? = null,
    val condition: Condition? = null,
    val language: String = LANGUAGES.first(),
)

/** Everything that is known about a card so far. */
class Finding(
    /** Null when it wasn't recognized. */
    val match: CardMatch?,
    val look: Look,
    /** The file with its picture, in case somebody has to look at it later. */
    val photo: String,
)

/**
 * Puts the cards from the camera into the batch. A card is announced when its picture is taken.
 * Which one it is becomes known a little later, and more about it perhaps later still, while the
 * next ones are already being taken.
 *
 * Everything that changes the batch while scanning goes through here, always on the same thread.
 */
class Intake(private val store: InventoryStore) {

    /** What to tell somebody who isn't looking at the screen. */
    enum class News {
        NOTHING,

        /** A card counts for which there was no beep when its picture was taken. */
        ADDED,

        /** This one is worth pulling out. */
        VALUABLE,
    }

    /** Cards from this price on are worth pulling out. */
    var alertCents = Int.MAX_VALUE

    private class Card(val number: Long, val kind: Take.Kind, val switches: Switches, val time: Long) {
        var line: CardLine? = null
        var unknown: Unknown? = null

        /** Its number in the batch. */
        var place = 0

        /** What it is as far as the camera can tell, or what somebody said it is. */
        var printing: Printing? = null
    }

    /** Cards that are still being read. */
    private val waiting = LinkedHashMap<Long, Card>()

    /** Cards that count, oldest first. The camera may still find out more about them. */
    private val pile = ArrayDeque<Card>()

    /** Somebody was just told to pull out the card [valued], and may dig for it: the one [below] will come to light. */
    private class Alert(val valued: Printing, val below: Printing?, val given: Long) {
        var digging = false

        /** How many cards have been put down since. */
        var followers = 0
    }

    private var alert: Alert? = null

    /** The card that was last found to be worth pulling out. */
    var valuable: CardLine? = null
        private set

    /** How many cards are still being read. */
    val reading: Int get() = waiting.values.count { it.kind == Take.Kind.NEW }

    /** How many cards of this batch have been put down so far. */
    val count: Int get() = store.nextPlace() - 1 + reading

    /** A picture of another card was taken, or of one that nobody could make out before. */
    fun take(card: Long, kind: Take.Kind, switches: Switches, time: Long) {
        if (pile.none { it.number == card }) waiting[card] = Card(card, kind, switches, time)
    }

    /** Something was found out about a card. This may happen several times, each time with everything known by then. */
    fun find(card: Long, finding: Finding, time: Long): News {
        pile.firstOrNull { it.number == card }?.let { return improve(it, finding, time) }
        val new = waiting.remove(card) ?: return News.NOTHING // somebody took it back
        val match = finding.match
        if (!new.kind.isCard(match) || isBeingDugUp(new, match?.printing)) return News.NOTHING
        if (match == null) {
            putAside(new, finding)
            return News.NOTHING
        }
        if (new.kind == Take.Kind.AFTER_BREAK) {
            val top = pile.lastOrNull()
            // From another angle it may look like another printing.
            if (top != null && top.printing?.name == match.printing.name) return News.NOTHING
            if (top != null && top.printing == null) return improve(top, finding, time)
        }
        put(new, match, finding)
        return if (isValuable(new, time)) News.VALUABLE else if (new.kind == Take.Kind.NEW) News.NOTHING else News.ADDED
    }

    /**
     * Pulling a card out of the pile uncovers others for a moment: that card itself or the one below,
     * then the one that is put back on top. They have been counted already.
     */
    private fun isBeingDugUp(card: Card, printing: Printing?): Boolean {
        val alert = alert ?: return false
        if (card.time < alert.given) return false // it was taken before anybody knew
        if (card.time > alert.given + LONGEST_DIG || alert.followers > MOST_FOLLOWERS) {
            this.alert = null
            return false
        }
        if (printing == null) return alert.digging
        val top = pile.lastOrNull()?.printing
        val isBuried = printing == alert.valued || printing == alert.below ||
            (alert.digging && pile.takeLast(MOST_FOLLOWERS + 2).any { it.printing == printing })
        if (printing != top && isBuried) {
            alert.digging = true
            return true
        }
        if (!alert.digging) return false
        this.alert = null
        return printing == top && printing != alert.valued
    }

    private fun put(card: Card, match: CardMatch, finding: Finding) {
        if (card !in pile) pileUp(card)
        card.line = store.add(line(card, match, finding))
        card.printing = match.printing
    }

    private fun putAside(card: Card, finding: Finding) {
        pileUp(card)
        val switches = card.switches
        card.unknown = store.add(
            Unknown(
                0, finding.photo, card.place, switches.condition ?: finding.look.wear?.condition ?: Condition.NM,
                conditionGuessed = switches.condition == null, switches.language, switches.foil == true, card.time,
            ),
        )
    }

    private fun pileUp(card: Card) {
        card.place = store.nextPlace()
        pile += card
        if (pile.size > REMEMBERED) pile.removeFirst()
        alert?.let { if (card.time >= it.given) it.followers++ }
    }

    private fun improve(card: Card, finding: Finding, time: Long): News {
        val match = finding.match ?: return News.NOTHING
        val before = card.line
        val unknown = card.unknown
        if (before != null) {
            val better = line(card, match, finding)
            card.line = store.correct(before) { now -> better.copy(rowId = now.rowId, qty = now.qty, time = now.time) }
            card.printing = match.printing
            if ((before.cents ?: 0) >= alertCents) return News.NOTHING // that is known already
        } else if (unknown != null) {
            store.remove(unknown)
            card.unknown = null
            put(card, match, finding)
        }
        return if (isValuable(card, time)) News.VALUABLE else News.NOTHING
    }

    private fun isValuable(card: Card, time: Long): Boolean {
        val line = card.line ?: return false
        if ((line.cents ?: 0) < alertCents) return false
        valuable = line
        alert = Alert(card.printing!!, pile.getOrNull(pile.indexOf(card) - 1)?.printing, time)
        return true
    }

    private fun line(card: Card, match: CardMatch, finding: Finding): CardLine {
        val switches = card.switches
        val prices = match.printing.prices
        val finish =
            if (switches.foil == null) Finishes.guess(prices, finding.look)
            else Finishes.pick(prices, switches.foil)?.let { FinishGuess(it, guessed = false) }
        return CardLine.of(match.printing, finish?.price, card.time).copy(
            finishGuessed = finish?.guessed == true,
            condition = switches.condition ?: finding.look.wear?.condition ?: Condition.NM,
            conditionGuessed = switches.condition == null,
            language = switches.language, unsure = !match.certain, photo = finding.photo.takeIf { !match.certain }, place = card.place,
        )
    }

    // --- What somebody does by hand -------------------------------------------------------------------------
    // The camera doesn't change a card anymore that somebody has touched.

    /** Takes back the card that was put down last, even when nobody knows yet which one it is. */
    fun undo() {
        val last = waiting.values.lastOrNull { it.kind == Take.Kind.NEW }
        if (last != null) {
            waiting.remove(last.number)
        } else {
            store.undo()
            pile.removeLastOrNull()
        }
    }

    /** Adds a card that somebody looked up by name. It counts as put down now. */
    fun add(printing: Printing, switches: Switches, time: Long) {
        val card = Card(BY_HAND, Take.Kind.NEW, switches, time)
        put(card, CardMatch(printing, certain = true, nameScore = 1f, sightings = 1), Finding(null, Look(), photo = ""))
        card.line = null
    }

    fun update(line: CardLine) {
        release(line)
        store.update(line)
    }

    fun remove(line: CardLine) {
        release(line)
        store.remove(line)
    }

    private fun release(line: CardLine) = pile.filter { it.line?.rowId == line.rowId }.forEach { it.line = null }

    /** Somebody has looked up a card on the review pile. */
    fun settle(card: Unknown, printing: Printing) {
        pile.firstOrNull { it.unknown?.rowId == card.rowId }?.let {
            it.unknown = null
            it.printing = printing
        }
        store.settle(card, printing)
    }

    fun remove(card: Unknown) {
        pile.firstOrNull { it.unknown?.rowId == card.rowId }?.unknown = null
        store.remove(card)
    }

    fun putBack(line: CardLine) {
        store.putBack(line)
    }

    fun putBack(card: Unknown) {
        store.add(card)
    }

    fun save() {
        store.saveBatch()
        letGo()
    }

    fun discard() {
        waiting.clear()
        store.discardBatch()
        letGo()
    }

    /** The cards still lie there, but belong to an earlier batch now. */
    private fun letGo() = pile.forEach {
        it.line = null
        it.unknown = null
    }

    private companion object {
        const val BY_HAND = -1L

        /** So many cards may still be corrected. */
        const val REMEMBERED = 20

        /** Nobody goes on much longer than this before digging: cards, and milliseconds. */
        const val MOST_FOLLOWERS = 3
        const val LONGEST_DIG = 15_000L
    }
}

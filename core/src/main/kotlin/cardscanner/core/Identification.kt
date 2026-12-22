package cardscanner.core

/** One try at reading a card: which of its pictures, and how. */
class Attempt internal constructor(val picture: Int, val kind: Kind) {
    enum class Kind {
        /** The picture as it is. */
        WHOLE,

        /** A [CloseUp] of the title and the small print. */
        CLOSE_UP,

        /** The same for a card that was put down the wrong way round. */
        UPSIDE_DOWN,
    }
}

/** Finds out which cards pictures show. */
class Identifier(catalog: Catalog) {
    private val reader = CardReader(catalog)
    private val matcher = Matcher(catalog)

    /** Starts on another card. With [lock], only that game's cards count. */
    fun start(lock: Game?) = Identification(reader, matcher, lock)
}

/**
 * Finds out which card is in one or more pictures. Nobody is waiting, so a doubtful card gets more
 * than one look: [next] says what to try, and [read] takes in the text that was found that way.
 */
class Identification internal constructor(private val reader: CardReader, private val matcher: Matcher, private val lock: Game?) {
    private val readings = ArrayList<Reading>()
    private val tried = HashSet<Pair<Int, Attempt.Kind>>()

    /** The likeliest card, or null when nothing fits. */
    var match: CardMatch? = null
        private set

    /** Whether there is no doubt about [match]. */
    val isSure: Boolean
        get() = match?.let { it.certain && (it.sightings >= 2 || (it.proven && it.nameScore >= 0.93f)) } ?: false

    /** What the mark printed on newer Magic cards says: true for foil. */
    val mark: Boolean?
        get() {
            val foil = readings.count { it.mark == true }
            val ordinary = readings.count { it.mark == false }
            return if (foil == ordinary) null else foil > ordinary
        }

    /** What to try next when there are this many [pictures] of the card, or null when that is no use anymore. */
    fun next(pictures: Int): Attempt? {
        if (isSure) return if (missesMark()) attempt(0, Attempt.Kind.CLOSE_UP) else null
        for (picture in 0 until pictures) {
            attempt(picture, Attempt.Kind.WHOLE)?.let { return it }
            if (picture < 2) attempt(picture, Attempt.Kind.CLOSE_UP)?.let { return it }
            if (picture == 0 && !isLegible()) attempt(picture, Attempt.Kind.UPSIDE_DOWN)?.let { return it }
        }
        return null
    }

    /** The text that was found in the last attempt. */
    fun read(lines: List<OcrLine>) {
        readings += reader.read(lines, lock)
        match = matcher.resolve(readings)
    }

    private fun attempt(picture: Int, kind: Attempt.Kind): Attempt? =
        if (tried.add(picture to kind)) Attempt(picture, kind) else null

    private fun missesMark(): Boolean =
        mark == null && match!!.printing.let { it.set.hasFoilMark && Finishes.isOpen(it.prices, Look()) }

    /** Whether anything on the card could be read that belongs on one. */
    private fun isLegible() = readings.any { reading ->
        reading.setCodes.isNotEmpty() || reading.numbers.any { it.strong } || reading.names.any { it.score >= 0.7f }
    }
}

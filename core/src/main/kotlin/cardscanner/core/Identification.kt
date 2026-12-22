package cardscanner.core

/** One try at reading a card. */
class Attempt internal constructor(
    /** Which of its pictures. */
    val picture: Int,
    /** Only the title and the small print, enlarged, instead of the whole card. */
    val closeUp: Boolean,
    /** Turned around first: the card may lie with its top at the bottom of the picture. */
    val upsideDown: Boolean,
)

/** Finds out which cards pictures show. */
class Identifier(catalog: Catalog) {
    private val reader = CardReader(catalog)
    private val matcher = Matcher(catalog)
    private val habit = Habit()

    /** Starts on another card. With [lock], only that game's cards count. */
    fun start(lock: Game?) = Identification(reader, matcher, lock, habit)
}

/** Which way round the last card lay that could be read. The next one probably does, too. */
internal class Habit {
    var upsideDown = false
}

/**
 * Finds out which card is in one or more pictures. Nobody is waiting, so a doubtful card gets more
 * than one look: [next] says what to try, and [read] takes in the text that was found that way.
 */
class Identification internal constructor(
    private val reader: CardReader, private val matcher: Matcher, private val lock: Game?, private val habit: Habit,
) {
    private class Try(val reading: Reading, val upsideDown: Boolean)

    private val readings = ArrayList<Try>()
    private val tried = HashSet<Triple<Int, Boolean, Boolean>>()
    private var turned = false // in the last attempt

    /** The likeliest card, or null when nothing fits. */
    var match: CardMatch? = null
        private set

    /** Whether there is no doubt about [match]. */
    val isSure: Boolean
        get() = match?.let { it.certain && (it.sightings >= 2 || (it.proven && it.nameScore >= 0.93f)) } ?: false

    /** Whether the card lies with its top at the bottom of the picture. */
    val isUpsideDown: Boolean get() = fit(upsideDown = true) > fit(upsideDown = false)

    /** Whether enough could be read to know which way round the card lies. */
    private val isLegible: Boolean get() = maxOf(fit(upsideDown = true), fit(upsideDown = false)) >= LEGIBLE

    /** How much sense the text makes that was found one way round. */
    private fun fit(upsideDown: Boolean): Float = readings.filter { it.upsideDown == upsideDown }.maxOfOrNull { fit(it.reading) } ?: 0f

    private fun fit(reading: Reading): Float =
        (match?.let { matcher.fit(it.printing, reading) } ?: 0f) + if (reading.setCodes.isEmpty()) 0f else 1f // no nonsense looks like one

    /** What the mark printed on newer Magic cards says: true for foil. */
    val mark: Boolean?
        get() {
            val foil = readings.count { it.reading.mark == true }
            val ordinary = readings.count { it.reading.mark == false }
            return if (foil == ordinary) null else foil > ordinary
        }

    /** What to try next when there are this many [pictures] of the card, or null when that is no use anymore. */
    fun next(pictures: Int): Attempt? {
        val way = if (isLegible) isUpsideDown else habit.upsideDown
        if (isSure) return if (missesMark()) attempt(0, closeUp = true, way) else null
        for (picture in 0 until pictures) for (closeUp in listOf(false, true)) {
            if (closeUp && picture >= CLOSE_UPS) continue
            attempt(picture, closeUp, way)?.let { return it }
            if (picture == 0 && !isLegible) attempt(picture, closeUp, !way)?.let { return it }
        }
        return null
    }

    /** The text that was found in the last attempt. */
    fun read(lines: List<OcrLine>) {
        readings += Try(reader.read(lines, lock), upsideDown = turned != lines.count { it.turned } > lines.size / 2)
        match = matcher.resolve(readings.map { it.reading })
        if (isLegible) habit.upsideDown = isUpsideDown
    }

    private fun attempt(picture: Int, closeUp: Boolean, upsideDown: Boolean): Attempt? =
        if (tried.add(Triple(picture, closeUp, upsideDown))) Attempt(picture, closeUp, upsideDown).also { turned = upsideDown } else null

    private fun missesMark(): Boolean =
        mark == null && match!!.printing.let { it.set.hasFoilMark && Finishes.isOpen(it.prices, Look()) }

    private companion object {
        const val LEGIBLE = 0.9f
        const val CLOSE_UPS = 2
    }
}

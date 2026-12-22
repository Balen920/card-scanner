package cardscanner.core

/** What came of looking at one picture. */
sealed interface ScanUpdate {
    /** Nothing that looks like a card. */
    data object Waiting : ScanUpdate

    /** Something is there; [guess] is the best idea so far. */
    class Looking(val guess: String?) : ScanUpdate

    /** A card to add. */
    class Added(val match: CardMatch) : ScanUpdate

    /** The card added last can now be read better: this is the right printing. */
    class Corrected(val match: CardMatch) : ScanUpdate

    /** The card added last is still there. */
    class Holding(val match: CardMatch) : ScanUpdate
}

/** The numbers behind [ScanSession]'s decisions. Times are in milliseconds, shares from 0 to 1. */
class ScanTuning(
    /** How long to wait for a readable number before adding a card as unsure. */
    val unsureAfter: Long = 900,
    val unsureSightings: Int = 3,
    /** This much of the picture has to look different, for this long, to count as a swap. */
    val coveredShare: Float = 0.35f,
    val coveredFor: Long = 150,
    /** A picture that changes less than this is still. */
    val stillShare: Float = 0.12f,
    val stillFor: Long = 150,
    /** A card that was just added gets this long to come to rest. */
    val settleWithin: Long = 700,
    /** Text older than this no longer counts. */
    val memory: Long = 2_500,
    /** Without a picture for this long, the phone may since have been moved somewhere else. */
    val breakAfter: Long = 1_000,
)

/**
 * Decides when a card in front of the camera should be added: once for every card put there, even
 * when two copies follow each other, and never twice for the same one.
 *
 * Two signals are combined. The text says which card it is. The picture says whether that card is
 * still the one lying there: a hand reaching in, or another card sliding over it, changes most of
 * the picture for a moment, while a nudge, a shaky hand, glare or refocusing doesn't.
 *
 * Call [onPicture] for every camera picture and [onText] whenever text recognition finishes, both
 * from the same thread.
 */
class ScanSession(catalog: Catalog, private val tuning: ScanTuning = ScanTuning()) {
    private val reader = CardReader(catalog)
    private val matcher = Matcher(catalog)

    /** Only look for this game; null for any. */
    @Volatile var lock: Game? = null

    private class Seen(val reading: Reading, val time: Long)
    private class Picture(val grid: LumaGrid, val time: Long)

    /** The card that was added last and is still lying there. */
    private class Held(var match: CardMatch, var reference: LumaGrid?, var restingFrom: Long) {
        var settled = false
        var coveredFor = 0L
        var clearSince = 0L
        val readings = ArrayDeque<Reading>()
    }

    private val pictures = ArrayDeque<Picture>()
    private var stillSince = Long.MAX_VALUE
    private var held: Held? = null

    /** The card that was taken away last. It may stay half visible for a moment while a hand removes it. */
    private var leaving: Held? = null
    private var leftAt = Long.MIN_VALUE

    /** What was read since the last card was added. */
    private val readings = ArrayDeque<Seen>()

    // --- The picture ---------------------------------------------------------------------------

    fun onPicture(grid: LumaGrid, time: Long) {
        pictures.lastOrNull()?.let { if (time - it.time !in 0..tuning.breakAfter) resume(time) }
        val elapsed = pictures.lastOrNull()?.let { (time - it.time).coerceAtMost(100) } ?: 0
        val before = pictures.lastOrNull { it.time <= time - 90 }
        pictures += Picture(grid, time)
        while (pictures.first().time < time - 1_000) pictures.removeFirst()
        val still = before != null && grid.changeFrom(before.grid) < tuning.stillShare
        if (!still) stillSince = Long.MAX_VALUE else if (stillSince == Long.MAX_VALUE) stillSince = time

        val card = held ?: return
        val reference = card.reference
        if (!card.settled || reference == null) {
            // It may have been read while still being put down; let it come to rest first.
            card.reference = grid
            card.settled = isStill(time, tuning.stillFor) || time - card.restingFrom >= tuning.settleWithin
            return
        }
        if (grid.changeFrom(reference, SHIFT) >= tuning.coveredShare) {
            card.coveredFor += elapsed
            card.clearSince = 0
            if (card.coveredFor >= tuning.coveredFor) {
                leaving = card
                leftAt = time
                held = null
                readings.clear()
            }
        } else if (card.clearSince == 0L) {
            card.clearSince = time
        } else if (time - card.clearSince > 300) {
            card.coveredFor = 0
        }
    }

    /**
     * Nothing was looked at for a while: the app was in the background, or something else had the
     * screen. The card that was added last may now be seen from another angle, so its old picture
     * can't show a swap anymore; only the text can tell whether another card is there.
     */
    private fun resume(time: Long) {
        pictures.clear()
        readings.clear()
        stillSince = Long.MAX_VALUE
        leaving = null
        leftAt = Long.MIN_VALUE
        held?.apply {
            reference = null
            settled = false
            restingFrom = time
            coveredFor = 0
            clearSince = 0
        }
    }

    private fun isStill(time: Long, atLeast: Long) = stillSince != Long.MAX_VALUE && time - stillSince >= atLeast

    private fun pictureAt(time: Long): LumaGrid? = pictures.lastOrNull { it.time <= time }?.grid

    // --- The text ------------------------------------------------------------------------------

    /** [time] is when the picture was taken that [lines] were read from. */
    fun onText(lines: List<OcrLine>, time: Long): ScanUpdate {
        val reading = reader.read(lines, lock)
        held?.let { card -> stillThere(card, reading, time)?.let { return it } }
        if (held == null && time < leftAt) return ScanUpdate.Waiting // read from a picture before the swap

        if (reading.names.isNotEmpty() || reading.numbers.isNotEmpty()) readings += Seen(reading, time)
        while (readings.isNotEmpty() && readings.first().time < time - tuning.memory) readings.removeFirst()
        val match = matcher.resolve(readings.map { it.reading })
            ?: return held?.let { ScanUpdate.Holding(it.match) }
                ?: if (readings.isEmpty()) ScanUpdate.Waiting else ScanUpdate.Looking(null)

        if (isOnlyLeaving(match, time)) {
            readings.clear()
            return ScanUpdate.Waiting
        }
        val samePrintingFamily = held?.match?.printing?.name == match.printing.name
        val sure = match.certain &&
            (match.sightings >= 2 || (match.proven && match.nameScore >= 0.93f && !samePrintingFamily))
        val firstSeen = (readings.firstOrNull { seen -> seen.reading.names.any { it.name == match.printing.name } } ?: readings.first()).time
        val waitedLongEnough = match.sightings >= tuning.unsureSightings && time - firstSeen >= tuning.unsureAfter
        if (!sure && !waitedLongEnough) return ScanUpdate.Looking(match.printing.name.display)

        held = Held(match, pictures.lastOrNull()?.grid, time)
        held!!.readings += readings.map { it.reading }
        leaving = null
        readings.clear()
        return ScanUpdate.Added(match)
    }

    /** Whether [reading] shows the card that was already added; null when it shows something else. */
    private fun stillThere(card: Held, reading: Reading, time: Long): ScanUpdate? {
        val printing = card.match.printing
        val alone = matcher.resolve(listOf(reading))
        val other = alone != null && alone.printing != printing && when {
            alone.printing.name != printing.name -> alone.nameScore > 0.8f &&
                alone.nameScore > (reading.names.firstOrNull { it.name == printing.name }?.score ?: 0f) + 0.1f
            else -> card.match.certain && alone.proven
        }
        val name = reading.names.firstOrNull { it.name == printing.name }?.score ?: 0f
        if (other || (name < 0.55f && !matcher.shows(printing, reading))) return null

        readings.clear()
        val picture = pictureAt(time)
        if (card.settled && picture != null && card.coveredFor == 0L) card.reference = picture // follow slow drifting
        if (card.match.certain) return ScanUpdate.Holding(card.match)

        card.readings += reading
        while (card.readings.size > 10) card.readings.removeFirst()
        val better = matcher.resolve(card.readings)
        if (better == null || !better.certain) return ScanUpdate.Holding(card.match)
        card.match = better
        return ScanUpdate.Corrected(better)
    }

    /**
     * While a hand is taking a card away its name can often still be read. The same printing only
     * counts as a new card once the picture is clear or at rest again.
     */
    private fun isOnlyLeaving(match: CardMatch, time: Long): Boolean {
        val card = leaving?.takeIf { it.match.printing == match.printing } ?: return false
        if (isStill(time, STILL_ENOUGH)) return false
        val picture = pictureAt(time) ?: return false
        val reference = card.reference ?: return false
        return picture.changeFrom(reference, SHIFT) >= tuning.coveredShare
    }

    private companion object {
        const val SHIFT = 3          // cells; about a centimetre on a card
        const val STILL_ENOUGH = 250L
    }
}

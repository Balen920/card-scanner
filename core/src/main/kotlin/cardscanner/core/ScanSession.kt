package cardscanner.core

/** What came of looking at one picture. */
sealed interface ScanUpdate {
    /** Nothing that looks like a card. */
    data object Waiting : ScanUpdate

    /** Something is there; [guess] is the best idea so far. */
    class Looking(val guess: String?) : ScanUpdate

    /** A card to add, and what was found out about it until now. */
    class Added(val match: CardMatch, val look: Look) : ScanUpdate

    /** More is known about the card added last: this is the right printing, and this is how it looks. */
    class Corrected(val match: CardMatch, val look: Look) : ScanUpdate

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
    /** A card is added after this long even if its finish or condition isn't clear yet. */
    val holdBack: Long = 600,
    /** The light may have to wait this long for the edges to be measured. */
    val edgesWithin: Long = 250,
    /** The light takes this long to change. */
    val lightAfter: Long = 100,
    val longestBlink: Long = 700,
    /** After a blink, the picture may need this long to look as usual again. */
    val calmAfter: Long = 350,
)

/**
 * Decides when a card in front of the camera should be added: once for every card put there, even
 * when two copies follow each other, and never twice for the same one.
 *
 * Two signals are combined. The text says which card it is. The picture says whether that card is
 * still the one lying there: a hand reaching in, or another card sliding over it, changes most of
 * the picture for a moment, while a nudge, a shaky hand, glare or refocusing doesn't.
 *
 * It also finds out how the card looks: whether it is foil, and how worn. [wanted] says what to look
 * for in a picture, and [blink] when the phone's light should blink, because foil shines differently
 * in other light. A card is only held back for that for a moment; what turns out later is added later.
 *
 * Call [onPicture] for every camera picture, [onText] whenever text recognition finishes and
 * [onFound] after a closer look, all from the same thread.
 */
class ScanSession(catalog: Catalog, private val tuning: ScanTuning = ScanTuning()) {
    private val reader = CardReader(catalog)
    private val matcher = Matcher(catalog)

    /** Only look for this game; null for any. */
    @Volatile var lock: Game? = null

    /** What to find out about every card besides which one it is. */
    @Volatile var wantsFinish = false
    @Volatile var wantsCondition = false

    /** Whether the light may blink. */
    @Volatile var mayBlink = false

    /** Whether the light should be on when it is usually off, or the other way round. */
    var blink = false
        private set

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

    /** The card that is lying there, as far as it is known, and since when it could be added. */
    private var candidate: CardMatch? = null
    private var readySince: Long? = null

    /** What was found out about that card. */
    private var inspection = Inspection()

    private var now = 0L
    private var blinkEndedAt: Long? = null

    // --- The picture ---------------------------------------------------------------------------

    /** Returns an update when a card has been held back long enough. */
    fun onPicture(grid: LumaGrid, time: Long): ScanUpdate? {
        if (now != 0L && time - now !in 0..tuning.breakAfter) resume(time)
        now = time
        if (blink && time - (inspection.blinkedAt ?: time) > tuning.longestBlink) endBlink()
        // The other light makes everything look different. A card that was added may be swapped as soon
        // as the light is back, though; it takes more than a moment to count as covered.
        if (isCalm(if (held != null) tuning.lightAfter else tuning.calmAfter)) watch(grid, time)
        return addWhenReady()
    }

    /** Whether the light has been back to normal for this long. */
    private fun isCalm(atLeast: Long) = !blink && (blinkEndedAt?.let { now - it >= atLeast } ?: true)

    private fun watch(grid: LumaGrid, time: Long) {
        val elapsed = pictures.lastOrNull()?.let { (time - it.time).coerceAtMost(100) } ?: 0
        val before = pictures.lastOrNull { it.time <= time - 90 }
        pictures += Picture(grid, time)
        while (pictures.first().time < time - 1_000) pictures.removeFirst()
        val still = before != null && grid.changeFrom(before.grid) < tuning.stillShare
        if (!still) stillSince = Long.MAX_VALUE else if (stillSince == Long.MAX_VALUE) stillSince = time
        if (!still && held == null && !inspection.isEmpty) inspection = Inspection() // it may be another card already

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
                forget()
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
        forget()
        blink = false
        blinkEndedAt = null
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

    /** Whatever was found out so far doesn't belong to the next card. */
    private fun forget() {
        readings.clear()
        candidate = null
        readySince = null
        inspection = Inspection()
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
        if (match == null) {
            candidate = null
            readySince = null
            return held?.let { ScanUpdate.Holding(it.match) }
                ?: if (readings.isEmpty()) ScanUpdate.Waiting else ScanUpdate.Looking(null)
        }
        if (isOnlyLeaving(match, time)) {
            readings.clear()
            candidate = null
            readySince = null
            return ScanUpdate.Waiting
        }
        val samePrintingFamily = held?.match?.printing?.name == match.printing.name
        val sure = match.certain &&
            (match.sightings >= 2 || (match.proven && match.nameScore >= 0.93f && !samePrintingFamily))
        val firstSeen = (readings.firstOrNull { seen -> seen.reading.names.any { it.name == match.printing.name } } ?: readings.first()).time
        val waitedLongEnough = match.sightings >= tuning.unsureSightings && time - firstSeen >= tuning.unsureAfter

        if (held == null && reading.setCodes.isNotEmpty()) inspection.addMark(reading.mark)
        candidate = match
        readySince = if (sure || waitedLongEnough) readySince ?: maxOf(now, time) else null
        startBlink()
        return addWhenReady() ?: ScanUpdate.Looking(match.printing.name.display)
    }

    /** Adds the card once it is known, and its looks are too or it has been held back long enough. */
    private fun addWhenReady(): ScanUpdate? {
        val match = candidate ?: return null
        val since = readySince ?: return null
        // Another card, without a swap having been noticed. Nothing is known about its looks yet.
        if (held != null) inspection = Inspection()
        else if (now - since < tuning.holdBack && !isInspected(match)) return null

        held = Held(match, pictures.lastOrNull()?.grid, now).apply {
            settled = reference != null && isStill(now, tuning.stillFor)
            readings += this@ScanSession.readings.map { it.reading }
        }
        leaving = null
        readings.clear()
        candidate = null
        readySince = null
        return ScanUpdate.Added(match, inspection.look)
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
        candidate = null
        readySince = null
        if (reading.setCodes.isNotEmpty() && inspection.look.mark == null) inspection.addMark(reading.mark)
        val picture = pictureAt(time)
        if (card.settled && picture != null && card.coveredFor == 0L) card.reference = picture // follow slow drifting
        if (card.match.certain) return ScanUpdate.Holding(card.match)

        card.readings += reading
        while (card.readings.size > 10) card.readings.removeFirst()
        val better = matcher.resolve(card.readings)
        if (better == null || !better.certain) return ScanUpdate.Holding(card.match)
        card.match = better
        return ScanUpdate.Corrected(better, inspection.look)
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

    // --- The looks -----------------------------------------------------------------------------

    /** What to look for in the picture taken at [time]; null for nothing. */
    fun wanted(time: Long): Wanted? {
        val card = inspection
        if (blink) {
            val lit = time - (card.blinkedAt ?: time) >= tuning.lightAfter
            return if (lit) Wanted(card, edges = false, colors = false, before = card.colors) else null
        }
        if (!isCalm(tuning.calmAfter) || !isStill(time, 0)) return null
        // An empty table is just as still, but not worth more than a glance.
        if (readings.isEmpty() && held == null && card.looks >= 2) return null
        val edges = wantsCondition && card.wantsEdges
        val colors = wantsFinish && mayBlink && card.blinkedAt == null &&
            held?.match?.printing.let { it == null || Finishes.isOpen(it.prices, card.look) } &&
            (card.colors == null || time - card.colorsAt > 1_000)
        return if (edges || colors) Wanted(card, edges, colors, before = null) else null
    }

    /** Returns an update when that changes something. */
    fun onFound(found: Found): ScanUpdate? {
        val card = inspection
        if (found.wanted.card !== card) return null // that was the card before
        val shown = held?.match ?: candidate
        fun outcome() = shown?.let { Finishes.guess(it.printing.prices, card.look)?.price?.finish } to card.look.wear?.condition
        val before = outcome()
        card.add(found, now)
        if (blink && shown != null && card.knowsShine(shown.printing.prices)) endBlink()
        startBlink()
        val added = held ?: return addWhenReady()
        return if (outcome() == before) null else ScanUpdate.Corrected(added.match, card.look)
    }

    private fun startBlink() {
        val card = inspection
        val printing = (held?.match ?: candidate)?.printing ?: return
        if (!wantsFinish || !mayBlink || card.blinkedAt != null || card.colors == null) return
        if (!Finishes.isOpen(printing.prices, card.look)) return
        // The edges are measured in the usual light, so that comes first.
        if (wantsCondition && card.wantsEdges && now - (readySince ?: now) < tuning.edgesWithin) return
        // New Magic cards say it themselves, as long as that can be read.
        if (printing.set.hasFoilMark && (card.marksRead < 2 || held == null && readySince == null)) return
        blink = true
        card.blinkedAt = now
    }

    private fun endBlink() {
        blink = false
        blinkEndedAt = now
    }

    /** Whether there is nothing more to find out about the card's looks, or no way to. */
    private fun isInspected(match: CardMatch): Boolean {
        val card = inspection
        if (wantsCondition && card.wantsEdges) return false
        if (!wantsFinish || !Finishes.isOpen(match.printing.prices, card.look)) return !blink
        if (match.printing.set.hasFoilMark && card.marksRead < 2) return false
        return !blink && (!mayBlink || card.blinkedAt != null)
    }

    private companion object {
        const val SHIFT = 3          // cells; about a centimetre on a card
        const val STILL_ENOUGH = 250L
    }
}

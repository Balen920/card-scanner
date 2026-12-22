package cardscanner.core

/** A moment at which to take a picture. [card] counts up with every card that is put down. */
class Take internal constructor(
    val card: Long, val kind: Kind,
    /** The picture that was last kept is the best one of this card, rather than this one. */
    val useKept: Boolean = false,
) {
    enum class Kind {
        /** There is a card, but the picture isn't sharp. Keep it, in case the card is gone before a better one can be taken. */
        KEEP,

        /** A card that wasn't there before. */
        NEW,

        /** Another picture of the same card, because it is sharper or was asked for. */
        MORE,

        /** Something lies there, but its edges can't be made out. It only counts if it turns out to be a card. */
        SILENT,

        /** Nothing was looked at for a while. This may be the card from before, seen from another angle. */
        AFTER_BREAK;

        /** Whether it is a card, now that it was read as [match]. */
        fun isCard(match: CardMatch?): Boolean = when (this) {
            SILENT -> match?.isClear == true
            AFTER_BREAK -> match != null
            KEEP, NEW, MORE -> true
        }
    }
}

/** The numbers behind [Shutter]'s decisions. Times are in milliseconds, shares from 0 to 1. */
class ShutterTuning(
    /** A picture that changes less than this within this time is still. */
    val stillShare: Float = 0.12f,
    val stillFor: Long = 60,
    /** This much of the picture has to look different, for this long, to count as a swap. */
    val coveredShare: Float = 0.35f,
    val coveredFor: Long = 100,
    /** Edges narrower than this many pixels are sharp enough to read everything on the card. */
    val sharp: Float = 2.6f,
    /** How long a blurred card may keep people waiting, counted from its first picture. */
    val patience: Long = 190,
    /** Without edges, a silent picture is taken after this long. */
    val silentAfter: Long = 180,
    /** Looking for the edges takes a while, so not for every picture. */
    val checkEvery: Long = 60,
    /** Pictures of one card, and the time between them. */
    val mostTakes: Int = 5,
    val moreEvery: Long = 200,
    /** Without a picture for this long, the phone may since have been moved somewhere else. */
    val breakAfter: Long = 1_000,
    /** The picture needs this long to look as usual again after the light has changed. */
    val calmAfter: Long = 100,
    /** Only movement that takes longer than this is more than the light coming on. */
    val restless: Long = 120,
)

/**
 * Decides when to take a picture: once for every card that is put down, as soon as it lies there
 * and is sharp, so that the next one can follow at once. A card that is gone before that counts,
 * too, with the best picture there is. Which card it is gets worked out later.
 *
 * It only looks at how the picture changes. A hand reaching in, or another card sliding over the
 * last one, changes most of it for a moment, while a nudge, a shaky hand, glare or refocusing
 * doesn't. Two copies in a row are therefore two cards.
 *
 * Not safe for use from several threads, except where noted.
 */
class Shutter(private val tuning: ShutterTuning = ShutterTuning()) {

    /** Set while the phone's light is blinking; everything looks different then. */
    var otherLight = false
        set(value) {
            if (field && !value) calmAt = last + tuning.calmAfter
            field = value
            lit = null
            restless = 0
        }

    /** Cleared while there is no room for another picture. A card that lies there then has to wait. */
    var ready = true

    /** The card whose picture was taken last and that is still lying there. */
    private class Held(val card: Long, var reference: LumaGrid, var takenAt: Long) {
        var counted = false

        /** Only waiting for a sharper picture before it counts. */
        var waiting = false
        var afterBreak = false
        var softness = Float.MAX_VALUE
        var takes = 1
        var followedAt = takenAt
        var coveredFor = 0L
        var clearSince: Long? = null
        var checks = 0
        var checkAt = takenAt
        var fromBeforeBreak = false
    }

    private class Seen(val grid: LumaGrid, val time: Long)

    private val pictures = ArrayDeque<Seen>()
    private var last = 0L
    private var calmAt = Long.MIN_VALUE
    private var stillSince: Long? = null
    private var checkAt = 0L
    private var held: Held? = null
    private var cards = 0L

    /** The last picture in other light, and for how long everything has been moving since. */
    private var lit: LumaGrid? = null
    private var restless = 0L

    /** How blurred the last cards were. In bad light, or in an unsteady hand, it doesn't get any better. */
    private val lately = ArrayDeque<Float>()

    /** What comes next may be a card that was already taken, from before the break. */
    private var maybeSame = false
    @Volatile private var wanted = 0L
    @Volatile private var known = 0L

    /** Asks for more pictures of a [card], as long as it is still there. May be called from any thread. */
    fun wantMore(card: Long) {
        wanted = card
    }

    /**
     * A card that was taken silently turned out to be one, so it counts even if its edges never show.
     * May be called from any thread.
     */
    fun recognized(card: Long) {
        known = card
    }

    /** The card that is lying there and was counted, if it has been still for [atLeast] milliseconds since. */
    fun restingCard(atLeast: Long): Long? = held?.takeIf {
        it.counted && it.coveredFor == 0L && last - it.takenAt >= atLeast && (stillSince ?: last) <= last - atLeast && restless < tuning.restless
    }?.card

    /**
     * Call this for every camera picture. [edges] looks for the edges of a card in it and says how
     * blurred they are, in pixels, or null when there are none. That takes a while, so it is only
     * called when it matters.
     */
    fun onPicture(grid: LumaGrid, time: Long, edges: () -> Float?): Take? {
        if (last != 0L && time - last !in 0..tuning.breakAfter) takeBreak(time)
        val elapsed = if (last == 0L) 0 else (time - last).coerceIn(0, 100)
        last = time
        if (otherLight) {
            // Which card it is can't be told in this light, but a hand that reaches for it can be seen.
            restless = if (lit?.let { grid.changeFrom(it, 1) >= tuning.stillShare } == true) restless + elapsed else 0
            lit = grid
        }
        if (otherLight || time < calmAt || !ready) return null

        val before = pictures.lastOrNull { it.time <= time - tuning.stillFor }
        pictures += Seen(grid, time)
        while (pictures.first().time < time - 300) pictures.removeFirst()
        // Moving along by a cell is only a shaky hand.
        val still = before != null && grid.changeFrom(before.grid, 1) < tuning.stillShare
        stillSince = if (still) stillSince ?: time else null

        held?.let { card ->
            if (card.card == known) card.counted = true
            if (isStillThere(card, grid, time, elapsed)) return if (still) again(card, grid, time, edges) else null
            if (card.waiting) return count(card, useKept = true) // it is gone
        }
        return if (still) first(grid, time, edges) else null
    }

    private fun takeBreak(time: Long) {
        pictures.clear()
        stillSince = null
        calmAt = Long.MIN_VALUE
        checkAt = time
        held?.apply {
            fromBeforeBreak = true
            takenAt = time
            followedAt = time
            checkAt = time
            coveredFor = 0
            clearSince = null
        }
    }

    private fun isStillThere(card: Held, grid: LumaGrid, time: Long, elapsed: Long): Boolean {
        val change = grid.changeFrom(card.reference, SHIFT)
        if (change >= tuning.coveredShare) {
            card.clearSince = null
            card.coveredFor += elapsed
            if (card.coveredFor < tuning.coveredFor) return true
            held = null
            maybeSame = card.fromBeforeBreak
            checkAt = time
            return false
        }
        val clear = card.clearSince ?: time.also { card.clearSince = it }
        if (time - clear > 200) {
            card.coveredFor = 0
            card.fromBeforeBreak = false
        }
        // Follow slow drifting. Another card that slides over this one changes far more in that time.
        if (change < 0.2f && time - card.followedAt >= 500) {
            card.reference = grid
            card.followedAt = time
        }
        return true
    }

    /** Takes the first picture of what lies there now. */
    private fun first(grid: LumaGrid, time: Long, edges: () -> Float?): Take? {
        if (time < checkAt) return null
        checkAt = time + tuning.checkEvery
        val softness = edges()
        if (softness == null && time - (stillSince ?: time) < tuning.silentAfter) return null
        val card = Held(++cards, grid, time)
        held = card
        if (softness == null) {
            card.checkAt = time + 150
            return Take(card.card, Take.Kind.SILENT)
        }
        card.softness = softness
        card.afterBreak = maybeSame
        maybeSame = false
        if (softness <= sharpEnough()) return count(card, useKept = false)
        card.waiting = true
        card.checkAt = time + tuning.checkEvery
        return Take(card.card, Take.Kind.KEEP)
    }

    /** From now on it counts as a card. */
    private fun count(card: Held, useKept: Boolean): Take {
        card.counted = true
        card.waiting = false
        lately += card.softness
        if (lately.size > 5) lately.removeFirst()
        return Take(card.card, if (card.afterBreak) Take.Kind.AFTER_BREAK else Take.Kind.NEW, useKept)
    }

    private fun sharpEnough(): Float =
        if (lately.size < 2) tuning.sharp else maxOf(tuning.sharp, 1.2f * lately.sorted()[lately.size / 2])

    /** Takes another picture of the same card, if that promises to be better. */
    private fun again(card: Held, grid: LumaGrid, time: Long, edges: () -> Float?): Take? {
        if (card.waiting) {
            if (time < card.checkAt) return null
            card.checkAt = time + tuning.checkEvery
            val softness = edges() ?: Float.MAX_VALUE
            val isBetter = softness < card.softness
            if (isBetter) card.softness = softness
            if (card.softness > sharpEnough() && time - card.takenAt < tuning.patience) {
                return if (isBetter) Take(card.card, Take.Kind.KEEP) else null
            }
            card.takenAt = time
            return count(card, useKept = !isBetter)
        }
        if (!card.counted) {
            // Maybe its edges can be made out by now: a finger is gone, or the table under it moved.
            if (time < card.checkAt || card.checks >= 3) return null
            card.checks++
            card.checkAt = time + 250L * card.checks
            card.softness = edges() ?: return null
            card.afterBreak = maybeSame
            maybeSame = false
            take(card, grid, time)
            return count(card, useKept = false)
        }
        if (card.takes >= tuning.mostTakes || time - card.takenAt < tuning.moreEvery) return null
        if (wanted == card.card) return take(card, grid, time)
        if (card.softness <= tuning.sharp || card.checks >= 6 || time < card.checkAt) return null
        card.checks++
        card.checkAt = time + tuning.moreEvery
        val softness = edges() ?: return null
        if (softness > 0.7f * card.softness) return null
        card.softness = softness
        return take(card, grid, time)
    }

    private fun take(card: Held, grid: LumaGrid, time: Long): Take {
        card.takes++
        card.takenAt = time
        card.reference = grid
        card.followedAt = time
        return Take(card.card, Take.Kind.MORE)
    }

    private companion object {
        const val SHIFT = 3 // cells; about a centimetre on a card
    }
}

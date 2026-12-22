package cardscanner.core

/**
 * What to find out from the next picture of a card besides which one it is. That takes a while, so
 * [lookAt] is better called on a thread of its own; what it returns goes to [ScanSession.onFound].
 */
class Wanted internal constructor(
    internal val card: Inspection,
    /** How worn the edges are. */
    val edges: Boolean,
    /** Its colors, to compare another picture with later. */
    val colors: Boolean,
    /** An earlier picture of the card to compare this one with, now that the light is different. */
    val before: CardColors?,
) {
    /** [outline] is where the card should be in the picture. */
    fun lookAt(picture: Picture, outline: Box): Found {
        if (before != null) return Found(this, shine = Shine.between(before, CardColors.of(picture, before.frame)))
        val frame = CardFrame.find(picture, outline)
        return Found(
            this,
            wear = if (edges && frame != null) WearMeter.measure(picture, frame) else null,
            colors = if (colors) CardColors.of(picture, frame ?: CardFrame.of(outline)) else null,
        )
    }
}

/** What came of looking closer at one picture. Null for everything that couldn't be judged. */
class Found internal constructor(
    internal val wanted: Wanted, internal val wear: Wear? = null, internal val colors: CardColors? = null, internal val shine: Shine? = null,
)

/** Everything that was found out about one card so far besides which one it is. */
internal class Inspection {
    private val wears = ArrayList<Wear?>()
    private val shines = ArrayList<Shine>()
    private val marks = ArrayList<Boolean?>()

    /** The card's colors in the usual light. */
    var colors: CardColors? = null
        private set
    var colorsAt = 0L
        private set

    /** When the light was asked to blink; it does so only once for each card. */
    var blinkedAt: Long? = null

    var looks = 0
        private set

    val isEmpty: Boolean get() = looks == 0 && marks.isEmpty()

    fun add(found: Found, time: Long) {
        looks++
        if (found.wanted.edges) wears += found.wear
        if (found.colors != null) {
            colors = found.colors
            colorsAt = time
        }
        if (found.shine != null) shines += found.shine
    }

    /** What the mark beside the set code looked like; null when it couldn't be read. */
    fun addMark(mark: Boolean?) {
        marks += mark
    }

    val marksRead: Int get() = marks.size

    /** Whether it is worth measuring the edges again. */
    val wantsEdges: Boolean get() = wear == null && wears.size < 4 && (wears.size != 2 || wears.any { it != null })

    private val wear: Wear? get() = Wear.agreed(wears)

    /** Whether the light has shown enough for a card that comes in these finishes. */
    fun knowsShine(prices: List<FinishPrice>): Boolean {
        val seen = shines.map { Finishes.guess(prices, Look(shine = it))?.price?.finish }
        return seen.size >= 3 || seen.size == 2 && seen[0] == seen[1] || shines.singleOrNull()?.isClear == true
    }

    val look: Look
        get() {
            val yes = marks.count { it == true }
            val no = marks.count { it == false }
            return Look(if (yes == no) null else yes > no, if (shines.isEmpty()) null else Shine.middle(shines), wear)
        }
}

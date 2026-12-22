package cardscanner.core

/**
 * Finds out everything about one card: which one it is, whether it is foil, and how worn. One
 * picture usually has to do. When the card is left lying, more of them settle what is still in doubt.
 */
class Examination(private val card: Identification, private val switches: Switches) {
    private var pictures = 0
    private val wear = ArrayList<Wear?>()

    /** The first picture in which the card was found, and how it shines in others compared with that one. */
    private var colors: CardColors? = null
    private val shines = ArrayList<Shine>()

    /** How far the colors under its text stray in the picture that shows it best. Null when nobody needs to know. */
    var shimmer: Float? = null
        private set

    /** The likeliest card, or null when nothing fits. */
    val match: CardMatch? get() = card.match

    val look: Look
        get() = Look(
            card.mark, if (shines.isEmpty()) null else Shine.middle(shines), Wear.agreed(wear),
            shimmer.takeIf { match?.let { Shimmer.counts(it.printing) } == true },
        )

    /** Whether another picture of the same card would help. */
    val wantsMore: Boolean
        get() = pictures < MOST_PICTURES && (!card.isSure || (wear.size == 1 && (wear[0]?.condition ?: Condition.NM) > Condition.NM))

    /** Whether it would help to see the card in other light. */
    val wantsLight: Boolean
        get() = colors != null && canBeFoil() && shines.size < MOST_SHINES && !(shines.size > 1 && Shine.middle(shines).isClear)

    /** Whether it is sold in finishes that only their shine tells apart, as far as is known. */
    private fun canBeFoil() = switches.foil == null && match?.let { Finishes.isOpen(it.printing.prices, Look(card.mark)) } == true

    /**
     * Takes in another picture. The card should be inside [outline], and [frame] is where it really
     * lies, or null if that can't be made out. [read] recognizes text, and [worn] judges the edges.
     */
    fun add(picture: Picture, outline: Box, frame: CardFrame?, read: (Page) -> List<OcrLine>, worn: () -> Wear?) {
        val number = pictures++
        val place = frame ?: CardFrame.of(outline)
        while (number == 0 || !card.isSure) {
            val attempt = card.next(pictures) ?: break
            val here = if (attempt.upsideDown) place.turned() else place
            card.read(
                when {
                    attempt.picture != number -> emptyList() // that one is gone already
                    attempt.closeUp -> read(CloseUp.of(picture, here))
                    else -> read(Excerpt.of(picture, here))
                },
            )
        }
        if (switches.condition == null) wear += frame?.let { worn() }
        if (frame == null || !canBeFoil()) return
        val seen = CardColors.of(picture, upright(frame))
        note(seen)
        colors?.let { compare(it, seen) } ?: run { colors = seen }
    }

    /** The way the card lies in [frame], going by its text. */
    fun upright(frame: CardFrame): CardFrame = if (card.isUpsideDown) frame.turned() else frame

    /** Takes in a picture for which the phone's light was switched on, or off if it was on before. */
    fun addLit(picture: Picture) {
        val before = colors ?: return
        val now = CardColors.of(picture, before.frame)
        note(now)
        compare(before, now)
    }

    private fun note(colors: CardColors) {
        shimmer = maxOf(shimmer ?: 0f, Shimmer.of(colors) ?: return)
    }

    private fun compare(before: CardColors, now: CardColors) {
        val shine = Shine.between(before, now) ?: return
        if (shine.light >= Shine.OTHER_LIGHT) shines += shine
    }

    private companion object {
        const val MOST_PICTURES = 3
        const val MOST_SHINES = 4
    }
}

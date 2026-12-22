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

    /** The likeliest card, or null when nothing fits. */
    val match: CardMatch? get() = card.match

    val look: Look get() = Look(card.mark, if (shines.isEmpty()) null else Shine.middle(shines), Wear.agreed(wear))

    /** Whether another picture of the same card would help. */
    val wantsMore: Boolean
        get() = pictures < MOST_PICTURES && (!card.isSure || (wear.size == 1 && (wear[0]?.condition ?: Condition.NM) > Condition.NM))

    /** Whether it would help to see the card in other light. */
    val wantsLight: Boolean
        get() = colors != null && canBeFoil() && shines.size < MOST_SHINES && !(shines.size > 1 && Shine.middle(shines).isClear)

    /** Whether it is sold in finishes that only their shine tells apart, as far as is known. */
    private fun canBeFoil() = switches.foil == null && match?.let { Finishes.isOpen(it.printing.prices, Look(card.mark)) } == true

    /**
     * Takes in another picture. [frame] is where the card lies in it, or null if that can't be made
     * out. [read] reads the text in it in one way or another, and [worn] judges its edges.
     */
    fun add(picture: Picture, frame: CardFrame?, read: (Attempt.Kind) -> List<OcrLine>, worn: () -> Wear?) {
        val number = pictures++
        while (number == 0 || !card.isSure) {
            val attempt = card.next(pictures) ?: break
            card.read(if (attempt.picture == number) read(attempt.kind) else emptyList())
        }
        if (switches.condition == null) wear += frame?.let { worn() }
        if (frame == null || !canBeFoil()) return
        val seen = CardColors.of(picture, frame)
        colors?.let { compare(it, seen) } ?: run { colors = seen }
    }

    /** Takes in a picture for which the phone's light was switched on, or off if it was on before. */
    fun addLit(picture: Picture) {
        colors?.let { compare(it, CardColors.of(picture, it.frame)) }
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

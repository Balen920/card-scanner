package cardscanner.core

/**
 * Decides which finish of a card the Foil switch means.
 *
 * Off is the ordinary version of that card, which for some Pokémon rares is already the holo.
 * On is the foil version: "Foil" in Magic, "Cold Foil" in Lorcana, "Reverse Holofoil" in Pokémon.
 */
object Finishes {
    private val ORDINARY = listOf(
        "Normal", "Unlimited", "Holofoil", "Unlimited Holofoil", "Foil", "Cold Foil", "Reverse Holofoil",
        "1st Edition", "1st Edition Holofoil",
    )
    private val FOIL = listOf(
        "Foil", "Cold Foil", "Reverse Holofoil", "Holofoil", "Unlimited Holofoil", "1st Edition Holofoil",
    )

    fun pick(prices: List<FinishPrice>, foil: Boolean): FinishPrice? {
        val order = if (foil) FOIL + ORDINARY else ORDINARY
        return prices.minByOrNull { price -> order.indexOf(price.finish).let { if (it < 0) order.size else it } }
    }

    /** The same finish on another printing, or whatever comes nearest to it. */
    fun closest(prices: List<FinishPrice>, finish: String): FinishPrice? =
        prices.firstOrNull { it.finish == finish } ?: pick(prices, foil = finish in setOf("Foil", "Cold Foil", "Reverse Holofoil"))

    /** Which finish the card has, going by how it looks. Null when it isn't sold at all. */
    fun guess(prices: List<FinishPrice>, look: Look): FinishGuess? {
        val ordinary = pick(prices, foil = false) ?: return null
        if (prices.size == 1) return FinishGuess(ordinary, guessed = false)
        if (look.mark != null) return FinishGuess(pick(prices, look.mark) ?: ordinary, guessed = false)
        val shine = look.shine
        // Comparing two pictures is better evidence than the colors in one.
        val shimmers = (shine == null || shine.text.isNaN()) && look.shimmer != null && look.shimmer >= Shimmer.FOIL
        val seen = listOfNotNull(
            Part.TEXT.takeIf { shimmers || shine != null && shine.text > Shine.FOIL },
            Part.PICTURE.takeIf { shimmers || shine != null && shine.picture > Shine.FOIL },
            Part.ANY.takeIf { shine != null && listOf(shine.whole, shine.picture, shine.text).any { it > Shine.FOIL } },
        )
        val shining = seen.firstNotNullOfOrNull { part -> pick(prices.filter { shines(it.finish) == part }, foil = false) }
        return FinishGuess(shining ?: ordinary, guessed = true)
    }

    /** Whether a look at how the card shines would help: it is sold in finishes that shine differently. */
    fun isOpen(prices: List<FinishPrice>, look: Look): Boolean =
        look.mark == null && look.shine == null && prices.distinctBy { shines(it.finish) }.size > 1

    private enum class Part { NONE, PICTURE, TEXT, ANY }

    /** Where a card with this finish shines. Reverse holos do so around the picture. */
    private fun shines(finish: String): Part = when {
        finish == "Reverse Holofoil" -> Part.TEXT
        finish.endsWith("Holofoil") -> Part.PICTURE
        finish == "Foil" || finish == "Cold Foil" -> Part.ANY
        else -> Part.NONE
    }
}

/** What can be seen of a card besides which one it is. */
class Look(
    /** What the mark printed on newer Magic cards says: true for foil, false for an ordinary card. */
    val mark: Boolean? = null,
    val shine: Shine? = null,
    /** Null when it can't be judged. */
    val wear: Wear? = null,
    /** How far the colors under its text stray, see [Shimmer]. Null when that says nothing about this card. */
    val shimmer: Float? = null,
)

class FinishGuess(
    val price: FinishPrice,
    /** False when the card is only sold this way or says so itself. */
    val guessed: Boolean,
)

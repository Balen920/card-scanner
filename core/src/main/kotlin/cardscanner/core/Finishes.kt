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
}

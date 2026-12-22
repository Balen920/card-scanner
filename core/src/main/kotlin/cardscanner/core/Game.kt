package cardscanner.core

/** The card games the scanner knows. [code] matches catalog/build_catalog.py. */
enum class Game(val code: String, val title: String) {
    MAGIC("mtg", "Magic"),
    POKEMON("pkm", "Pokémon"),
    LORCANA("lor", "Lorcana");

    companion object {
        fun of(code: String): Game? = entries.firstOrNull { it.code == code }
    }
}

package cardscanner.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** Builds small card files in the same format as catalog/build_catalog.py. */
class CatalogText {
    private val finishes = LinkedHashMap<String, Int>()
    private val sets = StringBuilder()
    private var setCount = 0
    private val names = LinkedHashMap<Pair<String, String>, List<String>>()
    private val cards = StringBuilder()
    private var cardCount = 0

    fun set(game: Game, code: String, name: String, date: String, supplemental: Boolean = false): Int {
        sets.append("S\t$setCount\t${game.code}\t$code\t$name\t$date\t${if (supplemental) "s" else ""}\n")
        setGames[setCount] = game
        return setCount++
    }

    private val setGames = HashMap<Int, Game>()

    fun card(
        id: Int, set: Int, name: String, number: String, vararg prices: Pair<String, Int?>,
        variant: String = "", rarity: String = "C", aliases: List<String> = emptyList(),
    ) {
        val key = setGames.getValue(set).code to name
        names[key] = (names[key].orEmpty() + aliases).distinct()
        val nameIndex = names.keys.indexOf(key)
        val priced = prices.joinToString(";") { (finish, cents) ->
            "${finishes.getOrPut(finish) { finishes.size }}:${cents ?: ""}"
        }
        cards.append("P\t$id\t$nameIndex\t$set\t$number\t$rarity\t$variant\t$priced\n")
        cardCount++
    }

    fun text(format: Int = 1, count: Int = cardCount, end: Boolean = true): String = buildString {
        append("V\t$format\t2026-12-21T21:20:00Z\t2026-12-21T20:04:11+0000\n")
        finishes.forEach { (name, index) -> append("F\t$index\t$name\n") }
        append(sets)
        names.entries.forEachIndexed { index, (key, aliases) ->
            append((listOf("N", index, key.first, key.second) + aliases).joinToString("\t")).append("\n")
        }
        append(cards)
        if (end) append("E\t$count\n")
    }

    fun build(): Catalog = read(text())

    companion object {
        fun read(text: String): Catalog = Catalog.read(ByteArrayInputStream(gzip(text)))

        fun gzip(text: String): ByteArray {
            val bytes = ByteArrayOutputStream()
            GZIPOutputStream(bytes).use { it.write(text.toByteArray()) }
            return bytes.toByteArray()
        }
    }
}

/** A small but realistic mix of cards used across the tests. */
object SampleCards {
    val catalog: Catalog by lazy { text().build() }

    fun text() = CatalogText().apply {
        val lea = set(Game.MAGIC, "LEA", "Alpha Edition", "1993-09-05")
        val rev = set(Game.MAGIC, "3ED", "Revised Edition", "1994-04-04")
        val fourth = set(Game.MAGIC, "4ED", "Fourth Edition", "1995-04-03")
        val m10 = set(Game.MAGIC, "M10", "Magic 2010 (M10)", "2009-07-17")
        val m11 = set(Game.MAGIC, "M11", "Magic 2011 (M11)", "2010-07-16")
        val scourge = set(Game.MAGIC, "SCG", "Scourge", "2003-05-26")
        val kld = set(Game.MAGIC, "KLD", "Kaladesh", "2016-09-30")
        val dsk = set(Game.MAGIC, "DSK", "Duskmourn: House of Horror", "2024-09-27")
        val list = set(Game.MAGIC, "LIST", "The List Reprints", "2026-12-20", supplemental = true)
        val otj = set(Game.MAGIC, "OTJ", "Outlaws of Thunder Junction", "2024-04-19")

        card(1, lea, "Lightning Bolt", "", "Normal" to 45000)
        card(2, rev, "Lightning Bolt", "", "Normal" to 150)
        card(3, fourth, "Lightning Bolt", "", "Normal" to 120)
        card(4, m10, "Lightning Bolt", "146", "Normal" to 110, "Foil" to 900)
        card(5, m11, "Lightning Bolt", "149", "Normal" to 105, "Foil" to 800)
        card(6, list, "Lightning Bolt", "146", "Normal" to 95)
        card(7, lea, "Lightning", "", "Normal" to 100) // not a real card; checks longer names win
        card(8, m10, "Exile", "5", "Normal" to 10)
        card(9, scourge, "Decree of Justice", "8", "Normal" to 80, "Foil" to 700)
        card(10, kld, "Smuggler's Copter", "235", "Normal" to 210, "Foil" to 450)
        card(11, dsk, "Come Back Wrong", "86", "Normal" to 35, "Foil" to 60)
        card(12, dsk, "Come Back Wrong", "309", "Normal" to 44, "Foil" to 95, variant = "Showcase")
        card(13, dsk, "Come Back Wrong", "292", "Normal" to 40)
        card(14, dsk, "Zimone, All-Questioning", "241", "Normal" to 25)
        card(15, dsk, "Zimone, All-Questioning", "366", "Normal" to 90, variant = "Showcase")
        card(16, dsk, "Dollmaker's Shop // Porcelain Gallery", "4", "Normal" to 300,
            aliases = listOf("Dollmaker's Shop", "Porcelain Gallery"))
        card(17, dsk, "Forest", "276", "Normal" to 10, "Foil" to 100, variant = "Full Art", rarity = "L")
        card(18, m10, "Forest", "246", "Normal" to 5, rarity = "L")
        card(19, otj, "Slickshot Show-Off", "146", "Normal" to 1250, "Foil" to 1500)
        card(20, scourge, "Dragonstorm", "85", "Normal" to 260)
        card(21, m10, "Terror", "119", "Normal" to 12)
        card(22, m10, "Dragonstorm", "85", "Normal" to 50) // not real; same number as in Scourge
        card(23, scourge, "Temple of the False God", "143", "Normal" to 30)

        val base = set(Game.POKEMON, "BS", "Base Set", "1999-01-09")
        val shadowless = set(Game.POKEMON, "BSS", "Base Set (Shadowless)", "1999-01-09")
        val obf = set(Game.POKEMON, "SV03", "SV03: Obsidian Flames", "2023-08-11")
        val svi = set(Game.POKEMON, "SV01", "SV01: Scarlet & Violet Base Set", "2023-03-31")
        val sit = set(Game.POKEMON, "SWSH12", "SWSH12: Silver Tempest", "2022-11-11")
        val gallery = set(Game.POKEMON, "SWSH12: TG", "SWSH12: Silver Tempest Trainer Gallery", "2022-11-11")
        val promo = set(Game.POKEMON, "SWSD", "SWSH: Sword & Shield Promo Cards", "2019-11-15")

        card(101, base, "Charizard", "004/102", "Holofoil" to 32000)
        card(102, shadowless, "Charizard", "004/102", "Unlimited Holofoil" to 90000, "1st Edition Holofoil" to 900000)
        card(103, obf, "Charizard ex", "125/197", "Holofoil" to 900, aliases = listOf("Charizard"))
        card(104, obf, "Charizard ex", "223/197", "Holofoil" to 5200, aliases = listOf("Charizard"))
        card(105, svi, "Pikachu", "063/198", "Normal" to 12, "Reverse Holofoil" to 60)
        card(106, sit, "Lugia V", "138/195", "Holofoil" to 420, aliases = listOf("Lugia"))
        card(107, sit, "Lugia V", "186/195", "Holofoil" to 21000, variant = "Alternate Full Art", aliases = listOf("Lugia"))
        card(108, gallery, "Mew V", "TG17/TG30", "Holofoil" to 350, aliases = listOf("Mew"))
        card(109, promo, "Pikachu", "SWSH020", "Holofoil" to 600)
        card(110, sit, "Archeops", "110/195", "Holofoil" to 25, "Reverse Holofoil" to 30, rarity = "Holo Rare")
        card(111, base, "Pikachu", "058/102", "Normal" to 700)
        card(112, svi, "Nest Ball", "181/198", "Normal" to 15, "Reverse Holofoil" to 45)
        card(113, base, "Farfetch'd", "027/102", "Normal" to 300)

        val tfc = set(Game.LORCANA, "1", "The First Chapter", "2023-08-18")
        val rotf = set(Game.LORCANA, "2", "Rise of the Floodborn", "2023-11-17")
        card(201, tfc, "Elsa - Snow Queen", "41/204", "Normal" to 20, "Cold Foil" to 110,
            aliases = listOf("Elsa", "Snow Queen"))
        card(202, tfc, "Elsa - Spirit of Winter", "42/204", "Cold Foil" to 2800, "Normal" to 2200,
            aliases = listOf("Elsa", "Spirit of Winter"))
        card(203, tfc, "Elsa - Spirit of Winter", "207/204", "Holofoil" to 90000, variant = "Enchanted",
            rarity = "Enchanted", aliases = listOf("Elsa", "Spirit of Winter"))
        card(204, tfc, "Scar - Mastermind", "158/204", "Normal" to 13, "Cold Foil" to 76,
            aliases = listOf("Scar", "Mastermind"))
        card(205, tfc, "Be Prepared", "128/204", "Normal" to 500, "Cold Foil" to 1500)
        card(206, rotf, "Elsa - Gloves Off", "42/204", "Normal" to 30, "Cold Foil" to 90,
            aliases = listOf("Elsa", "Gloves Off"))
        card(207, rotf, "Dinglehopper", "32/204", "Normal" to null)
    }
}

package cardscanner.core

import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** The card file is damaged, cut off, or made for another version of the app. */
class CatalogFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

class CardSet internal constructor(
    val index: Int,
    val game: Game,
    /** What is printed on the card: "DSK" for Magic, "5" for Lorcana. */
    val code: String,
    val name: String,
    /** yyyy-MM-dd, or empty. */
    val released: String,
    /** Reprint collections and promos rather than an ordinary set. */
    val supplemental: Boolean,
) {
    val year: Int = released.take(4).toIntOrNull() ?: 0

    /** Since Magic 2015, a mark beside the set code says whether a card is foil. */
    val hasFoilMark: Boolean get() = game == Game.MAGIC && released >= "2014-07"
}

class CardName internal constructor(val index: Int, val game: Game, val display: String, val aliases: List<String>)

/** What one finish of a card ("Normal", "Foil", ...) sells for; null when nobody knows. */
class FinishPrice(val finish: String, val cents: Int?)

/** One printing of a card. [id] is its TCGplayer product number. */
class Printing internal constructor(
    val id: Int,
    val name: CardName,
    val set: CardSet,
    val number: String,
    val rarity: String,
    /** "Showcase", "Full Art", ... or empty for the ordinary version. */
    val variant: String,
    val prices: List<FinishPrice>,
) {
    val game: Game get() = name.game
    val numberKey: String
    val totalKey: String?

    init {
        val (number, total) = CollectorNumber.split(number)
        numberKey = number
        totalKey = total
    }

    override fun equals(other: Any?) = other is Printing && other.id == id
    override fun hashCode() = id
    override fun toString() = "${name.display} [${set.code} $number] #$id"
}

/** Collector numbers in a form that can be compared: no padding, no spaces, upper case. */
object CollectorNumber {
    private val PADDED = Regex("^([A-Z]*)0+(?=[0-9])")

    fun key(part: String): String =
        part.uppercase().filterNot { it == ' ' || it == '#' }.replace(PADDED, "$1")

    /** "001/102" -> "1" and "102"; "SWSH020" -> "SWSH20" and no total. */
    fun split(number: String): Pair<String, String?> {
        val slash = number.indexOf('/')
        if (slash < 0) return key(number) to null
        return key(number.substring(0, slash)) to key(number.substring(slash + 1)).ifEmpty { null }
    }
}

/** A card name found in some text; [score] is 1 for a perfect fit. */
class NameHit(val name: CardName, val score: Float) {
    override fun toString() = "${name.display} ${"%.2f".format(score)}"
}

/** Every card and price, held in memory so that scanning needs no network and no waiting. */
class Catalog private constructor(
    /** When the file was made, as an ISO date and time. */
    val builtAt: String,
    private val finishes: List<String>,
    private val names: List<CardName?>,
    private val sets: List<CardSet?>,
    private val texts: List<String>, // numbers, rarities and versions, each stored once
    private val ids: IntArray,
    private val nameOf: IntArray,
    private val setOf: IntArray,
    private val numberOf: IntArray,
    private val rarityOf: IntArray,
    private val variantOf: IntArray,
    private val priceStart: IntArray,
    private val priceFinish: IntArray,
    private val priceCents: IntArray,
) {
    val size: Int get() = ids.size

    private val byId = LongArray(size) { ids[it].toLong() shl 32 or it.toLong() }.apply { sort() }
    private val byName = Groups(nameOf, names.size)
    private val byText = Groups(numberOf, texts.size)
    private val textsByNumber: Map<String, List<Int>> = numberOf.distinct().groupBy { CollectorNumber.split(texts[it]).first }
    private val setsByCode: Map<Pair<Game, String>, List<CardSet>> =
        sets.filterNotNull().filter { it.code.isNotEmpty() }.groupBy { it.game to codeKey(it.code) }

    private val lastNumbers = IntArray(sets.size).also { last ->
        for (i in ids.indices) {
            if (texts[variantOf[i]].isEmpty()) {
                last[setOf[i]] = maxOf(last[setOf[i]], texts[numberOf[i]].toIntOrNull() ?: 0)
            }
        }
    }

    private val nameIndexes: Map<Game, NameIndex> = names.filterNotNull().groupBy { it.game }.mapValues { (_, list) ->
        NameIndex(list.flatMap { name ->
            listOf(NameIndex.Key(Fold.fold(name.display), name, alias = false)) +
                name.aliases.map { NameIndex.Key(Fold.fold(it), name, alias = true) }
        }.filter { it.folded.isNotEmpty() })
    }

    /** The printing at a position from 0 until [size]; for going through all of them. */
    fun at(index: Int): Printing = Printing(
        ids[index], names[nameOf[index]]!!, sets[setOf[index]]!!, texts[numberOf[index]],
        texts[rarityOf[index]], texts[variantOf[index]],
        (priceStart[index] until priceStart[index + 1]).map { p ->
            FinishPrice(finishes[priceFinish[p]], priceCents[p].takeIf { it >= 0 })
        },
    )

    fun printing(id: Int): Printing? {
        val from = byId.binarySearch(id.toLong() shl 32).let { if (it < 0) -it - 1 else it }
        return if (from < size && (byId[from] shr 32).toInt() == id) at(byId[from].toInt()) else null
    }

    fun printingsOf(name: CardName): List<Printing> = byName.members(name.index).map(::at)

    fun byNumber(game: Game, numberKey: String): List<Printing> =
        textsByNumber[numberKey].orEmpty().flatMap { byText.members(it) }
            .filter { names[nameOf[it]]!!.game == game }.map(::at)

    /** Sets with this printed code, or failing that, a code that looks like it ("0TJ" for "OTJ"). */
    fun setsByCode(game: Game, code: String): List<CardSet> {
        val alike = setsByCode[game to codeKey(code)].orEmpty()
        return alike.filter { it.code.equals(code, ignoreCase = true) }.ifEmpty { alike }
    }

    /** The highest collector number among a set's ordinary cards; roughly the total printed on them. */
    fun lastNumber(set: CardSet): Int = lastNumbers[set.index]

    /** Card names that [text] could be, best first. */
    fun findNames(text: String, game: Game?, limit: Int): List<NameHit> =
        nameIndexes.filterKeys { game == null || it == game }.values
            .flatMap { it.find(text, limit) }
            .sortedByDescending { it.score }
            .take(limit)
            .map { NameHit(it.key.name, it.score) }

    /** How well [name] fits [text], from 0 to 1. */
    fun fit(name: CardName, text: String): Float = nameIndexes.getValue(name.game).score(name, text)

    /** How well [text] fits as a part of [name], from 0 to 1. */
    fun fitAsPart(name: CardName, text: String): Float = nameIndexes.getValue(name.game).partOf(name, text)

    private val families by lazy { names.filterNotNull().groupBy(::family) }

    private fun family(name: CardName): Pair<Game, String> = name.game to when (name.game) {
        Game.MAGIC -> name.display
        Game.POKEMON -> (name.aliases + name.display).minBy { it.length } // Charizard ex -> Charizard
        Game.LORCANA -> name.aliases.firstOrNull() ?: name.display        // Elsa - Snow Queen -> Elsa
    }

    /** [name] and the other cards that go by nearly the same name, such as Charizard and Charizard ex. */
    fun related(name: CardName): List<CardName> = listOf(name) + families.getValue(family(name)).filter { it !== name }

    /** Card names for something being typed into a search box. */
    fun suggest(query: String, limit: Int): List<CardName> {
        if (query.isBlank()) return emptyList()
        val typed = nameIndexes.values.asSequence().flatMap { it.startingWith(query) }
            .sortedWith(compareBy({ it.first }, { it.second.folded.length }, { it.second.folded }))
            .map { it.second.name }.distinct().take(limit).toList()
        if (typed.isNotEmpty()) return typed
        return findNames(query, null, limit).filter { it.score >= 0.6f }.map { it.name }
    }

    private fun codeKey(code: String) = Fold.fold(code).replace(" ", "")

    /** Positions grouped by a value, without one object per position. */
    private class Groups(values: IntArray, groupCount: Int) {
        private val start = IntArray(groupCount + 1)
        private val positions = IntArray(values.size)

        init {
            for (v in values) start[v + 1]++
            for (g in 0 until groupCount) start[g + 1] += start[g]
            val fill = start.copyOf(groupCount)
            values.forEachIndexed { position, v -> positions[fill[v]++] = position }
        }

        fun members(group: Int): List<Int> = (start[group] until start[group + 1]).map { positions[it] }
    }

    companion object {
        const val FORMAT = 1

        /**
         * Reads the gzipped file made by catalog/build_catalog.py (its format is described there).
         * Either the whole file is good or this throws [CatalogFormatException].
         */
        fun read(input: InputStream): Catalog = try {
            Loader(FieldReader(GZIPInputStream(input, 1 shl 16))).load()
        } catch (e: IOException) {
            throw CatalogFormatException("The card file is damaged or incomplete", e)
        } catch (e: IndexOutOfBoundsException) {
            throw CatalogFormatException("The card file refers to something it doesn't contain", e)
        }
    }

    private class Loader(private val fields: FieldReader) {
        private val finishes = ArrayList<String>()
        private val names = ArrayList<CardName?>()
        private val sets = ArrayList<CardSet?>()
        private val texts = ArrayList<String>()
        private val textIndex = HashMap<String, Int>()
        private val ids = Ints()
        private val nameOf = Ints()
        private val setOf = Ints()
        private val numberOf = Ints()
        private val rarityOf = Ints()
        private val variantOf = Ints()
        private val priceStart = Ints()
        private val priceFinish = Ints()
        private val priceCents = Ints()

        fun load(): Catalog {
            if (fields.nextLine() != "V" || fields.int() != FORMAT) {
                throw CatalogFormatException("Not a card file this version of the app can read")
            }
            val built = fields.text()
            var cards = 0
            while (true) {
                when (fields.nextLine() ?: throw CatalogFormatException("The card file is cut off")) {
                    "F" -> { expect(finishes.size); finishes += fields.text() }
                    "S" -> { expect(sets.size); sets += readSet() }
                    "N" -> { expect(names.size); names += readName() }
                    "P" -> { cards++; readCard() }
                    "E" -> {
                        if (fields.int() != cards) throw CatalogFormatException("The card file is missing cards")
                        break
                    }
                    // Anything else was added by a newer version; not needed here.
                }
            }
            priceStart.add(priceFinish.size)
            return Catalog(
                built, finishes, names, sets, texts, ids.toArray(), nameOf.toArray(), setOf.toArray(),
                numberOf.toArray(), rarityOf.toArray(), variantOf.toArray(), priceStart.toArray(),
                priceFinish.toArray(), priceCents.toArray(),
            )
        }

        private fun expect(index: Int) {
            if (fields.int() != index) throw CatalogFormatException("The card file is out of order")
        }

        private fun readSet(): CardSet? {
            val game = Game.of(fields.text()) ?: return null // a game this version doesn't know
            return CardSet(sets.size, game, fields.text(), fields.text(), fields.text(), fields.text() == "s")
        }

        private fun readName(): CardName? {
            val game = Game.of(fields.text()) ?: return null
            val display = fields.text()
            val aliases = ArrayList<String>(0)
            while (!fields.lineEnded) aliases += fields.text()
            return CardName(names.size, game, display, aliases)
        }

        private fun readCard() {
            val id = fields.int()
            val name = fields.int()
            val set = fields.int()
            if (names[name] == null || sets[set] == null) return
            ids.add(id)
            nameOf.add(name)
            setOf.add(set)
            numberOf.add(shared(fields.text()))
            rarityOf.add(shared(fields.text()))
            variantOf.add(shared(fields.text()))
            priceStart.add(priceFinish.size)
            val prices = fields.text()
            if (prices.isEmpty()) return
            for (price in prices.split(';')) {
                val finish = price.substringBefore(':').toIntOrNull()
                    ?: throw CatalogFormatException("Unreadable price: $price")
                finishes[finish] // must exist
                priceFinish.add(finish)
                priceCents.add(price.substringAfter(':').toIntOrNull() ?: -1)
            }
        }

        private fun shared(text: String): Int = textIndex.getOrPut(text) { texts += text; texts.size - 1 }
    }

    private class Ints {
        private var data = IntArray(1024)
        var size = 0
            private set

        fun add(value: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = value
        }

        fun toArray(): IntArray = data.copyOf(size)
    }

    /** Reads tab-separated lines without creating a string for every number. */
    private class FieldReader(private val input: InputStream) {
        private val buffer = ByteArray(1 shl 16)
        private var filled = 0
        private var at = 0
        private var field = ByteArray(256)

        /** True once the last field of the current line has been read. */
        var lineEnded = true
            private set

        /** Moves to the next line and returns its first field, or null at the end of the file. */
        fun nextLine(): String? {
            while (!lineEnded) text()
            val first = byte()
            if (first < 0) return null
            at--
            lineEnded = false
            return text()
        }

        /** The next field, or empty when the line has no more. */
        fun text(): String {
            if (lineEnded) return ""
            var length = 0
            while (true) {
                val b = byte()
                if (b < 0 || b == '\n'.code) { lineEnded = true; break }
                if (b == '\t'.code) break
                if (length == field.size) field = field.copyOf(length * 2)
                field[length++] = b.toByte()
            }
            return String(field, 0, length, Charsets.UTF_8)
        }

        fun int(): Int {
            var value = 0
            var digits = 0
            while (!lineEnded) {
                val b = byte()
                if (b in '0'.code..'9'.code) {
                    value = value * 10 + (b - '0'.code)
                    digits++
                } else {
                    if (b < 0 || b == '\n'.code) lineEnded = true else if (b != '\t'.code) digits = 0
                    break
                }
            }
            if (digits == 0) throw CatalogFormatException("Expected a number in the card file")
            return value
        }

        private fun byte(): Int {
            if (at >= filled) {
                filled = input.read(buffer)
                at = 0
                if (filled <= 0) { filled = 0; return -1 }
            }
            return buffer[at++].toInt() and 0xFF
        }
    }
}

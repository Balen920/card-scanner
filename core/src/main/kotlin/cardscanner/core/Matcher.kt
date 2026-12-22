package cardscanner.core

import kotlin.math.abs

/** The card in front of the camera, as far as anyone can tell. */
class CardMatch(
    val printing: Printing,
    /** False when the exact printing is a guess that someone should look at. */
    val certain: Boolean,
    /** How well the name fit in the best picture; 1 is perfect. */
    val nameScore: Float,
    /** How many of the pictures agree on this card. */
    val sightings: Int,
    /** Name, number and set all fit together in at least one picture. */
    val proven: Boolean = false,
) {
    /** Whether what was read can only come from a card, even if it isn't sure which printing. */
    val isClear: Boolean get() = certain || nameScore >= 0.9f
}

/**
 * Decides which card a few pictures in a row show.
 *
 * The name decides which card it is; a number only helps when it belongs to a printing of that
 * name, so a misread digit can't turn one card into another. Then number, set code, set size and
 * copyright year decide the printing.
 *
 * Only when no name fits, because the card is in another language or its title is drawn too
 * fancifully, do set and number decide alone. That is never certain.
 */
class Matcher(private val catalog: Catalog) {

    private val recent = object : LinkedHashMap<CardName, List<Printing>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CardName, List<Printing>>) = size > 64
    }

    private fun printingsOf(name: CardName) = recent.getOrPut(name) { catalog.printingsOf(name) }

    fun resolve(readings: List<Reading>): CardMatch? {
        val names = readings.flatMap { it.names }.filter { it.score >= WEAKEST_NAME }.map { it.name }.distinct()
        val candidates = names.mapNotNull { weigh(it, readings) }
        val best = candidates.maxByOrNull { it.weight }
        if (best == null || (best.proof == 0 && best.nameScore < CLEAR_NAME)) byNumberAlone(readings)?.let { return it }
        if (best == null) return null
        val certain = best.certain && candidates.none { it.isTwinOf(best) }
        return CardMatch(best.printing, certain, best.nameScore, best.sightings, best.proof == PROVEN)
    }

    /** Whether a picture shows exactly the set and number of [printing]. */
    fun shows(printing: Printing, reading: Reading): Boolean = proof(printing, reading) == PROVEN

    /** How well one picture fits [printing]: up to 1 for the name, and up to 1 more for number and set. */
    fun fit(printing: Printing, reading: Reading): Float =
        (reading.names.firstOrNull { it.name == printing.name }?.score ?: 0f) + proof(printing, reading).toFloat() / PROVEN

    private fun byNumberAlone(readings: List<Reading>): CardMatch? {
        val votes = readings.flatMap(::numbered).groupingBy { it }.eachCount()
        val most = votes.values.maxOrNull() ?: return null
        val winners = votes.filterValues { it == most }.keys.toList()
        if (most < READINGS_WITHOUT_NAME || winners.distinctBy { it.name }.size > 1) return null
        return CardMatch(likeliest(winners, readings), certain = false, nameScore = 0f, sightings = most)
    }

    /** Every printing with exactly the set and number in this picture, whatever its name. */
    private fun numbered(reading: Reading): Set<Printing> {
        val found = LinkedHashSet<Printing>()
        for (token in reading.numbers) for (game in Game.entries) {
            if ((reading.lock != null && reading.lock != game) || (token.game != null && token.game != game)) continue
            if (game == Game.MAGIC && reading.setCodes.isEmpty()) continue // hundreds of sets have a number 86
            catalog.byNumber(game, token.number).filterTo(found) { shows(it, reading) }
        }
        return found
    }

    private class Candidate(
        val printing: Printing, val certain: Boolean, val nameScore: Float, val sightings: Int,
        val proof: Int, val yearFits: Boolean, val weight: Float,
    ) {
        /**
         * Another card this could just as well be. Heatran and Heatran V are both number 25 of 189,
         * in different sets, and the V is a logo that often isn't read.
         */
        fun isTwinOf(other: Candidate) = this !== other && printing.game == other.printing.game &&
            proof == other.proof && yearFits == other.yearFits && nameScore > other.nameScore - 0.05f
    }

    private fun weigh(name: CardName, readings: List<Reading>): Candidate? {
        val printings = printingsOf(name)
        if (printings.isEmpty()) return null
        val proof = IntArray(printings.size) // per printing, summed over the pictures
        var strongest = 0
        var nameScore = 0f
        var sightings = 0
        var weight = 0f
        for (reading in readings) {
            val score = reading.names.firstOrNull { it.name == name }?.score ?: 0f
            val here = IntArray(printings.size) { proof(printings[it], reading) }
            val inThisPicture = here.max()
            // A perfect fit rules out the near misses.
            here.forEachIndexed { i, p -> if (inThisPicture < PROVEN || p == PROVEN) proof[i] += p }
            strongest = maxOf(strongest, inThisPicture)
            nameScore = maxOf(nameScore, score)
            if (score >= 0.6f || inThisPicture >= NUMBER_FITS) sightings++
            weight += score + bonus(inThisPicture)
        }
        if (nameScore + bonus(strongest) < ENOUGH) return null

        val top = proof.max()
        val plain = printings.filterNot { it.set.supplemental }.ifEmpty { printings }
        if (top == 0) {
            // With a single known printing there is nothing to choose, unless the card shows some other number.
            val contradicted = readings.any { reading ->
                reading.numbers.any { it.strong && (it.game == null || it.game == name.game) }
            }
            val certain = plain.size == 1 && !contradicted
            return Candidate(likeliest(printings, readings), certain, nameScore, sightings, 0, false, weight)
        }

        val tied = printings.filterIndexed { i, _ -> proof[i] == top }
        val rival = printings.indices.any { proof[it] < top && proof[it] * 2 > top }
        val left = breakTie(tied, readings)
        val printing = likeliest(left, readings)
        val yearFits = strongest >= NUMBER_FITS && printing.set.year == yearOf(readings)
        if (yearFits) weight += 0.1f * readings.size
        val solid = strongest >= SAME_SET
        val certain = solid && left.size == 1 && !rival
        return Candidate(printing, certain, nameScore, sightings, strongest, yearFits, weight)
    }

    /** How strongly one picture points at one printing, from 0 (not at all) to [PROVEN]. */
    private fun proof(printing: Printing, reading: Reading): Int {
        val setSeen = printing.game == Game.MAGIC && printing.set.code in reading.setCodes
        var best = if (setSeen) SAME_SET else 0
        if (printing.numberKey.isEmpty()) return best
        for (token in reading.numbers) {
            if (token.game != null && token.game != printing.game) continue
            val number = mistakes(token.number, printing.numberKey)
            if (number > 1) continue
            val level = when (printing.game) {
                Game.MAGIC -> when {
                    number > 0 || (token.total?.toIntOrNull() ?: 99) < 20 -> 0 // 3/3 is power and toughness
                    setSeen -> PROVEN
                    reading.setCodes.isNotEmpty() -> 0
                    else -> if (token.strong) NUMBER_FITS else HINT
                }
                Game.POKEMON -> when {
                    token.total == null || printing.totalKey == null ->
                        if (number > 0 || token.total != printing.totalKey) 0 else if (token.strong) NUMBER_FITS else HINT
                    token.total == printing.totalKey -> if (number == 0) PROVEN else SAME_SET
                    number > 0 -> 0
                    else -> if (mistakes(token.total, printing.totalKey) == 1) NUMBER_FITS else HINT
                }
                Game.LORCANA -> when {
                    // Every set has 204 cards, so without the set only the name keeps this honest.
                    token.setCode == null || !printing.set.code.all { it.isDigit() } ->
                        if (number > 0 || token.total != printing.totalKey) 0 else NUMBER_FITS
                    token.setCode == printing.set.code -> if (number == 0) PROVEN else SAME_SET
                    else -> if (number == 0) HINT else 0
                }
            }
            best = maxOf(best, level)
        }
        return best
    }

    /** 0 when equal, 1 when one character is wrong, missing or extra, 2 for anything else. */
    private fun mistakes(a: String, b: String): Int {
        if (a == b) return 0
        val (short, long) = if (a.length <= b.length) a to b else b to a
        if (long.length - short.length > 1) return 2
        val same = short.zip(long).takeWhile { (x, y) -> x == y }.size
        val skip = if (short.length == long.length) 1 else 0
        return if (short.substring(minOf(same + skip, short.length)) == long.substring(same + 1)) 1 else 2
    }

    private fun bonus(proof: Int) = 0.25f * proof / PROVEN

    /** Several printings fit equally well: use the set size and the year, and prefer real sets over reprint lists. */
    private fun breakTie(tied: List<Printing>, readings: List<Reading>): List<Printing> {
        var left = tied.filterNot { it.set.supplemental }.ifEmpty { tied }
        if (left.size > 1 && left.first().game == Game.MAGIC) {
            val total = readings.flatMap { it.numbers }.filter { it.number == left.first().numberKey }
                .mapNotNull { it.total?.toIntOrNull() }.firstOrNull { it >= 20 }
            if (total != null) {
                left = left.filter { abs(catalog.lastNumber(it.set) - total) <= total * 0.15f }.ifEmpty { left }
            }
        }
        if (left.size > 1) yearOf(readings)?.let { year -> left = left.filter { it.set.year == year }.ifEmpty { left } }
        return left
    }

    /**
     * The best guess when the card doesn't settle it: the cheapest ordinary printing that fits
     * what was read. The cheapest is usually the most common, and it never overstates the value.
     */
    private fun likeliest(printings: List<Printing>, readings: List<Reading>): Printing {
        var left = printings
        fun prefer(fits: (Printing) -> Boolean) {
            left = left.filter(fits).ifEmpty { left }
        }
        prefer { !it.set.supplemental }
        val numberSeen = readings.any { reading -> reading.numbers.any { it.strong } }
        if (!numberSeen && readings.any { it.illus }) prefer { it.numberKey.isEmpty() }
        yearOf(readings)?.let { year ->
            if (left.any { it.set.year == year }) prefer { it.set.year == year } else prefer { abs(it.set.year - year) <= 1 }
        }
        prefer { it.variant.isEmpty() }
        return left.minWith(
            compareBy<Printing> { Finishes.pick(it.prices, foil = false)?.cents ?: Int.MAX_VALUE }
                .thenByDescending { it.set.released },
        )
    }

    private fun yearOf(readings: List<Reading>): Int? =
        readings.mapNotNull { it.year }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    private companion object {
        const val WEAKEST_NAME = 0.55f
        const val ENOUGH = 0.8f      // a clear name alone, or a poor one with a number to back it
        const val CLEAR_NAME = 0.9f  // nothing but this name; an exact number of another card must be misread

        const val READINGS_WITHOUT_NAME = 2

        // How much one picture proves. Only SAME_SET and up can settle which printing it is.
        const val HINT = 1           // the number fits, but what came with it doesn't
        const val SAME_SET = 2       // the right set, with the number missing or one digit off
        const val NUMBER_FITS = 4    // the number belongs to this printing, with nothing more to check it against
        const val PROVEN = 6         // number and set (or set total) both fit
    }
}

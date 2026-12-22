package cardscanner.core

import kotlin.math.abs

/**
 * How worn the front edges of a card are: the length of every [stretches] of wear along the edge in
 * millimeters, and the area of all [spots] that reach further in, in square millimeters.
 *
 * TCGplayer grades by measurements like these, and its prices are the ones this app shows, so its
 * rules apply here: https://help.tcgplayer.com/hc/en-us/articles/26141121045143
 */
class Wear(val stretches: List<Float>, val spots: List<Float>) {
    /** Every flaw costs points. They add up. */
    val points: Int

    /** The best grade the card can still have. */
    val condition: Condition

    init {
        var points = 0
        var best = Condition.NM
        fun count(cost: Int, atBest: Condition) {
            points += cost
            best = maxOf(best, atBest)
        }
        for (length in stretches) when {
            length <= 20 -> count(1, Condition.NM)
            length <= 80 -> count(2, Condition.LP)
            length <= 160 -> count(4, Condition.MP)
            else -> count(8, Condition.HP)
        }
        for (area in spots) when {
            area <= 2.5f -> count(1, Condition.LP)
            area <= 10 -> count(2, Condition.MP)
            area <= 40 -> count(4, Condition.HP)
            else -> count(8, Condition.DMG)
        }
        val byPoints = when {
            points <= 3 -> Condition.NM
            points <= 6 -> Condition.LP
            points <= 12 -> Condition.MP
            points <= 24 -> Condition.HP
            else -> Condition.DMG
        }
        this.points = points
        condition = maxOf(best, byPoints)
    }

    companion object {
        /** Wear further in than this many millimeters is more than edge wear. */
        const val EDGE = 0.5f

        /** A gap of up to this many millimeters doesn't end a stretch. */
        const val GAP = 5f

        /**
         * What several pictures of the same card agree on, null being a picture that can't tell. Real
         * wear looks the same in all of them, while a reflection or a finger doesn't. Nothing makes a
         * worn edge look untouched, though, so that has to be seen only once.
         */
        fun agreed(measured: List<Wear?>): Wear? {
            val known = measured.filterNotNull().sortedWith(compareBy({ it.condition }, { it.points }))
            if (measured.size == 1 && known.singleOrNull()?.points == 0) return known.single()
            if (known.size < 2 || 2 * known.size < measured.size) return null
            val middle = known[(known.size - 1) / 2]
            val alike = known.count { abs(it.condition.ordinal - middle.condition.ordinal) <= 1 }
            return middle.takeIf { alike >= 2 && 3 * alike >= 2 * known.size }
        }
    }
}

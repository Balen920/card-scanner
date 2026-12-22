package cardscanner.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Foil that gives itself away in a single picture, for cards that are gone before the light can blink.
 *
 * Under its text, an ordinary card is printed in shades of one color. On foil, direct light breaks up
 * into many. So this takes out whatever changes gradually, because a room often has light of two
 * colors, and then sees how far the colors are from lying on a line: all shades of one color do, and
 * so do mixtures of two, like the card's own and the reflection of a window.
 *
 * In soft light foil looks like any other card, so only a high value means something.
 */
object Shimmer {
    /** Ordinary cards stay below 0.042, and below 0.058 with the edge of a colored shadow across them. */
    const val FOIL = 0.065f

    /**
     * Whether it says anything about this card. Pokémon Energy cards have a picture where others have
     * their text. How much foil Magic and Lorcana cards show there isn't known yet.
     */
    fun counts(printing: Printing): Boolean = printing.game == Game.POKEMON && !printing.name.display.endsWith("Energy")

    // The part of a card below its picture, in millimeters.
    private const val LEFT = 5
    private const val TOP = 52
    private const val COLUMNS = 53
    private const val ROWS = 28

    /** Null when too little can be seen of the text. */
    fun of(colors: CardColors): Float? {
        // Two color differences for every square millimeter, compared with its brightness.
        val one = FloatArray(COLUMNS * ROWS)
        val other = FloatArray(COLUMNS * ROWS)
        var count = 0
        val places = IntArray(COLUMNS * ROWS)
        for (i in 0 until COLUMNS * ROWS) {
            var light = 0f
            var blue = 0f
            var red = 0f
            for (part in 0 until 4) {
                val x = LEFT + i % COLUMNS + 0.25f + 0.5f * (part % 2)
                val y = TOP + i / COLUMNS + 0.25f + 0.5f * (part / 2)
                light += colors.light(x, y) / 4
                blue += colors.blue(x, y) / 4
                red += colors.red(x, y) / 4
            }
            if (light < DARKEST || light > BRIGHTEST) continue
            one[count] = (blue - 128) / light
            other[count] = (red - 128) / light
            places[count++] = i
        }
        if (count < COLUMNS * ROWS * 0.6f || !flatten(one, other, places, count)) return null

        fun stray(angle: Double): Float {
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            val off = FloatArray(count) { c * other[it] - s * one[it] }
            val middle = off.sortedArray()[count / 2]
            // Symbols of other colors cover less than a quarter of the area.
            return FloatArray(count) { abs(off[it] - middle) }.apply { sort() }[(count - 1) * 3 / 4]
        }
        val roughly = (0 until 36).map { it * PI / 36 }.minBy(::stray)
        return (-2..2).minOf { stray(roughly + it * PI / 180) }
    }

    /** Takes out what changes gradually across the area. False when that isn't possible. */
    private fun flatten(one: FloatArray, other: FloatArray, places: IntArray, count: Int): Boolean {
        val rows = Array(6) { DoubleArray(8) }
        val curve = DoubleArray(6)
        fun curveAt(place: Int) {
            val x = 2.0 * (place % COLUMNS) / (COLUMNS - 1) - 1
            val y = 2.0 * (place / COLUMNS) / (ROWS - 1) - 1
            curve[0] = 1.0
            curve[1] = x
            curve[2] = y
            curve[3] = x * x
            curve[4] = y * y
            curve[5] = x * y
        }
        for (i in 0 until count) {
            curveAt(places[i])
            for (r in 0 until 6) {
                for (c in 0 until 6) rows[r][c] += curve[r] * curve[c]
                rows[r][6] += curve[r] * one[i]
                rows[r][7] += curve[r] * other[i]
            }
        }
        val (gradualOne, gradualOther) = solve(rows, 6) ?: return false
        for (i in 0 until count) {
            curveAt(places[i])
            for (r in 0 until 6) {
                one[i] -= (curve[r] * gradualOne[r]).toFloat()
                other[i] -= (curve[r] * gradualOther[r]).toFloat()
            }
        }
        return true
    }

    private const val DARKEST = 40f
    private const val BRIGHTEST = 243f
}

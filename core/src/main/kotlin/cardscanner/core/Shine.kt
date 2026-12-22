package cardscanner.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * The colors of a card in one picture, in small cells, to compare it with another picture of the
 * same card. Positions are in millimeters from its top left corner and may lie a little outside.
 */
class CardColors private constructor(
    private val light: FloatArray, private val blue: FloatArray, private val red: FloatArray,
    /** Where the card was in the picture. */
    val frame: CardFrame,
) {

    fun light(x: Float, y: Float): Float = between(light, x, y)

    fun blue(x: Float, y: Float): Float = between(blue, x, y)

    fun red(x: Float, y: Float): Float = between(red, x, y)

    private fun between(cells: FloatArray, x: Float, y: Float): Float {
        val cx = ((x + MARGIN) / CELL - 0.5f).coerceIn(0f, COLUMNS - 1f)
        val cy = ((y + MARGIN) / CELL - 0.5f).coerceIn(0f, ROWS - 1f)
        val x0 = cx.toInt().coerceAtMost(COLUMNS - 2)
        val y0 = cy.toInt().coerceAtMost(ROWS - 2)
        val fx = cx - x0
        val fy = cy - y0
        val i = y0 * COLUMNS + x0
        val above = cells[i] * (1 - fx) + cells[i + 1] * fx
        val below = cells[i + COLUMNS] * (1 - fx) + cells[i + COLUMNS + 1] * fx
        return above * (1 - fy) + below * fy
    }

    companion object {
        private const val CELL = 0.5f
        private const val MARGIN = 6f
        private const val COLUMNS = ((CardFrame.WIDTH + 2 * MARGIN) / CELL).toInt()
        private const val ROWS = ((CardFrame.HEIGHT + 2 * MARGIN) / CELL).toInt()

        /** [frame] says where the card is, give or take a few millimeters. */
        fun of(picture: Picture, frame: CardFrame): CardColors {
            val light = FloatArray(COLUMNS * ROWS)
            val blue = FloatArray(COLUMNS * ROWS)
            val red = FloatArray(COLUMNS * ROWS)
            for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
                val across = (column + 0.5f) * CELL - MARGIN
                val down = (row + 0.5f) * CELL - MARGIN
                val x = frame.x(across, down)
                val y = frame.y(across, down)
                val quarterX = frame.x(across + CELL / 4, down + CELL / 4) - x
                val quarterY = frame.y(across + CELL / 4, down + CELL / 4) - y
                val i = row * COLUMNS + column
                light[i] = (picture.light(x - quarterX, y - quarterY) + picture.light(x + quarterX, y - quarterY) +
                    picture.light(x - quarterX, y + quarterY) + picture.light(x + quarterX, y + quarterY)) / 4
                blue[i] = picture.blue(x, y)
                red[i] = picture.red(x, y)
            }
            return CardColors(light, blue, red, frame)
        }
    }
}

/**
 * How differently a card shines in two pictures of it: around 0.05 for an ordinary card, whatever
 * the light, and more than 0.11 for foil once the light comes from somewhere else. It doesn't matter
 * which picture is which. NaN for a part that is overexposed.
 */
class Shine internal constructor(
    val whole: Float,
    /** Where most cards have their picture. */
    val picture: Float,
    /** Where most cards have their text. */
    val text: Float,
    /** How differently the light was spread over the card. Exposure doesn't matter. */
    val light: Float,
) {
    /** Whether this is far enough from the line between ordinary cards and foil not to need a second look. */
    val isClear: Boolean get() = listOf(whole, picture, text).filterNot { it.isNaN() }.max().let { it < 0.075f || it > 0.13f }

    override fun toString() = "Shine(whole %.3f, picture %.3f, text %.3f, light %.3f)".format(whole, picture, text, light)

    companion object {
        /** An ordinary card shines less than this. */
        const val ORDINARY = 0.09f

        /** Only foil shines more than this. */
        const val FOIL = 0.1f

        /** With less than this, the same light fell on the card both times, and even foil looks the same. */
        const val OTHER_LIGHT = 0.08f

        /** What several pictures show on average. */
        fun middle(shines: List<Shine>): Shine {
            fun middle(part: (Shine) -> Float) =
                shines.map(part).filterNot { it.isNaN() }.sorted().let { if (it.isEmpty()) Float.NaN else it[it.size / 2] }
            return Shine(middle { it.whole }, middle { it.picture }, middle { it.text }, middle { it.light })
        }

        /** Null when they don't show the same card, or not well enough. */
        fun between(one: CardColors, other: CardColors): Shine? {
            val moved = Alignment.of(one, other) ?: return null
            return Comparison(one, other, moved).shine()
        }

        /**
         * On an ordinary card, other light changes all colors of a small area by the same factor,
         * and adds a gloss that fades gradually. What that doesn't explain is foil.
         */
        private class Comparison(one: CardColors, other: CardColors, moved: Alignment) {
            // Three channels per cell.
            private val one = cells { x, y, into ->
                into[0] += one.light(x, y)
                into[1] += one.blue(x, y) - 128
                into[2] += one.red(x, y) - 128
            }
            private val other = cells { x, y, into ->
                val thereX = moved.x(x, y)
                val thereY = moved.y(x, y)
                into[0] += other.light(thereX, thereY)
                into[1] += other.blue(thereX, thereY) - 128
                into[2] += other.red(thereX, thereY) - 128
            }

            /** Too bright to see any color, or right beside such a reflection. */
            private val dazzled = BooleanArray(ACROSS * DOWN).also { dazzled ->
                for (at in dazzled.indices) {
                    if (maxOf(this.one[3 * at], this.other[3 * at]) < BRIGHTEST) continue
                    for (dy in -3..3) for (dx in -3..3) {
                        val x = at % ACROSS + dx
                        val y = at / ACROSS + dy
                        if (dx * dx + dy * dy <= 10 && x in 0 until ACROSS && y in 0 until DOWN) dazzled[y * ACROSS + x] = true
                    }
                }
            }

            private fun cells(add: (Float, Float, FloatArray) -> Unit): FloatArray {
                val sum = FloatArray(3)
                val cells = FloatArray(3 * ACROSS * DOWN)
                for (row in 0 until DOWN) for (column in 0 until ACROSS) {
                    sum.fill(0f)
                    for (j in 0 until POINTS) for (i in 0 until POINTS) {
                        add((column + (i + 0.5f) / POINTS) * CardFrame.WIDTH / ACROSS, (row + (j + 0.5f) / POINTS) * CardFrame.HEIGHT / DOWN, sum)
                    }
                    for (channel in 0 until 3) cells[3 * (row * ACROSS + column) + channel] = sum[channel] / (POINTS * POINTS)
                }
                return cells
            }

            fun shine(): Shine? {
                fun average(cells: FloatArray) = (0 until ACROSS * DOWN).sumOf { cells[3 * it].toDouble() } / (ACROSS * DOWN)
                if (minOf(average(one), average(other)) < DARKEST) return null
                val windows = List((DOWN - WINDOW) / STEP + 1) { row ->
                    List((ACROSS - WINDOW) / STEP + 1) { column -> window(column * STEP, row * STEP) }
                }
                val whole = score(windows.flatten())
                if (whole.isNaN()) return null
                fun inside(rows: IntRange) = score(windows.slice(rows).flatMap { it.slice(INSIDE) })
                val brighter = windows.flatten().filterNotNull().map { it[3] }.sorted()
                val most = brighter[(brighter.size - 1) * 9 / 10]
                val least = brighter[(brighter.size - 1) / 10]
                return Shine(whole, inside(PICTURE), inside(TEXT), light = most - least)
            }

            private fun score(windows: List<FloatArray?>): Float {
                val known = windows.filterNotNull()
                if (known.size < windows.size / 2) return Float.NaN
                // A few windows may be off, and on foil most are.
                return (0 until 3).sumOf { channel -> known.map { it[channel] }.sorted()[(known.size - 1) * 3 / 4].toDouble() }.toFloat()
            }

            /**
             * How much of each channel the two pictures don't have in common in one window, compared with
             * its brightness. Then how much brighter one of them is there, as a logarithm.
             */
            private fun window(left: Int, top: Int): FloatArray? {
                val here = (0 until WINDOW * WINDOW).filter { !dazzled[(top + it / WINDOW) * ACROSS + left + it % WINDOW] }
                if (here.size < WINDOW * WINDOW * 0.6f) return null
                fun scale(cells: FloatArray) =
                    1 / maxOf(here.sumOf { cells[3 * ((top + it / WINDOW) * ACROSS + left + it % WINDOW)].toDouble() } / here.size, DARKEST)
                val scaleOne = scale(one)
                val scaleOther = scale(other)

                // Six ways in which light may change across the window, and six values: three channels of both pictures.
                val sums = Array(6) { DoubleArray(12) }
                val alike = Array(6) { DoubleArray(6) }
                val curve = DoubleArray(6)
                val value = DoubleArray(6)
                for (i in here) {
                    val x = (i % WINDOW).toDouble() / (WINDOW - 1) * 2 - 1
                    val y = (i / WINDOW).toDouble() / (WINDOW - 1) * 2 - 1
                    curve[0] = 1.0
                    curve[1] = x
                    curve[2] = y
                    curve[3] = x * x
                    curve[4] = y * y
                    curve[5] = x * y
                    val at = 3 * ((top + i / WINDOW) * ACROSS + left + i % WINDOW)
                    for (channel in 0 until 3) {
                        value[channel] = one[at + channel] * scaleOne
                        value[channel + 3] = other[at + channel] * scaleOther
                    }
                    for (r in 0 until 6) {
                        for (c in 0 until 6) sums[r][c] += curve[r] * curve[c]
                        for (c in 0 until 6) sums[r][c + 6] += curve[r] * value[c]
                        for (c in 0 until 6) alike[r][c] += value[r] * value[c]
                    }
                }
                val right = Array(6) { r -> sums[r].copyOfRange(6, 12) }
                val gradual = solve(sums, 6) ?: return null
                fun rest(a: Int, b: Int) = (alike[a][b] - (0 until 6).sumOf { gradual[b][it] * right[it][a] }) / here.size
                return FloatArray(4) { channel ->
                    if (channel == 3) return@FloatArray ln(scaleOne / scaleOther).toFloat()
                    val a = rest(channel, channel)
                    val b = rest(channel + 3, channel + 3)
                    val both = rest(channel, channel + 3)
                    // Plotted against each other, the values lie along a line. This is how wide it is.
                    sqrt(maxOf((a + b) / 2 - sqrt((a - b) * (a - b) / 4 + both * both), 0.0)).toFloat()
                }
            }
        }

        private const val ACROSS = 36
        private const val DOWN = 50
        private const val POINTS = 4
        private const val WINDOW = 17
        private const val STEP = 3
        private const val BRIGHTEST = 243f
        private const val DARKEST = 25.0

        // Rows and columns of windows that lie within a card's picture or its text, on all kinds of cards.
        private val PICTURE = 2..3
        private val TEXT = 9..10
        private val INSIDE = 1..5
    }
}

/** Where each point of a card is in another picture of it, when both were taken from about the same place. */
private class Alignment(private val p: DoubleArray) {
    fun x(x: Float, y: Float): Float = (along(0, x, y) / depth(x, y) * UNIT + CENTER_X).toFloat()

    fun y(x: Float, y: Float): Float = (along(3, x, y) / depth(x, y) * UNIT + CENTER_Y).toFloat()

    private fun along(i: Int, x: Float, y: Float) = p[i] * ((x - CENTER_X) / UNIT) + p[i + 1] * ((y - CENTER_Y) / UNIT) + p[i + 2]

    private fun depth(x: Float, y: Float) = p[6] * ((x - CENTER_X) / UNIT) + p[7] * ((y - CENTER_Y) / UNIT) + 1

    /** What is drawn on the card, whatever the light: brightness compared with that of the surroundings. */
    private class Drawing(colors: CardColors, val cell: Float) {
        val columns = ((CardFrame.WIDTH + 2 * MARGIN) / cell).toInt()
        val rows = ((CardFrame.HEIGHT + 2 * MARGIN) / cell).toInt()
        val values: FloatArray

        init {
            val points = maxOf((cell / 0.5f).toInt(), 1)
            val raw = FloatArray(columns * rows) { i ->
                var sum = 0f
                for (b in 0 until points) for (a in 0 until points) {
                    sum += colors.light((i % columns + (a + 0.5f) / points) * cell - MARGIN, (i / columns + (b + 0.5f) / points) * cell - MARGIN)
                }
                sum / (points * points)
            }
            // Sums over everything above and to the left make the average of any box cheap.
            val sums = DoubleArray((columns + 1) * (rows + 1))
            val squares = DoubleArray((columns + 1) * (rows + 1))
            for (row in 0 until rows) for (column in 0 until columns) {
                val i = (row + 1) * (columns + 1) + column + 1
                val value = raw[row * columns + column].toDouble()
                sums[i] = value + sums[i - 1] + sums[i - columns - 1] - sums[i - columns - 2]
                squares[i] = value * value + squares[i - 1] + squares[i - columns - 1] - squares[i - columns - 2]
            }
            val reach = maxOf((4 / cell).toInt(), 1)
            values = FloatArray(columns * rows) { i ->
                val left = maxOf(i % columns - reach, 0)
                val right = minOf(i % columns + reach + 1, columns)
                val top = maxOf(i / columns - reach, 0)
                val bottom = minOf(i / columns + reach + 1, rows)
                fun box(of: DoubleArray) = of[bottom * (columns + 1) + right] - of[top * (columns + 1) + right] -
                    of[bottom * (columns + 1) + left] + of[top * (columns + 1) + left]
                val n = (right - left) * (bottom - top)
                val mean = box(sums) / n
                val spread = sqrt(maxOf(box(squares) / n - mean * mean, 0.0))
                ((raw[i] - mean) / (spread + 5)).toFloat()
            }
        }

        fun at(x: Float, y: Float): Float {
            val cx = ((x + MARGIN) / cell - 0.5f).coerceIn(0f, columns - 1.001f)
            val cy = ((y + MARGIN) / cell - 0.5f).coerceIn(0f, rows - 1.001f)
            val x0 = cx.toInt()
            val y0 = cy.toInt()
            val fx = cx - x0
            val fy = cy - y0
            val i = y0 * columns + x0
            return (values[i] * (1 - fx) + values[i + 1] * fx) * (1 - fy) + (values[i + columns] * (1 - fx) + values[i + columns + 1] * fx) * fy
        }
    }

    /** How alike both drawings are when this is applied, from -1 to 1. */
    private fun likeness(before: Drawing, after: Drawing): Double {
        var both = 0.0
        var one = 0.0
        var other = 0.0
        points(before.cell) { x, y ->
            val a = before.at(x, y).toDouble()
            val b = after.at(x(x, y), y(x, y)).toDouble()
            both += a * b
            one += a * a
            other += b * b
        }
        return both / sqrt(maxOf(one * other, 1e-9))
    }

    /** One step closer to the best fit; null when there is nothing to hold on to. */
    private fun improve(before: Drawing, after: Drawing): Alignment? {
        val sums = Array(8) { DoubleArray(9) }
        val slope = DoubleArray(8)
        val cell = before.cell
        points(cell) { x, y ->
            val u = ((x - CENTER_X) / UNIT).toDouble()
            val v = ((y - CENTER_Y) / UNIT).toDouble()
            val w = depth(x, y)
            val toX = along(0, x, y) / w
            val toY = along(3, x, y) / w
            val px = (toX * UNIT + CENTER_X).toFloat()
            val py = (toY * UNIT + CENTER_Y).toFloat()
            val off = before.at(x, y) - after.at(px, py)
            val weight = 1.0 / (1 + off * off)
            val across = (after.at(px + cell, py) - after.at(px - cell, py)) / (2 * cell) * UNIT / w
            val down = (after.at(px, py + cell) - after.at(px, py - cell)) / (2 * cell) * UNIT / w
            slope[0] = across * u
            slope[1] = across * v
            slope[2] = across
            slope[3] = down * u
            slope[4] = down * v
            slope[5] = down
            slope[6] = -(across * toX + down * toY) * u
            slope[7] = -(across * toX + down * toY) * v
            for (r in 0 until 8) {
                for (c in r until 8) sums[r][c] += weight * slope[r] * slope[c]
                sums[r][8] += weight * slope[r] * off
            }
        }
        for (r in 0 until 8) {
            for (c in 0 until r) sums[r][c] = sums[c][r]
            sums[r][r] = sums[r][r] * 1.001 + 1e-6
        }
        val step = solve(sums, 8) ?: return null
        return Alignment(DoubleArray(8) { p[it] + step[0][it] })
    }

    private inline fun points(cell: Float, use: (Float, Float) -> Unit) {
        val columns = ((CardFrame.WIDTH - 2) / cell).toInt()
        val rows = ((CardFrame.HEIGHT - 2) / cell).toInt()
        for (row in 0 until rows) for (column in 0 until columns) use(1 + (column + 0.5f) * cell, 1 + (row + 0.5f) * cell)
    }

    companion object {
        private const val CENTER_X = CardFrame.WIDTH / 2
        private const val CENTER_Y = CardFrame.HEIGHT / 2
        private const val UNIT = CardFrame.HEIGHT / 2
        private const val MARGIN = 6f
        private const val ALIKE = 0.5

        /** Null when these are pictures of different cards. */
        fun of(before: CardColors, after: CardColors): Alignment? {
            // First roughly, by trying out how far it may have moved.
            var best = Drawing(before, 2f).let { small ->
                val other = Drawing(after, 2f)
                val shifts = (-3..3).flatMap { dy -> (-3..3).map { dx -> dx * 2.0 / UNIT to dy * 2.0 / UNIT } }
                shifts.map { (across, down) -> Alignment(doubleArrayOf(1.0, 0.0, across, 0.0, 1.0, down, 0.0, 0.0)) }
                    .maxBy { it.likeness(small, other) }
            }
            for (cell in listOf(2f, 1f)) {
                val one = Drawing(before, cell)
                val other = Drawing(after, cell)
                for (round in 0 until 8) {
                    val next = best.improve(one, other) ?: return null
                    val change = next.p.indices.maxOf { abs(next.p[it] - best.p[it]) }
                    best = next
                    if (change * UNIT < 0.02) break
                }
                if (cell == 1f && best.likeness(one, other) < ALIKE) return null
            }
            return best
        }
    }
}

/** Solves [n] equations for every right side in the columns after the first [n]. Null when there isn't a single solution. */
internal fun solve(rows: Array<DoubleArray>, n: Int): List<DoubleArray>? {
    val width = rows[0].size
    for (i in 0 until n) {
        val pivot = (i until n).maxBy { abs(rows[it][i]) }
        if (abs(rows[pivot][i]) < 1e-9) return null
        rows[i] = rows[pivot].also { rows[pivot] = rows[i] }
        for (r in i + 1 until n) {
            val factor = rows[r][i] / rows[i][i]
            if (factor != 0.0) for (c in i until width) rows[r][c] -= factor * rows[i][c]
        }
    }
    return (n until width).map { side ->
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var value = rows[i][side]
            for (c in i + 1 until n) value -= rows[i][c] * x[c]
            x[i] = value / rows[i][i]
        }
        x
    }
}

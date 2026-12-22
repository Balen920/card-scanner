package cardscanner.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Where a card lies in a picture. Positions on the card are in millimeters from its top left
 * corner; [corners] are pixels, x and y in turn, clockwise from the top left. Rounded corners are
 * meant as if they weren't.
 */
class CardFrame(private val corners: FloatArray) {
    // Perspective, worked out once: x = (a u + b v + c) / (g u + h v + 1), with u and v from 0 to 1.
    private val a: Float
    private val b: Float
    private val c = corners[0]
    private val d: Float
    private val e: Float
    private val f = corners[1]
    private val g: Float
    private val h: Float

    init {
        val (x0, y0, x1, y1, x2) = corners
        val y2 = corners[5]
        val x3 = corners[6]
        val y3 = corners[7]
        val dx1 = x1 - x2
        val dy1 = y1 - y2
        val dx2 = x3 - x2
        val dy2 = y3 - y2
        val dx3 = x0 - x1 + x2 - x3
        val dy3 = y0 - y1 + y2 - y3
        val whole = dx1 * dy2 - dx2 * dy1
        g = (dx3 * dy2 - dx2 * dy3) / whole
        h = (dx1 * dy3 - dx3 * dy1) / whole
        a = x1 - x0 + g * x1
        b = x3 - x0 + h * x3
        d = y1 - y0 + g * y1
        e = y3 - y0 + h * y3
    }

    fun x(across: Float, down: Float): Float {
        val u = across / WIDTH
        val v = down / HEIGHT
        return (a * u + b * v + c) / (g * u + h * v + 1)
    }

    fun y(across: Float, down: Float): Float {
        val u = across / WIDTH
        val v = down / HEIGHT
        return (d * u + e * v + f) / (g * u + h * v + 1)
    }

    /** The way back: how far across the card a pixel is. */
    fun across(x: Float, y: Float): Float = WIDTH * solve(b - h * x, e - h * y, a - g * x, d - g * y, x - c, y - f)

    /** How far down the card a pixel is. */
    fun down(x: Float, y: Float): Float = HEIGHT * solve(a - g * x, d - g * y, b - h * x, e - h * y, x - c, y - f)

    /** The second of two unknowns, by eliminating the first: p0 s + q0 t = r0 and p1 s + q1 t = r1. */
    private fun solve(p0: Float, p1: Float, q0: Float, q1: Float, r0: Float, r1: Float): Float = (p0 * r1 - p1 * r0) / (p0 * q1 - p1 * q0)

    /** The same card, if its top is at the bottom of the picture. */
    fun turned(): CardFrame = CardFrame(FloatArray(8) { corners[(it + 4) % 8] })

    /** The upright part of the picture that just holds the card. */
    val bounds: Box
        get() {
            val xs = corners.filterIndexed { i, _ -> i % 2 == 0 }
            val ys = corners.filterIndexed { i, _ -> i % 2 == 1 }
            return Box(xs.min(), ys.min(), xs.max(), ys.max())
        }

    /**
     * How blurred the picture is, in pixels: the edge of a card is a clean step, so whatever makes it
     * wider is blur.
     */
    fun softness(picture: Picture): Float {
        fun side(fromX: Float, fromY: Float, toX: Float, toY: Float, inX: Float, inY: Float): Float? =
            (0 until 16).mapNotNull { i ->
                val share = 0.12f + 0.76f * i / 15
                val across = fromX + (toX - fromX) * share
                val down = fromY + (toY - fromY) * share
                val dx = x(across + inX, down + inY) - x(across, down)
                val dy = y(across + inX, down + inY) - y(across, down)
                val length = hypot(dx, dy)
                step(picture, x(across, down), y(across, down), dx / length, dy / length)
            }.sorted().let { if (it.size < 5) null else it[it.size / 2] }

        val sides = listOfNotNull(
            side(0f, 0f, WIDTH, 0f, 0f, 1f), side(WIDTH, 0f, WIDTH, HEIGHT, -1f, 0f),
            side(0f, HEIGHT, WIDTH, HEIGHT, 0f, -1f), side(0f, 0f, 0f, HEIGHT, 1f, 0f),
        ).sortedDescending()
        // Movement smears two sides at least. A single soft one lies in the shadow.
        return sides.getOrNull(1) ?: sides.firstOrNull() ?: 0f
    }

    /**
     * How many pixels the brightness takes for the middle half of its way from the table to the card.
     * (inX, inY) is the direction into the card. Null when both are about equally bright.
     */
    private fun step(picture: Picture, x: Float, y: Float, inX: Float, inY: Float): Float? {
        val light = FloatArray(49) { i ->
            val depth = (i - 24) / 2f
            var sum = 0f
            for (beside in -1..1) sum += picture.light(x + inX * depth - inY * 2 * beside, y + inY * depth + inX * 2 * beside)
            sum / 3
        }
        val outside = light.copyOfRange(0, 9).average().toFloat()
        val inside = light.copyOfRange(40, 49).average().toFloat()
        if (abs(inside - outside) < 20) return null
        fun share(i: Int) = (light[i] - outside) / (inside - outside)
        val quarter = (48 downTo 1).firstOrNull { share(it - 1) < 0.25f } ?: return null
        val most = (quarter..47).firstOrNull { share(it + 1) > 0.75f } ?: return null
        val from = quarter - (share(quarter) - 0.25f) / maxOf(share(quarter) - share(quarter - 1), 1e-3f)
        val to = most + (0.75f - share(most)) / maxOf(share(most + 1) - share(most), 1e-3f)
        return maxOf(to - from, 0f) / 2
    }

    companion object {
        const val WIDTH = 63f
        const val HEIGHT = 88f

        /** A card that fits exactly into a part of the picture. */
        fun of(outline: Box): CardFrame = with(outline) { CardFrame(floatArrayOf(left, top, right, top, right, bottom, left, bottom)) }

        /** Finds the card that lies roughly inside [outline]; null when its edges can't be made out. */
        fun find(picture: Picture, outline: Box): CardFrame? = EdgeFinder(picture, outline).find()
    }
}

/**
 * Looks for the four edges of a card close to where they should be. On every side it collects
 * straight lines where the color changes, which can be the card's edge, but also the inner edge of
 * its border, or another card below. Then it takes the four that together have the shape of a card.
 */
private class EdgeFinder(private val picture: Picture, private val outline: Box) {
    private val unit = (outline.right - outline.left) / CardFrame.WIDTH // pixels per millimeter
    private val width = outline.right - outline.left
    private val height = outline.bottom - outline.top

    /**
     * A line along one side: how far outside of the outline it runs, in millimeters, near both ends of
     * that side. [border] is the color just inside of it.
     */
    private class Line(val from: Float, val to: Float, val strength: Float, val border: FloatArray) {
        val middle: Float get() = (from + to) / 2
        fun at(along: Float) = from + (to - from) * (along - FIRST) / (LAST - FIRST)
    }

    private enum class Side { TOP, RIGHT, BOTTOM, LEFT }

    fun find(): CardFrame? {
        val (top, right, bottom, left) = Side.entries.map(::lines)
        var best: FloatArray? = null
        var most = 0f
        for (t in top) for (b in bottom) for (l in left) for (r in right) {
            val corners = floatArrayOf(
                *cross(Side.TOP, t, Side.LEFT, l), *cross(Side.TOP, t, Side.RIGHT, r),
                *cross(Side.BOTTOM, b, Side.RIGHT, r), *cross(Side.BOTTOM, b, Side.LEFT, l),
            )
            val misshapen = misshapen(corners) ?: continue
            // A strong line further out is more likely the card's edge than this one.
            val missed = missed(top, t) + missed(right, r) + missed(bottom, b) + missed(left, l)
            val wrong = misshapen / USUAL_ERROR
            val fit = t.strength + r.strength + b.strength + l.strength - missed / 2 - wrong * wrong / 2 - uneven(t, r, b, l)
            if (fit > most) {
                most = fit
                best = corners
            }
        }
        return if (best == null || most < WORST_FIT) null else CardFrame(best)
    }

    private fun missed(lines: List<Line>, chosen: Line): Float =
        lines.maxOf { if (it.middle > chosen.middle + 0.8f) it.strength else 0f }

    /** 0 when the card has the same border on all four sides, up to 1 when one of them looks quite different. */
    private fun uneven(vararg lines: Line): Float = lines.maxOf { one ->
        lines.maxOf { other -> (0 until 3).sumOf { abs(one.border[it] - other.border[it]).toDouble() * (if (it == 0) 0.5 else 1.0) } }
    }.toFloat().let { (it / 80).coerceAtMost(1f) }

    /** How far the proportions are from those of a card, 0 for perfect; null when it can't be one. */
    private fun misshapen(corners: FloatArray): Float? {
        fun length(i: Int, j: Int) = hypot(corners[2 * i] - corners[2 * j], corners[2 * i + 1] - corners[2 * j + 1])
        val top = length(0, 1)
        val bottom = length(3, 2)
        val left = length(0, 3)
        val right = length(1, 2)
        if (abs(top - bottom) > 0.08f * (top + bottom) / 2 || abs(left - right) > 0.08f * (left + right) / 2) return null
        // Both diagonals are the same length unless the corners aren't square.
        val one = length(0, 2)
        val other = length(1, 3)
        if (abs(one - other) > 0.04f * one) return null
        val shape = abs((top + bottom) / (left + right) * (CardFrame.HEIGHT / CardFrame.WIDTH) - 1)
        return if (shape > 0.025f) null else shape
    }

    private fun point(side: Side, line: Line, along: Float): FloatArray {
        val out = line.at(along) * unit
        return when (side) {
            Side.TOP -> floatArrayOf(outline.left + along * width, outline.top - out)
            Side.BOTTOM -> floatArrayOf(outline.left + along * width, outline.bottom + out)
            Side.LEFT -> floatArrayOf(outline.left - out, outline.top + along * height)
            Side.RIGHT -> floatArrayOf(outline.right + out, outline.top + along * height)
        }
    }

    private fun cross(one: Side, first: Line, other: Side, second: Line): FloatArray {
        val (px, py) = point(one, first, 0f)
        val (qx, qy) = point(one, first, 1f)
        val (rx, ry) = point(other, second, 0f)
        val (sx, sy) = point(other, second, 1f)
        val share = ((rx - px) * (sy - ry) - (ry - py) * (sx - rx)) / ((qx - px) * (sy - ry) - (qy - py) * (sx - rx))
        return floatArrayOf(px + share * (qx - px), py + share * (qy - py))
    }

    private class Candidate(val from: Int, val to: Int, val strength: Float)

    /** The clearest straight lines along one side, strongest first. */
    private fun lines(side: Side): List<Line> {
        val tones = Array(ROWS) { row -> tones(side, FIRST + (LAST - FIRST) * row / (ROWS - 1)) }
        val exact = Array(ROWS) { row -> changes(tones[row]) }
        val count = exact[0].size
        // A real card is never perfectly straight, and strong changes shouldn't count more than clear ones.
        val steps = Array(ROWS) { row ->
            val here = exact[row]
            FloatArray(count) { k -> (maxOf(here[maxOf(k - 1, 0)], here[k], here[minOf(k + 1, count - 1)]) / FULL_CHANGE).coerceAtMost(1f) }
        }
        val candidates = ArrayList<Candidate>()
        for (from in 0 until count step 2) for (to in 0 until count step 2) {
            if (abs(from - to) * STEP > MOST_SLANT) continue
            val strength = strength(steps, from, to)
            if (strength >= WEAKEST_LINE) candidates += Candidate(from, to, strength)
        }
        candidates.sortByDescending { it.strength }
        val found = ArrayList<Line>()
        val tried = ArrayList<Candidate>()
        for (candidate in candidates) {
            if (found.size == MOST_LINES || tried.size == MOST_TRIES) break
            // Something slightly beside a line that was already found is the same line.
            val from = candidate.from * STEP - REACH
            val to = candidate.to * STEP - REACH
            if (found.any { abs(it.from - from) < 1f && abs(it.to - to) < 1f }) continue
            if (tried.any { abs(it.from - candidate.from) < APART && abs(it.to - candidate.to) < APART }) continue
            tried += candidate
            val line = refined(candidate, exact, tones)
            if (line.strength < WEAKEST_LINE || found.any { abs(it.from - line.from) < 0.3f && abs(it.to - line.to) < 0.3f }) continue
            found += line
        }
        // One that crosses a much clearer line, or starts out from it, is only a poor version of that.
        return found.filterNot { line ->
            found.any { clear ->
                val from = clear.from - line.from
                val to = clear.to - line.to
                clear.strength > 1.25f * line.strength && (from * to <= 0 || minOf(abs(from), abs(to)) < 0.5f)
            }
        }
    }

    /** How clear a line is that runs from one step to another one at the far end of the side. */
    private fun strength(steps: Array<FloatArray>, from: Int, to: Int): Float {
        var sum = 0f
        for (row in 0 until ROWS) sum += steps[row][(from + (to - from) * row / (ROWS - 1f) + 0.5f).toInt()]
        return sum / ROWS
    }

    /** The exact line close to a rough one, through the places where the color really changes most. */
    private fun refined(rough: Candidate, exact: Array<FloatArray>, tones: Array<FloatArray>): Line {
        val last = exact[0].size - 1
        var best = rough
        var most = 0f
        for (from in maxOf(rough.from - NEARBY, 0)..minOf(rough.from + NEARBY, last)) {
            for (to in maxOf(rough.to - NEARBY, 0)..minOf(rough.to + NEARBY, last)) {
                val strength = strength(exact, from, to)
                if (strength > most) {
                    most = strength
                    best = Candidate(from, to, strength)
                }
            }
        }
        val places = FloatArray(ROWS)
        val weights = FloatArray(ROWS)
        for (row in 0 until ROWS) {
            val here = exact[row]
            val around = (best.from + (best.to - best.from) * row / (ROWS - 1f) + 0.5f).toInt()
            val nearby = maxOf(around - NEARBY, 1)..minOf(around + NEARBY, last - 1)
            // A thin line, like the gap between two cards, has two edges. Stay with the closer one.
            val clear = 0.7f * (nearby.maxOfOrNull { here[it] } ?: continue)
            val top = nearby.filter { here[it] >= clear && here[it] >= here[it - 1] && here[it] >= here[it + 1] }
                .minByOrNull { abs(it - around) } ?: nearby.maxBy { here[it] }
            // The peak of a parabola through three values lies between two steps.
            val bend = here[top - 1] - 2 * here[top] + here[top + 1]
            val shift = if (bend < 0) ((here[top - 1] - here[top + 1]) / (2 * bend)).coerceIn(-0.5f, 0.5f) else 0f
            places[row] = (top + shift) * STEP - REACH
            weights[row] = here[top].coerceAtMost(FULL_CHANGE)
        }
        var from = best.from * STEP - REACH
        var to = best.to * STEP - REACH
        repeat(4) {
            var n = 0f
            var sumT = 0f
            var sumTT = 0f
            var sumP = 0f
            var sumTP = 0f
            for (row in 0 until ROWS) {
                val t = row / (ROWS - 1f)
                val off = (places[row] - from - (to - from) * t) / 0.15f
                val w = weights[row] / (1 + off * off)
                n += w
                sumT += w * t
                sumTT += w * t * t
                sumP += w * places[row]
                sumTP += w * t * places[row]
            }
            val spread = n * sumTT - sumT * sumT
            if (spread < 1e-3f) return Line(from, to, 0f, FloatArray(3))
            val slope = (n * sumTP - sumT * sumP) / spread
            from = (sumP - slope * sumT) / n
            to = from + slope
        }
        // Only places on the line count. One that runs a little askew, or slants from one edge to another, has few.
        val strength = (0 until ROWS).sumOf { row ->
            val off = (places[row] - from - (to - from) * row / (ROWS - 1f)) / 0.15f
            (weights[row] / FULL_CHANGE / (1 + off * off)).toDouble()
        }.toFloat() / ROWS
        val border = FloatArray(3) { part ->
            FloatArray(ROWS) { row ->
                val inside = ((from + (to - from) * row / (ROWS - 1f) - 1f + REACH) / STEP).toInt().coerceIn(0, last)
                tones[row][3 * (inside + AROUND) + part]
            }.sorted()[ROWS / 2]
        }
        return Line(from, to, strength, border)
    }

    /**
     * How suddenly the color changes at each distance from the outline, from [REACH] inside to [REACH]
     * outside. The edge of a shadow counts less: it is soft, and the table only gets darker there.
     */
    private fun changes(tones: FloatArray): FloatArray {
        val count = tones.size / 3 - 2 * AROUND
        fun apart(k: Int, near: Int, far: Int): Float {
            var sum = 0f
            for (part in 0 until 3) {
                var difference = 0f
                for (j in near..far) difference += tones[3 * (k + AROUND + j) + part] - tones[3 * (k + AROUND - j) + part]
                difference /= far - near + 1
                sum += (if (part == 0) 1f else COLOR_WEIGHT) * difference * difference
            }
            return sqrt(sum)
        }
        return FloatArray(count) { k ->
            val change = apart(k, 1, 3)
            if (!onlyDarker(tones, 3 * k, 3 * (k + 2 * AROUND))) return@FloatArray change
            val sudden = apart(k, 1, 1) / maxOf(apart(k, AROUND, AROUND), 1f)
            minOf(change, FULL_CHANGE) * ((sudden - 0.2f) / 0.3f).coerceIn(0f, 1f)
        }
    }

    /** Whether the color at [inside] could be the one at [outside] in a shadow. */
    private fun onlyDarker(tones: FloatArray, inside: Int, outside: Int): Boolean {
        val dark = maxOf(tones[inside], 1f)
        val bright = maxOf(tones[outside], 1f)
        if (dark > 0.95f * bright) return false
        return (1..2).all { abs((tones[inside + it] - 128) / dark - (tones[outside + it] - 128) / bright) < 0.08f }
    }

    /** The colors on the way across a side, from inside to outside. Each is an average over a millimeter along the side. */
    private fun tones(side: Side, along: Float): FloatArray {
        val count = (2 * REACH / STEP).toInt() + 1 + 2 * AROUND
        val tones = FloatArray(3 * count)
        for (i in 0 until count) {
            val out = ((i - AROUND) * STEP - REACH) * unit
            for (beside in -1..1) {
                val shift = beside * 0.4f * unit
                val x: Float
                val y: Float
                when (side) {
                    Side.TOP -> { x = outline.left + along * width + shift; y = outline.top - out }
                    Side.BOTTOM -> { x = outline.left + along * width + shift; y = outline.bottom + out }
                    Side.LEFT -> { x = outline.left - out; y = outline.top + along * height + shift }
                    Side.RIGHT -> { x = outline.right + out; y = outline.top + along * height + shift }
                }
                tones[3 * i] += picture.light(x, y) / 3
                tones[3 * i + 1] += picture.blue(x, y) / 3
                tones[3 * i + 2] += picture.red(x, y) / 3
            }
        }
        return tones
    }

    private companion object {
        const val REACH = 6f         // how far from the outline an edge may be, in millimeters
        const val STEP = 0.125f
        const val AROUND = 6         // steps on both sides; a sharp edge is over long before
        const val ROWS = 48          // places along a side
        const val FIRST = 0.1f       // corners are round, so the ends of a side are left out
        const val LAST = 0.9f
        const val MOST_SLANT = 5f    // millimeters from end to end
        const val MOST_LINES = 8
        const val MOST_TRIES = 40
        const val APART = 5          // steps between two tries
        const val COLOR_WEIGHT = 2f
        const val FULL_CHANGE = 40f  // stronger changes don't count more, or artwork would win
        const val WEAKEST_LINE = 0.3f
        const val NEARBY = 4         // steps from a rough line to the exact one
        const val USUAL_ERROR = 0.01f // in the proportions, from measuring and from not looking straight down
        const val WORST_FIT = 0.6f
    }
}

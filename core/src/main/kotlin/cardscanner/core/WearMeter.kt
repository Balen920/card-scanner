package cardscanner.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Measures how far the color of a card's border has receded from its edge, all the way round.
 * White cardboard shows where it has, and on a white table that looks like a notch in the edge.
 */
object WearMeter {
    /** Null when too little of the edge can be judged: no plain border, a table that looks like it, or a soft picture. */
    fun measure(picture: Picture, frame: CardFrame): Wear? = Rim(picture, frame).wear()
}

private class Rim(private val picture: Picture, private val frame: CardFrame) {

    /** A side of the card or the round corner after it, as a range of places. */
    private class Part(val places: IntRange, val corner: Boolean)

    // Places on the ideal outline, a quarter of a millimeter apart, clockwise. (inX, inY) points into the card.
    private val x: FloatArray
    private val y: FloatArray
    private val inX: FloatArray
    private val inY: FloatArray
    private val parts: List<Part>
    private val count: Int

    init {
        val points = ArrayList<FloatArray>()
        val parts = ArrayList<Part>()
        val w = CardFrame.WIDTH
        val h = CardFrame.HEIGHT
        fun side(fromX: Float, fromY: Float, toX: Float, toY: Float, inX: Float, inY: Float) {
            val n = ((abs(toX - fromX) + abs(toY - fromY)) / SPACING).roundToInt()
            val first = points.size
            for (i in 0 until n) {
                val t = (i + 0.5f) / n
                points += floatArrayOf(fromX + (toX - fromX) * t, fromY + (toY - fromY) * t, inX, inY)
            }
            parts += Part(first until points.size, false)
        }
        fun corner(cx: Float, cy: Float, start: Double) {
            val n = (PI / 2 * CORNER / SPACING).roundToInt()
            val first = points.size
            for (i in 0 until n) {
                val angle = start + (i + 0.5) / n * PI / 2
                val outX = cos(angle).toFloat()
                val outY = sin(angle).toFloat()
                points += floatArrayOf(cx + CORNER * outX, cy + CORNER * outY, -outX, -outY)
            }
            parts += Part(first until points.size, true)
        }
        side(CORNER, 0f, w - CORNER, 0f, 0f, 1f)
        corner(w - CORNER, CORNER, -PI / 2)
        side(w, CORNER, w, h - CORNER, -1f, 0f)
        corner(w - CORNER, h - CORNER, 0.0)
        side(w - CORNER, h, CORNER, h, 0f, -1f)
        corner(CORNER, h - CORNER, PI / 2)
        side(0f, h - CORNER, 0f, CORNER, 1f, 0f)
        corner(CORNER, CORNER, PI)
        this.parts = parts
        count = points.size
        x = FloatArray(count) { points[it][0] }
        y = FloatArray(count) { points[it][1] }
        inX = FloatArray(count) { points[it][2] }
        inY = FloatArray(count) { points[it][3] }
    }

    /** The colors on the way into the card at each place, from [OUTSIDE] on in steps of [STEP]. */
    private val tones = FloatArray(count * DEPTHS * 3).also { tones ->
        var i = 0
        for (place in 0 until count) for (step in 0 until DEPTHS) {
            val depth = OUTSIDE + step * STEP
            val across = x[place] + inX[place] * depth
            val down = y[place] + inY[place] * depth
            val px = frame.x(across, down)
            val py = frame.y(across, down)
            tones[i++] = picture.light(px, py)
            tones[i++] = picture.blue(px, py)
            tones[i++] = picture.red(px, py)
        }
    }

    private val borderHere = typical(0.7f, 1.4f)
    private val border = smooth(borderHere, 5f)
    private val table = smooth(typical(-1.25f, -0.6f), 2.5f)

    /** How far in from the ideal outline the border begins, in millimeters; NaN where that can't be told. */
    private val begins = FloatArray(count) { Float.NaN }

    fun wear(): Wear? {
        if (!locateBorder()) return null
        val receded = receded()
        val seen = receded.count { !it.isNaN() }
        if (seen < MUST_SEE * count) return null
        return judge(receded)
    }

    // --- Where the border begins ------------------------------------------------------------------

    private fun locateBorder(): Boolean {
        val softness = ArrayList<Float>(count)
        for (place in 0 until count) {
            val contrast = apart(border, 3 * place, table, 3 * place)
            if (contrast < LEAST_CONTRAST) continue
            if (apart(borderHere, 3 * place, border, 3 * place) > UNEVEN) {
                if (cardboard(place)) begins[place] = DEEPEST
                continue
            }
            // From inside the border outward, to the first place that isn't border anymore.
            fun unlike(step: Int) = apart(tones, 3 * (place * DEPTHS + step), border, 3 * place) / contrast
            fun reaches(goal: Float): Float {
                var before = 0f
                for (step in INNERMOST downTo 0) {
                    val now = unlike(step)
                    if (now >= goal) return depth(step, before, now, goal)
                    before = now
                }
                return Float.NaN
            }
            val rough = reaches(0.5f)
            if (rough.isNaN()) continue
            // Bare cardboard can stand out much more than the table does. Half of that is where it begins.
            val first = ((rough - OUTSIDE) / STEP).toInt()
            val most = (maxOf(first - 5, 0)..first).maxOf(::unlike)
            begins[place] = if (most > 1.3f) reaches(most / 2) else rough
            softness += reaches(0.35f) - reaches(0.65f).let { if (it.isNaN()) OUTSIDE else it }
        }
        if (softness.size < MUST_SEE * count) return false
        softness.sort()
        return softness[softness.size / 2] <= SOFTEST && sameBorderAllAround()
    }

    /** Whether there is only cardboard left where the border should be. */
    private fun cardboard(place: Int): Boolean {
        val light = borderHere[3 * place]
        val colorless = abs(borderHere[3 * place + 1] - 128) < 16 && abs(borderHere[3 * place + 2] - 128) < 16
        return colorless && light > 140 && light > border[3 * place] + 20
    }

    /** The exact depth between two steps at which the color is [goal] of the way to that of the table. */
    private fun depth(step: Int, before: Float, now: Float, goal: Float): Float {
        val share = if (now > before) ((now - goal) / (now - before)).coerceIn(0f, 1f) else 0f
        return OUTSIDE + (step + share) * STEP
    }

    /** Otherwise one of the sides isn't the edge of the card, or the artwork goes up to the edge. */
    private fun sameBorderAllAround(): Boolean {
        val sides = parts.filterNot { it.corner }.map { part ->
            FloatArray(3) { channel -> median(part.places.map { border[3 * it + channel] }) }
        }
        return sides.all { one -> sides.all { other -> hueApart(one, other) < OTHER_BORDER } }
    }

    // --- How far it has receded ---------------------------------------------------------------------

    /** Compared with where the border began on the fresh card, which its outermost parts still show. */
    private fun receded(): FloatArray {
        val receded = FloatArray(count) { Float.NaN }
        val sides = parts.filterNot { it.corner }
        val edges = sides.map(::edge)
        for ((side, edge) in sides.zip(edges)) {
            if (edge == null) continue
            for (place in side.places) receded[place] = begins[place] - edge.at(along(side, place))
        }
        // A corner is as round as the least worn ones are.
        val corners = parts.filter { it.corner }
        fun turn(corner: Part, place: Int) = (place - corner.places.first + 0.5) / corner.places.count() * PI / 2
        fun shift(i: Int, turn: Double): Float? {
            val before = edges[i] ?: return null
            val after = edges[(i + 1) % 4] ?: return null
            return before.at(1f) * cos(turn).toFloat() + after.at(-1f) * sin(turn).toFloat()
        }
        val rounder = corners.mapIndexedNotNull { i, corner ->
            corner.places.mapNotNull { place ->
                val turn = turn(corner, place)
                val effect = (cos(turn) + sin(turn) - 1).toFloat()
                if (effect < 0.2f || begins[place].isNaN()) null else shift(i, turn)?.let { (begins[place] - it) / effect }
            }.sorted().let { if (it.size < 6) null else it[it.size / 4] }
        }.sorted().let { if (it.isEmpty()) 0f else it[(it.size - 1) / 2].coerceIn(-0.8f, 0.5f) }
        for ((i, corner) in corners.withIndex()) for (place in corner.places) {
            val turn = turn(corner, place)
            receded[place] = begins[place] - (shift(i, turn) ?: continue) - rounder * (cos(turn) + sin(turn) - 1).toFloat()
        }
        return receded
    }

    private fun along(side: Part, place: Int) = 2f * (place - side.places.first) / (side.places.count() - 1) - 1

    /** A side of the card as it was: nearly straight, but cards bend. */
    private class Edge(private val a: Float, private val b: Float, private val c: Float) {
        fun at(t: Float) = a + b * t + c * t * t
    }

    /** The curve through the outermost parts of a side, since wear only ever takes something away. Null when it is too ragged. */
    private fun edge(side: Part): Edge? {
        val known = side.places.filter { !begins[it].isNaN() }
        if (known.size < 0.6f * side.places.count()) return null
        var edge = Edge(median(known.map { begins[it] }), 0f, 0f)
        var noise = 0f
        repeat(12) { round ->
            val gentle = round < 6
            val sums = DoubleArray(8)
            for (place in known) {
                val t = along(side, place).toDouble()
                val off = begins[place] - edge.at(t.toFloat())
                val weight = if (gentle) (if (off > 0) 0.05 else 1.0) / (1 + (off / 0.2) * (off / 0.2)) else if (off < maxOf(0.05f, 2 * noise) && off > -0.3f) 1.0 else 0.0
                var power = weight
                for (k in 0..4) { sums[k] += power; if (k < 3) sums[5 + k] += power * begins[place]; power *= t }
            }
            edge = solve(sums) ?: return null
            val off = known.map { abs(begins[it] - edge.at(along(side, it))) }
            noise = (1.5f * median(off)).coerceAtMost(0.06f)
        }
        return edge.takeIf { median(known.map { abs(begins[it] - edge.at(along(side, it))) }) < RAGGED }
    }

    /** The best a + b t + c t² for sums of w, wt, wt², wt³, wt⁴ and wy, wty, wt²y. */
    private fun solve(s: DoubleArray): Edge? {
        fun determinant(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double, g: Double, h: Double, i: Double) =
            a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        val whole = determinant(s[0], s[1], s[2], s[1], s[2], s[3], s[2], s[3], s[4])
        if (abs(whole) < 1e-3) return null
        return Edge(
            (determinant(s[5], s[1], s[2], s[6], s[2], s[3], s[7], s[3], s[4]) / whole).toFloat(),
            (determinant(s[0], s[5], s[2], s[1], s[6], s[3], s[2], s[7], s[4]) / whole).toFloat(),
            (determinant(s[0], s[1], s[5], s[1], s[2], s[6], s[2], s[3], s[7]) / whole).toFloat(),
        )
    }

    // --- What that means ----------------------------------------------------------------------------

    private fun judge(receded: FloatArray): Wear {
        val worn = BooleanArray(count)
        for (part in parts) for (place in part.places) worn[place] = receded[place] > if (part.corner) WORN_CORNER else WORN_SIDE
        // A single place is more likely noise.
        val sure = BooleanArray(count) { worn[it] && (worn[(it + 1) % count] || worn[(it + count - 1) % count]) }
        for (run in runs(sure, UNSURE)) if (isBent(run, receded)) for (place in run) sure[place] = false

        val deep = BooleanArray(count)
        val spots = ArrayList<Float>()
        for (run in runs(sure, UNSURE)) {
            if (run.none { receded[it] > Wear.EDGE }) continue
            spots += run.sumOf { place -> receded[place].let { if (it.isNaN()) 0.0 else it.toDouble() } }.toFloat() * SPACING
            for (place in run) deep[place] = true
        }
        // A deeper spot belongs to the stretch it is in, but isn't one by itself.
        val gap = (Wear.GAP / SPACING).roundToInt()
        val stretches = runs(sure, gap).filter { run -> run.any { sure[it] && !deep[it] } }
        return Wear(stretches.map { it.size * SPACING }, spots)
    }

    /**
     * A corner that doesn't lie flat seems to be cut off, too. But then the edge turns away gently,
     * and there is no white cardboard in the gap, only table.
     */
    private fun isBent(run: List<Int>, receded: FloatArray): Boolean {
        val whole = (-4..run.size + 3).map { receded[(run.first() + it + count) % count] }
        if ((4 until whole.size).any { !(abs(whole[it] - whole[it - 4]) < ABRUPT) }) return false // or unknown
        return run.count(::whiterThanTable) < 0.3f * run.size
    }

    /** Whether something brighter than the table lies between the border and the ideal outline. */
    private fun whiterThanTable(place: Int): Boolean {
        val last = ((begins[place] - OUTSIDE) / STEP).toInt().coerceIn(0, DEPTHS - 1)
        val first = (-OUTSIDE / STEP).toInt()
        return (first..last).any { step ->
            val at = 3 * (place * DEPTHS + step)
            tones[at] > table[3 * place] + 15 && abs(tones[at + 1] - 128) < 16 && abs(tones[at + 2] - 128) < 16
        }
    }

    /** Places in a row, all the way round; gaps of up to [gap] places belong to them. */
    private fun runs(marked: BooleanArray, gap: Int): List<List<Int>> {
        // Start right after the longest gap, so that nothing is cut in two.
        val first = marked.indices.firstOrNull { marked[it] && (1..gap + 1).none { back -> marked[(it - back + count) % count] } }
            ?: return if (marked.any { it }) listOf(marked.indices.toList()) else emptyList()
        val runs = ArrayList<List<Int>>()
        var start = first
        var last = first
        for (i in first + 1..first + count) {
            val on = i < first + count && marked[i % count]
            if (on && i - last <= gap + 1) { last = i; continue }
            if (on) {
                runs += (start..last).map { it % count }
                start = i
                last = i
            }
        }
        runs += (start..last).map { it % count }
        return runs
    }

    // --- Colors -------------------------------------------------------------------------------------

    /** The middle color between two depths, at every place. */
    private fun typical(from: Float, to: Float): FloatArray {
        val steps = ((from - OUTSIDE) / STEP).roundToInt()..((to - OUTSIDE) / STEP).roundToInt()
        val values = FloatArray(steps.count())
        return FloatArray(3 * count) { i ->
            for ((k, step) in steps.withIndex()) values[k] = tones[3 * (i / 3 * DEPTHS + step) + i % 3]
            values.sort()
            values[values.size / 2]
        }
    }

    /** The middle color of the places up to [reach] millimeters away. */
    private fun smooth(colors: FloatArray, reach: Float): FloatArray {
        val out = FloatArray(colors.size)
        val steps = (reach / SPACING / STRIDE).roundToInt()
        val values = FloatArray(2 * steps + 1)
        for (block in 0 until count step STRIDE) for (channel in 0 until 3) {
            for (k in values.indices) values[k] = colors[3 * ((block + (k - steps) * STRIDE + count) % count) + channel]
            values.sort()
            for (place in block until minOf(block + STRIDE, count)) out[3 * place + channel] = values[steps]
        }
        return out
    }

    private fun apart(one: FloatArray, i: Int, other: FloatArray, j: Int): Float {
        val light = one[i] - other[j]
        val blue = one[i + 1] - other[j + 1]
        val red = one[i + 2] - other[j + 2]
        return sqrt(light * light + 2 * (blue * blue + red * red))
    }

    /** Like [apart], but light may fall unevenly. */
    private fun hueApart(one: FloatArray, other: FloatArray): Float {
        val light = 0.4f * (one[0] - other[0])
        val blue = one[1] - other[1]
        val red = one[2] - other[2]
        return sqrt(light * light + 2 * (blue * blue + red * red))
    }

    private fun median(values: List<Float>): Float = values.sorted()[values.size / 2]

    private companion object {
        const val SPACING = 0.25f      // millimeters between two places
        const val CORNER = 3f          // radius of a card's corners
        const val OUTSIDE = -1.3f      // the first depth that is looked at
        const val STEP = 1 / 16f
        const val DEPTHS = 46
        const val INNERMOST = 42       // about 1.3 mm in: border on every card that has one
        const val DEEPEST = 1.5f       // what counts for a spot that goes even further in
        const val UNSURE = 2           // places that may be missing within one spot
        const val STRIDE = 4

        const val LEAST_CONTRAST = 24f // between border and table
        const val UNEVEN = 24f
        const val OTHER_BORDER = 40f
        const val SOFTEST = 0.2f       // millimeters, for the middle part of the way from border to table
        const val MUST_SEE = 0.6f      // of the whole edge
        const val RAGGED = 0.12f

        const val ABRUPT = 0.17f       // change of depth within a millimeter
        const val WORN_SIDE = 0.14f
        const val WORN_CORNER = 0.2f
    }
}

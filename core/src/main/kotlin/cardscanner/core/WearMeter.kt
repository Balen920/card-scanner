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

    private val borderHere = typical(0.7f, 1.0f)
    private val border = smooth(borderHere, 5f)
    private val table = smooth(typical(-1.25f, -0.6f), 2.5f)

    /** The color most of the border has on this side of the card, for each place. */
    private val usual = FloatArray(3 * count).also { usual ->
        for ((i, part) in parts.withIndex()) {
            // A corner belongs half to the side before it and half to the one after.
            val middle = part.places.first + part.places.count() / 2
            for (place in part.places) {
                val side = if (!part.corner) part else parts[if (place < middle) i - 1 else (i + 1) % parts.size]
                val isSameSide = place > part.places.first && (!part.corner || place != middle)
                for (channel in 0 until 3) {
                    usual[3 * place + channel] =
                        if (isSameSide) usual[3 * place - 3 + channel] else median(side.places.map { borderHere[3 * it + channel] })
                }
            }
        }
    }

    /** How far in from the ideal outline the border begins, in millimeters; NaN where that can't be told. */
    private val begins = FloatArray(count) { Float.NaN }

    /** How wide the strip of bare cardboard is that can be seen along the edge, if any. */
    private val strips = FloatArray(count)

    fun wear(): Wear? {
        if (!locateBorder()) return null
        val receded = receded()
        val seen = receded.count { !it.isNaN() }
        if (seen < MUST_SEE * count) return null
        return judge(receded)
    }

    /** How bright white is in this picture. Bare cardboard along the edge may be the only white there is. */
    private val white: Float by lazy {
        fun bright(share: Float, light: FloatArray) = light.apply { sort() }[(light.size * share).toInt()]
        maxOf(
            bright(0.95f, FloatArray(40 * 40) { picture.light((it % 40 + 0.5f) / 40 * picture.width, (it / 40 + 0.5f) / 40 * picture.height) }),
            bright(0.99f, FloatArray(count * DEPTHS / 7) { tones[3 * 7 * it] }),
        )
    }

    // --- Where the border begins ------------------------------------------------------------------

    private fun locateBorder(): Boolean {
        val softness = ArrayList<Float>(count)
        val strange = BooleanArray(count)
        for (place in 0 until count) {
            val contrast = apart(border, 3 * place, table, 3 * place)
            if (contrast < LEAST_CONTRAST) continue
            if (apart(borderHere, 3 * place, border, 3 * place) > UNEVEN || hueApart(usual, 3 * place, border, 3 * place) > OTHER_BORDER) {
                strange[place] = true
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
        return softness[softness.size / 2] <= SOFTEST && explain(strange) && leaveOutOtherSides()
    }

    /** Finds out what is there in place of the border. False when there is too much of it, because then that is artwork or a hand. */
    private fun explain(strange: BooleanArray): Boolean {
        val cardboard = BooleanArray(count) { strange[it] && isCardboard(it) }
        for (run in runs(cardboard, 0)) {
            // Bare cardboard begins and ends sharply. Glare comes and goes.
            val sharp = listOf(run.first() - 3, run.last() + 3).map { (it + count) % count }
                .all { cardboard[it] || whiteness(borderHere, it, it) < 0.25f }
            if (sharp) for (place in run) begins[place] = DEEPEST
        }
        return runs(strange, 0).count { run -> run.size > 1 && run.all { begins[it].isNaN() } } <= MOST_OTHERS
    }

    /** Whether there is only cardboard left where the border should be. */
    private fun isCardboard(place: Int): Boolean = whiteness(borderHere, place, place) > 0.5f && colorless(borderHere, place, place)

    /** How bright a color is, from 0 for the border at that [place] to 1 for white. */
    private fun whiteness(colors: FloatArray, i: Int, place: Int): Float =
        (colors[3 * i] - usual[3 * place]) / maxOf(white - usual[3 * place], 1f)

    /** Without a color of its own. In small spots, some of the border's color is mixed in. */
    private fun colorless(colors: FloatArray, i: Int, place: Int): Boolean {
        fun color(from: FloatArray, at: Int) = maxOf(abs(from[at + 1] - 128), abs(from[at + 2] - 128))
        return color(colors, 3 * i) < maxOf(18f, color(usual, 3 * place) / 2)
    }

    /** The exact depth between two steps at which the color is [goal] of the way to that of the table. */
    private fun depth(step: Int, before: Float, now: Float, goal: Float): Float {
        val share = if (now > before) ((now - goal) / (now - before)).coerceIn(0f, 1f) else 0f
        return OUTSIDE + (step + share) * STEP
    }

    /**
     * Keeps only sides with a plain border of the same color as the others. Where it looks different,
     * the frame may have caught another line or a shadow; where it changes along the side, that is
     * artwork. False when fewer than three sides are left.
     */
    private fun leaveOutOtherSides(): Boolean {
        val sides = parts.filterNot { it.corner }
        val colors = sides.map { side ->
            val color = FloatArray(3) { channel -> median(side.places.map { borderHere[3 * it + channel] }) }
            val plain = side.places.count { hueApart(color, 0, borderHere, 3 * it) < OTHER_BORDER }
            if (plain < PLAIN * side.places.count()) null else color
        }
        fun alike(one: FloatArray?, other: FloatArray?) = one != null && other != null && hueApart(one, 0, other, 0) < OTHER_BORDER
        val same = colors.map { one -> colors.map { alike(one, it) } }.maxBy { agree -> agree.count { it } }
        if (same.count { it } < 3) return false
        for ((side, kept) in sides.zip(same)) if (!kept) for (place in side.places) begins[place] = Float.NaN
        return true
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
        addStrips(receded)
        return receded
    }

    /** On a dark table, the bare cardboard itself can be seen. That also tells when an edge is worn evenly. */
    private fun addStrips(receded: FloatArray) {
        val seen = FloatArray(count, ::strip)
        val lined = parts.filterNot { it.corner }.map { side -> side.places.count { seen[it] > WORN_SIDE } > 0.7f * side.places.count() }
        // The rest of a pile below the card can look the same along one side or two, but never along opposite ones.
        val pile = List(4) { lined[it] && !lined[(it + 2) % 4] }
        for ((i, part) in parts.withIndex()) {
            if (pile[i / 2] || part.corner && pile[(i / 2 + 1) % 4]) continue
            for (place in part.places) {
                strips[place] = seen[place]
                if (seen[place] > 0 && !(receded[place] > seen[place])) receded[place] = seen[place]
            }
        }
    }

    /** How wide the strip of bare cardboard between table and border is. Zero where there is none or it can't be told. */
    private fun strip(place: Int): Float {
        val other = maxOf(table[3 * place], usual[3 * place])
        if (begins[place].isNaN() || white - other < LEAST_CONTRAST) return 0f
        fun shows(step: Int) = tones[3 * (place * DEPTHS + step)] > (other + white) / 2 && colorless(tones, place * DEPTHS + step, place)
        val first = ((begins[place] - OUTSIDE) / STEP).toInt().coerceAtMost(DEPTHS - 1)
        val inner = (first downTo maxOf(first - 3, 0)).firstOrNull(::shows) ?: return 0f
        val outer = (inner downTo 0).firstOrNull { !shows(it) } ?: return 0f // no strip, but something white next to the card
        return begins[place] - (OUTSIDE + (outer + 0.5f) * STEP)
    }

    private fun along(side: Part, place: Int) = 2f * (place - side.places.first) / (side.places.count() - 1) - 1

    /** A side of the card as it was: nearly straight, but cards bend. */
    private class Edge(private val a: Float, private val b: Float, private val c: Float) {
        fun at(t: Float) = a + b * t + c * t * t
    }

    /** The curve through the outermost parts of a side, since wear only ever takes something away. Null when it is too ragged. */
    private fun edge(side: Part): Edge? {
        val known = side.places.filter { !begins[it].isNaN() }
        if (known.size < MUST_SEE_OF_SIDE * side.places.count()) return null
        var edge = Edge(median(known.map { begins[it] }), 0f, 0f)
        var noise = 0f
        repeat(12) { round ->
            val gentle = round < 6
            val sums = DoubleArray(8)
            for (place in known) {
                val t = along(side, place).toDouble()
                val off = begins[place] - edge.at(t.toFloat())
                val weight = when {
                    gentle -> (if (off > 0) 0.05 else 1.0) / (1 + (off / 0.2) * (off / 0.2))
                    off < maxOf(0.05f, 2 * noise) && off > -0.3f -> 1.0
                    else -> 0.0
                }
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

    private fun judge(receded: FloatArray): Wear? {
        val limit = FloatArray(count)
        for (part in parts) for (place in part.places) limit[place] = if (part.corner) WORN_CORNER else WORN_SIDE
        val short = BooleanArray(count) { receded[it] > limit[it] }
        val bare = BooleanArray(count) { short[it] && showsCardboard(it) }
        val depth = FloatArray(count) { if (bare[it]) receded[it] else 0f }
        var covered = 0
        for (run in runs(short, UNSURE)) {
            val whole = run.filter { place -> around(place, 1).none { bare[it] } }
            when {
                // The card doesn't lie flat there. Nothing is missing unless something white shows that isn't the table.
                isGentle(run, receded) -> if (run.count(::whiterThanTable) < 0.3f * run.size) for (place in run) bare[place] = false
                run.none { bare[it] } -> covered += run.size
                // Nicks in an edge that doesn't lie flat.
                whole.isNotEmpty() && 2 * whole.size >= run.size && isGentle(whole, receded) ->
                    for (place in run) if (bare[place]) depth[place] -= bend(place, whole, receded)
            }
        }
        // Something is lying over the edge, so there is no telling what is below it.
        if (covered > MOST_COVERED * count) return null

        // Glare hides the border. Where it ends, it looks like wear.
        for (place in 0 until count) {
            if (!begins[place].isNaN() || around(place, UNSURE).any { begins[it] == DEEPEST }) continue
            for (near in around(place, NEXT_TO_GLARE)) bare[near] = false
        }

        for (place in 0 until count) if (!bare[place]) depth[place] = 0f
        // A single place is more likely noise.
        val worn = BooleanArray(count) { place -> depth[place] > limit[place] && around(place, 1).any { it != place && depth[it] > limit[it] } }
        val deep = BooleanArray(count)
        val spots = ArrayList<Float>()
        for (run in runs(worn, UNSURE)) {
            if (run.none { depth[it] > Wear.EDGE }) continue
            spots += run.sumOf { depth[it].toDouble() }.toFloat() * SPACING
            for (place in run) deep[place] = true
        }
        // A deeper spot belongs to the stretch it is in, but isn't one by itself.
        val gap = (Wear.GAP / SPACING).roundToInt()
        val stretches = runs(worn, gap).filter { run -> run.any { worn[it] && !deep[it] } }
        return Wear(stretches.map { it.size * SPACING }, spots)
    }

    private fun around(place: Int, reach: Int) = (-reach..reach).map { (place + it + count) % count }

    /** How far off the edge itself is at a nick, going by the [whole] places on either side of it. */
    private fun bend(place: Int, whole: List<Int>, receded: FloatArray): Float {
        fun away(other: Int) = (other - place + count + count / 2) % count - count / 2
        val before = whole.filter { away(it) < 0 }
        val after = whole.filter { away(it) > 0 }
        // Two on each side, a millimeter apart, and the curve through them.
        val known = listOfNotNull(
            before.lastOrNull(), before.lastOrNull { away(it) <= away(before.last()) - 4 },
            after.firstOrNull(), after.firstOrNull { away(it) >= away(after.first()) + 4 },
        )
        if (before.isEmpty() || after.isEmpty()) return known.firstOrNull()?.let { receded[it] } ?: 0f
        return known.sumOf { one ->
            known.fold(receded[one].toDouble()) { value, other -> if (other == one) value else value * away(other) / (away(other) - away(one)) }
        }.toFloat()
    }

    /** Whether white cardboard lies bare between the border and the ideal outline, or could: on a white table that can't be told. */
    private fun showsCardboard(place: Int): Boolean = strips[place] > 0 ||
        !begins[place].isNaN() && gap(place).any { whiteness(tones, it, place) > 0.5f && colorless(tones, it, place) }

    private fun whiterThanTable(place: Int): Boolean =
        strips[place] > 0 || !begins[place].isNaN() && gap(place).any { tones[3 * it] > table[3 * place] + 15 && colorless(tones, it, place) }

    /** Where the colors between the ideal outline and the beginning of the border are. */
    private fun gap(place: Int): IntRange {
        val first = (-OUTSIDE / STEP).toInt()
        val last = ((begins[place] - OUTSIDE) / STEP).toInt().coerceIn(first, DEPTHS - 1)
        return place * DEPTHS + first..place * DEPTHS + last
    }

    /** Whether the edge turns away and back without a sudden step. Worn edges are ragged. */
    private fun isGentle(places: List<Int>, receded: FloatArray): Boolean {
        val whole = (4 downTo 1).map { (places.first() - it + count) % count } + places + (1..4).map { (places.last() + it) % count }
        return (4 until whole.size).all { i ->
            val steps = (whole[i] - whole[i - 4] + count) % count
            abs(receded[whole[i]] - receded[whole[i - 4]]) < ABRUPT * maxOf(steps / 4f, 1f) // false where unknown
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
    private fun hueApart(one: FloatArray, i: Int, other: FloatArray, j: Int): Float {
        val light = 0.4f * (one[i] - other[j])
        val blue = one[i + 1] - other[j + 1]
        val red = one[i + 2] - other[j + 2]
        return sqrt(light * light + 2 * (blue * blue + red * red))
    }

    private fun median(values: List<Float>): Float = values.sorted()[values.size / 2]

    private companion object {
        const val SPACING = 0.25f      // millimeters between two places
        const val CORNER = 3f          // radius of a card's corners
        const val OUTSIDE = -1.3f      // the first depth that is looked at
        const val STEP = 1 / 16f
        const val DEPTHS = 38
        const val INNERMOST = 37       // a millimeter in: border on every card that has one, and nothing printed on it
        const val DEEPEST = 1.3f       // what counts for a spot that goes even further in
        const val UNSURE = 2           // places that may be missing within one spot
        const val STRIDE = 4

        const val LEAST_CONTRAST = 24f // between border and table
        const val UNEVEN = 24f
        const val OTHER_BORDER = 40f
        const val PLAIN = 0.85f
        const val SOFTEST = 0.2f       // millimeters, for the middle part of the way from border to table
        const val MUST_SEE = 0.6f      // of the whole edge
        const val MUST_SEE_OF_SIDE = 0.75f
        const val RAGGED = 0.12f

        const val MOST_OTHERS = 5      // spots that are neither border nor wear
        const val MOST_COVERED = 0.06f // of the whole edge
        const val NEXT_TO_GLARE = 5    // places
        const val ABRUPT = 0.17f       // change of depth within a millimeter
        const val WORN_SIDE = 0.14f
        const val WORN_CORNER = 0.2f
    }
}

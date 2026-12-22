package cardscanner.core

import kotlin.math.abs

/** A part of a picture, in pixels. */
class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val height: Float get() = bottom - top
    val middle: Float get() = (top + bottom) / 2
}

/**
 * Magic cards since 2015 say themselves whether they are foil: between set code and language there
 * is a star on foils ("OTJ ★ EN") and a small dot on all others ("OTJ • EN").
 *
 * Text recognition often drops the mark or mistakes it for something else, so it is weighed here
 * instead: a star takes twice as much ink as a dot. The letters beside it are the scale. Blur
 * spreads ink but doesn't change its amount, so that also works on soft pictures.
 */
object FoilMark {

    /** Where the set code and the language stand in a line of text that has both. The mark is between them. */
    fun place(text: String): Pair<IntRange, IntRange>? {
        val found = SET_CODE.find(text)?.groups ?: return null
        return (found[1] ?: return null).range to (found[2] ?: found[3] ?: return null).range
    }

    /**
     * True for a star, false for a dot, null when it can't be told. [code] and [language] are where
     * the set code and the language stand.
     */
    fun read(picture: Picture, code: Box, language: Box): Boolean? {
        val ink = ink(picture, code, language) ?: return null
        return if (ink > 0.43f) true else if (ink < 0.4f) false else null
    }

    /**
     * How much ink the mark has, compared with a letter that fills its place. On real cards it is
     * 0.17 to 0.38 for a dot and at least 0.54 for a star. Null when there is no mark to see.
     */
    internal fun ink(picture: Picture, code: Box, language: Box): Float? {
        val roughly = (code.height + language.height) / 2
        val apart = language.left - code.right
        if (roughly < 8 || apart < 0.2f * roughly || apart > 3.5f * roughly || abs(code.middle - language.middle) > 0.6f * roughly) return null

        val gapThere = Box(code.right, minOf(code.top, language.top), language.left, maxOf(code.bottom, language.bottom))
        val ground = percentile(values(picture, gapThere), 0.5f)
        val inside = values(picture, code) + values(picture, language)
        val above = percentile(inside, 0.95f) - ground
        val below = percentile(inside, 0.05f) - ground
        val full = if (above > -below) above else below // light text on dark, or the other way round
        if (abs(full) < WEAKEST_INK) return null

        // Text recognition draws its boxes more or less generously, so the letters have to be measured.
        val first = fit(picture, code, ground, full)
        val second = fit(picture, language, ground, full)
        val size = (first.height + second.height) / 2
        val gap = second.left - first.right
        if (size < 8 || gap < 0.6f * size || gap > 3.2f * size) return null
        val letters = values(picture, first) + values(picture, second)
        val coverage = letters.sumOf { ((it - ground) / full).toDouble() }.toFloat() / letters.size
        if (coverage < 0.1f) return null
        val between = Box(
            first.right + 1, minOf(first.top, second.top) - 0.1f * size, second.left - 1, maxOf(first.bottom, second.bottom) + 0.1f * size,
        )

        // How much ink stands in each column between the two words.
        val start = between.left.toInt()
        val rows = between.top.toInt()..between.bottom.toInt()
        val columns = FloatArray(between.right.toInt() - start + 1) { i ->
            rows.sumOf { y -> ((picture.light((start + i).toFloat(), y.toFloat()) - ground) / full).toDouble() }.toFloat()
        }
        val center = (columns.size / 4 until columns.size - columns.size / 4).maxBy { near(columns, it) }
        val peak = near(columns, center)
        fun edge(step: Int): Int {
            var at = center
            var lowest = peak
            while (at + step in columns.indices && abs(at + step - center) < 0.7f * size) {
                val next = near(columns, at + step)
                if (next < 0.1f * peak || next > lowest + 0.15f * peak) break // it ends, or the next letter begins
                lowest = minOf(lowest, next)
                at += step
            }
            return at
        }
        val amount = (edge(-1)..edge(1)).sumOf { columns[it].toDouble() }.toFloat() / (size * size)
        return (amount / coverage).takeIf { it >= 0.1f }
    }

    /** [box], shrunk or grown until it just holds its capital letters. */
    private fun fit(picture: Picture, box: Box, ground: Float, full: Float): Box {
        fun ink(x: Int, y: Int) = ((picture.light(x.toFloat(), y.toFloat()) - ground) / full).coerceAtLeast(0f)
        val reach = (0.3f * box.height).toInt()
        val down = box.top.toInt() - reach..box.bottom.toInt() + reach
        val across = box.left.toInt()..box.right.toInt()
        val rows = down.map { y -> across.sumOf { ink(it, y).toDouble() }.toFloat() }
        val top = end(rows, rows.size / 2, -1, gap = 0)
        val bottom = end(rows, rows.size / 2, 1, gap = 0)

        val wide = across.first - reach..across.last + reach
        val columns = wide.map { x -> (top..bottom).sumOf { ink(x, down.first + it).toDouble() }.toFloat() }
        val gap = (bottom - top) / 5 // letters are never further apart than this
        val left = end(columns, 2 * reach, -1, gap)
        val right = end(columns, columns.size - 1 - 2 * reach, 1, gap)
        return Box((wide.first + left).toFloat(), (down.first + top).toFloat(), (wide.first + right).toFloat(), (down.first + bottom).toFloat())
    }

    /** How far the ink goes on [from] there in one direction, across gaps of up to [gap]. */
    private fun end(ink: List<Float>, from: Int, step: Int, gap: Int): Int {
        val most = ink.max()
        var last = from
        var at = from
        while (at in ink.indices && abs(at - last) <= gap + 1) {
            if (ink[at] > 0.12f * most) last = at
            at += step
        }
        while (last != from && ink[last] < 0.25f * most) last -= step // that was only blur
        return last
    }

    private fun near(columns: FloatArray, at: Int): Float =
        (columns[maxOf(at - 1, 0)] + 2 * columns[at] + columns[minOf(at + 1, columns.size - 1)]) / 4

    private fun values(picture: Picture, box: Box): FloatArray {
        val across = box.left.toInt()..box.right.toInt()
        val down = box.top.toInt()..box.bottom.toInt()
        val width = across.count()
        return FloatArray(width * down.count()) {
            picture.light((across.first + it % width).toFloat(), (down.first + it / width).toFloat())
        }
    }

    private fun percentile(values: FloatArray, share: Float): Float = values.sortedArray()[((values.size - 1) * share).toInt()]

    private const val WEAKEST_INK = 25f
}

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
        return if (ink > 0.45f) true else if (ink < 0.41f) false else null
    }

    /**
     * How much ink the mark has, compared with a letter that fills its place. On real cards it is
     * 0.2 to 0.37 for a dot and at least 0.5 for a star. Null when there is no mark to see.
     */
    internal fun ink(picture: Picture, code: Box, language: Box): Float? {
        val size = (code.height + language.height) / 2
        val gap = language.left - code.right
        if (size < 8 || gap < 0.6f * size || gap > 3 * size || abs(code.middle - language.middle) > 0.6f * size) return null

        val between = Box(
            code.right, minOf(code.top, language.top) - 0.1f * size, language.left, maxOf(code.bottom, language.bottom) + 0.1f * size,
        )
        val ground = percentile(values(picture, between), 0.5f)
        val letters = values(picture, code) + values(picture, language)
        val above = percentile(letters, 0.95f) - ground
        val below = percentile(letters, 0.05f) - ground
        val full = if (above > -below) above else below // light text on dark, or the other way round
        if (abs(full) < WEAKEST_INK) return null
        val coverage = letters.sumOf { ((it - ground) / full).toDouble() }.toFloat() / letters.size
        if (coverage < 0.1f) return null

        // How much ink stands in each column between the two words.
        val first = between.left.toInt()
        val rows = between.top.toInt()..between.bottom.toInt()
        val columns = FloatArray(between.right.toInt() - first + 1) { i ->
            rows.sumOf { y -> ((picture.light((first + i).toFloat(), y.toFloat()) - ground) / full).toDouble() }.toFloat()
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

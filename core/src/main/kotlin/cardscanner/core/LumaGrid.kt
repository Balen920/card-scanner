package cardscanner.core

import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * A very coarse brightness map of a camera picture. It can't show what a card is, but it shows
 * cheaply, thirty times a second, whether something moved or covered it.
 */
class LumaGrid private constructor(private val cells: IntArray) {

    /**
     * The share of the picture, 0 to 1, that looks different in [other]. Overall brightness is
     * ignored. With [shift], the pictures may first be moved against each other by up to that many
     * cells, so that a nudged card still counts as the same picture.
     */
    fun changeFrom(other: LumaGrid, shift: Int = 0): Float {
        var least = 1f
        for (dy in -shift..shift) for (dx in -shift..shift) {
            var different = 0
            var compared = 0
            for (row in maxOf(0, -dy) until minOf(ROWS, ROWS - dy)) {
                for (column in maxOf(0, -dx) until minOf(COLUMNS, COLUMNS - dx)) {
                    val here = cells[row * COLUMNS + column]
                    val there = other.cells[(row + dy) * COLUMNS + column + dx]
                    if (abs(here - there) > NOTICEABLE) different++
                    compared++
                }
            }
            least = minOf(least, different.toFloat() / compared)
        }
        return least
    }

    companion object {
        const val COLUMNS = 24
        const val ROWS = 32
        private const val NOTICEABLE = 24 // of an average brightness of 128

        /** Builds a grid from the brightness (0 to 255) of each cell. */
        fun of(brightness: (column: Int, row: Int) -> Double): LumaGrid {
            val raw = DoubleArray(COLUMNS * ROWS) { brightness(it % COLUMNS, it / COLUMNS) }
            // Compare relative to the average, so that a change of light isn't a change of picture.
            val scale = 128.0 / maxOf(16.0, raw.average())
            return LumaGrid(IntArray(raw.size) { (raw[it] * scale).toInt() })
        }

        /**
         * Builds a grid from the brightness plane of a camera picture, looking only at the part from
         * [left], [top] up to [right], [bottom]. [turned] is for cameras that see the card lying on its
         * side, as most phones do. Whether it is mirrored or upside down doesn't matter, as long as
         * every picture is taken the same way.
         */
        fun sample(
            luma: ByteBuffer, rowStride: Int, left: Int, top: Int, right: Int, bottom: Int, turned: Boolean = false,
        ): LumaGrid {
            val width = right - left
            val height = bottom - top
            return of { column, row ->
                var sum = 0
                for (j in 0 until POINTS) for (i in 0 until POINTS) {
                    val across = (column + (i + 0.5f) / POINTS) / COLUMNS
                    val down = (row + (j + 0.5f) / POINTS) / ROWS
                    val x = left + ((if (turned) down else across) * width).toInt()
                    val y = top + ((if (turned) across else down) * height).toInt()
                    sum += luma.get(y * rowStride + x).toInt() and 0xFF
                }
                sum.toDouble() / (POINTS * POINTS)
            }
        }

        private const val POINTS = 3
    }
}

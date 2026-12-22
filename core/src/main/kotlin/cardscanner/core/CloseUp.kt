package cardscanner.core

import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The parts of a card that say which one it is, straightened, enlarged and put together in one
 * picture, for another try at reading them: the top with the title, the middle where Lorcana has
 * its names, and the small print at the bottom.
 */
class CloseUp private constructor(
    width: Int, height: Int, pixels: ByteArray, private val scale: Float, private val strips: List<Strip>,
) : Page(width, height, pixels) {

    /** A part of the card, from so many millimeters down, and in which rows of the picture it is. */
    private class Strip(val from: Float, val rows: IntRange)

    /** Null for a line that runs across the seam between two parts. */
    override fun line(text: String, box: Box, mark: Boolean?): OcrLine? {
        val strip = strips.firstOrNull { box.middle in it.rows.first.toFloat()..it.rows.last.toFloat() } ?: return null
        if (box.top < strip.rows.first - scale || box.bottom > strip.rows.last + scale) return null
        fun across(x: Float) = (x / scale - MARGIN) / CardFrame.WIDTH
        fun down(y: Float) = (strip.from + (y - strip.rows.first) / scale) / CardFrame.HEIGHT
        return OcrLine(text, across(box.left), down(box.top), across(box.right), down(box.bottom), mark)
    }

    companion object {
        private const val MARGIN = 1f // millimeters left and right of the card
        private const val LARGER = 1.6f
        private const val LARGEST = 26f // pixels per millimeter; more doesn't help reading

        // Millimeters from the top of the card.
        private val PARTS = listOf(-1f to 15f, 43f to 64f, 77f to 89f)
        private const val SEAM = 1f

        /** [upsideDown] is for a card that was put down the wrong way round. */
        fun of(picture: Picture, frame: CardFrame, upsideDown: Boolean = false): CloseUp {
            val across = hypot(frame.x(CardFrame.WIDTH, 44f) - frame.x(0f, 44f), frame.y(CardFrame.WIDTH, 44f) - frame.y(0f, 44f))
            val scale = (LARGER * across / CardFrame.WIDTH).coerceAtMost(LARGEST)
            val width = ((CardFrame.WIDTH + 2 * MARGIN) * scale).toInt() / 2 * 2
            var row = 0
            val strips = PARTS.map { (from, to) ->
                Strip(from, row until row + ((to - from) * scale).roundToInt()).also { row = it.rows.last + 1 + (SEAM * scale).toInt() }
            }
            val height = (strips.last().rows.last + 2) / 2 * 2
            val pixels = blank(width, height)
            pixels.fill(GRAY, toIndex = width * height) // the seams
            for (strip in strips) for (y in strip.rows) {
                val down = (strip.from + (y - strip.rows.first + 0.5f) / scale).let { if (upsideDown) CardFrame.HEIGHT - it else it }
                for (x in 0 until width) {
                    val from = ((x + 0.5f) / scale - MARGIN).let { if (upsideDown) CardFrame.WIDTH - it else it }
                    pixels[y * width + x] = picture.light(frame.x(from, down), frame.y(from, down)).toInt().toByte()
                }
            }
            return CloseUp(width, height, pixels, scale, strips)
        }

        private const val GRAY: Byte = -128
    }
}

package cardscanner.core

/** A gray picture made from a picture of a card, for text recognition. Always upright. */
abstract class Page(
    val width: Int, val height: Int,
    /** In the format NV21. */
    val pixels: ByteArray,
) {
    val picture: Picture get() = Picture.of(pixels, width, height, rotation = 0)

    /**
     * A line of text that was found in it, with its place on the card. Null for one that makes no sense
     * there. If it is [turned], standing on its head, then so does the card.
     */
    fun line(text: String, box: Box, mark: Boolean?, turned: Boolean = false): OcrLine? =
        place(text, box, mark)?.let { if (turned) it.turnedAround() else it }

    protected abstract fun place(text: String, box: Box, mark: Boolean?): OcrLine?

    protected companion object {
        /** Room for a gray picture. */
        fun blank(width: Int, height: Int) = ByteArray(width * height * 3 / 2).apply { fill(-128, fromIndex = width * height) }
    }
}

/** The part of a picture with the card in it, as it is, or turned around if the card lies upside down. */
class Excerpt private constructor(
    width: Int, height: Int, pixels: ByteArray,
    private val left: Int, private val top: Int, private val turned: Boolean, private val frame: CardFrame,
) : Page(width, height, pixels) {

    // From here to the picture.
    private fun x(x: Float) = left + if (turned) width - x else x
    private fun y(y: Float) = top + if (turned) height - y else y

    override fun place(text: String, box: Box, mark: Boolean?): OcrLine {
        val x = x((box.left + box.right) / 2)
        val y = y(box.middle)
        return OcrLine(
            text, frame.across(x(box.left), y) / CardFrame.WIDTH, frame.down(x, y(box.top)) / CardFrame.HEIGHT,
            frame.across(x(box.right), y) / CardFrame.WIDTH, frame.down(x, y(box.bottom)) / CardFrame.HEIGHT, mark,
        )
    }

    companion object {
        private const val AROUND = 3f // millimeters around the card

        fun of(picture: Picture, frame: CardFrame): Excerpt {
            val card = frame.bounds
            val margin = AROUND * card.height / CardFrame.HEIGHT
            val left = (card.left - margin).toInt().coerceAtLeast(0)
            val top = (card.top - margin).toInt().coerceAtLeast(0)
            // Text recognition needs even numbers of pixels.
            val width = ((card.right + margin).toInt().coerceAtMost(picture.width) - left) and 1.inv()
            val height = ((card.bottom + margin).toInt().coerceAtMost(picture.height) - top) and 1.inv()
            val pixels = blank(width, height)
            picture.copyLight(left, top, width, height, pixels)
            val turned = frame.y(CardFrame.WIDTH / 2, 0f) > frame.y(CardFrame.WIDTH / 2, CardFrame.HEIGHT)
            if (turned) pixels.reverse(0, width * height)
            return Excerpt(width, height, pixels, left, top, turned, frame)
        }
    }
}

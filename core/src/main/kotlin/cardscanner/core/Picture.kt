package cardscanner.core

import java.nio.ByteBuffer

/**
 * One part of a camera picture, its brightness or a color, seen upright. The sensor usually sits
 * sideways in the phone, so a step to the right in the upright picture is a step up or down in its data.
 */
class Channel private constructor(
    private val data: ByteBuffer, private val start: Int, private val right: Int, private val down: Int,
) {
    /** The value at an upright place, 0 to 255. */
    operator fun get(x: Int, y: Int): Int = data.get(start + x * right + y * down).toInt() and 0xFF

    companion object {
        /**
         * [columns] and [rows] are the size as the sensor delivers it, and [rotation] is how many
         * degrees that has to be turned clockwise to stand upright.
         */
        fun of(data: ByteBuffer, rowStride: Int, pixelStride: Int, columns: Int, rows: Int, rotation: Int): Channel {
            val lastRow = (rows - 1) * rowStride
            val lastColumn = (columns - 1) * pixelStride
            return when (rotation) {
                90 -> Channel(data, lastRow, -rowStride, pixelStride)
                180 -> Channel(data, lastRow + lastColumn, -pixelStride, -rowStride)
                270 -> Channel(data, lastColumn, rowStride, -pixelStride)
                else -> Channel(data, 0, pixelStride, rowStride)
            }
        }
    }
}

/**
 * A camera picture in color, upright, [width] by [height]. Color is split into brightness and two
 * color differences around 128, as cameras deliver it; the color parts have half the resolution.
 */
class Picture(
    val width: Int, val height: Int,
    private val light: Channel, private val blue: Channel, private val red: Channel,
) {
    fun light(x: Float, y: Float): Float = between(light, x, y, width, height)

    fun blue(x: Float, y: Float): Float = between(blue, (x - 0.5f) / 2, (y - 0.5f) / 2, width / 2, height / 2)

    fun red(x: Float, y: Float): Float = between(red, (x - 0.5f) / 2, (y - 0.5f) / 2, width / 2, height / 2)

    /** Copies the brightness of a part of the picture, row by row. */
    internal fun copyLight(left: Int, top: Int, columns: Int, rows: Int, into: ByteArray) {
        for (y in 0 until rows) for (x in 0 until columns) into[y * columns + x] = light[left + x, top + y].toByte()
    }

    /** A photo of the card alone, straight, [columns] by [rows] pixels, each as 0xAARRGGBB. */
    fun straightened(frame: CardFrame, columns: Int, rows: Int): IntArray = IntArray(columns * rows) { i ->
        val across = (i % columns + 0.5f) * CardFrame.WIDTH / columns
        val down = (i / columns + 0.5f) * CardFrame.HEIGHT / rows
        val x = frame.x(across, down)
        val y = frame.y(across, down)
        val light = light(x, y)
        val blue = blue(x, y) - 128
        val red = red(x, y) - 128
        fun part(value: Float) = (value + 0.5f).toInt().coerceIn(0, 255)
        (0xFF shl 24) or (part(light + 1.402f * red) shl 16) or
            (part(light - 0.344f * blue - 0.714f * red) shl 8) or part(light + 1.772f * blue)
    }

    companion object {
        /** A picture in the format NV21: all brightness first, then both colors in turn. [width] and [height] are before turning it. */
        fun of(pixels: ByteArray, width: Int, height: Int, rotation: Int): Picture {
            val colors = width * height
            fun color(offset: Int) = Channel.of(
                ByteBuffer.wrap(pixels, colors + offset, pixels.size - colors - offset).slice(), width, 2, width / 2, height / 2, rotation,
            )
            val sideways = rotation % 180 != 0
            return Picture(
                if (sideways) height else width, if (sideways) width else height,
                Channel.of(ByteBuffer.wrap(pixels), width, 1, width, height, rotation), blue = color(1), red = color(0),
            )
        }
    }

    /** The value at a place between pixels. Outside, the picture goes on as it ends. */
    private fun between(channel: Channel, x: Float, y: Float, columns: Int, rows: Int): Float {
        val cx = x.coerceIn(0f, columns - 1f)
        val cy = y.coerceIn(0f, rows - 1f)
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = minOf(x0 + 1, columns - 1)
        val y1 = minOf(y0 + 1, rows - 1)
        val fx = cx - x0
        val fy = cy - y0
        val top = channel[x0, y0] * (1 - fx) + channel[x1, y0] * fx
        val bottom = channel[x0, y1] * (1 - fx) + channel[x1, y1] * fx
        return top * (1 - fy) + bottom * fy
    }
}

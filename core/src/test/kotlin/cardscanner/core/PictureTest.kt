package cardscanner.core

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureTest {
    /**
     * What a sensor delivers for an upright picture of [width] x [height] when it sits turned in the
     * phone: rows with padding at the end, and other data between the pixels.
     */
    private fun sensor(width: Int, height: Int, rotation: Int, pixelStride: Int, value: (x: Int, y: Int) -> Int): Channel {
        val sideways = rotation % 180 != 0
        val across = if (sideways) height else width
        val down = if (sideways) width else height
        val rowStride = across * pixelStride + 5
        val data = ByteBuffer.allocateDirect(rowStride * down)
        for (i in 0 until data.capacity()) data.put(i, 99)
        for (y in 0 until height) for (x in 0 until width) {
            val (sx, sy) = when (rotation) {
                0 -> x to y
                90 -> y to width - 1 - x
                180 -> width - 1 - x to height - 1 - y
                else -> height - 1 - y to x
            }
            data.put(sy * rowStride + sx * pixelStride, value(x, y).toByte())
        }
        return Channel.of(data, rowStride, pixelStride, across, down, rotation)
    }

    @Test
    fun `every sensor position gives the same upright picture`() {
        for (rotation in listOf(0, 90, 180, 270)) for (pixelStride in 1..2) {
            val channel = sensor(6, 4, rotation, pixelStride) { x, y -> 10 * y + x }
            for (y in 0 until 4) for (x in 0 until 6) assertEquals("turned $rotation, x $x, y $y", 10 * y + x, channel[x, y])
        }
    }

    @Test
    fun `bright pixels don't turn negative`() {
        assertEquals(250, sensor(2, 2, 90, 1) { _, _ -> 250 }[1, 1])
    }

    @Test
    fun `brightness between pixels is interpolated, and color comes at half the size`() {
        val picture = Picture(
            4, 4, sensor(4, 4, 90, 1) { x, y -> 40 * x + 10 * y }, sensor(2, 2, 90, 2) { x, _ -> 100 + 50 * x }, sensor(2, 2, 90, 2) { _, y -> 200 + 10 * y },
        )
        assertEquals(40f * 1.5f + 10f * 2.25f, picture.light(1.5f, 2.25f), 0.01f)
        // One color value covers two by two pixels and belongs to the point between them.
        assertEquals(100f, picture.blue(0.5f, 3f), 0.01f)
        assertEquals(125f, picture.blue(1.5f, 0f), 0.01f)
        assertEquals(150f, picture.blue(2.5f, 0f), 0.01f)
        assertEquals(207.5f, picture.red(0f, 2f), 0.01f)
    }

    @Test
    fun `places outside the picture count as its edge`() {
        val picture = Picture(4, 4, sensor(4, 4, 0, 1) { x, y -> 40 * x + 10 * y }, sensor(2, 2, 0, 1) { _, _ -> 128 }, sensor(2, 2, 0, 1) { _, _ -> 128 })
        assertEquals(0f, picture.light(-8f, -3f), 0.01f)
        assertEquals(150f, picture.light(9f, 3f), 0.01f)
        assertEquals(128f, picture.red(99f, 99f), 0.01f)
    }

    @Test
    fun `reads the format NV21`() {
        val pixels = ByteArray(4 * 2 * 3 / 2)
        for (i in 0 until 8) pixels[i] = (10 * i).toByte()
        byteArrayOf(100, 50, 101, 51).copyInto(pixels, 8) // red, blue, red, blue
        val upright = Picture.of(pixels, 4, 2, 0)
        assertEquals(listOf(4, 2), listOf(upright.width, upright.height))
        assertEquals(60f, upright.light(2f, 1f), 0f)
        assertEquals(51f, upright.blue(2.5f, 0.5f), 0f)
        assertEquals(101f, upright.red(2.5f, 0.5f), 0f)
        val turned = Picture.of(pixels, 4, 2, 90)
        assertEquals(listOf(2, 4), listOf(turned.width, turned.height))
        assertEquals("the first column, from the bottom up, comes first", 40f, turned.light(0f, 0f), 0f)
    }

    @Test
    fun `straightens a card into a photo with real colors`() {
        val card = TestCard(TestCard.YELLOW, TestCard.DARK_MAT)
        card.scene.paint(Tone(76f, 84f, 255f), box(10f, 70f, 20f, 80f)) // pure red
        val photo = card.photograph(dx = 2f, turn = 3f, noise = 0f)
        val frame = CardFrame(photo.corners.flatMap { listOf(it.first, it.second) }.toFloatArray())
        val pixels = photo.picture.straightened(frame, 252, 352) // four pixels a millimeter
        assertEquals(252 * 352, pixels.size)
        fun at(x: Float, y: Float) = pixels[(y * 4).toInt() * 252 + (x * 4).toInt()].let { listOf(it ushr 24, it shr 16 and 255, it shr 8 and 255, it and 255) }
        fun assertNear(expected: List<Int>, actual: List<Int>) = assertTrue("$expected but was $actual", expected.zip(actual).all { (a, b) -> kotlin.math.abs(a - b) <= 8 })
        assertNear(listOf(255, 254, 0, 0), at(15f, 75f))
        assertNear(listOf(255, 221, 202, 43), at(1.5f, 44f)) // the yellow border
    }
}

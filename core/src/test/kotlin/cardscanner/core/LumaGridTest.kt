package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class LumaGridTest {
    private fun grid(light: Double = 1.0, dx: Int = 0, scene: Double = 0.0) = LumaGrid.of { c, r ->
        (128 + 60 * sin((c + dx) * 0.45 + scene) + 40 * sin(r * 0.6 + (c + dx) * 0.2 + scene * 2)) * light
    }

    @Test fun `the same picture has not changed`() = assertEquals(0f, grid().changeFrom(grid()), 0f)

    @Test fun `brighter or darker is not a change`() {
        assertTrue(grid(light = 0.6).changeFrom(grid()) < 0.05f)
    }

    @Test fun `another picture is a change even when it may shift`() {
        assertTrue(grid(scene = 2.0).changeFrom(grid(), shift = 3) > 0.35f)
    }

    @Test fun `a small shift counts as motion but not as a different picture`() {
        assertTrue(grid(dx = 2).changeFrom(grid()) > 0.2f)
        assertTrue(grid(dx = 2).changeFrom(grid(), shift = 3) < 0.05f)
    }

    @Test fun `samples only the wanted part of a camera picture with padded rows`() {
        val width = 200; val height = 160; val stride = 224
        val buffer = java.nio.ByteBuffer.allocateDirect(stride * height)
        for (y in 0 until height) for (x in 0 until stride) {
            val inside = x in 40 until 160 && y in 32 until 128
            buffer.put(y * stride + x, (if (x >= width) 255 else if (inside) (if (x < 100) 60 else 180) else 0).toByte())
        }
        val part = LumaGrid.sample(buffer, stride, 40, 32, 160, 128)
        val expected = LumaGrid.of { column, _ -> if (column < LumaGrid.COLUMNS / 2) 60.0 else 180.0 }
        assertEquals(0f, part.changeFrom(expected), 0.03f)
    }

    @Test fun `a camera mounted sideways gives the same cells as an upright picture`() {
        // Dark on the left, bright on the right of the sensor is top and bottom of the upright picture.
        val width = 240; val height = 180
        val buffer = java.nio.ByteBuffer.allocateDirect(width * height)
        for (y in 0 until height) for (x in 0 until width) buffer.put(y * width + x, (if (x < width / 2) 60 else 180).toByte())
        val grid = LumaGrid.sample(buffer, width, 0, 0, width, height, turned = true)
        val expected = LumaGrid.of { _, row -> if (row < LumaGrid.ROWS / 2) 60.0 else 180.0 }
        assertEquals(0f, grid.changeFrom(expected), 0f)
    }
}

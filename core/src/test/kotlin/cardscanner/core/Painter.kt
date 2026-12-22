package cardscanner.core

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import java.util.Random

/** A color as cameras see it: brightness, and two color differences around 128. */
class Tone(val light: Float, val blue: Float = 128f, val red: Float = 128f)

/** [outside] says how far a point is outside of the shape; negative inside. The other four are its bounds. */
class Shape(val left: Float, val top: Float, val right: Float, val bottom: Float, val outside: (x: Float, y: Float) -> Float) {
    /** What both have in common. */
    infix fun within(other: Shape) = Shape(left, top, right, bottom) { x, y -> max(outside(x, y), other.outside(x, y)) }
}

fun box(left: Float, top: Float, right: Float, bottom: Float, corner: Float = 0f) = Shape(left, top, right, bottom) { x, y ->
    val dx = abs(x - (left + right) / 2) - (right - left) / 2 + corner
    val dy = abs(y - (top + bottom) / 2) - (bottom - top) / 2 + corner
    hypot(max(dx, 0f), max(dy, 0f)) + min(max(dx, dy), 0f) - corner
}

fun disk(cx: Float, cy: Float, radius: Float) =
    Shape(cx - radius, cy - radius, cx + radius, cy + radius) { x, y -> hypot(x - cx, y - cy) - radius }

/** A five-pointed star standing on two points. */
fun star(cx: Float, cy: Float, radius: Float): Shape {
    val slice = (Math.PI / 5).toFloat()
    val inner = radius * 0.382f
    // One edge of a point, from its tip to the notch beside it.
    val ex = inner * sin(slice)
    val ey = radius - inner * cos(slice)
    val length = hypot(ex, ey)
    return Shape(cx - radius, cy - radius, cx + radius, cy + radius) { x, y ->
        var turn = abs(atan2(x - cx, cy - y)) % (2 * slice)
        if (turn > slice) turn = 2 * slice - turn
        val away = hypot(x - cx, y - cy)
        val px = away * sin(turn)
        val py = radius - away * cos(turn)
        (px * ey - py * ex) / length
    }
}

/** What a test picture shows. Later layers cover earlier ones. */
class Scene(val ground: (x: Float, y: Float) -> Tone) {
    constructor(ground: Tone) : this({ _, _ -> ground })

    private class Layer(val shape: Shape, val tone: (Float, Float) -> Tone)

    private val layers = ArrayList<Layer>()

    fun paint(tone: Tone, vararg shapes: Shape) = apply { for (shape in shapes) layers += Layer(shape) { _, _ -> tone } }

    fun paint(shape: Shape, tone: (x: Float, y: Float) -> Tone) = apply { layers += Layer(shape, tone) }

    /** Changes everything painted so far, like light falling on it. */
    fun light(change: (Tone, x: Float, y: Float) -> Tone) = apply { lights += change }

    private val lights = ArrayList<(Tone, Float, Float) -> Tone>()

    /**
     * Photographs the scene. [place] says which point of the scene each pixel shows, and [scale] how
     * many pixels one unit of the scene takes up there. [rotation] is how the sensor sits.
     */
    fun photograph(
        width: Int, height: Int, scale: Float, blur: Float = 0.6f, noise: Float = 0f, seed: Long = 1, rotation: Int = 0, smear: Float = 0f,
        place: (x: Float, y: Float) -> Pair<Float, Float> = { x, y -> x / scale to y / scale },
    ): Picture {
        val planes = Array(3) { FloatArray(width * height) }
        val near = 1 / scale
        for (py in 0 until height) for (px in 0 until width) {
            val (x, y) = place(px.toFloat(), py.toFloat())
            val ground = ground(x, y)
            var light = ground.light
            var blue = ground.blue
            var red = ground.red
            for (layer in layers) {
                val shape = layer.shape
                if (x < shape.left - near || x > shape.right + near || y < shape.top - near || y > shape.bottom + near) continue
                val cover = (0.5f - shape.outside(x, y) * scale).coerceIn(0f, 1f)
                if (cover == 0f) continue
                val tone = layer.tone(x, y)
                light += (tone.light - light) * cover
                blue += (tone.blue - blue) * cover
                red += (tone.red - red) * cover
            }
            var tone = Tone(light, blue, red)
            for (change in lights) tone = change(tone, x, y)
            planes[0][py * width + px] = tone.light
            planes[1][py * width + px] = tone.blue
            planes[2][py * width + px] = tone.red
        }
        val random = Random(seed)
        for (plane in planes) {
            if (blur > 0) soften(plane, width, height, blur)
            if (smear > 1) smear(plane, width, height, smear.toInt())
            if (noise > 0) for (i in plane.indices) plane[i] += random.nextGaussian().toFloat() * noise
        }
        fun half(plane: FloatArray) = FloatArray((width / 2) * (height / 2)) { i ->
            val x = i % (width / 2) * 2
            val y = i / (width / 2) * 2
            (plane[y * width + x] + plane[y * width + x + 1] + plane[(y + 1) * width + x] + plane[(y + 1) * width + x + 1]) / 4
        }
        return Picture(
            width, height, channel(planes[0], width, height, rotation),
            channel(half(planes[1]), width / 2, height / 2, rotation), channel(half(planes[2]), width / 2, height / 2, rotation),
        )
    }

    private fun smear(plane: FloatArray, width: Int, height: Int, by: Int) {
        val row = FloatArray(width)
        for (y in 0 until height) {
            for (x in 0 until width) row[x] = (0 until by).sumOf { plane[y * width + (x + it - by / 2).coerceIn(0, width - 1)].toDouble() }.toFloat() / by
            row.copyInto(plane, y * width)
        }
    }

    private fun soften(plane: FloatArray, width: Int, height: Int, sigma: Float) {
        val reach = (sigma * 3).toInt() + 1
        val weights = FloatArray(2 * reach + 1) { exp(-(it - reach) * (it - reach) / (2 * sigma * sigma)) }.let { w ->
            val sum = w.sum()
            FloatArray(w.size) { w[it] / sum }
        }
        val out = FloatArray(plane.size)
        for (y in 0 until height) for (x in 0 until width) {
            var sum = 0f
            for (k in -reach..reach) sum += weights[k + reach] * plane[y * width + (x + k).coerceIn(0, width - 1)]
            out[y * width + x] = sum
        }
        for (y in 0 until height) for (x in 0 until width) {
            var sum = 0f
            for (k in -reach..reach) sum += weights[k + reach] * out[(y + k).coerceIn(0, height - 1) * width + x]
            plane[y * width + x] = sum
        }
    }

    private fun channel(plane: FloatArray, width: Int, height: Int, rotation: Int): Channel {
        val sideways = rotation % 180 != 0
        val across = if (sideways) height else width
        val data = ByteBuffer.allocate(width * height)
        for (y in 0 until height) for (x in 0 until width) {
            val (sx, sy) = when (rotation) {
                0 -> x to y
                90 -> y to width - 1 - x
                180 -> width - 1 - x to height - 1 - y
                else -> height - 1 - y to x
            }
            data.put(sy * across + sx, plane[y * width + x].coerceIn(0f, 255f).toInt().toByte())
        }
        return Channel.of(data, across, 1, across, if (sideways) width else height, rotation)
    }
}

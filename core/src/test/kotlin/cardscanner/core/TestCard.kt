package cardscanner.core

import kotlin.math.cos
import kotlin.math.sin

/** A painted card for tests, in millimeters from its top left corner, lying on a table. */
class TestCard(
    val border: Tone = BLACK, table: Tone = PAPER, private val corner: Float = 3f, borderWidth: Float = 3f, art: Boolean = true,
    beneath: Pair<Float, Float>? = null, shadow: Float = 0f,
) {
    val scene = Scene(table)

    init {
        if (shadow > 0) { // the bottom doesn't lie flat, so there is a deep shadow below it that ends softly
            scene.paint(box(-1f, 80f, 64f, 88 + 2 * shadow)) { x, y ->
                val dark = (1.5f - (y - 88) / shadow).coerceIn(0f, 1f) * ((minOf(x + 1, 64 - x)) / 1.5f).coerceIn(0f, 1f)
                Tone(table.light * (1 - 0.85f * dark), 128 + (table.blue - 128) * (1 - 0.85f * dark), 128 + (table.red - 128) * (1 - 0.85f * dark))
            }
        }
        if (beneath != null) { // another card of the same kind sticks out under this one
            val (dx, dy) = beneath
            scene.paint(Tone(70f), box(dx - 0.2f, dy - 0.2f, dx + 63.2f, dy + 88.2f, corner))
            scene.paint(border, box(dx, dy, dx + 63f, dy + 88f, corner))
            scene.paint(Tone(70f), box(-0.25f, -0.25f, 63.25f, 88.25f, corner))
        }
        scene.paint(border, box(0f, 0f, 63f, 88f, corner))
        val inside = box(borderWidth, borderWidth, 63 - borderWidth, 88 - borderWidth, 1f)
        if (art) {
            scene.paint(Tone(165f, 118f, 138f), inside)
            // Without a border, the artwork goes up to the edge.
            val picture = if (borderWidth > 0) box(borderWidth + 2, 11f, 61 - borderWidth, 48f) else box(0f, 0f, 63f, 88f, corner)
            scene.paint(picture) { x, y ->
                Tone(115 + 70 * sin(x / 4 + y / 3) * cos(y / 5), 128 + 35 * sin(x / 9 + y / 3), 128 + 35 * cos(x / 3 - y / 5))
            }
            for (row in 0 until 6) for (word in 0 until 5) {
                scene.paint(Tone(40f), box(8f + 9.5f * word, 55f + 4 * row, 15.5f + 9.5f * word, 56.6f + 4 * row))
            }
            scene.paint(Tone(30f), box(8f, 6f, 34f, 8.6f))
        }
    }

    /** White cardboard shows where the color has come off: a spot of [radius] around a point on the edge. */
    fun chip(x: Float, y: Float, radius: Float) = apply { wear(disk(x, y, radius)) }

    /** The same all along the edge between two heights on the left side, [depth] deep. */
    fun wornLeft(from: Float, to: Float, depth: Float) = apply { wear(box(-1f, from, depth, to)) }

    private fun wear(spot: Shape) {
        scene.paint(CARDBOARD, spot within box(0f, 0f, 63f, 88f, corner))
    }

    /**
     * Photographs it with [scale] pixels per millimeter where the outline is, but the card itself
     * shifted, turned, and seen a little from the side. The lower left corner may be [bent] up, which
     * makes it look that many millimeters shorter. [smear] is by how many pixels it moved to the side meanwhile.
     */
    fun photograph(
        scale: Float = 15.7f, dx: Float = 0f, dy: Float = 0f, turn: Float = 0f, size: Float = 1f, tilt: Float = 0f,
        blur: Float = 0.8f, noise: Float = 3f, seed: Long = 1, rotation: Int = 0, bent: Float = 0f, smear: Float = 0f,
    ): Photo {
        val margin = 7f
        val width = ((63 + 2 * margin) * scale).toInt() / 2 * 2
        val height = ((88 + 2 * margin) * scale).toInt() / 2 * 2
        val c = cos(Math.toRadians(turn.toDouble())).toFloat()
        val s = sin(Math.toRadians(turn.toDouble())).toFloat()
        // From a point of the card to one of the outline, and back.
        fun toOutline(x: Float, y: Float): Pair<Float, Float> {
            val u = (x - 31.5f) * size
            val v = (y - 44f) * size
            val far = 1 + tilt * v / 44
            return (c * u - s * v) / far + 31.5f + dx to (s * u + c * v) / far + 44f + dy
        }
        fun toCard(x: Float, y: Float): Pair<Float, Float> {
            val p = x - 31.5f - dx
            val q = y - 44f - dy
            // Undo the perspective first: v follows from both, since far depends on v alone.
            val v = (-s * p + c * q) / (1 - tilt / 44 * (-s * p + c * q))
            val far = 1 + tilt * v / 44
            val u = (c * p + s * q) * far
            val card = u / size + 31.5f to v / size + 44f
            val near = (1 - (card.first + 88 - card.second) / 14).coerceAtLeast(0f) // 1 in the corner, 0 some way off
            return card.first - bent * near * near to card.second + bent * near * near
        }
        val picture = scene.photograph(width, height, scale * size, blur, noise, seed, rotation, smear) { x, y -> toCard(x / scale - margin, y / scale - margin) }
        val corners = listOf(0f to 0f, 63f to 0f, 63f to 88f, 0f to 88f).map { (x, y) ->
            toOutline(x, y).let { (a, b) -> (a + margin) * scale to (b + margin) * scale }
        }
        return Photo(picture, Box(margin * scale, margin * scale, (63 + margin) * scale, (88 + margin) * scale), corners, scale)
    }

    /** [outline] is where the card should lie, [corners] where it really does: clockwise from the top left. */
    class Photo(val picture: Picture, val outline: Box, val corners: List<Pair<Float, Float>>, val scale: Float)

    companion object {
        val BLACK = Tone(28f)
        val YELLOW = Tone(190f, 45f, 150f)
        val SILVER = Tone(165f, 130f, 126f)
        val WHITE = Tone(225f)
        val PAPER = Tone(205f, 124f, 131f)
        val DARK_MAT = Tone(62f, 132f, 124f)
        val CARDBOARD = Tone(235f, 127f, 128f)
    }
}

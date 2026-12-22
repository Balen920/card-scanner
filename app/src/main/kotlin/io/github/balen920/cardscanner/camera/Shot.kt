package io.github.balen920.cardscanner.camera

import androidx.camera.core.ImageProxy
import cardscanner.core.Box
import cardscanner.core.CardFrame
import cardscanner.core.Picture
import java.nio.Buffer
import java.util.concurrent.ArrayBlockingQueue

/** The card outline on the screen, as shares of the upright camera picture. It is always in the middle. */
data class Outline(val width: Float, val height: Float)

/**
 * A camera picture that is kept until it has been read: the outline and a little around it. It
 * takes a few megabytes, so [ShotPool] uses the same ones again and again.
 */
class Shot {
    private var pixels = ByteArray(0)
    private var row = ByteArray(0)
    private var searched = false
    private var found: CardFrame? = null

    lateinit var picture: Picture
        private set

    /** Where the card should be in the [picture]. */
    lateinit var outline: Box
        private set

    /** Where it really is; null when its edges can't be made out. The first look takes a while. */
    val frame: CardFrame?
        get() {
            if (!searched) {
                found = CardFrame.find(picture, outline)
                searched = true
            }
            return found
        }

    /** Copies what lies around [place] from a camera picture. */
    fun fill(image: ImageProxy, place: Outline) {
        val rotation = image.imageInfo.rotationDegrees
        // Camera sensors usually sit sideways in a phone. The outline is given upright, though.
        val sideways = rotation % 180 != 0
        val cardWidth = place.width * if (sideways) image.height else image.width
        val cardHeight = place.height * if (sideways) image.width else image.height
        val margin = 2 * AROUND * cardWidth / CardFrame.WIDTH
        val across = (if (sideways) cardHeight else cardWidth) + margin
        val down = (if (sideways) cardWidth else cardHeight) + margin
        // Two by two pixels share a color, so everything has to be even.
        val width = across.toInt().coerceAtMost(image.width) and 1.inv()
        val height = down.toInt().coerceAtMost(image.height) and 1.inv()
        copy(image, (image.width - width) / 2 and 1.inv(), (image.height - height) / 2 and 1.inv(), width, height)
        picture = Picture.of(pixels, width, height, rotation)
        val left = (picture.width - cardWidth) / 2
        val top = (picture.height - cardHeight) / 2
        outline = Box(left, top, left + cardWidth, top + cardHeight)
        searched = false
    }

    /** Copies a part of the picture in the format NV21: all brightness first, then both colors in turn. */
    private fun copy(image: ImageProxy, left: Int, top: Int, width: Int, height: Int) {
        val size = width * height
        if (pixels.size != size * 3 / 2) pixels = ByteArray(size * 3 / 2)
        val (light, blue, red) = image.planes
        for (y in 0 until height) light.read((top + y) * light.rowStride + left, pixels, y * width, width)
        for ((plane, offset) in listOf(red to 0, blue to 1)) {
            // Colors often come mixed together already, but how differs from phone to phone.
            val step = plane.pixelStride
            val length = (width / 2 - 1) * step + 1
            if (row.size < length) row = ByteArray(length)
            for (y in 0 until height / 2) {
                plane.read((top / 2 + y) * plane.rowStride + left / 2 * step, row, 0, length)
                val start = size + y * width + offset
                for (x in 0 until width / 2) pixels[start + 2 * x] = row[x * step]
            }
        }
    }

    private fun ImageProxy.PlaneProxy.read(from: Int, into: ByteArray, at: Int, length: Int) {
        // The cast matters: ByteBuffer.position() doesn't exist on Android before version 14.
        @Suppress("USELESS_CAST")
        (buffer as Buffer).position(from)
        buffer.get(into, at, length)
    }

    private companion object {
        /** Millimeters around the outline. A card doesn't have to lie exactly inside of it. */
        const val AROUND = 8f
    }
}

/** A fixed number of [Shot]s. When all of them are waiting to be read, there is no room for another. */
class ShotPool(size: Int) {
    private val free = ArrayBlockingQueue<Shot>(size).apply { repeat(size) { add(Shot()) } }

    val room: Int get() = free.size

    fun take(): Shot? = free.poll()

    fun giveBack(shot: Shot) {
        free.add(shot)
    }
}

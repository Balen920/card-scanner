package io.github.balen920.cardscanner.camera

import android.graphics.Rect
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import cardscanner.core.Catalog
import cardscanner.core.Game
import cardscanner.core.LumaGrid
import cardscanner.core.OcrLine
import cardscanner.core.ScanSession
import cardscanner.core.ScanUpdate
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.nio.Buffer
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** The card outline on the screen, as shares of the upright camera picture. It is always in the middle. */
data class Outline(val width: Float, val height: Float)

/**
 * Feeds the camera into a [ScanSession]. Every picture is checked for movement; whenever text
 * recognition is free, the part inside the outline is also read. Nothing is stored.
 */
class FrameAnalyzer(private val onUpdate: (ScanUpdate) -> Unit) : ImageAnalysis.Analyzer, AutoCloseable {

    @Volatile var outline = Outline(0.7f, 0.75f)

    /** Only recognize cards of this game; null for any. */
    @Volatile var game: Game? = null

    /** False while something else has the screen, so that nothing is added behind it. */
    @Volatile var active = true

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // Everything below is only touched on the executor's thread.
    private var session: ScanSession? = null
    private var next: Catalog? = null
    private var idle = true
    private var reading = false
    private var pixels = ByteArray(0)

    /** Starts using a card list. A newer one takes over once no card is in front of the camera. */
    fun use(catalog: Catalog) = executor.execute { next = catalog }

    override fun analyze(image: ImageProxy) {
        image.use {
            next?.takeIf { session == null || idle }?.let {
                session = ScanSession(it)
                next = null
            }
            val session = session ?: return
            if (!active) return
            session.lock = game

            val time = image.imageInfo.timestamp / 1_000_000
            // Camera sensors usually sit sideways in a phone.
            val turned = image.imageInfo.rotationDegrees % 180 != 0
            val card = area(image, turned, margin = 0f)
            val plane = image.planes[0]
            session.onPicture(
                LumaGrid.sample(plane.buffer, plane.rowStride, card.left, card.top, card.right, card.bottom, turned), time,
            )
            if (!reading) read(session, image, card, turned, time)
        }
    }

    private fun read(session: ScanSession, image: ImageProxy, card: Rect, turned: Boolean, time: Long) {
        val crop = area(image, turned, MARGIN)
        copyBrightness(image.planes[0], crop)
        val input = InputImage.fromByteArray(
            pixels, crop.width(), crop.height(), image.imageInfo.rotationDegrees, InputImage.IMAGE_FORMAT_NV21,
        )
        reading = true
        recognizer.process(input).addOnCompleteListener(executor) { task ->
            reading = false
            if (!task.isSuccessful || !active) return@addOnCompleteListener
            val update = session.onText(lines(task.result, crop, card, turned), time)
            idle = update is ScanUpdate.Waiting
            onUpdate(update)
        }
    }

    /** The outline's place in the picture as the sensor sees it. */
    private fun area(image: ImageProxy, turned: Boolean, margin: Float): Rect {
        val across = (if (turned) outline.height else outline.width) * (1 + 2 * margin)
        val down = (if (turned) outline.width else outline.height) * (1 + 2 * margin)
        // Text recognition needs even numbers of pixels.
        val width = (image.width * across.coerceAtMost(1f)).toInt() and 1.inv()
        val height = (image.height * down.coerceAtMost(1f)).toInt() and 1.inv()
        val left = (image.width - width) / 2
        val top = (image.height - height) / 2
        return Rect(left, top, left + width, top + height)
    }

    /** Copies the brightness of [crop] into [pixels]; the color part of the format stays neutral grey. */
    private fun copyBrightness(plane: ImageProxy.PlaneProxy, crop: Rect) {
        val width = crop.width()
        val size = width * crop.height()
        if (pixels.size != size * 3 / 2) pixels = ByteArray(size * 3 / 2).apply { fill(128.toByte(), size) }
        val buffer = plane.buffer
        for (row in 0 until crop.height()) {
            // The cast matters: ByteBuffer.position() doesn't exist on Android before version 14.
            @Suppress("USELESS_CAST")
            (buffer as Buffer).position((crop.top + row) * plane.rowStride + crop.left)
            buffer.get(pixels, row * width, width)
        }
    }

    /** Recognized lines, with their positions measured from the outline. */
    private fun lines(text: Text, crop: Rect, card: Rect, turned: Boolean): List<OcrLine> {
        val width = (if (turned) card.height() else card.width()).toFloat()
        val height = (if (turned) card.width() else card.height()).toFloat()
        val marginX = ((if (turned) crop.height() else crop.width()) - width) / 2
        val marginY = ((if (turned) crop.width() else crop.height()) - height) / 2
        return text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            OcrLine(
                line.text,
                (box.left - marginX) / width, (box.top - marginY) / height,
                (box.right - marginX) / width, (box.bottom - marginY) / height,
            )
        }
    }

    override fun close() {
        active = false
        recognizer.close()
    }

    companion object {
        /** Camera pictures and recognized text are handled one after the other on this thread. */
        val executor: Executor = Executors.newSingleThreadExecutor()

        /** How far outside the outline text still counts, for cards that aren't placed exactly. */
        private const val MARGIN = 0.05f
    }
}

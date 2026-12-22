package io.github.balen920.cardscanner.camera

import android.graphics.Rect
import cardscanner.core.Box
import cardscanner.core.FoilMark
import cardscanner.core.OcrLine
import cardscanner.core.Page
import com.google.mlkit.vision.common.InputImage
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs

/** Text recognition by ML Kit, which runs on the phone. Not for the main thread: it waits for the result. */
class TextReader : AutoCloseable {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** All lines of text on a page. Empty as well when recognition fails; the card is then looked at by a person. */
    fun read(page: Page): List<OcrLine> {
        val input = InputImage.fromByteArray(page.pixels, page.width, page.height, 0, InputImage.IMAGE_FORMAT_NV21)
        val text = try {
            Tasks.await(recognizer.process(input), LONGEST, TimeUnit.SECONDS)
        } catch (_: ExecutionException) {
            return emptyList()
        } catch (_: TimeoutException) {
            return emptyList()
        }
        return text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            val turned = abs(line.angle) > 135
            page.line(line.text, box.toBox(), if (turned) null else mark(line, page), turned)
        }
    }

    /** What the foil mark in a line says, if it has one. */
    private fun mark(line: Text.Line, page: Page): Boolean? {
        val (code, language) = FoilMark.place(line.text) ?: return null
        return FoilMark.read(page.picture, line.boxOf(code) ?: return null, line.boxOf(language) ?: return null)
    }

    /** Where some of a line's characters are. */
    private fun Text.Line.boxOf(characters: IntRange): Box? {
        val boxes = ArrayList<Box>()
        var end = 0
        for (element in elements) {
            val start = text.indexOf(element.text, end)
            if (start < 0) return null
            end = start + element.text.length
            if (end <= characters.first || start > characters.last) continue
            var at = start
            for (symbol in element.symbols) {
                if (at in characters) symbol.boundingBox?.let { boxes += it.toBox() }
                at += symbol.text.length
            }
        }
        if (boxes.isEmpty()) return null
        return Box(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    }

    private fun Rect.toBox() = Box(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    override fun close() = recognizer.close()

    private companion object {
        const val LONGEST = 5L // seconds
    }
}

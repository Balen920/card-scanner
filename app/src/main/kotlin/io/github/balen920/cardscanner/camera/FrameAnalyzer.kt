package io.github.balen920.cardscanner.camera

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import cardscanner.core.Blinker
import cardscanner.core.Catalog
import cardscanner.core.Finding
import cardscanner.core.LumaGrid
import cardscanner.core.Shutter
import cardscanner.core.Switches
import cardscanner.core.Take
import io.github.balen920.cardscanner.data.ReviewPhotos
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Hears about every card the camera sees. The calls come from other threads, but in order for each card. */
interface CardListener {
    /** A picture of it was taken, so the next one can follow. */
    fun onTaken(take: Take, switches: Switches)

    /** What is known about it by now. [measured] has the numbers behind that. */
    fun onFound(card: Long, finding: Finding, measured: String)

    /** The camera is closed for good, and all cards have been read. */
    fun onFinished()
}

/**
 * Looks at every camera picture and keeps one of each card, as soon as the card lies there. That
 * has to be quick, so everything else about the card is left to the [Workbench].
 */
class FrameAnalyzer(photos: ReviewPhotos, private val listener: CardListener) : ImageAnalysis.Analyzer, AutoCloseable {

    @Volatile var outline = Outline(0.7f, 0.75f)

    /** What applies to the cards from now on. */
    @Volatile var switches = Switches()

    /** False while something else has the screen, so that nothing is added behind it. */
    @Volatile var isActive = true

    /** Whether the phone's light may blink to tell foil from ordinary cards. */
    @Volatile var mayBlink = false

    /** Switches the light over, and later back again. */
    @Volatile var onBlink: (Boolean) -> Unit = {}

    // Only touched on the executor's thread, apart from what the workbench may do.
    private val pool = ShotPool(POOL)
    private val shutter = Shutter()
    private val blinker = Blinker()
    private val workbench = Workbench(pool, shutter, blinker, photos, listener)

    /** The best picture so far of a card that isn't sharp yet. */
    private var spare: Shot? = null

    /** The card for which the light is blinking. */
    private var blinkingFor: Long? = null

    fun use(catalog: Catalog) = workbench.use(catalog)

    override fun analyze(image: ImageProxy) {
        image.use {
            val time = image.imageInfo.timestamp / 1_000_000
            if (isActive && workbench.isReady) {
                watch(image, time)
                blink(image, time, if (mayBlink) shutter.restingCard(BLINK_AFTER) else null)
            } else if (blinkingFor != null) {
                blink(image, time, null)
            }
        }
    }

    private fun watch(image: ImageProxy, time: Long) {
        var shot: Shot? = null
        shutter.ready = pool.room > 0
        val take = shutter.onPicture(survey(image), time) {
            keep(image)?.let { kept ->
                shot = kept
                kept.frame?.softness(kept.picture)
            }
        }
        when (take?.kind) {
            null -> shot?.let(pool::giveBack)
            Take.Kind.KEEP -> {
                spare?.let(pool::giveBack)
                spare = shot
            }
            Take.Kind.MORE -> (shot ?: keep(image))?.let { workbench.add(take.card, it) }
            Take.Kind.NEW, Take.Kind.SILENT, Take.Kind.AFTER_BREAK -> {
                val best = if (take.useKept) spare else shot
                val other = if (take.useKept) shot else spare
                other?.let(pool::giveBack)
                spare = null
                val switches = switches
                listener.onTaken(take, switches)
                workbench.start(take, switches, best!!)
            }
        }
    }

    private fun keep(image: ImageProxy): Shot? = pool.take()?.also { it.fill(image, outline) }

    /** A very coarse look at what is inside the outline. */
    private fun survey(image: ImageProxy): LumaGrid {
        // Camera sensors usually sit sideways in a phone.
        val sideways = image.imageInfo.rotationDegrees % 180 != 0
        val place = outline
        val width = (image.width * if (sideways) place.height else place.width).toInt().coerceAtMost(image.width)
        val height = (image.height * if (sideways) place.width else place.height).toInt().coerceAtMost(image.height)
        val left = (image.width - width) / 2
        val top = (image.height - height) / 2
        val light = image.planes[0]
        return LumaGrid.sample(light.buffer, light.rowStride, left, top, left + width, top + height, sideways)
    }

    private fun blink(image: ImageProxy, time: Long, resting: Long?) {
        val lit = blinker.onPicture(time, resting)
        if (lit != null && pool.room > 1) keep(image)?.let { workbench.addLit(lit, it) }
        val before = blinkingFor
        val now = blinker.card
        if (now == before) return
        blinkingFor = now
        shutter.otherLight = now != null
        onBlink(now != null)
        before?.let(workbench::endLight)
    }

    override fun close() {
        isActive = false
        workbench.close()
    }

    companion object {
        /** The camera delivers its pictures on this thread. */
        val executor: Executor = Executors.newSingleThreadExecutor()

        private const val POOL = 12

        /** Milliseconds after which a card has been left lying. */
        private const val BLINK_AFTER = 300L
    }
}

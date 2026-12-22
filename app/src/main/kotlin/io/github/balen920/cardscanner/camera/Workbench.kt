package io.github.balen920.cardscanner.camera

import android.os.SystemClock
import cardscanner.core.Blinker
import cardscanner.core.CardFrame
import cardscanner.core.Catalog
import cardscanner.core.Examination
import cardscanner.core.Finding
import cardscanner.core.Identifier
import cardscanner.core.Shutter
import cardscanner.core.Switches
import cardscanner.core.Take
import cardscanner.core.Wear
import cardscanner.core.WearMeter
import io.github.balen920.cardscanner.data.ReviewPhotos
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Finds out in the background which cards the pictures show, one after the other, while the camera
 * goes on. If the cards come faster than that, their pictures wait in line.
 */
class Workbench(
    private val pool: ShotPool, private val shutter: Shutter, private val blinker: Blinker, private val photos: ReviewPhotos,
    private val listener: CardListener,
) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor()

    /** Judging the edges takes about as long as reading, and can be done at the same time. */
    private val judge = Executors.newSingleThreadExecutor()

    /** How many pictures wait to be read, including the one that is being read. */
    private val waiting = AtomicInteger()

    /** False until there is a card list to look cards up in. */
    @Volatile var isReady = false
        private set

    private class Job(val take: Take, val switches: Switches, val examination: Examination, val takenAt: Long) {
        val card get() = take.card
        val photo = "${System.currentTimeMillis()}-$card.jpg"
        var photographed = false
        var softness: Float? = null

        /** What went wrong while judging it. That mustn't stop the scanning. */
        var trouble: Throwable? = null
    }

    // Everything below is only touched on the worker's thread.
    private val text = TextReader()
    private var identifier: Identifier? = null

    /** The last few cards. While one is left lying, more may be found out about it. */
    private val jobs = object : LinkedHashMap<Long, Job>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Job>) = size > 8
    }

    /** Starts using a card list. */
    fun use(catalog: Catalog) = work {
        identifier = Identifier(catalog)
        isReady = true
    }

    /** The first picture of a card. */
    fun start(take: Take, switches: Switches, shot: Shot) {
        val takenAt = SystemClock.elapsedRealtime()
        work {
            val job = Job(take, switches, Examination(identifier!!.start(switches.game), switches), takenAt)
            jobs[take.card] = job
            examine(job, shot)
        }
    }

    /** Another picture of the same card. */
    fun add(card: Long, shot: Shot) = work {
        val job = jobs[card]
        if (job == null) pool.giveBack(shot) else examine(job, shot)
    }

    /** A picture of it in other light. */
    fun addLit(card: Long, shot: Shot) = work {
        val job = jobs[card]
        if (job != null) {
            tolerate(job) { job.examination.addLit(shot.picture) }
            if (!job.examination.wantsLight) blinker.enough(card)
        }
        pool.giveBack(shot)
    }

    /** There won't be any more of those. */
    fun endLight(card: Long) = work { jobs[card]?.let(::report) }

    private fun examine(job: Job, shot: Shot) {
        val picture = shot.picture
        val outline = shot.outline
        val frame = shot.frame
        val wear: Future<Wear?>? =
            if (frame == null || job.switches.condition != null) null else judge.submit(Callable { WearMeter.measure(picture, frame) })
        job.examination.add(picture, outline, frame, text::read) { wear?.let { tolerate(job) { it.get() } } }
        val match = job.examination.match
        if (match?.certain != true && job.take.kind.isCard(match) && !job.photographed) {
            photos.save(job.photo, picture, job.examination.upright(frame ?: CardFrame.of(outline)))
            job.photographed = true
        }
        if (frame != null) job.softness = frame.softness(picture)
        pool.giveBack(shot)

        report(job)
        if (match?.isClear == true) shutter.recognized(job.card)
        if (job.examination.wantsMore && waiting.get() == 1) shutter.wantMore(job.card)
        if (job.examination.wantsLight) blinker.ask(job.card)
    }

    private fun report(job: Job) {
        val look = job.examination.look
        val seconds = (SystemClock.elapsedRealtime() - job.takenAt) / 1000f
        val measured = listOfNotNull(
            "%.1f s".format(seconds),
            job.softness?.let { "edges %.1f px".format(it) } ?: "no edges",
            look.wear?.let { "wear ${it.points}" },
            look.mark?.let { if (it) "star" else "dot" },
            look.shine?.let { "shine %.3f / %.3f / %.3f, light %.2f".format(it.whole, it.picture, it.text, it.light) },
            job.examination.shimmer?.let { "stray colors %.3f".format(it) },
            job.trouble?.toString(),
        ).joinToString(", ")
        listener.onFound(job.card, Finding(job.examination.match, look, job.photo), measured)
    }

    private fun <T> tolerate(job: Job, judge: () -> T): T? = try {
        judge()
    } catch (e: RuntimeException) {
        job.trouble = e
        null
    } catch (e: ExecutionException) {
        job.trouble = e.cause
        null
    }

    private fun work(task: () -> Unit) {
        waiting.incrementAndGet()
        try {
            worker.execute {
                task()
                waiting.decrementAndGet()
            }
        } catch (_: RejectedExecutionException) {
            // The camera had one more picture after everything was closed.
        }
    }

    /** Finishes what is waiting, then stops for good. */
    override fun close() {
        worker.execute {
            text.close()
            judge.shutdown()
            listener.onFinished()
        }
        worker.shutdown()
    }
}

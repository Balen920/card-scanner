package io.github.balen920.cardscanner.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cardscanner.core.CardLine
import cardscanner.core.Finding
import cardscanner.core.Intake
import cardscanner.core.InventoryStore
import cardscanner.core.Printing
import cardscanner.core.Switches
import cardscanner.core.Take
import cardscanner.core.Totals
import cardscanner.core.Unknown
import io.github.balen920.cardscanner.CardScannerApp
import io.github.balen920.cardscanner.Feedback
import io.github.balen920.cardscanner.camera.CardListener
import io.github.balen920.cardscanner.camera.FrameAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The batch being scanned, the switches that apply to it, and what the camera finds out about each card. */
class ScanViewModel(application: Application) : AndroidViewModel(application), CardListener {
    private val app = application as CardScannerApp
    private val feedback = Feedback(app, app.prefs)
    val prefs = app.prefs
    val cards = app.cards
    val photos = app.photos

    // What the camera finds and what somebody does by hand happens one after the other. It also
    // finishes when the screen has been closed: a card that made a sound must not get lost.
    private val steps = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var intake: Intake? = null // only used where the inventory is
    val analyzer = FrameAnalyzer(photos, this)

    private class Shown(
        val lines: List<CardLine> = emptyList(), val totals: Totals = Totals(0, 0, 0), val unknowns: List<Unknown> = emptyList(),
        val reading: Int = 0, val count: Int = 0,
    )

    private var shown by mutableStateOf(Shown())

    /** Newest first. */
    val batch: List<CardLine> get() = shown.lines
    val totals: Totals get() = shown.totals

    /** Cards that nobody has recognized yet, also those of earlier batches, newest first. */
    val unknowns: List<Unknown> get() = shown.unknowns

    /** How many cards are still being read. */
    val reading: Int get() = shown.reading

    /** How many cards have been put down since this one. */
    fun cardsSince(line: CardLine): Int = shown.count - line.place

    /** The line of a card worth pulling out, for a few seconds after it was recognized. */
    var pullOut by mutableStateOf<Long?>(null)
        private set

    /** Goes up with every card that counts, and [lastSignal] says what for. */
    var signals by mutableIntStateOf(0)
        private set
    var lastSignal by mutableStateOf(Feedback.Kind.ADDED)
        private set

    /** The numbers behind what is known about the last card. */
    var measured by mutableStateOf("")
        private set

    private var chosen by mutableStateOf(Switches())
    var switches: Switches
        get() = chosen
        set(value) {
            chosen = value
            analyzer.switches = value
        }
    var light by mutableStateOf(false)

    /** Waiting for the last cards to be read, to save the batch. */
    var saving by mutableStateOf(false)
        private set

    /** Brings back what was removed last, as long as nothing else has happened since. */
    private var putBack by mutableStateOf<((Intake) -> Unit)?>(null)
    val canUndo get() = putBack != null || reading > 0 || batch.isNotEmpty() || unknowns.any { it.place > 0 }

    init {
        app.launchLasting(Dispatchers.Main) { for (step in steps) step() }
        viewModelScope.launch { cards.state.mapNotNull { it.catalog }.distinctUntilChanged().collect(analyzer::use) }
        viewModelScope.launch { app.inventoryChanges.collect { change {} } } // new prices, for example
    }

    private fun InventoryStore.intake() = intake ?: Intake(this).also { intake = it }

    /** Makes a change to the batch and shows it. */
    private suspend fun <T> change(block: (Intake) -> T): T {
        val (result, now) = app.readInventory { store ->
            val intake = store.intake()
            block(intake) to Shown(store.batch(), store.batchTotals(), store.unknowns(), intake.reading, intake.count)
        }
        shown = now
        return result
    }

    // --- The camera ------------------------------------------------------------------------------------

    override fun onTaken(take: Take, switches: Switches) {
        val isNew = take.kind == Take.Kind.NEW
        if (isNew) feedback.give(Feedback.Kind.ADDED) // right from here, because people wait for it
        val time = System.currentTimeMillis()
        steps.trySend {
            change { it.take(take.card, take.kind, switches, time) }
            if (isNew) show(Feedback.Kind.ADDED)
        }
    }

    override fun onFound(card: Long, finding: Finding, measured: String) {
        val time = System.currentTimeMillis()
        steps.trySend {
            val (news, valuable) = change {
                it.alertCents = prefs.alertCents
                it.find(card, finding, time) to it.valuable
            }
            this.measured = measured
            when (news) {
                Intake.News.NOTHING -> Unit
                Intake.News.ADDED -> {
                    feedback.give(Feedback.Kind.ADDED)
                    show(Feedback.Kind.ADDED)
                }
                Intake.News.VALUABLE -> {
                    feedback.give(Feedback.Kind.VALUABLE)
                    show(Feedback.Kind.VALUABLE)
                    pointOut(valuable!!.rowId)
                }
            }
        }
    }

    override fun onFinished() {
        steps.close()
    }

    private fun show(kind: Feedback.Kind) {
        putBack = null
        lastSignal = kind
        signals++
    }

    private fun pointOut(row: Long) {
        pullOut = row
        viewModelScope.launch {
            delay(POINT_OUT_FOR)
            if (pullOut == row) pullOut = null
        }
    }

    fun isValuable(line: CardLine) = (line.cents ?: 0) >= prefs.alertCents

    // --- By hand -------------------------------------------------------------------------------------------

    private fun byHand(putBack: ((Intake) -> Unit)? = null, block: (Intake) -> Unit) {
        this.putBack = putBack
        steps.trySend { change(block) }
    }

    /** Adds a card that was looked up by name. */
    fun add(printing: Printing) {
        val now = switches
        byHand { it.add(printing, now, System.currentTimeMillis()) }
    }

    /** Puts back what was just removed, or else takes back the last card. */
    fun undo() {
        val putBack = putBack
        byHand { if (putBack != null) putBack(it) else it.undo() }
    }

    fun update(line: CardLine) = byHand { it.update(line) }

    fun remove(line: CardLine) = byHand(putBack = { it.putBack(line) }) { it.remove(line) }

    /** Says which card one on the review pile is. */
    fun settle(card: Unknown, printing: Printing) = byHand { it.settle(card, printing) }

    fun remove(card: Unknown) = byHand(putBack = { it.putBack(card) }) { it.remove(card) }

    fun discard() = byHand { it.discard() }

    /** Moves the batch into the inventory, once all of its cards have been read. */
    fun save() {
        if (saving) return
        saving = true
        viewModelScope.launch {
            withTimeoutOrNull(LONGEST_WAIT) { snapshotFlow { reading }.first { it == 0 } }
            steps.trySend {
                change { it.save() }
                app.changeInventory { } // the inventory is another screen
                putBack = null
                saving = false
            }
        }
    }

    override fun onCleared() {
        analyzer.close()
        feedback.close()
    }

    private companion object {
        const val POINT_OUT_FOR = 4_000L // milliseconds
        const val LONGEST_WAIT = 10_000L
    }
}

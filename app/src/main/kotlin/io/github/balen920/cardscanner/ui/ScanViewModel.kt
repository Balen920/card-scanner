package io.github.balen920.cardscanner.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cardscanner.core.CardLine
import cardscanner.core.Condition
import cardscanner.core.Finishes
import cardscanner.core.Game
import cardscanner.core.InventoryStore
import cardscanner.core.LANGUAGES
import cardscanner.core.Printing
import cardscanner.core.ScanUpdate
import cardscanner.core.Totals
import io.github.balen920.cardscanner.CardScannerApp
import io.github.balen920.cardscanner.Feedback
import io.github.balen920.cardscanner.camera.FrameAnalyzer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/** The batch being scanned, the switches that apply to it, and what the camera is looking at. */
class ScanViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CardScannerApp
    private val feedback = Feedback(app, app.prefs)
    val prefs = app.prefs
    val cards = app.cards

    // The camera reports from its own thread; handling the reports one by one keeps them in order.
    private val updates = Channel<ScanUpdate>(Channel.UNLIMITED)
    val analyzer = FrameAnalyzer { updates.trySend(it) }

    /** Newest first. */
    var batch by mutableStateOf<List<CardLine>>(emptyList())
        private set
    var totals by mutableStateOf(Totals(0, 0, 0))
        private set

    /** The best idea about a card that hasn't been added yet. */
    var guess by mutableStateOf<String?>(null)
        private set

    /** Goes up with every sound the camera causes, and [lastKind] says which one it was. */
    var signals by mutableIntStateOf(0)
        private set
    var lastKind by mutableStateOf(Feedback.Kind.ADDED)
        private set

    var foil by mutableStateOf(false)
    var condition by mutableStateOf(Condition.NM)
    var language by mutableStateOf(LANGUAGES.first())
    var light by mutableStateOf(false)
    var game by mutableStateOf<Game?>(null)
        private set

    /** The line of the card that is under the camera now. */
    private var current: CardLine? = null

    /** The line that was removed last, as long as nothing else has happened since. */
    private var removed by mutableStateOf<CardLine?>(null)
    val canUndo get() = removed != null || batch.isNotEmpty()

    init {
        viewModelScope.launch { cards.state.mapNotNull { it.catalog }.distinctUntilChanged().collect(analyzer::use) }
        viewModelScope.launch { app.inventoryChanges.collect { refresh() } }
        viewModelScope.launch { for (update in updates) handle(update) }
    }

    private suspend fun refresh() {
        val (lines, sums) = app.readInventory { it.batch() to it.batchTotals() }
        batch = lines
        totals = sums
    }

    private suspend fun handle(update: ScanUpdate) {
        guess = (update as? ScanUpdate.Looking)?.guess
        when (update) {
            is ScanUpdate.Added -> {
                val line = store(update.match.printing, unsure = !update.match.certain)
                current = line
                signal(
                    when {
                        isValuable(line) -> Feedback.Kind.VALUABLE
                        line.unsure -> Feedback.Kind.UNSURE
                        else -> Feedback.Kind.ADDED
                    },
                )
            }
            is ScanUpdate.Corrected -> current?.let { line ->
                val printing = update.match.printing
                val better = app.changeInventory { it.correct(line, printing, Finishes.pick(printing.prices, foil)) }
                current = better
                // It is still under the camera, so there is time to pull it out.
                if (better != null && isValuable(better) && !isValuable(line)) signal(Feedback.Kind.VALUABLE)
            }
            else -> Unit
        }
    }

    private fun signal(kind: Feedback.Kind) {
        lastKind = kind
        signals++
        feedback.give(kind)
    }

    private suspend fun store(printing: Printing, unsure: Boolean): CardLine {
        val price = Finishes.pick(printing.prices, foil)
        removed = null
        return app.changeInventory {
            it.addScan(printing, price, condition, language, unsure, System.currentTimeMillis())
        }
    }

    fun isValuable(line: CardLine) = (line.cents ?: 0) >= prefs.alertCents

    fun chooseGame(choice: Game?) {
        game = choice
        analyzer.game = choice
    }

    /** Adds a card that was looked up by name. */
    fun add(printing: Printing) {
        viewModelScope.launch { store(printing, unsure = false) }
    }

    /** Puts back the line that was just removed, or else takes back the last scan. */
    fun undo() {
        val line = removed
        change { if (line != null) it.putBack(line) else it.undo() }
    }

    fun update(line: CardLine) = change { it.update(line) }

    fun remove(line: CardLine) {
        change { it.remove(line) }
        removed = line
    }

    fun save() = change { it.saveBatch() }

    fun discard() = change { it.discardBatch() }

    private fun change(block: (InventoryStore) -> Unit) {
        current = null // a line somebody touched is no longer corrected automatically
        removed = null
        viewModelScope.launch { app.changeInventory(block) }
    }

    override fun onCleared() {
        analyzer.close()
        feedback.close()
    }
}

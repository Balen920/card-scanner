package io.github.balen920.cardscanner.ui

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cardscanner.core.CardLine
import cardscanner.core.InventoryExport
import cardscanner.core.InventoryFilter
import cardscanner.core.Totals
import io.github.balen920.cardscanner.CardScannerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

/** Everything owned, as far as the filter shows it. */
class InventoryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CardScannerApp
    val cards = app.cards
    val photos = app.photos

    var filter by mutableStateOf(InventoryFilter())

    /** Null until the first look into the inventory. */
    var lines by mutableStateOf<List<CardLine>?>(null)
        private set
    var totals by mutableStateOf(Totals(0, 0, 0))
        private set
    var setNames by mutableStateOf<List<String>>(emptyList())
        private set
    var unsure by mutableStateOf(0)
        private set

    /** The line that was removed last and can still be put back. */
    var removed by mutableStateOf<CardLine?>(null)
        private set

    private class View(val lines: List<CardLine>, val totals: Totals, val setNames: List<String>, val unsure: Int)

    init {
        viewModelScope.launch {
            combine(snapshotFlow { filter }, app.inventoryChanges) { filter, _ -> filter }.collectLatest { filter ->
                val view = app.readInventory {
                    View(
                        it.inventory(filter), it.inventoryTotals(filter), it.setNames(filter.game),
                        it.inventoryTotals(InventoryFilter(unsureOnly = true)).cards,
                    )
                }
                lines = view.lines
                totals = view.totals
                setNames = view.setNames
                unsure = view.unsure
            }
        }
    }

    fun update(line: CardLine) {
        viewModelScope.launch { app.changeInventory { it.update(line) } }
    }

    fun remove(line: CardLine) {
        removed = line
        viewModelScope.launch { app.changeInventory { it.remove(line) } }
    }

    fun forgetRemoved() {
        removed = null
    }

    fun putBack(line: CardLine) {
        removed = null
        viewModelScope.launch { app.changeInventory { it.putBack(line) } }
    }

    /** A name for the spreadsheet that says what is in it: "Magic cards 2026-12-22.xlsx". */
    fun exportName(): String {
        val what = filter.setName ?: filter.game?.title
        val name = listOfNotNull(what, "cards", LocalDate.now().toString()).joinToString(" ")
        return name.filter { it.isLetterOrDigit() || it in " -_." } + ".xlsx"
    }

    /** Writes what is shown now to the place somebody chose. */
    fun export(to: Uri) {
        val shown = lines.orEmpty()
        app.launchLasting {
            val message = try {
                val stream = app.contentResolver.openOutputStream(to, "wt") ?: throw IOException("Can't open the file")
                stream.use { InventoryExport.write(shown, it) }
                "Exported ${count(shown.sumOf { it.qty }, "card")}"
            } catch (_: IOException) {
                "The spreadsheet couldn't be saved. Try another folder."
            }
            withContext(Dispatchers.Main) { Toast.makeText(app, message, Toast.LENGTH_LONG).show() }
        }
    }
}

/** "1 card", "2,310 cards" */
fun count(number: Int, what: String) = "%,d %s".format(number, if (number == 1) what else what + "s")

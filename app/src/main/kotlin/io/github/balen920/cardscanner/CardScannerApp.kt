package io.github.balen920.cardscanner

import android.app.Application
import cardscanner.core.InventoryStore
import io.github.balen920.cardscanner.data.CardList
import io.github.balen920.cardscanner.data.CardListWorker
import io.github.balen920.cardscanner.data.Prefs
import io.github.balen920.cardscanner.data.ReviewPhotos
import io.github.balen920.cardscanner.data.openInventory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class CardScannerApp : Application() {

    val prefs by lazy { Prefs(this) }

    /** Everything that touches the inventory runs here, one thing at a time and in order. */
    private val database: CoroutineDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val inventory by lazy { openInventory(this) }

    /** Goes up whenever the inventory changed, so that open screens can refresh. */
    val inventoryChanges = MutableStateFlow(0)

    /** Pictures of the cards that somebody still has to look at. */
    val photos by lazy { ReviewPhotos(this) }

    val cards by lazy {
        CardList(this, prefs, scope) { catalog -> changeInventory { it.reprice(catalog) } }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        CrashNote.install(this)
        scope.launch {
            cards.load()
            cards.updateIfOld()
        }
        scope.launch { photos.keepOnly(readInventory { it.photos() }) }
        CardListWorker.schedule(this)
    }

    suspend fun <T> readInventory(block: (InventoryStore) -> T): T = withContext(database) { block(inventory) }

    suspend fun <T> changeInventory(block: (InventoryStore) -> T): T {
        val result = readInventory(block)
        inventoryChanges.update { it + 1 }
        return result
    }

    /** For work that has to finish even when the screen that started it is closed. */
    fun launchLasting(on: CoroutineDispatcher = Dispatchers.Default, block: suspend () -> Unit) {
        scope.launch(on) { block() }
    }
}

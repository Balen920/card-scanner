package io.github.balen920.cardscanner.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cardscanner.core.Game
import cardscanner.core.InventoryExport
import cardscanner.core.InventoryFilter
import cardscanner.core.Sort
import io.github.balen920.cardscanner.R

/** Everything owned: search it, narrow it down, see what it is worth, and export what is shown. */
@Composable
fun InventoryScreen(model: InventoryViewModel, alertCents: Int, onBack: () -> Unit) {
    val list by model.cards.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Long?>(null) }
    val filter = model.filter
    val lines = model.lines
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(InventoryExport.MIME_TYPE)) { place ->
        if (place != null) model.export(place)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            ScreenTop("Inventory", onBack) {
                TextButton(onClick = { save.launch(model.exportName()) }, enabled = !lines.isNullOrEmpty()) {
                    val ink = Color.White.copy(alpha = if (lines.isNullOrEmpty()) 0.45f else 1f)
                    Symbol(R.drawable.ic_download, null, Modifier.size(20.dp), ink)
                    Spacer(Modifier.width(6.dp))
                    Text("Export", color = ink)
                }
            }
            WorthOf(model.totals, list.catalog, Modifier.fillMaxWidth().background(Palette.Felt).padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            OutlinedTextField(
                filter.text, { model.filter = filter.copy(text = it) },
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), singleLine = true,
                placeholder = { Text("Name, set or number") },
                leadingIcon = { Symbol(R.drawable.ic_search, null) },
                trailingIcon = if (filter.text.isEmpty()) null else ({
                    IconButton(onClick = { model.filter = filter.copy(text = "") }) { Symbol(R.drawable.ic_close, "Clear") }
                }),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Choice(
                    filter.game, listOf(null) + Game.entries, { it?.title ?: "All games" },
                    { model.filter = filter.copy(game = it, setName = null) }, changed = filter.game != null,
                )
                Choice(
                    filter.setName, listOf(null) + model.setNames, { it ?: "All sets" },
                    { model.filter = filter.copy(setName = it) }, changed = filter.setName != null,
                )
                Choice(filter.sort, Sort.entries, { it.title }, { model.filter = filter.copy(sort = it) }, changed = false)
                if (model.unsure > 0 || filter.unsureOnly) {
                    FilterChip(
                        selected = filter.unsureOnly, onClick = { model.filter = filter.copy(unsureOnly = !filter.unsureOnly) },
                        label = { Text("Needs a look (${model.unsure})") },
                        leadingIcon = { Symbol(R.drawable.ic_help, null, Modifier.size(18.dp), lookColor()) },
                    )
                }
            }
            when {
                lines == null -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                lines.isEmpty() && filter.copy(sort = Sort.RECENT) == InventoryFilter() -> Hint(
                    "Nothing here yet", "Scan some cards, then save the batch. Saved cards are kept here with their current prices.", null,
                ) {}
                lines.isEmpty() -> Hint("No cards match", "Try fewer words, or look in every game and set.", "Show everything") {
                    model.filter = InventoryFilter(sort = filter.sort)
                }
                else -> LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).imePadding(),
                    contentPadding = if (model.removed == null) WindowInsets.navigationBars.asPaddingValues() else PaddingValues(0.dp),
                ) {
                    items(lines, key = { it.rowId }) { line ->
                        CardRow(line, valuable = (line.cents ?: 0) >= alertCents) { open = line.rowId }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
            model.removed?.let { line ->
                Row(
                    Modifier.fillMaxWidth().background(Palette.Felt).navigationBarsPadding().padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Removed ${line.name}", Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { model.putBack(line) }) { Text("Put back", color = Color.White) }
                }
            }
        }
    }
    DisposableEffect(model) { onDispose { model.forgetRemoved() } }

    if (open != null) {
        val line = lines?.firstOrNull { it.rowId == open }
        if (line == null) {
            LaunchedEffect(open) { open = null }
        } else {
            CardSheet(
                line, line.photo?.let(model.photos::file), list.catalog, onChange = model::update, onChoose = {},
                onRemove = { model.remove(line); open = null }, onDone = { open = null }, onDismiss = { open = null },
            )
        }
    }
}

@Composable
private fun Hint(title: String, text: String, button: String?, onClick: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 24.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(4.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        if (button != null) TextButton(onClick, Modifier.padding(top = 8.dp)) { Text(button) }
    }
}

package io.github.balen920.cardscanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cardscanner.core.CardLine
import cardscanner.core.Catalog
import cardscanner.core.Condition
import cardscanner.core.Finishes
import cardscanner.core.InventoryExport
import cardscanner.core.LANGUAGES
import cardscanner.core.Printing
import cardscanner.core.formatCents
import coil.compose.AsyncImage
import io.github.balen920.cardscanner.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Everything about one line of the batch or inventory, with the other printings to choose from.
 * Choosing one is all there is to do, so [onDone] follows. Without a [line] it only looks a card up
 * by name: any card, or one that wasn't recognized, of which there is a [photo].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardSheet(
    line: CardLine?, photo: File?, catalog: Catalog?, onChange: (CardLine) -> Unit, onChoose: (Printing) -> Unit,
    onRemove: () -> Unit, onDone: () -> Unit, onDismiss: () -> Unit,
) {
    var query by remember(line?.rowId, photo) { mutableStateOf("") }
    val printings by produceState<List<Printing>?>(null, query, line?.name, catalog) {
        value = if (catalog == null) null else withContext(Dispatchers.Default) { find(catalog, line, query) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            if (photo != null) {
                item(key = "photo") {
                    var large by remember(photo) { mutableStateOf(false) } // large enough to read the small print
                    val size =
                        if (large) Modifier.fillMaxWidth().padding(horizontal = 16.dp).aspectRatio(63f / 88)
                        else Modifier.width(186.dp).height(260.dp)
                    Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
                        CardPhoto(photo, size.clickable(onClickLabel = if (large) "Make it smaller" else "Make it larger") { large = !large })
                    }
                }
            }
            if (line != null) item(key = "details") { Details(line, catalog, onChange, onRemove, onDone) }
            item(key = "search") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (line != null) "Other printings" else if (photo != null) "Which card is this?" else "Find a card",
                            Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        )
                        if (line == null && photo != null) TextButton(onRemove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    }
                    OutlinedTextField(
                        query, { query = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
                        placeholder = { Text(if (line == null) "Card name" else "Or look for another card") },
                        leadingIcon = { Symbol(R.drawable.ic_search, null) },
                        trailingIcon = if (query.isEmpty()) null else ({
                            IconButton(onClick = { query = "" }) { Symbol(R.drawable.ic_close, "Clear") }
                        }),
                    )
                }
            }
            val found = printings.orEmpty()
            if (printings != null && found.isEmpty() && (query.isNotBlank() || line != null)) {
                item(key = "none") {
                    Text(
                        "No card with that name. Check the spelling, or try just one word of it.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(found, key = { it.id }) { printing ->
                PrintingRow(printing, named = query.isNotBlank() || printing.name.display != line?.name, chosen = printing.id == line?.cardId) {
                    if (line == null) onChoose(printing) else onChange(line.withPrinting(printing, Finishes.closest(printing.prices, line.finish)))
                    onDone()
                }
            }
        }
    }
}

/** Printings of the names being typed, or else of this card and the ones that share its name. */
private fun find(catalog: Catalog, line: CardLine?, query: String): List<Printing> {
    val names = when {
        query.isNotBlank() -> catalog.suggest(query, 12)
        line != null -> catalog.printing(line.cardId)?.name?.let(catalog::related) ?: catalog.suggest(line.name, 3)
        else -> emptyList()
    }
    return names.flatMap { name -> catalog.printingsOf(name).sortedByDescending { it.set.released } }.take(400)
}

@Composable
private fun Details(
    line: CardLine, catalog: Catalog?, onChange: (CardLine) -> Unit, onRemove: () -> Unit, onDone: () -> Unit,
) {
    val links = LocalUriHandler.current
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(line.name, style = MaterialTheme.typography.headlineSmall)
                Text("${line.setName} ${line.number}".trim(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Text(formatCents(line.cents), style = Type.total)
        }
        if (line.unsure) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(R.drawable.ic_help, null, Modifier.size(22.dp), lookColor())
                Spacer(Modifier.width(8.dp))
                Text("This printing is a guess", Modifier.weight(1f), color = lookColor(), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = {
                    onChange(line.settled())
                    onDone()
                }) { Text("It's right") }
            }
        }
        val prices = catalog?.printing(line.cardId)?.prices.orEmpty()
        if (prices.size > 1) {
            Chips {
                for (price in prices) {
                    FilterChip(
                        selected = price.finish == line.finish, onClick = { onChange(line.withFinish(price)) },
                        label = { Text("${price.finish} ${formatCents(price.cents)}") },
                    )
                }
            }
            if (line.finishGuessed) Guess("The finish is the camera's guess. Tap one to set it.")
        }
        Chips {
            for (condition in Condition.entries) {
                FilterChip(
                    selected = condition == line.condition, onClick = { onChange(line.withCondition(condition)) },
                    label = { Text(if (condition == line.condition) condition.title else condition.short) },
                )
            }
        }
        if (line.conditionGuessed) Guess("The condition is a guess from the edges of the front. Tap one to set it.")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Choice(line.language, LANGUAGES, { it }, { onChange(line.copy(language = it)) }, changed = line.language != LANGUAGES.first())
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { onChange(line.copy(qty = line.qty - 1)) }, enabled = line.qty > 1) {
                Symbol(R.drawable.ic_remove, "One copy fewer")
            }
            Text("${line.qty}", Modifier.width(40.dp), style = Type.price, textAlign = TextAlign.Center)
            IconButton(onClick = { onChange(line.copy(qty = line.qty + 1)) }) { Symbol(R.drawable.ic_add, "One copy more") }
        }
        Row {
            TextButton(onRemove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { links.openUri(InventoryExport.productUrl(line.cardId)) }) { Text("See it on TCGplayer") }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun Guess(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Chips(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun PrintingRow(printing: Printing, named: Boolean, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            "https://tcgplayer-cdn.tcgplayer.com/product/${printing.id}_200w.jpg", null,
            Modifier.width(64.dp).height(89.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            if (named) Text(printing.name.display, style = MaterialTheme.typography.titleSmall)
            Text(printing.set.name, style = if (named) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall)
            Text(
                listOfNotNull(
                    printing.number.ifEmpty { null }, printing.variant.ifEmpty { null },
                    printing.set.year.takeIf { it > 0 }?.toString(),
                ).joinToString(", "),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(formatCents(Finishes.pick(printing.prices, foil = false)?.cents), style = Type.price)
            if (chosen) Symbol(R.drawable.ic_check, "Chosen", Modifier.size(20.dp))
        }
    }
}

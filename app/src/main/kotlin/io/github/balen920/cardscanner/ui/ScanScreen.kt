package io.github.balen920.cardscanner.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cardscanner.core.CardLine
import cardscanner.core.Catalog
import cardscanner.core.Condition
import cardscanner.core.Game
import cardscanner.core.LANGUAGES
import cardscanner.core.Totals
import cardscanner.core.formatCents
import io.github.balen920.cardscanner.Feedback
import io.github.balen920.cardscanner.R
import io.github.balen920.cardscanner.camera.CardCamera
import io.github.balen920.cardscanner.camera.Outline
import io.github.balen920.cardscanner.data.CardList
import java.io.File

private sealed interface Sheet {
    data class Edit(val rowId: Long) : Sheet
    data class LookUp(val rowId: Long) : Sheet
    data object Find : Sheet
}

/** A card that needs a look: it wasn't recognized, or which printing it is is a guess. */
private class Doubt(val place: Int, val photo: String?, val title: String, val text: String, val sheet: Sheet)

private fun ScanViewModel.doubts(): List<Doubt> {
    fun number(place: Int) = if (place > 0) "card $place" else "from an earlier batch"
    val lines = batch.filter { it.unsure }.map { Doubt(it.place, it.photo, it.name, "${it.details()}, ${number(it.place)}", Sheet.Edit(it.rowId)) }
    val others = unknowns.map { Doubt(it.place, it.photo, "Not recognized", number(it.place).replaceFirstChar(Char::uppercase), Sheet.LookUp(it.rowId)) }
    return (lines + others).sortedByDescending { it.place }
}

/** The camera, the card that was just added in large type, and the batch below it. */
@Composable
fun ScanScreen(model: ScanViewModel, onInventory: () -> Unit, onSettings: () -> Unit) {
    val list by model.cards.state.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }

    // Nothing should be added behind an open sheet.
    val covered = sheet != null || confirming || discarding || model.saving
    LaunchedEffect(covered) { model.analyzer.isActive = !covered }
    KeepScreenOn()
    val doubts = model.doubts()
    LaunchedEffect(doubts.isEmpty()) { if (doubts.isEmpty()) reviewing = false } // all of them have been looked at

    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Felt)) {
        val cameraHeight = minOf(maxWidth * 4 / 3, maxHeight * 0.46f)
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            TopBar(model.totals, list.catalog, onInventory, onSettings)
            val area = Modifier.fillMaxWidth().height(cameraHeight)
            // Reading the card list takes a moment; the camera can already start meanwhile.
            val opening = list.loading && hasCamera(LocalContext.current)
            if (list.catalog != null || opening) CameraWithPermission(model, area) else CardListNotice(list, model.cards, area)
            Switches(model)
            Surface(Modifier.weight(1f).fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
                Column {
                    if (reviewing) {
                        ReviewPile(model, doubts, Modifier.weight(1f), onOpen = { sheet = it }, onClose = { reviewing = false })
                    } else {
                        Batch(
                            model, doubts.size, Modifier.weight(1f), onOpen = { sheet = it }, onReview = { reviewing = true },
                            onDiscard = { discarding = true },
                        )
                    }
                    BottomBar(
                        model, onFind = { sheet = Sheet.Find },
                        onSave = { if (model.batch.any { it.unsure } || model.unknowns.any { it.place > 0 }) confirming = true else model.save() },
                    )
                }
            }
        }
    }

    sheet?.let { open ->
        // While going through the review pile, the next card follows by itself.
        val at = doubts.indexOfFirst { it.sheet == open }
        val next = if (reviewing && at >= 0) doubts.getOrNull(at + 1)?.sheet else null
        OpenSheet(model, open, list.catalog, onDone = { sheet = next }, onDismiss = { sheet = null })
    }
    if (discarding) {
        val cards = model.totals.cards + model.unknowns.count { it.place > 0 } + model.reading
        DiscardQuestion(cards, onDiscard = { discarding = false; reviewing = false; model.discard() }, onDismiss = { discarding = false })
    }
    if (confirming) {
        SaveQuestion(
            unrecognized = model.unknowns.count { it.place > 0 }, guessed = model.batch.filter { it.unsure }.sumOf { it.qty },
            onSave = { confirming = false; reviewing = false; model.save() }, onCheck = { confirming = false; reviewing = true },
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun OpenSheet(model: ScanViewModel, open: Sheet, catalog: Catalog?, onDone: () -> Unit, onDismiss: () -> Unit) {
    val line = if (open is Sheet.Edit) model.batch.firstOrNull { it.rowId == open.rowId } else null
    val unknown = if (open is Sheet.LookUp) model.unknowns.firstOrNull { it.rowId == open.rowId } else null
    if (line == null && unknown == null && open != Sheet.Find) {
        LaunchedEffect(open) { onDismiss() } // it is gone meanwhile
        return
    }
    CardSheet(
        line, (line?.photo ?: unknown?.photo)?.let(model.photos::file), catalog, onChange = model::update,
        onChoose = { if (unknown == null) model.add(it) else model.settle(unknown, it) },
        onRemove = {
            if (line != null) model.remove(line)
            if (unknown != null) model.remove(unknown)
            onDone()
        },
        onDone = onDone, onDismiss = onDismiss,
    )
}

@Composable
private fun DiscardQuestion(cards: Int, onDiscard: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Discard ${count(cards, "card")}?") },
    text = { Text("They won't be added to your inventory.") },
    confirmButton = { TextButton(onDiscard) { Text("Discard", color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onDismiss) { Text("Keep") } },
)

@Composable
private fun SaveQuestion(unrecognized: Int, guessed: Int, onSave: () -> Unit, onCheck: () -> Unit, onDismiss: () -> Unit) {
    val left = when (unrecognized) {
        0 -> null
        1 -> "1 wasn't recognized. It stays on the review pile until you look it up."
        else -> "$unrecognized weren't recognized. They stay on the review pile until you look them up."
    }
    val guesses = when (guessed) {
        0 -> null
        1 -> "For 1, the printing is a guess, so its price may be off. You can also check it later in the inventory."
        else -> "For $guessed, the printing is a guess, so their prices may be off. You can also check them later in the inventory."
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(needALook(unrecognized + guessed)) },
        text = { Text(listOfNotNull(left, guesses).joinToString("\n\n")) },
        confirmButton = { TextButton(onSave) { Text("Save anyway") } },
        dismissButton = { TextButton(onCheck) { Text("Check them") } },
    )
}

private fun needALook(cards: Int) = if (cards == 1) "1 card needs a look" else "$cards cards need a look"

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun TopBar(totals: Totals, catalog: Catalog?, onInventory: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WorthOf(totals, catalog, Modifier.weight(1f))
        IconButton(onClick = onInventory) { Symbol(R.drawable.ic_inventory_2, "Inventory", tint = Color.White) }
        IconButton(onClick = onSettings) { Symbol(R.drawable.ic_tune, "Settings", tint = Color.White) }
    }
}

// --- The camera -------------------------------------------------------------------------------------

@Composable
private fun CameraWithPermission(model: ScanViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var granted by remember { mutableStateOf(hasCamera(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) { // it can be allowed in the system settings, too
        granted = hasCamera(context)
        onPauseOrDispose { }
    }
    if (granted) {
        Camera(model, modifier)
        return
    }
    Notice(
        "The scanner needs the camera to see your cards. Pictures never leave this phone.",
        "Allow camera", modifier,
    ) {
        if (activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true) {
            ask.launch(Manifest.permission.CAMERA)
        } else {
            // After a second "no", Android only lets people change their mind in the settings.
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }
    }
}

private fun hasCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
private fun Camera(model: ScanViewModel, modifier: Modifier) {
    var hasLight by remember { mutableStateOf(false) }
    var broken by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { // the app that was using the camera may be done with it
        broken = false
        onPauseOrDispose { }
    }
    LaunchedEffect(hasLight, model.prefs.blink) { model.analyzer.mayBlink = hasLight && model.prefs.blink }
    if (broken) {
        Notice("The camera can't be opened. Close other apps that use it, then come back.", null, modifier) {}
        return
    }
    Box(modifier.clipToBounds()) {
        CardCamera(
            model.analyzer, model.light, model.prefs.zoom, onReady = { hasLight = it }, onProblem = { broken = true },
            Modifier.fillMaxSize(),
        )
        CardOutline(model, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasLight) {
                RoundAction(null, onClick = { model.light = !model.light }) {
                    if (model.light) {
                        Symbol(R.drawable.ic_flashlight_on, "Turn the light off", tint = Palette.Marigold)
                    } else {
                        Symbol(R.drawable.ic_flashlight_off, "Turn the light on", tint = Color.White)
                    }
                }
            }
            RoundAction("Change the zoom", onClick = { model.prefs.zoom = ZOOMS.firstOrNull { it > model.prefs.zoom } ?: ZOOMS.first() }) {
                Text(
                    "${model.prefs.zoom.toString().removeSuffix(".0")}×", color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        if (model.reading > 1) { // a single one is done in a moment
            Text(
                "Reading ${model.reading} cards", Modifier.align(Alignment.BottomCenter).padding(12.dp)
                    .background(Palette.Felt.copy(alpha = 0.85f), RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = 5.dp),
                color = Color.White, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private val ZOOMS = listOf(1f, 1.5f, 2f, 3f)

@Composable
private fun RoundAction(label: String?, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(48.dp).background(Palette.Felt.copy(alpha = 0.7f), CircleShape).clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Shows where to put the card, and flashes when one was taken. */
@Composable
private fun CardOutline(model: ScanViewModel, modifier: Modifier) {
    val flash = remember { Animatable(0f) }
    val before = remember { model.signals } // nothing to show when coming back from another screen
    LaunchedEffect(model.signals) {
        if (model.signals != before) {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(500))
        }
    }
    val signal = when (model.lastSignal) {
        Feedback.Kind.ADDED -> Color(0xFF7FE3C6)
        Feedback.Kind.VALUABLE -> Palette.Marigold
    }
    Canvas(modifier.onSizeChanged { model.analyzer.outline = place(it.width.toFloat(), it.height.toFloat()).second }) {
        val card = place(size.width, size.height).first
        val corner = CornerRadius(card.width * 0.048f)
        val around = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addRoundRect(RoundRect(card, corner))
        }
        drawPath(around, Palette.Felt.copy(alpha = 0.5f))
        drawRoundRect(
            color = lerp(Color.White, signal, flash.value), topLeft = card.topLeft, size = card.size,
            cornerRadius = corner, style = Stroke((2 + 7 * flash.value).dp.toPx()),
        )
    }
}

/** The outline on the screen, and which part of the camera picture that is. */
private fun place(width: Float, height: Float): Pair<Rect, Outline> {
    val cardHeight = minOf(height * 0.94f, width * 0.94f / CARD_SHAPE)
    val cardWidth = cardHeight * CARD_SHAPE
    // The picture is 3 wide and 4 high, enlarged until it covers the whole area.
    val scale = maxOf(width / 3, height / 4)
    val card = Rect(Offset((width - cardWidth) / 2, (height - cardHeight) / 2), Size(cardWidth, cardHeight))
    return card to Outline(cardWidth / (3 * scale), cardHeight / (4 * scale))
}

private const val CARD_SHAPE = 63f / 88f // millimeters

@Composable
private fun CardListNotice(list: CardList.State, cards: CardList, modifier: Modifier) {
    val progress = list.progress
    when {
        list.loading -> Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) }
        progress != null -> Column(
            modifier.padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Getting the card list and today's prices", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            LinearProgressIndicator(
                progress = { progress }, Modifier.fillMaxWidth(), color = Color.White, trackColor = Color.White.copy(alpha = 0.25f),
            )
        }
        else -> Notice(
            list.problem ?: "The card list isn't on this phone yet. After this one download, scanning works without a connection.",
            "Download the card list", modifier, onClick = cards::startUpdate,
        )
    }
}

@Composable
private fun Notice(text: String, button: String?, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.padding(horizontal = 32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = Color.White, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (button != null) {
            Spacer(Modifier.height(18.dp))
            Button(onClick, colors = ButtonDefaults.buttonColors(containerColor = Palette.Paper, contentColor = Palette.Ink)) { Text(button) }
        }
    }
}

// --- Switches ----------------------------------------------------------------------------------------

/** What applies to every card from now on. Anything that isn't the usual choice stands out. */
@Composable
private fun Switches(model: ScanViewModel) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val now = model.switches
        Choice(
            now.game, listOf(null) + Game.entries, { it?.title ?: "Any game" }, { model.switches = now.copy(game = it) },
            changed = now.game != null, onFelt = true,
        )
        Choice(
            now.foil, listOf(null, true, false), { if (it == null) "Automatic" else if (it) "All foil" else "No foil" },
            { model.switches = now.copy(foil = it) }, changed = now.foil != null, onFelt = true,
            short = { if (it == null) "Auto foil" else if (it) "All foil" else "No foil" },
        )
        Choice(
            now.condition, listOf(null) + Condition.entries, { it?.title ?: "Automatic" }, { model.switches = now.copy(condition = it) },
            changed = now.condition != null, onFelt = true, short = { it?.short ?: "Auto condition" },
        )
        Choice(
            now.language, LANGUAGES, { it }, { model.switches = now.copy(language = it) },
            changed = now.language != LANGUAGES.first(), onFelt = true,
        )
    }
}

// --- The batch ---------------------------------------------------------------------------------------

@Composable
private fun Batch(
    model: ScanViewModel, doubts: Int, modifier: Modifier, onOpen: (Sheet) -> Unit, onReview: () -> Unit, onDiscard: () -> Unit,
) {
    val state = rememberLazyListState()
    LaunchedEffect(model.signals) { state.scrollToItem(0) }

    // On top is the card that was put down last, or one that should be pulled out right now.
    val lines = model.batch
    val top = lines.firstOrNull { it.rowId == model.pullOut } ?: lines.firstOrNull()
    val unknown = model.unknowns.firstOrNull { it.place > (lines.firstOrNull()?.place ?: 0) }?.takeIf { model.pullOut == null }
    val rest = if (unknown == null) lines.filter { it !== top } else lines

    LazyColumn(modifier, state) {
        when {
            unknown != null -> item(key = "last") { LastUnknown(model.photos.file(unknown.photo)) { onOpen(Sheet.LookUp(unknown.rowId)) } }
            top != null -> item(key = "last") {
                LastCard(top, model.isValuable(top), if (top.rowId == model.pullOut) model.cardsSince(top) else 0) { onOpen(Sheet.Edit(top.rowId)) }
            }
            else -> item(key = "empty") { EmptyBatch() }
        }
        if (model.prefs.measurements && model.measured.isNotEmpty()) {
            item(key = "measured") {
                Text(
                    model.measured, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (doubts > 0) item(key = "review") { ReviewEntry(doubts, onReview) }
        items(rest, key = { it.rowId }) { line ->
            CardRow(line, model.isValuable(line)) { onOpen(Sheet.Edit(line.rowId)) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (top != null || unknown != null) {
            item(key = "discard") { TextButton(onDiscard, Modifier.padding(4.dp)) { Text("Discard this batch") } }
        }
    }
}

@Composable
private fun ReviewEntry(cards: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(R.drawable.ic_help, null, Modifier.size(22.dp), lookColor())
        Spacer(Modifier.width(10.dp))
        Text(needALook(cards), Modifier.weight(1f), color = lookColor(), style = MaterialTheme.typography.titleSmall)
        Text("Look", color = lookColor(), style = MaterialTheme.typography.labelLarge)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** Everything that needs a look, with the pictures that were taken. */
@Composable
private fun ReviewPile(model: ScanViewModel, doubts: List<Doubt>, modifier: Modifier, onOpen: (Sheet) -> Unit, onClose: () -> Unit) {
    LazyColumn(modifier) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(needALook(doubts.size), Modifier.weight(1f), color = lookColor(), style = MaterialTheme.typography.titleSmall)
                TextButton(onClose) { Text("Show all") }
            }
        }
        items(doubts, key = { it.sheet.toString() }) { doubt ->
            ReviewRow(doubt.photo?.let(model.photos::file), doubt.title, doubt.text) { onOpen(doubt.sheet) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun BottomBar(model: ScanViewModel, onFind: () -> Unit, onSave: () -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(model::undo, enabled = model.canUndo) { Text("Undo", maxLines = 1) }
        TextButton(onFind) { Text("Find", maxLines = 1) }
        Spacer(Modifier.weight(1f))
        Button(onSave, enabled = !model.saving && (model.batch.isNotEmpty() || model.reading > 0)) {
            val cards = model.totals.cards + model.reading
            Text(if (model.saving) "Saving" else if (cards == 0) "Save" else "Save ${count(cards, "card")}", maxLines = 1)
        }
    }
}

@Composable
private fun EmptyBatch() {
    Column(Modifier.padding(16.dp)) {
        Text("Put a card inside the outline", style = Type.lastName)
        Spacer(Modifier.height(4.dp))
        Text(
            "At the beep, put the next one on top. Which cards they are is worked out while you go on.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Nothing happens? Tap the picture to focus. If it stays blurry, zoom in and hold the phone higher.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * The card that was put down last, large enough to read while looking at the table. If it should be
 * pulled out and others lie on it by now, it says how many cards [ago] that was.
 */
@Composable
private fun LastCard(line: CardLine, valuable: Boolean, ago: Int, onClick: () -> Unit) {
    val back by animateColorAsState(if (valuable) Palette.Marigold else MaterialTheme.colorScheme.background, label = "last card")
    val ink = if (valuable) Palette.Ink else MaterialTheme.colorScheme.onBackground
    Row(
        Modifier.fillMaxWidth().background(back).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(line.name, color = ink, style = Type.lastName, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (ago > 0) Text("${count(ago, "card")} ago", color = ink, style = MaterialTheme.typography.titleLarge)
            Text(
                line.details(), color = ink.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (line.unsure) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    val look = if (valuable) Palette.Indigo else lookColor()
                    Symbol(R.drawable.ic_help, null, Modifier.size(20.dp), look)
                    Spacer(Modifier.width(5.dp))
                    Text("The printing is a guess", color = look, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (line.cents == null) {
                Text("No price", color = ink, style = Type.lastName)
            } else {
                Text(formatCents(line.cents), color = ink, style = Type.lastPrice, maxLines = 1)
            }
            if (line.qty > 1) Text("${line.qty} copies", color = ink.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The card that was put down last wasn't recognized. That can wait. */
@Composable
private fun LastUnknown(photo: File, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardPhoto(photo, Modifier.width(60.dp).height(84.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Not recognized", color = lookColor(), style = Type.lastName)
            Text(
                "Its picture waits on the review pile, so go on.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

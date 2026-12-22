package io.github.balen920.cardscanner.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cardscanner.core.CardLine
import cardscanner.core.Catalog
import cardscanner.core.Condition
import cardscanner.core.LANGUAGES
import cardscanner.core.Totals
import cardscanner.core.formatCents
import coil.compose.AsyncImage
import io.github.balen920.cardscanner.R
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle

/** "Kaladesh 235, looks Foil, Lightly Played": where the card is from, then only what is unusual about this copy. */
fun CardLine.details(): String = listOfNotNull(
    "$setName $number".trim(),
    variant.ifEmpty { null },
    finish.takeIf { it != "Normal" }?.let { if (finishGuessed) "looks $it" else it },
    condition.takeIf { it != Condition.NM }?.title?.let { if (conditionGuessed) "looks $it" else it },
    language.takeIf { it != LANGUAGES.first() }?.let { "$it, priced as English" },
).joinToString(", ")

/** The color for things that need a look, readable on light and dark backgrounds. */
@Composable
fun lookColor(): Color = if (isSystemInDarkTheme()) Palette.IndigoOnDark else Palette.Indigo

@Composable
fun Symbol(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier, tint: Color? = null) {
    if (tint == null) {
        Icon(painterResource(icon), description, modifier)
    } else {
        Icon(painterResource(icon), description, modifier, tint)
    }
}

/** A price; on a marigold tag when the card is worth pulling out. */
@Composable
fun PriceTag(text: String, valuable: Boolean) {
    if (valuable) {
        Text(
            text, Modifier.background(Palette.Marigold, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp),
            color = Palette.Ink, style = Type.price,
        )
    } else {
        Text(text, style = Type.price)
    }
}

/** One card in a list, in a batch with its number in the stack. */
@Composable
fun CardRow(line: CardLine, valuable: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (line.place > 0) {
            Text(
                "${line.place}", Modifier.widthIn(min = 34.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(line.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                line.details(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (line.unsure) {
            Spacer(Modifier.width(8.dp))
            Symbol(R.drawable.ic_help, "The printing is a guess", Modifier.size(22.dp), lookColor())
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            val total = line.totalCents
            PriceTag(if (total == null) formatCents(null as Int?) else formatCents(total), valuable)
            if (line.qty > 1) {
                Text(
                    if (line.cents == null) "${line.qty} copies" else "${line.qty} at ${formatCents(line.cents)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** The picture that was taken of a card somebody has to look at. */
@Composable
fun CardPhoto(file: File, modifier: Modifier = Modifier) = AsyncImage(
    file, "The picture that was taken", modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    contentScale = ContentScale.Fit,
)

/** One card that needs a look. */
@Composable
fun ReviewRow(photo: File?, title: String, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (photo != null) CardPhoto(photo, Modifier.width(60.dp).height(84.dp)) else Spacer(Modifier.width(60.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A chip that opens a short list. [changed] marks a choice that differs from the usual one. */
@Composable
fun <T> Choice(
    current: T, options: List<T>, label: (T) -> String, onChoose: (T) -> Unit, changed: Boolean,
    onFelt: Boolean = false, short: (T) -> String = label,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = changed,
            onClick = { open = true },
            label = { Text(short(current), maxLines = 1) },
            trailingIcon = { Symbol(R.drawable.ic_keyboard_arrow_down, null, Modifier.size(18.dp)) },
            colors = if (onFelt) feltChipColors() else FilterChipDefaults.filterChipColors(),
            border = if (onFelt) feltChipBorder(changed) else FilterChipDefaults.filterChipBorder(enabled = true, selected = changed),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in options) {
                DropdownMenuItem(
                    text = { Text(label(option), style = MaterialTheme.typography.bodyLarge) },
                    onClick = {
                        open = false
                        onChoose(option)
                    },
                    trailingIcon = if (option == current) ({ Symbol(R.drawable.ic_check, "Chosen") }) else null,
                )
            }
        }
    }
}

@Composable
fun feltChipColors() = FilterChipDefaults.filterChipColors(
    labelColor = Color.White, iconColor = Color.White,
    selectedContainerColor = Palette.Paper, selectedLabelColor = Palette.Ink,
    selectedLeadingIconColor = Palette.Ink, selectedTrailingIconColor = Palette.Ink,
)

@Composable
fun feltChipBorder(selected: Boolean) = FilterChipDefaults.filterChipBorder(
    enabled = true, selected = selected, borderColor = Color.White.copy(alpha = 0.45f),
)

/** What the cards are worth together, how many they are, and a warning when the prices are old. */
@Composable
fun WorthOf(totals: Totals, catalog: Catalog?, modifier: Modifier = Modifier) {
    val count = count(totals.cards, "card") + if (totals.unpriced > 0) ", ${totals.unpriced} without a price" else ""
    val old = catalog?.let(::pricesFrom)?.takeIf { it < Instant.now().minus(Duration.ofDays(7)) }
    Column(modifier) {
        Text(formatCents(totals.cents), color = Color.White, style = Type.total, maxLines = 1)
        Text(
            count, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (old != null) {
            Text("Prices are from ${readable(old, withTime = false)}", color = Palette.Marigold, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** When the prices were collected. */
fun pricesFrom(catalog: Catalog): Instant? = try {
    Instant.parse(catalog.builtAt)
} catch (_: DateTimeParseException) {
    null
}

/** "Dec 21, 2026", in the phone's language and time zone. */
fun readable(time: Instant, withTime: Boolean): String {
    val style = FormatStyle.MEDIUM
    val format = if (withTime) DateTimeFormatter.ofLocalizedDateTime(style, FormatStyle.SHORT) else DateTimeFormatter.ofLocalizedDate(style)
    return format.format(time.atZone(ZoneId.systemDefault()))
}

/** The green top of the inventory and settings screens. */
@Composable
fun ScreenTop(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(Palette.Felt).statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onBack) { Symbol(R.drawable.ic_arrow_back, "Back to the scanner", tint = Color.White) }
        Text(title, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleLarge)
        actions()
    }
}

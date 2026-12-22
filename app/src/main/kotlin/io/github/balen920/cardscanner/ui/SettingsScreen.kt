package io.github.balen920.cardscanner.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cardscanner.core.formatCents
import cardscanner.core.parseDollars
import io.github.balen920.cardscanner.BuildConfig
import io.github.balen920.cardscanner.CrashNote
import io.github.balen920.cardscanner.data.CardList
import io.github.balen920.cardscanner.data.Prefs

@Composable
fun SettingsScreen(prefs: Prefs, cards: CardList, onBack: () -> Unit) {
    val list by cards.state.collectAsStateWithLifecycle()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            ScreenTop("Settings", onBack)
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                CrashReport()
                AlertPrice(prefs)
                Toggle("Sounds", "One when a card was taken, another when it is worth pulling out", prefs.sounds) { prefs.sounds = it }
                Toggle("Vibration", null, prefs.vibration) { prefs.vibration = it }
                Toggle(
                    "Blink the light to spot foil",
                    "Only when a card is left lying, and only if nothing else tells. It never blinks while you feed cards quickly. " +
                        "Keep the light on for that, and strong foil can still show.",
                    prefs.blink,
                ) { prefs.blink = it }
                Toggle("Show measurements", "What the guesses about foil and condition are based on, below each card", prefs.measurements) {
                    prefs.measurements = it
                }
                Line()

                Column(Modifier.padding(16.dp)) {
                    Text("Card list and prices", style = MaterialTheme.typography.titleMedium)
                    val catalog = list.catalog
                    Quiet(
                        if (catalog == null) {
                            "Not on this phone yet."
                        } else {
                            val from = pricesFrom(catalog)?.let { readable(it, withTime = true) } ?: catalog.builtAt
                            "%,d cards, prices from %s. New prices come once a day.".format(catalog.size, from)
                        },
                    )
                    list.problem?.let { Text(it, Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(10.dp))
                    val progress = list.progress
                    if (progress != null) {
                        LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth())
                    } else {
                        OutlinedButton(onClick = cards::startUpdate) { Text("Update now") }
                    }
                }
                Line()

                Column(Modifier.padding(16.dp)) {
                    Text("About", style = MaterialTheme.typography.titleMedium)
                    Quiet(
                        "Prices are TCGplayer market prices in US dollars for English cards. They don't change with the condition. " +
                            "Card list and prices come from TCGCSV.",
                    )
                    Spacer(Modifier.height(8.dp))
                    Quiet(
                        "Condition is guessed from the edges of the front, by TCGplayer's rules. The camera can't judge the back, scratches or " +
                            "creases, or cards without a plain border.",
                    )
                    Spacer(Modifier.height(8.dp))
                    Quiet(
                        "Pictures never leave this phone. Only those of cards that need a look are kept, until somebody has settled them.",
                    )
                    Spacer(Modifier.height(8.dp))
                    Quiet(
                        "Card Scanner is a private project. It is not made, endorsed or sponsored by TCGplayer, Wizards of the Coast, " +
                            "The Pokémon Company, Nintendo, Disney or Ravensburger.",
                    )
                    Spacer(Modifier.height(8.dp))
                    Quiet("Typeface: Barlow (SIL Open Font License). Icons: Material Symbols (Apache License 2.0).")
                    Spacer(Modifier.height(8.dp))
                    Quiet("Version ${BuildConfig.VERSION_NAME}")
                }
            }
        }
    }
}

@Composable
private fun AlertPrice(prefs: Prefs) {
    var typed by remember { mutableStateOf(formatCents(prefs.alertCents).removePrefix("$").replace(",", "")) }
    val cents = parseDollars(typed)
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Point out cards from", style = MaterialTheme.typography.titleMedium)
            Quiet("They get their own sound and turn the panel yellow.")
        }
        Spacer(Modifier.width(16.dp))
        OutlinedTextField(
            typed,
            {
                typed = it
                parseDollars(it)?.let { price -> prefs.alertCents = price }
            },
            Modifier.width(116.dp), singleLine = true, prefix = { Text("$") }, isError = cents == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
    }
}

@Composable
private fun Toggle(title: String, text: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (text != null) Quiet(text)
        }
        Spacer(Modifier.width(16.dp))
        Switch(on, onChange)
    }
}

/** Shown after the app stopped unexpectedly, with the details needed to fix it. */
@Composable
private fun CrashReport() {
    val context = LocalContext.current
    var details by remember { mutableStateOf(CrashNote.read(context)) }
    val text = details ?: return
    Column(Modifier.padding(16.dp)) {
        Text("The app stopped unexpectedly", style = MaterialTheme.typography.titleMedium)
        Quiet("Your cards are safe. The details say what went wrong and can be used to fix it.")
        Row {
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Card Scanner", text))
            }) { Text("Copy details") }
            TextButton(onClick = {
                CrashNote.clear(context)
                details = null
            }) { Text("Dismiss") }
        }
    }
    Line()
}

@Composable
private fun Line() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun Quiet(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

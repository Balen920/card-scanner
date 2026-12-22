package io.github.balen920.cardscanner

import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.balen920.cardscanner.ui.CardScannerTheme
import io.github.balen920.cardscanner.ui.InventoryScreen
import io.github.balen920.cardscanner.ui.InventoryViewModel
import io.github.balen920.cardscanner.ui.ScanScreen
import io.github.balen920.cardscanner.ui.ScanViewModel
import io.github.balen920.cardscanner.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every screen has a dark green top, so the clock and battery are always white.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys change the beep
        val app = application as CardScannerApp
        setContent { CardScannerTheme { Screens(app) } }
    }
}

private enum class Screen { SCAN, INVENTORY, SETTINGS }

@Composable
private fun Screens(app: CardScannerApp) {
    var screen by rememberSaveable { mutableStateOf(Screen.SCAN) }
    val scan = viewModel<ScanViewModel>()
    BackHandler(enabled = screen != Screen.SCAN) { screen = Screen.SCAN }
    when (screen) {
        Screen.SCAN -> ScanScreen(scan, onInventory = { screen = Screen.INVENTORY }, onSettings = { screen = Screen.SETTINGS })
        Screen.INVENTORY -> InventoryScreen(viewModel<InventoryViewModel>(), app.prefs.alertCents) { screen = Screen.SCAN }
        Screen.SETTINGS -> SettingsScreen(app.prefs, app.cards) { screen = Screen.SCAN }
    }
}

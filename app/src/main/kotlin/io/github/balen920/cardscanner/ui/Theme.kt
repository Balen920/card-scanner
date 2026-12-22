package io.github.balen920.cardscanner.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.balen920.cardscanner.R

/** Card table green around the camera, cool paper for lists, and two signal colors that mean something. */
object Palette {
    val Felt = Color(0xFF0E3B3A)
    val Paper = Color(0xFFF3F7F5)
    val Ink = Color(0xFF10201F)

    /** Worth pulling out of the stack. Used for nothing else. */
    val Marigold = Color(0xFFFFB81C)

    /** Needs a look. Used for nothing else. */
    val Indigo = Color(0xFF4F46C8)
    val IndigoOnDark = Color(0xFFBDB8FF)
}

private val Light = lightColorScheme(
    primary = Palette.Felt, onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE3DE), onPrimaryContainer = Palette.Ink,
    secondaryContainer = Color(0xFFCFE3DE), onSecondaryContainer = Palette.Ink,
    background = Palette.Paper, onBackground = Palette.Ink,
    surface = Palette.Paper, onSurface = Palette.Ink,
    surfaceVariant = Color(0xFFE1EAE7), onSurfaceVariant = Color(0xFF4C5F5C),
    outline = Color(0xFF758985), outlineVariant = Color(0xFFCBD8D4),
    error = Color(0xFFB3261E), onError = Color.White,
    surfaceContainerLow = Palette.Paper, surfaceContainer = Color(0xFFE9F0ED),
    surfaceContainerHigh = Color(0xFFE3ECE8), surfaceContainerHighest = Color(0xFFDDE7E3),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF93D3C8), onPrimary = Color(0xFF062B2A),
    primaryContainer = Color(0xFF1F5351), onPrimaryContainer = Color(0xFFE6F1EE),
    secondaryContainer = Color(0xFF1F5351), onSecondaryContainer = Color(0xFFE6F1EE),
    background = Color(0xFF0A2120), onBackground = Color(0xFFE6F1EE),
    surface = Color(0xFF0A2120), onSurface = Color(0xFFE6F1EE),
    surfaceVariant = Color(0xFF1B3836), onSurfaceVariant = Color(0xFFA9BFBA),
    outline = Color(0xFF758985), outlineVariant = Color(0xFF28474A),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    surfaceContainerLow = Color(0xFF0D2726), surfaceContainer = Color(0xFF112D2C),
    surfaceContainerHigh = Color(0xFF173534), surfaceContainerHighest = Color(0xFF1E3E3D),
)

/** A typeface made for road signs: easy to read from a distance, and narrow enough for long card names. */
private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Barlow, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

/** Digits of equal width, so that prices line up. */
private fun TextStyle.forNumbers() = copy(fontFeatureSettings = "tnum")

object Type {
    /** The last card's price and name, readable while you look at the table and not at the phone. */
    val lastPrice = style(46, 50, FontWeight.SemiBold).forNumbers()
    val lastName = style(27, 33, FontWeight.SemiBold)
    val total = style(32, 34, FontWeight.SemiBold).forNumbers()
    val price = style(19, 23, FontWeight.SemiBold).forNumbers()
}

private val Letters = Typography(
    headlineSmall = style(25, 30, FontWeight.SemiBold),
    titleLarge = style(23, 28, FontWeight.SemiBold),
    titleMedium = style(19, 24, FontWeight.Medium),
    titleSmall = style(17, 22, FontWeight.Medium),
    bodyLarge = style(18, 25),
    bodyMedium = style(16, 21),
    bodySmall = style(15, 19),
    labelLarge = style(17, 21, FontWeight.Medium),
    labelMedium = style(15, 19, FontWeight.Medium),
    labelSmall = style(14, 18, FontWeight.Medium),
)

@Composable
fun CardScannerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Letters, content = content)
}

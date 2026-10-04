package com.turntablet.dvs.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Palette tuned for a dark booth: high contrast, low glare. */
object Palette {
    val Background = Color(0xFF0B0D10)
    val Panel = Color(0xFF151A21)
    val PanelHigh = Color(0xFF1E2530)
    val Border = Color(0xFF2A3340)
    val Text = Color(0xFFE8ECF1)
    val TextDim = Color(0xFF8A94A3)
    val Accent = Color(0xFF3DDC84)
    val Warn = Color(0xFFFFB020)
    val Danger = Color(0xFFFF5B5B)

    /** Decks are colour-coded end to end: waveform, scope, cue buttons. */
    val DeckColors = listOf(
        Color(0xFFFF9F43),
        Color(0xFF4A9EFF),
        Color(0xFFB06BFF),
        Color(0xFF3DDC84),
    )

    fun deck(i: Int) = DeckColors[i % DeckColors.size]

    // Waveform band colours, blended by energy.
    val BandLow = Color(0xFFE0483C)
    val BandMid = Color(0xFFE8C547)
    val BandHigh = Color(0xFFEDEFF2)
}

private val scheme = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color.Black,
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Panel,
    onSurface = Palette.Text,
    surfaceVariant = Palette.PanelHigh,
    onSurfaceVariant = Palette.TextDim,
    error = Palette.Danger,
)

@Composable
fun TurnTabletTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION")
    isSystemInDarkTheme() // the booth is always dark; kept for API parity
    MaterialTheme(colorScheme = scheme, content = content)
}

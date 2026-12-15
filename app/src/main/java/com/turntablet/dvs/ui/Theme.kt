package com.turntablet.dvs.ui

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * One complete set of colours (T-076). Every role is documented here; UI code
 * reads them through [Palette], never as raw hex. Contrast ratios (WCAG) are
 * noted for text roles: AA body text needs 4.5:1.
 */
@Immutable
class ThemeColors(
    val isDark: Boolean,
    /** Window and screen background; the darkest (dark) / most neutral (light) layer. */
    val background: Color,
    /** Cards, panes, sheets, the deck panels. Also exposed as `Surface`. */
    val panel: Color,
    /** Raised controls on a panel: chips, buttons, meter troughs, waveform beds. Also `SurfaceVariant`. */
    val panelHigh: Color,
    /** Outlines of controls and panes. Decorative, not text. */
    val border: Color,
    /** Hairlines between list rows; quieter than [border]. */
    val divider: Color,
    /** Primary text and icons. >= 13:1 on every surface in both themes. */
    val text: Color,
    /** Secondary text: labels, units, captions. >= 5.3:1 on every surface. */
    val textDim: Color,
    /** The app accent: active state, section titles, the main action. Usable as text (>= 5:1). */
    val accent: Color,
    /** Text/icons drawn ON a solid accent, deck or cue colour fill. */
    val onAccent: Color,
    /** Caution: near-clip, pending, attention. Usable as text. */
    val warn: Color,
    /** Errors, clipping, destructive actions. Usable as text. */
    val danger: Color,
    /** Solid background of a selected row/item; [text] and [accent] stay readable on it. */
    val selection: Color,
    /** Overlay drawn over the already-played part of a waveform overview (has alpha). */
    val played: Color,
    /** The overview playhead line and wedges. */
    val playhead: Color,
    /** The halo either side of [playhead] that keeps it visible over a loud transient. */
    val playheadHalo: Color,
    /** Level meters: normal level, near full scale, clipping. */
    val meterOk: Color,
    val meterHot: Color,
    val meterClip: Color,
    /** Deck identity colours 1-4 (waveform, scope, deck number badge). Readable as text. */
    val deckColors: List<Color>,
    /** Waveform band colours (low/mid/high), blended by energy; >= 3.9:1 on [panelHigh]. */
    val bandLow: Color,
    val bandMid: Color,
    val bandHigh: Color,
    /** Hot cue slots 1-8, Serato-like order; >= 3.6:1 on [panelHigh]. */
    val cueColors: List<Color>,
    /** rekordbox crate colour ids 1-8 (Pink..Purple), as dots. */
    val crateColors: List<Color>,
)

/** Warm black: the default. No blue cast anywhere (R >= G >= B on every neutral). */
val WarmDark = ThemeColors(
    isDark = true,
    background = Color(0xFF12100E),
    panel = Color(0xFF1B1815),
    panelHigh = Color(0xFF25211D),
    border = Color(0xFF3A332C),
    divider = Color(0xFF2A2521),
    text = Color(0xFFF3EDE6), // 16.3 bg / 15.2 panel / 13.8 panelHigh
    textDim = Color(0xFFA69C90), // 7.0 / 6.6 / 5.9
    accent = Color(0xFF3DDC84), // 10.6 / 9.9 / 9.0
    onAccent = Color(0xFF12100E), // >= 5.8 on every deck colour, 10.6 on accent
    warn = Color(0xFFFFB020), // 10.4 / 9.7 / 8.7
    danger = Color(0xFFFF6464), // 6.6 / 6.1 / 5.5
    selection = Color(0xFF1B2E23), // text 12.4, textDim 5.3, accent 8.1
    played = Color.Black.copy(alpha = 0.42f),
    playhead = Color(0xFFFFFFFF),
    playheadHalo = Color.Black.copy(alpha = 0.85f),
    meterOk = Color(0xFF3DDC84),
    meterHot = Color(0xFFFFB020),
    meterClip = Color(0xFFFF6464),
    deckColors = listOf(
        Color(0xFFFF9F43), // 9.3 on bg
        Color(0xFF4A9EFF), // 6.9
        Color(0xFFB06BFF), // 5.8
        Color(0xFF3DDC84), // 10.6
    ),
    bandLow = Color(0xFFE0483C),
    bandMid = Color(0xFFE8C547),
    bandHigh = Color(0xFFF2EEE8),
    cueColors = listOf(
        Color(0xFFE53935), Color(0xFFFF9800), Color(0xFFFDD835), Color(0xFF43A047),
        Color(0xFF00ACC1), Color(0xFF1E88E5), Color(0xFFB34DD0), Color(0xFFE0306E),
    ),
    crateColors = listOf(
        Color(0xFFFF5FA2), Color(0xFFE53935), Color(0xFFFF9800), Color(0xFFFDD835),
        Color(0xFF43A047), Color(0xFF26C6DA), Color(0xFF1E88E5), Color(0xFF8E24AA),
    ),
)

/** Light: warm off-white, darker accent/deck/cue colours so they hold contrast. */
val WarmLight = ThemeColors(
    isDark = false,
    background = Color(0xFFF6F3EE),
    panel = Color(0xFFFFFFFF),
    panelHigh = Color(0xFFEDE8E1),
    border = Color(0xFFC9BFB2),
    divider = Color(0xFFE2DBD1),
    text = Color(0xFF1E1A16), // 15.6 bg / 17.3 panel / 14.2 panelHigh
    textDim = Color(0xFF625950), // 6.2 / 6.9 / 5.6
    accent = Color(0xFF11703F), // 5.6 / 6.2 / 5.1
    onAccent = Color(0xFFFFFFFF), // >= 5.6 on every deck colour, 6.2 on accent
    warn = Color(0xFF8F5200), // 5.6 / 6.2 / 5.1
    danger = Color(0xFFC0282B), // 5.3 / 5.9 / 4.8
    selection = Color(0xFFD9EEDF), // text 14.2, textDim 5.6, accent 5.1
    played = Color(0xFFF6F3EE).copy(alpha = 0.6f),
    playhead = Color(0xFF1E1A16),
    playheadHalo = Color.White.copy(alpha = 0.85f),
    meterOk = Color(0xFF1E9E5A),
    meterHot = Color(0xFFD98A00),
    meterClip = Color(0xFFC0282B),
    deckColors = listOf(
        Color(0xFFA34B00), // 5.3 on bg
        Color(0xFF1F64C8), // 5.1
        Color(0xFF7A3DCC), // 5.6
        Color(0xFF11703F), // 5.6
    ),
    bandLow = Color(0xFFC62828),
    bandMid = Color(0xFF8A5F00),
    bandHigh = Color(0xFF3A332C),
    cueColors = listOf(
        Color(0xFFD32F2F), Color(0xFFBF5A00), Color(0xFF8A6D00), Color(0xFF2E7D32),
        Color(0xFF007480), Color(0xFF1565C0), Color(0xFF8E24AA), Color(0xFFC2185B),
    ),
    crateColors = listOf(
        Color(0xFFD81B7A), Color(0xFFD32F2F), Color(0xFFBF5A00), Color(0xFF8A6D00),
        Color(0xFF2E7D32), Color(0xFF007480), Color(0xFF1565C0), Color(0xFF8E24AA),
    ),
)

/** Appearance setting values (Settings.APPEARANCE). */
const val APPEARANCE_DARK = 0
const val APPEARANCE_LIGHT = 1
const val APPEARANCE_SYSTEM = 2

fun themeFor(appearance: Int, systemDark: Boolean): ThemeColors = when (appearance) {
    APPEARANCE_LIGHT -> WarmLight
    APPEARANCE_SYSTEM -> if (systemDark) WarmDark else WarmLight
    else -> WarmDark
}

/**
 * Named colour roles backed by the current theme. Reads go through a
 * snapshot state, so every composable and Canvas that reads a role redraws on
 * a theme change; reading one is a field load, no allocation.
 * Never add a `fun setTheme`: it would clash with [theme]'s setter (CLAUDE.md rule 6).
 */
object Palette {
    var theme by mutableStateOf(WarmDark)

    val isDark: Boolean get() = theme.isDark
    val Background: Color get() = theme.background
    val Panel: Color get() = theme.panel
    val PanelHigh: Color get() = theme.panelHigh
    /** Material-style aliases of [Panel] / [PanelHigh] for new code. */
    val Surface: Color get() = theme.panel
    val SurfaceVariant: Color get() = theme.panelHigh
    val Border: Color get() = theme.border
    val Divider: Color get() = theme.divider
    val Text: Color get() = theme.text
    val TextDim: Color get() = theme.textDim
    val Accent: Color get() = theme.accent
    val OnAccent: Color get() = theme.onAccent
    val Warn: Color get() = theme.warn
    val Danger: Color get() = theme.danger
    val Selection: Color get() = theme.selection
    val Played: Color get() = theme.played
    val Playhead: Color get() = theme.playhead
    val PlayheadHalo: Color get() = theme.playheadHalo
    val MeterOk: Color get() = theme.meterOk
    val MeterHot: Color get() = theme.meterHot
    val MeterClip: Color get() = theme.meterClip

    /** Decks are colour-coded end to end: waveform, scope, cue buttons. */
    val DeckColors: List<Color> get() = theme.deckColors

    fun deck(i: Int) = theme.deckColors[i % theme.deckColors.size]

    // Waveform band colours, blended by energy.
    val BandLow: Color get() = theme.bandLow
    val BandMid: Color get() = theme.bandMid
    val BandHigh: Color get() = theme.bandHigh

    val CueColors: List<Color> get() = theme.cueColors
    val CrateColors: List<Color> get() = theme.crateColors
}

private fun schemeFor(t: ThemeColors): ColorScheme = if (t.isDark) {
    darkColorScheme(
        primary = t.accent,
        onPrimary = t.onAccent,
        background = t.background,
        onBackground = t.text,
        surface = t.panel,
        onSurface = t.text,
        surfaceVariant = t.panelHigh,
        onSurfaceVariant = t.textDim,
        outline = t.border,
        outlineVariant = t.divider,
        error = t.danger,
    )
} else {
    lightColorScheme(
        primary = t.accent,
        onPrimary = t.onAccent,
        background = t.background,
        onBackground = t.text,
        surface = t.panel,
        onSurface = t.text,
        surfaceVariant = t.panelHigh,
        onSurfaceVariant = t.textDim,
        outline = t.border,
        outlineVariant = t.divider,
        error = t.danger,
    )
}

private val darkScheme = schemeFor(WarmDark)
private val lightScheme = schemeFor(WarmLight)

/**
 * Applies [appearance] (APPEARANCE_*): sets [Palette.theme], the Material
 * colour scheme, the window background and the system bar colours. The bars
 * stay hidden (immersive); this only styles them when swiped in.
 */
@Composable
fun TurnTabletTheme(appearance: Int = APPEARANCE_DARK, content: @Composable () -> Unit) {
    val t = themeFor(appearance, isSystemInDarkTheme())
    // Written during composition, before the content reads it, so the very
    // first frame is already in the right theme (no dark flash at startup).
    if (Palette.theme !== t) Palette.theme = t
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val bg = t.background.toArgb()
        window.setBackgroundDrawable(ColorDrawable(bg))
        @Suppress("DEPRECATION")
        window.statusBarColor = bg
        @Suppress("DEPRECATION")
        window.navigationBarColor = bg
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !t.isDark
            isAppearanceLightNavigationBars = !t.isDark
        }
    }
    MaterialTheme(colorScheme = if (t.isDark) darkScheme else lightScheme, content = content)
}

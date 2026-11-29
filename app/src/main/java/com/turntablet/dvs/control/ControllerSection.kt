package com.turntablet.dvs.control

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.ui.Palette

private val LEARN_ACTIONS = listOf(
    Act.PLAY, Act.CUE, Act.HOTCUE, Act.HOTCUE_CLEAR, Act.LOOP, Act.LOOP_EXIT, Act.BEATJUMP,
    Act.LOAD, Act.BROWSE, Act.BROWSE_PRESS, Act.MODE, Act.PITCH, Act.JOG, Act.JOG_TOUCH,
    Act.VOLUME, Act.TRIM, Act.EQ_HI, Act.EQ_MID, Act.EQ_LOW, Act.CHANNEL_CUE,
    Act.CROSSFADER, Act.MASTER,
)

/** The args an action can take, as (label, value). Empty list = no argument. */
private fun argsFor(action: String): List<Pair<String, Double>> = when (action) {
    Act.HOTCUE, Act.HOTCUE_CLEAR -> (0..7).map { "PAD ${it + 1}" to it.toDouble() }
    Act.LOOP -> listOf(0.5, 1.0, 2.0, 4.0, 8.0, 16.0).map { "$it beats" to it }
    Act.BEATJUMP -> listOf(-16.0, -4.0, -1.0, 1.0, 4.0, 16.0).map { "%+.0f beats".format(it) to it }
    Act.MODE -> listOf("ABS" to 0.0, "REL" to 1.0, "INT" to 2.0)
    // Negative: fader away from you is faster. Flip by learning with the other chip.
    Act.PITCH -> listOf("+-8%" to -8.0, "+-8% inverted" to 8.0, "+-16%" to -16.0)
    else -> emptyList()
}

/** Setup -> Controller: detected devices, active map, MIDI learn and a live message readout. */
@Composable
fun ControllerSection(host: ControllerHost) {
    DisposableEffect(host) {
        host.monitor = true
        onDispose { host.monitor = false }
    }
    var action by remember { mutableStateOf(Act.PLAY) }
    var deck by remember { mutableStateOf(0) }
    var argIndex by remember { mutableStateOf(0) }
    val args = argsFor(action)

    if (host.devices.isEmpty()) {
        Text(
            "No MIDI controller found. Plug it in (powered hub if the Audio 8 is also attached).",
            color = Palette.TextDim,
            fontSize = 11.sp,
        )
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (name in host.devices) Chip(name, name == host.openDevice) { host.selectDevice(name) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (host.openDevice == null) "Not connected"
            else "Map: ${host.mapName}" +
                (if (host.learnedCount > 0) " + ${host.learnedCount} learned" else "") +
                (if (host.mapSource.isNotBlank()) "\n${host.mapSource}" else ""),
            color = Palette.TextDim,
            fontSize = 11.sp,
        )
    }

    Spacer(Modifier.height(8.dp))
    Text("MIDI LEARN", color = Palette.TextDim, fontSize = 10.sp)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (d in 0 until DjViewModel.NUM_DECKS) {
            Chip("DECK ${d + 1}", d == deck && action !in Act.DECKLESS) { deck = d }
        }
    }
    Spacer(Modifier.height(4.dp))
    for (row in LEARN_ACTIONS.chunked(6)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            for (a in row) Chip(a.uppercase(), a == action) { action = a; argIndex = 0 }
        }
    }
    if (args.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            args.forEachIndexed { i, (label, _) -> Chip(label, i == argIndex) { argIndex = i } }
        }
        Spacer(Modifier.height(4.dp))
    }
    val learning = host.learning
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (learning == null) {
            Chip("LEARN", false) {
                if (host.openDevice != null) {
                    host.startLearn(action, if (action in Act.DECKLESS) 0 else deck, args.getOrNull(argIndex)?.second ?: 0.0)
                }
            }
            if (host.learnedCount > 0) Chip("FORGET LEARNED", false) { host.forgetLearned() }
        } else {
            Chip("CANCEL", false) { host.cancelLearn() }
        }
    }
    if (host.learnNote.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(host.learnNote, color = Palette.Accent, fontSize = 11.sp)
    }

    Spacer(Modifier.height(8.dp))
    Text(
        "Last message: " + host.lastMessage.ifBlank { "(none yet)" },
        color = Palette.TextDim,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.Background)
            .padding(8.dp),
    )
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.25f) else Palette.PanelHigh)
            .border(1.dp, if (selected) Palette.Accent else Palette.Border, RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            color = if (selected) Palette.Accent else Palette.TextDim,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

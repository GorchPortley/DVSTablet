package com.turntablet.dvs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.turntablet.dvs.PlexUi
import com.turntablet.dvs.data.PlexServer

/**
 * Sign-in, server choice and sync for a Plex library.
 *
 * Linking uses Plex's code flow: the tablet shows four characters and the
 * user enters them at plex.tv/link on whatever device is to hand. Typing an
 * account password on a tablet in a booth is exactly the inconvenience this
 * is meant to avoid.
 */
@Composable
fun PlexSheet(
    ui: PlexUi,
    onLink: () -> Unit,
    onCancelLink: () -> Unit,
    onChooseServer: (PlexServer) -> Unit,
    onSetAddress: (String) -> Unit,
    onSync: () -> Unit,
    onClearOffline: () -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(560.dp)
                .heightIn(max = 620.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Border, RoundedCornerShape(10.dp))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Plex", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                SheetButton("CLOSE", onClick = onDismiss)
            }

            if (ui.status.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(ui.status, color = Palette.Warn, fontSize = 12.sp)
            }

            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!ui.linked) {
                    Unlinked(ui, onLink, onCancelLink)
                } else {
                    Linked(ui, onChooseServer, onSetAddress, onSync, onClearOffline, onSignOut)
                }
            }
        }
    }
}

@Composable
private fun Unlinked(ui: PlexUi, onLink: () -> Unit, onCancelLink: () -> Unit) {
    if (ui.code.isBlank()) {
        Heading("LINK THIS TABLET")
        Text(
            "Your Plex playlists, artists, labels and collections appear in the library. " +
                "Nothing is downloaded until you load a track or keep a crate offline.",
            color = Palette.TextDim,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(10.dp))
        SheetButton("GET A CODE", accent = true, onClick = onLink)
    } else {
        Heading("ENTER THIS CODE")
        Text(
            "On your phone or computer, open  plex.tv/link  and enter:",
            color = Palette.TextDim,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            ui.code.uppercase().toList().joinToString("  "),
            color = Palette.Accent,
            fontSize = 44.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Black,
        )
        Spacer(Modifier.height(10.dp))
        SheetButton("CANCEL", onClick = onCancelLink)
    }
}

@Composable
private fun Linked(
    ui: PlexUi,
    onChooseServer: (PlexServer) -> Unit,
    onSetAddress: (String) -> Unit,
    onSync: () -> Unit,
    onClearOffline: () -> Unit,
    onSignOut: () -> Unit,
) {
    Heading("SERVER")
    if (ui.servers.isEmpty()) {
        Text(
            ui.serverName.ifBlank { "No server chosen yet" },
            color = Palette.Text,
            fontSize = 13.sp,
        )
    }
    ui.servers.forEach { s ->
        val active = s.name == ui.serverName
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (active) Palette.Accent.copy(alpha = 0.15f) else Palette.PanelHigh)
                .border(
                    1.dp,
                    if (active) Palette.Accent else Palette.Border,
                    RoundedCornerShape(6.dp),
                )
                .clickable { onChooseServer(s) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(s.name, color = Palette.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (active) {
                Text(
                    if (ui.connected) "CONNECTED" else "UNREACHABLE",
                    color = if (ui.connected) Palette.Accent else Palette.Danger,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }

    Heading("SERVER ADDRESS (OPTIONAL)")
    Text(
        "Plex only knows the server's home-network and public addresses. To reach it over " +
            "Tailscale, enter its Tailscale address or name here - for example 100.64.0.5 " +
            "or my-server. It is tried first, then Plex's own.",
        color = Palette.TextDim,
        fontSize = 11.sp,
    )
    Spacer(Modifier.height(6.dp))
    var typed by remember(ui.address) { mutableStateOf(ui.address) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Palette.Background)
                .border(1.dp, Palette.Border, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                textStyle = TextStyle(
                    color = Palette.Text, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (typed.isEmpty()) {
                        Text("address or name - port 32400 is assumed", color = Palette.TextDim, fontSize = 12.sp)
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.width(6.dp))
        SheetButton("APPLY", onClick = { onSetAddress(typed) })
    }

    Heading("LIBRARY")
    Text(
        "Sync reads track names, playlists and collections only. Run it again whenever " +
            "the server's library changes; tempo, grids and cues are kept.",
        color = Palette.TextDim,
        fontSize = 11.sp,
    )
    Spacer(Modifier.height(8.dp))
    SheetButton(
        if (ui.busy) "SYNCING..." else "SYNC LIBRARY",
        accent = !ui.busy,
        onClick = { if (!ui.busy) onSync() },
    )

    Heading("KEPT OFFLINE")
    Text(
        if (ui.offlineCount == 0) {
            "Nothing yet. Open a playlist in the library and tap KEEP OFFLINE to " +
                "have it on the tablet where there is no connection."
        } else {
            "%d tracks, %.1f GB on the tablet.".format(
                ui.offlineCount, ui.offlineBytes / (1024.0 * 1024.0 * 1024.0),
            )
        },
        color = Palette.TextDim,
        fontSize = 11.sp,
    )
    // Both of these throw something away, so both take two taps.
    var confirmClear by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    Row {
        if (ui.offlineCount > 0) {
            SheetButton(
                if (confirmClear) "SURE? REMOVE ALL" else "REMOVE OFFLINE FILES",
                danger = confirmClear,
                onClick = {
                    if (confirmClear) onClearOffline()
                    confirmClear = !confirmClear
                },
            )
            Spacer(Modifier.width(6.dp))
        }
        SheetButton(
            if (confirmSignOut) "SURE? SIGN OUT" else "SIGN OUT",
            danger = confirmSignOut,
            onClick = {
                if (confirmSignOut) onSignOut()
                confirmSignOut = !confirmSignOut
            },
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        color = Palette.Accent,
        fontSize = 11.sp,
        fontWeight = FontWeight.Black,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun SheetButton(
    label: String,
    accent: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = when {
        danger -> Palette.Danger
        accent -> Palette.Accent
        else -> Palette.Border
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (accent || danger) tint.copy(alpha = 0.18f) else Palette.PanelHigh)
            .border(1.dp, tint, RoundedCornerShape(5.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            color = if (accent || danger) tint else Palette.Text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

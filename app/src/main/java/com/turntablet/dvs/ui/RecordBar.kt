package com.turntablet.dvs.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.turntablet.dvs.DjViewModel
import kotlinx.coroutines.delay
import kotlin.math.log10

/**
 * Set recorder (T-075) in the top bar: REC (red, blinking while recording)
 * with the elapsed time, a level meter of what is being recorded, and the
 * free space left. Reads the activity's DjViewModel itself, so the top bar
 * only needs the one call.
 */
@Composable
fun RecordBar() {
    val vm: DjViewModel = viewModel()
    val rec = vm.recording
    Row(verticalAlignment = Alignment.CenterVertically) {
        val dotAlpha = if (rec) {
            rememberInfiniteTransition(label = "rec").animateFloat(
                initialValue = 1f,
                targetValue = 0.2f,
                animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
                label = "recBlink",
            ).value
        } else 1f
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(if (rec) Palette.Danger.copy(alpha = 0.25f) else Palette.PanelHigh)
                .border(1.dp, Palette.Danger.copy(alpha = if (rec) 1f else 0.5f), RoundedCornerShape(4.dp))
                .clickable { vm.toggleRecording() }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .alpha(dotAlpha)
                    .clip(CircleShape)
                    .background(Palette.Danger),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                if (rec) "REC " + formatElapsed(vm.recElapsedSec) else "REC",
                color = if (rec) Palette.Danger else Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
        }
        if (rec) {
            Spacer(Modifier.width(5.dp))
            var clipLatched by remember { mutableStateOf(false) }
            if (vm.recLevel >= CLIP_LINEAR) clipLatched = true
            LevelMeter(vm.recLevel)
            if (clipLatched) {
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(Palette.MeterClip)
                        .clickable { clipLatched = false }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text("CLIP", color = Palette.OnAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            val mins = vm.recMinutesLeft()
            if (mins >= 0) {
                Spacer(Modifier.width(5.dp))
                Text(
                    if (mins < 10) "LOW SPACE ${mins}m" else freeLabel(mins),
                    color = if (mins < 10) Palette.Warn else Palette.TextDim,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (vm.recDropped > 0) {
                Spacer(Modifier.width(5.dp))
                Text(
                    "LOST ${vm.recDropped}",
                    color = Palette.Warn,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

/** -0.1 dBFS and -6 dBFS as linear peaks. */
private const val CLIP_LINEAR = 0.98855f
private const val HOT_LINEAR = 0.5012f

@Composable
private fun LevelMeter(peak: Float) {
    // -48..0 dBFS across the bar. Green, hot (above -6 dBFS) amber, clip (-0.1 dBFS) red;
    // the colour holds the highest recent peak for 1.5 s so a short clip is seen.
    var held by remember { mutableStateOf(0f) }
    if (peak > held) held = peak
    LaunchedEffect(held) {
        delay(1500)
        held = 0f
    }
    val db = if (peak > 1e-6f) 20f * log10(peak) else -96f
    val frac = ((db + 48f) / 48f).coerceIn(0f, 1f)
    val color = when {
        held >= CLIP_LINEAR -> Palette.MeterClip
        held >= HOT_LINEAR -> Palette.MeterHot
        else -> Palette.MeterOk
    }
    Box(
        Modifier
            .width(36.dp)
            .height(6.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Palette.PanelHigh),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .width(36.dp * frac)
                .background(color),
        )
    }
}

private fun formatElapsed(sec: Long): String =
    if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60)
    else "%02d:%02d".format(sec / 60, sec % 60)

private fun freeLabel(mins: Long): String =
    if (mins >= 120) "${mins / 60}h free" else "${mins}m free"

/**
 * Setup -> RECORDING (T-075). Self-contained like the cue-zone and Pioneer
 * sections, so the sheet's parameter list and call site stay untouched.
 */
@Composable
fun RecordingSection() {
    val vm: DjViewModel = viewModel()
    val context = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            vm.chooseRecordFolder(uri)
        }
    }

    Text(
        "RECORDING",
        color = Palette.Accent,
        fontSize = 11.sp,
        fontWeight = FontWeight.Black,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
    )
    Text(
        "REC in the top bar writes a 24-bit stereo WAV at the device rate " +
            "(about 1 GB an hour) to the folder below. The header is updated every " +
            "10 s, so a crash or power cut keeps all but the last few seconds.",
        color = Palette.TextDim,
        fontSize = 11.sp,
    )
    Spacer(Modifier.height(6.dp))
    if (vm.internalMixer) {
        Text(
            "Source: internal mixer MASTER (post-fader, what goes out on 1/2).",
            color = Palette.Text,
            fontSize = 12.sp,
        )
    } else {
        val free = vm.recFreePairs()
        if (free.isEmpty()) {
            Text(
                "Every input pair is a deck's timecode input, so there is nothing to record. " +
                    "Free a pair in CHANNEL ROUTING and patch the mixer's REC/booth out into it.",
                color = Palette.Warn,
                fontSize = 11.sp,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Source input", color = Palette.TextDim, fontSize = 11.sp)
                Spacer(Modifier.width(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    val current = vm.recSourcePair()
                    for (p in free) {
                        RecChip(vm.recPairName(p), current == p, enabled = !vm.recording) {
                            vm.chooseRecordPair(p)
                        }
                    }
                }
            }
            Text(
                "Patch the mixer's REC or booth out into this pair. Pairs used by a deck are not offered.",
                color = Palette.TextDim,
                fontSize = 10.sp,
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (vm.recFolder.isEmpty()) "No folder chosen" else "Folder: ${vm.recFolderName()}",
            color = if (vm.recFolder.isEmpty()) Palette.Warn else Palette.Text,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
        )
        RecChip("CHOOSE FOLDER", false, enabled = !vm.recording) {
            // Suggest Music/TurnTablet (or Music) on the device's own storage.
            val hint = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Music/TurnTablet",
            )
            folderPicker.launch(hint)
        }
    }
    if (vm.recStatus.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(vm.recStatus, color = Palette.Warn, fontSize = 11.sp)
    }
}

@Composable
private fun RecChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.25f) else Palette.PanelHigh)
            .border(1.dp, if (selected) Palette.Accent else Palette.Border, RoundedCornerShape(4.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            color = if (selected) Palette.Accent else if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/**
 * Battery meter for the top bar (T-084): percentage, a small battery glyph and
 * a bolt while charging. Reads the sticky ACTION_BATTERY_CHANGED broadcast once
 * and then listens only while the activity is started; no polling.
 */
@Composable
fun BatteryMeter() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var pct by remember { mutableStateOf(-1) }
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(owner) {
        val apply = { i: Intent? ->
            if (i != null) {
                val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (level >= 0 && scale > 0) pct = level * 100 / scale
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING ||
                    st == BatteryManager.BATTERY_STATUS_FULL ||
                    i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) = apply(i)
        }
        var registered = false
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START && !registered) {
                apply(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
                context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                registered = true
            } else if (e == Lifecycle.Event.ON_STOP && registered) {
                context.unregisterReceiver(receiver)
                registered = false
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            if (registered) context.unregisterReceiver(receiver)
        }
    }
    if (pct < 0) return
    val color = when {
        !charging && pct < 10 -> Palette.Danger
        !charging && pct < 20 -> Palette.Warn
        else -> Palette.TextDim
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Glyph: outlined body filled to the charge level, plus the little terminal nub.
        Box(
            Modifier
                .width(20.dp)
                .height(10.dp)
                .border(1.dp, color, RoundedCornerShape(2.dp))
                .padding(1.5.dp),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(17.dp * (pct / 100f).coerceIn(0f, 1f))
                    .background(color),
            )
        }
        Box(Modifier.width(2.dp).height(4.dp).background(color))
        Spacer(Modifier.width(4.dp))
        Text(
            (if (charging) "\u26A1" else "") + "$pct%",
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
    }
}

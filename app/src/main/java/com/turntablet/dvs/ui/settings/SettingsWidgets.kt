package com.turntablet.dvs.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.ui.Palette

/*
 * Building blocks of the settings screen (T-079). Palette roles only, 4/8 dp
 * grid, every touch target at least 40 dp and every row at least 48 dp.
 */

/** Page title and one plain line under it. */
@Composable
internal fun PageHeader(title: String, intro: String) {
    Text(title, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
    Text(intro, color = Palette.TextDim, fontSize = 13.sp)
    Spacer(Modifier.height(16.dp))
}

/** A small heading that groups the rows below it. */
@Composable
internal fun SettingsGroup(title: String) {
    Text(
        title,
        color = Palette.Accent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
    )
}

@Composable
internal fun RowDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Divider))
}

/** Label and one-line explanation on the left, the control on the right. */
@Composable
internal fun SettingsRow(
    label: String,
    help: String = "",
    labelColor: Color = Palette.Text,
    control: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, color = labelColor, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (help.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(help, color = Palette.TextDim, fontSize = 12.sp)
            }
        }
        control()
    }
    RowDivider()
}

/** Label and explanation, with a control too wide for the right side underneath. */
@Composable
internal fun SettingsBlock(
    label: String,
    help: String = "",
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(label, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (help.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(help, color = Palette.TextDim, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
    RowDivider()
}

@Composable
internal fun SettingsToggle(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Palette.OnAccent,
            checkedTrackColor = Palette.Accent,
            checkedBorderColor = Palette.Accent,
            uncheckedThumbColor = Palette.TextDim,
            uncheckedTrackColor = Palette.PanelHigh,
            uncheckedBorderColor = Palette.Border,
        ),
    )
}

/** One choice out of a few, shown side by side. [selected] < 0 shows none picked. */
@Composable
internal fun Segmented(
    options: List<String>,
    selected: Int,
    enabled: Boolean = true,
    mono: Boolean = false,
    onSelect: (Int) -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .clip(shape)
            .border(1.dp, Palette.Border, shape)
            .background(Palette.PanelHigh),
    ) {
        options.forEachIndexed { i, label ->
            if (i > 0) Box(Modifier.width(1.dp).height(40.dp).background(Palette.Border))
            val on = i == selected
            Box(
                Modifier
                    .heightIn(min = 40.dp)
                    .widthIn(min = 48.dp)
                    .background(if (on) Palette.Accent else Palette.PanelHigh)
                    .clickable(enabled = enabled) { onSelect(i) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = when {
                        on -> Palette.OnAccent
                        enabled -> Palette.Text
                        else -> Palette.TextDim
                    },
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                )
            }
        }
    }
}

/** An action. [primary] fills it with the accent. */
@Composable
internal fun SettingsButton(
    label: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(if (primary) Palette.Accent else Palette.PanelHigh)
            .border(1.dp, if (primary) Palette.Accent else Palette.Border, shape)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = when {
                primary -> Palette.OnAccent
                enabled -> Palette.Text
                else -> Palette.TextDim
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** A row of buttons with an 8 dp gap. */
@Composable
internal fun ButtonRow(content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        content()
    }
}

/** A device in a list: tap to use it. The one in use is marked. */
@Composable
internal fun DeviceChoice(label: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) Palette.Selection else Palette.PanelHigh)
            .border(1.dp, if (selected) Palette.Accent else Palette.Border, shape)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Palette.Text, fontSize = 14.sp)
            if (subtitle.isNotBlank()) Text(subtitle, color = Palette.TextDim, fontSize = 12.sp)
        }
        if (selected) Text("In use", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(8.dp))
}

/** A plain note: TextDim by default, Warn or Danger for problems. */
@Composable
internal fun Note(text: String, color: Color = Palette.TextDim, modifier: Modifier = Modifier) {
    Text(text, color = color, fontSize = 12.sp, modifier = modifier)
}

/** Read-only text box (status card, diagnostics dump). */
@Composable
internal fun InfoBox(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.Background)
            .border(1.dp, Palette.Border, shape)
            .padding(16.dp),
        content = content,
    )
}

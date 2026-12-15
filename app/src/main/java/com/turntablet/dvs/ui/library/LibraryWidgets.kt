package com.turntablet.dvs.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.turntablet.dvs.data.Crate
import com.turntablet.dvs.data.SmartCrate
import com.turntablet.dvs.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Shared sizes for the library (T-077): a 4/8 dp grid and >= 40 dp touch targets.
internal val CONTROL_H = 40.dp
internal val ROW_H = 48.dp
internal val RADIUS = RoundedCornerShape(8.dp)
internal val SMALL_RADIUS = RoundedCornerShape(6.dp)

/** The rekordbox colour ids 1-8 (Pink..Purple), as dots; themed (T-076). */
internal val CRATE_COLORS: List<Color> get() = Palette.CrateColors

/**
 * The one button style of the library: 40 dp tall, sentence-case label.
 * [active] marks a toggle that is on; [accent] marks the main action.
 */
@Composable
internal fun LibButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    accent: Boolean = false,
    enabled: Boolean = true,
    minWidth: Dp = CONTROL_H,
) {
    val bg = when {
        accent -> Palette.Accent
        active -> Palette.Selection
        else -> Palette.PanelHigh
    }
    val fg = when {
        !enabled -> Palette.TextDim
        accent -> Palette.OnAccent
        active -> Palette.Accent
        else -> Palette.Text
    }
    Box(
        modifier = modifier
            .height(CONTROL_H)
            .widthIn(min = minWidth)
            .clip(RADIUS)
            .background(bg)
            .border(1.dp, if (active) Palette.Accent else if (accent) Palette.Accent else Palette.Border, RADIUS)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** A square 40 dp glyph button with no frame, for icons in bars and rows. */
@Composable
internal fun GlyphButton(
    glyph: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Palette.TextDim,
    fontSize: Int = 18,
) {
    Box(
        modifier = modifier
            .size(CONTROL_H)
            .clip(RADIUS)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = color, fontSize = fontSize.sp, fontWeight = FontWeight.Bold)
    }
}

/** Segmented control: one rounded frame, the chosen segment filled. */
@Composable
internal fun Segmented(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(CONTROL_H)
            .clip(RADIUS)
            .background(Palette.PanelHigh)
            .border(1.dp, Palette.Border, RADIUS)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (key, label) ->
            val on = key == selected
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .clip(SMALL_RADIUS)
                    .background(if (on) Palette.Selection else Color.Transparent)
                    .clickable { onSelect(key) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (on) Palette.Accent else Palette.Text,
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Small caps label over a group of controls. */
@Composable
internal fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier,
        color = Palette.TextDim,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        maxLines = 1,
    )
}

/** Single-line text field in the library style. */
@Composable
internal fun LibTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    autoFocus: Boolean = false,
    fieldModifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        modifier = modifier
            .height(CONTROL_H)
            .clip(RADIUS)
            .background(Palette.Background)
            .border(1.dp, Palette.Border, RADIUS)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            textStyle = TextStyle(color = Palette.Text, fontSize = 14.sp),
            cursorBrush = SolidColor(Palette.Accent),
            modifier = fieldModifier.fillMaxWidth().focusRequester(focus),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = Palette.TextDim, fontSize = 14.sp, maxLines = 1)
                inner()
            },
        )
    }
}

/** One entry of a [LibMenu]. A blank label with [divider] draws a separator. */
internal class MenuItem(
    val label: String,
    val enabled: Boolean = true,
    val danger: Boolean = false,
    val checked: Boolean? = null,
    val color: Color? = null,
    val divider: Boolean = false,
    val onClick: () -> Unit = {},
)

internal val MenuDivider = MenuItem("", divider = true)

/** Places a popup under its anchor (or above it when there is no room), clamped to the window. */
private class BelowAnchor(private val gapPx: Int, private val alignEnd: Boolean) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = (if (alignEnd) anchorBounds.right - popupContentSize.width else anchorBounds.left)
            .coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
        var y = anchorBounds.bottom + gapPx
        if (y + popupContentSize.height > windowSize.height) {
            y = (anchorBounds.top - gapPx - popupContentSize.height).coerceAtLeast(0)
        }
        return IntOffset(x, y)
    }
}

/**
 * Drop-down menu anchored to the composable it is placed in (wrap the anchor
 * and this in one Box). Tapping an item runs it and closes the menu.
 */
@Composable
internal fun LibMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: List<MenuItem>,
    alignEnd: Boolean = true,
    width: Dp = 280.dp,
) {
    if (!expanded) return
    val gap = with(LocalDensity.current) { 4.dp.roundToPx() }
    Popup(
        popupPositionProvider = remember(gap, alignEnd) { BelowAnchor(gap, alignEnd) },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = Modifier
                .width(width)
                .heightIn(max = 520.dp)
                .clip(RADIUS)
                .background(Palette.Panel)
                .border(1.dp, Palette.Border, RADIUS)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
        ) {
            items.forEach { item ->
                if (item.divider) {
                    Box(
                        Modifier
                            .padding(vertical = 4.dp)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Palette.Divider),
                    )
                    return@forEach
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clickable(enabled = item.enabled) { onDismiss(); item.onClick() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.checked != null) {
                        Text(
                            if (item.checked) "✓" else "",
                            color = Palette.Accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(24.dp),
                        )
                    }
                    if (item.color != null) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(item.color))
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(
                        item.label,
                        color = when {
                            !item.enabled -> Palette.TextDim
                            item.danger -> Palette.Danger
                            else -> Palette.Text
                        },
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Frame shared by the library's dialogs: title, optional message, body, actions on the right. */
@Composable
internal fun LibDialog(
    title: String,
    onDismiss: () -> Unit,
    message: String = "",
    width: Dp = 480.dp,
    actions: @Composable RowScope.() -> Unit,
    body: @Composable ColumnScope.() -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(width)
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Border, RoundedCornerShape(12.dp))
                .padding(24.dp),
        ) {
            Text(title, color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (message.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(message, color = Palette.TextDim, fontSize = 14.sp)
            }
            Spacer(Modifier.height(16.dp))
            body()
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) { actions() }
        }
    }
}

/** A question that wants a yes before something hard to undo happens. */
internal class ConfirmAsk(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val danger: Boolean = false,
    val action: () -> Unit,
)

@Composable
internal fun ConfirmDialog(ask: ConfirmAsk, onDismiss: () -> Unit) {
    LibDialog(
        title = ask.title,
        message = ask.message,
        onDismiss = onDismiss,
        actions = {
            LibButton("Cancel", onDismiss)
            Box(
                modifier = Modifier
                    .height(CONTROL_H)
                    .clip(RADIUS)
                    .background(if (ask.danger) Palette.Danger else Palette.Accent)
                    .clickable { onDismiss(); ask.action() }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(ask.confirmLabel, color = Palette.OnAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

/** A name to type (new crate, rename, saved search); [color] non-null also offers the colour dots. */
internal class NameAsk(
    val title: String,
    val initial: String,
    val placeholder: String,
    val confirmLabel: String,
    val color: Int? = null,
    val onDone: (String, Int) -> Unit,
)

@Composable
internal fun NameDialog(ask: NameAsk, onDismiss: () -> Unit) {
    var name by remember(ask) { mutableStateOf(ask.initial) }
    var color by remember(ask) { mutableStateOf(ask.color ?: 0) }
    val done = {
        if (name.isNotBlank()) {
            onDismiss()
            ask.onDone(name, color)
        }
    }
    LibDialog(
        title = ask.title,
        onDismiss = onDismiss,
        actions = {
            LibButton("Cancel", onDismiss)
            LibButton(ask.confirmLabel, { done() }, accent = true, enabled = name.isNotBlank())
        },
    ) {
        LibTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = ask.placeholder,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done() }),
            autoFocus = true,
        )
        if (ask.color != null) {
            Spacer(Modifier.height(16.dp))
            GroupLabel("Colour")
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CRATE_COLORS.forEachIndexed { i, col ->
                    val id = i + 1
                    Box(
                        modifier = Modifier
                            .size(CONTROL_H)
                            .clip(CircleShape)
                            .clickable { color = id },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(col)
                                .border(if (color == id) 3.dp else 0.dp, Palette.Text, CircleShape),
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                LibButton("None", { color = 0 }, active = color == 0)
            }
        }
    }
}

/**
 * Picks the crates for a rekordbox stick (T-059): grouped by the part before
 * the first " / " (which becomes a folder on the stick), with a tick per
 * group, SELECT ALL, and the distinct track count and a rough size.
 */
@Composable
internal fun ExportUsbDialog(
    crates: List<Crate>,
    smartCrates: List<SmartCrate>,
    preTicked: Long?,
    estimate: (Set<Long>) -> Pair<Int, Long>,
    onExport: (Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    // A saved search is listed as a crate with the negative of its id and count -1
    // ("search"); it is resolved to its current results at export time (T-062).
    val usable = remember(crates, smartCrates) {
        crates.filter { it.count > 0 } + smartCrates.map { Crate(-it.id, it.name, count = -1) }
    }
    val groups = remember(usable) {
        usable.groupBy { c ->
            when {
                c.kind != Crate.KIND_USER -> "Plex"
                " / " in c.name -> c.name.substringBefore(" / ")
                else -> ""
            }
        }.toSortedMap(compareBy { it.lowercase() })
    }
    var ticked by remember { mutableStateOf(setOfNotNull(preTicked)) }
    val total by produceState(Pair(0, 0L), ticked) {
        value = withContext(Dispatchers.IO) { estimate(ticked) }
    }
    val mb = total.second / 1_000_000
    LibDialog(
        title = "Export to a rekordbox USB stick",
        message = "A \"Folder / Crate\" name becomes a folder on the stick. A stick this app exported " +
            "before is updated; one made by rekordbox is refused.",
        onDismiss = onDismiss,
        width = 560.dp,
        actions = {
            Text(
                "${ticked.size} crates · ${total.first} tracks · ~" +
                    (if (mb >= 1000) "%.1f GB".format(mb / 1000.0) else "$mb MB"),
                color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            LibButton("Cancel", onDismiss)
            LibButton("Choose stick", { onExport(ticked) }, accent = true, enabled = ticked.isNotEmpty())
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibButton("Select all", { ticked = usable.map { it.id }.toSet() })
            LibButton("Select none", { ticked = emptySet() })
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.heightIn(max = 400.dp)) {
            for ((group, members) in groups) {
                item(key = "g:$group") {
                    val ids = members.map { it.id }.toSet()
                    val all = ids.all { it in ticked }
                    Row(
                        Modifier.fillMaxWidth().height(CONTROL_H)
                            .clickable { ticked = if (all) ticked - ids else ticked + ids },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CheckGlyph(if (all) true else if (ids.any { it in ticked }) null else false)
                        Text(
                            if (group.isEmpty()) "Crates (no folder)" else "All $group",
                            color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                items(members, key = { it.id }) { c ->
                    val on = c.id in ticked
                    Row(
                        Modifier.fillMaxWidth().height(CONTROL_H)
                            .clickable { ticked = if (on) ticked - c.id else ticked + c.id }
                            .padding(start = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CheckGlyph(on)
                        Text(c.name, color = Palette.Text, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(if (c.count < 0) "search" else "${c.count}", color = Palette.TextDim, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/** Tick box glyph: true = ticked, false = empty, null = partly. */
@Composable
internal fun CheckGlyph(on: Boolean?, modifier: Modifier = Modifier) {
    Box(modifier.width(32.dp), contentAlignment = Alignment.CenterStart) {
        Box(
            Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (on != false) Palette.Accent else Color.Transparent)
                .border(1.5.dp, if (on != false) Palette.Accent else Palette.TextDim, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (on != false) {
                Text(if (on == true) "✓" else "–", color = Palette.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

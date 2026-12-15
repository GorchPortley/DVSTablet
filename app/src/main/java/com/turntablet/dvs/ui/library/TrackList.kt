package com.turntablet.dvs.ui.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import com.turntablet.dvs.data.AlbumArt
import com.turntablet.dvs.data.CamelotKey
import com.turntablet.dvs.data.Group
import com.turntablet.dvs.data.KeyMatch
import com.turntablet.dvs.data.Keys
import com.turntablet.dvs.data.TrackEntry
import com.turntablet.dvs.ui.Palette
import com.turntablet.dvs.ui.formatTime
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Optional track-list columns (T-077). Title is always shown. A column with a
 * [weight] shares the free width; the others have a fixed [width] so numbers
 * line up row to row. [sortKey] is the Library.browse sort a header tap picks.
 */
internal enum class Col(
    val id: String,
    val title: String,
    val pickerLabel: String,
    val width: Dp = 0.dp,
    val weight: Float = 0f,
    val sortKey: String? = null,
    val mono: Boolean = false,
) {
    ART("art", "", "Cover art", width = 40.dp),
    ARTIST("artist", "Artist", "Artist", weight = 2f, sortKey = "artist"),
    ALBUM("album", "Album", "Album", weight = 1.6f, sortKey = "album"),
    LABEL("label", "Label", "Label", weight = 1.2f),
    GENRE("genre", "Genre", "Genre", weight = 1.2f),
    KEY("key", "Key", "Key", width = 56.dp, sortKey = "key", mono = true),
    BPM("bpm", "BPM", "BPM", width = 64.dp, sortKey = "bpm", mono = true),
    ENERGY("energy", "E", "Energy", width = 36.dp, sortKey = "energy", mono = true),
    CUES("cues", "Cues", "Hot cues", width = 48.dp, mono = true),
    TIME("time", "Time", "Length", width = 56.dp, mono = true),
    ADDED("added", "Added", "Date added", width = 88.dp, sortKey = "added", mono = true),
    ;

    companion object {
        const val DEFAULT = "art,artist,key,bpm,energy,cues,time"
        fun parse(s: String): ColumnSet {
            val ids = s.split(',').map { it.trim() }.toSet()
            return ColumnSet(entries.filter { it.id in ids })
        }
    }
}

/** Visible columns in display order; immutable so rows can skip recomposition. */
@Immutable
internal class ColumnSet(val cols: List<Col>) {
    operator fun contains(c: Col) = c in cols
    fun serialize() = cols.joinToString(",") { it.id }
    fun toggle(c: Col) = ColumnSet(if (c in cols) cols - c else Col.entries.filter { it in cols || it == c })
}

/** Width of the trailing preview + load buttons, and the A-Z strip gutter after them. */
private val ACTIONS_W = 40.dp + 8.dp + 40.dp + 4.dp + 40.dp
internal val ALPHA_STRIP_GUTTER = 32.dp
private val ROW_PAD = 12.dp
private val TITLE_WEIGHT = 3f

@Composable
private fun RowScope.Cell(c: Col, content: @Composable () -> Unit) {
    val m = if (c.weight > 0f) Modifier.weight(c.weight).padding(end = 12.dp) else Modifier.width(c.width)
    Box(m, contentAlignment = Alignment.CenterStart) { content() }
}

/**
 * Column header: tap a sortable title to sort by it. "Columns" at the end
 * opens the picker, which also holds the key notation (Camelot / musical).
 */
@Composable
internal fun TrackHeader(
    columns: ColumnSet,
    sortBy: String,
    selectMode: Boolean,
    keyCamelot: Boolean,
    onSort: (String) -> Unit,
    onToggleColumn: (Col) -> Unit,
    onToggleKeyFormat: () -> Unit,
) {
    var picker by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(CONTROL_H)
            .background(Palette.Background)
            .padding(start = ROW_PAD),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectMode) Spacer(Modifier.width(32.dp))
        if (Col.ART in columns) Spacer(Modifier.width(Col.ART.width + 12.dp))
        HeaderText("Title", "title", sortBy, onSort, Modifier.weight(TITLE_WEIGHT).padding(end = 12.dp))
        for (c in columns.cols) {
            if (c == Col.ART) continue
            val title = if (c == Col.KEY && !keyCamelot) "Note" else c.title
            val m = if (c.weight > 0f) Modifier.weight(c.weight).padding(end = 12.dp) else Modifier.width(c.width)
            HeaderText(title, c.sortKey, sortBy, onSort, m)
        }
        Box(Modifier.width(ACTIONS_W + ALPHA_STRIP_GUTTER).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(RADIUS)
                        .clickable { picker = true }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Columns ▾", color = Palette.TextDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                LibMenu(
                    expanded = picker,
                    onDismiss = { picker = false },
                    items = Col.entries.map { c ->
                        MenuItem(c.pickerLabel, checked = c in columns) { onToggleColumn(c); picker = true }
                    } + MenuDivider + listOf(
                        MenuItem("Key as Camelot (8A)", checked = keyCamelot) { if (!keyCamelot) onToggleKeyFormat() },
                        MenuItem("Key as note (Am)", checked = !keyCamelot) { if (keyCamelot) onToggleKeyFormat() },
                    ),
                )
            }
        }
    }
}

@Composable
private fun HeaderText(title: String, sortKey: String?, sortBy: String, onSort: (String) -> Unit, modifier: Modifier) {
    val on = sortKey != null && sortKey == sortBy
    Box(
        modifier = modifier
            .fillMaxHeight()
            .then(if (sortKey != null) Modifier.clickable { onSort(sortKey) } else Modifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            if (on) "${title.uppercase()} ▾" else title.uppercase(),
            color = if (on) Palette.Accent else Palette.TextDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
        )
    }
}

private val addedFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
private val playedFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

@Composable
internal fun TrackRow(
    track: TrackEntry,
    columns: ColumnSet,
    isSelected: Boolean,
    selectMode: Boolean,
    ticked: Boolean,
    /** null for a local file; for a Plex track, whether its file is on the tablet. */
    offline: Boolean?,
    referenceKey: CamelotKey?,
    keyCamelot: Boolean,
    /** Played for 30 s this session (T-069): dimmed with a check. */
    played: Boolean,
    /** Play time (ms) inside an open HISTORY session, else 0. */
    playedAt: Long,
    artDir: File,
    artGeneration: Int,
    previewEnabled: Boolean,
    onPreview: () -> Unit,
    onSelect: () -> Unit,
    onLoad: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_H)
            .background(if (isSelected || ticked) Palette.Selection else Palette.Panel)
            .drawBehind {
                drawLine(Palette.Divider, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
            }
            .clickable { onSelect() }
            .alpha(if (played) 0.5f else 1f)
            .padding(start = ROW_PAD),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectMode) CheckGlyph(ticked)
        if (Col.ART in columns) {
            Cover(artDir, track.key, artGeneration, Col.ART.width - 8.dp)
            Spacer(Modifier.width(20.dp))
        }
        Row(Modifier.weight(TITLE_WEIGHT).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            // Filled: on the tablet, plays with no network. Hollow: fetched
            // from the server when loaded.
            if (offline != null) {
                Text(
                    if (offline) "●" else "○",
                    color = if (offline) Palette.Accent else Palette.TextDim,
                    fontSize = 10.sp,
                    modifier = Modifier.width(16.dp),
                )
            }
            if (playedAt > 0L) {
                Text(
                    playedFormat.format(Date(playedAt)),
                    color = Palette.TextDim,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(48.dp),
                )
            }
            if (played) {
                Text("✓", color = Palette.Accent, fontSize = 13.sp, modifier = Modifier.width(16.dp))
            }
            Text(
                track.title,
                color = Palette.Text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        for (c in columns.cols) {
            when (c) {
                Col.ART -> {}
                Col.ARTIST -> Cell(c) { DimText(track.artist) }
                Col.ALBUM -> Cell(c) { DimText(track.album) }
                Col.LABEL -> Cell(c) { DimText(track.label) }
                Col.GENRE -> Cell(c) { DimText(track.genre) }
                Col.KEY -> Cell(c) {
                    // Tint by harmonic match with the playing deck; untinted when nothing plays.
                    val keyColor = run {
                        val k = Keys.parse(track.musicalKey)
                        if (track.musicalKey.isBlank()) Palette.TextDim
                        else if (referenceKey == null || k == null) Palette.Accent
                        else when (Keys.match(referenceKey, k)) {
                            KeyMatch.FULL -> Palette.Accent
                            KeyMatch.WEAK -> Palette.Accent.copy(alpha = 0.5f)
                            KeyMatch.NONE -> Palette.TextDim
                        }
                    }
                    // Only rekordbox supplies a key; files imported from a folder
                    // have none, so a dash rather than a blank keeps the column
                    // from looking broken.
                    MonoText(if (track.musicalKey.isBlank()) "—" else Keys.display(track.musicalKey, keyCamelot), keyColor)
                }
                Col.BPM -> Cell(c) {
                    MonoText(if (track.bpm > 0) "%.1f".format(track.bpm) else "—", if (track.analyzed) Palette.Text else Palette.TextDim)
                }
                Col.ENERGY -> Cell(c) { MonoText(if (track.energy > 0) track.energy.toString() else "", Palette.Accent) }
                Col.CUES -> Cell(c) { MonoText(if (track.cueCount > 0) track.cueCount.toString() else "", Palette.Accent) }
                Col.TIME -> Cell(c) { MonoText(formatTime(track.duration), Palette.TextDim) }
                Col.ADDED -> Cell(c) {
                    MonoText(if (track.addedAt > 0) addedFormat.format(Date(track.addedAt)) else "", Palette.TextDim)
                }
            }
        }
        Row(Modifier.width(ACTIONS_W), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RADIUS)
                    .clickable { onPreview() },
                contentAlignment = Alignment.Center,
            ) {
                Text("▶", color = if (previewEnabled) Palette.Accent else Palette.TextDim, fontSize = 14.sp)
            }
            Spacer(Modifier.width(8.dp))
            for (d in 0 until 2) {
                if (d > 0) Spacer(Modifier.width(4.dp))
                if (selectMode) {
                    Spacer(Modifier.width(40.dp))
                    continue
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .padding(vertical = 2.dp)
                        .clip(SMALL_RADIUS)
                        .background(Palette.deck(d).copy(alpha = 0.16f))
                        .border(1.dp, Palette.deck(d), SMALL_RADIUS)
                        .clickable { onLoad(d) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${d + 1}", color = Palette.deck(d), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // Room for the A-Z strip, which sits over the right edge of the list.
        // Reserved even when the strip is hidden so the columns do not jump
        // when the sort changes.
        Spacer(Modifier.width(ALPHA_STRIP_GUTTER))
    }
}

@Composable
private fun DimText(s: String) {
    Text(s, color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun MonoText(s: String, color: androidx.compose.ui.graphics.Color) {
    Text(s, color = color, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
}

@Composable
internal fun GroupList(
    facet: String,
    groups: List<Group>,
    onOpen: (Group) -> Unit,
    selectMode: Boolean,
    selectedGroups: Set<String>,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(CONTROL_H)
                .background(Palette.Background)
                .padding(start = ROW_PAD),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GroupLabel("${groups.size} ${facetPlural(facet)}", Modifier.weight(1f))
            GroupLabel("Tracks", Modifier.width(80.dp))
            Spacer(Modifier.width(ALPHA_STRIP_GUTTER))
        }
        if (groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing here", color = Palette.TextDim, fontSize = 16.sp)
            }
            return@Column
        }
        val groupLetters = remember(groups) { firstIndexByLetter(groups.size) { i -> groups[i].name } }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                // Names repeat across playlists and collections; the index keeps keys unique.
                items(groups.size, key = { i -> "$i/${groups[i].id}/${groups[i].name}" }) { i ->
                    val g = groups[i]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(ROW_H)
                            .background(Palette.Panel)
                            .drawBehind {
                                drawLine(Palette.Divider, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
                            }
                            .clickable { onOpen(g) }
                            .padding(start = ROW_PAD),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selectMode) CheckGlyph("${g.id}/${g.name}" in selectedGroups)
                        Text(
                            g.name,
                            Modifier.weight(1f),
                            Palette.Text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${g.count}",
                            Modifier.width(80.dp),
                            Palette.TextDim,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Spacer(Modifier.width(ALPHA_STRIP_GUTTER))
                    }
                }
            }
            AlphaJumpStrip(groupLetters, listState, Modifier.align(Alignment.CenterEnd))
        }
    }
}

internal val facets = listOf(
    "tracks" to "Tracks",
    "artist" to "Artists",
    "album" to "Albums",
    "label" to "Labels",
    "genre" to "Genres",
    "playlist" to "Playlists",
    "collection" to "Collections",
    "history" to "History",
)

internal fun facetPlural(facet: String) =
    if (facet == "history") "Sessions" else facets.firstOrNull { it.first == facet }?.second ?: "Tracks"

private val jumpLetters: List<Char> = listOf('#') + ('A'..'Z').toList()
private val jumpExtra = mapOf('Æ' to 'A', 'Ø' to 'O', 'Ł' to 'L', 'Đ' to 'D', 'ß' to 'S', 'Œ' to 'O')

/** Strip letter for a list key: case/accent folded, leading "The " ignored, everything else '#'. */
private fun jumpLetter(raw: String): Char {
    var s = raw.trim()
    if (s.length > 4 && s.startsWith("the ", ignoreCase = true)) s = s.substring(4).trimStart()
    val c = s.firstOrNull() ?: return '#'
    jumpExtra[c.uppercaseChar()]?.let { return it }
    val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
        .firstOrNull { Character.getType(it) != Character.NON_SPACING_MARK.toInt() } ?: return '#'
    val u = base.uppercaseChar()
    return if (u in 'A'..'Z') u else '#'
}

/** Letter -> index of the first row with that letter. */
internal fun firstIndexByLetter(n: Int, key: (Int) -> String): Map<Char, Int> {
    val m = HashMap<Char, Int>()
    for (i in 0 until n) m.getOrPut(jumpLetter(key(i))) { i }
    return m
}

/**
 * A-Z strip down the right edge of a list. Tap or drag to jump the list to the
 * first row under that letter (or the next letter that has rows).
 */
@Composable
internal fun AlphaJumpStrip(
    firstIndex: Map<Char, Int>,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val letters by rememberUpdatedState(firstIndex)
    var touched by remember { mutableStateOf<Char?>(null) }
    BoxWithConstraints(modifier.fillMaxHeight().width(28.dp)) {
        val fontSp = (maxHeight.value / jumpLetters.size * 0.7f).coerceIn(5f, 12f)
        Column(
            Modifier
                .fillMaxSize()
                .background(Palette.Background.copy(alpha = 0.55f))
                .pointerInput(Unit) {
                    fun jump(y: Float) {
                        val n = jumpLetters.size
                        val i = (y / size.height * n).toInt().coerceIn(0, n - 1)
                        touched = jumpLetters[i]
                        val target = (i until n).firstNotNullOfOrNull { letters[jumpLetters[it]] } ?: return
                        scope.launch { listState.scrollToItem(target) }
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        jump(down.position.y)
                        do {
                            val ev = awaitPointerEvent()
                            ev.changes.firstOrNull()?.let { jump(it.position.y); it.consume() }
                        } while (ev.changes.any { it.pressed })
                        touched = null
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            jumpLetters.forEach { ch ->
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        ch.toString(),
                        color = if (touched == ch) Palette.Accent
                        else if (ch in firstIndex) Palette.Text else Palette.TextDim.copy(alpha = 0.35f),
                        fontSize = fontSp.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
    touched?.let { ch ->
        Popup(alignment = Alignment.Center) {
            Box(
                Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Palette.PanelHigh)
                    .border(2.dp, Palette.Accent, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(ch.toString(), color = Palette.Accent, fontSize = 48.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Cached album art at a fixed size, with a neutral placeholder when a track
 * has none.
 *
 * Keyed on the cache key and the art generation, so a row that drew before
 * the art was extracted picks it up once it lands, without holding every
 * bitmap in view-model state.
 */
@Composable
internal fun Cover(
    artDir: File,
    trackKey: String,
    generation: Int,
    size: Dp,
) {
    // Decoded off the main thread; a row already in the memory cache draws
    // its art on the first frame with no I/O.
    val bmp by produceState(AlbumArt.cached(trackKey), trackKey, generation) {
        value = AlbumArt.cached(trackKey)
        value = withContext(Dispatchers.IO) { AlbumArt.load(artDir, trackKey) }
    }
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(4.dp))
            .background(Palette.Background),
        contentAlignment = Alignment.Center,
    ) {
        val img = bmp
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("♪", color = Palette.TextDim.copy(alpha = 0.5f), fontSize = (size.value / 2.4f).sp)
        }
    }
}

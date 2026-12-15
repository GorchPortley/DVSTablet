package com.turntablet.dvs.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.heightIn
import java.text.Normalizer
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import com.turntablet.dvs.data.AlbumArt
import java.io.File
import androidx.compose.foundation.Canvas
import com.turntablet.dvs.data.CamelotKey
import com.turntablet.dvs.data.Crate
import com.turntablet.dvs.data.KeyMatch
import com.turntablet.dvs.data.Keys
import com.turntablet.dvs.data.Group
import com.turntablet.dvs.data.SmartCrate
import com.turntablet.dvs.data.Source
import com.turntablet.dvs.data.Waveform
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.data.TrackEntry

@Composable
fun LibraryPane(
    tracks: List<TrackEntry>,
    searchTerm: String,
    sortBy: String,
    selected: TrackEntry?,
    status: String,
    sources: List<Source>,
    activeSource: Source?,
    onSelectSource: (Source?) -> Unit,
    onRemoveSource: (Source) -> Unit,
    onPurge: () -> Unit,
    crates: List<Crate>,
    activeCrate: Crate?,
    onSearch: (String) -> Unit,
    onSort: (String) -> Unit,
    onSelect: (TrackEntry) -> Unit,
    onLoad: (Int, TrackEntry) -> Unit,
    onAddFolder: () -> Unit,
    onAddRekordbox: () -> Unit,
    onAnalyze: () -> Unit,
    onSelectCrate: (Crate?) -> Unit,
    unsortedView: Boolean,
    unsortedCount: Int,
    onSelectUnsorted: () -> Unit,
    /** Open sort mode on the current track list (T-058). */
    onStartSort: () -> Unit = {},
    onCreateCrate: (String) -> Unit,
    onAddToCrate: (Crate) -> Unit,
    onSetBpm: (TrackEntry, Double) -> Unit,
    onGridHere: (Int) -> Unit,
    onNudgeGrid: (TrackEntry, Double) -> Unit,
    onNudgeGridBeats: (TrackEntry, Double) -> Unit,
    onReanalyze: (TrackEntry) -> Unit,
    quickTags: List<String>,
    onSetEnergy: (Int) -> Unit,
    onSetTags: (String) -> Unit,
    selectedWaveform: Waveform?,
    previewAnchor: Double,
    onPreviewAnchor: (Double) -> Unit,
    onDeleteCrate: (Crate) -> Unit,
    /** Folders in the strip and saved searches (T-062). */
    smartCrates: List<SmartCrate> = emptyList(),
    openCrateFolder: String = "",
    onToggleCrateFolder: (String) -> Unit = {},
    crateFolderCounts: (List<Crate>) -> Map<String, Int> = { emptyMap() },
    onSaveSearch: (String) -> Unit = {},
    onSelectSmartCrate: (SmartCrate) -> Unit = {},
    onDeleteSmartCrate: (SmartCrate) -> Unit = {},
    /** Rename + recolour a user crate (T-057). */
    onEditCrate: (Crate, String, Int) -> Unit = { _, _, _ -> },
    /** Take the highlighted track out of the open crate. */
    onRemoveFromCrate: () -> Unit = {},
    /** File the highlighted track into a crate and remove it from the open one. */
    onMoveToCrate: (Crate) -> Unit = {},
    /** Key of the playing deck, and whether the KEY column shows Camelot (T-071). */
    referenceKey: CamelotKey? = null,
    keyCamelot: Boolean = true,
    onToggleKeyFormat: () -> Unit = {},
    /** Tracks played this session (dimmed), and play times inside an open HISTORY session (T-069). */
    playedIds: Set<Long> = emptySet(),
    historyTimes: Map<Long, Long> = emptyMap(),
    onNewSession: () -> Unit = {},
    artDir: File,
    artGeneration: Int,
    previewTrack: TrackEntry?,
    previewPlaying: () -> Boolean,
    previewPosition: () -> Double,
    previewDuration: Double,
    previewEnabled: Boolean,
    onPreview: (TrackEntry) -> Unit,
    onTogglePreview: () -> Unit,
    onStopPreview: () -> Unit,
    onSeekPreview: (Double) -> Unit,
    facet: String,
    groups: List<Group>,
    drill: String?,
    onFacet: (String) -> Unit,
    onOpenGroup: (Group) -> Unit,
    onCloseGroup: () -> Unit,
    onPlex: () -> Unit,
    offlineKeys: Set<String>,
    offlineBusy: Boolean,
    onKeepOffline: (List<TrackEntry>) -> Unit,
    onRemoveOffline: (TrackEntry) -> Unit,
    /** ON TABLET filter and multi-select (T-047). */
    onTablet: Boolean,
    onToggleOnTablet: () -> Unit,
    selectMode: Boolean,
    onToggleSelectMode: () -> Unit,
    selection: List<TrackEntry>,
    selectedGroups: Set<String>,
    onToggleTrack: (TrackEntry) -> Unit,
    onToggleGroup: (Group) -> Unit,
    onAddSelectionToCrate: (Crate?, String) -> Unit,
    /** Select everything in view (T-056): toggles ALL/NONE, or enters select mode with ALL. */
    onSelectAll: (List<TrackEntry>, Boolean) -> Unit,
    canUndoBatch: Boolean,
    onUndoBatch: () -> Unit,
    /** rekordbox USB export of the crate in view (T-036); tapping while busy stops it. */
    exportBusy: Boolean = false,
    onExportUsb: () -> Unit = {},
    /** Crates ticked in the EXPORT USB dialog (T-059); the caller then opens the folder picker. */
    onExportCrates: (Set<Long>) -> Unit = {},
    /** (distinct tracks, rough bytes) for the ticked crates; blocking. */
    exportEstimate: (Set<Long>) -> Pair<Int, Long> = { Pair(0, 0L) },
    trackListState: LazyListState,
    groupListState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val showingGroups = facet != "tracks" && drill == null
    // Plex tracks in view that are not on the tablet yet - what KEEP OFFLINE would fetch.
    val toFetch = remember(tracks, offlineKeys, showingGroups) {
        if (showingGroups) 0 else tracks.count { it.isPlex && it.key !in offlineKeys }
    }
    var confirmOffline by remember(tracks) { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    if (showExport) {
        ExportUsbDialog(
            crates = crates,
            smartCrates = smartCrates,
            preTicked = activeCrate?.id,
            estimate = exportEstimate,
            onExport = { showExport = false; onExportCrates(it) },
            onDismiss = { showExport = false },
        )
    }
    // MOVE mode: a chip's + moves the highlighted track instead of copying it.
    val inUserCrate = activeCrate?.kind == Crate.KIND_USER
    var moveMode by remember { mutableStateOf(false) }
    if (moveMode && (!inUserCrate || selected == null)) moveMode = false

    Column(modifier = modifier.background(Palette.Panel)) {

        // ---- toolbar ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.PanelHigh)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                    value = searchTerm,
                    onValueChange = onSearch,
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.Text, fontSize = 13.sp),
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (searchTerm.isEmpty()) {
                            Text(
                                if (showingGroups) "Search ${facetPlural(facet).lowercase()}…"
                                else "Search title, artist, album, label…",
                                color = Palette.TextDim,
                                fontSize = 13.sp,
                            )
                        }
                        inner()
                    },
                )
            }

            Spacer(Modifier.width(8.dp))
            listOf("artist" to "ARTIST", "title" to "TITLE", "key" to "KEY", "bpm" to "BPM", "energy" to "NRG", "added" to "ADDED")
                .forEach { (key, label) ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                if (sortBy == key) Palette.Accent.copy(alpha = 0.2f)
                                else Palette.Panel,
                            )
                            .clickable { onSort(key) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            color = if (sortBy == key) Palette.Accent else Palette.TextDim,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }

            Spacer(Modifier.width(4.dp))
            if (facet == "history") {
                ToolbarButton("NEW SESSION", onNewSession)
                Spacer(Modifier.width(4.dp))
            }
            ToolbarButton(if (onTablet) "ON TABLET \u2713" else "ON TABLET", onToggleOnTablet)
            Spacer(Modifier.width(4.dp))
            ToolbarButton(if (selectMode) "SELECT \u2713" else "SELECT", onToggleSelectMode)
            Spacer(Modifier.width(4.dp))
            if (!selectMode && !showingGroups && tracks.isNotEmpty()) {
                ToolbarButton("SELECT ALL") { onSelectAll(tracks, true) }
                Spacer(Modifier.width(4.dp))
            }
            if (!selectMode && !showingGroups && tracks.isNotEmpty()) {
                ToolbarButton("SORT", onStartSort)
                Spacer(Modifier.width(4.dp))
            }
            if (canUndoBatch) {
                ToolbarButton("UNDO", onUndoBatch)
                Spacer(Modifier.width(4.dp))
            }
            if (inUserCrate && selected != null && !selectMode && !showingGroups) {
                ToolbarButton(if (moveMode) "MOVE ✓" else "MOVE") { moveMode = !moveMode }
                Spacer(Modifier.width(4.dp))
                ToolbarButton("REMOVE", onRemoveFromCrate)
                Spacer(Modifier.width(4.dp))
            }
            ToolbarButton("+ FOLDER", onAddFolder)
            Spacer(Modifier.width(4.dp))
            ToolbarButton("+ REKORDBOX USB", onAddRekordbox)
            Spacer(Modifier.width(4.dp))
            ToolbarButton("PLEX", onPlex)
            Spacer(Modifier.width(4.dp))
            // Fetching a whole crate is slow and takes real storage, so it
            // says how many first and wants a second tap.
            if (offlineBusy) {
                ToolbarButton("STOP FETCH") { onKeepOffline(emptyList()) }
                Spacer(Modifier.width(4.dp))
            } else if (toFetch > 0) {
                ToolbarButton(if (confirmOffline) "FETCH $toFetch?" else "KEEP OFFLINE") {
                    if (confirmOffline) onKeepOffline(tracks)
                    confirmOffline = !confirmOffline
                }
                Spacer(Modifier.width(4.dp))
            }
            // rekordbox USB export: only for a crate, Plex playlist or collection.
            if (exportBusy) {
                ToolbarButton("STOP EXPORT", onExportUsb)
                Spacer(Modifier.width(4.dp))
            } else if (activeCrate != null && !showingGroups && tracks.isNotEmpty()) {
                ToolbarButton("EXPORT USB") { showExport = true }
                Spacer(Modifier.width(4.dp))
            }
            ToolbarButton("PURGE MISSING", onPurge)
            Spacer(Modifier.width(4.dp))
            ToolbarButton("ANALYSE", onAnalyze)
        }

        if (status.isNotBlank()) {
            Text(
                status,
                color = Palette.Warn,
                fontSize = 11.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Background)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (previewTrack != null) {
            PreviewBar(
                track = previewTrack,
                playingNow = previewPlaying,
                positionNow = previewPosition,
                duration = previewDuration,
                onToggle = onTogglePreview,
                onStop = onStopPreview,
                onSeek = onSeekPreview,
            )
        }

        // ---- sources ----
        SourceBar(
            sources = sources,
            active = activeSource,
            onSelect = onSelectSource,
            onRemove = onRemoveSource,
        )

        // ---- browse by ----
        FacetBar(
            facet = facet,
            drill = drill,
            hasPlaylists = crates.any { it.kind == Crate.KIND_PLEX_PLAYLIST },
            hasCollections = crates.any { it.kind == Crate.KIND_PLEX_COLLECTION },
            onFacet = onFacet,
            onCloseGroup = onCloseGroup,
        )

        // ---- crates ----
        // Synced playlists and collections can run to hundreds, which is
        // what the browse row is for; this strip stays the user's own.
        CrateBar(
            crates = crates.filter { it.kind == Crate.KIND_USER },
            active = activeCrate,
            unsortedView = unsortedView,
            unsortedCount = unsortedCount,
            onSelectUnsorted = onSelectUnsorted,
            canAdd = selected != null,
            onSelectCrate = onSelectCrate,
            onCreateCrate = onCreateCrate,
            onAddToCrate = { c -> if (moveMode) onMoveToCrate(c) else onAddToCrate(c) },
            onDeleteCrate = onDeleteCrate,
            onEditCrate = onEditCrate,
            moveMode = moveMode,
            smartCrates = smartCrates,
            searchTerm = searchTerm,
            openFolder = openCrateFolder,
            onToggleFolder = onToggleCrateFolder,
            folderCounts = crateFolderCounts,
            onSaveSearch = onSaveSearch,
            onSelectSmart = onSelectSmartCrate,
            onDeleteSmart = onDeleteSmartCrate,
        )

        if (selectMode) {
            SelectionBar(
                selection = selection,
                view = if (showingGroups) emptyList() else tracks,
                onSelectAll = { onSelectAll(tracks, false) },
                crates = crates.filter { it.kind == Crate.KIND_USER },
                offlineKeys = offlineKeys,
                offlineBusy = offlineBusy,
                onAddToCrate = onAddSelectionToCrate,
                onKeepOffline = onKeepOffline,
                onDone = onToggleSelectMode,
            )
        }

        // ---- selected track editor ----
        if (selected != null && !selectMode) {
            TrackEditBar(
                track = selected,
                offline = if (selected.isPlex) selected.key in offlineKeys else null,
                offlineBusy = offlineBusy,
                onKeepOffline = onKeepOffline,
                onRemoveOffline = onRemoveOffline,
                onSetBpm = onSetBpm,
                onGridHere = onGridHere,
                onNudgeGrid = onNudgeGrid,
                onNudgeGridBeats = onNudgeGridBeats,
                onReanalyze = onReanalyze,
                quickTags = quickTags,
                onSetEnergy = onSetEnergy,
                onSetTags = onSetTags,
                waveform = selectedWaveform,
                previewAnchor = previewAnchor,
                onPreviewAnchor = onPreviewAnchor,
                artDir = artDir,
                artGeneration = artGeneration,
            )
        }

        if (showingGroups) {
            GroupList(facet, groups, if (selectMode) onToggleGroup else onOpenGroup, selectMode, selectedGroups, groupListState, Modifier.fillMaxSize())
            return@Column
        }

        // ---- column headers ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Background)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Spacer(Modifier.width(36.dp))
            Text("TITLE", Modifier.weight(3f), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text("ARTIST", Modifier.weight(2f), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(
                if (keyCamelot) "KEY" else "NOTE",
                Modifier.width(44.dp).clickable { onToggleKeyFormat() },
                Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold,
            )
            Text("BPM", Modifier.width(52.dp), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text("E", Modifier.width(20.dp), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text("CUES", Modifier.width(32.dp), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text("TIME", Modifier.width(52.dp), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(96.dp + ALPHA_STRIP_GUTTER))
        }

        if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No tracks yet", color = Palette.TextDim, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (drill != null || searchTerm.isNotBlank()) "Nothing matches here."
                        else "Use + FOLDER for music on the tablet, or PLEX to link your server.",
                        color = Palette.TextDim,
                        fontSize = 12.sp,
                    )
                }
            }
        } else {
            val jumpOn = sortBy == "artist" || sortBy == "title"
            val trackLetters = remember(tracks, sortBy) {
                if (!jumpOn) emptyMap()
                else firstIndexByLetter(tracks.size) { i ->
                    if (sortBy == "title") tracks[i].title else tracks[i].artist
                }
            }
            Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), state = trackListState) {
                items(tracks, key = { it.id }) { t ->
                    TrackRow(
                        track = t,
                        isSelected = selected?.id == t.id,
                        selectMode = selectMode,
                        ticked = selectMode && selection.any { it.id == t.id },
                        offline = if (t.isPlex) t.key in offlineKeys else null,
                        referenceKey = referenceKey,
                        keyCamelot = keyCamelot,
                        played = t.id in playedIds,
                        playedAt = historyTimes[t.id] ?: 0L,
                        artDir = artDir,
                    artGeneration = artGeneration,
                    previewEnabled = previewEnabled,
                    onPreview = { onPreview(t) },
                    onSelect = { if (selectMode) onToggleTrack(t) else onSelect(t) },
                        onLoad = { deck -> onLoad(deck, t) },
                    )
                }
            }
            if (jumpOn) AlphaJumpStrip(trackLetters, trackListState, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

private val facets = listOf(
    "tracks" to "TRACKS",
    "artist" to "ARTISTS",
    "album" to "ALBUMS",
    "label" to "LABELS",
    "genre" to "GENRES",
    "playlist" to "PLAYLISTS",
    "collection" to "COLLECTIONS",
    "history" to "HISTORY",
)

private fun facetPlural(facet: String) = if (facet == "history") "SESSIONS" else facets.firstOrNull { it.first == facet }?.second ?: "TRACKS"

/**
 * Browse strip: turns the track list into a list of artists, labels,
 * playlists and so on. A server library is far too big to scroll flat, and
 * far too many playlists to lay out as chips.
 */
@Composable
private fun FacetBar(
    facet: String,
    drill: String?,
    hasPlaylists: Boolean,
    hasCollections: Boolean,
    onFacet: (String) -> Unit,
    onCloseGroup: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Panel)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("BROWSE", color = Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        facets.forEach { (key, label) ->
            if (key == "playlist" && !hasPlaylists) return@forEach
            if (key == "collection" && !hasCollections) return@forEach
            val on = facet == key
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (on) Palette.Accent.copy(alpha = 0.2f) else Palette.PanelHigh)
                    .border(1.dp, if (on) Palette.Accent else Palette.Border, RoundedCornerShape(5.dp))
                    .clickable { onFacet(key) }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            ) {
                Text(
                    label,
                    color = if (on) Palette.Accent else Palette.Text,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        if (drill != null) {
            Spacer(Modifier.width(8.dp))
            // What is open, and the way back out of it.
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Palette.Warn.copy(alpha = 0.15f))
                    .border(1.dp, Palette.Warn, RoundedCornerShape(5.dp))
                    .clickable { onCloseGroup() }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "‹  $drill",
                    color = Palette.Warn,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GroupList(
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
                .background(Palette.Background)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                "${groups.size} ${facetPlural(facet)}",
                Modifier.weight(1f), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold,
            )
            Text("TRACKS", Modifier.width(70.dp), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
        if (groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing here", color = Palette.TextDim, fontSize = 15.sp)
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
                        .background(Palette.Panel)
                        .clickable { onOpen(g) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectMode) {
                        Text(
                            if ("${g.id}/${g.name}" in selectedGroups) "\u2611" else "\u2610",
                            color = Palette.Accent,
                            fontSize = 14.sp,
                            modifier = Modifier.width(24.dp),
                        )
                    }
                    Text(
                        g.name,
                        Modifier.weight(1f),
                        Palette.Text,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${g.count}",
                        Modifier.width(70.dp),
                        Palette.TextDim,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
        AlphaJumpStrip(groupLetters, listState, Modifier.align(Alignment.CenterEnd))
        }
    }
}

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
private fun firstIndexByLetter(n: Int, key: (Int) -> String): Map<Char, Int> {
    val m = HashMap<Char, Int>()
    for (i in 0 until n) m.getOrPut(jumpLetter(key(i))) { i }
    return m
}

/**
 * A-Z strip down the right edge of a list. Tap or drag to jump the list to the
 * first row under that letter (or the next letter that has rows).
 */
@Composable
private fun AlphaJumpStrip(
    firstIndex: Map<Char, Int>,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val letters by rememberUpdatedState(firstIndex)
    var touched by remember { mutableStateOf<Char?>(null) }
    BoxWithConstraints(modifier.fillMaxHeight().width(26.dp)) {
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
                    )
                }
            }
        }
    }
    touched?.let { ch ->
        Popup(alignment = Alignment.Center) {
            Box(
                Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.PanelHigh)
                    .border(2.dp, Palette.Accent, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(ch.toString(), color = Palette.Accent, fontSize = 48.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Source strip: one tab per imported folder or stick, so a friend's USB does
 * not get mixed in with the music on the tablet. The x removes that source
 * and everything that came from it.
 */
@Composable
private fun SourceBar(
    sources: List<Source>,
    active: Source?,
    onSelect: (Source?) -> Unit,
    onRemove: (Source) -> Unit,
) {
    if (sources.isEmpty()) return
    var confirming by remember { mutableStateOf<Long?>(null) }
    // A stale SURE? must not turn a later stray tap into a delete.
    androidx.compose.runtime.LaunchedEffect(confirming) {
        if (confirming != null) {
            kotlinx.coroutines.delay(3000)
            confirming = null
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Panel)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("SOURCES", color = Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            item {
                SourceChip(
                    label = "All",
                    selected = active == null,
                    onClick = { onSelect(null) },
                    onRemove = null,
                    confirming = false,
                )
            }
            items(sources, key = { it.id }) { src ->
                SourceChip(
                    label = "${src.name} (${src.count})",
                    selected = active?.id == src.id,
                    tag = when (src.kind) {
                        Source.KIND_REKORDBOX -> "USB  "
                        Source.KIND_PLEX -> "PLEX  "
                        else -> ""
                    },
                    onClick = { onSelect(src) },
                    onRemove = {
                        // Two taps: removing a source throws away every track
                        // that came from it, which is not worth doing by
                        // accident on a touchscreen.
                        if (confirming == src.id) {
                            confirming = null
                            onRemove(src)
                        } else {
                            confirming = src.id
                        }
                    },
                    confirming = confirming == src.id,
                )
            }
        }
    }
}

@Composable
private fun SourceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?,
    confirming: Boolean,
    tag: String = "",
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(
                when {
                    confirming -> Palette.Danger.copy(alpha = 0.25f)
                    selected -> Palette.Accent.copy(alpha = 0.2f)
                    else -> Palette.PanelHigh
                },
            )
            .border(
                1.dp,
                when {
                    confirming -> Palette.Danger
                    selected -> Palette.Accent
                    else -> Palette.Border
                },
                RoundedCornerShape(5.dp),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            tag + label,
            color = if (selected) Palette.Accent else Palette.Text,
            fontSize = 11.sp,
            maxLines = 1,
            modifier = Modifier
                .clickable { onClick() }
                .padding(horizontal = 9.dp, vertical = 5.dp),
        )
        if (onRemove != null) {
            Text(
                if (confirming) "SURE?" else "x",
                color = if (confirming) Palette.Danger else Palette.TextDim,
                fontSize = if (confirming) 9.sp else 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clickable { onRemove() }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
            )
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
private fun Cover(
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
            .clip(RoundedCornerShape(3.dp))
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
            Text("\u266A", color = Palette.TextDim.copy(alpha = 0.5f), fontSize = (size.value / 2.4f).sp)
        }
    }
}

/**
 * Transport for the preview player, shown only while something is cued.
 *
 * Deliberately at the top of the library rather than on a deck: it is not a
 * deck, and putting it near the track list is where it gets used.
 */
@Composable
private fun PreviewBar(
    track: TrackEntry,
    // Providers: the position moves ~30x/s, so it is read here and only
    // this bar recomposes, not the screen that hosts the library.
    playingNow: () -> Boolean,
    positionNow: () -> Double,
    duration: Double,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onSeek: (Double) -> Unit,
) {
    val playing = playingNow()
    val position = positionNow()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.PanelHigh)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("PREVIEW", color = Palette.Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        ToolbarButton(if (playing) "PAUSE" else "PLAY") { onToggle() }
        Spacer(Modifier.width(4.dp))
        ToolbarButton("STOP") { onStop() }
        Spacer(Modifier.width(8.dp))
        Text(
            track.title,
            color = Palette.Text,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(240.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "%s / %s".format(formatTime(position), formatTime(duration)),
            color = Palette.TextDim,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.width(8.dp))
        // Tap anywhere along the bar to scrub.
        Box(
            Modifier
                .weight(1f)
                .height(18.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Palette.Background)
                .pointerInput(duration) {
                    detectTapGestures { o -> onSeek(o.x / size.width.toDouble()) }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                if (duration > 0) {
                    val w = (position / duration).coerceIn(0.0, 1.0).toFloat() * size.width
                    drawRect(
                        color = Palette.Accent.copy(alpha = 0.45f),
                        size = androidx.compose.ui.geometry.Size(w, size.height),
                    )
                }
            }
        }
    }
}

/** Multi-select bar: file the ticked tracks into a crate, or fetch them offline. */
@Composable
private fun SelectionBar(
    selection: List<TrackEntry>,
    view: List<TrackEntry>,
    onSelectAll: () -> Unit,
    crates: List<Crate>,
    offlineKeys: Set<String>,
    offlineBusy: Boolean,
    onAddToCrate: (Crate?, String) -> Unit,
    onKeepOffline: (List<TrackEntry>) -> Unit,
    onDone: () -> Unit,
) {
    var naming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    // Big batches (> 50) want a second tap: -2 = none pending, -1 = + NEW, else crate id.
    var confirming by remember(selection.size) { mutableStateOf(-2L) }
    androidx.compose.runtime.LaunchedEffect(confirming) {
        if (confirming != -2L) {
            kotlinx.coroutines.delay(3000)
            confirming = -2L
        }
    }
    val big = selection.size > 50
    val viewIds = remember(view) { view.map { it.id }.toSet() }
    val allSelected = viewIds.isNotEmpty() && selection.map { it.id }.containsAll(viewIds)
    val toFetch = selection.filter { it.isPlex && it.key !in offlineKeys }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.PanelHigh)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${selection.size} selected", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(6.dp))
        if (view.isNotEmpty()) {
            ToolbarButton(if (allSelected) "NONE" else "ALL", onSelectAll)
            Spacer(Modifier.width(6.dp))
        }
        Text("ADD TO", color = Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(6.dp))
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(crates, key = { it.id }) { c ->
                ToolbarButton(if (confirming == c.id) "${selection.size} -> SURE?" else c.name) {
                    if (selection.isNotEmpty()) {
                        if (big && confirming != c.id) confirming = c.id
                        else onAddToCrate(c, "")
                    }
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        if (naming) {
            Box(
                modifier = Modifier
                    .width(150.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Palette.Background)
                    .border(1.dp, Palette.Accent, RoundedCornerShape(5.dp))
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.Text, fontSize = 12.sp),
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (newName.isEmpty()) Text("Crate name\u2026", color = Palette.TextDim, fontSize = 12.sp)
                        inner()
                    },
                )
            }
            Spacer(Modifier.width(4.dp))
            ToolbarButton(if (confirming == -1L) "${selection.size} -> SURE?" else "SAVE") {
                if (newName.isNotBlank() && selection.isNotEmpty()) {
                    if (big && confirming != -1L) {
                        confirming = -1L
                    } else {
                        onAddToCrate(null, newName)
                        newName = ""
                        naming = false
                    }
                }
            }
        } else {
            ToolbarButton("+ NEW") { naming = true }
        }
        Spacer(Modifier.width(4.dp))
        if (offlineBusy) {
            ToolbarButton("STOP FETCH") { onKeepOffline(emptyList()) }
            Spacer(Modifier.width(4.dp))
        } else if (toFetch.isNotEmpty()) {
            ToolbarButton("KEEP OFFLINE (${toFetch.size})") { onKeepOffline(toFetch) }
            Spacer(Modifier.width(4.dp))
        }
        ToolbarButton("DONE", onDone)
    }
}

/** Crate strip: filter the list, and file the selected track away. */
@Composable
private fun CrateBar(
    crates: List<Crate>,
    active: Crate?,
    unsortedView: Boolean,
    unsortedCount: Int,
    onSelectUnsorted: () -> Unit,
    canAdd: Boolean,
    onSelectCrate: (Crate?) -> Unit,
    onCreateCrate: (String) -> Unit,
    onAddToCrate: (Crate) -> Unit,
    onDeleteCrate: (Crate) -> Unit,
    onEditCrate: (Crate, String, Int) -> Unit,
    moveMode: Boolean,
    smartCrates: List<SmartCrate>,
    searchTerm: String,
    openFolder: String,
    onToggleFolder: (String) -> Unit,
    folderCounts: (List<Crate>) -> Map<String, Int>,
    onSaveSearch: (String) -> Unit,
    onSelectSmart: (SmartCrate) -> Unit,
    onDeleteSmart: (SmartCrate) -> Unit,
) {
    // Crates named "Folder / Name" collapse under one chip per folder (T-062); display only.
    val plain = remember(crates) { crates.filter { it.name.substringBefore(" / ", "").isBlank() } }
    val folders = remember(crates) {
        crates.filter { it.name.substringBefore(" / ", "").isNotBlank() }
            .groupBy { it.name.substringBefore(" / ") }.toSortedMap(compareBy { it.lowercase() })
    }
    val counts by produceState(emptyMap<String, Int>(), crates) {
        value = withContext(Dispatchers.IO) { folderCounts(crates) }
    }
    var confirmingDelete by remember { mutableStateOf<Long?>(null) }
    androidx.compose.runtime.LaunchedEffect(confirmingDelete) {
        if (confirmingDelete != null) {
            kotlinx.coroutines.delay(3000)
            confirmingDelete = null
        }
    }
    var naming by remember { mutableStateOf(false) }
    var savingSearch by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    // EDIT: the same field, pre-filled, plus the colour dots (T-057).
    var editing by remember { mutableStateOf(false) }
    var editColor by remember { mutableStateOf(0) }
    val editable = active?.takeIf { it.kind == Crate.KIND_USER }
    if (editing && editable == null) editing = false

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Panel)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("CRATES", color = Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))

        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                CrateChip("All tracks", active == null && !unsortedView, false, { onSelectCrate(null) }, {}, false, null)
            }
            item {
                CrateChip("Unsorted ($unsortedCount)", unsortedView, false, onSelectUnsorted, {}, false, null)
            }
            // Plain crates, then one chip per folder with its crates inline when open.
            val rows = buildList<Any> {
                addAll(plain)
                for ((folder, members) in folders) {
                    add(folder)
                    if (folder == openFolder) addAll(members)
                }
            }
            items(rows, key = { if (it is Crate) "c${it.id}" else "f$it" }) { row ->
                if (row !is Crate) {
                    val folder = row as String
                    val open = folder == openFolder
                    CrateChip(
                        label = "$folder ${if (open) "▾" else "▸"} (${counts[folder] ?: 0})",
                        selected = open,
                        showAdd = false,
                        onClick = { onToggleFolder(folder) },
                        onAdd = {},
                    )
                    return@items
                }
                val c = row
                CrateChip(
                    // Inside an open folder only the part after the separator shows.
                    label = "${if (c.name.substringBefore(" / ", "").isBlank()) c.name else c.name.substringAfter(" / ")} (${c.count})",
                    selected = active?.id == c.id,
                    color = c.color,
                    // Long press files the highlighted track into this crate.
                    showAdd = canAdd,
                    addLabel = if (moveMode) "MOVE" else "+",
                    onClick = { onSelectCrate(c) },
                    onAdd = { onAddToCrate(c) },
                    confirmingDelete = confirmingDelete == c.id,
                    onDelete = {
                        // Two taps: a crate is work to rebuild, and a stray
                        // touch should not cost it.
                        if (confirmingDelete == c.id) {
                            confirmingDelete = null
                            onDeleteCrate(c)
                        } else {
                            confirmingDelete = c.id
                        }
                    },
                )
            }
            // Saved searches: outlined chips. Tap runs the search; long press offers delete.
            items(smartCrates, key = { "s${it.id}" }) { sc ->
                val sure = confirmingDelete == -sc.id
                SmartCrateChip(
                    label = sc.name,
                    selected = active == null && !unsortedView && searchTerm.trim() == sc.term,
                    confirmingDelete = sure,
                    onClick = { onSelectSmart(sc) },
                    onLongClick = { confirmingDelete = -sc.id },
                    onDelete = { confirmingDelete = null; onDeleteSmart(sc) },
                )
            }
        }

        Spacer(Modifier.width(6.dp))
        if (naming || editing || savingSearch) {
            if (editing) {
                CRATE_COLORS.forEachIndexed { i, col ->
                    val id = i + 1
                    Box(
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(col)
                            .border(if (editColor == id) 2.dp else 0.dp, Palette.Text, CircleShape)
                            .clickable { editColor = id },
                    )
                }
                Text(
                    "none",
                    color = if (editColor == 0) Palette.Accent else Palette.TextDim,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { editColor = 0 }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            Box(
                modifier = Modifier
                    .width(150.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Palette.Background)
                    .border(1.dp, Palette.Accent, RoundedCornerShape(5.dp))
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.Text, fontSize = 12.sp),
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (newName.isEmpty()) {
                            Text(
                                if (savingSearch) "Search name…" else "Crate name…",
                                color = Palette.TextDim, fontSize = 12.sp,
                            )
                        }
                        inner()
                    },
                )
            }
            Spacer(Modifier.width(4.dp))
            ToolbarButton("SAVE") {
                if (editing && editable != null) {
                    onEditCrate(editable, newName, editColor)
                    editing = false
                } else if (savingSearch) {
                    onSaveSearch(newName)
                    savingSearch = false
                } else {
                    onCreateCrate(newName)
                    naming = false
                }
                newName = ""
            }
        } else {
            if (editable != null) {
                ToolbarButton("EDIT") {
                    newName = editable.name
                    editColor = editable.color
                    editing = true
                }
                Spacer(Modifier.width(4.dp))
            }
            if (searchTerm.isNotBlank()) {
                ToolbarButton("SAVE SEARCH") { newName = ""; savingSearch = true }
                Spacer(Modifier.width(4.dp))
            }
            ToolbarButton("+ CRATE") { naming = true }
        }
    }
}

/** The rekordbox colour ids 1-8 (Pink..Purple), as dots. */
private val CRATE_COLORS = listOf(
    Color(0xFFFF5FA2), Color(0xFFE53935), Color(0xFFFF9800), Color(0xFFFDD835),
    Color(0xFF43A047), Color(0xFF26C6DA), Color(0xFF1E88E5), Color(0xFF8E24AA),
)

/** A saved search: outlined, no fill, so it reads as a query rather than a list. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SmartCrateChip(
    label: String,
    selected: Boolean,
    confirmingDelete: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .border(1.dp, if (selected) Palette.Accent else Palette.TextDim, RoundedCornerShape(5.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (selected) Palette.Accent else Palette.Text,
            fontSize = 11.sp,
            maxLines = 1,
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 9.dp, vertical = 5.dp),
        )
        if (confirmingDelete) {
            Text(
                "DELETE?",
                color = Palette.Danger,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { onDelete() }.padding(end = 8.dp, start = 2.dp, top = 5.dp, bottom = 5.dp),
            )
        }
    }
}

@Composable
private fun CrateChip(
    label: String,
    selected: Boolean,
    showAdd: Boolean,
    onClick: () -> Unit,
    onAdd: () -> Unit,
    confirmingDelete: Boolean = false,
    onDelete: (() -> Unit)? = null,
    color: Int = 0,
    addLabel: String = "+",
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.2f) else Palette.PanelHigh)
            .border(
                1.dp,
                if (selected) Palette.Accent else Palette.Border,
                RoundedCornerShape(5.dp),
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (color in 1..8) {
                Box(
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(CRATE_COLORS[color - 1]),
                )
            }
            Text(
                label,
                color = if (selected) Palette.Accent else Palette.Text,
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier
                    .clickable { onClick() }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            )
            // Filing a track away used to be a long press with nothing on
            // screen to suggest it, which meant nobody found it.
            if (showAdd) {
                Text(
                    addLabel,
                    color = Palette.Accent,
                    fontSize = if (addLabel == "+") 13.sp else 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { onAdd() }
                        .padding(end = 4.dp, start = 2.dp, top = 5.dp, bottom = 5.dp),
                )
            }
            if (onDelete != null) {
                Text(
                    if (confirmingDelete) "SURE?" else "x",
                    color = if (confirmingDelete) Palette.Danger else Palette.TextDim,
                    fontSize = if (confirmingDelete) 9.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { onDelete() }
                        .padding(end = 7.dp, start = 3.dp, top = 5.dp, bottom = 5.dp),
                )
            }
        }
    }
}

/**
 * Tempo and grid correction for the highlighted track.
 *
 * Automatic detection is good but not perfect - sparse intros make it
 * lock onto half or double time - so the tempo has to be correctable by
 * hand, and the correction has to reach a deck that already has it loaded.
 */
@Composable
private fun TrackEditBar(
    track: TrackEntry,
    /** null for a local file; for a Plex track, whether its file is on the tablet. */
    offline: Boolean?,
    offlineBusy: Boolean,
    onKeepOffline: (List<TrackEntry>) -> Unit,
    onRemoveOffline: (TrackEntry) -> Unit,
    onSetBpm: (TrackEntry, Double) -> Unit,
    onGridHere: (Int) -> Unit,
    onNudgeGrid: (TrackEntry, Double) -> Unit,
    onNudgeGridBeats: (TrackEntry, Double) -> Unit,
    onReanalyze: (TrackEntry) -> Unit,
    quickTags: List<String>,
    onSetEnergy: (Int) -> Unit,
    onSetTags: (String) -> Unit,
    waveform: Waveform?,
    previewAnchor: Double,
    onPreviewAnchor: (Double) -> Unit,
    artDir: File,
    artGeneration: Int,
) {
    var typed by remember(track.id) { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.PanelHigh),
    ) {
    GridPreview(
        waveform = waveform,
        bpm = track.bpm,
        firstBeat = track.firstBeat,
        duration = track.duration,
        anchor = previewAnchor,
        accent = Palette.Accent,
        onAnchor = onPreviewAnchor,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(artDir, track.key, artGeneration, 40.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                color = Palette.Text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (track.analyzed) "analysed" else "not analysed yet",
                color = if (track.analyzed) Palette.TextDim else Palette.Warn,
                fontSize = 9.sp,
            )
            if (offline != null) {
                Spacer(Modifier.height(3.dp))
                if (offlineBusy) {
                    ToolbarButton("STOP FETCH") { onKeepOffline(emptyList()) }
                } else if (offline) {
                    ToolbarButton("REMOVE OFFLINE") { onRemoveOffline(track) }
                } else {
                    ToolbarButton("KEEP OFFLINE") { onKeepOffline(listOf(track)) }
                }
            }
        }

        Text(
            if (track.bpm > 0) "%.2f".format(track.bpm) else "--.--",
            color = Palette.Accent,
            fontSize = 18.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
        )
        Text(" BPM", color = Palette.TextDim, fontSize = 9.sp)
        Spacer(Modifier.width(8.dp))

        // Halving and doubling are the two corrections actually needed in
        // practice; the nudges handle a grid that drifts over a long track.
        listOf(
            "/2" to { onSetBpm(track, track.bpm / 2) },
            "-1" to { onSetBpm(track, track.bpm - 1) },
            "-.1" to { onSetBpm(track, track.bpm - 0.1) },
            "+.1" to { onSetBpm(track, track.bpm + 0.1) },
            "+1" to { onSetBpm(track, track.bpm + 1) },
            "x2" to { onSetBpm(track, track.bpm * 2) },
        ).forEach { (label, action) ->
            ToolbarButton(label) { if (track.bpm > 0) action() }
            Spacer(Modifier.width(3.dp))
        }

        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Palette.Background)
                .border(1.dp, Palette.Border, RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = TextStyle(
                    color = Palette.Text, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (typed.isEmpty()) {
                        Text("set", color = Palette.TextDim, fontSize = 11.sp)
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.width(3.dp))
        ToolbarButton("OK") {
            typed.toDoubleOrNull()?.let { onSetBpm(track, it) }
            typed = ""
        }

        Spacer(Modifier.width(10.dp))
        Text("GRID", color = Palette.TextDim, fontSize = 9.sp)
        Spacer(Modifier.width(4.dp))
        // Anchor to a deck, then trim. A hand-stopped platter is never
        // exact, and loops snap to this grid.
        for (d in 0 until 2) {
            ToolbarButton("1 \u2190 DECK ${d + 1}") { onGridHere(d) }
            Spacer(Modifier.width(3.dp))
        }
        listOf(
            "<<" to { onNudgeGrid(track, -0.010) },
            "<" to { onNudgeGrid(track, -0.001) },
            ">" to { onNudgeGrid(track, 0.001) },
            ">>" to { onNudgeGrid(track, 0.010) },
        ).forEach { (label, action) ->
            ToolbarButton(label) { if (track.bpm > 0) action() }
            Spacer(Modifier.width(3.dp))
        }
        // Half a beat moves the grid onto the off-beat, which is the usual
        // fix when analysis locked onto the wrong one.
        ToolbarButton("1/2") { if (track.bpm > 0) onNudgeGridBeats(track, 0.5) }
        Spacer(Modifier.width(3.dp))
        Text(
            // The offset is now to the downbeat, which can be most of a bar,
            // so label it rather than showing a bare signed millisecond value.
            "1 @ %.0f ms".format(track.firstBeat * 1000.0),
            color = Palette.TextDim,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
        )

        Spacer(Modifier.width(8.dp))
        ToolbarButton("RE-ANALYSE") { onReanalyze(track) }
    }
    // Energy and tags: both travel with a rekordbox export (star rating, comments).
    var tagText by remember(track.id, track.tags) { mutableStateOf(track.tags) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("ENERGY", color = Palette.TextDim, fontSize = 9.sp)
        Spacer(Modifier.width(4.dp))
        for (n in 1..5) {
            val lit = track.energy == n
            Box(
                modifier = Modifier
                    .padding(end = 3.dp)
                    .width(30.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (lit) Palette.Accent.copy(alpha = 0.25f) else Palette.Panel)
                    .border(
                        1.dp, if (lit) Palette.Accent else Palette.Border, RoundedCornerShape(5.dp),
                    )
                    .clickable { onSetEnergy(n) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    n.toString(),
                    color = if (lit) Palette.Accent else Palette.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text("TAGS", color = Palette.TextDim, fontSize = 9.sp)
        Spacer(Modifier.width(4.dp))
        val focus = LocalFocusManager.current
        var hadFocus by remember(track.id) { mutableStateOf(false) }
        Box(
            modifier = Modifier
                .width(220.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Palette.Background)
                .border(1.dp, Palette.Border, RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = tagText,
                onValueChange = { tagText = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSetTags(tagText); focus.clearFocus() }),
                textStyle = TextStyle(color = Palette.Text, fontSize = 12.sp),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged {
                        if (hadFocus && !it.isFocused) onSetTags(tagText)
                        hadFocus = it.isFocused
                    },
                decorationBox = { inner ->
                    if (tagText.isEmpty()) {
                        Text("peak, roller...", color = Palette.TextDim, fontSize = 11.sp)
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.width(8.dp))
        val mine = track.tags.split(' ').filter { it.isNotEmpty() }
        for (tag in quickTags) {
            val on = tag in mine
            Box(
                modifier = Modifier
                    .padding(end = 3.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (on) Palette.Accent.copy(alpha = 0.25f) else Palette.Panel)
                    .border(
                        1.dp, if (on) Palette.Accent else Palette.Border, RoundedCornerShape(5.dp),
                    )
                    .clickable {
                        onSetTags((if (on) mine - tag else mine + tag).joinToString(" "))
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text(
                    tag,
                    color = if (on) Palette.Accent else Palette.Text,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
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
private fun ExportUsbDialog(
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
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(560.dp)
                .heightIn(max = 640.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Border, RoundedCornerShape(10.dp))
                .padding(16.dp),
        ) {
            Text("Export to a rekordbox USB stick", color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "A \"Folder / Crate\" name becomes a folder on the stick. A stick this app exported before is updated; " +
                    "one made by rekordbox is refused.",
                color = Palette.TextDim, fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ToolbarButton("SELECT ALL") { ticked = usable.map { it.id }.toSet() }
                ToolbarButton("SELECT NONE") { ticked = emptySet() }
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f, fill = false)) {
                for ((group, members) in groups) {
                    item(key = "g:$group") {
                        val ids = members.map { it.id }.toSet()
                        val all = ids.all { it in ticked }
                        Row(
                            Modifier.fillMaxWidth().clickable { ticked = if (all) ticked - ids else ticked + ids }
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (all) "[x]" else if (ids.any { it in ticked }) "[-]" else "[ ]",
                                color = Palette.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (group.isEmpty()) "Crates (no folder)" else "all $group",
                                color = Palette.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    items(members, key = { it.id }) { c ->
                        val on = c.id in ticked
                        Row(
                            Modifier.fillMaxWidth().clickable { ticked = if (on) ticked - c.id else ticked + c.id }
                                .padding(start = 24.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (on) "[x]" else "[ ]", color = Palette.Accent, fontSize = 12.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(c.name, color = Palette.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(if (c.count < 0) "search" else "${c.count}", color = Palette.TextDim, fontSize = 11.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val mb = total.second / 1_000_000
                Text(
                    "${ticked.size} crates · ${total.first} tracks · ~" +
                        (if (mb >= 1000) "%.1f GB".format(mb / 1000.0) else "$mb MB"),
                    color = Palette.TextDim, fontSize = 11.sp, modifier = Modifier.weight(1f),
                )
                ToolbarButton("CANCEL", onDismiss)
                Spacer(Modifier.width(6.dp))
                if (ticked.isNotEmpty()) ToolbarButton("CHOOSE STICK") { onExport(ticked) }
            }
        }
    }
}

@Composable
private fun ToolbarButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Border, RoundedCornerShape(5.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(label, color = Palette.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TrackRow(
    track: TrackEntry,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected || ticked) Palette.PanelHigh else Palette.Panel)
            .clickable { onSelect() }
            .alpha(if (played) 0.5f else 1f)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectMode) {
            Text(
                if (ticked) "\u2611" else "\u2610",
                color = Palette.Accent,
                fontSize = 14.sp,
                modifier = Modifier.width(24.dp),
            )
        }
        Cover(artDir, track.key, artGeneration, 28.dp)
        Spacer(Modifier.width(8.dp))
        Row(Modifier.weight(3f), verticalAlignment = Alignment.CenterVertically) {
            // Filled: on the tablet, plays with no network. Hollow: fetched
            // from the server when loaded.
            if (offline != null) {
                Text(
                    if (offline) "●" else "○",
                    color = if (offline) Palette.Accent else Palette.TextDim,
                    fontSize = 9.sp,
                    modifier = Modifier.width(14.dp),
                )
            }
            if (playedAt > 0L) {
                Text(
                    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(playedAt)),
                    color = Palette.TextDim,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(42.dp),
                )
            }
            if (played) {
                Text("\u2713", color = Palette.Accent, fontSize = 12.sp, modifier = Modifier.width(16.dp))
            }
            Text(
                track.title,
                color = Palette.Text,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            track.artist,
            Modifier.weight(2f),
            Palette.TextDim,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            // Only rekordbox supplies a key; files imported from a folder
            // have none, so an em dash rather than a blank keeps the column
            // from looking broken.
            if (track.musicalKey.isBlank()) "—" else Keys.display(track.musicalKey, keyCamelot),
            Modifier.width(44.dp),
            keyColor,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
        Text(
            if (track.bpm > 0) "%.1f".format(track.bpm) else "—",
            Modifier.width(52.dp),
            if (track.analyzed) Palette.Text else Palette.TextDim,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            if (track.energy > 0) track.energy.toString() else "",
            Modifier.width(20.dp),
            Palette.Accent,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            if (track.cueCount > 0) track.cueCount.toString() else "",
            Modifier.width(32.dp),
            Palette.Accent,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            formatTime(track.duration),
            Modifier.width(52.dp),
            Palette.TextDim,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Box(
            Modifier
                .width(34.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Palette.Panel)
                .border(
                    1.dp,
                    if (previewEnabled) Palette.Accent.copy(alpha = 0.6f) else Palette.Border,
                    RoundedCornerShape(4.dp),
                )
                .clickable { onPreview() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "\u25B6",
                color = if (previewEnabled) Palette.Accent else Palette.TextDim,
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.width(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.width(96.dp)) {
            for (d in 0 until (if (selectMode) 0 else 2)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Palette.deck(d).copy(alpha = 0.2f))
                        .border(1.dp, Palette.deck(d), RoundedCornerShape(4.dp))
                        .clickable { onLoad(d) }
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${d + 1}",
                        color = Palette.deck(d),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        // Room for the A-Z strip, which sits over the right edge of the list.
        // Reserved even when the strip is hidden so the columns do not jump
        // when the sort changes.
        Spacer(Modifier.width(ALPHA_STRIP_GUTTER))
    }
}

/** Width kept clear at the right of each row for the A-Z strip (26 dp + a gap). */
private val ALPHA_STRIP_GUTTER = 30.dp

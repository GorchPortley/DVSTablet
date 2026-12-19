package com.turntablet.dvs.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.data.CamelotKey
import com.turntablet.dvs.data.Crate
import com.turntablet.dvs.data.Group
import com.turntablet.dvs.data.Settings
import com.turntablet.dvs.data.SmartCrate
import com.turntablet.dvs.data.Source
import com.turntablet.dvs.data.TagCount
import com.turntablet.dvs.data.TrackEntry
import com.turntablet.dvs.data.Waveform
import com.turntablet.dvs.ui.Palette
import java.io.File

/**
 * The library (T-077 layout):
 *
 *   top bar (search, browse facets, On tablet, Select, Sort mode, menu)
 *   | navigation | list (header sorts on tap, column picker) |
 *   highlighted-track strip (collapsed to one line; Edit opens the editor)
 *
 * Select mode swaps the top bar for a contextual selection bar. Rare actions
 * live in the top bar's menu, a crate's own menu, or the track strip.
 */
@Composable
fun LibraryPane(
    tracks: List<TrackEntry>,
    /** A library query is queued or running: an empty list means "not yet", not "none". */
    loading: Boolean = false,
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
    /** Every tag with its count, for the TAGS list in the navigation (T-086). */
    allTags: List<TagCount> = emptyList(),
    onSetEnergy: (Int) -> Unit,
    onSetTags: (String) -> Unit,
    selectedWaveform: Waveform?,
    previewAnchor: Double,
    onPreviewAnchor: (Double) -> Unit,
    onDeleteCrate: (Crate) -> Unit,
    /** Folders in the navigation and saved searches (T-062). */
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
    /** Library backup file (T-054), also offered in Setup. */
    onBackupLibrary: () -> Unit = {},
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
    /** rekordbox USB export (T-036); called while busy it stops the export. */
    exportBusy: Boolean = false,
    onExportUsb: () -> Unit = {},
    /** Crates ticked in the export dialog (T-059); the caller then opens the folder picker. */
    onExportCrates: (Set<Long>) -> Unit = {},
    /** (distinct tracks, rough bytes) for the ticked crates; blocking. */
    exportEstimate: (Set<Long>) -> Pair<Int, Long> = { Pair(0, 0L) },
    trackListState: LazyListState,
    groupListState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val showingGroups = facet != "tracks" && drill == null
    // Plex tracks in view that are not on the tablet yet - what Keep offline would fetch.
    // Stick (rekordbox) tracks count too, so they can be kept for when the stick is out (T-089).
    val removable = remember(sources) { sources.filter { it.kind == Source.KIND_REKORDBOX }.mapTo(HashSet()) { it.id } }
    val toFetch = remember(tracks, offlineKeys, showingGroups, removable) {
        if (showingGroups) 0 else tracks.count { it.offsite(removable) && it.key !in offlineKeys }
    }

    // ---- UI state saved across restarts (Settings, not the ViewModel) ----
    val context = LocalContext.current
    val prefs = remember(context) { Settings(context) }
    var navOpen by remember { mutableStateOf(prefs.getBool(Settings.LIBRARY_NAV_OPEN, true)) }
    var editorOpen by remember { mutableStateOf(prefs.getBool(Settings.LIBRARY_DETAILS_OPEN, false)) }
    var columns by remember { mutableStateOf(Col.parse(prefs.getString(Settings.LIBRARY_COLUMNS, Col.DEFAULT))) }

    // ---- dialogs ----
    var confirm by remember { mutableStateOf<ConfirmAsk?>(null) }
    var nameAsk by remember { mutableStateOf<NameAsk?>(null) }
    var exportFor by remember { mutableStateOf<Long?>(null) }
    var showExport by remember { mutableStateOf(false) }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
    nameAsk?.let { NameDialog(it) { nameAsk = null } }
    if (showExport) {
        ExportUsbDialog(
            crates = crates,
            smartCrates = smartCrates,
            preTicked = exportFor,
            estimate = exportEstimate,
            onExport = { showExport = false; onExportCrates(it) },
            onDismiss = { showExport = false },
        )
    }
    val openExport = { pre: Long? -> exportFor = pre; showExport = true }

    // MOVE mode: a crate's + in the navigation moves the highlighted track instead of copying it.
    val inUserCrate = activeCrate?.kind == Crate.KIND_USER
    var moveMode by remember { mutableStateOf(false) }
    if (moveMode && (!inUserCrate || selected == null)) moveMode = false

    // History, playlists and collections are picked in the navigation; leaving
    // them for a crate or the whole library goes back to the track list.
    val leaveNavFacet = {
        if (facet == "history" || facet == "playlist" || facet == "collection") onFacet("tracks")
    }
    val nav = NavActions(
        allTracks = {
            leaveNavFacet()
            onSelectCrate(null)
            // A saved search shows as the search term; All tracks lets go of it.
            if (smartCrates.any { it.term == searchTerm.trim() }) onSearch("")
        },
        unsorted = { leaveNavFacet(); onSelectUnsorted() },
        history = { onFacet("history") },
        facet = onFacet,
        source = { onSelectSource(it) },
        allSources = { onSelectSource(null) },
        removeSource = { src ->
            // Removing a source throws away every track that came from it.
            confirm = ConfirmAsk(
                "Remove ${src.name}?",
                "Its ${src.count} tracks leave the library. The files themselves are not touched.",
                "Remove", danger = true,
            ) { onRemoveSource(src) }
        },
        crate = { leaveNavFacet(); onSelectCrate(it) },
        toggleFolder = onToggleCrateFolder,
        newCrate = {
            nameAsk = NameAsk("New crate", "", "Crate name (Folder / Name makes a folder)", "Create") { n, _ ->
                onCreateCrate(n)
            }
        },
        editCrate = { c ->
            nameAsk = NameAsk("Edit crate", c.name, "Crate name", "Save", color = c.color) { n, col ->
                onEditCrate(c, n, col)
            }
        },
        deleteCrate = { c ->
            // A crate is work to rebuild, and a stray touch should not cost it.
            confirm = ConfirmAsk(
                "Delete ${c.name}?",
                "The crate goes; its ${c.count} tracks stay in the library.",
                "Delete", danger = true,
            ) { onDeleteCrate(c) }
        },
        exportCrate = { c -> openExport(c.id) },
        fileInto = { c -> if (moveMode) onMoveToCrate(c) else onAddToCrate(c) },
        smart = onSelectSmartCrate,
        deleteSmart = { sc ->
            confirm = ConfirmAsk("Delete saved search ${sc.name}?", "Search: ${sc.term}", "Delete", danger = true) {
                onDeleteSmartCrate(sc)
            }
        },
        addFolder = onAddFolder,
        plex = onPlex,
        tag = { t -> leaveNavFacet(); onSearch(toggleTagTerm(searchTerm, t)) },
    )
    val saveSearch = {
        nameAsk = NameAsk("Save search", "", "Name for \"${searchTerm.trim()}\"", "Save") { n, _ -> onSaveSearch(n) }
    }

    Column(modifier = modifier.background(Palette.Panel)) {
        if (selectMode) {
            SelectionBar(
                selection = selection,
                view = if (showingGroups) emptyList() else tracks,
                onSelectAll = { onSelectAll(tracks, false) },
                crates = crates.filter { it.kind == Crate.KIND_USER && it.id != activeCrate?.id },
                offlineKeys = offlineKeys,
                removable = removable,
                offlineBusy = offlineBusy,
                onAddToCrate = { c, name ->
                    // Big batches (> 50) want a yes first.
                    if (selection.size > 50) {
                        confirm = ConfirmAsk(
                            "Add ${selection.size} tracks?",
                            "They go into ${c?.name ?: name}. Undo takes them out again.",
                            "Add",
                        ) { onAddSelectionToCrate(c, name) }
                    } else {
                        onAddSelectionToCrate(c, name)
                    }
                },
                onNewCrate = { add ->
                    nameAsk = NameAsk("New crate for the selection", "", "Crate name", "Create") { n, _ -> add(n) }
                },
                onKeepOffline = onKeepOffline,
                onExport = { openExport(activeCrate?.id) },
                canUndo = canUndoBatch,
                onUndo = onUndoBatch,
                onDone = onToggleSelectMode,
            )
        } else {
            TopBar(
                navOpen = navOpen,
                onToggleNav = { navOpen = !navOpen; prefs.putBool(Settings.LIBRARY_NAV_OPEN, navOpen) },
                searchTerm = searchTerm,
                placeholder = if (showingGroups) "Search ${facetPlural(facet).lowercase()}…"
                else "Search title, artist, album, label, #tag…",
                onSearch = onSearch,
                facet = facet,
                onFacet = onFacet,
                onTablet = onTablet,
                onToggleOnTablet = onToggleOnTablet,
                onSelectMode = onToggleSelectMode,
                canSortMode = !showingGroups && tracks.isNotEmpty(),
                onStartSort = onStartSort,
                inHistory = facet == "history",
                onNewSession = onNewSession,
                canUndo = canUndoBatch,
                onUndo = onUndoBatch,
                menu = buildList {
                    add(MenuItem("Add music folder…", onClick = onAddFolder))
                    add(MenuItem("Add rekordbox USB…", onClick = onAddRekordbox))
                    add(MenuItem("Plex…", onClick = onPlex))
                    add(MenuDivider)
                    add(MenuItem("Select all in view", enabled = !showingGroups && tracks.isNotEmpty()) { onSelectAll(tracks, true) })
                    add(MenuItem("Save search…", enabled = searchTerm.isNotBlank()) { saveSearch() })
                    add(MenuItem("New history session", onClick = onNewSession))
                    add(MenuDivider)
                    // Fetching a whole view is slow and takes real storage, so it
                    // says how many first and wants a yes.
                    if (offlineBusy) {
                        add(MenuItem("Stop fetching") { onKeepOffline(emptyList()) })
                    } else {
                        add(MenuItem(if (toFetch > 0) "Keep $toFetch tracks offline…" else "Keep offline", enabled = toFetch > 0) {
                            confirm = ConfirmAsk(
                                "Keep $toFetch tracks offline?",
                                "Copies every Plex and rekordbox USB track in this view to the tablet so it plays with no network or stick. " +
                                    "Copies live in the app's storage; uninstalling the app removes them.",
                                "Keep",
                            ) { onKeepOffline(tracks) }
                        })
                    }
                    add(MenuItem("Analyse new tracks", onClick = onAnalyze))
                    if (exportBusy) add(MenuItem("Stop USB export", onClick = onExportUsb))
                    else add(MenuItem("Export to rekordbox USB…", enabled = crates.isNotEmpty() || smartCrates.isNotEmpty()) { openExport(activeCrate?.id) })
                    add(MenuItem("Back up library…", onClick = onBackupLibrary))
                    add(MenuDivider)
                    add(MenuItem("Purge missing tracks", danger = true, onClick = onPurge))
                },
            )
        }

        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (navOpen) {
                LibraryNav(
                    sources = sources,
                    activeSource = activeSource,
                    crates = crates,
                    activeCrate = activeCrate,
                    unsortedView = unsortedView,
                    unsortedCount = unsortedCount,
                    facet = facet,
                    searchTerm = searchTerm,
                    smartCrates = smartCrates,
                    tags = allTags,
                    openFolder = openCrateFolder,
                    folderCounts = crateFolderCounts,
                    canFile = selected != null && !selectMode,
                    moveMode = moveMode,
                    actions = nav,
                    modifier = Modifier
                        .width(256.dp)
                        .fillMaxHeight()
                        .drawBehind {
                            drawLine(Palette.Divider, Offset(size.width - 0.5f, 0f), Offset(size.width - 0.5f, size.height), 1f)
                        },
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (status.isNotBlank()) {
                    Text(
                        status,
                        color = Palette.Warn,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Palette.Background)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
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
                if (drill != null) DrillBar(facet, drill, onCloseGroup)

                if (showingGroups) {
                    GroupList(
                        facet, groups, if (selectMode) onToggleGroup else onOpenGroup,
                        selectMode, selectedGroups, groupListState, Modifier.fillMaxSize(),
                    )
                } else {
                    TrackHeader(
                        columns = columns,
                        sortBy = sortBy,
                        selectMode = selectMode,
                        keyCamelot = keyCamelot,
                        onSort = onSort,
                        onToggleColumn = { c ->
                            columns = columns.toggle(c)
                            prefs.putString(Settings.LIBRARY_COLUMNS, columns.serialize())
                        },
                        onToggleKeyFormat = onToggleKeyFormat,
                    )
                    if (tracks.isEmpty()) {
                        EmptyState(
                            loading = loading,
                            filtered = drill != null || searchTerm.isNotBlank() || activeCrate != null || unsortedView,
                            onAddFolder = onAddFolder,
                            onPlex = onPlex,
                        )
                    } else {
                        val jumpOn = sortBy == "artist" || sortBy == "title"
                        val trackLetters = remember(tracks, sortBy) {
                            if (!jumpOn) emptyMap()
                            else firstIndexByLetter(tracks.size) { i ->
                                if (sortBy == "title") tracks[i].title else tracks[i].artist
                            }
                        }
                        // A set, so each row's tick is a hash lookup rather than a scan.
                        val ticked = remember(selection) { selection.mapTo(HashSet()) { it.id } }
                        Box(Modifier.fillMaxSize()) {
                            LazyColumn(Modifier.fillMaxSize(), state = trackListState) {
                                items(tracks, key = { it.id }, contentType = { 0 }) { t ->
                                    TrackRow(
                                        track = t,
                                        columns = columns,
                                        isSelected = selected?.id == t.id,
                                        selectMode = selectMode,
                                        ticked = selectMode && t.id in ticked,
                                        offline = if (t.offsite(removable)) t.key in offlineKeys else null,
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
        }

        if (selected != null && !selectMode) {
            TrackStrip(
                track = selected,
                expanded = editorOpen,
                onToggleExpanded = { editorOpen = !editorOpen; prefs.putBool(Settings.LIBRARY_DETAILS_OPEN, editorOpen) },
                keyCamelot = keyCamelot,
                inUserCrate = inUserCrate,
                moveMode = moveMode,
                onToggleMove = { moveMode = !moveMode },
                onRemoveFromCrate = onRemoveFromCrate,
                offline = if (selected.offsite(removable)) selected.key in offlineKeys else null,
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
    }
}

/** Search tokens the box understands (T-053, T-064, T-071); tapping one adds it. */
private val searchTokens = listOf(
    "#tag" to "has this tag",
    "e:3" to "energy exactly 3",
    "e:3+" to "energy 3 or more",
    "cue:y" to "has hot cues",
    "cue:n" to "no hot cues",
    "key:match" to "mixes with the playing deck",
    "key:8A" to "this key (also Am, F#m...)",
)

@Composable
private fun TopBar(
    navOpen: Boolean,
    onToggleNav: () -> Unit,
    searchTerm: String,
    placeholder: String,
    onSearch: (String) -> Unit,
    facet: String,
    onFacet: (String) -> Unit,
    onTablet: Boolean,
    onToggleOnTablet: () -> Unit,
    onSelectMode: () -> Unit,
    canSortMode: Boolean,
    onStartSort: () -> Unit,
    inHistory: Boolean,
    onNewSession: () -> Unit,
    canUndo: Boolean,
    onUndo: () -> Unit,
    menu: List<MenuItem>,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var helpOpen by remember { mutableStateOf(false) }
    BarRow {
        GlyphButton("☰", onToggleNav, color = if (navOpen) Palette.Accent else Palette.TextDim)
        Spacer(Modifier.width(8.dp))
        // ---- search ----
        Row(
            modifier = Modifier
                .weight(1f)
                .widthIn(min = 240.dp)
                .height(CONTROL_H)
                .clip(RADIUS)
                .background(Palette.Background)
                .border(1.dp, Palette.Border, RADIUS)
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("⌕", color = Palette.TextDim, fontSize = 16.sp)
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = searchTerm,
                onValueChange = onSearch,
                singleLine = true,
                textStyle = TextStyle(color = Palette.Text, fontSize = 14.sp),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (searchTerm.isEmpty()) {
                        Text(placeholder, color = Palette.TextDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                },
            )
            if (searchTerm.isNotEmpty()) GlyphButton("×", { onSearch("") }, fontSize = 18)
            Box {
                GlyphButton("?", { helpOpen = true }, fontSize = 15)
                LibMenu(
                    expanded = helpOpen,
                    onDismiss = { helpOpen = false },
                    width = 360.dp,
                    items = searchTokens.map { (tok, what) ->
                        MenuItem("$tok   — $what") {
                            val t = searchTerm.trimEnd()
                            onSearch(if (t.isEmpty()) "$tok " else "$t $tok ")
                        }
                    },
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Segmented(
            options = facets.take(5),
            selected = facet,
            onSelect = onFacet,
        )
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            LibButton(if (onTablet) "✓ On tablet" else "On tablet", onToggleOnTablet, active = onTablet)
            LibButton("Select", onSelectMode)
            if (canSortMode) LibButton("Sort mode", onStartSort)
            if (inHistory) LibButton("New session", onNewSession)
            if (canUndo) LibButton("Undo", onUndo)
        }
        Spacer(Modifier.width(4.dp))
        Box {
            GlyphButton("⋮", { menuOpen = true }, color = Palette.Text, fontSize = 20)
            LibMenu(expanded = menuOpen, onDismiss = { menuOpen = false }, items = menu)
        }
    }
}

/** The 56 dp bar both the top bar and the selection bar sit in. */
@Composable
private fun BarRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(Palette.Panel)
            .drawBehind {
                drawLine(Palette.Divider, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Multi-select bar (T-047/T-056): replaces the top bar while Select is on. */
@Composable
private fun SelectionBar(
    selection: List<TrackEntry>,
    view: List<TrackEntry>,
    onSelectAll: () -> Unit,
    crates: List<Crate>,
    offlineKeys: Set<String>,
    removable: Set<Long>,
    offlineBusy: Boolean,
    onAddToCrate: (Crate?, String) -> Unit,
    onNewCrate: ((String) -> Unit) -> Unit,
    onKeepOffline: (List<TrackEntry>) -> Unit,
    onExport: () -> Unit,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onDone: () -> Unit,
) {
    var crateMenu by remember { mutableStateOf(false) }
    val viewIds = remember(view) { view.mapTo(HashSet()) { it.id } }
    val allSelected = viewIds.isNotEmpty() && selection.mapTo(HashSet()) { it.id }.containsAll(viewIds)
    val toFetch = selection.filter { it.offsite(removable) && it.key !in offlineKeys }
    BarRow {
        LibButton("✕  Done", onDone)
        Spacer(Modifier.width(16.dp))
        Text(
            "${selection.size} selected",
            color = Palette.Accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Default,
        )
        Spacer(Modifier.width(16.dp))
        if (view.isNotEmpty()) {
            Segmented(
                options = listOf("all" to "All", "none" to "None"),
                selected = if (allSelected) "all" else if (selection.isEmpty()) "none" else "",
                onSelect = { want -> if ((want == "all") != allSelected) onSelectAll() },
            )
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                LibButton("Add to crate ▾", { crateMenu = true }, accent = selection.isNotEmpty(), enabled = selection.isNotEmpty())
                LibMenu(
                    expanded = crateMenu,
                    onDismiss = { crateMenu = false },
                    items = listOf(MenuItem("+ New crate…") { onNewCrate { name -> onAddToCrate(null, name) } }) +
                        (if (crates.isEmpty()) emptyList() else listOf(MenuDivider)) +
                        crates.map { c ->
                            MenuItem(
                                "${c.name}  (${c.count})",
                                color = if (c.color in 1..8) CRATE_COLORS[c.color - 1] else null,
                            ) { onAddToCrate(c, "") }
                        },
                )
            }
            if (offlineBusy) LibButton("Stop fetch", { onKeepOffline(emptyList()) })
            else if (toFetch.isNotEmpty()) LibButton("Keep offline (${toFetch.size})", { onKeepOffline(toFetch) })
            LibButton("Export USB…", onExport)
            if (canUndo) LibButton("Undo", onUndo)
        }
    }
}

/** What is open inside a browse facet, and the way back out of it. */
@Composable
private fun DrillBar(facet: String, drill: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(Palette.Panel)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LibButton("‹  ${facetPlural(facet)}", onClose)
        Spacer(Modifier.width(12.dp))
        Text(
            drill,
            color = Palette.Text,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EmptyState(loading: Boolean, filtered: Boolean, onAddFolder: () -> Unit, onPlex: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val msg = when {
                loading -> "Loading library…"
                filtered -> "Nothing matches here"
                else -> "No tracks yet"
            }
            Text(msg, color = Palette.TextDim, fontSize = 16.sp)
            if (!filtered && !loading) {
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LibButton("Add music folder", onAddFolder, accent = true)
                    LibButton("Link Plex", onPlex)
                }
            }
        }
    }
}

package com.turntablet.dvs.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.data.Crate
import com.turntablet.dvs.data.SmartCrate
import com.turntablet.dvs.data.Source
import com.turntablet.dvs.data.TagCount
import com.turntablet.dvs.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the navigation column asks the pane to do; the pane owns the dialogs. */
internal class NavActions(
    val allTracks: () -> Unit,
    val unsorted: () -> Unit,
    val history: () -> Unit,
    val facet: (String) -> Unit,
    val source: (Source) -> Unit,
    val allSources: () -> Unit,
    val removeSource: (Source) -> Unit,
    val crate: (Crate) -> Unit,
    val toggleFolder: (String) -> Unit,
    val newCrate: () -> Unit,
    val editCrate: (Crate) -> Unit,
    val deleteCrate: (Crate) -> Unit,
    val exportCrate: (Crate) -> Unit,
    val fileInto: (Crate) -> Unit,
    val smart: (SmartCrate) -> Unit,
    val deleteSmart: (SmartCrate) -> Unit,
    val addFolder: () -> Unit,
    val plex: () -> Unit,
    /** Toggle `#tag` in the search (T-086). */
    val tag: (String) -> Unit,
)

/**
 * Left navigation (T-077): one place to pick what the list shows. Library
 * views, sources (folders, rekordbox sticks, Plex with its playlists and
 * collections), the user's crates with their T-062 folders, and saved searches.
 * A row's ... menu (or a long press) holds its rare actions.
 */
@Composable
internal fun LibraryNav(
    sources: List<Source>,
    activeSource: Source?,
    crates: List<Crate>,
    activeCrate: Crate?,
    unsortedView: Boolean,
    unsortedCount: Int,
    facet: String,
    searchTerm: String,
    smartCrates: List<SmartCrate>,
    tags: List<TagCount>,
    openFolder: String,
    folderCounts: (List<Crate>) -> Map<String, Int>,
    /** A track is highlighted, so crate rows offer "+" to file it (or "Move" in move mode). */
    canFile: Boolean,
    moveMode: Boolean,
    actions: NavActions,
    modifier: Modifier = Modifier,
) {
    val userCrates = remember(crates) { crates.filter { it.kind == Crate.KIND_USER } }
    val hasPlaylists = remember(crates) { crates.any { it.kind == Crate.KIND_PLEX_PLAYLIST } }
    val hasCollections = remember(crates) { crates.any { it.kind == Crate.KIND_PLEX_COLLECTION } }
    // Crates named "Folder / Name" collapse under one row per folder (T-062); display only.
    val plain = remember(userCrates) { userCrates.filter { it.name.substringBefore(" / ", "").isBlank() } }
    val folders = remember(userCrates) {
        userCrates.filter { it.name.substringBefore(" / ", "").isNotBlank() }
            .groupBy { it.name.substringBefore(" / ") }.toSortedMap(compareBy { it.lowercase() })
    }
    val counts by produceState(emptyMap<String, Int>(), userCrates) {
        value = withContext(Dispatchers.IO) { folderCounts(userCrates) }
    }
    val navFacet = facet == "history" || facet == "playlist" || facet == "collection"
    val smartActive = smartCrates.firstOrNull {
        activeCrate == null && !unsortedView && !navFacet && searchTerm.trim() == it.term
    }
    val allActive = activeCrate == null && !unsortedView && !navFacet && smartActive == null
    var tagFilter by remember { mutableStateOf("") }
    var byCount by remember { mutableStateOf(false) }
    val searchWords = remember(searchTerm) { searchTerm.lowercase().split(Regex("\\s+")).toSet() }
    val shownTags = remember(tags, tagFilter, byCount) {
        val f = tagFilter.trim().lowercase().removePrefix("#")
        val hit = if (f.isEmpty()) tags else tags.filter { f in it.tag }
        if (byCount) hit.sortedWith(compareBy({ -it.count }, { it.tag })) else hit
    }
    val firstPlex = sources.indexOfFirst { it.kind == Source.KIND_PLEX }

    LazyColumn(modifier.background(Palette.Background)) {
        item(key = "h:lib") { SectionHeader("Library") }
        item(key = "all") { NavRow("All tracks", allActive, onClick = actions.allTracks) }
        item(key = "unsorted") {
            NavRow("Unsorted", unsortedView && !navFacet, count = unsortedCount, onClick = actions.unsorted)
        }
        item(key = "history") { NavRow("History", facet == "history", onClick = actions.history) }

        item(key = "h:src") { SectionHeader("Sources") }
        if (sources.isEmpty()) {
            item(key = "addfolder") { NavRow("+ Add music folder", false, dim = true, onClick = actions.addFolder) }
            item(key = "addplex") { NavRow("+ Link Plex", false, dim = true, onClick = actions.plex) }
        }
        sources.forEachIndexed { i, src ->
            item(key = "s${src.id}") {
                val on = activeSource?.id == src.id
                NavRow(
                    label = src.name,
                    selected = on,
                    count = src.count,
                    tag = when (src.kind) {
                        Source.KIND_REKORDBOX -> "USB"
                        Source.KIND_PLEX -> "PLEX"
                        else -> ""
                    },
                    // A source filters whatever else is open; tapping it again shows every source.
                    onClick = { if (on) actions.allSources() else actions.source(src) },
                    menu = listOf(
                        MenuItem(if (on) "Show all sources" else "Show only this source") {
                            if (on) actions.allSources() else actions.source(src)
                        },
                        MenuDivider,
                        MenuItem("Remove source…", danger = true) { actions.removeSource(src) },
                    ),
                )
            }
            if (i == firstPlex || (firstPlex < 0 && i == sources.lastIndex)) {
                if (hasPlaylists) item(key = "f:playlist") {
                    NavRow("Playlists", facet == "playlist", indent = 1, onClick = { actions.facet("playlist") })
                }
                if (hasCollections) item(key = "f:collection") {
                    NavRow("Collections", facet == "collection", indent = 1, onClick = { actions.facet("collection") })
                }
            }
        }

        item(key = "h:crates") { SectionHeader("Crates", onAdd = actions.newCrate) }
        if (userCrates.isEmpty()) {
            item(key = "nocrates") { NavRow("+ New crate", false, dim = true, onClick = actions.newCrate) }
        }
        items(plain, key = { "c${it.id}" }) { c -> CrateRow(c, c.name, 0, activeCrate, canFile, moveMode, actions) }
        for ((folder, members) in folders) {
            val open = folder == openFolder
            item(key = "f$folder") {
                NavRow(
                    label = folder,
                    selected = false,
                    count = counts[folder] ?: 0,
                    leading = if (open) "▾" else "▸",
                    onClick = { actions.toggleFolder(folder) },
                )
            }
            if (open) {
                items(members, key = { "c${it.id}" }) { c ->
                    // Inside an open folder only the part after the separator shows.
                    CrateRow(c, c.name.substringAfter(" / "), 1, activeCrate, canFile, moveMode, actions)
                }
            }
        }

        if (smartCrates.isNotEmpty()) {
            item(key = "h:smart") { SectionHeader("Saved searches") }
            items(smartCrates, key = { "q${it.id}" }) { sc ->
                NavRow(
                    label = sc.name,
                    selected = smartActive?.id == sc.id,
                    leading = "⌕",
                    onClick = { actions.smart(sc) },
                    menu = listOf(
                        MenuItem("Run search") { actions.smart(sc) },
                        MenuDivider,
                        MenuItem("Delete saved search…", danger = true) { actions.deleteSmart(sc) },
                    ),
                )
            }
        }
        if (tags.isNotEmpty()) {
            item(key = "h:tags") {
                SectionHeader("Tags", onAdd = { byCount = !byCount }, addGlyph = if (byCount) "#" else "A-Z")
            }
            if (tags.size > 12) {
                item(key = "tagfilter") {
                    LibTextField(
                        value = tagFilter,
                        onValueChange = { tagFilter = it },
                        placeholder = "Filter ${tags.size} tags…",
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            items(shownTags, key = { "t${it.tag}" }) { t ->
                NavRow(
                    label = t.tag,
                    selected = t.tag in searchWords,
                    count = t.count,
                    onClick = { actions.tag(t.tag) },
                )
            }
        }
        item(key = "bottom") { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun CrateRow(
    c: Crate,
    label: String,
    indent: Int,
    activeCrate: Crate?,
    canFile: Boolean,
    moveMode: Boolean,
    actions: NavActions,
) {
    NavRow(
        label = label,
        selected = activeCrate?.id == c.id,
        count = c.count,
        indent = indent,
        dot = if (c.color in 1..8) CRATE_COLORS[c.color - 1] else null,
        onClick = { actions.crate(c) },
        // Filing a track away used to be a long press with nothing on
        // screen to suggest it, which meant nobody found it.
        // The open crate is no target for its own tracks (T-086).
        fileLabel = if (!canFile || activeCrate?.id == c.id) null else if (moveMode) "Move" else "+",
        onFile = { actions.fileInto(c) },
        menu = listOf(
            MenuItem("Rename or recolour…") { actions.editCrate(c) },
            MenuItem("Export to USB…") { actions.exportCrate(c) },
            MenuDivider,
            MenuItem("Delete crate…", danger = true) { actions.deleteCrate(c) },
        ),
    )
}

@Composable
private fun SectionHeader(title: String, onAdd: (() -> Unit)? = null, addGlyph: String = "+") {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 16.dp)
            .height(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GroupLabel(title, Modifier.weight(1f))
        if (onAdd != null) GlyphButton(addGlyph, onAdd, color = Palette.Accent, fontSize = if (addGlyph == "+") 20 else 13)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NavRow(
    label: String,
    selected: Boolean,
    count: Int? = null,
    tag: String = "",
    leading: String = "",
    dot: Color? = null,
    indent: Int = 0,
    dim: Boolean = false,
    fileLabel: String? = null,
    onFile: () -> Unit = {},
    menu: List<MenuItem> = emptyList(),
    onClick: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(CONTROL_H)
                .padding(horizontal = 8.dp)
                .clip(SMALL_RADIUS)
                .background(if (selected) Palette.Selection else Color.Transparent)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = if (menu.isNotEmpty()) ({ menuOpen = true }) else null,
                )
                .padding(start = 8.dp + 16.dp * indent),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Box(Modifier.width(3.dp).height(20.dp).clip(CircleShape).background(Palette.Accent))
                Spacer(Modifier.width(8.dp))
            }
            if (leading.isNotEmpty()) {
                Text(leading, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.width(20.dp))
            }
            if (dot != null) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(10.dp))
            }
            if (tag.isNotEmpty()) {
                Text(tag, color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                label,
                color = when {
                    dim -> Palette.TextDim
                    selected -> Palette.Accent
                    else -> Palette.Text
                },
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (count != null) {
                Text(
                    "$count",
                    color = Palette.TextDim,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            if (selected && menu.isNotEmpty()) {
                GlyphButton("⋯", { menuOpen = true }, color = Palette.TextDim, fontSize = 16)
            } else if (fileLabel == null) {
                Spacer(Modifier.width(8.dp))
            }
            if (fileLabel != null) {
                Box(
                    modifier = Modifier
                        .height(CONTROL_H)
                        .width(if (fileLabel == "+") 40.dp else 56.dp)
                        .clip(SMALL_RADIUS)
                        .clickable { onFile() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        fileLabel,
                        color = Palette.Accent,
                        fontSize = if (fileLabel == "+") 20.sp else 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        LibMenu(expanded = menuOpen, onDismiss = { menuOpen = false }, items = menu)
    }
}

/** [term] with `#tag` added, or removed when it is already one of its words (T-086). */
internal fun toggleTagTerm(term: String, tag: String): String {
    val words = term.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return if (words.any { it.equals(tag, ignoreCase = true) }) {
        words.filterNot { it.equals(tag, ignoreCase = true) }.joinToString(" ")
    } else {
        (words + tag).joinToString(" ")
    }
}

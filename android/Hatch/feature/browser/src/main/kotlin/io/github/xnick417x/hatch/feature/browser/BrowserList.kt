package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.ui.components.AllFilesAccessCard
import io.github.xnick417x.hatch.ui.components.Badge
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FileGridCell
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FileRow
import io.github.xnick417x.hatch.ui.components.FileThumbnail
import io.github.xnick417x.hatch.ui.components.Formats
import io.github.xnick417x.hatch.ui.components.LazyGridFastScrollbar
import io.github.xnick417x.hatch.ui.components.LazyListFastScrollbar
import io.github.xnick417x.hatch.ui.components.rememberAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberFormats

// Room left under the last row so the floating buttons never cover it.
private val FabClearance = 96.dp

// List rows read best at about this width; wider screens center them.
internal val ReadingWidth = 720.dp

internal data class ListRowMetrics(
    val minHeight: Dp,
    val verticalPadding: Dp,
    val iconSize: Dp,
    val compactTitle: Boolean,
    val largeTitle: Boolean,
)

internal fun listRowMetrics(listSize: Int): ListRowMetrics = when (listSize) {
    0 -> ListRowMetrics(minHeight = 48.dp, verticalPadding = 4.dp, iconSize = 30.dp, compactTitle = true, largeTitle = false)
    2 -> ListRowMetrics(minHeight = 76.dp, verticalPadding = 10.dp, iconSize = 56.dp, compactTitle = false, largeTitle = false)
    3 -> ListRowMetrics(minHeight = 96.dp, verticalPadding = 12.dp, iconSize = 76.dp, compactTitle = false, largeTitle = true)
    else -> ListRowMetrics(minHeight = 64.dp, verticalPadding = 8.dp, iconSize = 40.dp, compactTitle = false, largeTitle = false)
}

internal fun gridCellSize(gridSize: Int, dualPane: Boolean = false): Dp = if (dualPane) {
    when (gridSize.coerceIn(0, 2)) {
        0 -> 52.dp
        1 -> 76.dp
        else -> 124.dp
    }
} else {
    when (gridSize) {
        0 -> 76.dp
        1 -> 100.dp
        3 -> 172.dp
        else -> 132.dp
    }
}

internal fun actionIcon(action: ItemAction, directDualPane: Boolean = false): ImageVector = when (action) {
    ItemAction.INSPECT_XAPK -> Icons.Outlined.Inventory2
    ItemAction.OPEN_ARCHIVE -> Icons.Outlined.FolderZip
    ItemAction.OPEN_AS_ARCHIVE -> Icons.Outlined.Archive
    ItemAction.EXTRACT_HERE -> Icons.Outlined.Unarchive
    ItemAction.EXTRACT_TO_FOLDER -> Icons.Outlined.CreateNewFolder
    ItemAction.EXTRACT_TO -> Icons.AutoMirrored.Outlined.DriveFileMove
    ItemAction.VIEW_HTML -> Icons.Outlined.Preview
    ItemAction.EDIT_TEXT -> Icons.Outlined.EditNote
    ItemAction.OPEN_WITH -> Icons.AutoMirrored.Outlined.OpenInNew
    ItemAction.COPY -> Icons.Outlined.ContentCopy
    ItemAction.CUT -> if (directDualPane) Icons.AutoMirrored.Outlined.DriveFileMove else Icons.Outlined.ContentCut
    ItemAction.DELETE -> Icons.Outlined.Delete
    ItemAction.SHARE -> Icons.Outlined.Share
    ItemAction.RENAME -> Icons.Outlined.DriveFileRenameOutline
    ItemAction.COPY_TO -> Icons.Outlined.FileCopy
    ItemAction.MOVE_TO -> Icons.AutoMirrored.Outlined.DriveFileMove
    ItemAction.COPY_TO_OTHER_PANE -> Icons.Outlined.FileCopy
    ItemAction.MOVE_TO_OTHER_PANE -> Icons.AutoMirrored.Outlined.DriveFileMove
    ItemAction.OPEN_IN_OTHER_PANE -> Icons.Outlined.VerticalSplit
    ItemAction.COMPRESS -> Icons.Outlined.FolderZip
    ItemAction.PACK_XAPK -> Icons.Outlined.Inventory2
    ItemAction.BOOKMARK -> Icons.Outlined.BookmarkAdd
    ItemAction.PROPERTIES -> Icons.Outlined.Info
}

// Notes shown above the files, such as why a folder is read only.
internal fun infoNotes(state: BrowserUiState): List<InfoNote> = buildList {
    state.readOnly?.let { add(InfoNote.ReadOnly(it, suggestShizuku = !state.shizukuOn)) }
    if (state.viaShizuku) add(InfoNote.Shizuku)
    if (!state.engineAvailable) add(InfoNote.NoEngine)
}

internal sealed interface InfoNote {
    data class ReadOnly(val reason: ReadOnlyReason, val suggestShizuku: Boolean) : InfoNote

    // Another app's shared folder, changed through Shizuku.
    data object Shizuku : InfoNote
    data object NoEngine : InfoNote
}

@Composable
private fun InfoNoteRow(note: InfoNote, modifier: Modifier = Modifier) {
    val res = LocalContext.current.resources
    val (icon, text) = when (note) {
        is InfoNote.ReadOnly -> Icons.Outlined.Lock to readOnlyText(res, note.reason, note.suggestShizuku)
        InfoNote.Shizuku -> Icons.Outlined.AdminPanelSettings to stringResource(R.string.browser_shizuku_note)
        InfoNote.NoEngine -> Icons.Outlined.ErrorOutline to stringResource(R.string.browser_engine_unavailable)
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null)
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
internal fun FolderListing(
    state: BrowserUiState,
    listState: LazyListState,
    gridState: LazyGridState,
    dualPane: Boolean,
    onEvent: (PaneEvent) -> Unit,
    modifier: Modifier = Modifier,
    showParentRow: Boolean = false,
    compactPane: Boolean = false,
    directDualPane: Boolean = false,
) {
    val formats = rememberFormats()
    val notes = infoNotes(state)
    val paths = remember(state.items) { state.items.map { it.path } }
    val showThumbnails = state.settings.showThumbnails
    val metrics = listRowMetrics(state.settings.listSize)
    val titleStyle = when {
        compactPane -> MaterialTheme.typography.bodyMedium
        metrics.compactTitle -> MaterialTheme.typography.bodyMedium
        metrics.largeTitle -> MaterialTheme.typography.titleMedium
        else -> MaterialTheme.typography.bodyLarge
    }
    val rowHorizontalPadding = if (compactPane) 6.dp else 12.dp
    val rowIconGap = if (compactPane) 8.dp else 14.dp
    val rowIconSize = if (compactPane) (metrics.iconSize * 0.85f).coerceAtLeast(28.dp) else metrics.iconSize
    Box(modifier.fillMaxSize()) {
        when (state.settings.viewMode) {
            io.github.xnick417x.hatch.data.ViewMode.GRID -> {
                val cell = gridCellSize(state.settings.gridSize, dualPane)
                val compact = if (dualPane) state.settings.gridSize <= 1 else state.settings.gridSize == 0
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(cell),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().dragSelect(gridState, 8.dp, paths, state.selection) { onEvent(PaneEvent.Select(it)) },
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = FabClearance),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                ) {
                    notes.forEach { note ->
                        item(key = "note-$note", span = { GridItemSpan(maxLineSpan) }, contentType = "note") { InfoNoteRow(note) }
                    }
                    if (showParentRow) {
                        item(key = "parent-up", contentType = "parent") {
                            ParentFolderGridCell(cellSize = cell, compact = compact, onClick = { onEvent(PaneEvent.GoUp) })
                        }
                    }
                    items(state.items, key = { it.path }, contentType = { if (it.isDirectory) 0 else 1 }) { item ->
                        val selected = item.path in state.selection
                        val isMedia = item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO || item.kind == FileKind.AUDIO
                        FileGridCell(
                            title = item.name,
                            subtitle = if (compact) "" else subtitleOf(item, state.folderSizes[item.path], formats),
                            selected = selected,
                            modifier = Modifier.flash(item.path == state.highlight, over = true),
                            dimmed = !item.canRead,
                            compact = compact,
                            onClick = { onEvent(PaneEvent.Open(item)) },
                            onLongClick = { onEvent(PaneEvent.LongPress(item.path)) },
                            thumbnail = {
                                val size = cell * 0.58f
                                if (showThumbnails || item.kind == FileKind.APK) {
                                    FileThumbnail(
                                        item.path,
                                        item.kind,
                                        size = size,
                                        selected = selected,
                                        enabled = item.canRead,
                                        fillMedia = showThumbnails && isMedia,
                                    )
                                } else {
                                    FileIcon(item.kind, size = size, selected = selected)
                                }
                            },
                            badge = rowBadges(item, item.path in state.busy, compact = true),
                        )
                    }
                }
                LazyGridFastScrollbar(
                    state = gridState,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
            io.github.xnick417x.hatch.data.ViewMode.DUAL_LIST -> {
                val dualIconSize = (metrics.iconSize * 0.85f).coerceAtLeast(28.dp)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().dragSelect(gridState, 4.dp, paths, state.selection) { onEvent(PaneEvent.Select(it)) },
                    contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = FabClearance),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    notes.forEach { note ->
                        item(key = "note-$note", span = { GridItemSpan(maxLineSpan) }, contentType = "note") { InfoNoteRow(note) }
                    }
                    if (showParentRow) {
                        item(key = "parent-up", span = { GridItemSpan(maxLineSpan) }, contentType = "parent") {
                            ParentFolderRow(
                                minHeight = metrics.minHeight,
                                verticalPadding = metrics.verticalPadding,
                                iconSize = dualIconSize,
                                horizontalPadding = 8.dp,
                                iconGap = 10.dp,
                                onClick = { onEvent(PaneEvent.GoUp) },
                            )
                        }
                    }
                    items(state.items, key = { it.path }, contentType = { if (it.isDirectory) 0 else 1 }) { item ->
                        val selected = item.path in state.selection
                        val busy = item.path in state.busy
                        FileRow(
                            title = item.name,
                            subtitle = subtitleOf(item, state.folderSizes[item.path], formats),
                            selected = selected,
                            dimmed = !item.canRead,
                            minHeight = metrics.minHeight,
                            verticalPadding = metrics.verticalPadding,
                            horizontalPadding = 8.dp,
                            iconGap = 10.dp,
                            titleStyle = MaterialTheme.typography.bodyMedium,
                            onClick = { onEvent(PaneEvent.Open(item)) },
                            onLongClick = { onEvent(PaneEvent.LongPress(item.path)) },
                            modifier = Modifier.flash(item.path == state.highlight),
                            leading = {
                                if (showThumbnails || item.kind == FileKind.APK) {
                                    FileThumbnail(item.path, item.kind, size = dualIconSize, selected = selected, enabled = item.canRead)
                                } else {
                                    FileIcon(item.kind, size = dualIconSize, selected = selected)
                                }
                            },
                            badge = rowBadges(item, busy, compact = true),
                            trailing = if (state.selecting) null else ({ RowMenu(item, busy, state.writable, state.engineAvailable, dualPane, directDualPane, onEvent, state.viaShizuku) }),
                        )
                    }
                }
                LazyGridFastScrollbar(
                    state = gridState,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
            io.github.xnick417x.hatch.data.ViewMode.LIST -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().dragSelect(listState, paths, state.selection) { onEvent(PaneEvent.Select(it)) },
                    contentPadding = PaddingValues(top = 4.dp, bottom = FabClearance),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    notes.forEach { note ->
                        item(key = "note-$note", contentType = "note") { InfoNoteRow(note, Modifier.widthIn(max = ReadingWidth)) }
                    }
                    if (showParentRow) {
                        item(key = "parent-up", contentType = "parent") {
                            ParentFolderRow(
                                minHeight = metrics.minHeight,
                                verticalPadding = metrics.verticalPadding,
                                iconSize = rowIconSize,
                                horizontalPadding = rowHorizontalPadding,
                                iconGap = rowIconGap,
                                onClick = { onEvent(PaneEvent.GoUp) },
                                modifier = Modifier.widthIn(max = ReadingWidth).padding(horizontal = if (compactPane) 2.dp else 4.dp),
                            )
                        }
                    }
                    items(state.items, key = { it.path }, contentType = { if (it.isDirectory) 0 else 1 }) { item ->
                        val selected = item.path in state.selection
                        val busy = item.path in state.busy
                        FileRow(
                            title = item.name,
                            subtitle = subtitleOf(item, state.folderSizes[item.path], formats),
                            selected = selected,
                            dimmed = !item.canRead,
                            minHeight = metrics.minHeight,
                            verticalPadding = metrics.verticalPadding,
                            horizontalPadding = rowHorizontalPadding,
                            iconGap = rowIconGap,
                            titleStyle = titleStyle,
                            onClick = { onEvent(PaneEvent.Open(item)) },
                            onLongClick = { onEvent(PaneEvent.LongPress(item.path)) },
                            modifier = Modifier.widthIn(max = ReadingWidth).padding(horizontal = if (compactPane) 2.dp else 4.dp)
                                .flash(item.path == state.highlight),
                            leading = {
                                if (showThumbnails || item.kind == FileKind.APK) {
                                    FileThumbnail(item.path, item.kind, size = rowIconSize, selected = selected, enabled = item.canRead)
                                } else {
                                    FileIcon(item.kind, size = rowIconSize, selected = selected)
                                }
                            },
                            badge = rowBadges(item, busy, compact = compactPane),
                            trailing = if (state.selecting) null else ({ RowMenu(item, busy, state.writable, state.engineAvailable, dualPane, directDualPane, onEvent, state.viaShizuku) }),
                        )
                    }
                }
                LazyListFastScrollbar(
                    state = listState,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }
    }
}

@Composable
private fun subtitleOf(item: FileItem, folderSize: Long?, formats: Formats): String = if (item.isDirectory) {
    listOfNotNull(
        item.childCount?.let { pluralStringResource(R.plurals.browser_folder_items, it, it) },
        folderSize?.let { formats.shortSize(it) },
        if (item.lastModified > 0L) formats.date(item.lastModified) else null,
    ).joinToString(", ")
} else {
    stringResource(R.string.browser_file_subtitle, formats.shortSize(item.size), formats.date(item.lastModified))
}

// Null when nothing to mark, so badge-less rows skip the slot.
private fun rowBadges(item: FileItem, busy: Boolean, compact: Boolean): (@Composable () -> Unit)? {
    if (!item.halfExtracted && !busy && !item.isSymlink) return null
    return {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (busy) {
                Badge(stringResource(R.string.browser_badge_in_use))
            } else if (item.halfExtracted) {
                Badge(stringResource(R.string.browser_badge_half_extracted))
            }
            // A grid cell has room for one badge; the link mark is the least important.
            if (item.isSymlink && (!compact || (!busy && !item.halfExtracted))) {
                Badge(stringResource(R.string.browser_badge_link), color = MaterialTheme.colorScheme.surfaceContainerHighest)
            }
        }
    }
}

@Composable
private fun RowMenu(
    item: FileItem,
    busy: Boolean,
    writable: Boolean,
    engineAvailable: Boolean,
    dualPane: Boolean,
    directDualPane: Boolean,
    onEvent: (PaneEvent) -> Unit,
    viaShizuku: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_item_options, item.name))
        }
        if (open) {
            val actions = remember(item, busy, writable, engineAvailable, dualPane, directDualPane, viaShizuku) {
                availableActions(listOf(item), if (busy) setOf(item.path) else emptySet(), writable, engineAvailable, dualPane, directDualPane, viaShizuku)
            }
            ActionMenu(
                expanded = true,
                actions = actions,
                directDualPane = directDualPane,
                onDismiss = { open = false },
                onAction = {
                    open = false
                    onEvent(PaneEvent.Act(it, listOf(item.path)))
                },
            )
        }
    }
}

@Composable
internal fun ActionMenu(
    expanded: Boolean,
    actions: List<AvailableAction>,
    onDismiss: () -> Unit,
    onAction: (ItemAction) -> Unit,
    directDualPane: Boolean = false,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        actions.forEach { a ->
            DropdownMenuItem(
                text = { Text(stringResource(actionLabel(a.action, directDualPane))) },
                leadingIcon = { Icon(actionIcon(a.action, directDualPane), contentDescription = null) },
                enabled = a.enabled,
                onClick = { onAction(a.action) },
            )
        }
    }
}

// Centres content when it fits, scrolls when it doesn't.
@Composable
internal fun ScrollableCentered(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val height = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = height),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

@Composable
internal fun EmptyFolder(
    state: BrowserUiState,
    modifier: Modifier = Modifier,
    showParentRow: Boolean = false,
    compactPane: Boolean = false,
    onGoUp: () -> Unit = {},
) {
    val metrics = listRowMetrics(state.settings.listSize)
    Column(modifier.fillMaxSize()) {
        if (showParentRow) {
            ParentFolderRow(
                minHeight = metrics.minHeight,
                verticalPadding = metrics.verticalPadding,
                iconSize = if (compactPane) (metrics.iconSize * 0.85f).coerceAtLeast(28.dp) else metrics.iconSize,
                horizontalPadding = if (compactPane) 6.dp else 12.dp,
                iconGap = if (compactPane) 8.dp else 14.dp,
                onClick = onGoUp,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
        ScrollableCentered(Modifier.weight(1f).fillMaxWidth()) {
            infoNotes(state).forEach { InfoNoteRow(it, Modifier.widthIn(max = ReadingWidth)) }
            Box(Modifier.heightIn(min = 240.dp)) {
                EmptyState(
                    icon = Icons.Outlined.FolderOpen,
                    title = stringResource(R.string.browser_empty_title),
                    body = if (state.settings.showHidden) null else stringResource(R.string.browser_empty_hidden),
                )
            }
        }
    }
}

@Composable
internal fun FailedFolder(
    content: FolderContent.Failed,
    canGoUp: Boolean,
    suggestShizuku: Boolean,
    onEvent: (PaneEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val access = rememberAllFilesAccess()
    ScrollableCentered(modifier) {
        Column(
            Modifier.widthIn(max = 480.dp).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.FolderOff, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.browser_error_title), style = MaterialTheme.typography.titleMedium)
            val body = when {
                content.kind == FailureKind.MISSING -> stringResource(R.string.browser_error_missing)
                suggestShizuku && access -> stringResource(R.string.browser_readonly_other_apps_shizuku)
                else -> content.message
            }
            if (body != null) {
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            if (content.kind == FailureKind.PERMISSION && !access) AllFilesAccessCard()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canGoUp) TextButton(onClick = { onEvent(PaneEvent.GoUp) }) { Text(stringResource(R.string.browser_go_up)) }
                Button(onClick = { onEvent(PaneEvent.Retry) }) { Text(stringResource(R.string.browser_retry)) }
            }
        }
    }
}

// How many rows sit above the files, so "scroll to this file" lands on it.
internal fun headerCount(state: BrowserUiState, showParentRow: Boolean = false): Int =
    infoNotes(state).size + if (showParentRow) 1 else 0

// A soft tint that fades in and out on the item Go to location found.
@Composable
private fun Modifier.flash(on: Boolean, over: Boolean = false): Modifier {
    val strength by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (on) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(if (on) 250 else 700),
        label = "highlight",
    )
    if (strength == 0f) return this
    val tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f * strength)
    if (!over) return this.background(tint, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
    // Grid cells paint their own card, so the tint goes on top of it.
    return this.drawWithContent {
        drawContent()
        drawRoundRect(tint, cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
    }
}

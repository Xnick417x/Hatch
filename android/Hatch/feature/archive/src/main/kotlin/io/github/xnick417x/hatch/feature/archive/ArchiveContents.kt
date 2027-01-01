package io.github.xnick417x.hatch.feature.archive

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.ArchiveInfo
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.ArchiveState
import io.github.xnick417x.hatch.engine.NAME_ENCODINGS
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.ui.components.AllFilesAccessCard
import io.github.xnick417x.hatch.ui.components.Breadcrumbs
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.LazyListFastScrollbar
import io.github.xnick417x.hatch.ui.components.rememberFormats

// Folders or search results; showHeader adds the details.
@Composable
fun ContentsPane(
    state: ArchiveUiState,
    actions: ArchiveActions,
    showHeader: Boolean,
    modifier: Modifier = Modifier,
) {
    val search = state.search
    val searching = search.active && search.query.isNotBlank()
    state.inside?.let { InsideDialog(it, onDismiss = actions.closeInside) }
    Column(modifier) {
        if (!searching) {
            Breadcrumbs(
                segments = archiveCrumbs(state.title, state.contents.dir),
                onClick = actions.openDir,
            )
            HorizontalDivider()
        }
        val listState = rememberLazyListState()
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                if (showHeader) {
                    state.info?.let { info ->
                        item(key = "header") {
                            ArchiveHeader(info, compact = false, modifier = Modifier.padding(16.dp), onNames = actions.setNameEncoding)
                        }
                    }
                }
                if (!state.hasAccess) {
                    item(key = "access") { AllFilesAccessCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                }
                if (searching) {
                    searchItems(state, actions)
                } else {
                    folderItems(state, actions)
                }
            }
            LazyListFastScrollbar(
                state = listState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.folderItems(state: ArchiveUiState, actions: ArchiveActions) {
    val contents = state.contents
    val selected = state.selection.mapTo(HashSet()) { it.path }
    val entries = contents.entries
    if (state.canEdit && state.hasCopied && entries != null && !state.selecting) {
        item(key = "add") {
            TextButton(onClick = actions.addCopied, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.archive_add_copied)) }
        }
    }
    when {
        contents.error != null -> item(key = "error") {
            InlineMessage(
                icon = Icons.Outlined.ErrorOutline,
                title = stringResource(R.string.archive_list_error),
                body = contents.error,
                action = stringResource(R.string.archive_retry),
                onAction = actions.reloadDir,
            )
        }
        entries == null -> item(key = "loading") { InlineLoading() }
        entries.isEmpty() && contents.atTop &&
            (state.archiveState == ArchiveState.ORPHAN || state.archiveState == ArchiveState.RESUME) -> item(key = "empty") {
            InlineMessage(
                icon = Icons.Outlined.Inventory2,
                title = stringResource(R.string.archive_nothing_left),
                body = stringResource(R.string.archive_nothing_left_body),
            )
        }
        entries.isEmpty() -> item(key = "empty") {
            InlineMessage(icon = Icons.Outlined.FolderOpen, title = stringResource(R.string.archive_folder_empty))
        }
        else -> {
            if (state.archiveState == ArchiveState.RESUME && contents.atTop) {
                item(key = "left") {
                    Text(
                        stringResource(R.string.archive_contents_left),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
            }
            // An archive may hold one path twice; the index keeps keys unique.
            itemsIndexed(entries, key = { i, it -> "e:$i:" + it.path }) { _, entry ->
                EntryRow(
                    entry = entry,
                    archiveName = state.info?.shownName ?: state.title,
                    location = null,
                    onClick = when {
                        entry.dir -> ({ actions.openDir(entry.path) })
                        !entry.link -> ({ actions.openEntry(entry) })
                        else -> null
                    },
                    onViewAsText = if (!entry.dir && !entry.link) ({ actions.openEntryAsText(entry) }) else null,
                    onOpenEntry = if (!entry.dir && !entry.link) ({ actions.openEntry(entry) }) else null,
                    onLookInside = if (!entry.dir && !entry.link && Archives.isArchive(entry.name)) ({ actions.lookInside(entry) }) else null,
                    onExtractEntry = if (!entry.link) ({ actions.extractEntries(listOf(entry)) }) else null,
                    onExtractHere = if (!entry.link) ({ actions.extractHere(listOf(entry)) }) else null,
                    onCopy = if (!entry.link) ({ actions.copy(listOf(entry)) }) else null,
                    onShare = if (!entry.link && !entry.dir) ({ actions.share(listOf(entry)) }) else null,
                    onRename = if (state.canEdit) ({ actions.rename(entry) }) else null,
                    onDelete = if (state.canEdit) ({ actions.delete(listOf(entry)) }) else null,
                    selecting = state.selecting,
                    selected = entry.path in selected,
                    onSelect = if (!entry.link) ({ actions.toggleSelected(entry) }) else null,
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.searchItems(state: ArchiveUiState, actions: ArchiveActions) {
    val search = state.search
    val selected = state.selection.mapTo(HashSet()) { it.path }
    val results = search.results
    when {
        search.error != null -> item(key = "search-error") {
            InlineMessage(icon = Icons.Outlined.ErrorOutline, title = stringResource(R.string.archive_search_error), body = search.error)
        }
        results == null -> item(key = "searching") { InlineLoading(stringResource(R.string.archive_searching)) }
        results.isEmpty() -> item(key = "no-results") {
            InlineMessage(
                icon = Icons.Outlined.SearchOff,
                title = stringResource(R.string.archive_search_none),
                body = stringResource(R.string.archive_search_none_body, search.query.trim()),
            )
        }
        else -> {
            item(key = "count") {
                Text(
                    pluralStringResource(R.plurals.archive_search_count, results.size, results.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            itemsIndexed(results, key = { i, it -> "r:$i:" + it.path }) { _, entry ->
                val parent = entry.path.substringBeforeLast('/', "")
                EntryRow(
                    entry = entry,
                    archiveName = state.info?.shownName ?: state.title,
                    location = if (parent.isEmpty()) {
                        stringResource(R.string.archive_search_top)
                    } else {
                        stringResource(R.string.archive_search_in, parent)
                    },
                    onClick = { actions.openResult(entry) },
                    onViewAsText = if (!entry.dir && !entry.link) ({ actions.openEntryAsText(entry) }) else null,
                    onOpenEntry = if (!entry.dir && !entry.link) ({ actions.openEntry(entry) }) else null,
                    onLookInside = if (!entry.dir && !entry.link && Archives.isArchive(entry.name)) ({ actions.lookInside(entry) }) else null,
                    onExtractEntry = if (!entry.link) ({ actions.extractEntries(listOf(entry)) }) else null,
                    onExtractHere = if (!entry.link) ({ actions.extractHere(listOf(entry)) }) else null,
                    onCopy = if (!entry.link) ({ actions.copy(listOf(entry)) }) else null,
                    onShare = if (!entry.link && !entry.dir) ({ actions.share(listOf(entry)) }) else null,
                    onRename = if (state.canEdit) ({ actions.rename(entry) }) else null,
                    onDelete = if (state.canEdit) ({ actions.delete(listOf(entry)) }) else null,
                    selecting = state.selecting,
                    selected = entry.path in selected,
                    onSelect = if (!entry.link) ({ actions.toggleSelected(entry) }) else null,
                )
            }
        }
    }
}

// Entry row: open folders, open or install files, extract one.
@Composable
private fun EntryRow(
    entry: ArchiveEntry,
    archiveName: String,
    location: String?,
    onClick: (() -> Unit)?,
    onViewAsText: (() -> Unit)? = null,
    onOpenEntry: (() -> Unit)? = null,
    onLookInside: (() -> Unit)? = null,
    onExtractEntry: (() -> Unit)? = null,
    // Extract straight into the folder that holds the archive.
    onExtractHere: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    // Null where the archive can't be changed.
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    selecting: Boolean = false,
    selected: Boolean = false,
    // Picks or unpicks the item; null for what can't be extracted.
    onSelect: (() -> Unit)? = null,
) {
    val formats = rememberFormats()
    var menu by remember { mutableStateOf(false) }
    var properties by remember { mutableStateOf(false) }
    if (properties) EntryPropertiesDialog(entry, archiveName, onDismiss = { properties = false })
    val isApk = !entry.dir && entry.name.endsWith(".apk", ignoreCase = true)
    val details = if (entry.dir) {
        pluralStringResource(R.plurals.archive_folder_files, entry.files.toPluralCount(), entry.files, formats.size(entry.size))
    } else {
        formats.size(entry.size)
    }
    val rowModifier = when {
        selecting && onSelect != null -> Modifier.selectable(selected = selected, onClick = onSelect)
        selecting -> Modifier
        onClick != null && onSelect != null -> Modifier.combinedClickable(onClick = onClick, onLongClick = onSelect)
        onClick != null -> Modifier.clickable(onClick = onClick)
        else -> Modifier
    }
    ListItem(
        headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
        supportingContent = {
            Column {
                Text(details, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (location != null) Text(location, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        },
        leadingContent = { FileIcon(FileKind.of(entry.name, entry.dir), selected = selected) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (entry.link) {
                    Icon(
                        Icons.Outlined.Link,
                        contentDescription = stringResource(R.string.archive_link),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (entry.dir && onClick != null && !selecting) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!selecting) {
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.archive_entry_options, entry.name))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (onViewAsText != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_entry_view_text)) },
                                    leadingIcon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onViewAsText()
                                    },
                                )
                            }
                            if (onLookInside != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_entry_look_inside)) },
                                    leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onLookInside()
                                    },
                                )
                            }
                            if (onOpenEntry != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(if (isApk) R.string.archive_entry_install else R.string.archive_entry_open_with)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onOpenEntry()
                                    },
                                )
                            }
                            if (onExtractHere != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_entry_extract)) },
                                    leadingIcon = { Icon(Icons.Outlined.Unarchive, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onExtractHere()
                                    },
                                )
                            }
                            if (onExtractEntry != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(if (entry.dir) R.string.archive_folder_extract_to else R.string.archive_entry_extract_to)) },
                                    leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onExtractEntry()
                                    },
                                )
                            }
                            if (onCopy != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_copy)) },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onCopy()
                                    },
                                )
                            }
                            if (onShare != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_share)) },
                                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onShare()
                                    },
                                )
                            }
                            if (onRename != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_rename)) },
                                    leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onRename()
                                    },
                                )
                            }
                            if (onDelete != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_delete)) },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onDelete()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.archive_properties)) },
                                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    properties = true
                                },
                            )
                        }
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        ),
        modifier = rowModifier,
    )
}

// Name, format and sizes; compact for short landscape screens.
@Composable
fun ArchiveHeader(info: ArchiveInfo, compact: Boolean, modifier: Modifier = Modifier, onNames: ((String) -> Unit)? = null) {
    val formats = rememberFormats()
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        FileIcon(FileKind.ARCHIVE, size = if (compact) 40.dp else 48.dp)
        Column(Modifier.padding(start = 16.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                info.shownName,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                maxLines = if (compact) 2 else 4,
                overflow = TextOverflow.MiddleEllipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val format = info.format.ifEmpty { null }
                val parts = info.parts.size
                if (format != null) {
                    Fact(if (parts > 1) pluralStringResource(R.plurals.archive_format_parts, parts, format, parts) else format)
                }
                if (info.archiveSize > 0) Fact(stringResource(R.string.archive_header_size, formats.size(info.archiveSize)))
                if (info.totalSize > 0) Fact(stringResource(R.string.archive_header_total, formats.size(info.totalSize)))
                if (info.fileCount > 0) {
                    Fact(pluralStringResource(R.plurals.archive_header_files, info.fileCount.toPluralCount(), info.fileCount))
                }
                val encoding = info.nameEncoding
                if (encoding != null) NamesFact(encoding, onNames.takeIf { info.state == ArchiveState.FRESH })
                if (info.encrypted) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Fact(stringResource(R.string.archive_encrypted), Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
}

// How the names were read; tapping picks another encoding when the names look wrong.
@Composable
private fun NamesFact(encoding: String, onPick: ((String) -> Unit)?) {
    val label = NAME_ENCODINGS.firstOrNull { it.first == encoding }?.second ?: encoding
    val text = stringResource(R.string.archive_names, label)
    if (onPick == null) {
        Fact(text)
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clickable { open = true }.heightIn(min = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            NAME_ENCODINGS.forEach { (name, shown) ->
                DropdownMenuItem(
                    text = { Text(shown) },
                    trailingIcon = { if (name == encoding) Icon(Icons.Outlined.Check, contentDescription = null) },
                    onClick = {
                        open = false
                        onPick(name)
                    },
                )
            }
        }
    }
}

@Composable
private fun Fact(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

@Composable
private fun InlineLoading(text: String? = null) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator()
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// Empty and error states scroll with the header.
@Composable
private fun InlineMessage(
    icon: ImageVector,
    title: String,
    body: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (!body.isNullOrBlank()) {
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (action != null) OutlinedButton(onClick = onAction) { Text(action) }
    }
}

// Plural rules only tell small counts apart.
internal fun Long.toPluralCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

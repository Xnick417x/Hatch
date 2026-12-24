package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FileOperationService
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.SortField
import io.github.xnick417x.hatch.files.SortOrder
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.Breadcrumbs
import io.github.xnick417x.hatch.ui.components.crumbs

// Title: volume label at root, the device for "/", else the name.
@Composable
internal fun folderTitle(state: BrowserUiState): String = when {
    state.isVolumeRoot -> state.volume?.label.orEmpty()
    state.path == "/" -> stringResource(R.string.browser_device_root)
    else -> nameOf(state.path)
}

@Composable
internal fun PaneTopBar(
    state: BrowserUiState,
    wide: Boolean,
    shortHeight: Boolean,
    expanded: Boolean,
    dualPane: Boolean,
    highlighted: Boolean,
    insets: WindowInsets,
    onEvent: (PaneEvent) -> Unit,
    compactPane: Boolean = false,
    directDualPane: Boolean = false,
    onSwitchLocation: (() -> Unit)? = null,
) {
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
    )
    val barInsets = insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val device = stringResource(R.string.browser_device_root)
    val folders = crumbs(state.path, state.volume?.path, state.volume?.label ?: if (state.volume == null) device else null)
    val segments = if (state.volume != null && state.root == "/") listOf(device to "/") + folders else folders
    if (compactPane && onSwitchLocation != null) {
        if (state.selecting) {
            CompactSelectionTopBar(state, highlighted, barInsets, onEvent)
        } else {
            CompactPaneHeader(
                title = folderTitle(state),
                subtitle = null,
                highlighted = highlighted,
                insets = insets,
                onSwitchLocation = onSwitchLocation,
                actions = {
                    ViewModeMenu(
                        viewMode = state.settings.viewMode,
                        listSize = state.settings.listSize,
                        gridSize = state.settings.gridSize,
                        onSetViewMode = { onEvent(PaneEvent.SetViewMode(it)) },
                        onSetListSize = { onEvent(PaneEvent.SetListSize(it)) },
                        onSetGridSize = { onEvent(PaneEvent.SetGridSize(it)) },
                        compact = true,
                        allowDualList = !dualPane,
                    )
                    SortOrderButton(state.settings.sort, onChange = { onEvent(PaneEvent.SetSort(it)) }, compact = true)
                    CompactFolderOverflow(
                        state = state,
                        onSwitchLocation = onSwitchLocation,
                        onEvent = onEvent,
                    )
                },
                breadcrumbs = if (!shortHeight) {
                    { Breadcrumbs(segments = segments, onClick = { onEvent(PaneEvent.Navigate(it)) }) }
                } else {
                    null
                },
            )
        }
        return
    }
    Column {
        if (state.selecting) {
            SelectionTopBar(state, wide, dualPane, directDualPane, colors, barInsets, onEvent)
        } else {
            TopAppBar(
                colors = colors,
                windowInsets = barInsets,
                title = {
                    // Landscape phones show the path in place of the title.
                    if (shortHeight) {
                        Breadcrumbs(segments = segments, onClick = { onEvent(PaneEvent.Navigate(it)) })
                    } else if (onSwitchLocation != null) {
                        Row(
                            modifier = Modifier.clickable(onClick = onSwitchLocation),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(folderTitle(state), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = stringResource(R.string.browser_switch_storage))
                        }
                    } else {
                        Text(folderTitle(state), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = {
                    Row {
                        if (state.showsHome) {
                            IconButton(onClick = { onEvent(PaneEvent.GoHome) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                            }
                        }
                        if (state.canGoUp) {
                            IconButton(onClick = { onEvent(PaneEvent.GoUp) }) {
                                Icon(Icons.Filled.ArrowUpward, contentDescription = stringResource(R.string.browser_up))
                            }
                        }
                    }
                },
                actions = { FolderActions(state, expanded, dualPane, onSwitchLocation, onEvent) },
            )
        }
        if (!shortHeight) {
            Surface(color = colors.containerColor) {
                Breadcrumbs(segments = segments, onClick = { onEvent(PaneEvent.Navigate(it)) })
            }
        }
        if (highlighted) {
            HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
        } else {
            HorizontalDivider()
        }
    }
}

@Composable
private fun CompactSelectionTopBar(
    state: BrowserUiState,
    highlighted: Boolean,
    insets: WindowInsets,
    onEvent: (PaneEvent) -> Unit,
) {
    val container = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface
    val count = state.selection.size
    Surface(color = container, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.windowInsetsPadding(insets)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { onEvent(PaneEvent.ClearSelection) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
                }
                Text(
                    count.toString(),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                IconButton(onClick = { onEvent(PaneEvent.SelectAll) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                }
                IconButton(onClick = { onEvent(PaneEvent.InvertSelection) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_invert_selection))
                }
            }
            if (highlighted) {
                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
            } else {
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun CompactFolderOverflow(
    state: BrowserUiState,
    onSwitchLocation: () -> Unit,
    onEvent: (PaneEvent) -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { more = true }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
        }
        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
            fun pick(event: PaneEvent) {
                more = false
                onEvent(event)
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_switch_storage)) },
                leadingIcon = { Icon(Icons.Outlined.Storage, contentDescription = null) },
                onClick = {
                    more = false
                    onSwitchLocation()
                },
            )
            GoHomeItem(enabled = state.path != StorageAccess.internalRoot) { pick(PaneEvent.GoToStorage) }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_search)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                onClick = { pick(PaneEvent.Search) },
            )
            HorizontalDivider()
            CheckboxItem(
                text = stringResource(R.string.browser_show_hidden),
                checked = state.settings.showHidden,
                leadingIcon = { Icon(Icons.Outlined.Visibility, contentDescription = null) },
                onClick = { pick(PaneEvent.SetShowHidden(!state.settings.showHidden)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_select_all)) },
                leadingIcon = { Icon(Icons.Outlined.SelectAll, contentDescription = null) },
                enabled = state.items.isNotEmpty(),
                onClick = { pick(PaneEvent.SelectAll) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_folder)) },
                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                enabled = state.writable,
                onClick = { pick(PaneEvent.New(folder = true)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_file)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                enabled = state.writable,
                onClick = { pick(PaneEvent.New(folder = false)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_bookmark_folder)) },
                leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                onClick = { pick(PaneEvent.BookmarkFolder) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_folder_properties)) },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = { pick(PaneEvent.FolderProperties) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_settings)) },
                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                onClick = { pick(PaneEvent.Settings) },
            )
        }
    }
}

@Composable
private fun FolderActions(
    state: BrowserUiState,
    expanded: Boolean,
    dualPane: Boolean,
    onSwitchLocation: (() -> Unit)?,
    onEvent: (PaneEvent) -> Unit,
) {
    IconButton(onClick = { onEvent(PaneEvent.Search) }) {
        Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.browser_search))
    }
    if (expanded) {
        IconButton(onClick = { onEvent(PaneEvent.New(folder = true)) }, enabled = state.writable) {
            Icon(Icons.Outlined.CreateNewFolder, contentDescription = stringResource(R.string.browser_new_folder))
        }
    }
    ViewModeMenu(
        viewMode = state.settings.viewMode,
        listSize = state.settings.listSize,
        gridSize = state.settings.gridSize,
        onSetViewMode = { onEvent(PaneEvent.SetViewMode(it)) },
        onSetListSize = { onEvent(PaneEvent.SetListSize(it)) },
        onSetGridSize = { onEvent(PaneEvent.SetGridSize(it)) },
        allowDualList = !dualPane,
    )
    SortOrderButton(state.settings.sort, onChange = { onEvent(PaneEvent.SetSort(it)) })
    var more by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { more = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
        }
        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
            fun pick(event: PaneEvent) {
                more = false
                onEvent(event)
            }
            if (onSwitchLocation != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_switch_storage)) },
                    leadingIcon = { Icon(Icons.Outlined.Storage, contentDescription = null) },
                    onClick = {
                        more = false
                        onSwitchLocation()
                    },
                )
            }
            GoHomeItem(enabled = state.path != StorageAccess.internalRoot) { pick(PaneEvent.GoToStorage) }
            CheckboxItem(
                text = stringResource(R.string.browser_show_hidden),
                checked = state.settings.showHidden,
                leadingIcon = { Icon(Icons.Outlined.Visibility, contentDescription = null) },
                onClick = { pick(PaneEvent.SetShowHidden(!state.settings.showHidden)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_select_all)) },
                leadingIcon = { Icon(Icons.Outlined.SelectAll, contentDescription = null) },
                enabled = state.items.isNotEmpty(),
                onClick = { pick(PaneEvent.SelectAll) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_folder)) },
                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                enabled = state.writable,
                onClick = { pick(PaneEvent.New(folder = true)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_file)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                enabled = state.writable,
                onClick = { pick(PaneEvent.New(folder = false)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_bookmark_folder)) },
                leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                onClick = { pick(PaneEvent.BookmarkFolder) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_folder_properties)) },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = { pick(PaneEvent.FolderProperties) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_settings)) },
                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                onClick = { pick(PaneEvent.Settings) },
            )
        }
    }
}

@Composable
internal fun ViewModeMenu(
    viewMode: ViewMode,
    listSize: Int,
    gridSize: Int,
    onSetViewMode: (ViewMode) -> Unit,
    onSetListSize: (Int) -> Unit,
    onSetGridSize: (Int) -> Unit,
    compact: Boolean = false,
    allowDualList: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    val effectiveMode = if (!allowDualList && viewMode == ViewMode.DUAL_LIST) ViewMode.LIST else viewMode
    val icon = when (effectiveMode) {
        ViewMode.LIST -> Icons.AutoMirrored.Outlined.ViewList
        ViewMode.DUAL_LIST -> Icons.Outlined.ViewColumn
        ViewMode.GRID -> Icons.Outlined.GridView
    }
    Box {
        IconButton(onClick = { open = true }, modifier = if (compact) Modifier.size(36.dp) else Modifier) {
            Icon(icon, contentDescription = stringResource(R.string.browser_view))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            CheckedItem(stringResource(R.string.browser_view_list), effectiveMode == ViewMode.LIST) {
                onSetViewMode(ViewMode.LIST)
            }
            if (allowDualList) {
                CheckedItem(stringResource(R.string.browser_view_dual_list), effectiveMode == ViewMode.DUAL_LIST) {
                    onSetViewMode(ViewMode.DUAL_LIST)
                }
            }
            CheckedItem(stringResource(R.string.browser_view_grid), effectiveMode == ViewMode.GRID) {
                onSetViewMode(ViewMode.GRID)
            }
            HorizontalDivider()
            if (effectiveMode == ViewMode.GRID) {
                val effectiveGrid = if (allowDualList) gridSize else gridSize.coerceIn(0, 2)
                val sizes = buildList {
                    add(0 to R.string.browser_size_extra_small)
                    add(1 to R.string.browser_size_small)
                    add(2 to R.string.browser_size_medium)
                    if (allowDualList) add(3 to R.string.browser_size_large)
                }
                sizes.forEach { (size, label) ->
                    CheckedItem(stringResource(label), effectiveGrid == size) {
                        onSetGridSize(size)
                    }
                }
            } else {
                val effectiveList = if (allowDualList) listSize else listSize.coerceIn(0, 2)
                val sizes = buildList {
                    add(0 to R.string.browser_size_compact)
                    add(1 to R.string.browser_size_normal)
                    add(2 to R.string.browser_size_large)
                    if (allowDualList) add(3 to R.string.browser_size_extra_large)
                }
                sizes.forEach { (size, label) ->
                    CheckedItem(stringResource(label), effectiveList == size) {
                        onSetListSize(size)
                    }
                }
            }
        }
    }
}

// One sort button shared by phone, App Storage and servers.
@Composable
internal fun SortOrderButton(sort: SortOrder, onChange: (SortOrder) -> Unit, compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = if (compact) Modifier.size(36.dp) else Modifier) {
            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.browser_sort))
        }
        SortOrderDropdown(expanded = open, sort = sort, onDismiss = { open = false }, onChange = onChange)
    }
}

@Composable
internal fun SortOrderDropdown(expanded: Boolean, sort: SortOrder, onDismiss: () -> Unit, onChange: (SortOrder) -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MenuLabel(stringResource(R.string.browser_sort_files_by))
        val fields = listOf(
            SortField.NAME to R.string.browser_sort_name,
            SortField.SIZE to R.string.browser_sort_size,
            SortField.DATE to R.string.browser_sort_date,
            SortField.TYPE to R.string.browser_sort_type,
        )
        fields.forEach { (field, label) ->
            CheckedItem(stringResource(label), sort.field == field) { onChange(sort.copy(field = field)) }
        }
        CheckedItem(stringResource(R.string.browser_sort_ascending), !sort.descending) { onChange(sort.copy(descending = false)) }
        CheckedItem(stringResource(R.string.browser_sort_descending), sort.descending) { onChange(sort.copy(descending = true)) }
        HorizontalDivider()
        CheckboxItem(
            text = stringResource(R.string.browser_sort_folders_first),
            checked = sort.foldersFirst,
            onClick = { onChange(sort.copy(foldersFirst = !sort.foldersFirst)) },
        )
        // Folders get their own order only when they are listed apart from files.
        if (sort.foldersFirst) {
            HorizontalDivider()
            MenuLabel(stringResource(R.string.browser_sort_folders_by))
            CheckedItem(stringResource(R.string.browser_sort_same_as_files), sort.folderField == null) { onChange(sort.copy(folderField = null)) }
            listOf(
                SortField.NAME to R.string.browser_sort_name,
                SortField.DATE to R.string.browser_sort_date,
                SortField.SIZE to R.string.browser_sort_size,
                SortField.ITEMS to R.string.browser_sort_item_count,
            ).forEach { (field, label) ->
                CheckedItem(stringResource(label), sort.folderField == field) { onChange(sort.copy(folderField = field)) }
            }
            if (sort.folderField != null) {
                CheckedItem(stringResource(R.string.browser_sort_ascending), !sort.folderDescending) { onChange(sort.copy(folderDescending = false)) }
                CheckedItem(stringResource(R.string.browser_sort_descending), sort.folderDescending) { onChange(sort.copy(folderDescending = true)) }
            }
        }
    }
}

@Composable
private fun MenuLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}

// Goes to the top of internal storage, from any kind of folder.
@Composable
internal fun GoHomeItem(enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.browser_go_home)) },
        leadingIcon = { Icon(Icons.Outlined.Home, contentDescription = null) },
        enabled = enabled,
        onClick = onClick,
    )
}

// A radio option; TalkBack reads it as a radio button.
@Composable
private fun CheckedItem(text: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        modifier = Modifier.semantics {
            selected = checked
            role = Role.RadioButton
        },
        text = { Text(text) },
        leadingIcon = {
            // An empty slot of the same size keeps the labels lined up.
            if (checked) Icon(Icons.Filled.Check, contentDescription = null) else Spacer(Modifier.padding(12.dp))
        },
        onClick = onClick,
    )
}

// A checkbox row; the whole row carries the state for TalkBack.
@Composable
private fun CheckboxItem(
    text: String,
    checked: Boolean,
    onClick: () -> Unit,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    DropdownMenuItem(
        modifier = Modifier.semantics {
            toggleableState = ToggleableState(checked)
            role = Role.Checkbox
        },
        text = { Text(text) },
        leadingIcon = leadingIcon,
        trailingIcon = { Checkbox(checked = checked, onCheckedChange = null) },
        onClick = onClick,
    )
}

@Composable
private fun SelectionTopBar(
    state: BrowserUiState,
    wide: Boolean,
    dualPane: Boolean,
    directDualPane: Boolean,
    colors: androidx.compose.material3.TopAppBarColors,
    insets: WindowInsets,
    onEvent: (PaneEvent) -> Unit,
) {
    val count = state.selection.size
    TopAppBar(
        colors = colors,
        windowInsets = insets,
        title = { Text(pluralStringResource(R.plurals.browser_selected_count, count, count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = { onEvent(PaneEvent.ClearSelection) }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
            }
        },
        actions = {
            IconButton(onClick = { onEvent(PaneEvent.SelectAll) }) {
                Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
            }
            IconButton(onClick = { onEvent(PaneEvent.InvertSelection) }) {
                Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_invert_selection))
            }
            if (wide) SelectionActions(state, dualPane, directDualPane, compactPane = false, onEvent = onEvent)
        },
    )
}

// Selection buttons: top bar on wide panes, else the bottom bar.
@Composable
private fun SelectionActions(
    state: BrowserUiState,
    dualPane: Boolean,
    directDualPane: Boolean,
    compactPane: Boolean,
    onEvent: (PaneEvent) -> Unit,
) {
    val selected = state.selectedItems
    val actions = remember(selected, state.busy, state.writable, state.engineAvailable, dualPane, directDualPane, state.viaShizuku) {
        availableActions(selected, state.busy, state.writable, state.engineAvailable, dualPane, directDualPane, state.viaShizuku)
    }
    val paths = remember(selected) { selected.map { it.path } }
    val buttonModifier = if (compactPane) Modifier.size(36.dp) else Modifier
    val barActions = if (compactPane) listOf(ItemAction.COPY, ItemAction.CUT, ItemAction.DELETE) else primaryActions
    barActions.forEach { action ->
        val a = actions.firstOrNull { it.action == action } ?: return@forEach
        IconButton(onClick = { onEvent(PaneEvent.Act(action, paths)) }, enabled = a.enabled, modifier = buttonModifier) {
            Icon(actionIcon(action, directDualPane), contentDescription = stringResource(actionLabel(action, directDualPane)))
        }
    }
    var more by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { more = true }, modifier = buttonModifier) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
        }
        ActionMenu(
            expanded = more,
            actions = actions.filterNot { it.action in barActions },
            directDualPane = directDualPane,
            onDismiss = { more = false },
            onAction = {
                more = false
                onEvent(PaneEvent.Act(it, paths))
            },
        )
    }
}

@Composable
internal fun SelectionBottomBar(
    state: BrowserUiState,
    dualPane: Boolean,
    directDualPane: Boolean,
    compactPane: Boolean,
    insets: WindowInsets,
    onEvent: (PaneEvent) -> Unit,
) {
    if (compactPane) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SelectionActions(state, dualPane, directDualPane, compactPane = true, onEvent = onEvent)
            }
        }
        return
    }
    BottomAppBar(windowInsets = insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            SelectionActions(state, dualPane, directDualPane, compactPane = false, onEvent = onEvent)
        }
    }
}

// Native compression names its archive as the current item; the title has it.
private fun compressTarget(op: OperationState): String? =
    (op.operation as? FileOperation.Compress)?.let { java.io.File(it.zipPath).name }

// A slim bar with the running operation's progress and a way to stop it.
@Composable
internal fun OperationStrip(op: OperationState, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val title = remember(op.operation) { FileOperationService.title(context, op) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        Column {
            val f = op.fraction
            if (f == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp))
            } else {
                LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(4.dp))
            }
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(title, op.currentName?.takeUnless { it == compressTarget(op) }).joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCancel) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_cancel_operation))
                }
            }
        }
    }
}

// The bottom area: the operation strip, then the selection bar on narrow panes.
@Composable
internal fun PaneBottom(
    state: BrowserUiState,
    wide: Boolean,
    dualPane: Boolean,
    insets: WindowInsets,
    onEvent: (PaneEvent) -> Unit,
    directDualPane: Boolean = false,
    compactPane: Boolean = false,
) {
    val bar = state.selecting && !wide
    Column {
        state.activeOperation?.let { op ->
            OperationStrip(
                op,
                onCancel = { onEvent(PaneEvent.CancelOperation(op.id)) },
                // Without a bar below it the strip itself sits on the system bar's edge.
                modifier = if (bar) Modifier else Modifier.windowInsetsPadding(insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
            )
        }
        if (bar) SelectionBottomBar(state, dualPane, directDualPane, compactPane, insets, onEvent)
    }
}

@Composable
internal fun PaneFab(state: BrowserUiState, onEvent: (PaneEvent) -> Unit, compactPane: Boolean = false) {
    // Buttons stay while loading, so quick hops don't blink them.
    if (state.selecting || state.content is FolderContent.Failed) return
    val clip = state.clip
    if (clip != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallFloatingActionButton(onClick = { onEvent(PaneEvent.ClearClipboard) }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_clear_clipboard))
            }
            val n = clip.count
            val label = if (clip.mode == ClipMode.CUT) {
                pluralStringResource(R.plurals.browser_paste_move, n, n)
            } else {
                pluralStringResource(R.plurals.browser_paste_copy, n, n)
            }
            ExtendedFloatingActionButton(
                onClick = { onEvent(PaneEvent.Paste) },
                icon = { Icon(Icons.Outlined.ContentPaste, contentDescription = null) },
                text = { Text(label) },
                // Animated text isn't read out, so the button carries a label.
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
        return
    }
    if (state.readOnly != null) return
    var open by remember { mutableStateOf(false) }
    Box {
        if (compactPane) {
            SmallFloatingActionButton(onClick = { open = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.browser_new))
            }
        } else {
            FloatingActionButton(onClick = { open = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.browser_new))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_folder)) },
                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                onClick = {
                    open = false
                    onEvent(PaneEvent.New(folder = true))
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_file)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                onClick = {
                    open = false
                    onEvent(PaneEvent.New(folder = false))
                },
            )
        }
    }
}

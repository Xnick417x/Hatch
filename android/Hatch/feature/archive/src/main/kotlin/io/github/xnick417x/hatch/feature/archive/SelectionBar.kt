package io.github.xnick417x.hatch.feature.archive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.ArchiveEntry

@Composable
internal fun SelectionTopBar(state: ArchiveUiState, actions: ArchiveActions, wide: Boolean) {
    val count = state.selection.size
    TopAppBar(
        title = { Text(pluralStringResource(R.plurals.archive_selected_count, count, count)) },
        navigationIcon = {
            IconButton(onClick = actions.clearSelection) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.archive_close_selection))
            }
        },
        actions = {
            IconButton(onClick = actions.selectAll) {
                Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.archive_select_all))
            }
            IconButton(onClick = actions.invertSelection) {
                Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.archive_invert_selection))
            }
            if (wide) SelectionActions(state, actions)
        },
    )
}

// The file list's selection buttons on narrow screens, above the Extract buttons.
@Composable
internal fun SelectionBottomBar(state: ArchiveUiState, actions: ArchiveActions, wide: Boolean) {
    Column {
        if (!wide) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) { SelectionActions(state, actions) }
            }
        }
        LayerBar(
            onExtractHere = { actions.extractHere(state.selection) },
            onExtractTo = { actions.extractEntries(state.selection) },
            enabled = state.extractingEntry == null,
        )
    }
}

@Composable
private fun SelectionActions(state: ArchiveUiState, actions: ArchiveActions) {
    val picked = state.selection
    val file = picked.singleOrNull()?.takeIf { !it.dir }
    val idle = state.extractingEntry == null
    var menu by remember { mutableStateOf(false) }
    var properties by remember { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    if (properties.isNotEmpty()) {
        EntriesPropertiesDialog(properties, state.info?.shownName ?: state.title, onDismiss = { properties = emptyList() })
    }
    IconButton(onClick = { actions.copy(picked) }) {
        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.archive_copy))
    }
    // Nothing can be moved out of an archive, and only a ZIP's contents can be changed.
    IconButton(onClick = {}, enabled = false) {
        Icon(Icons.Outlined.ContentCut, contentDescription = stringResource(R.string.archive_cut))
    }
    IconButton(onClick = { actions.delete(picked) }, enabled = state.canEdit && idle) {
        Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.archive_delete))
    }
    IconButton(onClick = { actions.share(picked) }, enabled = idle && picked.any { !it.dir }) {
        Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.archive_share))
    }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.archive_more))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (file != null) {
                val isApk = file.name.endsWith(".apk", ignoreCase = true)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.archive_entry_view_text)) },
                    leadingIcon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
                    enabled = idle,
                    onClick = {
                        menu = false
                        actions.openEntryAsText(file)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(if (isApk) R.string.archive_entry_install else R.string.archive_entry_open_with)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                    enabled = idle,
                    onClick = {
                        menu = false
                        actions.openEntry(file)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.archive_properties)) },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = {
                    menu = false
                    properties = picked
                },
            )
        }
    }
}

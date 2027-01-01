package io.github.xnick417x.hatch.feature.archive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.files.mimeTypeOf
import io.github.xnick417x.hatch.files.outermost
import io.github.xnick417x.hatch.ui.components.rememberFormats
import java.text.NumberFormat

// What the archive says about the items picked; several show their totals.
@Composable
internal fun EntriesPropertiesDialog(entries: List<ArchiveEntry>, archiveName: String, onDismiss: () -> Unit) {
    val only = entries.singleOrNull()
    if (only != null) {
        EntryPropertiesDialog(only, archiveName, onDismiss)
        return
    }
    val items = outermost(entries)
    val files = items.sumOf { it.files }.toPluralCount()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.archive_selected_count, entries.size, entries.size)) },
        text = {
            Column {
                PropertyRow(stringResource(R.string.archive_props_location), archiveName)
                PropertyRow(stringResource(R.string.archive_props_size), sizeText(items.sumOf { it.size }))
                PropertyRow(
                    stringResource(R.string.archive_props_contains),
                    pluralStringResource(R.plurals.archive_props_files, files, files),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.archive_close)) } },
    )
}

@Composable
private fun sizeText(bytes: Long): String {
    val size = rememberFormats().size(bytes)
    if (bytes <= 1024) return size
    return "$size (${stringResource(R.string.archive_props_exact_bytes, NumberFormat.getIntegerInstance().format(bytes))})"
}

// What the archive says about one file or folder in it.
@Composable
internal fun EntryPropertiesDialog(entry: ArchiveEntry, archiveName: String, onDismiss: () -> Unit) {
    val formats = rememberFormats()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_properties)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PropertyRow(stringResource(R.string.archive_props_name), entry.name)
                PropertyRow(
                    stringResource(R.string.archive_props_type),
                    when {
                        entry.link -> stringResource(R.string.archive_link)
                        entry.dir -> stringResource(R.string.archive_props_folder)
                        else -> Archives.formatOf(entry.name) ?: mimeTypeOf(entry.name)
                    },
                )
                PropertyRow(
                    stringResource(R.string.archive_props_location),
                    "$archiveName/${entry.path}",
                )
                PropertyRow(stringResource(R.string.archive_props_size), sizeText(entry.size))
                if (entry.dir) {
                    val files = entry.files.toPluralCount()
                    PropertyRow(
                        stringResource(R.string.archive_props_contains),
                        pluralStringResource(R.plurals.archive_props_files, files, files),
                    )
                }
                val modified = entry.mtime?.let { formats.dateTime(it * 1000) }.orEmpty()
                if (modified.isNotEmpty()) PropertyRow(stringResource(R.string.archive_props_modified), modified)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.archive_close)) } },
    )
}

// What an archive inside this one holds, read without extracting it.
@Composable
internal fun InsideDialog(state: InsideState, onDismiss: () -> Unit) {
    val formats = rememberFormats()
    val found = state.found
    val problem = state.error ?: found?.skipped
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(state.name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis) },
        text = {
            when {
                problem != null -> Column {
                    Text(stringResource(R.string.archive_inside_failed))
                    if (problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
                found == null -> CircularProgressIndicator()
                found.items.isEmpty() -> Text(stringResource(R.string.archive_inside_empty))
                else -> LazyColumn {
                    items(found.items) { item ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text(item.path, style = MaterialTheme.typography.bodyMedium)
                            if (!item.dir) {
                                Text(
                                    formats.size(item.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.archive_close)) } },
    )
}

@Composable
private fun PropertyRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge) }
    }
}

package io.github.xnick417x.hatch.feature.browser

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldLabelPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.files.ArchiveEncryption
import io.github.xnick417x.hatch.files.ArchiveFormat
import io.github.xnick417x.hatch.files.CompressionLevel
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.NameProblem
import io.github.xnick417x.hatch.files.PackResume
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FolderPickerDialog
import io.github.xnick417x.hatch.ui.components.LoadingPane
import io.github.xnick417x.hatch.ui.components.NameDialog
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.rememberFormats
import kotlinx.coroutines.launch

// The name checks each dialog needs, answered by the ViewModel.
internal class NameChecks(
    val newItem: (String) -> NameProblem?,
    val rename: (FileItem, String) -> NameProblem?,
    val compress: (String, ArchiveFormat) -> NameProblem?,
)

// Every pane dialog; properties sit beside the list when wide.
@Composable
internal fun PaneDialogs(
    state: BrowserUiState,
    properties: PropertiesState?,
    propertiesInPanel: Boolean,
    checks: NameChecks,
    onEvent: (PaneEvent) -> Unit,
) {
    val res = LocalContext.current.resources
    val dismiss = { onEvent(PaneEvent.DismissDialog) }
    val cancel = stringResource(R.string.browser_cancel)
    val label = stringResource(R.string.browser_name_label)
    when (val d = state.dialog) {
        null -> Unit
        is BrowserDialog.NewItem -> NameDialog(
            title = stringResource(if (d.folder) R.string.browser_new_folder else R.string.browser_new_file),
            initial = d.suggested,
            confirm = stringResource(R.string.browser_create),
            onConfirm = { onEvent(PaneEvent.Create(it, d.folder)) },
            onDismiss = dismiss,
            validate = { name -> checks.newItem(name)?.let { nameProblemText(res, it) } },
            label = label,
            dismiss = cancel,
            selectExtension = d.folder,
        )
        is BrowserDialog.Rename -> NameDialog(
            title = stringResource(R.string.browser_rename),
            initial = d.suggested,
            confirm = stringResource(R.string.browser_rename),
            onConfirm = { onEvent(PaneEvent.Rename(d.item, it)) },
            onDismiss = dismiss,
            validate = { name -> checks.rename(d.item, name)?.let { nameProblemText(res, it) } },
            label = label,
            dismiss = cancel,
            selectExtension = d.item.isDirectory,
        )
        is BrowserDialog.ConfirmRenameOverwrite -> OverwriteDialog(
            title = stringResource(R.string.browser_name_exists),
            body = stringResource(R.string.browser_compress_overwrite_body_one, d.name),
            onOverwrite = { onEvent(PaneEvent.Rename(d.item, d.name, overwrite = true)) },
            onRename = { onEvent(PaneEvent.EditRename(d.item, d.name)) },
            onDismiss = dismiss,
        )
        is BrowserDialog.Compress -> CompressDialog(
            dialog = d,
            defaultDeleteSource = state.settings.deleteSourceAfterCompress,
            defaultRemoveSources = state.settings.deleteSourceDuringCompress,
            defaultSeparateArchives = state.settings.createSeparateArchives,
            validate = { name, format -> checks.compress(name, format)?.let { nameProblemText(res, it) } },
            onRemember = { after, during, separate -> onEvent(PaneEvent.RememberCompress(after, during, separate)) },
            onConfirm = { name, format, level, password, encryption, deleteSource, separateArchives, splitBytes, removeSources, solid ->
                onEvent(PaneEvent.Compress(d.sources, name, format, level, password, encryption, deleteSource, separateArchives, splitBytes = splitBytes, removeSources = removeSources, solid = solid))
            },
            onDismiss = dismiss,
        )
        is BrowserDialog.StoppedZip -> StoppedZipDialog(d.zipPath, { onEvent(PaneEvent.ResumeZip(d.zipPath, it)) }, dismiss)
        is BrowserDialog.ConfirmCompressOverwrite -> CompressOverwriteDialog(
            dialog = d,
            onOverwrite = {
                onEvent(
                    PaneEvent.Compress(
                        sources = d.sources,
                        name = d.name,
                        format = d.format,
                        level = d.level,
                        password = d.password,
                        encryption = d.encryption,
                        deleteSource = d.deleteSource,
                        separateArchives = d.separateArchives,
                        overwrite = true,
                        splitBytes = d.splitBytes,
                        solid = d.solid,
                    ),
                )
            },
            onRename = { onEvent(PaneEvent.RenameCompress(d)) },
            onDismiss = dismiss,
        )
        is BrowserDialog.PickExtractDestination -> FolderPickerDialog(
            title = stringResource(R.string.browser_extract_to_title),
            startPath = d.start,
            confirmLabel = stringResource(R.string.browser_extract_to_confirm),
            onPick = { onEvent(PaneEvent.ExtractTo(d.archives, it)) },
            onDismiss = dismiss,
            disallowed = emptySet(),
            showHidden = state.settings.showHidden,
        )
        is BrowserDialog.Delete -> DeleteDialog(
            d = d,
            onConfirm = { permanent -> onEvent(PaneEvent.ConfirmDelete(permanent)) },
            onDismiss = dismiss,
        )
        is BrowserDialog.PickDestination -> FolderPickerDialog(
            title = stringResource(if (d.move) R.string.browser_move_to else R.string.browser_copy_to),
            startPath = d.start,
            confirmLabel = stringResource(if (d.move) R.string.browser_move_here else R.string.browser_copy_here),
            onPick = { onEvent(PaneEvent.Transfer(d.sources, it, d.move)) },
            onPickDestination = { dest ->
                when (dest) {
                    is StorageDestination.Local -> onEvent(PaneEvent.Transfer(d.sources, dest.path, d.move))
                    is StorageDestination.AppStorage -> onEvent(
                        PaneEvent.TransferToAppStorage(d.sources, dest.treeUri, dest.documentId, dest.label, d.move),
                    )
                    is StorageDestination.Network -> onEvent(
                        PaneEvent.TransferToNetwork(d.sources, dest.serverId, dest.path, dest.label, d.move),
                    )
                }
            },
            onDismiss = dismiss,
            disallowed = d.disallowed,
            showHidden = state.settings.showHidden,
        )
        is BrowserDialog.Properties -> if (!propertiesInPanel && properties != null) {
            ModalBottomSheet(onDismissRequest = dismiss) {
                PropertiesContent(properties, onHash = { onEvent(PaneEvent.Hash) }, modifier = Modifier.padding(bottom = 16.dp))
            }
        }
        is BrowserDialog.ErrorDetails -> AlertDialog(
            onDismissRequest = dismiss,
            icon = { Icon(Icons.Outlined.ErrorOutline, contentDescription = null) },
            title = { Text(stringResource(R.string.browser_details_title)) },
            text = {
                SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        d.errors.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.browser_close)) } },
        )
    }
}

@Composable
private fun CompressDialog(
    dialog: BrowserDialog.Compress,
    defaultDeleteSource: Boolean,
    defaultRemoveSources: Boolean,
    defaultSeparateArchives: Boolean,
    validate: (String, ArchiveFormat) -> String?,
    onRemember: (after: Boolean, during: Boolean, separate: Boolean) -> Unit,
    onConfirm: (
        name: String,
        format: ArchiveFormat,
        level: Int,
        password: String?,
        encryption: ArchiveEncryption,
        deleteSource: Boolean,
        separateArchives: Boolean,
        splitBytes: Long?,
        removeSources: Boolean,
        solid: Boolean,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val canSeparate = dialog.sources.size > 1
    // The tick stays as Settings has it; one item can't be split into several archives.
    var separateTick by remember(dialog) { mutableStateOf(dialog.initialSeparateArchives ?: defaultSeparateArchives) }
    val separateArchives = separateTick && canSeparate
    var deleteSource by remember(dialog) { mutableStateOf(dialog.initialDeleteSource ?: defaultDeleteSource) }
    var removeSources by remember(dialog) { mutableStateOf(defaultRemoveSources && !deleteSource) }
    var solid by remember(dialog) { mutableStateOf(dialog.initialSolid) }
    var split by remember(dialog) { mutableStateOf(SplitSize.from(dialog.initialSplitBytes)) }
    var customSplitMb by remember(dialog) { mutableStateOf(dialog.initialSplitBytes?.takeIf { split == SplitSize.CUSTOM }?.let { (it / MB).toString() }.orEmpty()) }
    var splitExpanded by remember { mutableStateOf(false) }
    val allowSingleFileFormats = dialog.singleRegularFile || (separateArchives && dialog.allRegularFiles)
    val formats = remember(allowSingleFileFormats) { ArchiveFormat.availableFor(allowSingleFileFormats) }
    var format by remember(dialog) { mutableStateOf(dialog.initialFormat) }
    val activeFormat = if (format in formats) format else ArchiveFormat.ZIP
    var name by remember(dialog) { mutableStateOf(dialog.suggested) }
    var level by remember(dialog) {
        val initial = dialog.initialLevel?.let { lvl -> CompressionLevel.entries.firstOrNull { it.level == lvl } }
        mutableStateOf(initial ?: if (activeFormat.supportsLevel) CompressionLevel.NORMAL else CompressionLevel.STORE)
    }
    var encryption by remember(dialog) { mutableStateOf(dialog.initialEncryption) }
    var password by remember(dialog) { mutableStateOf(dialog.initialPassword) }
    var showPassword by remember { mutableStateOf(false) }
    var formatExpanded by remember { mutableStateOf(false) }
    var levelExpanded by remember { mutableStateOf(false) }
    var encExpanded by remember { mutableStateOf(false) }
    val error = if (separateArchives) null else validate(name, activeFormat)
    val customBytes = customSplitMb.toLongOrNull()?.takeIf { it > 0 }?.let { it * MB }
    val splitBytes = if (split == SplitSize.CUSTOM) customBytes else split.bytes
    val splitError = if (split == SplitSize.CUSTOM && customBytes == null) stringResource(R.string.browser_compress_split_custom_error) else null
    val levels = if (activeFormat.supportsLevel) CompressionLevel.entries else listOf(CompressionLevel.STORE)
    val activeLevel = if (level in levels) level else levels.first()
    val encryptions = remember(activeFormat) { ArchiveEncryption.forFormat(activeFormat) }
    val activeEncryption = if (encryption in encryptions) encryption else encryptions.firstOrNull() ?: ArchiveEncryption.AES_256
    // Formats without encryption keep the field, greyed out.
    val canEncrypt = activeFormat.supportsPassword && encryptions.isNotEmpty()
    // Plain ZIPs only, of any items in one folder.
    val canRemove = activeFormat == ArchiveFormat.ZIP && password.isEmpty() && split == SplitSize.NONE

    AlertDialog(
        onDismissRequest = onDismiss,
        // Wider than a plain dialog, so the side-by-side boxes fit their text.
        modifier = Modifier.padding(horizontal = 16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.browser_compress_title)) },
        text = {
            Column(
                // Reports 12 dp less height, so the buttons sit closer to the last tick.
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, (placeable.height - FOOTER_TRIM.roundToPx()).coerceAtLeast(0)) { placeable.place(0, 0) }
                    }
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (separateArchives) {
                    Text(
                        text = stringResource(R.string.browser_compress_separate_hint, dialog.sources.size, activeFormat.extension),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.browser_name_label)) },
                        singleLine = true,
                        isError = error != null,
                        supportingText = error?.let { msg -> { Text(msg) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                // Format and split, then level and encryption, side by side.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ExposedDropdownMenuBox(
                        expanded = formatExpanded,
                        onExpandedChange = { formatExpanded = it },
                        modifier = Modifier.weight(1f),
                    ) {
                        OutlinedTextField(
                            state = rememberTextFieldState(),
                            readOnly = true,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            label = { Text(stringResource(R.string.browser_compress_format), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            labelPosition = TextFieldLabelPosition.Attached(alwaysMinimize = true),
                            placeholder = { BoxValue(activeFormat.label, true) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = formatExpanded) },
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = formatExpanded,
                            onDismissRequest = { formatExpanded = false },
                            matchAnchorWidth = false,
                        ) {
                            formats.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text("${option.label} (${option.extension})") },
                                    onClick = {
                                        val previous = activeFormat
                                        format = option
                                        name = archiveNameForFormat(name, previous, option, dialog.singleSourceName)
                                        if (!option.supportsLevel) level = CompressionLevel.STORE
                                        else if (level == CompressionLevel.STORE) level = CompressionLevel.NORMAL
                                        val encs = ArchiveEncryption.forFormat(option)
                                        if (encryption !in encs && encs.isNotEmpty()) encryption = encs.first()
                                        formatExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    ExposedDropdownMenuBox(
                        expanded = splitExpanded,
                        onExpandedChange = { splitExpanded = it },
                        modifier = Modifier.weight(1f),
                    ) {
                        OutlinedTextField(
                            state = rememberTextFieldState(),
                            readOnly = true,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            label = { Text(stringResource(R.string.browser_compress_split), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            labelPosition = TextFieldLabelPosition.Attached(alwaysMinimize = true),
                            placeholder = { BoxValue(stringResource(split.label), true) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = splitExpanded) },
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = splitExpanded,
                            onDismissRequest = { splitExpanded = false },
                            matchAnchorWidth = false,
                        ) {
                            SplitSize.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(option.label)) },
                                    onClick = {
                                        split = option
                                        splitExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ExposedDropdownMenuBox(
                        expanded = levelExpanded,
                        onExpandedChange = { if (levels.size > 1) levelExpanded = it },
                        modifier = Modifier.weight(1f),
                    ) {
                        OutlinedTextField(
                            state = rememberTextFieldState(),
                            readOnly = true,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            enabled = levels.size > 1,
                            label = { Text(stringResource(R.string.browser_compress_level), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            labelPosition = TextFieldLabelPosition.Attached(alwaysMinimize = true),
                            placeholder = { BoxValue(stringResource(compressionLevelLabel(activeLevel)), levels.size > 1) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = levelExpanded) },
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = levelExpanded,
                            onDismissRequest = { levelExpanded = false },
                            matchAnchorWidth = false,
                        ) {
                            levels.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(compressionLevelLabel(option))) },
                                    onClick = {
                                        level = option
                                        levelExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    ExposedDropdownMenuBox(
                        expanded = encExpanded,
                        onExpandedChange = { if (canEncrypt) encExpanded = it },
                        modifier = Modifier.weight(1f),
                    ) {
                        OutlinedTextField(
                            state = rememberTextFieldState(),
                            readOnly = true,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            enabled = canEncrypt,
                            label = { Text(stringResource(R.string.browser_compress_encryption), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            labelPosition = TextFieldLabelPosition.Attached(alwaysMinimize = true),
                            placeholder = { BoxValue(stringResource(if (canEncrypt) encryptionLabel(activeFormat, activeEncryption) else R.string.browser_enc_none), canEncrypt) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = encExpanded) },
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = encExpanded,
                            onDismissRequest = { encExpanded = false },
                            matchAnchorWidth = false,
                        ) {
                            encryptions.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(encryptionLabel(activeFormat, option))) },
                                    onClick = {
                                        encryption = option
                                        encExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                if (split == SplitSize.CUSTOM) {
                    OutlinedTextField(
                        value = customSplitMb,
                        onValueChange = { text -> customSplitMb = text.filter(Char::isDigit).take(7) },
                        label = { Text(stringResource(R.string.browser_compress_split_custom)) },
                        singleLine = true,
                        isError = splitError != null,
                        supportingText = splitError?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (activeFormat.supportsPassword && encryptions.isNotEmpty()) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.browser_compress_password)) },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = stringResource(
                                        if (showPassword) R.string.browser_compress_hide_password else R.string.browser_compress_show_password,
                                    ),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                // The ticks sit close together, each still easy to tap.
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 44.dp) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(enabled = canSeparate) {
                                separateTick = !separateTick
                                if (!separateTick && activeFormat.singleFileOnly) {
                                    val previous = activeFormat
                                    format = ArchiveFormat.ZIP
                                    name = archiveNameForFormat(name, previous, ArchiveFormat.ZIP, dialog.singleSourceName)
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = separateTick,
                                enabled = canSeparate,
                                onCheckedChange = { checked ->
                                    separateTick = checked
                                    if (!checked && activeFormat.singleFileOnly) {
                                        val previous = activeFormat
                                        format = ArchiveFormat.ZIP
                                        name = archiveNameForFormat(name, previous, ArchiveFormat.ZIP, dialog.singleSourceName)
                                    }
                                },
                            )
                            Text(
                                stringResource(R.string.browser_compress_separate_archives),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (canSeparate) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                            )
                        }
                        if (activeFormat == ArchiveFormat.RAR) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { solid = !solid },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = solid, onCheckedChange = { solid = it })
                                Text(
                                    stringResource(R.string.browser_compress_solid),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(enabled = canRemove) {
                                removeSources = !removeSources
                                if (removeSources) deleteSource = false
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = removeSources,
                                onCheckedChange = { removeSources = it; if (it) deleteSource = false },
                                enabled = canRemove,
                            )
                            Column {
                                Text(
                                    stringResource(R.string.browser_compress_delete_source_during),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (canRemove) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                )
                                if (!canRemove) {
                                    Text(
                                        stringResource(R.string.browser_compress_during_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                deleteSource = !deleteSource
                                if (deleteSource) removeSources = false
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = deleteSource, onCheckedChange = { deleteSource = it; if (it) removeSources = false })
                            Text(
                                stringResource(R.string.browser_compress_delete_source),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onRemember(deleteSource, removeSources, separateTick)
                    onConfirm(
                        name,
                        activeFormat,
                        activeLevel.level,
                        password.takeIf { activeFormat.supportsPassword && it.isNotEmpty() },
                        activeEncryption,
                        deleteSource,
                        separateArchives,
                        splitBytes,
                        removeSources && canRemove,
                        solid && activeFormat == ArchiveFormat.RAR,
                    )
                },
                enabled = error == null && splitError == null,
            ) {
                Text(stringResource(R.string.browser_compress_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) }
        },
    )
}

@Composable
private fun CompressOverwriteDialog(
    dialog: BrowserDialog.ConfirmCompressOverwrite,
    onOverwrite: () -> Unit,
    onRename: () -> Unit,
    onDismiss: () -> Unit,
) {
    val body = if (dialog.existingNames.size == 1) {
        stringResource(R.string.browser_compress_overwrite_body_one, dialog.existingNames.first())
    } else {
        stringResource(R.string.browser_compress_overwrite_body_many, dialog.existingNames.size)
    }
    OverwriteDialog(stringResource(R.string.browser_compress_overwrite_title), body, onOverwrite, onRename, onDismiss)
}

@Composable
private fun StoppedZipDialog(zipPath: String, onPick: (PackResume) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_stopped_zip_title)) },
        text = { Text(stringResource(R.string.browser_stopped_zip_body, nameOf(zipPath)), style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onPick(PackResume.CONTINUE) }) { Text(stringResource(R.string.browser_stopped_zip_continue)) }
                TextButton(onClick = { onPick(PackResume.RESTORE) }) { Text(stringResource(R.string.browser_stopped_zip_restore)) }
                TextButton(onClick = { onPick(PackResume.FINISH) }) { Text(stringResource(R.string.browser_stopped_zip_finish)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) }
            }
        },
    )
}

@Composable
private fun OverwriteDialog(
    title: String,
    body: String,
    onOverwrite: () -> Unit,
    onRename: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Warning, contentDescription = null) },
        title = { Text(title) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onRename) {
                    Text(stringResource(R.string.browser_rename))
                }
                TextButton(onClick = onOverwrite) {
                    Text(stringResource(R.string.browser_compress_overwrite_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_cancel))
            }
        },
    )
}

private val FOOTER_TRIM = 12.dp

// A box's value on one line, ending in an ellipsis when it doesn't fit.
@Composable
private fun BoxValue(text: String, enabled: Boolean) {
    Text(
        text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
    )
}

private fun encryptionLabel(format: ArchiveFormat, encryption: ArchiveEncryption): Int = when {
    format != ArchiveFormat.ZIP && encryption == ArchiveEncryption.AES_256 -> R.string.browser_enc_aes256_headers
    encryption == ArchiveEncryption.AES_256_DATA_ONLY -> R.string.browser_enc_aes256_data
    encryption == ArchiveEncryption.AES_128 -> R.string.browser_enc_aes128
    encryption == ArchiveEncryption.ZIP_CRYPTO -> R.string.browser_enc_zipcrypto
    else -> R.string.browser_enc_aes256
}

private fun compressionLevelLabel(level: CompressionLevel): Int = when (level) {
    CompressionLevel.STORE -> R.string.browser_level_store
    CompressionLevel.FASTEST -> R.string.browser_level_fastest
    CompressionLevel.FAST -> R.string.browser_level_fast
    CompressionLevel.NORMAL -> R.string.browser_level_normal
    CompressionLevel.MAXIMUM -> R.string.browser_level_maximum
    CompressionLevel.ULTRA -> R.string.browser_level_ultra
}

@Composable
private fun DeleteDialog(d: BrowserDialog.Delete, onConfirm: (permanent: Boolean) -> Unit, onDismiss: () -> Unit) {
    val formats = rememberFormats()
    val n = d.paths.size
    var skipTrash by remember(d) { mutableStateOf(false) }
    val permanent = !d.toTrash || skipTrash
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(if (d.halfExtracted.isEmpty() && !permanent) Icons.Outlined.Delete else Icons.Outlined.Warning, contentDescription = null) },
        title = {
            Text(
                if (!permanent) {
                    pluralStringResource(R.plurals.browser_trash_title, n, n)
                } else {
                    pluralStringResource(R.plurals.browser_delete_title, n, n)
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    when {
                        !permanent -> pluralStringResource(R.plurals.browser_trash_body, n, n)
                        d.toTrash -> stringResource(R.string.browser_delete_permanent_body)
                        d.counting || d.bytes == null -> stringResource(R.string.browser_delete_counting)
                        else -> stringResource(R.string.browser_delete_body, formats.size(d.bytes))
                    },
                )
                if (permanent && d.halfExtracted.isNotEmpty()) {
                    Text(
                        stringResource(R.string.browser_delete_half_extracted, d.halfExtracted.joinToString(", ")),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (d.toTrash) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { skipTrash = !skipTrash },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = skipTrash, onCheckedChange = { skipTrash = it })
                        Text(
                            stringResource(R.string.browser_delete_permanently_option),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!permanent) {
                TextButton(onClick = { onConfirm(false) }) { Text(stringResource(R.string.browser_trash_confirm)) }
            } else {
                Button(
                    onClick = { onConfirm(true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text(stringResource(R.string.browser_delete_confirm)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) } },
    )
}

// The Properties sheet for one local item, shown over another screen.
@Composable
fun LocalPropertiesSheet(path: String, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val controller = remember(path) { FilesGraph.get(app).let { PropertiesController(scope, it.files, it.volumes) } }
    DisposableEffect(controller) {
        controller.show(listOf(path))
        onDispose { controller.close() }
    }
    val state by controller.state.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        state?.let { PropertiesContent(it, onHash = controller::hash, modifier = Modifier.padding(bottom = 16.dp)) }
    }
}

// Properties of one or more items, in a sheet or side panel.
@Composable
internal fun PropertiesContent(
    state: PropertiesState,
    onHash: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val formats = rememberFormats()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun copy(text: String) {
        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(text, text))) }
    }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        val items = state.items
        val single = state.single
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            if (single != null) FileIcon(single.kind)
            Text(
                when {
                    single == null -> pluralStringResource(R.plurals.browser_props_count, state.paths.size, state.paths.size)
                    state.volume?.path == single.path -> state.volume.label
                    else -> single.name
                },
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f).padding(start = if (single != null) 16.dp else 0.dp),
            )
            if (onClose != null) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_props_close))
                }
            }
        }
        HorizontalDivider()
        if (items == null) {
            LoadingPane(Modifier.heightIn(min = 120.dp, max = 160.dp))
            return@Column
        }
        if (items.isEmpty()) {
            PropRow(stringResource(R.string.browser_props_name), stringResource(R.string.browser_props_missing))
            return@Column
        }
        val total = state.totalBytes
        val sizeText = when {
            total == null -> stringResource(R.string.browser_props_counting)
            state.counting -> "${formats.size(total)}, ${stringResource(R.string.browser_props_counting)}"
            single != null && !single.isDirectory && total > 1024L ->
                "${formats.size(total)} (${stringResource(R.string.browser_props_exact_bytes, java.text.NumberFormat.getIntegerInstance().format(total))})"
            else -> formats.size(total)
        }
        PropRow(stringResource(R.string.browser_props_size), sizeText)
        state.stats?.let { st ->
            val filesText = pluralStringResource(R.plurals.browser_props_files, st.files.toIntClamped(), st.files.toIntClamped())
            val foldersText = pluralStringResource(R.plurals.browser_props_folders, st.folders.toIntClamped(), st.folders.toIntClamped())
            PropRow(stringResource(R.string.browser_props_contains), stringResource(R.string.browser_props_contains_value, filesText, foldersText))
            if (st.unreadable > 0) {
                Text(
                    pluralStringResource(R.plurals.browser_props_unreadable, st.unreadable.toIntClamped(), st.unreadable.toIntClamped()),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (single != null) {
            PropRow(stringResource(R.string.browser_props_location), parentOf(single.path) ?: single.path) {
                IconButton(onClick = { copy(single.path) }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_path))
                }
            }
            PropRow(
                stringResource(R.string.browser_props_type),
                when {
                    single.isDirectory -> stringResource(R.string.browser_props_folder)
                    Archives.isVolume(single.name) -> stringResource(R.string.browser_props_type_split)
                    else -> Archives.formatOf(single.name) ?: single.mimeType
                },
            )
            PropRow(stringResource(R.string.browser_props_modified), formats.dateTime(single.lastModified))
            PropRow(
                stringResource(R.string.browser_props_access),
                stringResource(
                    when {
                        single.canRead && single.canWrite -> R.string.browser_props_read_write
                        single.canRead -> R.string.browser_props_read_only
                        else -> R.string.browser_props_no_access
                    },
                ),
            )
            PropRow(stringResource(R.string.browser_props_hidden), stringResource(if (single.isHidden) R.string.browser_yes else R.string.browser_no))
            if (single.isSymlink) PropRow(stringResource(R.string.browser_props_link), stringResource(R.string.browser_yes))
        }
        if (single != null && state.volume?.path == single.path) {
            state.volume.let { v ->
                val space = state.space
                PropRow(
                    stringResource(R.string.browser_props_storage),
                    if (space != null) "${v.label}\n${stringResource(R.string.browser_props_free, formats.size(space.free), formats.size(space.total))}" else v.label,
                )
            }
        }
        if (single != null && !single.isDirectory) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            when (val h = state.hash) {
                HashState.Idle -> OutlinedButton(onClick = onHash, enabled = single.canRead) {
                    Text(stringResource(R.string.browser_props_calculate))
                }
                is HashState.Running -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.browser_props_hashing, formats.percent(h.fraction)), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { h.fraction }, modifier = Modifier.fillMaxWidth())
                }
                is HashState.Done -> PropRow(stringResource(R.string.browser_props_sha256), h.hex, mono = true) {
                    IconButton(onClick = { copy(h.hex) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_hash))
                    }
                }
                is HashState.Failed -> Text(
                    h.message ?: stringResource(R.string.browser_msg_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun Long.toIntClamped(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

@Composable
private fun PropRow(label: String, value: String, mono: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer {
                Text(
                    value,
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = if (mono) FontFamily.Monospace else null,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

private const val MB = 1024L * 1024

// Split part sizes; 4 GB stays under FAT32's file limit.
private enum class SplitSize(val bytes: Long?, val label: Int) {
    NONE(null, R.string.browser_compress_split_none),
    MB_100(100 * MB, R.string.browser_compress_split_100mb),
    MB_700(700 * MB, R.string.browser_compress_split_700mb),
    GB_1(1024 * MB, R.string.browser_compress_split_1gb),
    GB_2(2048 * MB, R.string.browser_compress_split_2gb),
    GB_4(4095 * MB, R.string.browser_compress_split_4gb),
    CUSTOM(null, R.string.browser_compress_split_custom_option),
    ;

    companion object {
        fun from(bytes: Long?): SplitSize = when (bytes) {
            null -> NONE
            else -> entries.firstOrNull { it.bytes == bytes } ?: CUSTOM
        }
    }
}


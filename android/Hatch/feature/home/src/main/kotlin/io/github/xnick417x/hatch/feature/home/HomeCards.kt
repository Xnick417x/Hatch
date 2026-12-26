package io.github.xnick417x.hatch.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.errorText
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.Volume
import io.github.xnick417x.hatch.files.VolumeKind
import io.github.xnick417x.hatch.ui.components.Badge
import io.github.xnick417x.hatch.ui.components.DocumentThumbnail
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FileRow
import io.github.xnick417x.hatch.ui.components.FileThumbnail
import io.github.xnick417x.hatch.ui.components.QuickThumbnail
import io.github.xnick417x.hatch.ui.components.SectionHeader
import io.github.xnick417x.hatch.ui.components.SpaceBar
import io.github.xnick417x.hatch.ui.components.rememberFormats

// A titled card holding one section's rows.
@Composable
private fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        SectionHeader(title, modifier = Modifier.semantics { heading() }, action = action)
        Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) { content() }
    }
}

// A short empty message inside a section.
@Composable
private fun SectionEmpty(icon: ImageVector, title: String, body: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun EngineNotice(problem: String?, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(
                    stringResource(R.string.home_engine_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(start = 12.dp).semantics { heading() },
                )
            }
            Text(
                stringResource(R.string.home_engine_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (problem != null) {
                Text(
                    stringResource(R.string.home_engine_detail, problem),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun ActiveWorkCard(work: ActiveWork, onOpenTasks: () -> Unit, modifier: Modifier = Modifier) {
    val formats = rememberFormats()
    val current = work.current
    val (icon, title, subtitle) = when (current) {
        is WorkItem.Task -> Triple(current.kind.icon(), current.name, current.phaseText())
        is WorkItem.Operation -> Triple(current.type.icon(), current.title(), current.statusText())
    }
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardDefaults.shape)
                .clickable(onClickLabel = stringResource(R.string.home_active_open), onClick = onOpenTasks)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    val fraction = current.fraction
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.weight(1f))
                        Text(
                            formats.percent(fraction),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.weight(1f))
                    }
                }
                if (work.more > 0) {
                    Text(
                        pluralStringResource(R.plurals.home_active_more, work.more, work.more),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

private fun TaskKind.icon(): ImageVector = when (this) {
    TaskKind.EXTRACT -> Icons.Outlined.FolderZip
    TaskKind.TEST -> Icons.Outlined.Verified
    TaskKind.RESTORE -> Icons.Outlined.Restore
}

private fun OperationType.icon(): ImageVector = when (this) {
    OperationType.COPY -> Icons.Outlined.ContentCopy
    OperationType.MOVE -> Icons.AutoMirrored.Outlined.DriveFileMove
    OperationType.DELETE -> Icons.Outlined.DeleteForever
    OperationType.TRASH -> Icons.Outlined.Delete
    OperationType.RESTORE -> Icons.Outlined.RestoreFromTrash
    OperationType.EMPTY_TRASH -> Icons.Outlined.DeleteForever
    OperationType.COMPRESS -> Icons.Outlined.Archive
    OperationType.EXTRACT -> Icons.Outlined.Unarchive
}

@Composable
private fun WorkItem.Task.phaseText(): String = stringResource(
    when (phase) {
        TaskPhase.QUEUED -> R.string.home_task_queued
        TaskPhase.CHECKING -> R.string.home_task_checking
        TaskPhase.VERIFYING -> R.string.home_task_verifying
        TaskPhase.PAUSING -> R.string.home_task_pausing
        else -> when (kind) {
            TaskKind.EXTRACT -> R.string.home_task_extracting
            TaskKind.TEST -> R.string.home_task_testing
            TaskKind.RESTORE -> R.string.home_task_restoring
        }
    },
)

@Composable
private fun WorkItem.Operation.title(): String = when (type) {
    OperationType.COPY -> pluralStringResource(R.plurals.home_op_copy, count, count)
    OperationType.MOVE -> pluralStringResource(R.plurals.home_op_move, count, count)
    OperationType.DELETE -> pluralStringResource(R.plurals.home_op_delete, count, count)
    OperationType.TRASH -> pluralStringResource(R.plurals.home_op_trash, count, count)
    OperationType.RESTORE -> pluralStringResource(R.plurals.home_op_restore, count, count)
    OperationType.EMPTY_TRASH -> stringResource(R.string.home_op_empty_trash)
    OperationType.COMPRESS -> pluralStringResource(R.plurals.home_op_compress, count, count)
    OperationType.EXTRACT -> stringResource(R.string.home_task_extracting)
}

@Composable
private fun WorkItem.Operation.statusText(): String = when (status) {
    OperationStatus.QUEUED -> stringResource(R.string.home_op_queued)
    OperationStatus.WAITING -> stringResource(R.string.home_op_waiting)
    else -> currentName ?: stringResource(R.string.home_op_running)
}

@Composable
internal fun ContinueSection(state: HomeUiState, actions: HomeActions, modifier: Modifier = Modifier) {
    SectionCard(stringResource(R.string.home_section_continue), modifier) {
        state.continueTasks.forEachIndexed { i, task ->
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
            ResumableTaskItem(
                task = task,
                engineAvailable = state.engineAvailable,
                onContinue = { actions.continueTask(task.id) },
                onRestore = { actions.requestRestore(task.id) },
            )
        }
        if (state.continueTasks.isNotEmpty() && state.halfExtracted.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(horizontal = 12.dp))
        }
        val formats = rememberFormats()
        state.halfExtracted.forEach { found ->
            FileRow(
                title = found.name,
                subtitle = stringResource(R.string.home_half_extracted, found.output),
                selected = false,
                onClick = { actions.openArchive(found.path) },
                onLongClick = { actions.openArchive(found.path) },
                leading = { FileIcon(FileKind.ARCHIVE) },
                badge = if (found.totalSize > 0) {
                    { Badge(formats.shortSize(found.totalSize)) }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun ResumableTaskItem(
    task: ResumableTask,
    engineAvailable: Boolean,
    onContinue: () -> Unit,
    onRestore: () -> Unit,
) {
    val formats = rememberFormats()
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            FileIcon(FileKind.ARCHIVE)
            Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(task.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val problem = task.status == ResumeStatus.NO_SPACE || task.status == ResumeStatus.FAILED
                Text(
                    stringResource(
                        when (task.status) {
                            ResumeStatus.PAUSED -> R.string.home_continue_paused
                            ResumeStatus.INTERRUPTED -> R.string.home_continue_interrupted
                            ResumeStatus.NO_SPACE -> R.string.home_continue_no_space
                            ResumeStatus.FAILED -> R.string.home_continue_failed
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val said = errorText(LocalContext.current, task.detail) ?: task.message
                if (task.status == ResumeStatus.FAILED && !said.isNullOrBlank()) {
                    Text(
                        said,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (task.output != null) {
                    Text(
                        stringResource(R.string.home_continue_output, task.output),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (task.bytesTotal > 0) {
            val fraction = task.fraction
            if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                if (task.bytesDone > 0) {
                    stringResource(R.string.home_continue_progress, formats.size(task.bytesDone), formats.size(task.bytesTotal))
                } else {
                    stringResource(R.string.home_continue_total, formats.size(task.bytesTotal))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (task.canRestore) {
                OutlinedButton(onClick = onRestore, enabled = engineAvailable) {
                    Text(stringResource(R.string.home_restore_action))
                }
            }
            Button(onClick = onContinue, enabled = engineAvailable) {
                Text(stringResource(R.string.home_continue_action))
            }
        }
    }
}

@Composable
internal fun StorageSection(
    state: HomeUiState,
    onOpenFolder: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenAppStorage: (AppStorageProvider) -> Unit = {},
    onRemoveAppStorage: (String) -> Unit = {},
    onOpenNetworkServer: (String) -> Unit = {},
    onRefreshNetworkServer: (String) -> Unit = {},
    onRemoveNetworkServer: (String) -> Unit = {},
) {
    SectionCard(
        title = stringResource(R.string.home_section_storage),
        modifier = modifier,
    ) {
        if (state.storageLoading) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                Text(
                    stringResource(R.string.home_storage_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            state.volumes.forEach { VolumeItem(it, onOpen = { onOpenFolder(it.path) }) }
            state.grantedAppStorages.forEach { provider ->
                AppStorageVolumeItem(
                    provider = provider,
                    onOpen = { onOpenAppStorage(provider) },
                    onRemove = { provider.treeUri?.let(onRemoveAppStorage) },
                )
            }
            if (state.showNetworkServersOnHome) {
                state.networkServers.forEach { server ->
                    NetworkServerVolumeItem(
                        server = server,
                        onOpen = { onOpenNetworkServer(server.id) },
                        onRefresh = { onRefreshNetworkServer(server.id) },
                        onRemove = { onRemoveNetworkServer(server.id) },
                    )
                }
            }
        }
    }
}

// Storage bar for a saved server in the Storage card.
@Composable
private fun NetworkServerVolumeItem(
    server: NetworkServer,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val formats = rememberFormats()
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                onClickLabel = stringResource(R.string.home_open),
                onClick = onOpen,
                onLongClick = { menu = true },
            )
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
        }
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(server.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Badge(server.protocol.name, Modifier.align(Alignment.CenterVertically))
            }
            if (server.hasSpace) {
                SpaceBar(server.usedFraction)
                Text(
                    stringResource(R.string.home_storage_free, formats.size(server.usedBytes), formats.size(server.freeBytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    server.endpointLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.home_app_storage_menu, server.displayName))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_network_refresh_space)) },
                    leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                    onClick = {
                        menu = false
                        onRefresh()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_network_remove)) },
                    leadingIcon = { Icon(Icons.Outlined.Close, contentDescription = null) },
                    onClick = {
                        menu = false
                        onRemove()
                    },
                )
            }
        }
    }
}

// "0.4%" for small shares so an app using a little doesn't read as 0%.
private fun sharePercent(fraction: Float): String = io.github.xnick417x.hatch.engine.percentText(fraction)

// Storage bar row for a granted app SAF folder inside the main Storage card.
@Composable
private fun AppStorageVolumeItem(
    provider: AppStorageProvider,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val formats = rememberFormats()
    var menu by remember { mutableStateOf(false) }
    // The app's own files only; free space is on its own card.
    val subtitle = when {
        provider.measuring && provider.usedBytes > 0L ->
            stringResource(R.string.home_app_storage_calculating_progress, formats.size(provider.usedBytes))
        provider.measuring ->
            stringResource(R.string.home_app_storage_calculating)
        provider.usedBytes >= 0L && (provider.totalBytes > 0L || provider.freeBytes > 0L) ->
            stringResource(R.string.home_app_storage_usage, formats.size(provider.usedBytes), sharePercent(provider.usedFraction))
        provider.usedBytes >= 0L ->
            stringResource(R.string.home_app_storage_used_only, formats.size(provider.usedBytes))
        else ->
            stringResource(R.string.home_storage_unknown)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                onClickLabel = stringResource(R.string.home_open),
                onClick = onOpen,
                onLongClick = { menu = true },
            )
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(provider.label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (provider.usedBytes >= 0L && (provider.freeBytes > 0L || provider.totalBytes > 0L)) {
                val barFraction = if (provider.usedBytes > 0L) provider.usedFraction.coerceAtLeast(0.02f) else 0f
                SpaceBar(barFraction)
            } else if (provider.measuring) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.home_app_storage_menu, provider.label))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_app_storage_remove)) },
                    leadingIcon = { Icon(Icons.Outlined.Close, contentDescription = null) },
                    onClick = {
                        menu = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
private fun VolumeItem(volume: Volume, onOpen: () -> Unit) {
    val formats = rememberFormats()
    val label = if (volume.kind == VolumeKind.SYSTEM) stringResource(R.string.home_volume_system) else volume.label
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = stringResource(R.string.home_open), onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(volume.kind.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (volume.isReadOnly) Badge(stringResource(R.string.home_storage_read_only), Modifier.align(Alignment.CenterVertically))
            }
            if (volume.totalBytes > 0) {
                SpaceBar(volume.usedFraction)
                Text(
                    stringResource(R.string.home_storage_free, formats.size(volume.usedBytes), formats.size(volume.freeBytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    stringResource(R.string.home_storage_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun VolumeKind.icon(): ImageVector = when (this) {
    VolumeKind.INTERNAL -> Icons.Outlined.PhoneAndroid
    VolumeKind.SD_CARD -> Icons.Outlined.SdCard
    VolumeKind.USB -> Icons.Outlined.Usb
    VolumeKind.SYSTEM -> Icons.Outlined.Memory
}

// Scrollable App Storage row inside Quick access.
@Composable
private fun AppStorageFooter(
    providers: List<AppStorageProvider>,
    hasGranted: Boolean,
    onOpenOrGrant: (AppStorageProvider) -> Unit,
    onAdd: () -> Unit,
) {
    HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            stringResource(R.string.home_section_app_storage),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onAdd) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.home_app_storage_add), modifier = Modifier.padding(start = 4.dp))
        }
    }
    if (providers.isNotEmpty()) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
            val gap = 6.dp
            val tileWidth = ((maxWidth - gap * 3) / 4).coerceAtLeast(72.dp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                items(providers, key = { it.id }) { provider ->
                    OutlinedCard(
                        onClick = { onOpenOrGrant(provider) },
                        modifier = Modifier.width(tileWidth),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Apps,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(
                                provider.label,
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    } else if (!hasGranted) {
        Text(
            stringResource(R.string.home_app_storage_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun QuickAccessSection(
    tiles: List<QuickTile>,
    onOpenFolder: (String) -> Unit,
    onOpenTrash: () -> Unit,
    modifier: Modifier = Modifier,
    showAppStorage: Boolean = false,
    appProviders: List<AppStorageProvider> = emptyList(),
    hasGrantedAppStorage: Boolean = false,
    onOpenOrGrantApp: (AppStorageProvider) -> Unit = {},
    onAddAppStorage: () -> Unit = {},
) {
    SectionCard(stringResource(R.string.home_section_quick), modifier) {
        // Tiles widen with the text, so big fonts wrap, not cut.
        val minTile = MIN_TILE_WIDTH * LocalDensity.current.fontScale.coerceIn(1f, 2f)
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            val gap = 8.dp
            val perRow = ((maxWidth + gap) / (minTile + gap)).toInt().coerceAtLeast(1)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(gap),
                maxItemsInEachRow = perRow,
            ) {
                tiles.forEach { tile ->
                    QuickTileView(
                        tile = tile,
                        onClick = {
                            when (tile) {
                                is QuickTile.Folder -> onOpenFolder(tile.path)
                                is QuickTile.System -> onOpenFolder(tile.path)
                                is QuickTile.Trash -> onOpenTrash()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                // Fillers keep the last row's tiles the same width as the rows above.
                repeat((perRow - tiles.size % perRow) % perRow) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (showAppStorage) {
            AppStorageFooter(
                providers = appProviders,
                hasGranted = hasGrantedAppStorage,
                onOpenOrGrant = onOpenOrGrantApp,
                onAdd = onAddAppStorage,
            )
        }
    }
}

@Composable
private fun QuickTileView(tile: QuickTile, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (icon, label, supporting) = when (tile) {
        is QuickTile.Folder -> Triple(folderIcon(tile.id), folderLabel(tile), null)
        is QuickTile.Trash -> Triple(
            Icons.Outlined.Delete,
            stringResource(R.string.home_trash),
            if (tile.count > 0) pluralStringResource(R.plurals.home_trash_count, tile.count, tile.count) else stringResource(R.string.home_trash_empty),
        )
        is QuickTile.System -> Triple(Icons.Outlined.Memory, stringResource(R.string.home_system), stringResource(R.string.home_system_read_only))
    }
    OutlinedCard(onClick = onClick, modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (supporting != null) {
                    Text(
                        supporting,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun folderIcon(id: String): ImageVector = when (id) {
    "downloads" -> Icons.Outlined.Download
    "camera" -> Icons.Outlined.PhotoCamera
    "pictures" -> Icons.Outlined.Image
    "documents" -> Icons.Outlined.Description
    "music" -> Icons.Outlined.MusicNote
    "movies" -> Icons.Outlined.Movie
    else -> Icons.Outlined.Folder
}

@Composable
private fun folderLabel(folder: QuickTile.Folder): String = when (folder.id) {
    "downloads" -> stringResource(R.string.home_folder_downloads)
    "camera" -> stringResource(R.string.home_folder_camera)
    "pictures" -> stringResource(R.string.home_folder_pictures)
    "documents" -> stringResource(R.string.home_folder_documents)
    "music" -> stringResource(R.string.home_folder_music)
    "movies" -> stringResource(R.string.home_folder_movies)
    else -> nameOf(folder.path)
}

@Composable
internal fun BookmarksSection(bookmarks: List<BookmarkEntry>, actions: HomeActions, modifier: Modifier = Modifier) {
    SectionCard(stringResource(R.string.home_section_bookmarks), modifier) {
        if (bookmarks.isEmpty()) {
            SectionEmpty(
                Icons.Outlined.BookmarkBorder,
                stringResource(R.string.home_bookmarks_empty_title),
                stringResource(R.string.home_bookmarks_empty_body),
            )
        }
        bookmarks.forEach { BookmarkRow(it, actions) }
    }
}

// A preview of a file on the phone, else its type icon.
@Composable
private fun LocalPreview(path: String, kind: FileKind, modifier: Modifier) {
    if (kind == FileKind.IMAGE || kind == FileKind.VIDEO) {
        QuickThumbnail(remember(path) { java.io.File(path) }, kind, modifier)
    } else {
        FileThumbnail(path, kind, modifier)
    }
}

@Composable
private fun BookmarkRow(entry: BookmarkEntry, actions: HomeActions) {
    var menu by remember { mutableStateOf(false) }
    FileRow(
        title = entry.label,
        subtitle = if (entry.missing) stringResource(R.string.home_not_found) else entry.location,
        selected = false,
        onClick = { actions.openBookmark(entry.path) },
        onLongClick = { menu = true },
        dimmed = entry.missing,
        leading = {
            val dim = Modifier.alpha(if (entry.missing) DIMMED else 1f)
            when {
                entry.isFile && entry.previewPath != null -> LocalPreview(entry.previewPath, FileKind.of(entry.fileName, false), dim)
                entry.isFile && entry.previewDocument != null -> {
                    val (tree, doc) = entry.previewDocument
                    DocumentThumbnail(tree, doc, FileKind.of(entry.fileName, false), dim)
                }
                entry.isFile -> FileIcon(FileKind.of(entry.fileName, false), dim)
                entry.kind == BookmarkKind.SERVER -> Icon(Icons.Outlined.Dns, contentDescription = null, modifier = dim.size(24.dp))
                entry.kind == BookmarkKind.APP_STORAGE -> Icon(Icons.Outlined.Apps, contentDescription = null, modifier = dim.size(24.dp))
                else -> FileIcon(FileKind.FOLDER, dim)
            }
        },
        trailing = {
            Box {
                if (entry.missing) {
                    IconButton(onClick = { actions.removeBookmark(entry.path) }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.home_bookmark_remove_named, entry.label))
                    }
                } else {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.home_bookmark_menu, entry.label))
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!entry.missing && entry.kind == BookmarkKind.LOCAL) {
                        GoToLocationItem { menu = false; actions.goToLocation(entry.path) }
                    }
                    if (!entry.missing) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_bookmark_rename)) },
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                            onClick = {
                                menu = false
                                actions.renameBookmark(entry.path)
                            },
                        )
                    }
                    if (entry.canMoveUp) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_bookmark_move_up)) },
                            leadingIcon = { Icon(Icons.Outlined.ArrowUpward, contentDescription = null) },
                            onClick = {
                                menu = false
                                actions.moveBookmark(entry.path, true)
                            },
                        )
                    }
                    if (entry.canMoveDown) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_bookmark_move_down)) },
                            leadingIcon = { Icon(Icons.Outlined.ArrowDownward, contentDescription = null) },
                            onClick = {
                                menu = false
                                actions.moveBookmark(entry.path, false)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.home_bookmark_remove)) },
                        leadingIcon = { Icon(Icons.Outlined.Close, contentDescription = null) },
                        onClick = {
                            menu = false
                            actions.removeBookmark(entry.path)
                        },
                    )
                }
            }
        },
    )
}

@Composable
internal fun RecentSection(recents: List<RecentEntry>, actions: HomeActions, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    SectionCard(
        title = stringResource(R.string.home_section_recent),
        modifier = modifier,
        action = if (recents.isNotEmpty()) {
            { TextButton(onClick = actions.clearRecents) { Text(stringResource(R.string.home_recent_clear)) } }
        } else {
            null
        },
    ) {
        if (recents.isEmpty()) {
            SectionEmpty(
                Icons.Outlined.History,
                stringResource(R.string.home_recent_empty_title),
                stringResource(R.string.home_recent_empty_body),
            )
        }
        val shown = if (expanded) recents else recents.take(RECENT_COLLAPSED)
        // Each row keeps its own menu when the list changes under it.
        shown.forEach { entry -> key(entry.path) { RecentRow(entry, actions) } }
        val hidden = recents.size - RECENT_COLLAPSED
        if (hidden > 0) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.align(Alignment.End).padding(end = 4.dp),
            ) {
                Text(
                    if (expanded) {
                        stringResource(R.string.home_recent_show_less)
                    } else {
                        pluralStringResource(R.plurals.home_recent_show_more, hidden, hidden)
                    },
                )
            }
        }
    }
}

@Composable
private fun RecentRow(entry: RecentEntry, actions: HomeActions) {
    val formats = rememberFormats()
    var menu by remember { mutableStateOf(false) }
    FileRow(
        title = entry.name,
        subtitle = if (entry.missing) {
            stringResource(R.string.home_not_found)
        } else {
            stringResource(R.string.home_recent_subtitle, entry.location, formats.relative(entry.openedAt))
        },
        selected = false,
        onClick = { actions.openRecent(entry.path, entry.isArchive, entry.isFile) },
        onLongClick = { menu = true },
        dimmed = entry.missing,
        leading = {
            val kind = entry.kind ?: if (entry.isArchive) FileKind.ARCHIVE else FileKind.FOLDER
            val dim = Modifier.alpha(if (entry.missing) DIMMED else 1f)
            if (entry.missing) FileIcon(kind, dim) else LocalPreview(entry.path, kind, dim)
        },
        trailing = {
            Box {
                if (entry.missing) {
                    IconButton(onClick = { actions.removeRecent(entry.path) }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.home_recent_remove_named, entry.name))
                    }
                } else {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.home_recent_menu, entry.name))
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!entry.missing) {
                        GoToLocationItem { menu = false; actions.goToLocation(entry.path) }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_properties)) },
                            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                            onClick = { menu = false; actions.properties(entry.path) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.home_recent_remove)) },
                        leadingIcon = { Icon(Icons.Outlined.Close, contentDescription = null) },
                        onClick = {
                            menu = false
                            actions.removeRecent(entry.path)
                        },
                    )
                }
            }
        },
    )
}

// Opens the folder that holds the item, scrolled to it.
@Composable
private fun GoToLocationItem(onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.home_go_to_location)) },
        leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
        onClick = onClick,
    )
}

private val MIN_TILE_WIDTH = 140.dp
private const val RECENT_COLLAPSED = 8

// The disabled content alpha Material uses, for rows whose path is gone.
private const val DIMMED = 0.38f

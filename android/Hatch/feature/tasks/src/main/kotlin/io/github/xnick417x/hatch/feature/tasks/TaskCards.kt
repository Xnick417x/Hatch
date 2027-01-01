package io.github.xnick417x.hatch.feature.tasks

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.englishBelow
import io.github.xnick417x.hatch.engine.errorText
import io.github.xnick417x.hatch.engine.stepText
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FileOperationService
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.ui.components.Badge
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.Formats
import io.github.xnick417x.hatch.ui.components.rememberFormats

// First errors shown; the rest counted, so cards stay short.
private const val MAX_ERRORS_SHOWN = 50

@Composable
private fun taskCardColor(highlighted: Boolean, problem: Boolean): Color {
    val target = when {
        highlighted -> MaterialTheme.colorScheme.secondaryContainer
        problem -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    return animateColorAsState(target, label = "task card").value
}

@Composable
fun TaskCardView(
    card: TaskCard,
    highlighted: Boolean,
    onAction: (TaskAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val task = card.task
    val formats = rememberFormats()
    val problem = task.phase == TaskPhase.FAILED || task.phase == TaskPhase.NO_SPACE
    Card(
        modifier = modifier.fillMaxWidth(),
        // Animated non-theme colors, so the content color is fixed.
        colors = CardDefaults.cardColors(
            containerColor = taskCardColor(highlighted, problem),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(
            Modifier.padding(16.dp).animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FileIcon(FileKind.ARCHIVE)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        task.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Badge(kindText(task.kind))
                        Text(
                            phaseText(card),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
            TaskProgress(task, formats)
            TaskDetails(card, formats)
            TaskActions(card.actions, onAction)
        }
    }
}

@Composable
private fun kindText(kind: TaskKind): String = stringResource(
    when (kind) {
        TaskKind.EXTRACT -> R.string.tasks_kind_extract
        TaskKind.TEST -> R.string.tasks_kind_test
        TaskKind.RESTORE -> R.string.tasks_kind_restore
    },
)

@Composable
private fun phaseText(card: TaskCard): String {
    val task = card.task
    return when (card.phase) {
        PhaseLabel.QUEUED -> stringResource(R.string.tasks_phase_queued)
        PhaseLabel.CHECKING -> stringResource(R.string.tasks_phase_checking)
        PhaseLabel.READING -> stringResource(R.string.tasks_phase_reading, readPercent(task))
        PhaseLabel.VERIFYING -> stringResource(R.string.tasks_phase_verifying)
        PhaseLabel.EXTRACTING -> stringResource(R.string.tasks_phase_extracting)
        PhaseLabel.TESTING -> stringResource(R.string.tasks_phase_testing)
        PhaseLabel.RESTORING -> stringResource(R.string.tasks_phase_restoring)
        PhaseLabel.PAUSING -> stringResource(R.string.tasks_phase_pausing)
        PhaseLabel.PAUSED -> stringResource(R.string.tasks_phase_paused)
        PhaseLabel.INTERRUPTED -> stringResource(R.string.tasks_phase_interrupted)
        PhaseLabel.EXTRACTED -> stringResource(R.string.tasks_phase_extracted)
        PhaseLabel.TESTED -> task.entries?.let { n ->
            pluralStringResource(R.plurals.tasks_phase_tested, n.toPluralCount(), n)
        } ?: stringResource(R.string.tasks_phase_tested_plain)
        PhaseLabel.RESTORED -> stringResource(R.string.tasks_phase_restored)
        PhaseLabel.NO_SPACE -> stringResource(R.string.tasks_phase_no_space)
        PhaseLabel.FAILED -> stringResource(R.string.tasks_phase_failed)
        PhaseLabel.CANCELLED -> stringResource(R.string.tasks_phase_cancelled)
    }
}

// Plural rules only tell small counts apart.
internal fun Long.toPluralCount(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

@Composable
private fun TaskProgress(task: TaskState, formats: Formats) {
    val phase = task.phase
    val fraction = task.fraction
    val reading = phase == TaskPhase.CHECKING && task.readTotal > 0
    // Finished and queued have no bar; paused keeps its bar.
    val shows = phase.isRunning || ((phase == TaskPhase.PAUSED || phase == TaskPhase.FAILED) && fraction != null)
    if (!shows) return
    if (fraction != null) {
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        val done = if (reading) task.readDone else task.bytesDone
        val total = if (reading) task.readTotal else task.bytesTotal
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formats.percent(fraction), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(R.string.tasks_progress_of, formats.size(done), formats.size(total)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!reading && task.filesTotal > 0 && !task.interrupted) {
            Text(
                pluralStringResource(R.plurals.tasks_files_of, task.filesTotal.toPluralCount(), task.filesDone, task.filesTotal),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    val waiting = task.waitingFor
    val step = task.step
    if (waiting != null && task.phase == TaskPhase.WORKING) {
        Text(
            stringResource(R.string.tasks_waiting_space, formats.size(waiting)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    } else if (step != null) {
        Text(
            stringResource(stepText(step)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else if (showsSpeed(task)) {
        val eta = task.etaSeconds
        Text(
            if (eta != null) {
                stringResource(R.string.tasks_speed_left, formats.speed(task.speed), formats.duration(eta))
            } else {
                formats.speed(task.speed)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun readPercent(task: TaskState): Int =
    if (task.readTotal <= 0) 0 else ((task.readDone.toDouble() / task.readTotal) * 100).toInt().coerceIn(0, 100)

@Composable
private fun TaskDetails(card: TaskCard, formats: Formats) {
    val task = card.task
    val body = MaterialTheme.typography.bodyMedium
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (showsArchiveLeft(task)) {
        val left = formats.size(task.archiveLeft)
        val text = if (hasBigSolidBlock(task)) stringResource(R.string.tasks_archive_left_solid, left, formats.size(task.solidBlock)) else stringResource(R.string.tasks_archive_left, left)
        Text(text, style = small, color = muted)
    }
    val savedText = when {
        task.nothingSaved -> R.string.tasks_paused_nothing_saved
        hasBigSolidBlock(task) -> R.string.tasks_paused_solid
        else -> null
    }
    when (card.phase) {
        PhaseLabel.PAUSED -> Text(stringResource(savedText ?: R.string.tasks_paused_text), style = body)
        PhaseLabel.INTERRUPTED -> Text(stringResource(savedText ?: R.string.tasks_interrupted_text), style = body)
        PhaseLabel.NO_SPACE -> task.plan?.let { plan ->
            Text(
                stringResource(R.string.tasks_no_space_numbers, formats.size(plan.needed), formats.size(plan.free), formats.size(plan.keepFree)),
                style = body,
            )
            val short = plan.needed + plan.keepFree - plan.free
            if (short > 0) Text(stringResource(R.string.tasks_no_space_short, formats.size(short)), style = body)
            Text(stringResource(R.string.tasks_no_space_help), style = body, color = muted)
        } ?: Text(stringResource(R.string.tasks_no_space_help), style = body)
        PhaseLabel.FAILED -> {
            val said = errorText(LocalContext.current, task.detail)
            Text(said ?: task.message ?: stringResource(R.string.tasks_failed_unknown), style = body)
            englishBelow(task.message, said)?.let { Text(it, style = small, color = muted) }
            Text(
                stringResource(if (task.resumable) R.string.tasks_failed_kept else R.string.tasks_failed_not_kept),
                style = body,
                color = muted,
            )
        }
        PhaseLabel.EXTRACTED -> Text(
            stringResource(if (task.keepArchive) R.string.tasks_extracted_text else R.string.tasks_extracted_in_place_text),
            style = body,
        )
        PhaseLabel.RESTORED -> {
            if (task.kept) {
                Text(stringResource(R.string.tasks_restored_kept), style = body)
            } else {
                val n = task.entries ?: 0
                Text(pluralStringResource(R.plurals.tasks_restored_entries, n.toPluralCount(), n), style = body)
            }
            val output = task.output
            if (task.setAside > 0 && output != null) {
                Text(
                    pluralStringResource(R.plurals.tasks_restored_set_aside, task.setAside.toPluralCount(), task.setAside, replacedFolder(output)),
                    style = body,
                    color = muted,
                )
            }
            if (task.changed > 0) Text(stringResource(R.string.tasks_restored_left_changed, task.changed), style = body)
            if (task.unchecked > 0) Text(stringResource(R.string.tasks_restored_left_unchecked, task.unchecked), style = body)
            if (task.leftNames.isNotEmpty()) {
                Text(task.leftNames.joinToString(", "), style = small, color = muted, maxLines = 3)
            }
        }
        else -> Unit
    }
    task.output?.let { output ->
        Text(
            stringResource(R.string.tasks_output, output),
            style = small,
            color = muted,
            maxLines = 3,
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

// The first forward action is filled; the rest are quieter.
@Composable
private fun TaskActions(actions: List<TaskAction>, onAction: (TaskAction) -> Unit) {
    if (actions.isEmpty()) return
    val primary = actions.firstOrNull { it == TaskAction.CONTINUE || it == TaskAction.RETRY || it == TaskAction.KEEP_BOTH || it == TaskAction.PAUSE }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { action ->
            val label = taskActionText(action)
            if (action == primary) {
                FilledTonalButton(onClick = { onAction(action) }) { Text(label) }
            } else {
                TextButton(onClick = { onAction(action) }) { Text(label) }
            }
        }
    }
}

@Composable
private fun taskActionText(action: TaskAction): String = stringResource(
    when (action) {
        TaskAction.PAUSE -> R.string.tasks_action_pause
        TaskAction.UNQUEUE -> R.string.tasks_action_unqueue
        TaskAction.CONTINUE -> R.string.tasks_action_continue
        TaskAction.RETRY -> R.string.tasks_action_retry
        TaskAction.KEEP_BOTH -> R.string.tasks_action_keep_both
        TaskAction.RESTORE -> R.string.tasks_action_restore
        TaskAction.OPEN_FOLDER -> R.string.tasks_action_open_folder
        TaskAction.OPEN_ARCHIVE -> R.string.tasks_action_open_archive
        TaskAction.DISMISS -> R.string.tasks_action_dismiss
    },
)

@Composable
fun PauseBlockDialog(card: TaskCard, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.tasks_pause_block_title, card.task.name),
        text = stringResource(R.string.tasks_pause_block_text, rememberFormats().size(card.task.solidBlock)),
        confirm = stringResource(R.string.tasks_action_pause),
        dismiss = stringResource(R.string.tasks_pause_block_keep_going),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        icon = Icons.Outlined.Pause,
    )
}

@Composable
fun RestoreDialog(card: TaskCard, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.tasks_restore_title, card.task.name),
        text = stringResource(if (card.task.keepArchive) R.string.tasks_restore_text_kept else R.string.tasks_restore_text),
        confirm = stringResource(R.string.tasks_restore_confirm),
        dismiss = stringResource(R.string.tasks_cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        icon = Icons.Outlined.Unarchive,
    )
}

private fun operationIcon(op: FileOperation): ImageVector = when (op) {
    is FileOperation.Copy -> Icons.Outlined.ContentCopy
    is FileOperation.Move -> Icons.AutoMirrored.Outlined.DriveFileMove
    is FileOperation.Delete -> Icons.Outlined.DeleteForever
    is FileOperation.Trash -> Icons.Outlined.Delete
    is FileOperation.Restore -> Icons.Outlined.RestoreFromTrash
    is FileOperation.EmptyTrash -> Icons.Outlined.DeleteForever
    is FileOperation.Compress -> Icons.Outlined.Archive
    is FileOperation.EditZip -> Icons.Outlined.Archive
    is FileOperation.ExtractExtra -> Icons.Outlined.Unarchive
}

@Composable
fun OperationCardView(
    card: OperationCard,
    onAction: (OperationAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val op = card.operation
    val context = LocalContext.current
    val formats = rememberFormats()
    val failed = op.status == OperationStatus.FAILED
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (failed) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(operationIcon(op.operation), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(FileOperationService.title(context, op), style = MaterialTheme.typography.titleMedium)
                    Text(
                        operationStatusText(op.status),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (failed) MaterialTheme.colorScheme.error else muted,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            if (op.isActive) {
                val fraction = op.fraction
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else if (op.status == OperationStatus.RUNNING) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (op.bytesTotal > 0) {
                    Text(stringResource(R.string.tasks_progress_of, formats.size(op.bytesDone), formats.size(op.bytesTotal)), style = small, color = muted)
                }
                if (op.itemsTotal > 0) {
                    Text(pluralStringResource(R.plurals.tasks_op_items, op.itemsTotal, op.itemsDone, op.itemsTotal), style = small, color = muted)
                }
                if (op.status == OperationStatus.RUNNING && op.speed > 0) {
                    Text(formats.speed(op.speed), style = small, color = muted)
                }
                if (op.skipped > 0) {
                    Text(pluralStringResource(R.plurals.tasks_op_skipped, op.skipped, op.skipped), style = small, color = muted)
                }
            }
            val current = op.currentName
            if (op.isActive && current != null) {
                Text(
                    stringResource(R.string.tasks_op_current, current),
                    style = small,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
            if (failed && op.errors.isEmpty()) {
                op.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            if (op.errors.isNotEmpty()) OperationErrors(op.id, op.errors)
            OperationActions(card.actions, onAction)
        }
    }
}

@Composable
private fun OperationErrors(id: Long, errors: List<String>) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) {
        Icon(
            if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(
            if (open) {
                stringResource(R.string.tasks_op_hide_errors)
            } else {
                pluralStringResource(R.plurals.tasks_op_show_errors, errors.size, errors.size)
            },
        )
    }
    if (open) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            errors.take(MAX_ERRORS_SHOWN).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            val more = errors.size - MAX_ERRORS_SHOWN
            if (more > 0) {
                Text(
                    pluralStringResource(R.plurals.tasks_op_more_errors, more, more),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OperationActions(actions: List<OperationAction>, onAction: (OperationAction) -> Unit) {
    if (actions.isEmpty()) return
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        actions.forEach { action ->
            TextButton(onClick = { onAction(action) }) {
                Text(
                    stringResource(
                        when (action) {
                            OperationAction.CANCEL -> R.string.tasks_op_cancel
                            OperationAction.SHOW -> R.string.tasks_op_show
                            OperationAction.DISMISS -> R.string.tasks_op_dismiss
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun operationStatusText(status: OperationStatus): String = stringResource(
    when (status) {
        OperationStatus.QUEUED -> R.string.tasks_op_queued
        OperationStatus.RUNNING -> R.string.tasks_op_running
        OperationStatus.WAITING -> R.string.tasks_op_waiting
        OperationStatus.DONE -> R.string.tasks_op_done
        OperationStatus.FAILED -> R.string.tasks_op_failed
        OperationStatus.CANCELLED -> R.string.tasks_op_cancelled
    },
)

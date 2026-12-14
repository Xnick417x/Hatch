package io.github.xnick417x.hatch.feature.tasks

import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus

// What a task card says, by phase and kind of task.
enum class PhaseLabel {
    QUEUED,
    CHECKING,

    // A compressed tar is read in full before its space can be planned.
    READING,
    VERIFYING,
    EXTRACTING,
    TESTING,
    RESTORING,
    PAUSING,
    PAUSED,

    // Paused because the app was closed or killed, not because someone asked.
    INTERRUPTED,
    EXTRACTED,
    TESTED,
    RESTORED,
    NO_SPACE,
    FAILED,
    CANCELLED,
}

fun phaseLabel(task: TaskState): PhaseLabel = when (task.phase) {
    TaskPhase.QUEUED -> PhaseLabel.QUEUED
    TaskPhase.CHECKING -> if (task.readTotal > 0) PhaseLabel.READING else PhaseLabel.CHECKING
    TaskPhase.VERIFYING -> PhaseLabel.VERIFYING
    TaskPhase.WORKING -> when (task.kind) {
        TaskKind.EXTRACT -> PhaseLabel.EXTRACTING
        TaskKind.TEST -> PhaseLabel.TESTING
        TaskKind.RESTORE -> PhaseLabel.RESTORING
    }
    TaskPhase.PAUSING -> PhaseLabel.PAUSING
    TaskPhase.PAUSED -> if (task.interrupted) PhaseLabel.INTERRUPTED else PhaseLabel.PAUSED
    TaskPhase.EXTRACTED -> PhaseLabel.EXTRACTED
    TaskPhase.TESTED -> PhaseLabel.TESTED
    TaskPhase.RESTORED -> PhaseLabel.RESTORED
    TaskPhase.NO_SPACE -> PhaseLabel.NO_SPACE
    TaskPhase.FAILED -> PhaseLabel.FAILED
    TaskPhase.CANCELLED -> PhaseLabel.CANCELLED
}

// The buttons a task card offers, in the order they are shown.
enum class TaskAction {
    PAUSE,

    // Takes a queued task that has no progress to keep off the queue.
    UNQUEUE,
    CONTINUE,

    // Starts again from the beginning: nothing was kept to continue from.
    RETRY,

    // Extracts again with names that differ only in case numbered.
    KEEP_BOTH,
    RESTORE,
    OPEN_FOLDER,
    OPEN_ARCHIVE,
    DISMISS,
}

// Actions that make sense now, given what's on disk.
fun taskActions(
    task: TaskState,
    outputExists: Boolean,
    archiveExists: Boolean,
    engineAvailable: Boolean,
): List<TaskAction> {
    val actions = mutableListOf<TaskAction>()
    val phase = task.phase
    when {
        phase == TaskPhase.QUEUED ->
            actions += if (task.kind == TaskKind.EXTRACT && task.resumable) TaskAction.PAUSE else TaskAction.UNQUEUE
        // Already stopping; a second press would do nothing.
        phase == TaskPhase.PAUSING -> Unit
        phase.isRunning -> actions += TaskAction.PAUSE
    }
    if (engineAvailable && !phase.isActive) {
        when {
            caseClash(task) && archiveExists -> actions += TaskAction.KEEP_BOTH
            task.canResume && phase == TaskPhase.FAILED && !task.resumable -> actions += TaskAction.RETRY
            task.canResume -> actions += TaskAction.CONTINUE
            // Taken off the queue before it started, so starting it again is all there is.
            phase == TaskPhase.CANCELLED -> actions += TaskAction.RETRY
        }
        if (task.canRestore) actions += TaskAction.RESTORE
    }
    if (task.output != null && outputExists) actions += TaskAction.OPEN_FOLDER
    // Opening a shrinking archive would show doomed entries.
    if (archiveExists && !phase.isActive) actions += TaskAction.OPEN_ARCHIVE
    if (!phase.isActive) actions += TaskAction.DISMISS
    return actions
}

// A refused extraction whose names differ only in case; nothing was changed.
fun caseClash(task: TaskState): Boolean =
    task.kind == TaskKind.EXTRACT && task.phase == TaskPhase.FAILED && task.detail?.code == "caseClash"

// Whether the card shows speed and time left.
fun showsSpeed(task: TaskState): Boolean = task.phase == TaskPhase.WORKING && task.speed > 0

// Whether the card shows how much of the archive is left on disk.
fun showsArchiveLeft(task: TaskState): Boolean =
    task.kind == TaskKind.EXTRACT && !task.keepArchive && task.archiveLeft > 0 &&
        (task.phase == TaskPhase.WORKING || task.phase == TaskPhase.PAUSING || task.phase == TaskPhase.PAUSED)

// Big solid blocks stall "Archive left" and pause loses work.
private const val BIG_SOLID_BLOCK = 256L * 1024 * 1024

// Whether a solid block is big enough to mention.
fun hasBigSolidBlock(task: TaskState): Boolean =
    task.kind == TaskKind.EXTRACT && !task.keepArchive && task.solidBlock >= BIG_SOLID_BLOCK

// Whether Pause asks first, since the block would be redone.
fun pauseLosesWork(task: TaskState): Boolean = task.phase == TaskPhase.WORKING && hasBigSolidBlock(task)

enum class OperationAction { CANCEL, SHOW, DISMISS }

// The folder Show opens: copy target or new ZIP's folder.
fun showFolder(op: OperationState): String? = when (val o = op.operation) {
    is FileOperation.Compress -> parentOf(o.zipPath)
    else -> op.destination
}

// Spelled with "/" so desktop tests agree with the device.
internal fun parentOf(path: String): String? {
    val slash = path.trimEnd('/').lastIndexOf('/')
    return when {
        slash < 0 -> null
        slash == 0 -> "/"
        else -> path.substring(0, slash)
    }
}

fun operationActions(op: OperationState): List<OperationAction> {
    val actions = mutableListOf<OperationAction>()
    if (op.isActive) actions += OperationAction.CANCEL
    // A queued copy has put nothing there yet, so there is nothing to show.
    if (showFolder(op) != null && op.status != OperationStatus.QUEUED && op.status != OperationStatus.CANCELLED) {
        actions += OperationAction.SHOW
    }
    if (!op.isActive) actions += OperationAction.DISMISS
    return actions
}

// Where replaced files went, matching replace::folder.
fun replacedFolder(output: String): String = output.trimEnd('/') + "/.hatchzip-replaced"

// For the badge on the navigation item.
fun activeWorkCount(tasks: List<TaskState>, operations: List<OperationState>): Int =
    tasks.count { it.phase.isActive } + operations.count { it.isActive }

// Whether Clear finished has anything to clear.
fun hasFinished(tasks: List<TaskState>, operations: List<OperationState>): Boolean =
    tasks.any { !it.phase.isActive && !(it.canResume && it.resumable) } || operations.any { !it.isActive }

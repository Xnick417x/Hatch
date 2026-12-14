package io.github.xnick417x.hatch.feature.tasks

import io.github.xnick417x.hatch.engine.ErrorDetail
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskPresentationTest {
    private fun actions(
        phase: TaskPhase,
        resumable: Boolean = false,
        kind: TaskKind = TaskKind.EXTRACT,
        outputExists: Boolean = true,
        archiveExists: Boolean = true,
        engine: Boolean = true,
    ) = taskActions(extractTask(phase = phase, resumable = resumable, kind = kind), outputExists, archiveExists, engine)

    @Test
    fun phaseLabels() {
        assertEquals(PhaseLabel.QUEUED, phaseLabel(extractTask(phase = TaskPhase.QUEUED)))
        assertEquals(PhaseLabel.CHECKING, phaseLabel(extractTask(phase = TaskPhase.CHECKING)))
        assertEquals(PhaseLabel.READING, phaseLabel(extractTask(phase = TaskPhase.CHECKING, readTotal = 10)))
        assertEquals(PhaseLabel.VERIFYING, phaseLabel(extractTask(phase = TaskPhase.VERIFYING)))
        assertEquals(PhaseLabel.EXTRACTING, phaseLabel(extractTask(phase = TaskPhase.WORKING)))
        assertEquals(PhaseLabel.TESTING, phaseLabel(extractTask(phase = TaskPhase.WORKING, kind = TaskKind.TEST)))
        assertEquals(PhaseLabel.RESTORING, phaseLabel(extractTask(phase = TaskPhase.WORKING, kind = TaskKind.RESTORE)))
        assertEquals(PhaseLabel.PAUSING, phaseLabel(extractTask(phase = TaskPhase.PAUSING)))
        assertEquals(PhaseLabel.PAUSED, phaseLabel(extractTask(phase = TaskPhase.PAUSED)))
        assertEquals(PhaseLabel.INTERRUPTED, phaseLabel(extractTask(phase = TaskPhase.PAUSED, interrupted = true)))
        assertEquals(PhaseLabel.EXTRACTED, phaseLabel(extractTask(phase = TaskPhase.EXTRACTED)))
        assertEquals(PhaseLabel.TESTED, phaseLabel(extractTask(phase = TaskPhase.TESTED)))
        assertEquals(PhaseLabel.RESTORED, phaseLabel(extractTask(phase = TaskPhase.RESTORED)))
        assertEquals(PhaseLabel.NO_SPACE, phaseLabel(extractTask(phase = TaskPhase.NO_SPACE)))
        assertEquals(PhaseLabel.FAILED, phaseLabel(extractTask(phase = TaskPhase.FAILED)))
        assertEquals(PhaseLabel.CANCELLED, phaseLabel(extractTask(phase = TaskPhase.CANCELLED)))
    }

    @Test
    fun runningTaskCanOnlyPauseAndOpenItsOutput() {
        assertEquals(listOf(TaskAction.PAUSE, TaskAction.OPEN_FOLDER), actions(TaskPhase.WORKING))
        assertEquals(listOf(TaskAction.PAUSE), actions(TaskPhase.CHECKING, outputExists = false))
    }

    @Test
    fun pausingTaskOffersNoSecondPause() {
        assertEquals(listOf(TaskAction.OPEN_FOLDER), actions(TaskPhase.PAUSING))
    }

    @Test
    fun queuedTaskWithoutProgressIsTakenOffTheQueue() {
        assertEquals(listOf(TaskAction.UNQUEUE), actions(TaskPhase.QUEUED, outputExists = false))
        assertEquals(listOf(TaskAction.PAUSE), actions(TaskPhase.QUEUED, resumable = true, outputExists = false))
    }

    @Test
    fun pausedHalfExtractedTaskContinuesOrRestores() {
        assertEquals(
            listOf(TaskAction.CONTINUE, TaskAction.RESTORE, TaskAction.OPEN_FOLDER, TaskAction.OPEN_ARCHIVE, TaskAction.DISMISS),
            actions(TaskPhase.PAUSED, resumable = true),
        )
    }

    @Test
    fun noSpaceContinues() {
        assertTrue(TaskAction.CONTINUE in actions(TaskPhase.NO_SPACE))
    }

    @Test
    fun failedWithProgressContinuesAndWithoutRetries() {
        val kept = actions(TaskPhase.FAILED, resumable = true)
        assertTrue(TaskAction.CONTINUE in kept)
        assertFalse(TaskAction.RETRY in kept)
        assertTrue(TaskAction.RESTORE in kept)
        val lost = actions(TaskPhase.FAILED, resumable = false)
        assertTrue(TaskAction.RETRY in lost)
        assertFalse(TaskAction.CONTINUE in lost)
        assertFalse(TaskAction.RESTORE in lost)
    }

    @Test
    fun caseClashOffersKeepBothInsteadOfRetry() {
        val clash = extractTask(phase = TaskPhase.FAILED).copy(detail = ErrorDetail("caseClash"))
        val a = taskActions(clash, outputExists = false, archiveExists = true, engineAvailable = true)
        assertEquals(TaskAction.KEEP_BOTH, a.first())
        assertFalse(TaskAction.RETRY in a)
        val gone = taskActions(clash, outputExists = false, archiveExists = false, engineAvailable = true)
        assertFalse(TaskAction.KEEP_BOTH in gone)
    }

    @Test
    fun failedRestoreWithoutProgressCannotRunAgain() {
        val a = actions(TaskPhase.FAILED, kind = TaskKind.RESTORE)
        assertFalse(TaskAction.RETRY in a)
        assertFalse(TaskAction.CONTINUE in a)
    }

    @Test
    fun extractedInPlaceHasNoArchiveToOpen() {
        assertEquals(listOf(TaskAction.OPEN_FOLDER, TaskAction.DISMISS), actions(TaskPhase.EXTRACTED, archiveExists = false))
    }

    @Test
    fun cancelledCanStartAgain() {
        assertEquals(listOf(TaskAction.RETRY, TaskAction.DISMISS), actions(TaskPhase.CANCELLED, outputExists = false, archiveExists = false))
    }

    @Test
    fun withoutTheEngineNothingRunsAgain() {
        val a = actions(TaskPhase.PAUSED, resumable = true, engine = false)
        assertEquals(listOf(TaskAction.OPEN_FOLDER, TaskAction.OPEN_ARCHIVE, TaskAction.DISMISS), a)
        assertFalse(TaskAction.RETRY in actions(TaskPhase.FAILED, engine = false))
    }

    @Test
    fun archiveLeftOnlyForInPlaceRuns() {
        assertTrue(showsArchiveLeft(extractTask().copy(archiveLeft = 5)))
        assertFalse(showsArchiveLeft(extractTask(keepArchive = true).copy(archiveLeft = 5)))
        assertFalse(showsArchiveLeft(extractTask(phase = TaskPhase.EXTRACTED).copy(archiveLeft = 5)))
    }

    @Test
    fun speedOnlyWhileWorking() {
        assertTrue(showsSpeed(extractTask().copy(speed = 10)))
        assertFalse(showsSpeed(extractTask(phase = TaskPhase.CHECKING).copy(speed = 10)))
    }

    private fun op(id: Long, status: OperationStatus, operation: FileOperation = FileOperation.Copy(listOf("/a/x"), "/b")) =
        OperationState(id = id, operation = operation, status = status)

    @Test
    fun operationActionsByStatus() {
        assertEquals(listOf(OperationAction.CANCEL), operationActions(op(1, OperationStatus.QUEUED)))
        assertEquals(listOf(OperationAction.CANCEL, OperationAction.SHOW), operationActions(op(1, OperationStatus.RUNNING)))
        assertEquals(listOf(OperationAction.SHOW, OperationAction.DISMISS), operationActions(op(1, OperationStatus.DONE)))
        assertEquals(listOf(OperationAction.DISMISS), operationActions(op(1, OperationStatus.CANCELLED)))
        assertEquals(listOf(OperationAction.DISMISS), operationActions(op(1, OperationStatus.DONE, FileOperation.Delete(listOf("/a")))))
    }

    @Test
    fun showOpensTheFolderAZipIsIn() {
        assertEquals("/b", showFolder(op(1, OperationStatus.DONE)))
        assertEquals("/out", showFolder(op(1, OperationStatus.DONE, FileOperation.Compress(listOf("/a"), "/out/a.zip"))))
        assertEquals(null, showFolder(op(1, OperationStatus.DONE, FileOperation.Trash(listOf("/a")))))
    }

    @Test
    fun parentsAndReplacedFolder() {
        assertEquals("/", parentOf("/a.zip"))
        assertEquals("/storage/emulated/0", parentOf("/storage/emulated/0/a.zip"))
        assertEquals(null, parentOf("a.zip"))
        assertEquals("/out/.hatchzip-replaced", replacedFolder("/out/"))
    }

    @Test
    fun countsAndFinished() {
        val tasks = listOf(extractTask(1), extractTask(2, phase = TaskPhase.EXTRACTED), extractTask(3, phase = TaskPhase.QUEUED))
        val ops = listOf(op(1, OperationStatus.WAITING), op(2, OperationStatus.DONE))
        assertEquals(3, activeWorkCount(tasks, ops))
        assertTrue(hasFinished(tasks, emptyList()))
        // A paused extraction with progress doesn't enable Clear.
        assertFalse(hasFinished(listOf(extractTask(1, phase = TaskPhase.PAUSED, resumable = true)), emptyList()))
        assertTrue(hasFinished(emptyList(), ops))
    }
}

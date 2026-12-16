package io.github.xnick417x.hatch.feature.tasks

import io.github.xnick417x.hatch.engine.ReplaceAnswer
import io.github.xnick417x.hatch.engine.TaskEvent
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskPrompt
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.ConflictChoice
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FileRepository
import io.github.xnick417x.hatch.files.FolderStats
import io.github.xnick417x.hatch.files.NameProblem
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.Space
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.emptyFlow

fun extractTask(
    id: Long = 1,
    phase: TaskPhase = TaskPhase.WORKING,
    archive: String = "/storage/emulated/0/Download/big.zip",
    output: String? = "/storage/emulated/0/Download/big",
    keepArchive: Boolean = false,
    resumable: Boolean = false,
    interrupted: Boolean = false,
    readTotal: Long = 0,
    kind: TaskKind = TaskKind.EXTRACT,
): TaskState = TaskState(
    id = id,
    kind = kind,
    request = when (kind) {
        TaskKind.EXTRACT -> TaskRequest.Extract(archive, null, 0, false, keepArchive, null, false)
        TaskKind.TEST -> TaskRequest.Test(archive, null)
        TaskKind.RESTORE -> TaskRequest.Restore(archive)
    },
    name = archive.substringAfterLast('/'),
    phase = phase,
    output = output,
    keepArchive = keepArchive,
    resumable = resumable,
    interrupted = interrupted,
    readTotal = readTotal,
)

class FakeTaskRepository : TaskRepository {
    override val tasks = MutableStateFlow<List<TaskState>>(emptyList())
    override val prompt = MutableStateFlow<TaskPrompt?>(null)
    override val finished: SharedFlow<TaskEvent> = MutableSharedFlow()

    val calls = mutableListOf<String>()
    val passwords = mutableListOf<Pair<Long, String?>>()
    val replaces = mutableListOf<Pair<Long, ReplaceAnswer?>>()

    override fun submit(request: TaskRequest, name: String): Long = 0
    override fun pause(id: Long) { calls += "pause $id" }
    override fun keepCaseTwins(id: Long) {}
    override fun resume(id: Long) { calls += "resume $id" }
    override fun restore(id: Long): Long? {
        calls += "restore $id"
        return 99
    }
    override fun dismiss(id: Long) { calls += "dismiss $id" }
    override fun clearFinished() { calls += "clearFinished" }
    override fun answerPassword(taskId: Long, password: String?) {
        passwords += taskId to password
        prompt.value = null
    }
    override fun answerReplace(taskId: Long, answer: ReplaceAnswer?) {
        replaces += taskId to answer
        prompt.value = null
    }
    override fun pauseAll() { calls += "pauseAll" }
}

class FakeOperationsRepository : OperationsRepository {
    override val operations = MutableStateFlow<List<OperationState>>(emptyList())
    override val finished: SharedFlow<OperationState> = MutableSharedFlow()
    override var busy: (String) -> Boolean = { false }

    val calls = mutableListOf<String>()
    val resolved = mutableListOf<Triple<Long, ConflictChoice, Boolean>>()

    override fun enqueue(operation: FileOperation): Long = 0
    override fun cancel(id: Long) { calls += "cancel $id" }
    override fun resolve(id: Long, choice: ConflictChoice, applyToAll: Boolean) {
        resolved += Triple(id, choice, applyToAll)
    }
    override fun dismiss(id: Long) { calls += "dismiss $id" }
    override fun clearFinished() { calls += "clearFinished" }
}

// Only [stat] is used by the tasks screen; it answers from [existing].
class FakeFileRepository(var existing: Set<String> = emptySet()) : FileRepository {
    override suspend fun stat(path: String): FileItem? = if (path in existing) {
        FileItem(path, path.substringAfterLast('/'), false, 0, 0, false, false, true, true, FileKind.OTHER)
    } else {
        null
    }

    override suspend fun list(path: String, showHidden: Boolean): Result<List<FileItem>> = error("unused")
    override fun watch(path: String): Flow<Unit> = emptyFlow()
    override fun search(root: String, query: String, showHidden: Boolean, limit: Int): Flow<FileItem> = emptyFlow()
    override fun folderStats(path: String): Flow<FolderStats> = emptyFlow()
    override suspend fun createFolder(parent: String, name: String): Result<FileItem> = error("unused")
    override suspend fun createFile(parent: String, name: String): Result<FileItem> = error("unused")
    override suspend fun rename(path: String, newName: String, overwrite: Boolean): Result<FileItem> = error("unused")
    override suspend fun sha256(path: String, onProgress: (Long, Long) -> Unit): Result<String> = error("unused")
    override fun space(path: String): Space? = null
    override fun nameProblem(parent: String, name: String, taken: Set<String>?): NameProblem? = null
}

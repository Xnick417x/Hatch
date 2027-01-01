package io.github.xnick417x.hatch.engine

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

enum class TaskKind { EXTRACT, TEST, RESTORE }

enum class TaskPhase {
    QUEUED,
    CHECKING,
    VERIFYING,
    WORKING,

    // Stop asked for; the run stops at its next safe point.
    PAUSING,
    PAUSED,
    EXTRACTED,
    TESTED,
    RESTORED,
    NO_SPACE,
    FAILED,
    CANCELLED,
    ;

    val isActive: Boolean
        get() = this == QUEUED || this == CHECKING || this == VERIFYING || this == WORKING || this == PAUSING

    val isRunning: Boolean
        get() = this == CHECKING || this == VERIFYING || this == WORKING || this == PAUSING

    val isSuccess: Boolean
        get() = this == EXTRACTED || this == TESTED || this == RESTORED
}

// What the engine does between bytes; the order is step_code's in bridge.rs.
enum class EngineStep {
    PREPARING,
    CHECKING_ARCHIVE,
    WRITING_OUT,
    CHECKING_FILES,
    SAVING_PROGRESS,
    FREEING_SPACE,
    UNDOING,
    FINISHING,
}

data class TaskState(
    val id: Long,
    val kind: TaskKind,
    val request: TaskRequest,
    // The archive's file name, as shown.
    val name: String,
    val phase: TaskPhase = TaskPhase.QUEUED,
    // Where the files go, once the engine has said.
    val output: String? = null,
    val keepArchive: Boolean = false,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    // What is left of the archive on disk while it is extracted in place.
    val archiveLeft: Long = 0,
    // Largest solid block left; its space and progress return only whole.
    val solidBlock: Long = 0,
    val readDone: Long = 0,
    val readTotal: Long = 0,
    // Bytes per second, smoothed.
    val speed: Long = 0,
    val etaSeconds: Long? = null,
    // What the engine is doing while no bytes come out.
    val step: EngineStep? = null,
    // The disk is full: bytes to free before it goes on by itself.
    val waitingFor: Long? = null,
    val plan: SpacePlan? = null,
    val message: String? = null,
    // The failure as a code, said in the app's language next to the message.
    val detail: ErrorDetail? = null,
    // A journal exists, so running it again continues instead of starting over.
    val resumable: Boolean = false,
    val entries: Long? = null,
    val setAside: Long = 0,
    // Files in the whole run, kept across continues, and how many are out.
    val filesTotal: Long = 0,
    val filesDone: Long = 0,
    // Files a restore left as they are, and the first few of their names.
    val changed: Long = 0,
    val unchecked: Long = 0,
    val leftNames: List<String> = emptyList(),
    // For a restore: the archive was never changed, only the progress discarded.
    val kept: Boolean = false,
    // Found after the app was closed or killed mid-run.
    val interrupted: Boolean = false,
    // For an interrupted task: its journal has progress to continue from.
    val savedBefore: Boolean = true,
    // False for a run that keeps no progress, so Continue always starts over.
    val savesProgress: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
) {
    val fraction: Float?
        get() = when {
            phase == TaskPhase.CHECKING && readTotal > 0 -> (readDone.toFloat() / readTotal).coerceIn(0f, 1f)
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            else -> null
        }

    // Continuing starts from the beginning. An interrupted task has no byte count until it runs.
    val nothingSaved: Boolean
        get() = !savesProgress || if (interrupted) !savedBefore else bytesDone == 0L

    // Can run again and continue: paused, stopped, out of space or failed.
    val canResume: Boolean
        get() = phase == TaskPhase.PAUSED || phase == TaskPhase.NO_SPACE ||
            (phase == TaskPhase.FAILED && (resumable || kind != TaskKind.RESTORE))

    // Half extracted: the archive can be turned back into a normal one.
    val canRestore: Boolean
        get() = kind == TaskKind.EXTRACT && resumable && !phase.isActive
}

sealed interface TaskPrompt {
    val taskId: Long
    val name: String

    data class Password(override val taskId: Long, override val name: String, val wrong: Boolean) : TaskPrompt

    data class Replace(
        override val taskId: Long,
        override val name: String,
        val question: ReplaceQuestion,
    ) : TaskPrompt
}

// A task that ended, for notifications and messages.
data class TaskEvent(val task: TaskState)

// Extractions, tests and restores, parallel when paths don't overlap.
interface TaskRepository {
    val tasks: StateFlow<List<TaskState>>

    // A question the running task waits on.
    val prompt: StateFlow<TaskPrompt?>
    val finished: SharedFlow<TaskEvent>

    // Queues a request; an archive already queued returns that task.
    fun submit(request: TaskRequest, name: String): Long

    // Stops a running task at its next safe point, or dequeues it.
    fun pause(id: Long)

    // Runs a stopped task again; it continues from its journal.
    fun resume(id: Long)

    // Extracts again, numbering names that differ only in case.
    fun keepCaseTwins(id: Long)

    // Turns the task's half-extracted archive back into a normal one.
    fun restore(id: Long): Long?
    fun dismiss(id: Long)
    fun clearFinished()
    fun answerPassword(taskId: Long, password: String?)
    fun answerReplace(taskId: Long, answer: ReplaceAnswer?)

    // Pauses everything, as when the system ends the foreground service.
    fun pauseAll()

    // The task for archive; ids change after a process restart.
    fun idOf(archive: String, fallback: Long = -1): Long? {
        val list = tasks.value
        // The notification's id stays right while the process lives.
        list.firstOrNull { it.id == fallback && it.request.archive == archive }?.let { return it.id }
        return list.lastOrNull { it.request.archive == archive && it.kind == TaskKind.EXTRACT }?.id
    }

    // Returns once the extractions saved by an earlier run are back in [tasks].
    suspend fun awaitRestored() = Unit
}

// Kept between runs: the extractions that were not finished, without passwords.
@Serializable
internal data class SavedTask(
    val request: TaskRequest,
    val name: String,
    val output: String? = null,
    val keepArchive: Boolean = false,
    val filesTotal: Long = 0,
)

class EngineTaskRepository(
    private val backend: EngineBackend,
    private val stateFile: File?,
    private val onActive: (Boolean) -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val maxConcurrent: Int = MAX_CONCURRENT_TASKS,
) : TaskRepository {
    // Whether a copy, move or delete is using a path. Set by the app.
    @Volatile var fileBusy: (TaskState) -> Boolean = { false }

    // A file number for a content:// archive, given up to the engine; set by the app.
    @Volatile var openHeld: (String) -> Int? = { null }

    private val restored = CompletableDeferred<Unit>()

    // Requests a state write; declared before init starts the writer.
    private val saves = Channel<Unit>(Channel.CONFLATED)

    override suspend fun awaitRestored() = restored.await()
    private val ids = AtomicLong(1)
    private val _tasks = MutableStateFlow<List<TaskState>>(emptyList())
    override val tasks: StateFlow<List<TaskState>> = _tasks.asStateFlow()
    private val _prompt = MutableStateFlow<TaskPrompt?>(null)
    override val prompt: StateFlow<TaskPrompt?> = _prompt.asStateFlow()
    private val _finished = MutableSharedFlow<TaskEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val finished: SharedFlow<TaskEvent> = _finished.asSharedFlow()

    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val promptLock = Mutex()

    // Active runs by task id, with native handle and prompt waiters.
    private val running = mutableMapOf<Long, Running>()

    // Kept while the engine winds down, even if the card is gone.
    private class Running(val taskId: Long, @Volatile var task: TaskState) {
        @Volatile var nativeId: Long = -1
        @Volatile var passwordAnswer: CompletableDeferred<String?>? = null
        @Volatile var replaceAnswer: CompletableDeferred<ReplaceAnswer?>? = null
        @Volatile var stopRequested = false
        @Volatile var sawTerminal = false
        val timeLeft = TimeLeft()

        // How long no bytes have come out.
        var stillNanos = 0L
        val done = CompletableDeferred<Unit>()
    }

    init {
        scope.launch {
            try {
                restoreSaved()
            } finally {
                restored.complete(Unit)
            }
            save()
        }
        scope.launch { writer() }
        scope.launch { loop() }
    }

    private fun update(id: Long, f: (TaskState) -> TaskState) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    private fun find(id: Long) = _tasks.value.firstOrNull { it.id == id }

    override fun submit(request: TaskRequest, name: String): Long {
        synchronized(lock) {
            _tasks.value.firstOrNull { it.request.archive == request.archive && it.phase.isActive }?.let { return it.id }
            val id = ids.getAndIncrement()
            val kind = when (request) {
                is TaskRequest.Extract -> TaskKind.EXTRACT
                is TaskRequest.Test -> TaskKind.TEST
                is TaskRequest.Restore -> TaskKind.RESTORE
            }
            val keep = (request as? TaskRequest.Extract)?.keepArchive ?: false
            // Only a run stopped halfway passes on where it was going.
            val previous = _tasks.value.lastOrNull {
                it.request.archive == request.archive && it.kind == kind && it.resumable &&
                    (it.phase == TaskPhase.PAUSED || it.phase == TaskPhase.NO_SPACE || it.phase == TaskPhase.FAILED)
            }
            // Known before the engine says so, so nothing moves the folder in the meantime.
            val output = (request as? TaskRequest.Extract)?.output ?: previous?.output
            // One row per archive: an older entry of the same kind is replaced.
            _tasks.update { list ->
                list.filterNot { it.request.archive == request.archive && it.kind == kind && !it.phase.isActive } +
                    TaskState(
                        id = id,
                        kind = kind,
                        request = request,
                        name = name,
                        keepArchive = keep,
                        output = output,
                        resumable = previous?.resumable ?: false,
                    )
            }
            save()
            kick.trySend(Unit)
            onActive(true)
            return id
        }
    }

    override fun pause(id: Long): Unit = synchronized(lock) {
        val task = find(id) ?: return
        when {
            task.phase == TaskPhase.QUEUED -> {
                // A queued continuation stays one: its journal is still there.
                val halfway = task.kind == TaskKind.EXTRACT &&
                    (task.resumable || File(Archives.journalOf(task.request.archive)).exists())
                update(id) { it.copy(phase = if (halfway) TaskPhase.PAUSED else TaskPhase.CANCELLED, resumable = halfway, finishedAt = now()) }
                save()
                notifyIdle()
            }
            task.phase.isRunning -> {
                val r = running[id] ?: return
                r.stopRequested = true
                // A task that just finished keeps its result.
                update(id) { if (it.phase.isRunning) it.copy(phase = TaskPhase.PAUSING) else it }
                if (r.nativeId >= 0) backend.stop(r.nativeId)
                // A question waiting for an answer is answered with "gave up".
                r.passwordAnswer?.complete(null)
                r.replaceAnswer?.complete(null)
                _prompt.update { current -> if (current?.taskId == id) null else current }
            }
        }
    }

    override fun pauseAll() {
        _tasks.value.filter { it.phase.isActive }.forEach { pause(it.id) }
    }

    override fun resume(id: Long) {
        val task = find(id) ?: return
        if (task.phase.isActive) return
        val request = when (val r = task.request) {
            // Naming the journal's folder again lets an untrusted resume go on.
            is TaskRequest.Extract -> r.copy(output = task.output ?: r.output, here = if (task.output != null) false else r.here)
            else -> r
        }
        val next = submit(request, task.name)
        // The new task counts files from the start of the archive too.
        if (task.filesTotal > 0) update(next) { it.copy(filesTotal = task.filesTotal) }
    }

    override fun keepCaseTwins(id: Long) {
        val task = find(id) ?: return
        if (task.phase.isActive) return
        val request = task.request as? TaskRequest.Extract ?: return
        submit(request.copy(keepCaseTwins = true), task.name)
    }

    override fun restore(id: Long): Long? {
        val task = find(id) ?: return null
        if (task.phase.isActive) return null
        // A password typed for the extraction serves the restore too.
        val extract = task.request as? TaskRequest.Extract
        return submit(TaskRequest.Restore(task.request.archive, extract?.password, heldName = extract?.heldName), task.name)
    }

    override fun dismiss(id: Long) {
        val task = find(id) ?: return
        if (task.phase.isActive) return
        _tasks.update { list -> list.filterNot { it.id == id } }
        save()
    }

    override fun clearFinished() {
        _tasks.update { list -> list.filter { it.phase.isActive || it.canResume && it.resumable } }
        save()
    }

    override fun answerPassword(taskId: Long, password: String?) {
        val r = synchronized(lock) { running[taskId] } ?: return
        _prompt.update { current -> if (current?.taskId == taskId) null else current }
        r.passwordAnswer?.complete(password)
    }

    override fun answerReplace(taskId: Long, answer: ReplaceAnswer?) {
        val r = synchronized(lock) { running[taskId] } ?: return
        _prompt.update { current -> if (current?.taskId == taskId) null else current }
        r.replaceAnswer?.complete(answer)
    }

    private suspend fun loop() {
        while (scope.isActive) {
            // Picked and marked running at once, so pause can't fall between.
            val batch = synchronized(lock) {
                buildList {
                    while (running.size < maxConcurrent) {
                        // The archive stays busy until the engine has really ended.
                        val activeTasks = running.values.map { find(it.taskId) ?: it.task }
                        val next = _tasks.value.firstOrNull { candidate ->
                            candidate.phase == TaskPhase.QUEUED && activeTasks.none { conflictsWith(candidate, it) }
                        } ?: break
                        val r = Running(next.id, next)
                        running[next.id] = r
                        update(next.id) { it.copy(phase = TaskPhase.CHECKING, startedAt = now(), message = null, detail = null, interrupted = false, speed = 0, etaSeconds = null) }
                        add(next to r)
                    }
                }
            }
            if (batch.isNotEmpty()) {
                onActive(true)
                for ((task, r) in batch) {
                    scope.launch { run(task, r) }
                }
            } else {
                notifyIdle()
            }
            kick.receive()
        }
    }

    private fun conflictsWith(candidate: TaskState, active: TaskState): Boolean {
        if (samePath(candidate.request.archive, active.request.archive)) return true
        if (mergesWith(candidate.request, active.request)) return true
        val outA = dedicatedOutput(candidate)
        val outB = dedicatedOutput(active)
        if (outA != null && outB != null && (withinPath(outA, outB) || withinPath(outB, outA))) return true
        if (outA != null && withinPath(active.request.archive, outA)) return true
        if (outB != null && withinPath(candidate.request.archive, outB)) return true
        return false
    }

    // Archives merged into one folder take turns, even in the folder they are in.
    private fun mergesWith(a: TaskRequest, b: TaskRequest): Boolean {
        if (a !is TaskRequest.Extract || b !is TaskRequest.Extract || !a.merge || !b.merge) return false
        val (outA, outB) = (a.output ?: return false) to (b.output ?: return false)
        return samePath(outA, outB)
    }

    private fun dedicatedOutput(task: TaskState): String? = when (val req = task.request) {
        is TaskRequest.Extract -> {
            val out = task.output ?: req.output
            val parent = File(req.archive).parent
            when {
                out != null && (parent == null || !samePath(out, parent)) -> out
                req.writes != null -> req.writes
                else -> null
            }
        }
        is TaskRequest.Restore -> {
            val out = task.output
            val parent = File(req.archive).parent
            if (out != null && (parent == null || !samePath(out, parent))) out else null
        }
        is TaskRequest.Test -> null
    }

    private fun notifyIdle() {
        if (_tasks.value.none { it.phase.isActive }) onActive(false)
    }

    private suspend fun run(task: TaskState, r: Running) {
        try {
            if (fileBusy(find(task.id) ?: task)) {
                update(task.id) {
                    it.copy(
                        phase = TaskPhase.FAILED,
                        message = "A copy, move or delete is working on this archive or its folder. Run it again once that is done.",
                        detail = ErrorDetail("fileBusy"),
                        finishedAt = now(),
                    )
                }
                return
            }
            val listener = Listener(r)
            val request = find(task.id)?.request ?: task.request
            val sent = if (Archives.isHeld(request.archive)) {
                val fd = withContext(Dispatchers.IO) { openHeld(request.archive) }
                if (fd == null) {
                    update(task.id) {
                        it.copy(phase = TaskPhase.FAILED, message = HELD_GONE, detail = ErrorDetail("heldGone"), finishedAt = now())
                    }
                    return
                }
                request.withHeldFd(fd)
            } else {
                request
            }
            val started = withContext(Dispatchers.IO) { backend.start(sent, listener) }
            started.onFailure { e ->
                update(task.id) { it.copy(phase = TaskPhase.FAILED, message = e.message, finishedAt = now()) }
                return
            }
            r.nativeId = started.getOrThrow()
            // A pause asked for before the engine had an id.
            if (r.stopRequested) backend.stop(r.nativeId)
            val poller = scope.launch { poll(r) }
            r.done.await()
            poller.cancelAndJoin()
            sample(r, final = true)
            backend.free(r.nativeId)
            _prompt.update { current -> if (current?.taskId == task.id) null else current }
            if (!r.sawTerminal) {
                update(task.id) {
                    if (r.stopRequested) {
                        it.copy(phase = TaskPhase.PAUSED, finishedAt = now())
                    } else {
                        it.copy(phase = TaskPhase.FAILED, message = "The task stopped without saying why. Run it again to continue.", detail = ErrorDetail("stoppedUnexplained"), finishedAt = now())
                    }
                }
            }
        } finally {
            synchronized(lock) { running.remove(task.id) }
            _prompt.update { current -> if (current?.taskId == task.id) null else current }
            finish(task.id)
            kick.trySend(Unit)
            notifyIdle()
        }
    }

    private suspend fun finish(id: Long) {
        val task = find(id)
        if (task != null) {
            if (task.kind == TaskKind.EXTRACT && !task.phase.isSuccess) {
                // Whether a journal is left decides between "continue" and "start over".
                val record = withContext(Dispatchers.IO) { backend.progressOf(task.request.archive).getOrNull() }
                // A drive taken out keeps its run; its journal is unreadable, not gone.
                val away = record == null && task.resumable && withContext(Dispatchers.IO) { Archives.driveGone(task.request.archive) }
                update(id) { it.copy(resumable = record != null || away, output = it.output ?: record?.output) }
            }
            _finished.tryEmit(TaskEvent(find(id) ?: task))
        }
        save()
    }

    private suspend fun poll(r: Running) {
        var last = System.nanoTime()
        var lastDone = -1L
        while (scope.isActive) {
            delay(250)
            val now = System.nanoTime()
            sample(r, final = false, elapsedNanos = now - last, lastDone = lastDone)?.let { lastDone = it }
            last = now
        }
    }

    // Reads the counters; returns bytes done.
    private fun sample(r: Running, final: Boolean, elapsedNanos: Long = 0, lastDone: Long = -1): Long? {
        if (r.nativeId < 0) return null
        val p = backend.progress(r.nativeId)
        if (p.size < 6) return null
        val (done, total, archive, read, readTotal) = listOf(p[0], p[1], p[2], p[3], p[4])
        // Files left when this run began, and how many of them are out.
        val filesLeft = p.getOrElse(6) { 0 }
        val filesOut = p.getOrElse(7) { 0 }
        r.stillNanos = if (done == lastDone) r.stillNanos + elapsedNanos else 0
        val stuck = !final && r.stillNanos >= STEP_AFTER_NANOS
        val step = if (stuck) EngineStep.entries.getOrNull(p.getOrElse(8) { 0 }.toInt() - 1) else null
        update(r.taskId) { t ->
            val filesTotal = if (t.filesTotal >= filesLeft && t.filesTotal > 0) t.filesTotal else filesLeft
            val speed = if (t.waitingFor != null) {
                0
            } else if (!final && lastDone >= 0 && elapsedNanos > 0 && t.phase != TaskPhase.CHECKING) {
                val instant = ((done - lastDone).coerceAtLeast(0) * 1_000_000_000L) / elapsedNanos
                if (t.speed == 0L) instant else (t.speed * 7 + instant * 3) / 10
            } else {
                t.speed
            }
            val eta = if (final || t.phase != TaskPhase.WORKING || t.waitingFor != null) null else r.timeLeft.update(System.nanoTime(), done, total)
            t.copy(
                bytesDone = done,
                bytesTotal = total,
                archiveLeft = archive,
                readDone = read,
                readTotal = readTotal,
                speed = speed,
                etaSeconds = eta,
                step = if (t.phase == TaskPhase.WORKING || t.phase == TaskPhase.PAUSING) step else null,
                filesTotal = filesTotal,
                filesDone = if (filesLeft > 0) filesTotal - filesLeft + filesOut else t.filesDone,
            )
        }
        return done
    }

    private fun apply(r: Running, update: EngineUpdate) {
        val id = r.taskId
        if (update !is EngineUpdate.WaitingForSpace) update(id) { if (it.waitingFor != null) it.copy(waitingFor = null) else it }
        when (update) {
            EngineUpdate.Checking -> update(id) { it.copy(phase = if (it.phase == TaskPhase.PAUSING) it.phase else TaskPhase.CHECKING) }
            is EngineUpdate.Unlocked -> update(id) { t ->
                // Kept in memory only, so a pause and resume doesn't ask again.
                val req = when (val q = t.request) {
                    is TaskRequest.Extract -> q.copy(password = update.password)
                    is TaskRequest.Test -> q.copy(password = update.password)
                    is TaskRequest.Restore -> q.copy(password = update.password)
                }
                t.copy(request = req)
            }
            is EngineUpdate.Planned -> update(id) { it.copy(plan = update.plan) }
            is EngineUpdate.NoSpace -> {
                r.sawTerminal = true
                update(id) { it.copy(phase = TaskPhase.NO_SPACE, plan = update.plan, finishedAt = now()) }
            }
            EngineUpdate.Verifying -> update(id) { it.copy(phase = if (it.phase == TaskPhase.PAUSING) it.phase else TaskPhase.VERIFYING) }
            is EngineUpdate.Working -> update(id) {
                it.copy(
                    phase = if (it.phase == TaskPhase.PAUSING) it.phase else TaskPhase.WORKING,
                    output = update.output,
                    keepArchive = update.keep,
                    solidBlock = update.block,
                    savesProgress = update.saves,
                    resumable = true,
                )
            }
            is EngineUpdate.WaitingForSpace -> update(id) { it.copy(waitingFor = update.missing, speed = 0, etaSeconds = null) }
            EngineUpdate.Paused -> {
                r.sawTerminal = true
                update(id) { it.copy(phase = TaskPhase.PAUSED, finishedAt = now(), resumable = true) }
            }
            is EngineUpdate.Extracted -> {
                r.sawTerminal = true
                update(id) {
                    it.copy(
                        phase = TaskPhase.EXTRACTED,
                        request = it.request.withoutPassword(),
                        output = update.output,
                        keepArchive = update.keep,
                        resumable = false,
                        finishedAt = now(),
                        etaSeconds = null,
                    )
                }
            }
            is EngineUpdate.Tested -> {
                r.sawTerminal = true
                update(id) { it.copy(phase = TaskPhase.TESTED, request = it.request.withoutPassword(), entries = update.entries, finishedAt = now()) }
            }
            is EngineUpdate.Restored -> {
                r.sawTerminal = true
                update(id) {
                    it.copy(
                        phase = TaskPhase.RESTORED,
                        request = it.request.withoutPassword(),
                        entries = update.entries,
                        output = update.output,
                        kept = update.kept,
                        setAside = update.setAside,
                        changed = update.changed,
                        unchecked = update.unchecked,
                        leftNames = update.leftNames,
                        resumable = false,
                        finishedAt = now(),
                    )
                }
                // The extraction it undid is no longer resumable.
                _tasks.update { list ->
                    list.filterNot { it.id != id && it.kind == TaskKind.EXTRACT && it.request.archive == find(id)?.request?.archive && !it.phase.isActive }
                }
            }
            is EngineUpdate.Failed -> {
                r.sawTerminal = true
                update(id) {
                    it.copy(
                        // A very early Pause still ends as paused.
                        phase = if (r.stopRequested) TaskPhase.PAUSED else TaskPhase.FAILED,
                        message = update.message,
                        detail = update.detail,
                        resumable = update.resumable,
                        finishedAt = now(),
                    )
                }
            }
        }
    }

    private inner class Listener(private val r: Running) : NativeListener {
        override fun onUpdate(json: String) {
            val update = runCatching { EngineJson.decodeFromString(EngineUpdate.serializer(), json) }.getOrNull() ?: return
            apply(r, update)
        }

        override fun askPassword(wrong: Boolean): String? {
            if (r.stopRequested) return null
            val answer = CompletableDeferred<String?>()
            r.passwordAnswer = answer
            return try {
                // This is the engine's own thread, never the main thread.
                runBlocking {
                    promptLock.withLock {
                        if (r.stopRequested || answer.isCompleted) return@withLock null
                        _prompt.value = TaskPrompt.Password(r.taskId, find(r.taskId)?.name.orEmpty(), wrong)
                        try {
                            answer.await()
                        } finally {
                            _prompt.update { current -> if (current?.taskId == r.taskId) null else current }
                        }
                    }
                }
            } finally {
                r.passwordAnswer = null
            }
        }

        override fun confirmReplace(json: String): String? {
            if (r.stopRequested) return null
            val question = runCatching { EngineJson.decodeFromString(ReplaceQuestion.serializer(), json) }.getOrNull() ?: return null
            val answer = CompletableDeferred<ReplaceAnswer?>()
            r.replaceAnswer = answer
            val got = try {
                runBlocking {
                    promptLock.withLock {
                        if (r.stopRequested || answer.isCompleted) return@withLock null
                        _prompt.value = TaskPrompt.Replace(r.taskId, find(r.taskId)?.name.orEmpty(), question)
                        try {
                            answer.await()
                        } finally {
                            _prompt.update { current -> if (current?.taskId == r.taskId) null else current }
                        }
                    }
                }
            } finally {
                r.replaceAnswer = null
            }
            return got?.let { EngineJson.encodeToString(ReplaceAnswer.serializer(), it) }
        }

        override fun onFinished() {
            r.done.complete(Unit)
        }
    }

    // Requests a state write; one writer writes the latest, in order.
    private fun save() {
        if (stateFile != null) saves.trySend(Unit)
    }

    private suspend fun writer() {
        val file = stateFile ?: return
        // Writing before saved tasks load would wipe them.
        restored.await()
        for (unused in saves) {
            val keep = _tasks.value.filter {
                it.kind == TaskKind.EXTRACT && (it.phase.isActive || it.phase == TaskPhase.PAUSED || it.phase == TaskPhase.NO_SPACE || (it.phase == TaskPhase.FAILED && it.resumable))
            }.map { t ->
                val req = (t.request as TaskRequest.Extract).copy(password = null)
                SavedTask(req, t.name, t.output, t.keepArchive, t.filesTotal)
            }
            withContext(Dispatchers.IO) {
                runCatching {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.path + ".tmp")
                    tmp.writeText(EngineJson.encodeToString(ListSerializer(SavedTask.serializer()), keep))
                    // Replaces in one step, so a reader never finds the file missing.
                    java.nio.file.Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                }
            }
        }
    }

    private suspend fun restoreSaved() {
        val file = stateFile ?: return
        val saved = withContext(Dispatchers.IO) {
            runCatching { EngineJson.decodeFromString(ListSerializer(SavedTask.serializer()), file.readText()) }.getOrDefault(emptyList())
        }
        val found = saved.mapNotNull { s ->
            val record = withContext(Dispatchers.IO) { backend.progressOf(s.request.archive).getOrNull() }
                ?: if (withContext(Dispatchers.IO) { Archives.driveGone(s.request.archive) }) {
                    JournalRecord(output = s.output.orEmpty(), keep = s.keepArchive, totalSize = 0, format = "")
                } else {
                    return@mapNotNull null
                }
            TaskState(
                id = ids.getAndIncrement(),
                kind = TaskKind.EXTRACT,
                request = s.request,
                name = s.name,
                phase = TaskPhase.PAUSED,
                output = record.output,
                keepArchive = record.keep,
                bytesTotal = record.totalSize,
                bytesDone = record.bytesDone,
                filesTotal = s.filesTotal,
                resumable = true,
                interrupted = true,
                savedBefore = record.saved,
                message = null,
            )
        }
        if (found.isNotEmpty()) {
            _tasks.update { list -> found.filter { f -> list.none { it.request.archive == f.request.archive } } + list }
        }
    }

    private fun now() = System.currentTimeMillis()

    private fun TaskRequest.withHeldFd(fd: Int): TaskRequest = when (this) {
        is TaskRequest.Extract -> copy(heldFd = fd)
        is TaskRequest.Restore -> copy(heldFd = fd)
        is TaskRequest.Test -> this
    }

    // A finished task needs no password, so it isn't kept in memory.
    private fun TaskRequest.withoutPassword(): TaskRequest = when (this) {
        is TaskRequest.Extract -> copy(password = null)
        is TaskRequest.Test -> copy(password = null)
        is TaskRequest.Restore -> copy(password = null)
    }

    companion object {
        private const val HELD_GONE = "Hatch can no longer read this file. Share or open it with Hatch again from the app it came from."
        const val MAX_CONCURRENT_TASKS = 3

        // Shorter stops are part of every batch and would only flicker.
        private const val STEP_AFTER_NANOS = 1_000_000_000L

        // Shared storage ignores case, so its paths compare without it.
        private fun normalizePath(path: String): String =
            File(path).absolutePath.replace('\\', '/').trimEnd('/').let { if (it.startsWith("/storage/")) it.lowercase(java.util.Locale.ROOT) else it }

        private fun samePath(a: String, b: String): Boolean =
            normalizePath(a) == normalizePath(b)

        private fun withinPath(path: String, root: String): Boolean {
            val p = normalizePath(path)
            val r = normalizePath(root)
            return p == r || p.startsWith("$r/")
        }
    }
}

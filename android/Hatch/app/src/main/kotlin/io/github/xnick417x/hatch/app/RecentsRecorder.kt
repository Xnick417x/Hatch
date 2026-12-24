package io.github.xnick417x.hatch.app

import io.github.xnick417x.hatch.data.ExtractedSpan
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.PackResume
import io.github.xnick417x.hatch.files.resultPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// Puts an extraction's folder and a new archive in Recents, not their files.
internal class RecentsRecorder(
    private val scope: CoroutineScope,
    private val tasks: TaskRepository,
    private val operations: OperationsRepository,
    private val places: PlacesRepository,
    // Lets a continued run find the folder its first run made.
    private val runs: RunSnapshots? = null,
    // Asks Android to list files now, not whenever it gets to them.
    private val scan: (List<String>) -> Unit = {},
) {
    // What the destination held before each run, to find the folder it made.
    private val before = ConcurrentHashMap<Long, Pair<String, Set<String>>>()

    fun start() {
        scope.launch {
            tasks.tasks.collect { list ->
                list.filter { it.request is TaskRequest.Extract && !before.containsKey(it.id) && !it.phase.isDone() }
                    .forEach { t -> snapshot(t) }
            }
        }
        scope.launch {
            tasks.finished.collect { event ->
                val t = event.task
                val taken = if (t.phase.isDone()) before.remove(t.id) else before[t.id]
                if (t.request is TaskRequest.Restore && t.phase == TaskPhase.RESTORED) {
                    withContext(Dispatchers.IO) { runs?.drop(t.request.archive) }
                }
                if (t.request !is TaskRequest.Extract || t.phase != TaskPhase.EXTRACTED) return@collect
                val output = t.output ?: return@collect
                val folder = withContext(Dispatchers.IO) {
                    rootOf(output, taken, t.request as TaskRequest.Extract).also { runs?.drop(t.request.archive) }
                }
                val from = t.startedAt ?: t.createdAt
                val to = (t.finishedAt ?: System.currentTimeMillis()) + SCAN_GRACE
                runCatching {
                    places.recordExtraction(ExtractedSpan(folder, from, to))
                    places.recordRecent(folder, isArchive = false)
                }
            }
        }
        scope.launch {
            operations.finished.collect { op ->
                when (val o = op.operation) {
                    is FileOperation.Compress -> if (op.status == OperationStatus.DONE && o.resume != PackResume.RESTORE) {
                        val made = withContext(Dispatchers.IO) { o.resultPath() }
                        runCatching { places.recordRecent(made, isArchive = true) }
                    }
                    is FileOperation.Copy -> placed(op, o.sources, o.destination)
                    is FileOperation.Move -> placed(op, o.sources, o.destination)
                    else -> Unit
                }
            }
        }
    }

    // A copy or move makes no new files for Recents; it leaves them out.
    private suspend fun placed(op: OperationState, sources: List<String>, destination: String) {
        if (op.status == OperationStatus.CANCELLED && op.itemsDone == 0) return
        if (!destination.startsWith("/") || sources.isEmpty()) return
        val created = sources.map { File(destination, File(it).name) }
        val made = if (sources.size > MAX_ITEM_SPANS) listOf(destination) else created.map { it.path }
        val from = op.startedAt ?: System.currentTimeMillis()
        val to = (op.finishedAt ?: System.currentTimeMillis()) + SCAN_GRACE
        runCatching { made.forEach { places.recordExtraction(ExtractedSpan(it, from, to)) } }
        val files = withContext(Dispatchers.IO) {
            created.asSequence()
                .flatMap { f -> f.walkTopDown().onEnter { !it.name.startsWith(".") }.filter { it.isFile } }
                .take(MAX_SCAN)
                .map { it.path }
                .toList()
        }
        if (files.isNotEmpty()) runCatching { scan(files) }
    }

    private suspend fun snapshot(t: TaskState) {
        val request = t.request as TaskRequest.Extract
        val dir = request.output ?: File(request.archive).parent ?: return
        before[t.id] = dir to emptySet()
        before[t.id] = withContext(Dispatchers.IO) {
            // A continued run uses what its first run saw, not the folder it already made.
            val resumed = File(Archives.journalOf(request.archive)).exists()
            val saved = if (resumed) runs?.load(request.archive) else null
            saved ?: (dir to (File(dir).list()?.toSet() ?: emptySet())).also {
                if (!resumed) runs?.save(request.archive, it.first, it.second)
            }
        }
    }

    // The archive's one top folder if it made one, else where it went.
    private fun rootOf(output: String, taken: Pair<String, Set<String>>?, request: TaskRequest.Extract): String {
        request.writes?.let { w -> if (File(w).isDirectory) return w }
        val (dir, names) = taken ?: return output
        if (File(dir).canonicalPath != File(output).canonicalPath) return output
        val made = File(output).listFiles()?.filter { it.name !in names && !it.name.startsWith(".") }.orEmpty()
        return made.singleOrNull()?.takeIf { it.isDirectory }?.path ?: output
    }

    private fun TaskPhase.isDone() = this == TaskPhase.EXTRACTED || this == TaskPhase.FAILED || this == TaskPhase.CANCELLED

    private companion object {
        // Android can list new files minutes after the work ends.
        const val SCAN_GRACE = 15 * 60 * 1000L
        const val MAX_ITEM_SPANS = 10
        const val MAX_SCAN = 20_000
    }
}

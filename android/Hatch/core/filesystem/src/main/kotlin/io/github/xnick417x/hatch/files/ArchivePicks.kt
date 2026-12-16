package io.github.xnick417x.hatch.files

import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.ArchivePick
import io.github.xnick417x.hatch.engine.EngineBackend
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Items copied out of an archive; read again from it when they are pasted.
data class ArchivePicks(
    val archive: String,
    val password: String?,
    // The encoding a ZIP's names were read in; null lets the engine guess.
    val names: String?,
    val items: List<ArchiveEntry>,
) {
    val totalBytes: Long get() = items.sumOf { it.size }

    // Writes the items into [dir] under free names; the archive stays as it is.
    fun extractInto(backend: EngineBackend, dir: File, opId: Long = 0L, reads: Long = 0L): Result<List<File>> = runCatching {
        val handle = backend.openNamed(archive, password, names, reads).getOrThrow().handle
        try {
            val targets = freeTargets(items, dir)
            val picks = items.mapIndexed { i, it -> ArchivePick(it.path, targets[i].path) }
            backend.extractSelected(handle, picks, opId).onFailure {
                // Only empty folders: delete() refuses one with files in it.
                targets.forEach { t -> t.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() } }
            }.getOrThrow()
            targets
        } finally {
            backend.close(handle)
        }
    }

    // Extracts into the cache and hands the files to [send], for storage without paths.
    suspend fun <T> throughCache(backend: EngineBackend, cacheDir: File, send: suspend (List<String>) -> Result<T>): Result<T> {
        val dir = File(cacheDir, "archive_paste/${UUID.randomUUID()}")
        return try {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                extractInto(backend, dir)
            }.fold(onSuccess = { made -> send(made.map { it.path }) }, onFailure = { Result.failure(it) })
        } finally {
            runCatching { dir.deleteRecursively() }
        }
    }
}

// One plain name, so "/" or ".." can't escape the folder.
fun safeEntryName(name: String): String {
    val leaf = name.replace('\\', '/').trimEnd('/').substringAfterLast('/').replace("\u0000", "")
    return if (leaf.isBlank() || leaf == "." || leaf == "..") "entry" else leaf
}

// Drops items that lie inside another picked folder.
fun outermost(entries: List<ArchiveEntry>): List<ArchiveEntry> {
    val folders = entries.filter { it.dir }.mapTo(HashSet()) { it.path }
    return entries.distinctBy { it.path }.filter { e ->
        generateSequence(e.path.substringBeforeLast('/', "")) { it.substringBeforeLast('/', "") }
            .takeWhile { it.isNotEmpty() }
            .none { it in folders }
    }
}

// A free path in [dir] for each item; two items never share one.
fun freeTargets(items: List<ArchiveEntry>, dir: File): List<File> {
    val taken = HashSet<String>()
    return items.map { e ->
        val name = safeEntryName(e.name)
        val dot = if (e.dir) name.length else name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var target = File(dir, name)
        var n = 2
        while (target.exists() || !taken.add(target.name.lowercase(Locale.ROOT))) {
            target = File(dir, "${name.substring(0, dot)} (${n++})${name.substring(dot)}")
        }
        target
    }
}

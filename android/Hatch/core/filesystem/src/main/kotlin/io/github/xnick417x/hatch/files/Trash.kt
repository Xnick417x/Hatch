package io.github.xnick417x.hatch.files

import io.github.xnick417x.hatch.engine.Archives
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class TrashItem(
    val id: String,
    val name: String,
    val originalPath: String,
    // Where it sits in the trash now.
    val storedPath: String,
    val deletedAt: Long,
    val size: Long,
    val isDirectory: Boolean,
)

// A trash folder per volume, so trashing is a free rename.
class TrashRepository(private val volumes: VolumeRepository) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _items = MutableStateFlow<List<TrashItem>>(emptyList())
    val items: StateFlow<List<TrashItem>> = _items.asStateFlow()

    private fun rootFor(path: String): File? {
        val volume = volumes.volumeOf(path) ?: return null
        return File(volume.path, TRASH_DIR)
    }

    // Whether [path] can go to the trash, rather than only be deleted.
    fun supports(path: String): Boolean = rootFor(path) != null && !path.contains("/$TRASH_DIR/")

    fun put(file: File): Result<TrashItem> = runCatching {
        if (!file.exists()) throw IOException(Words.get(R.string.files_err_trash_gone))
        val root = rootFor(file.path) ?: throw IOException(Words.get(R.string.files_err_trash_none))
        val files = File(root, "files").apply { mkdirs() }
        val info = File(root, "info").apply { mkdirs() }
        File(root, ".nomedia").let { if (!it.exists()) runCatching { it.createNewFile() } }
        val id = UUID.randomUUID().toString()
        val stored = File(files, id)
        val size = if (file.isDirectory) {
            file.walkTopDown().onEnter { !LocalOperationsRepository.isLink(it) }.filter { it.isFile }.sumOf { it.length() }
        } else {
            file.length()
        }
        val item = TrashItem(id, file.name, file.path, stored.path, System.currentTimeMillis(), size, file.isDirectory)
        // Record written before the move, so no file goes unfindable.
        val record = File(info, "$id.json")
        val tmp = File(info, "$id.json.tmp")
        tmp.writeText(json.encodeToString(TrashItem.serializer(), item))
        if (!tmp.renameTo(record)) {
            tmp.delete()
            throw IOException(Words.get(R.string.files_err_trash_write))
        }
        if (!file.renameTo(stored)) {
            record.delete()
            throw IOException(Words.get(R.string.files_err_trash_move))
        }
        // Progress files go along, so a restore brings it back whole.
        Archives.progressSuffixes.forEach { suffix ->
            val side = File(file.path + suffix)
            if (side.exists()) side.renameTo(File(files, id + suffix))
        }
        _items.value = _items.value + item
        item
    }

    fun restore(item: TrashItem, target: File): Result<Unit> = runCatching {
        target.parentFile?.mkdirs()
        if (!File(item.storedPath).renameTo(target)) throw IOException(Words.get(R.string.files_err_trash_back))
        Archives.progressSuffixes.forEach { suffix ->
            val side = File(item.storedPath + suffix)
            if (side.exists()) side.renameTo(File(target.path + suffix))
        }
        forget(item)
    }

    fun forget(item: TrashItem) {
        val root = File(item.storedPath).parentFile?.parentFile ?: return
        File(root, "info/${item.id}.json").delete()
        Archives.progressSuffixes.forEach { File(item.storedPath + it).delete() }
        _items.value = _items.value.filterNot { it.id == item.id }
    }

    // Reads every volume's trash.
    suspend fun refresh(): List<TrashItem> = withContext(Dispatchers.IO) {
        val found = volumes.volumes.value
            .filter { it.kind != VolumeKind.SYSTEM }
            .flatMap { v ->
                val info = File(v.path, "$TRASH_DIR/info")
                val trashFiles = runCatching { File(v.path, "$TRASH_DIR/files").canonicalFile }.getOrNull()
                info.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
                    runCatching { json.decodeFromString(TrashItem.serializer(), f.readText()) }.getOrNull()
                        // The id names its own record, so a crafted one can't point elsewhere.
                        ?.takeIf { item -> item.id == f.name.removeSuffix(".json") }
                        // Emptying deletes only what really sits in the trash folder.
                        ?.takeIf { item -> runCatching { File(item.storedPath).parentFile?.canonicalFile }.getOrNull() == trashFiles }
                        ?.takeIf { File(it.storedPath).exists() }
                }
            }
            .sortedByDescending { it.deletedAt }
        _items.value = found
        found
    }

    // Items older than [days], for the clean up that runs when the app starts.
    fun expired(days: Int): List<TrashItem> {
        val cutoff = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
        return _items.value.filter { it.deletedAt < cutoff }
    }

    companion object {
        const val TRASH_DIR = ".HatchTrash"
    }
}

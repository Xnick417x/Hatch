package io.github.xnick417x.hatch.files

import io.github.xnick417x.hatch.engine.Archives
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// Finds half-extracted archives, which must stay with their files.
object HalfExtracted {
    private const val JOURNAL = ".hatchzip"
    private const val PACK_JOURNAL = ".hatchzip-pack"

    // Whether file is part of a half-extracted set.
    fun isArchive(file: File): Boolean {
        if (!file.isFile) return false
        if (File(Archives.journalOf(file.path)).exists() || Archives.stoppedZip(file.path) != null) return true
        if (!Archives.isVolume(file.name)) return false
        val journals = file.parentFile?.listFiles { f -> f.isFile && f.name.endsWith(JOURNAL) } ?: return false
        return journals.any { j ->
            val primary = j.name.removeSuffix(JOURNAL)
            File(j.parentFile, primary).exists() && inSet(primary, file.name)
        }
    }

    // As isArchive, from the [journals] in the file's folder and whether a file is there.
    suspend fun isArchive(path: String, journals: Collection<String>, exists: suspend (String) -> Boolean): Boolean {
        if (Archives.journalOf(path) in journals) return true
        if (path.endsWith(Archives.PACKING) && path.removeSuffix(Archives.PACKING) + PACK_JOURNAL in journals) return true
        val name = path.substringAfterLast('/')
        if (!Archives.isVolume(name)) return false
        return journals.any { it.endsWith(JOURNAL) && inSet(it.removeSuffix(JOURNAL).substringAfterLast('/'), name) && exists(it.removeSuffix(JOURNAL)) }
    }

    // Whether file holds its set's journal, so trash takes it too.
    fun carriesJournal(file: File): Boolean = File(Archives.journalOf(file.path)).exists()

    // Whether name belongs to the archive at primary, by naming scheme.
    fun inSet(primary: String, name: String): Boolean {
        if (name.equals(primary, ignoreCase = true)) return true
        if (Archives.progressSuffixes.any { name.equals(primary + it, ignoreCase = true) }) return true
        val i = RegexOption.IGNORE_CASE
        fun volumes(stem: String, pattern: String) = Regex("^" + Regex.escape(stem) + pattern + "$", i).matches(name)
        Regex("""^(.+)\.\d{3,}$""").find(primary)?.let { return volumes(it.groupValues[1], """\.\d{3,}""") }
        Regex("""^(.+)\.part\d+\.rar$""", i).find(primary)?.let { return volumes(it.groupValues[1], """\.part\d+\.rar""") }
        Regex("""^(.+)\.rar$""", i).find(primary)?.let { return volumes(it.groupValues[1], """\.r\d\d""") }
        Regex("""^(.+)\.zip$""", i).find(primary)?.let { return volumes(it.groupValues[1], """\.z\d\d""") }
        return false
    }

    // Whether a live journal is inside dir; unsure answers yes.
    fun within(dir: File, limit: Int = 50_000): Boolean {
        var seen = 0
        val queue = ArrayDeque<File>()
        queue.add(dir)
        while (queue.isNotEmpty()) {
            val children = queue.removeFirst().listFiles() ?: continue
            for (c in children) {
                if (++seen > limit) return true
                if (c.isFile && Archives.stoppedZip(c.path) != null) return true
                if (c.isFile && c.name.endsWith(JOURNAL) && matters(c)) return true
                if (c.isDirectory && !LocalOperationsRepository.isLink(c)) queue.add(c)
            }
        }
        return false
    }

    // A journal matters while its run is unfinished, archive or not.
    private fun matters(journal: File): Boolean {
        if (File(journal.parentFile, journal.name.removeSuffix(JOURNAL)).exists()) return true
        return unfinished(runCatching { journal.readText() }.getOrNull())
    }

    // Whether a journal's text is of a run that still needs it; unsure answers yes.
    fun unfinished(text: String?): Boolean {
        val record = runCatching { Json.parseToJsonElement(text!!).jsonObject }.getOrNull() ?: return true
        val done = record["done"]?.jsonPrimitive?.booleanOrNull ?: false
        val committed = record["committed_len"]?.jsonPrimitive?.longOrNull
        return !(done || committed == 0L)
    }
}

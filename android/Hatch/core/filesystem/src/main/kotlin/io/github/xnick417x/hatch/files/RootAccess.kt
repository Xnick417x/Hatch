package io.github.xnick417x.hatch.files

import io.github.xnick417x.hatch.engine.Archives
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.deleteRecursively
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Other apps' folders in Android/data and Android/obb, reached through Shizuku.
object RootAccess {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    // Whether Shizuku is on, running and allowed.
    var shizuku: Boolean
        get() = _connected.value
        set(value) {
            _connected.value = value
            if (!value) RootShell.stop()
        }

    // A folder the app and Shizuku's shell can both use; set by FilesGraph.
    @Volatile
    internal var sharedWork: File? = null

    // Whether [path] can be read and changed through Shizuku.
    fun reaches(path: String): Boolean = shizuku && LocalFileRepository.isOtherAppsData(File(path))

    // Whether Shizuku can help read [path]: those folders, and system ones to look in.
    fun reads(path: String): Boolean = reaches(path) || shizuku && isSystem(path)

    // Outside shared storage, and not an app's private data, which stays closed.
    internal fun isSystem(path: String): Boolean = normalize(path).let { !SHARED.matches(it) && !PRIVATE.matches(it) }

    // Bigger files are not copied out to be opened, so a tap can't fill the cache.
    const val MAX_COPY_BYTES: Long = 256L * 1024 * 1024
    private const val MAX_JOURNAL = 4 shl 20

    // Reading.

    // The entries of [path], hidden ones only with [showHidden].
    suspend fun list(path: String, showHidden: Boolean): Result<List<FileItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val r = RootShell.call(listScript(path))
            if (r.status == MISSING) throw IOException(Words.get(R.string.files_err_folder_gone))
            if (r.status == DENIED) throw SecurityException(Words.get(R.string.files_err_no_read))
            if (!r.ok) throw IOException(r.output.lineSequence().lastOrNull { it.isNotBlank() } ?: Words.get(R.string.files_read_failed_named, nameOfPath(path)))
            r.output.lineSequence().mapNotNull { parseEntry(path, it) }
                .filter { showHidden || (!it.isHidden && !Archives.isSideFile(it.name)) }
                .toList()
        }
    }

    // One file or folder read through Shizuku, or null when it doesn't exist.
    suspend fun stat(path: String): FileItem? = lookup(path).getOrNull()

    // As [stat], but fails when Shizuku gives no answer: only null means nothing is there.
    suspend fun lookup(path: String): Result<FileItem?> = withContext(Dispatchers.IO) {
        runCatching {
            val norm = normalize(path)
            if (norm == "/") return@runCatching FileItem("/", "/", true, 0, 0, false, false, true, false, FileKind.FOLDER)
            val parent = parentPath(norm) ?: return@runCatching null
            val r = RootShell.call(statScript(parent, nameOfPath(norm)), timeoutMs = 20_000)
            if (r.status == MISSING) return@runCatching null
            val failed = Words.get(R.string.files_read_failed_named, nameOfPath(norm))
            if (!r.ok) throw IOException(failure(r, failed))
            r.output.lineSequence().mapNotNull { parseEntry(parent, it) }.firstOrNull() ?: throw IOException(failed)
        }
    }

    suspend fun exists(path: String): Boolean = test("[ -e ${quote(path)} ] || [ -L ${quote(path)} ]")

    suspend fun isDirectory(path: String): Boolean = test("[ -d ${quote(path)} ]")

    private suspend fun test(script: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { RootShell.call(script, timeoutMs = 20_000).ok }.getOrDefault(false)
    }

    // Copies [path] into [dest], so the app owns the copy and can hand it on.
    suspend fun copyOut(path: String, dest: File): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            dest.parentFile?.mkdirs()
            val process = RootShell.stream("cat -- ${quote(path)}")
            try {
                process.inputStream.use { input -> dest.outputStream().use { input.copyTo(it) } }
                if (process.waitFor() != 0) throw IOException(Words.get(R.string.files_read_failed_named, nameOfPath(path)))
            } catch (e: Exception) {
                process.destroy()
                dest.delete()
                throw e
            }
            dest
        }
    }

    // Up to [max] bytes from the start of a file only Shizuku can read, and its full size.
    suspend fun readStart(path: String, max: Int): Result<Pair<ByteArray, Long>> = withContext(Dispatchers.IO) {
        runCatching {
            val item = stat(path) ?: throw IOException(Words.get(R.string.files_gone_named, nameOfPath(path)))
            if (item.isDirectory) throw IOException(Words.get(R.string.files_err_is_folder, item.name))
            val process = RootShell.stream("head -c $max -- ${quote(path)}")
            try {
                val bytes = process.inputStream.use { it.readBytes() }
                if (process.waitFor() != 0) throw IOException(Words.get(R.string.files_read_failed_named, nameOfPath(path)))
                // Files in /proc say they are empty.
                bytes to maxOf(item.size, bytes.size.toLong())
            } finally {
                process.destroy()
            }
        }
    }

    // SHA-256 of a file only Shizuku can read.
    suspend fun sha256(path: String, total: Long, onProgress: (Long, Long) -> Unit): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val process = RootShell.stream("cat -- ${quote(path)}")
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                process.inputStream.use { input ->
                    val buf = ByteArray(1 shl 20)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
                if (process.waitFor() != 0) throw IOException(Words.get(R.string.files_read_failed_named, nameOfPath(path)))
            } finally {
                process.destroy()
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    // Files, folders and bytes under [path], counted through Shizuku. Emits once at the end.
    fun folderStats(path: String): Flow<FolderStats> = channelFlow {
        val files = AtomicLong(0)
        val bytes = AtomicLong(0)
        val folders = AtomicLong(0)
        // Shizuku stopping here only shows the folder as unreadable.
        val dirs = launch {
            runCatching { RootShell.exec("find ${quote(path)} -mindepth 1 -type d") { folders.incrementAndGet() } }
        }
        val counted = runCatching {
            RootShell.exec("find ${quote(path)} -mindepth 1 ! -type d -exec stat -c %s {} +") { line ->
                files.incrementAndGet()
                bytes.addAndGet(line.trim().toLongOrNull() ?: 0)
            }
        }
        dirs.join()
        currentCoroutineContext().ensureActive()
        val unreadable = if (counted.getOrNull()?.ok == true) 0L else 1L
        send(FolderStats(files = files.get(), folders = folders.get(), bytes = bytes.get(), done = true, unreadable = unreadable))
    }.flowOn(Dispatchers.IO)

    // Writing.

    // Makes a new empty folder or file named [name] in [parent].
    suspend fun create(parent: String, name: String, folder: Boolean): Result<FileItem> = withContext(Dispatchers.IO) {
        runCatching {
            val target = childPath(parent, name)
            val make = if (folder) "mkdir" else "touch"
            val r = RootShell.call("{ [ -e ${quote(target)} ] || [ -L ${quote(target)} ]; } && exit $EXISTS\n$make -- ${quote(target)}")
            if (r.status == EXISTS) throw IOException(Words.get(R.string.files_name_exists))
            if (!r.ok) throw IOException(failure(r, Words.get(if (folder) R.string.files_err_folder_not_made_here else R.string.files_err_file_not_made_here)))
            stat(target) ?: throw IOException(Words.get(if (folder) R.string.files_err_folder_not_made_here else R.string.files_err_file_not_made_here))
        }
    }

    // Renames [path] in its folder; only [overwrite] replaces, and never a folder.
    suspend fun rename(path: String, newName: String, overwrite: Boolean = false): Result<FileItem> = withContext(Dispatchers.IO) {
        runCatching {
            refuseProtected(path)
            val parent = parentPath(normalize(path)) ?: throw IOException(Words.get(R.string.files_err_cant_rename))
            val target = childPath(parent, newName)
            val caseOnly = newName.equals(nameOfPath(path), ignoreCase = true)
            val r = RootShell.call(if (caseOnly) caseRenameScript(path, target, childPath(parent, ".hatch-rename-${System.nanoTime()}")) else renameScript(path, target, overwrite))
            if (r.status == EXISTS) throw IOException(Words.get(R.string.files_name_exists))
            if (!r.ok) throw IOException(failure(r, Words.get(R.string.files_rename_item_failed)))
            stat(target) ?: throw IOException(Words.get(R.string.files_rename_item_failed))
        }
    }

    // Whether text in [path] can be saved, by the app or through Shizuku.
    suspend fun canSave(path: String): Boolean {
        val file = File(path)
        return neededToSave(path) || file.canWrite()
    }

    // Writes [bytes] into [path]. It stays the same file, with its owner and mode.
    suspend fun save(path: String, bytes: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val staged = File.createTempFile("shizuku-save", null, sharedWork?.apply { mkdirs() })
            try {
                staged.writeBytes(bytes)
                val r = RootShell.call(saveScript(staged.path, path), timeoutMs = 120_000)
                if (!r.ok) throw IOException(failure(r, Words.get(R.string.files_save_failed_named, nameOfPath(path))))
            } finally {
                staged.delete()
            }
        }
    }

    // Removes [path] and everything in it. A link is removed, never what it points to.
    suspend fun delete(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            refuseProtected(path)
            val r = RootShell.exec("rm -rf -- ${quote(path)}")
            if (!r.ok || exists(path)) throw IOException(failure(r, Words.get(R.string.files_saf_item_not_deleted)))
        }
    }

    // Copies [source] to [target]. A failed copy leaves the old one and no leftovers.
    suspend fun copy(source: String, target: String, replace: Boolean, onWritten: ((Long) -> Unit)? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val parent = parentPath(normalize(target)) ?: throw IOException(Words.get(R.string.files_net_dest_unavailable))
            if (!replace) refuseTaken(target)
            val into = if (replace) childPath(parent, ".${nameOfPath(target)}.hatch-copy") else target
            try {
                // Shared storage can't hold links, so a link to a file copies the file.
                val r = RootShell.exec("cp -R \$([ -f ${quote(source)} ] && echo -H) -- ${quote(source)} ${quote(into)}", onWritten)
                if (!r.ok) throw IOException(failure(r, Words.get(R.string.files_shizuku_not_copied)))
                if (replace) {
                    val m = RootShell.exec("mv -f -- ${quote(into)} ${quote(target)}")
                    if (!m.ok) throw IOException(failure(m, Words.get(R.string.files_err_copy_not_named, nameOfPath(target))))
                }
                shareWithApp(target)
            } catch (e: Throwable) {
                withContext(NonCancellable) { RootShell.exec("rm -rf -- ${quote(into)}") }
                throw e
            }
        }
    }

    // Moves [source] to [target]: a rename, or a copy and then a delete.
    suspend fun move(source: String, target: String, replace: Boolean, onWritten: ((Long) -> Unit)? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            refuseProtected(source)
            val targetParent = parentPath(normalize(target)) ?: throw IOException(Words.get(R.string.files_net_dest_unavailable))
            val sourceParent = parentPath(normalize(source)) ?: throw IOException(Words.get(R.string.files_shizuku_not_moved))
            if (canRename(sourceParent, targetParent)) {
                if (!replace) refuseTaken(target)
                val r = RootShell.exec("mv ${if (replace) "-f" else "-n"} -- ${quote(source)} ${quote(target)}")
                if (!r.ok || exists(source)) throw IOException(failure(r, Words.get(R.string.files_shizuku_not_moved)))
            } else {
                copy(source, target, replace, onWritten).getOrThrow()
                // On disk before the original goes, so a power cut can't lose both.
                if (!RootShell.exec("sync").ok) throw IOException(Words.get(R.string.files_shizuku_original_kept))
                delete(source).onFailure { throw IOException(Words.get(R.string.files_shizuku_original_kept)) }
            }
            Unit
        }
    }

    // Lets others read what the app made, since it keeps its own files private.
    suspend fun openUp(path: String) {
        withContext(Dispatchers.IO) {
            File(path).walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.filterNot { Files.isSymbolicLink(it.toPath()) }.forEach {
                it.setReadable(true, false)
                if (it.isDirectory) it.setExecutable(true, false)
            }
        }
    }

    // Whether [path] holds anything but plain files and folders; unsure answers yes.
    suspend fun hasSpecial(path: String): Boolean {
        var found = false
        val r = runCatching { RootShell.exec("find ${quote(path)} ! -type f ! -type d") { if (it.isNotBlank()) found = true } }.getOrNull()
        return found || r?.ok != true
    }

    // Lets the app use a copy, without sockets, pipes and devices.
    suspend fun giveToApp(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            RootShell.exec("find ${quote(path)} ! -type f ! -type d ! -type l -exec rm -f {} +")
            val r = RootShell.exec("chmod -R u+rwX,g+rwX -- ${quote(path)}")
            if (!r.ok) throw IOException(failure(r, Words.get(R.string.files_shizuku_not_copied)))
        }
    }

    // Removes a private work folder, never following links; copies may belong to other apps.
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    suspend fun clearWork(work: File) = withContext(Dispatchers.IO) {
        if (!work.exists()) return@withContext
        val gone = runCatching { work.toPath().deleteRecursively() }.isSuccess
        if (!gone && shizuku) delete(work.path)
    }

    // Makes the folder [path] and any missing parents.
    suspend fun makeFolders(path: String): Result<Unit> = runCatching {
        val missing = ArrayDeque<String>()
        var at = normalize(path)
        while (!isDirectory(at)) {
            missing.addFirst(at)
            at = parentPath(at) ?: break
        }
        for (dir in missing) create(parentPath(dir) ?: "/", nameOfPath(dir), folder = true).getOrThrow()
    }

    // Bytes in [path] and everything in it, or null when it can't be read.
    suspend fun bytesIn(path: String): Long? {
        val total = AtomicLong(0)
        val r = runCatching { RootShell.exec("find ${quote(path)} ! -type d -exec stat -c %s {} +") { total.addAndGet(it.trim().toLongOrNull() ?: 0) } }.getOrNull()
        currentCoroutineContext().ensureActive()
        return total.get().takeIf { r?.ok == true }
    }

    // Bytes [path] takes on disk, less than its size when it has holes.
    suspend fun bytesOnDisk(path: String): Long? = number("du -sk -- ${quote(path)}")?.let { it * 1024 }

    // Bytes free where the folder [dir] is.
    suspend fun freeBytes(dir: String): Long? = withContext(Dispatchers.IO) {
        val r = runCatching { RootShell.call("stat -f -c '%a %S' -- ${quote(dir)}", timeoutMs = 20_000) }.getOrNull()?.takeIf { it.ok }
        r?.output?.trim()?.split(' ')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 }?.let { it[0] * it[1] }
    }

    private suspend fun number(command: String): Long? {
        var found: Long? = null
        val r = runCatching { RootShell.exec(command) { line -> found = line.trim().substringBefore('\t').substringBefore(' ').toLongOrNull() ?: found } }.getOrNull()
        currentCoroutineContext().ensureActive()
        return found.takeIf { r?.ok == true }
    }

    // A failed copy removes its target, so nothing may be there before it starts.
    private suspend fun refuseTaken(target: String) {
        if (lookup(target).getOrThrow() != null) throw IOException(Words.get(R.string.files_name_exists))
    }

    // Progress files of extracting and packing in [dir], and in its subfolders when [deep].
    private suspend fun journals(dir: String, deep: Boolean): List<String> {
        val inside = quote(if (dir.endsWith("/")) dir else "$dir/")
        val depth = if (deep) "" else "-maxdepth 1 "
        val found = ArrayList<String>()
        val r = RootShell.exec("find $inside $depth-type f -name '*.hatchzip*'") { found += it.replace("//", "/") }
        // Folders Shizuku can't read are named in the output; no words at all means it stopped.
        if (!r.ok && r.output.isEmpty()) throw IOException(Words.get(R.string.files_shizuku_stopped))
        return found
    }

    // Which of [paths] are part of a half-extracted or half-packed archive.
    suspend fun halfExtracted(paths: List<String>): Set<String> = withContext(Dispatchers.IO) {
        paths.groupBy { parentPath(normalize(it)) }.flatMap { (parent, files) ->
            val journals = parent?.let { journals(it, deep = false) }.orEmpty()
            if (journals.isEmpty()) emptyList() else files.filter { HalfExtracted.isArchive(normalize(it), journals, ::exists) && !isDirectory(it) }
        }.toSet()
    }

    // Whether a half-extracted or half-packed archive is somewhere in the folder [dir].
    suspend fun holdsHalfExtracted(dir: String): Boolean = withContext(Dispatchers.IO) {
        val journals = journals(dir, deep = true)
        journals.any { j ->
            when {
                j.endsWith(Archives.PACKING) -> j.removeSuffix(Archives.PACKING) + ".hatchzip-pack" in journals
                !j.endsWith(".hatchzip") -> false
                exists(j.removeSuffix(".hatchzip")) -> true
                else -> HalfExtracted.unfinished(readStart(j, MAX_JOURNAL).getOrNull()?.first?.decodeToString())
            }
        }
    }

    // Stops a change to a folder the phone needs.
    private suspend fun refuseProtected(path: String) {
        val norm = normalize(path)
        val parent = parentPath(norm)
        val resolved = parent?.let { RootShell.call("readlink -f -- ${quote(it)}", timeoutMs = 20_000) }?.takeIf { it.ok }?.output
        val real = if (resolved != null && resolved.startsWith("/")) childPath(resolved, nameOfPath(norm)) else norm
        val folder = test("[ -d ${quote(norm)} ] && [ ! -L ${quote(norm)} ]")
        val refused = folder && (isProtected(norm) || isProtected(real))
        if (refused) throw IOException(Words.get(R.string.files_shizuku_protected))
    }

    internal suspend fun sameDevice(a: String, b: String): Boolean = withContext(Dispatchers.IO) {
        val r = runCatching { RootShell.call("stat -c %d -- ${quote(a)} ${quote(b)}", timeoutMs = 20_000) }.getOrNull()
        val ids = r?.takeIf { it.ok }?.output?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
        ids != null && ids.size == 2 && ids[0] == ids[1]
    }

    // Whether moving from folder [from] to [to] can be a rename.
    internal suspend fun canRename(from: String, to: String): Boolean =
        appFolder(from) == appFolder(to) && sameDevice(from, to)

    // The app's folder in Android/data or Android/obb that holds [path], or null.
    internal fun appFolder(path: String): String? = APP_FOLDER.find(normalize(path))?.value

    // Lets the app owning the folder change what was copied there.
    private suspend fun shareWithApp(target: String) {
        if (appFolder(target) != null) RootShell.exec("chmod -R u+rwX,g+rwX -- ${quote(target)}")
    }

    // Unused name for a copy beside [target]: "name (2).ext", "name (3).ext" and so on.
    suspend fun uniqueName(target: String, isDirectory: Boolean): String {
        val parent = parentPath(normalize(target)) ?: return target
        val name = nameOfPath(target)
        val dot = if (isDirectory) -1 else name.lastIndexOf('.').takeIf { it > 0 } ?: -1
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (true) {
            val candidate = childPath(parent, "$stem ($n)$ext")
            if (!exists(candidate)) return candidate
            n++
        }
    }

    // Names of the entries in [path], hidden ones included, or null when it can't be read.
    suspend fun childNames(path: String): List<String>? = list(path, showHidden = true).getOrNull()?.map { it.name }

    // Removes [path] if it is an empty folder.
    suspend fun removeEmptyFolder(path: String) {
        withContext(Dispatchers.IO) { runCatching { RootShell.call("rmdir -- ${quote(path)} 2>/dev/null") } }
    }

    // What the app can do without Shizuku.

    // Whether the app itself can read [path] (and list it, when it is a folder).
    fun appCanRead(path: String): Boolean {
        val f = File(path)
        return f.canRead() && (!f.isDirectory || f.list() != null)
    }

    // Whether the app itself can add to and remove from the folder [dir].
    fun appCanWriteIn(dir: String): Boolean {
        val f = File(dir)
        return f.isDirectory && f.canWrite() && !LocalFileRepository.isOtherAppsData(f)
    }

    // True when saving text to [path] needs Shizuku.
    fun neededToSave(path: String): Boolean = reaches(path) && File(path).parent?.let { !appCanWriteIn(it) } == true

    // True when copying [sources] into [destination] needs Shizuku.
    fun neededToCopy(sources: List<String>, destination: String): Boolean =
        sources.any { reads(it) && !appCanRead(it) } || neededToChange(destination)

    // True when moving [sources] into [destination] needs Shizuku.
    fun neededToMove(sources: List<String>, destination: String): Boolean =
        neededToRemove(sources) || neededToChange(destination)

    private fun neededToChange(dir: String): Boolean = reaches(dir) && !appCanWriteIn(dir)

    // True when removing [paths] needs Shizuku.
    fun neededToRemove(paths: List<String>): Boolean =
        paths.any { p -> reaches(p) && (!appCanRead(p) || parentPath(normalize(p))?.let { !appCanWriteIn(it) } == true) }

    // True when extracting [archive] into [output], which may not exist yet, needs Shizuku.
    fun neededToExtract(archive: String, output: String): Boolean =
        reads(archive) && !File(archive).canRead() || neededToWrite(output)

    // True when making an archive at [target] from [sources] needs Shizuku.
    fun neededToCompress(sources: List<String>, target: String): Boolean =
        sources.any { reads(it) && !appCanRead(it) } || File(target).parent?.let(::neededToWrite) == true

    // True when only Shizuku can add to the folder [dir] or make it.
    fun neededToWrite(dir: String): Boolean {
        if (!reaches(dir)) return false
        val there = generateSequence(File(dir)) { it.parentFile }.firstOrNull { it.isDirectory } ?: return true
        return !appCanWriteIn(there.path)
    }

    // The place a copy made to open a file came from, or null for other files.
    fun originOf(path: String): String? =
        path.substringAfter("/$COPIES/", "").takeIf { it.isNotEmpty() }?.let { "/$it" }

    // Where the copy of [path] goes inside [cache].
    fun copyFor(path: String, cache: File): File = File(cache, "$COPIES/${normalize(path).trimStart('/')}")

    // Pure helpers, kept apart for tests.

    private val APP_FOLDER = Regex("^.*?/Android/(data|obb)/[^/]+")

    private val SHARED = Regex("(/sdcard|/storage/emulated/[0-9]+|/storage/(?!emulated(/|$))[^/]+)(/.*)?")
    private val PRIVATE = Regex("/data/(data|user|user_de)(/.*)?")

    const val COPIES = "shizuku-copies"
    const val WORK = "shizuku-work"

    internal const val MISSING = 2
    internal const val DENIED = 13
    internal const val EXISTS = 17

    // Not ".bak": Android puts a settings file's .bak back over the edited one.
    internal const val BACKUP = ".hatch-bak"

    // One line per entry: d or f, 1 for a symlink, size, seconds and the name.
    private val ENTRY = """
        t=f; [ -d "${'$'}f" ] && t=d
        l=0; [ -L "${'$'}f" ] && l=1
        s=${'$'}(stat -L -c '%s|%Y' -- "${'$'}f" 2>/dev/null || echo '0|0')
        printf '%s|%s|%s|%s\n' "${'$'}t" "${'$'}l" "${'$'}s" "${'$'}f"
    """.trimIndent()

    // One stat reads many files at once; only links are followed one by one.
    internal fun listScript(path: String): String = """
        [ -d ${quote(path)} ] || exit $MISSING
        [ -r ${quote(path)} ] && [ -x ${quote(path)} ] || exit $DENIED
        cd -- ${quote(path)} || exit 1
        find . -mindepth 1 -maxdepth 1 ! -type l -exec stat -c '%F|0|%s|%Y|%n' {} + 2>/dev/null | sed -e 's/^directory|/d|/' -e 's/^[^|]\{2,\}|/f|/' -e 's:|\./:|:'
        find . -mindepth 1 -maxdepth 1 -type l 2>/dev/null | while IFS= read -r f; do
        f="${'$'}{f#./}"
        $ENTRY
        done
    """.trimIndent()

    internal fun statScript(parent: String, name: String): String = """
        cd -- ${quote(parent)} 2>/dev/null || exit $MISSING
        f=${quote(name)}
        [ -e "${'$'}f" ] || [ -L "${'$'}f" ] || exit $MISSING
        $ENTRY
    """.trimIndent()

    // The top folders of shared storage, which hold every app's folders.
    internal fun isProtected(path: String): Boolean = PROTECTED.matches(normalize(path))

    private val PROTECTED = Regex("(/|/storage|/sdcard|/storage/emulated|(/sdcard|/storage/emulated/[0-9]+|/storage/[^/]+)(/Android(/(data|media|obb))?)?)")

    // Overwriting swaps a file for a file; a folder on either side is refused.
    internal fun renameScript(path: String, target: String, overwrite: Boolean): String {
        val from = quote(path)
        val to = quote(target)
        val taken = if (overwrite) "[ -d $to ] || { [ -d $from ] && [ -e $to ]; }" else "[ -e $to ] || [ -L $to ]"
        return "{ $taken; } && exit $EXISTS\nmv ${if (overwrite) "-f " else ""}-- $from $to"
    }

    // A name that differs only in case finds the file itself, so it goes through [temp].
    internal fun caseRenameScript(path: String, target: String, temp: String): String {
        val from = quote(path)
        val to = quote(target)
        val tmp = quote(temp)
        val taken = "{ [ -e $to ] || [ -L $to ]; } && ! [ $from -ef $to ]"
        return "$taken && exit $EXISTS\nmv -- $from $tmp || exit 1\nmv -- $tmp $to || { mv -- $tmp $from; exit 1; }"
    }

    // The first save keeps the old file as a backup that nothing will run or load.
    internal fun saveScript(staged: String, path: String): String = """
        t=${'$'}(readlink -f -- ${quote(path)}) && [ -n "${'$'}t" ] && [ ! -d "${'$'}t" ] || exit 1
        s=${quote(staged)}
        if [ ! -e "${'$'}t" ]; then
            cat -- "${'$'}s" > "${'$'}t" && cmp -s -- "${'$'}s" "${'$'}t" && chmod 644 -- "${'$'}t" && sync && exit 0
            rm -f -- "${'$'}t"
            exit 1
        fi
        b="${'$'}t$BACKUP"
        if [ ! -e "${'$'}b" ]; then
            cp -p -- "${'$'}t" "${'$'}b" && chmod a-x,ug-s -- "${'$'}b" || { rm -f -- "${'$'}b"; exit 1; }
        fi
        o="${'$'}s.old"
        cat -- "${'$'}t" > "${'$'}o" && cmp -s -- "${'$'}t" "${'$'}o" || { rm -f -- "${'$'}o"; exit 1; }
        if cat -- "${'$'}s" > "${'$'}t" && cmp -s -- "${'$'}s" "${'$'}t"; then
            sync
            rm -f -- "${'$'}o"
            exit 0
        fi
        cmp -s -- "${'$'}o" "${'$'}t" || cat -- "${'$'}o" > "${'$'}t"
        cmp -s -- "${'$'}o" "${'$'}t" && rm -f -- "${'$'}o"
        exit 1
    """.trimIndent()

    internal fun parseEntry(parent: String, line: String): FileItem? {
        val parts = line.split('|', limit = 5)
        if (parts.size != 5 || parts[4].isEmpty() || parts[0] !in setOf("d", "f")) return null
        val name = parts[4]
        val dir = parts[0] == "d"
        val path = childPath(parent, name)
        val local = File(path)
        return FileItem(
            path = path,
            name = name,
            isDirectory = dir,
            size = if (dir) 0 else parts[2].toLongOrNull() ?: 0,
            lastModified = (parts[3].toLongOrNull() ?: 0) * 1000,
            isHidden = name.startsWith("."),
            isSymlink = parts[1] == "1",
            // Files report what the app can do, so opening one copies it out first.
            canRead = dir || local.canRead(),
            canWrite = false,
            kind = FileKind.of(name, dir),
        )
    }

    private fun failure(r: RootResult, fallback: String): String =
        r.output.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: fallback

    // Single quotes for sh, with any single quote inside closed, escaped and reopened.
    internal fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    internal fun normalize(path: String): String = path.trimEnd('/').ifEmpty { "/" }

    internal fun parentPath(path: String): String? {
        val p = normalize(path)
        if (p == "/") return null
        val i = p.lastIndexOf('/')
        return if (i <= 0) "/" else p.substring(0, i)
    }

    internal fun nameOfPath(path: String): String = normalize(path).substringAfterLast('/')

    internal fun childPath(parent: String, name: String): String = if (parent.endsWith("/")) parent + name else "$parent/$name"
}

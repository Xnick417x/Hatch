package io.github.xnick417x.hatch.files

import android.webkit.MimeTypeMap
import io.github.xnick417x.hatch.engine.Archives
import java.io.File
import java.util.Locale

// What a file is, for its icon, thumbnail and default action.
enum class FileKind {
    FOLDER,
    ARCHIVE,
    IMAGE,
    VIDEO,
    AUDIO,
    PDF,
    DOCUMENT,
    SPREADSHEET,
    PRESENTATION,
    TEXT,
    CODE,
    APK,
    FONT,
    EBOOK,
    OTHER,
    ;

    companion object {
        private val code = setOf(
            "kt", "kts", "java", "c", "h", "cpp", "hpp", "cc", "rs", "go", "py", "js", "ts", "tsx", "jsx",
            "json", "xml", "html", "htm", "css", "scss", "sh", "bat", "ps1", "rb", "php", "swift", "m",
            "gradle", "toml", "yaml", "yml", "sql", "lua", "dart", "cs", "ini", "cfg", "conf", "properties",
        )
        private val text = setOf("txt", "md", "log", "csv", "tsv", "srt", "nfo", "rtf")
        private val documents = setOf("doc", "docx", "odt", "pages")
        private val sheets = setOf("xls", "xlsx", "ods", "numbers")
        private val slides = setOf("ppt", "pptx", "odp", "key")
        private val fonts = setOf("ttf", "otf", "woff", "woff2")
        private val books = setOf("epub", "mobi", "azw", "azw3", "fb2", "cbz", "cbr")

        fun of(name: String, isDirectory: Boolean): FileKind {
            if (isDirectory) return FOLDER
            if (Archives.isArchive(name)) return ARCHIVE
            val ext = extensionOf(name)
            if (ext == "apk" || ext == "apks" || ext == "xapk" || ext == "apkm") return APK
            if (ext == "pdf") return PDF
            if (ext in documents) return DOCUMENT
            if (ext in sheets) return SPREADSHEET
            if (ext in slides) return PRESENTATION
            if (ext in fonts) return FONT
            if (ext in books) return EBOOK
            if (ext in code) return CODE
            if (ext in text) return TEXT
            val mime = mimeTypeOf(name)
            return when {
                mime.startsWith("image/") -> IMAGE
                mime.startsWith("video/") -> VIDEO
                mime.startsWith("audio/") -> AUDIO
                mime.startsWith("text/") -> TEXT
                else -> OTHER
            }
        }
    }
}

fun extensionOf(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
}

fun mimeTypeOf(name: String): String {
    val ext = extensionOf(name)
    if (ext.isEmpty()) return "application/octet-stream"
    // Null only in plain unit tests.
    MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)?.let { return it }
    return when (ext) {
        "7z" -> "application/x-7z-compressed"
        "rar" -> "application/vnd.rar"
        "tar" -> "application/x-tar"
        "gz", "tgz" -> "application/gzip"
        "bz2", "tbz2", "tbz" -> "application/x-bzip2"
        "xz", "txz" -> "application/x-xz"
        "zst", "tzst" -> "application/zstd"
        "lz4", "tlz4" -> "application/x-lz4"
        "ar" -> "application/x-archive"
        "deb" -> "application/vnd.debian.binary-package"
        "iso" -> "application/x-iso9660-image"
        "dmg" -> "application/x-apple-diskimage"
        "rpm" -> "application/x-rpm"
        "md" -> "text/markdown"
        "txt", "kt", "kts", "rs", "go", "toml", "yaml", "yml", "log", "ini", "cfg", "conf" -> "text/plain"
        "html", "htm" -> "text/html"
        "apk" -> "application/vnd.android.package-archive"
        "xapk", "apks", "apkm" -> "application/zip"
        "epub" -> "application/epub+zip"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "webp" -> "image/webp"
        "heic", "heif" -> "image/heif"
        "avif" -> "image/avif"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "opus" -> "audio/opus"
        "flac" -> "audio/flac"
        else -> "application/octet-stream"
    }
}

// A file or folder on a disk.
data class FileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    // Bytes for a file; 0 for a folder.
    val size: Long,
    // Milliseconds since 1970.
    val lastModified: Long,
    val isHidden: Boolean,
    val isSymlink: Boolean,
    val canRead: Boolean,
    val canWrite: Boolean,
    val kind: FileKind,
    // Entries in a folder, when it could be read.
    val childCount: Int? = null,
    // A half-extracted archive: a HatchZip journal sits next to it.
    val halfExtracted: Boolean = false,
) {
    val file: File get() = File(path)
    val parent: String? get() = File(path).parent
    val extension: String get() = if (isDirectory) "" else extensionOf(name)
    val mimeType: String get() = if (isDirectory) "inode/directory" else mimeTypeOf(name)
    val isArchive: Boolean get() = kind == FileKind.ARCHIVE

    companion object {
        // Reads one file's details; unreadable reads as not readable.
        fun from(file: File, countChildren: Boolean = true): FileItem {
            val nio = runCatching { file.toPath() }.getOrNull()
            val link = nio != null && runCatching { java.nio.file.Files.isSymbolicLink(nio) }.getOrDefault(false)
            val dir = file.isDirectory
            val name = file.name.ifEmpty { file.path }
            return FileItem(
                path = file.path,
                name = name,
                isDirectory = dir,
                size = if (dir) 0 else file.length(),
                lastModified = file.lastModified(),
                isHidden = name.startsWith("."),
                isSymlink = link,
                canRead = file.canRead(),
                canWrite = file.canWrite(),
                kind = FileKind.of(name, dir),
                childCount = if (dir && countChildren) file.list()?.size else null,
                halfExtracted = !dir && File(Archives.journalOf(file.path)).exists(),
            )
        }
    }
}

// SIZE is real size on storage; ITEMS is a folder's entry count.
enum class SortField { NAME, SIZE, DATE, TYPE, ITEMS }

// Sort for files, and folders unless they have their own field.
data class SortOrder(
    val field: SortField = SortField.NAME,
    val descending: Boolean = false,
    val foldersFirst: Boolean = true,
    val folderField: SortField? = null,
    val folderDescending: Boolean = false,
) {
    // Folders by measured size, so sort again as sizes arrive.
    fun usesFolderSizes(): Boolean = (if (foldersFirst) folderField ?: field else field) == SortField.SIZE

    // Folders not measured yet go last.
    fun comparator(folderSizes: Map<String, Long> = emptyMap()): Comparator<FileItem> = comparatorOf(
        isDirectory = { it.isDirectory },
        name = { it.name },
        size = { if (it.isDirectory) folderSizes[it.path] else it.size },
        date = { it.lastModified },
        extension = { it.extension },
        itemCount = { it.childCount?.toLong() },
    )

    // One order for phone, App Storage and server items; unknown last.
    fun <T> comparatorOf(
        isDirectory: (T) -> Boolean,
        name: (T) -> String,
        size: (T) -> Long?,
        date: (T) -> Long,
        extension: (T) -> String = { item -> name(item).substringAfterLast('.', "").lowercase() },
        itemCount: (T) -> Long? = { null },
    ): Comparator<T> {
        val byName = Comparator<T> { a, b -> NaturalOrder.compare(name(a), name(b)) }
        fun known(value: (T) -> Long?, down: Boolean): Comparator<T> {
            val names = if (down) byName.reversed() else byName
            return Comparator { a, b ->
                val va = value(a)
                val vb = value(b)
                when {
                    va == null && vb == null -> names.compare(a, b)
                    va == null -> 1
                    vb == null -> -1
                    va != vb -> if (down) vb.compareTo(va) else va.compareTo(vb)
                    else -> names.compare(a, b)
                }
            }
        }
        fun order(by: SortField, down: Boolean): Comparator<T> {
            return when (by) {
                SortField.SIZE -> known(size, down)
                SortField.ITEMS -> known({ if (isDirectory(it)) itemCount(it) else null }, down)
                SortField.NAME -> if (down) byName.reversed() else byName
                SortField.DATE -> compareBy<T> { date(it) }.then(byName).let { if (down) it.reversed() else it }
                SortField.TYPE -> compareBy<T> { extension(it) }.then(byName).let { if (down) it.reversed() else it }
            }
        }
        val files = order(field, descending)
        if (!foldersFirst) return files
        val folders = folderField?.let { order(it, folderDescending) } ?: files
        return Comparator { a, b ->
            val da = isDirectory(a)
            val db = isDirectory(b)
            when {
                da && !db -> -1
                !da && db -> 1
                da -> folders.compare(a, b)
                else -> files.compare(a, b)
            }
        }
    }
}

// "file2" before "file10", ignoring case, as people sort.
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }
}

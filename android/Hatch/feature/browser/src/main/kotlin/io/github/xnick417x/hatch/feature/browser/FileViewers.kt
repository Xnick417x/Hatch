package io.github.xnick417x.hatch.feature.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.mimeTypeOf
import java.io.File
import kotlinx.coroutines.flow.first

// Opens a file in Hatch's viewers; false lets the caller decide.
object FileViewers {
    private val media = setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO)

    // A phone file; app packages go to the browser's installer.
    fun openLocal(context: Context, path: String): Boolean {
        val file = File(path)
        val name = file.name
        val kind = FileKind.of(name, false)
        return when {
            kind in media -> {
                MediaViewerLauncher.open(context, listOf(MediaEntry(path, name, kind, file.length(), file.lastModified())), 0, canDelete = true)
                true
            }
            isHtmlFile(name) || isEditableTextFile(name) -> {
                TextViewerLauncher.open(context, path, htmlPreview = isHtmlFile(name))
                true
            }
            kind == FileKind.APK -> false
            else -> FilesGraph.get(context).opener.open(path)
        }
    }

    // A document in a granted App Storage place, like Termux.
    fun openDocument(context: Context, treeUri: String, documentId: String, name: String): Boolean {
        val uri = runCatching { DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUri), documentId) }.getOrNull() ?: return false
        val kind = FileKind.of(name, false)
        return when {
            kind in media -> {
                MediaViewerLauncher.open(context, listOf(MediaEntry(uri.toString(), name, kind, -1L, 0L)), 0, canDelete = false)
                true
            }
            isHtmlFile(name) || isEditableTextFile(name) -> {
                openDocumentText(context, uri, isHtmlFile(name))
                true
            }
            kind == FileKind.APK -> false
            else -> {
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mimeTypeOf(name))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(view) }.isSuccess
            }
        }
    }

    // Text via a document link; Hatch's grant lets it save back.
    fun openDocumentText(context: Context, uri: Uri, html: Boolean) {
        val intent = Intent(context, TextViewerActivity::class.java)
            .setData(uri)
            .putExtra(TextViewerLauncher.EXTRA_HTML, html)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

// One-tap extract into an archive-named folder beside it.
object QuickExtract {
    // The folder goes in outputParent (null: beside it), numbered off [taken].
    suspend fun start(context: Context, archivePath: String, outputParent: File? = null, taken: Set<String> = emptySet()): String? {
        val engine = io.github.xnick417x.hatch.engine.EngineGraph.get(context)
        if (engine.loadError != null) return null
        val settings = io.github.xnick417x.hatch.data.DataGraph.get(context).settings.settings.first()
        val archive = File(archivePath)
        val parent = outputParent ?: archive.absoluteFile.parentFile ?: File("/")
        // One compressed file needs no folder of its own.
        val target = if (io.github.xnick417x.hatch.engine.Archives.isSingleStream(archive.name)) parent.path else unusedIn(taken, File(parent, archiveFolderName(archive.name)).path)
        if (io.github.xnick417x.hatch.engine.Archives.isExtraArchive(archive.name)) {
            FilesGraph.get(context).operations.enqueue(io.github.xnick417x.hatch.files.FileOperation.ExtractExtra(archivePath, target))
        } else {
            engine.tasks.submit(
                io.github.xnick417x.hatch.engine.TaskRequest.Extract(
                    archive = archivePath,
                    output = target,
                    keepFree = settings.keepFree,
                    verifyFirst = settings.verifyFirst,
                    keepArchive = settings.keepArchive,
                    password = null,
                    here = false,
                ),
                archive.name,
            )
        }
        return target
    }

    // Another app's archive read through its link into [outputParent]; kept unless it may shrink.
    suspend fun startHeld(context: Context, link: String, name: String, outputParent: File, taken: Set<String> = emptySet()): String? {
        val engine = io.github.xnick417x.hatch.engine.EngineGraph.get(context)
        if (engine.loadError != null) return null
        val settings = io.github.xnick417x.hatch.data.DataGraph.get(context).settings.settings.first()
        val target = if (io.github.xnick417x.hatch.engine.Archives.isSingleStream(name)) outputParent.path else unusedIn(taken, File(outputParent, archiveFolderName(name)).path)
        engine.tasks.submit(
            io.github.xnick417x.hatch.engine.TaskRequest.Extract(
                archive = link,
                output = target,
                keepFree = settings.keepFree,
                verifyFirst = settings.verifyFirst,
                keepArchive = settings.keepArchive,
                password = null,
                here = false,
                heldName = name,
            ),
            name,
        )
        return target
    }
}

// [path], or `path (2)` and on when another archive of the same share took it.
internal fun unusedIn(taken: Set<String>, path: String): String =
    if (path !in taken) path else generateSequence(2) { it + 1 }.map { "$path ($it)" }.first { it !in taken }

// A shared file:// path: under /storage, never an app's own data folder.
internal fun isSharedStoragePath(path: String?): Boolean {
    if (path.isNullOrEmpty()) return false
    val real = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
    return real.startsWith("/storage/") && !real.contains("/Android/data/") && !real.contains("/Android/obb/") &&
        !real.endsWith("/Android/data") && !real.endsWith("/Android/obb")
}

// Another app's file name, made safe as one file name.
internal fun safeFileName(name: String?, fallback: String): String {
    val base = name?.substringAfterLast('/')?.substringAfterLast('\\')?.replace("\u0000", "")?.trim().orEmpty()
    return if (base.isEmpty() || base == "." || base == "..") fallback else base
}

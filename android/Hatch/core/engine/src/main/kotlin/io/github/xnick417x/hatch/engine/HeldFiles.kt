package io.github.xnick417x.hatch.engine

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.util.concurrent.ConcurrentHashMap

// Files other apps hand over, kept open so a run outlives the app's grant.
object HeldFiles {
    private val open = ConcurrentHashMap<String, ParcelFileDescriptor>()

    // Opens the link now, while Hatch may still read it; false when it can't.
    fun keep(context: Context, uri: Uri): Boolean {
        val pfd = openBest(context, uri) ?: return false
        open.put(uri.toString(), pfd)?.close()
        return true
    }

    // A file number the engine takes over; null when the file is out of reach.
    fun fdFor(context: Context, link: String): Int? = runCatching {
        val kept = open[link]?.dup()
        (kept ?: openBest(context, Uri.parse(link)))?.detachFd()
    }.getOrNull()

    // Read and write when the other app allows it, so the archive can shrink; else read.
    private fun openBest(context: Context, uri: Uri): ParcelFileDescriptor? =
        runCatching { context.contentResolver.openFileDescriptor(uri, "rw") }.getOrNull()
            ?: runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()

    // Deletes a file a run emptied in place; true when the other app let it go.
    fun deleteEmptied(context: Context, link: String): Boolean {
        val uri = Uri.parse(link)
        // deleteDocument says true for any link, even one it can't delete.
        if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
            return runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
        }
        return runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
    }

    fun release(link: String) {
        open.remove(link)?.close()
    }
}

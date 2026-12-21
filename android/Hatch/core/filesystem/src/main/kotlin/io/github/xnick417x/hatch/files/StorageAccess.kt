package io.github.xnick417x.hatch.files

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

// All files access, which in-place extraction needs.
object StorageAccess {
    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    // The system page where the person grants it to HatchZip.
    fun requestIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))

    // The list of all apps, for devices without the per-app page.
    fun fallbackIntent(): Intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)

    val internalRoot: String get() = Environment.getExternalStorageDirectory().path
}

// Hands files to other apps through a content URI, never a raw path.
class FileOpener(private val context: Context) {
    private val authority = "${context.packageName}.files"

    fun uriFor(path: String): Uri = FileProvider.getUriForFile(context, authority, File(path))

    // Opens with the default app; APKs go through the install gate.
    fun open(path: String, mimeType: String = mimeTypeOf(File(path).name)): Boolean {
        // A path Hatch can't share gets "no app" instead of a crash.
        val uri = runCatching { uriFor(path) }.getOrElse { return false }
        if (mimeType.equals(APK_MIME, ignoreCase = true)) return installApk(uri)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(intent) || start(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // Always asks which app; falls back to */* for unknown types.
    fun openWith(path: String, mimeType: String = mimeTypeOf(File(path).name), title: CharSequence? = null): Boolean {
        // A path Hatch can't share gets "no app" instead of a crash.
        val uri = runCatching { uriFor(path) }.getOrElse { return false }
        if (mimeType.equals(APK_MIME, ignoreCase = true) && !context.packageManager.canRequestPackageInstalls()) {
            return openUnknownSourcesSettings()
        }
        if (launchOpenWithChooser(uri, mimeType, title)) return true
        return mimeType != "*/*" && launchOpenWithChooser(uri, "*/*", title)
    }

    private fun launchOpenWithChooser(uri: Uri, mimeType: String, title: CharSequence?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType)
            .apply { clipData = ClipData.newRawUri(null, uri) }
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(intent, title ?: context.getString(R.string.files_open_with))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return start(chooser)
    }

    private fun installApk(uri: Uri): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) return openUnknownSourcesSettings()
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(intent) || start(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openUnknownSourcesSettings(): Boolean {
        val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(settings)
    }

    fun share(paths: List<String>, title: CharSequence? = null): Boolean {
        val files = paths.map(::File).filter { it.isFile }
        if (files.isEmpty()) return false
        val uris = runCatching { files.map { uriFor(it.path) } }.getOrElse { return false }
        val types = files.map { mimeTypeOf(it.name) }.distinct()
        val type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = type
        intent.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return start(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun start(intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    } catch (e: IllegalArgumentException) {
        // A path outside what the provider may serve.
        false
    }

    private companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}

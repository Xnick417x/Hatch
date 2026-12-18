package io.github.xnick417x.hatch.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.HeldFiles
import io.github.xnick417x.hatch.feature.browser.QuickExtract
import io.github.xnick417x.hatch.files.HalfExtracted
import io.github.xnick417x.hatch.files.StorageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The Open with and Share entry: starts each extraction and closes.
class QuickExtractActivity : ComponentActivity() {
    // Folders this share's archives go to, so two named alike don't share one.
    private val taken = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = linksOf(intent)
        if (uris.isEmpty()) {
            finish()
            return
        }
        // In-place extraction needs All files access; ask for it.
        if (!StorageAccess.hasAllFilesAccess()) {
            Toast.makeText(this, getString(R.string.quick_extract_needs_access), Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        lifecycleScope.launch {
            val downloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            val direct = uris.map { it to UriResolver.resolveForExtract(this@QuickExtractActivity, it, copy = false) }
            val paths = onePerSet(direct.mapNotNull { (it.second as? UriResolver.Resolved.Path)?.path })
            val outcomes = paths.map { started(it) } +
                direct.filter { it.second !is UriResolver.Resolved.Path }.map { extract(it.first, downloads) }
            val message = outcomes.singleOrNull()?.let { o ->
                when (o) {
                    is Outcome.Started -> getString(R.string.quick_extract_started, o.folder.substringAfterLast('/'))
                    is Outcome.Failed -> o.message
                }
            } ?: several(outcomes)
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // Opened (a link in the data), shared (the stream extra) or several shared.
    private fun linksOf(intent: Intent?): List<android.net.Uri> {
        intent?.data?.let { return listOf(it) }
        if (intent?.action == Intent.ACTION_SEND_MULTIPLE) {
            val many = if (android.os.Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            return many.orEmpty().distinct()
        }
        val one = if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        return listOfNotNull(one)
    }

    // One message for several archives: how many started, and how many couldn't.
    private fun several(outcomes: List<Outcome>): String {
        val started = outcomes.count { it is Outcome.Started }
        val failed = outcomes.size - started
        if (started == 0) return outcomes.filterIsInstance<Outcome.Failed>().first().message
        val text = resources.getQuantityString(R.plurals.quick_extract_started_many, started, started)
        return if (failed == 0) text else text + " " + resources.getQuantityString(R.plurals.quick_extract_failed_many, failed, failed)
    }

    // An archive that has no file path: read through its link, or copied first.
    private suspend fun extract(uri: android.net.Uri, downloads: java.io.File): Outcome =
        held(uri, downloads) ?: when (val r = UriResolver.resolveForExtract(this@QuickExtractActivity, uri)) {
            is UriResolver.Resolved.Path -> started(r.path)
            // A private copy: its folder goes into Download, named after the archive.
            is UriResolver.Resolved.Copied -> started(r.path, downloads)
            is UriResolver.Resolved.Failed -> Outcome.Failed(getString(R.string.app_open_failed))
        }

    // Reads the other app's file as it is, with no copy; null when it can't.
    private suspend fun held(uri: android.net.Uri, downloads: java.io.File): Outcome? {
        val name = withContext(Dispatchers.IO) { UriResolver.nameOf(this@QuickExtractActivity, uri) } ?: return null
        if (!Archives.canHold(name)) return null
        if (!withContext(Dispatchers.IO) { HeldFiles.keep(applicationContext, uri) }) return null
        val folder = QuickExtract.startHeld(applicationContext, uri.toString(), name, downloads, taken)
        if (folder == null) {
            HeldFiles.release(uri.toString())
            return Outcome.Failed(getString(R.string.quick_extract_engine_missing))
        }
        taken += folder
        return Outcome.Started(folder)
    }

    private suspend fun started(path: String, outputParent: java.io.File? = null): Outcome {
        val folder = QuickExtract.start(applicationContext, path, outputParent, taken) ?: return Outcome.Failed(getString(R.string.quick_extract_engine_missing))
        taken += folder
        return Outcome.Started(folder)
    }

    // Where one archive's extraction goes, or why it didn't start.
    private sealed interface Outcome {
        data class Started(val folder: String) : Outcome
        data class Failed(val message: String) : Outcome
    }
}

// One extraction per split set: later parts go with a first part shared with them.
internal fun onePerSet(paths: List<String>): List<String> {
    fun later(name: String): Boolean {
        val lower = name.lowercase(java.util.Locale.ROOT)
        if (Regex("""\.part\d+\.rar$""").containsMatchIn(lower)) return !Regex("""\.part0*1\.rar$""").containsMatchIn(lower)
        return Archives.isVolume(lower) && !lower.endsWith(".001")
    }
    val (parts, firsts) = paths.distinct().partition { later(java.io.File(it).name) }
    val kept = firsts.toMutableList()
    for (p in parts.sorted()) {
        val f = java.io.File(p)
        if (kept.none { k -> java.io.File(k).parent == f.parent && HalfExtracted.inSet(java.io.File(k).name, f.name) }) kept += p
    }
    return kept
}

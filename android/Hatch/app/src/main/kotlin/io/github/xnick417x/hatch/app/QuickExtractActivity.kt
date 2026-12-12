package io.github.xnick417x.hatch.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.HeldFiles
import io.github.xnick417x.hatch.feature.browser.QuickExtract
import io.github.xnick417x.hatch.files.StorageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The Open with entry: starts the extraction and closes.
class QuickExtractActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened (a link in the data) or shared (a link in the stream extra).
        val uri = intent?.data ?: if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri == null) {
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
            val direct = UriResolver.resolveForExtract(this@QuickExtractActivity, uri, copy = false)
            val message = (direct as? UriResolver.Resolved.Path)?.let { started(it.path) }
                ?: held(uri, downloads)
                ?: when (val r = UriResolver.resolveForExtract(this@QuickExtractActivity, uri)) {
                    is UriResolver.Resolved.Path -> started(r.path)
                    // A private copy: its folder goes into Download, named after the archive.
                    is UriResolver.Resolved.Copied -> started(r.path, downloads)
                    is UriResolver.Resolved.Failed -> getString(R.string.app_open_failed)
                }
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // Reads the other app's file as it is, with no copy; null when it can't.
    private suspend fun held(uri: android.net.Uri, downloads: java.io.File): String? {
        val name = withContext(Dispatchers.IO) { UriResolver.nameOf(this@QuickExtractActivity, uri) } ?: return null
        if (!Archives.canHold(name)) return null
        if (!withContext(Dispatchers.IO) { HeldFiles.keep(applicationContext, uri) }) return null
        val folder = QuickExtract.startHeld(applicationContext, uri.toString(), name, downloads)
        if (folder == null) {
            HeldFiles.release(uri.toString())
            return getString(R.string.quick_extract_engine_missing)
        }
        return getString(R.string.quick_extract_started, folder.substringAfterLast('/'))
    }

    private suspend fun started(path: String, outputParent: java.io.File? = null): String {
        val folder = QuickExtract.start(applicationContext, path, outputParent) ?: return getString(R.string.quick_extract_engine_missing)
        return getString(R.string.quick_extract_started, folder.substringAfterLast('/'))
    }
}

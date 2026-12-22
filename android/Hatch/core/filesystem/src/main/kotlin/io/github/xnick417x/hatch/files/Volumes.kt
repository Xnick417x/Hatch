package io.github.xnick417x.hatch.files

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class VolumeKind { INTERNAL, SD_CARD, USB, SYSTEM }

data class Volume(
    val id: String,
    val label: String,
    val path: String,
    val kind: VolumeKind,
    val totalBytes: Long,
    val freeBytes: Long,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
    val isReadOnly: Boolean,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

// A well-known folder on internal storage, for quick access.
data class StandardFolder(val id: String, val path: String)

interface VolumeRepository {
    val volumes: StateFlow<List<Volume>>
    fun refresh()

    // The volume [path] is on, the longest matching root.
    fun volumeOf(path: String): Volume?
    fun standardFolders(): List<StandardFolder>
}

class AndroidVolumeRepository(private val context: Context) : VolumeRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _volumes = MutableStateFlow<List<Volume>>(emptyList())
    override val volumes: StateFlow<List<Volume>> = _volumes.asStateFlow()

    init {
        refresh()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(
            context.applicationContext,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) = refresh()
            },
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun refresh() {
        scope.launch { _volumes.value = read() }
    }

    private fun read(): List<Volume> {
        val sm = context.getSystemService(StorageManager::class.java)
        val found = sm?.storageVolumes.orEmpty().mapNotNull { v ->
            val dir = v.directory ?: return@mapNotNull null
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) return@mapNotNull null
            val stat = runCatching { StatFs(dir.path) }.getOrNull()
            val description = v.getDescription(context) ?: dir.name
            val kind = when {
                v.isPrimary && !v.isRemovable -> VolumeKind.INTERNAL
                description.contains("usb", ignoreCase = true) -> VolumeKind.USB
                v.isRemovable -> VolumeKind.SD_CARD
                else -> VolumeKind.INTERNAL
            }
            Volume(
                id = v.uuid ?: if (v.isPrimary) "primary" else dir.path,
                label = description,
                path = dir.path,
                kind = kind,
                totalBytes = stat?.totalBytes ?: 0,
                freeBytes = stat?.availableBytes ?: 0,
                isPrimary = v.isPrimary,
                isRemovable = v.isRemovable,
                isReadOnly = v.state == Environment.MEDIA_MOUNTED_READ_ONLY,
            )
        }
        val system = runCatching { StatFs("/") }.getOrNull()
        val root = Volume(
            id = "root",
            label = context.getString(R.string.files_volume_system),
            path = "/",
            kind = VolumeKind.SYSTEM,
            totalBytes = system?.totalBytes ?: 0,
            freeBytes = system?.availableBytes ?: 0,
            isPrimary = false,
            isRemovable = false,
            isReadOnly = true,
        )
        return found.sortedWith(compareBy({ !it.isPrimary }, { it.kind.ordinal }, { it.label })) + root
    }

    override fun volumeOf(path: String): Volume? =
        _volumes.value.filter { it.kind != VolumeKind.SYSTEM }
            .filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }
            .maxByOrNull { it.path.length }

    override fun standardFolders(): List<StandardFolder> {
        val root = Environment.getExternalStorageDirectory()
        return listOf(
            Environment.DIRECTORY_DOWNLOADS to "downloads",
            Environment.DIRECTORY_DCIM to "camera",
            Environment.DIRECTORY_PICTURES to "pictures",
            Environment.DIRECTORY_DOCUMENTS to "documents",
            Environment.DIRECTORY_MUSIC to "music",
            Environment.DIRECTORY_MOVIES to "movies",
        ).map { (dir, id) -> StandardFolder(id, File(root, dir).path) }
            .filter { File(it.path).isDirectory }
    }
}

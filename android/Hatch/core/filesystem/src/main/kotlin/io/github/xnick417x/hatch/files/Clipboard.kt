package io.github.xnick417x.hatch.files

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ClipMode { COPY, CUT }

// Identifies which storage backend owns the items currently on the clipboard.
sealed interface ClipSource {
    data class Local(val paths: List<String>) : ClipSource
    data class AppStorage(val treeUri: String, val parentDocId: String, val items: List<SafItem>) : ClipSource
    data class Network(val serverId: String, val parentPath: String, val items: List<RemoteFileItem>) : ClipSource
    data class Archive(val picks: ArchivePicks) : ClipSource
}

data class ClipContent(
    val paths: List<String>,
    val mode: ClipMode,
    val sourceDir: String?,
    val source: ClipSource = ClipSource.Local(paths),
) {
    val count: Int
        get() = when (val s = source) {
            is ClipSource.Local -> s.paths.size
            is ClipSource.AppStorage -> s.items.size
            is ClipSource.Network -> s.items.size
            is ClipSource.Archive -> s.picks.items.size
        }
}

// File clipboard for the whole app, across all storage kinds.
class Clipboard {
    private val _content = MutableStateFlow<ClipContent?>(null)
    val content: StateFlow<ClipContent?> = _content.asStateFlow()

    fun copy(paths: List<String>) = set(paths, ClipMode.COPY)

    fun cut(paths: List<String>) = set(paths, ClipMode.CUT)

    fun copyAppStorage(treeUri: String, parentDocId: String, items: List<SafItem>) =
        setAppStorage(treeUri, parentDocId, items, ClipMode.COPY)

    fun cutAppStorage(treeUri: String, parentDocId: String, items: List<SafItem>) =
        setAppStorage(treeUri, parentDocId, items, ClipMode.CUT)

    fun copyNetwork(serverId: String, parentPath: String, items: List<RemoteFileItem>) =
        setNetwork(serverId, parentPath, items, ClipMode.COPY)

    fun cutNetwork(serverId: String, parentPath: String, items: List<RemoteFileItem>) =
        setNetwork(serverId, parentPath, items, ClipMode.CUT)

    fun copyArchive(picks: ArchivePicks) {
        _content.value = ClipContent(picks.items.map { it.path }, ClipMode.COPY, sourceDir = null, ClipSource.Archive(picks))
    }

    private fun set(paths: List<String>, mode: ClipMode) {
        if (paths.isEmpty()) return
        val distinct = paths.distinct()
        val dirs = distinct.mapNotNull { File(it).parent }.distinct()
        _content.value = ClipContent(distinct, mode, dirs.singleOrNull(), ClipSource.Local(distinct))
    }

    private fun setAppStorage(treeUri: String, parentDocId: String, items: List<SafItem>, mode: ClipMode) {
        if (items.isEmpty()) return
        val distinct = items.distinctBy { it.documentId }
        _content.value = ClipContent(
            paths = distinct.map { it.uri },
            mode = mode,
            sourceDir = "$treeUri::$parentDocId",
            source = ClipSource.AppStorage(treeUri, parentDocId, distinct),
        )
    }

    private fun setNetwork(serverId: String, parentPath: String, items: List<RemoteFileItem>, mode: ClipMode) {
        if (items.isEmpty()) return
        val distinct = items.distinctBy { it.path }
        _content.value = ClipContent(
            paths = distinct.map { it.path },
            mode = mode,
            sourceDir = "$serverId::${RemotePaths.normalize(parentPath)}",
            source = ClipSource.Network(serverId, RemotePaths.normalize(parentPath), distinct),
        )
    }

    fun clear() {
        _content.value = null
    }

    // Clears a cut after pasting; copied items stay for reuse.
    fun pasted() {
        if (_content.value?.mode == ClipMode.CUT) clear()
    }

    // Drops local paths that no longer exist; keeps App Storage ones.
    fun prune() {
        val c = _content.value ?: return
        if (c.source !is ClipSource.Local) return
        val left = c.paths.filter { File(it).exists() }
        _content.value = if (left.isEmpty()) null else c.copy(paths = left, source = ClipSource.Local(left))
    }
}

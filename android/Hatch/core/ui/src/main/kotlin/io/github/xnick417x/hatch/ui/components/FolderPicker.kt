package io.github.xnick417x.hatch.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.LocalFileRepository
import io.github.xnick417x.hatch.files.NaturalOrder
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.RemoteFileItem
import io.github.xnick417x.hatch.files.RemotePaths
import io.github.xnick417x.hatch.files.SafItem
import io.github.xnick417x.hatch.files.RootAccess
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.files.VolumeKind
import io.github.xnick417x.hatch.ui.R
import java.io.File
import kotlinx.coroutines.launch

// Destination chosen in the folder picker, any storage.
sealed interface StorageDestination {
    data class Local(val path: String) : StorageDestination
    data class AppStorage(val treeUri: String, val documentId: String, val label: String) : StorageDestination
    data class Network(val serverId: String, val path: String, val label: String) : StorageDestination
}

// Folder picker for volumes, external and App Storage folders.
@Composable
fun FolderPickerDialog(
    title: String,
    startPath: String,
    confirmLabel: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    disallowed: Set<String> = emptySet(),
    showHidden: Boolean = false,
    newFolderName: String? = null,
    onPickDestination: ((StorageDestination) -> Unit)? = null,
) {
    val context = LocalContext.current
    val graph = remember(context) { FilesGraph.get(context) }
    val volumes by graph.volumes.volumes.collectAsState()
    val supportsExtraStorage = onPickDestination != null
    var appStorages by remember { mutableStateOf<List<AppStorageProvider>>(emptyList()) }
    var activeApp by remember { mutableStateOf<AppStorageProvider?>(null) }
    var appStack by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var appFolders by remember { mutableStateOf<List<SafItem>?>(null) }

    var networkServers by remember { mutableStateOf<List<NetworkServer>>(emptyList()) }
    var activeNet by remember { mutableStateOf<NetworkServer?>(null) }
    var netPath by remember { mutableStateOf<String?>(null) }
    var netFolders by remember { mutableStateOf<List<RemoteFileItem>?>(null) }

    var path by rememberSaveable { mutableStateOf(startPath.takeIf { File(it).isDirectory || RootAccess.reaches(it) } ?: StorageAccess.internalRoot) }
    var folders by remember { mutableStateOf<List<FileItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val readFailed = stringResource(R.string.ui_folder_read_failed)
    val createFailed = stringResource(R.string.ui_create_failed)
    val nameEmpty = stringResource(R.string.ui_name_empty)
    val nameSlash = stringResource(R.string.ui_name_slash)
    val scope = rememberCoroutineScope()
    val layout = rememberWindowLayout()

    LaunchedEffect(Unit) {
        graph.volumes.refresh()
        if (supportsExtraStorage) {
            appStorages = runCatching { graph.appStorage.grantedTrees() }.getOrDefault(emptyList())
            networkServers = runCatching { graph.network.servers() }.getOrDefault(emptyList())
        }
    }

    val currentAppTree = activeApp?.treeUri
    val currentAppDoc = appStack.lastOrNull()
    val currentNet = activeNet

    LaunchedEffect(path, currentAppTree, currentAppDoc?.first, currentNet?.id, netPath) { createError = null }
    LaunchedEffect(path, currentAppTree, currentAppDoc?.first, currentNet?.id, netPath, reload) {
        error = null
        if (currentNet != null) {
            netFolders = null
            val target = netPath ?: run {
                val resolved = graph.network.resolveInitialPath(currentNet)
                resolved.fold(
                    onSuccess = { start ->
                        netPath = start
                        start
                    },
                    onFailure = {
                        error = it.message ?: readFailed
                        return@LaunchedEffect
                    },
                )
            }
            graph.network.list(currentNet, target, showHidden).fold(
                onSuccess = { list -> netFolders = list.filter { it.isDirectory } },
                onFailure = { error = it.message ?: readFailed },
            )
        } else if (currentAppTree != null && currentAppDoc != null) {
            appFolders = null
            graph.appStorage.list(currentAppTree, currentAppDoc.first, showHidden).fold(
                onSuccess = { list -> appFolders = list.filter { it.isDirectory } },
                onFailure = { error = it.message ?: readFailed },
            )
        } else {
            folders = null
            graph.files.list(path, showHidden).fold(
                onSuccess = { list -> folders = list.filter { it.isDirectory }.sortedWith { a, b -> NaturalOrder.compare(a.name, b.name) } },
                onFailure = { error = it.message ?: readFailed },
            )
        }
    }

    val activeNetPath = netPath ?: "/"
    val inNetMode = currentNet != null
    val inAppMode = !inNetMode && currentAppTree != null && currentAppDoc != null
    val volume = if (inAppMode || inNetMode) null else graph.volumes.volumeOf(path)
    val canGoUp = when {
        inNetMode -> RemotePaths.parent(activeNetPath) != null
        inAppMode -> appStack.size > 1
        else -> volume != null && path != volume.path
    }
    val blocked = when {
        currentNet != null -> {
            val sid = currentNet.id
            val norm = RemotePaths.normalize(activeNetPath)
            disallowed.any {
                it.startsWith("$sid::") && (
                    norm == it.substringAfter("::") || norm.startsWith("${it.substringAfter("::")}/")
                    )
            }
        }
        currentAppTree != null && currentAppDoc != null -> {
            val docId = currentAppDoc.first
            disallowed.any { it == "$currentAppTree::$docId" || docId.startsWith("${it.substringAfter("::")}/") && it.startsWith("$currentAppTree::") }
        }
        else -> disallowed.any { path == it || path.startsWith("$it/") }
    }
    val writable = if (inAppMode || inNetMode) true else File(path).canWrite() || RootAccess.reaches(path)
    val canCreate = writable && !blocked

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            modifier = if (layout.isCompact) {
                Modifier.fillMaxSize()
            } else {
                Modifier.widthIn(max = 640.dp).fillMaxWidth(0.9f).heightIn(max = 720.dp).fillMaxSize(0.9f)
            },
            shape = if (layout.isCompact) MaterialTheme.shapes.extraSmall.copy(all = androidx.compose.foundation.shape.CornerSize(0.dp)) else MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.ui_close)) }
                    },
                    actions = {
                        IconButton(onClick = { creating = true }, enabled = canCreate) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = stringResource(R.string.ui_new_folder))
                        }
                    },
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(volumes.filter { it.kind != VolumeKind.SYSTEM }, key = { "vol:${it.path}" }) { v ->
                        val icon = when (v.kind) {
                            VolumeKind.SD_CARD -> Icons.Outlined.SdCard
                            VolumeKind.USB -> Icons.Outlined.Usb
                            else -> Icons.Outlined.PhoneAndroid
                        }
                        FilterChip(
                            selected = !inAppMode && !inNetMode && volume?.path == v.path,
                            onClick = {
                                activeApp = null
                                appStack = emptyList()
                                activeNet = null
                                path = v.path
                            },
                            leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            label = { Text(v.label) },
                        )
                    }
                    if (supportsExtraStorage) {
                        items(appStorages, key = { "app:${it.id}" }) { app ->
                            FilterChip(
                                selected = inAppMode && activeApp?.treeUri == app.treeUri,
                                onClick = {
                                    val uri = app.treeUri ?: return@FilterChip
                                    val rootId = runCatching { graph.appStorage.rootDocumentId(uri) }.getOrNull() ?: return@FilterChip
                                    activeNet = null
                                    activeApp = app
                                    appStack = listOf(rootId to app.label)
                                },
                                leadingIcon = { Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                label = { Text(app.label) },
                            )
                        }
                        items(networkServers, key = { "net:${it.id}" }) { srv ->
                            FilterChip(
                                selected = inNetMode && activeNet?.id == srv.id,
                                onClick = {
                                    activeApp = null
                                    appStack = emptyList()
                                    activeNet = srv
                                    netPath = srv.initialPath.takeIf { it.isNotBlank() }?.let(RemotePaths::normalize)
                                },
                                leadingIcon = { Icon(Icons.Outlined.Dns, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                label = { Text(srv.displayName) },
                            )
                        }
                    }
                }
                if (inNetMode && currentNet != null) {
                    Breadcrumbs(
                        segments = RemotePaths.crumbs(activeNetPath, currentNet.displayName),
                        onClick = { netPath = it },
                    )
                } else if (inAppMode) {
                    Breadcrumbs(
                        segments = appStack.mapIndexed { idx, (_, name) -> name to idx.toString() },
                        onClick = { idxStr ->
                            val idx = idxStr.toIntOrNull() ?: return@Breadcrumbs
                            if (idx in appStack.indices) appStack = appStack.take(idx + 1)
                        },
                    )
                } else {
                    Breadcrumbs(
                        segments = crumbs(path, volume?.path, volume?.label),
                        onClick = { path = it },
                    )
                }
                HorizontalDivider()
                Column(Modifier.weight(1f)) {
                    when {
                        error != null -> EmptyState(Icons.Outlined.FolderOff, stringResource(R.string.ui_picker_error_title), body = error)
                        inNetMode && netFolders == null -> LoadingPane()
                        inAppMode && appFolders == null -> LoadingPane()
                        !inAppMode && !inNetMode && folders == null -> LoadingPane()
                        inNetMode -> LazyColumn(Modifier.fillMaxSize()) {
                            if (canGoUp) {
                                item(key = "..") {
                                    Row(
                                        Modifier.fillMaxWidth().clickable { RemotePaths.parent(activeNetPath)?.let { netPath = it } }.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                        Text(stringResource(R.string.ui_picker_up), modifier = Modifier.padding(start = 16.dp))
                                    }
                                }
                            }
                            if (canCreate) {
                                item(key = "+new") {
                                    Row(
                                        Modifier.fillMaxWidth().clickable { creating = true }.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Text(
                                            stringResource(R.string.ui_new_folder),
                                            modifier = Modifier.padding(start = 16.dp),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            items(netFolders.orEmpty(), key = { it.path }) { f ->
                                val off = currentNet != null && disallowed.any {
                                    it.startsWith("${currentNet.id}::") && (
                                        f.path == it.substringAfter("::") || f.path.startsWith("${it.substringAfter("::")}/")
                                        )
                                }
                                FileRow(
                                    title = f.name,
                                    subtitle = "",
                                    selected = false,
                                    dimmed = off,
                                    onClick = { if (!off) netPath = f.path },
                                    onLongClick = { if (!off) netPath = f.path },
                                    leading = { FileIcon(FileKind.FOLDER) },
                                )
                            }
                            if (netFolders.orEmpty().isEmpty()) {
                                item { Text(stringResource(R.string.ui_picker_no_folders), modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                        inAppMode -> LazyColumn(Modifier.fillMaxSize()) {
                            if (canGoUp) {
                                item(key = "..") {
                                    Row(
                                        Modifier.fillMaxWidth().clickable { appStack = appStack.dropLast(1) }.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                        Text(stringResource(R.string.ui_picker_up), modifier = Modifier.padding(start = 16.dp))
                                    }
                                }
                            }
                            if (canCreate) {
                                item(key = "+new") {
                                    Row(
                                        Modifier.fillMaxWidth().clickable { creating = true }.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Text(
                                            stringResource(R.string.ui_new_folder),
                                            modifier = Modifier.padding(start = 16.dp),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            items(appFolders.orEmpty(), key = { it.documentId }) { f ->
                                val off = currentAppTree != null && disallowed.any { it == "$currentAppTree::${f.documentId}" }
                                FileRow(
                                    title = f.name,
                                    subtitle = "",
                                    selected = false,
                                    dimmed = off,
                                    onClick = { if (!off) appStack = appStack + (f.documentId to f.name) },
                                    onLongClick = { if (!off) appStack = appStack + (f.documentId to f.name) },
                                    leading = { FileIcon(FileKind.FOLDER) },
                                )
                            }
                            if (appFolders.orEmpty().isEmpty()) {
                                item { Text(stringResource(R.string.ui_picker_no_folders), modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                        else -> LazyColumn(Modifier.fillMaxSize()) {
                            if (canGoUp) {
                                item(key = "..") {
                                    Row(
                                        Modifier.fillMaxWidth().clickable { File(path).parent?.let { path = it } }.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                        Text(stringResource(R.string.ui_picker_up), modifier = Modifier.padding(start = 16.dp))
                                    }
                                }
                            }
                            if (canCreate) {
                                item(key = "+new") {
                                    Row(
                                        Modifier.fillMaxWidth().clickable { creating = true }.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Text(
                                            stringResource(R.string.ui_new_folder),
                                            modifier = Modifier.padding(start = 16.dp),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            items(folders.orEmpty(), key = { it.path }) { f ->
                                val off = disallowed.any { f.path == it || f.path.startsWith("$it/") }
                                FileRow(
                                    title = f.name,
                                    subtitle = f.childCount?.let { pluralStringResource(R.plurals.ui_picker_items, it, it) } ?: "",
                                    selected = false,
                                    dimmed = off,
                                    onClick = { if (!off) path = f.path },
                                    onLongClick = { if (!off) path = f.path },
                                    leading = { FileIcon(f.kind) },
                                )
                            }
                            if (folders.orEmpty().isEmpty()) {
                                item { Text(stringResource(R.string.ui_picker_no_folders), modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (createError != null) {
                        Text(createError.orEmpty(), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    } else if (blocked) {
                        Text(stringResource(R.string.ui_picker_blocked), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    } else if (!writable) {
                        Text(stringResource(R.string.ui_picker_read_only), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) }
                    Button(
                        onClick = {
                            if (inNetMode && currentNet != null) {
                                onPickDestination?.invoke(
                                    StorageDestination.Network(
                                        serverId = currentNet.id,
                                        path = activeNetPath,
                                        label = "${currentNet.displayName}$activeNetPath",
                                    ),
                                )
                            } else if (inAppMode && currentAppTree != null && currentAppDoc != null) {
                                onPickDestination?.invoke(
                                    StorageDestination.AppStorage(
                                        treeUri = currentAppTree,
                                        documentId = currentAppDoc.first,
                                        label = appStack.joinToString("/") { it.second },
                                    ),
                                )
                            } else if (onPickDestination != null) {
                                onPickDestination(StorageDestination.Local(path))
                            } else {
                                onPick(path)
                            }
                        },
                        enabled = !blocked && writable,
                    ) { Text(confirmLabel) }
                }
            }
        }
    }
    if (creating) {
        val base = newFolderName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.ui_new_folder_default)
        NameDialog(
            title = stringResource(R.string.ui_new_folder),
            initial = if (inAppMode || inNetMode) base else remember(path, base) { freeFolderName(path, base) },
            confirm = stringResource(R.string.ui_create),
            selectExtension = true,
            validate = { name ->
                if (inAppMode || inNetMode) {
                    val trimmed = name.trim()
                    when {
                        trimmed.isEmpty() -> nameEmpty
                        trimmed.contains('/') -> nameSlash
                        else -> null
                    }
                } else {
                    graph.files.nameProblem(path, name)?.let(LocalFileRepository::describe)
                }
            },
            onConfirm = { name ->
                creating = false
                if (inNetMode && currentNet != null) {
                    scope.launch {
                        graph.network.createFolder(currentNet, activeNetPath, name).fold(
                            onSuccess = { reload++ },
                            onFailure = { createError = it.message ?: createFailed },
                        )
                    }
                } else if (inAppMode && currentAppTree != null && currentAppDoc != null) {
                    scope.launch {
                        graph.appStorage.createFolder(currentAppTree, currentAppDoc.first, name).fold(
                            onSuccess = { reload++ },
                            onFailure = { createError = it.message ?: createFailed },
                        )
                    }
                } else {
                    val parent = path
                    scope.launch {
                        graph.files.createFolder(parent, name)
                            .onSuccess { path = it.path }
                            .onFailure {
                                createError = it.message ?: createFailed
                                reload++
                            }
                    }
                }
            },
            onDismiss = { creating = false },
        )
    }
}

// Returns base or "base (n)" until a non-existing sibling name is found.
fun freeFolderName(parent: String, base: String): String {
    if (!File(parent, base).exists()) return base
    var n = 2
    while (File(parent, "$base ($n)").exists() && n < 10_000) n++
    return "$base ($n)"
}

// Builds breadcrumb segments from a volume root down to path.
fun crumbs(path: String, root: String?, rootLabel: String?): List<Pair<String, String>> {
    if (root == null) {
        val parts = path.split('/').filter { it.isNotEmpty() }
        return listOf("/" to "/") + parts.mapIndexed { i, p -> p to "/" + parts.take(i + 1).joinToString("/") }
    }
    val rest = path.removePrefix(root).split('/').filter { it.isNotEmpty() }
    return listOf((rootLabel ?: root) to root) + rest.mapIndexed { i, p -> p to root.trimEnd('/') + "/" + rest.take(i + 1).joinToString("/") }
}

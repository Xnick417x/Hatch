package io.github.xnick417x.hatch.feature.browser

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.ClipSource
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FileOperationService
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.FolderStats
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.R as FilesR
import io.github.xnick417x.hatch.files.RemoteFileItem
import io.github.xnick417x.hatch.files.RemoteFolderSummary
import io.github.xnick417x.hatch.files.RemotePaths
import io.github.xnick417x.hatch.files.RemoteThumbnails
import io.github.xnick417x.hatch.files.SortField
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.files.UntrustedHostKeyException
import io.github.xnick417x.hatch.files.mimeTypeOf
import io.github.xnick417x.hatch.ui.components.Breadcrumbs
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.DelayedLoadingPane
import io.github.xnick417x.hatch.ui.components.EditorLoaded
import io.github.xnick417x.hatch.ui.components.EditorSource
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FileEditorDialog as SharedFileEditorDialog
import io.github.xnick417x.hatch.ui.components.FileGridCell
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FileRow
import io.github.xnick417x.hatch.ui.components.FolderPickerDialog
import io.github.xnick417x.hatch.ui.components.LazyGridFastScrollbar
import io.github.xnick417x.hatch.ui.components.LazyListFastScrollbar
import io.github.xnick417x.hatch.ui.components.MAX_EDITOR_BYTES
import io.github.xnick417x.hatch.ui.components.NameDialog
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.rememberFormats
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Remote FTP/FTPS/SFTP folder browser supporting full cross-storage transfers.
@Composable
fun RemoteBrowserScreen(
    serverId: String,
    onBack: () -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RemoteBrowserPane(
        serverId = serverId,
        onBack = onBack,
        onGoHome = onGoHome,
        modifier = modifier,
    )
}

@Composable
internal fun RemoteBrowserPane(
    serverId: String,
    onBack: () -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedDualPane: Boolean = false,
    active: Boolean = true,
    insets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    externalSnackbar: SnackbarHostState? = null,
    other: PaneDestination? = null,
    directDualPane: Boolean = false,
    skipMoveConfirm: Boolean = false,
    onSkipMoveConfirmChange: (Boolean) -> Unit = {},
    refreshSignal: Int = 0,
    onFocus: () -> Unit = {},
    onSwitchLocation: (() -> Unit)? = null,
    onDestinationChanged: (PaneDestination?) -> Unit = {},
    viewConfig: PaneViewConfig? = null,
    onViewConfigChange: ((PaneViewConfig) -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val data = remember(context) { DataGraph.get(context) }
    val files = remember(context) { FilesGraph.get(context) }
    val appSettings by data.settings.settings.collectAsState(initial = Settings())
    val remoteThumbs = appSettings.showThumbnails && appSettings.remoteThumbnails
    val effectiveView = viewConfig?.withoutDualList()
    val effectiveViewMode = when {
        effectiveView != null -> effectiveView.viewMode
        embeddedDualPane && appSettings.viewMode == ViewMode.DUAL_LIST -> ViewMode.LIST
        else -> appSettings.viewMode
    }
    val effectiveListSize = effectiveView?.listSize ?: appSettings.listSize
    val effectiveGridSize = effectiveView?.gridSize ?: appSettings.gridSize
    val showHidden = appSettings.showHidden
    val servers by data.networkServers.servers.collectAsState(initial = emptyList())
    val server = remember(servers, serverId) { servers.firstOrNull { it.id == serverId } ?: files.network.findServer(serverId) }
    val clipboard = files.clipboard
    val clip by clipboard.content.collectAsState()
    val localSnackbar = remember { SnackbarHostState() }
    val snackbar = externalSnackbar ?: localSnackbar
    val scope = rememberCoroutineScope()
    // Server work is app-wide, so leaving doesn't cancel it.
    val transferScope = NetworkJobs.scope
    // Whether this screen still shows; late downloads only cache.
    val onScreen = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(Unit) {
        onScreen.set(true)
        onDispose { onScreen.set(false) }
    }
    val formats = rememberFormats()

    var currentPath by remember(serverId) {
        mutableStateOf(remoteStartPath(serverId, server?.initialPath))
    }
    LaunchedEffect(serverId, currentPath) { currentPath?.let { BrowseMemory.remotePaths[serverId] = it } }
    var items by remember { mutableStateOf<List<RemoteFileItem>>(emptyList()) }
    var folderSummaries by remember { mutableStateOf<Map<String, RemoteFolderSummary>>(emptyMap()) }
    // Shared sort; sizes arrive as measured, unmeasured folders last.
    val sortComparator = remember(appSettings.sort, if (appSettings.sort.usesFolderSizes() || appSettings.sort.folderField == SortField.ITEMS) folderSummaries else Unit) {
        appSettings.sort.comparatorOf<RemoteFileItem>(
            isDirectory = { it.isDirectory },
            name = { it.name },
            size = { if (it.isDirectory) folderSummaries[it.path]?.bytes else it.size },
            date = { it.lastModified },
            itemCount = { folderSummaries[it.path]?.childCount?.toLong() },
        )
    }
    LaunchedEffect(sortComparator) { items = items.sortedWith(sortComparator) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    // Several server jobs can run; busy until the last ends.
    var busyJobs by remember { mutableIntStateOf(0) }
    val busy = busyJobs > 0
    // Cleared on leaving, so late downloads don't pop up anything.
    val shown = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(Unit) {
        shown.set(true)
        onDispose { shown.set(false) }
    }
    var error by remember { mutableStateOf<String?>(null) }
    // A new folder counts as loading until its own listing lands.
    var listedPath by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var keyToConfirm by remember { mutableStateOf<UntrustedHostKeyException?>(null) }

    var showNewFolder by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<RemoteFileItem?>(null) }
    // Being renamed now, so it can't be changed again meanwhile.
    var renaming by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteTarget by remember { mutableStateOf<RemoteFileItem?>(null) }
    var transferTarget by remember { mutableStateOf<Pair<RemoteFileItem, Boolean>?>(null) }
    var pendingMoveTarget by remember { mutableStateOf<List<RemoteFileItem>?>(null) }
    // Long press selects; paths of the chosen items here.
    var selection by remember(serverId) { mutableStateOf<Set<String>>(emptySet()) }
    var deleteTargets by remember { mutableStateOf<List<RemoteFileItem>?>(null) }
    var transferTargets by remember { mutableStateOf<Pair<List<RemoteFileItem>, Boolean>?>(null) }
    var propertiesTarget by remember { mutableStateOf<RemoteFileItem?>(null) }
    var editorTarget by remember { mutableStateOf<Triple<RemoteFileItem, File, Boolean>?>(null) }

    val activePath = currentPath ?: "/"
    // A server opened from a link is gone later, so it takes no bookmarks.
    val canBookmark = !files.network.isLinked(serverId)
    val bookmarkRemote: (String, Boolean) -> Unit = { path, isFile ->
        server?.let { srv ->
            val label = RemotePaths.nameOf(path).takeIf { it != "/" } ?: srv.displayName
            scope.launch {
                data.places.addBookmark(Bookmark.network(srv.id, RemotePaths.normalize(path), label, isFile))
                snackbar.showFastSnackbar(resources.getString(R.string.browser_msg_bookmarked, label))
            }
        }
    }

    val msgCopied = stringResource(R.string.browser_app_storage_copied)
    val msgMoved = stringResource(R.string.browser_app_storage_moved)
    val msgNoApp = stringResource(R.string.browser_msg_no_app)

    OnArchiveSent(files.operations, snackbar) { reloadKey++ }

    LaunchedEffect(refreshSignal) {
        if (refreshSignal > 0) {
            files.network.invalidateFolderSummaries(server?.id)
            reloadKey++
        }
    }

    LaunchedEffect(server?.id, server?.displayName, activePath) {
        val srv = server
        if (srv == null) {
            onDestinationChanged(null)
        } else {
            val destLabel = if (activePath == "/") srv.displayName else "${srv.displayName}: ${RemotePaths.nameOf(activePath)}"
            onDestinationChanged(
                PaneDestination(
                    destination = StorageDestination.Network(srv.id, activePath, destLabel),
                    label = destLabel,
                    writable = true,
                    refresh = {
                        files.network.invalidateFolderSummaries(srv.id)
                        reloadKey++
                    },
                ),
            )
        }
    }

    val performTransfer: (List<RemoteFileItem>, StorageDestination, Boolean, () -> Unit) -> Unit = { targets, dest, move, onDone ->
        val srv = server
        if (srv != null) {
            transferScope.launch {
                busyJobs++
                try {
                    val res = when (dest) {
                        is StorageDestination.Local -> files.network.downloadToLocal(srv, targets, dest.path, move)
                        is StorageDestination.AppStorage -> files.network.exportToAppStorage(
                            srv,
                            targets,
                            dest.treeUri,
                            dest.documentId,
                            move,
                            files.appStorage,
                            context.cacheDir,
                        )
                        is StorageDestination.Network -> {
                            val dstSrv = files.network.findServer(dest.serverId)
                            if (dstSrv == null) {
                                Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_dest_server_gone)))
                            } else if (move && dstSrv.id == srv.id && RemotePaths.normalize(dest.path) == RemotePaths.normalize(activePath)) {
                                Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_already_here)))
                            } else {
                                files.network.transferRemoteItems(srv, targets, dstSrv, dest.path, move, context.cacheDir)
                            }
                        }
                    }
                    res.fold(
                        onSuccess = {
                            if (move) {
                                files.network.invalidateFolderSummaries(srv.id)
                                reloadKey++
                            }
                            onDone()
                            snackbar.showFastSnackbar(if (move) msgMoved else msgCopied)
                        },
                        onFailure = { snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_transfer_failed)) },
                    )
                } finally {
                    busyJobs--
                }
            }
        }
    }

    val handleCopyItems: (List<RemoteFileItem>) -> Unit = { picked ->
        selection = emptySet()
        if (directDualPane && other != null) {
            performTransfer(picked, other.destination, false, other.refresh)
        } else {
            server?.let { clipboard.copyNetwork(it.id, activePath, picked) }
        }
    }

    val handleCutItems: (List<RemoteFileItem>) -> Unit = { picked ->
        selection = emptySet()
        if (directDualPane && other != null) {
            if (skipMoveConfirm) {
                performTransfer(picked, other.destination, true, other.refresh)
            } else {
                pendingMoveTarget = picked
            }
        } else {
            server?.let { clipboard.cutNetwork(it.id, activePath, picked) }
        }
    }
    val handleCopyAction: (RemoteFileItem) -> Unit = { handleCopyItems(listOf(it)) }
    val handleCutAction: (RemoteFileItem) -> Unit = { handleCutItems(listOf(it)) }

    val confirming = keyToConfirm
    val confirmServer = server
    if (confirming != null && confirmServer != null) {
        HostKeyTrustDialog(
            host = confirmServer.host,
            untrusted = confirming,
            onTrust = {
                keyToConfirm = null
                scope.launch { data.networkServers.save(confirmServer.copy(hostKey = confirming.fingerprint)) }
            },
            onDismiss = { keyToConfirm = null },
        )
    }

    var lastReload by remember { mutableIntStateOf(0) }
    // Keyed on the trusted key too, so trusting reconnects.
    LaunchedEffect(server?.id, server?.hostKey, currentPath, showHidden, reloadKey) {
        val srv = server
        if (srv == null) {
            loading = false
            refreshing = false
            error = resources.getString(R.string.browser_msg_server_gone)
            listedPath = activePath
            return@LaunchedEffect
        }
        if (!refreshing) loading = true
        error = null
        val targetPath = currentPath ?: run {
            val resolved = files.network.resolveInitialPath(srv)
            val start = resolved.getOrElse { err ->
                if (err is UntrustedHostKeyException) keyToConfirm = err
                error = err.message ?: resources.getString(R.string.browser_connect_failed)
                listedPath = activePath
                loading = false
                refreshing = false
                return@LaunchedEffect
            }
            currentPath = start
            start
        }
        val listingKey = RemoteListings.key(srv.id, targetPath, showHidden)
        // A folder seen before shows at once, then refreshes; not on a reload.
        val remembered = if (reloadKey == lastReload) RemoteListings.get(listingKey) else null
        lastReload = reloadKey
        if (remembered != null) {
            items = remembered.sortedWith(sortComparator)
            listedPath = targetPath
            folderSummaries = remembered.filter { it.isDirectory }
                .mapNotNull { e -> files.network.cachedFolderSummary(srv.id, e.path)?.let { e.path to it } }
                .toMap()
            loading = false
        }
        files.network.list(srv, targetPath, showHidden).fold(
            onSuccess = { listed ->
                RemoteListings.put(listingKey, listed)
                items = listed.sortedWith(sortComparator)
                // Items gone after a refresh can't stay selected.
                val present = listed.mapTo(HashSet()) { it.path }
                if (selection.any { it !in present }) selection = selection.filterTo(HashSet()) { it in present }
                listedPath = targetPath
                val cached = HashMap<String, RemoteFolderSummary>()
                for (entry in listed) {
                    if (entry.isDirectory) {
                        files.network.cachedFolderSummary(srv.id, entry.path)?.let { cached[entry.path] = it }
                    }
                }
                folderSummaries = cached
                loading = false
                refreshing = false
            },
            onFailure = {
                if (it is UntrustedHostKeyException) keyToConfirm = it
                error = it.message ?: resources.getString(R.string.browser_list_remote_failed)
                listedPath = targetPath
                loading = false
                refreshing = false
            },
        )
    }

    // Keyed on the folders listed, so re-sorting doesn't re-measure.
    val folderKey = remember(items) { items.filter { it.isDirectory && !it.isSymlink }.map { it.path }.toSet() }
    // Previews wait for folder sizes, five seconds at most.
    var previewsAllowed by remember { mutableStateOf(false) }
    LaunchedEffect(server?.id, folderKey) {
        previewsAllowed = false
        delay(5_000)
        previewsAllowed = true
    }
    // Lazily populates remote folder item counts and sizes with batched UI updates.
    LaunchedEffect(server?.id, folderKey, showHidden) {
        val srv = server ?: return@LaunchedEffect
        val dirs = items.filter { it.isDirectory && !it.isSymlink }
        if (dirs.isEmpty()) {
            previewsAllowed = true
            return@LaunchedEffect
        }
        val live = HashMap<String, RemoteFolderSummary>(folderSummaries)
        delay(100)
        var lastPublish = System.nanoTime()
        var dirty = false
        files.network.measureChildFolders(srv, dirs, showHidden) { path, summary ->
            live[path] = summary
            dirty = true
            val now = System.nanoTime()
            if (now - lastPublish >= 350_000_000L) {
                folderSummaries = live.toMap()
                lastPublish = now
                dirty = false
            }
        }
        if (dirty) {
            folderSummaries = live.toMap()
        }
        previewsAllowed = true
    }

    val canGoUp = RemotePaths.parent(activePath) != null
    BackHandler(enabled = active && canGoUp) {
        RemotePaths.parent(activePath)?.let { currentPath = it }
    }
    val showParentRow = directDualPane && canGoUp
    LaunchedEffect(activePath) { selection = emptySet() }
    BackHandler(enabled = active && selection.isNotEmpty()) { selection = emptySet() }
    val toggleSelect: (RemoteFileItem) -> Unit = { item ->
        selection = if (item.path in selection) selection - item.path else selection + item.path
    }
    val selectedItems = remember(items, selection) { items.filter { it.path in selection } }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (embeddedDualPane) {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            onFocus()
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        val compactPane = embeddedDualPane && maxWidth < 340.dp
        val highlighted = embeddedDualPane && active
        val barInsets = insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        val topColors = TopAppBarDefaults.topAppBarColors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        )

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = insets,
            topBar = {
                if (selection.isNotEmpty()) {
                    RemoteSelectionTopBar(
                        count = selection.size,
                        compact = compactPane && onSwitchLocation != null,
                        highlighted = highlighted,
                        embeddedDualPane = embeddedDualPane,
                        barInsets = barInsets,
                        onClose = { selection = emptySet() },
                        onSelectAll = { selection = items.map { it.path }.toSet() },
                        onInvert = { selection = items.map { it.path }.toSet() - selection },
                    )
                } else if (compactPane && onSwitchLocation != null) {
                    CompactPaneHeader(
                        title = server?.displayName ?: stringResource(R.string.browser_network_title),
                        subtitle = activePath,
                        highlighted = highlighted,
                        insets = insets,
                        onSwitchLocation = onSwitchLocation,
                        actions = {
                            ViewModeMenu(
                                viewMode = effectiveViewMode,
                                listSize = effectiveListSize,
                                gridSize = effectiveGridSize,
                                onSetViewMode = { mode ->
                                    if (effectiveView != null && onViewConfigChange != null) {
                                        onViewConfigChange(effectiveView.copy(viewMode = mode).withoutDualList())
                                    } else {
                                        scope.launch { data.settings.update { it.copy(viewMode = mode) } }
                                    }
                                },
                                onSetListSize = { size ->
                                    if (effectiveView != null && onViewConfigChange != null) {
                                        onViewConfigChange(effectiveView.copy(listSize = size))
                                    } else {
                                        scope.launch { data.settings.update { it.copy(listSize = size) } }
                                    }
                                },
                                onSetGridSize = { size ->
                                    if (effectiveView != null && onViewConfigChange != null) {
                                        onViewConfigChange(effectiveView.copy(gridSize = size))
                                    } else {
                                        scope.launch { data.settings.update { it.copy(gridSize = size) } }
                                    }
                                },
                                compact = true,
                                allowDualList = !embeddedDualPane,
                            )
                            SortOrderButton(appSettings.sort, onChange = { order -> scope.launch { data.settings.update { it.copy(sort = order) } } }, compact = true)
                            var topMenu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { topMenu = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
                                }
                                DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_switch_storage)) },
                                        leadingIcon = { Icon(Icons.Outlined.Storage, contentDescription = null) },
                                        onClick = {
                                            topMenu = false
                                            onSwitchLocation()
                                        },
                                    )
                                    GoHomeItem {
                                        topMenu = false
                                        onGoHome()
                                    }
                                    if (canBookmark) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_bookmark_folder)) },
                                            leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                                            enabled = server != null,
                                            onClick = {
                                                topMenu = false
                                                bookmarkRemote(activePath, false)
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_new_folder)) },
                                        leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                                        enabled = server != null && !busy,
                                        onClick = {
                                            topMenu = false
                                            showNewFolder = true
                                        },
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_show_hidden)) },
                                        leadingIcon = {
                                            Icon(
                                                if (showHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                contentDescription = null,
                                            )
                                        },
                                        trailingIcon = { Checkbox(checked = showHidden, onCheckedChange = null) },
                                        onClick = {
                                            topMenu = false
                                            scope.launch { data.settings.update { it.copy(showHidden = !showHidden) } }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_folder_properties)) },
                                        leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                        enabled = server != null,
                                        onClick = {
                                            topMenu = false
                                            val folderName = if (activePath == "/") {
                                                server?.displayName ?: "/"
                                            } else {
                                                RemotePaths.nameOf(activePath)
                                            }
                                            propertiesTarget = RemoteFileItem(
                                                path = activePath,
                                                name = folderName,
                                                isDirectory = true,
                                                size = 0L,
                                                lastModified = 0L,
                                            )
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_retry)) },
                                        leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                                        onClick = {
                                            topMenu = false
                                            files.network.invalidateFolderSummaries(server?.id)
                                            reloadKey++
                                        },
                                    )
                                }
                            }
                        },
                        breadcrumbs = if (server != null) {
                            {
                                Breadcrumbs(
                                    segments = RemotePaths.crumbs(activePath, server.displayName),
                                    onClick = { currentPath = it },
                                )
                            }
                        } else {
                            null
                        },
                    )
                } else {
                    Column {
                        TopAppBar(
                            colors = topColors,
                            windowInsets = barInsets,
                            title = {
                                Row(
                                    modifier = if (onSwitchLocation != null) Modifier.clickable(onClick = onSwitchLocation) else Modifier,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f, fill = false)) {
                                        Text(
                                            server?.displayName ?: stringResource(R.string.browser_network_title),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            activePath,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (onSwitchLocation != null) {
                                        Icon(Icons.Outlined.ArrowDropDown, contentDescription = stringResource(R.string.browser_switch_storage))
                                    }
                                }
                            },
                            navigationIcon = {
                                if (!embeddedDualPane || canGoUp) {
                                    IconButton(onClick = { RemotePaths.parent(activePath)?.let { currentPath = it } ?: onBack() }) {
                                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                                    }
                                }
                            },
                            actions = {
                                IconButton(onClick = { showNewFolder = true }, enabled = server != null && !busy) {
                                    Icon(Icons.Outlined.CreateNewFolder, contentDescription = stringResource(R.string.browser_new_folder))
                                }
                                ViewModeMenu(
                                    viewMode = effectiveViewMode,
                                    listSize = effectiveListSize,
                                    gridSize = effectiveGridSize,
                                    onSetViewMode = { mode ->
                                        if (effectiveView != null && onViewConfigChange != null) {
                                            onViewConfigChange(effectiveView.copy(viewMode = mode).withoutDualList())
                                        } else {
                                            scope.launch { data.settings.update { it.copy(viewMode = mode) } }
                                        }
                                    },
                                    onSetListSize = { size ->
                                        if (effectiveView != null && onViewConfigChange != null) {
                                            onViewConfigChange(effectiveView.copy(listSize = size))
                                        } else {
                                            scope.launch { data.settings.update { it.copy(listSize = size) } }
                                        }
                                    },
                                    onSetGridSize = { size ->
                                        if (effectiveView != null && onViewConfigChange != null) {
                                            onViewConfigChange(effectiveView.copy(gridSize = size))
                                        } else {
                                            scope.launch { data.settings.update { it.copy(gridSize = size) } }
                                        }
                                    },
                                    allowDualList = !embeddedDualPane,
                                )
                                SortOrderButton(appSettings.sort, onChange = { order -> scope.launch { data.settings.update { it.copy(sort = order) } } })
                                var topMenu by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { topMenu = true }) {
                                        Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
                                    }
                                    DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }) {
                                        if (onSwitchLocation != null) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_switch_storage)) },
                                                leadingIcon = { Icon(Icons.Outlined.Storage, contentDescription = null) },
                                                onClick = {
                                                    topMenu = false
                                                    onSwitchLocation()
                                                },
                                            )
                                        }
                                        GoHomeItem {
                                            topMenu = false
                                            onGoHome()
                                        }
                                        if (canBookmark) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_bookmark_folder)) },
                                                leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                                                enabled = server != null,
                                                onClick = {
                                                    topMenu = false
                                                    bookmarkRemote(activePath, false)
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_show_hidden)) },
                                            leadingIcon = {
                                                Icon(
                                                    if (showHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                    contentDescription = null,
                                                )
                                            },
                                            trailingIcon = { Checkbox(checked = showHidden, onCheckedChange = null) },
                                            onClick = {
                                                topMenu = false
                                                scope.launch { data.settings.update { it.copy(showHidden = !showHidden) } }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_folder_properties)) },
                                            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                            enabled = server != null,
                                            onClick = {
                                                topMenu = false
                                                val folderName = if (activePath == "/") {
                                                    server?.displayName ?: "/"
                                                } else {
                                                    RemotePaths.nameOf(activePath)
                                                }
                                                propertiesTarget = RemoteFileItem(
                                                    path = activePath,
                                                    name = folderName,
                                                    isDirectory = true,
                                                    size = 0L,
                                                    lastModified = 0L,
                                                )
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_retry)) },
                                            leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                                            onClick = {
                                                topMenu = false
                                                files.network.invalidateFolderSummaries(server?.id)
                                                reloadKey++
                                            },
                                        )
                                    }
                                }
                            },
                        )
                        if (embeddedDualPane) {
                            if (highlighted) HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary) else HorizontalDivider()
                        }
                    }
                }
            },
        bottomBar = {
            if (selection.isNotEmpty()) {
                var moreOpen by remember { mutableStateOf(false) }
                val single = selectedItems.singleOrNull()
                val btnMod = if (compactPane) Modifier.size(36.dp) else Modifier
                val barContent: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { handleCopyItems(selectedItems) }, enabled = selectedItems.isNotEmpty() && !busy, modifier = btnMod) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_copy))
                        }
                        IconButton(onClick = { handleCutItems(selectedItems) }, enabled = selectedItems.isNotEmpty() && !busy, modifier = btnMod) {
                            Icon(
                                if (directDualPane) Icons.AutoMirrored.Outlined.DriveFileMove else Icons.Outlined.ContentCut,
                                contentDescription = stringResource(if (directDualPane) R.string.browser_move else R.string.browser_cut),
                            )
                        }
                        IconButton(onClick = { deleteTargets = selectedItems }, enabled = selectedItems.isNotEmpty() && !busy, modifier = btnMod) {
                            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.browser_delete))
                        }
                        Box {
                            IconButton(onClick = { moreOpen = true }, enabled = selectedItems.isNotEmpty() && !busy, modifier = btnMod) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
                            }
                            DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                                if (single != null && canBookmark) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(if (single.isDirectory) R.string.browser_bookmark_folder else R.string.browser_add_bookmark)) },
                                        leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                                        onClick = {
                                            moreOpen = false
                                            selection = emptySet()
                                            bookmarkRemote(single.path, !single.isDirectory)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_copy_to)) },
                                    leadingIcon = { Icon(Icons.Outlined.FileCopy, contentDescription = null) },
                                    onClick = {
                                        moreOpen = false
                                        transferTargets = selectedItems to false
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_move_to)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null) },
                                    onClick = {
                                        moreOpen = false
                                        transferTargets = selectedItems to true
                                    },
                                )
                                if (single != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_rename)) },
                                        leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null) },
                                        onClick = {
                                            moreOpen = false
                                            selection = emptySet()
                                            renameTarget = single
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_properties)) },
                                        leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                        onClick = {
                                            moreOpen = false
                                            propertiesTarget = single
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                if (compactPane) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            barContent()
                        }
                    }
                } else {
                    BottomAppBar(windowInsets = insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)) {
                        barContent()
                    }
                }
            }
        },
        floatingActionButton = {
            val activeClip = clip
            val srv = server
            if (selection.isEmpty() && activeClip != null && srv != null && !busy) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallFloatingActionButton(onClick = { clipboard.clear() }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_clear_clipboard))
                    }
                    val n = activeClip.count
                    val pasteLabel = if (activeClip.mode == ClipMode.CUT) {
                        pluralStringResource(R.plurals.browser_paste_move, n, n)
                    } else {
                        pluralStringResource(R.plurals.browser_paste_copy, n, n)
                    }
                    ExtendedFloatingActionButton(
                        onClick = {
                            val move = activeClip.mode == ClipMode.CUT
                            transferScope.launch {
                                busyJobs++
                                try {
                                    val res = when (val src = activeClip.source) {
                                        // Phone files stay locked while they upload, as from the file list.
                                        is ClipSource.Local -> LocalTransfers.holding(src.paths) { files.network.uploadLocalPaths(srv, activePath, src.paths, move) }
                                        is ClipSource.Archive -> {
                                            val task = src.picks.sendTask(context.cacheDir) { paths ->
                                                files.network.uploadLocalPaths(srv, activePath, paths, move = true)
                                            }
                                            files.operations.enqueue(task)
                                            val title = resources.getString(FilesR.string.files_op_extracting, File(src.picks.archive).name)
                                            scope.launch { snackbar.showFastSnackbar(title) }
                                            return@launch
                                        }
                                        is ClipSource.AppStorage -> files.network.importFromAppStorage(
                                            srv,
                                            activePath,
                                            src.treeUri,
                                            src.items,
                                            move,
                                            files.appStorage,
                                            context.cacheDir,
                                        )
                                        is ClipSource.Network -> {
                                            val srcSrv = files.network.findServer(src.serverId)
                                            if (srcSrv == null) {
                                                Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_source_server_gone)))
                                            } else if (move && srcSrv.id == srv.id && RemotePaths.normalize(src.parentPath) == RemotePaths.normalize(activePath)) {
                                                Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_already_here)))
                                            } else {
                                                files.network.transferRemoteItems(srcSrv, src.items, srv, activePath, move, context.cacheDir)
                                            }
                                        }
                                    }
                                    res.fold(
                                        onSuccess = {
                                            clipboard.pasted()
                                            reloadKey++
                                            // On the screen's own scope: once it has gone, no message waits forever.
                                            scope.launch { snackbar.showFastSnackbar(if (move) msgMoved else msgCopied) }
                                        },
                                        onFailure = { err -> scope.launch { snackbar.showFastSnackbar(err.message ?: resources.getString(R.string.browser_paste_failed)) } },
                                    )
                                } finally {
                                    busyJobs--
                                }
                            }
                        },
                        icon = { Icon(Icons.Outlined.ContentPaste, contentDescription = null) },
                        text = { Text(pasteLabel) },
                        modifier = Modifier.semantics { contentDescription = pasteLabel },
                    )
                }
            }
        },
        snackbarHost = { if (externalSnackbar == null) SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (server != null && !(compactPane && onSwitchLocation != null)) {
                Breadcrumbs(
                    segments = RemotePaths.crumbs(activePath, server.displayName),
                    onClick = { currentPath = it },
                )
                HorizontalDivider()
            }
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    files.network.invalidateFolderSummaries(server?.id)
                    reloadKey++
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                val metrics = listRowMetrics(effectiveListSize)
                val rowHorizontalPadding = if (compactPane) 6.dp else 12.dp
                val rowIconGap = if (compactPane) 8.dp else 14.dp
                val rowIconSize = if (compactPane) (metrics.iconSize * 0.85f).coerceAtLeast(28.dp) else metrics.iconSize
                val scrollMemory = remember(serverId) { BrowseMemory.remoteScroll.getOrPut(serverId) { HashMap() } }
                val view = RemoteFolderView(activePath, items, loading || listedPath != activePath, error, folderSummaries)
                FolderTransitionHost(view, keyOf = { it.path }, depthOf = { it.path.count { c -> c == '/' } }, loadingOf = { it.loading }, modifier = Modifier.fillMaxSize()) { folder ->
                    // Each folder starts where it was left.
                    val saved = scrollMemory[folder.path] ?: ScrollPosition()
                    val listState = remember { LazyListState(saved.index, saved.offset) }
                    val gridState = remember { LazyGridState(saved.index, saved.offset) }
                    val usesGrid = effectiveViewMode != ViewMode.LIST
                    DisposableEffect(usesGrid) {
                        val key = folder.path
                        onDispose {
                            scrollMemory[key] = if (usesGrid) {
                                ScrollPosition(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
                            } else {
                                ScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                            }
                        }
                    }
                    when {
                        folder.loading -> DelayedLoadingPane(text = stringResource(R.string.browser_network_connecting))
                        folder.error != null -> Pullable {
                            EmptyState(
                                icon = Icons.Outlined.ErrorOutline,
                                title = stringResource(R.string.browser_error_title),
                                body = folder.error.orEmpty(),
                                modifier = Modifier.fillMaxSize(),
                                action = { Button(onClick = { reloadKey++ }) { Text(stringResource(R.string.browser_retry)) } },
                            )
                        }
                        folder.items.isEmpty() -> Pullable {
                            Column(Modifier.fillMaxSize()) {
                                if (showParentRow) {
                                    ParentFolderRow(
                                        minHeight = metrics.minHeight,
                                        verticalPadding = metrics.verticalPadding,
                                        iconSize = rowIconSize,
                                        horizontalPadding = rowHorizontalPadding,
                                        iconGap = rowIconGap,
                                        onClick = { RemotePaths.parent(activePath)?.let { currentPath = it } },
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    )
                                }
                                EmptyState(
                                    icon = Icons.Outlined.FolderOpen,
                                    title = stringResource(R.string.browser_empty_title),
                                    body = stringResource(R.string.browser_network_empty_folder),
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                )
                            }
                        }
                        else -> Box(Modifier.fillMaxSize()) {
                            val titleStyle = when {
                                compactPane -> MaterialTheme.typography.bodyMedium
                                metrics.compactTitle -> MaterialTheme.typography.bodyMedium
                                metrics.largeTitle -> MaterialTheme.typography.titleMedium
                                else -> MaterialTheme.typography.bodyLarge
                            }
                            val openRemoteItem: (RemoteFileItem) -> Unit = { item ->
                                if (item.isDirectory) {
                                    currentPath = item.path
                                } else {
                                    val srv = server
                                    if (srv != null) {
                                        transferScope.launch {
                                            busyJobs++
                                            try {
                                                files.network.downloadToCache(srv, item, context.cacheDir).fold(
                                                    onSuccess = onSuccess@{ downloaded ->
                                                        if (!onScreen.get()) return@onSuccess
                                                        when {
                                                            isHtmlFile(item.name) -> editorTarget = Triple(item, downloaded, true)
                                                            isEditableTextFile(item.name) -> editorTarget = Triple(item, downloaded, false)
                                                            // Downloaded media opens in Hatch's viewer and player.
                                                            item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO || item.kind == FileKind.AUDIO -> {
                                                                MediaViewerLauncher.open(
                                                                    context,
                                                                    listOf(MediaEntry(downloaded.path, item.name, item.kind, downloaded.length(), item.lastModified)),
                                                                    0,
                                                                    canDelete = false,
                                                                )
                                                                BookmarkReturn.fileClosed()
                                                            }
                                                            !files.opener.openWith(downloaded.path, mimeTypeOf(item.name)) -> {
                                                                BookmarkReturn.disarm()
                                                                snackbar.showFastSnackbar(msgNoApp)
                                                            }
                                                            else -> BookmarkReturn.fileClosed()
                                                        }
                                                    },
                                                    onFailure = {
                                                        BookmarkReturn.disarm()
                                                        snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_download_failed))
                                                    },
                                                )
                                            } finally {
                                                busyJobs--
                                            }
                                        }
                                    }
                                }
                            }
                            // A bookmarked file: once its folder has listed, open it as a tap would.
                            LaunchedEffect(listedPath, items) {
                                val want = BrowseMemory.remoteFilesToOpen[serverId] ?: return@LaunchedEffect
                                if (listedPath != RemotePaths.parent(want)) return@LaunchedEffect
                                BrowseMemory.remoteFilesToOpen.remove(serverId)
                                val hit = items.firstOrNull { it.path == want }
                                BookmarkReturn.arm()
                                if (hit != null) openRemoteItem(hit) else BookmarkReturn.disarm()
                            }
                            val downloadAndAct: (RemoteFileItem, (File) -> Unit) -> Unit = { item, action ->
                                val srv = server
                                if (srv != null) {
                                    transferScope.launch {
                                        busyJobs++
                                        try {
                                            files.network.downloadToCache(srv, item, context.cacheDir).fold(
                                                onSuccess = { downloaded -> if (shown.get()) action(downloaded) },
                                                onFailure = { snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_download_failed)) },
                                            )
                                        } finally {
                                            busyJobs--
                                        }
                                    }
                                }
                            }
                            val paths = remember(folder.items) { folder.items.map { it.path } }
                            when (effectiveViewMode) {
                                ViewMode.GRID -> {
                                    val cell = gridCellSize(effectiveGridSize, embeddedDualPane)
                                    val compact = if (embeddedDualPane) effectiveGridSize <= 1 else effectiveGridSize == 0
                                    LazyVerticalGrid(
                                        columns = GridCells.Adaptive(cell),
                                        state = gridState,
                                        modifier = Modifier.fillMaxSize().dragSelect(gridState, 8.dp, paths, selection) { selection = it },
                                        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 88.dp),
                                        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                                    ) {
                                        if (showParentRow) {
                                            item(key = "parent-up") {
                                                ParentFolderGridCell(
                                                    cellSize = cell,
                                                    compact = compact,
                                                    onClick = { RemotePaths.parent(activePath)?.let { currentPath = it } },
                                                )
                                            }
                                        }
                                        items(folder.items, key = { it.path }) { item ->
                                            var menu by remember { mutableStateOf(false) }
                                            val subtitle = if (compact) "" else remoteSubtitle(item, folder.summaries[item.path], formats)
                                            Box {
                                                FileGridCell(
                                                    title = item.name,
                                                    subtitle = subtitle,
                                                    selected = item.path in selection,
                                                    compact = compact,
                                                    onClick = { if (selection.isNotEmpty()) toggleSelect(item) else openRemoteItem(item) },
                                                    onLongClick = { toggleSelect(item) },
                                                    thumbnail = { RemoteThumb(server, item, cell * 0.58f, remoteThumbs, previewsAllowed) },
                                                )
                                                RemoteItemDropdown(
                                                    expanded = menu,
                                                    onDismiss = { menu = false },
                                                    item = item,
                                                    directDualPane = directDualPane,
                                                    onViewHtml = { downloadAndAct(item) { editorTarget = Triple(item, it, true) } },
                                                    onEditText = { downloadAndAct(item) { editorTarget = Triple(item, it, false) } },
                                                    onOpenWith = {
                                                        downloadAndAct(item) { downloaded ->
                                                            if (!files.opener.openWith(downloaded.path, "*/*")) {
                                                                scope.launch { snackbar.showFastSnackbar(msgNoApp) }
                                                            }
                                                        }
                                                    },
                                                    onShare = { downloadAndAct(item) { files.opener.share(listOf(it.path)) } },
                                                    onCopy = { handleCopyAction(item) },
                                                    onCut = { handleCutAction(item) },
                                                    onCopyTo = { transferTarget = item to false },
                                                    onMoveTo = { transferTarget = item to true },
                                                    onProperties = { propertiesTarget = item },
                                                    onBookmark = { bookmarkRemote(item.path, !item.isDirectory) }.takeIf { canBookmark },
                                                    locked = item.path in renaming,
                                                    onRename = { renameTarget = item },
                                                    onDelete = { deleteTarget = item },
                                                )
                                            }
                                        }
                                    }
                                    LazyGridFastScrollbar(
                                        state = gridState,
                                        modifier = Modifier.align(Alignment.CenterEnd),
                                    )
                                }
                                ViewMode.DUAL_LIST -> {
                                    val dualIconSize = (metrics.iconSize * 0.85f).coerceAtLeast(28.dp)
                                    LazyVerticalGrid(
                                        columns = GridCells.Fixed(2),
                                        state = gridState,
                                        modifier = Modifier.fillMaxSize().dragSelect(gridState, 4.dp, paths, selection) { selection = it },
                                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 88.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        if (showParentRow) {
                                            item(key = "parent-up", span = { GridItemSpan(maxLineSpan) }) {
                                                ParentFolderRow(
                                                    minHeight = metrics.minHeight,
                                                    verticalPadding = metrics.verticalPadding,
                                                    iconSize = dualIconSize,
                                                    horizontalPadding = 8.dp,
                                                    iconGap = 10.dp,
                                                    onClick = { RemotePaths.parent(activePath)?.let { currentPath = it } },
                                                )
                                            }
                                        }
                                        items(folder.items, key = { it.path }) { item ->
                                            var menu by remember { mutableStateOf(false) }
                                            val subtitle = remoteSubtitle(item, folder.summaries[item.path], formats)
                                            FileRow(
                                                title = item.name,
                                                subtitle = subtitle,
                                                selected = item.path in selection,
                                                minHeight = metrics.minHeight,
                                                verticalPadding = metrics.verticalPadding,
                                                horizontalPadding = 8.dp,
                                                iconGap = 10.dp,
                                                titleStyle = MaterialTheme.typography.bodyMedium,
                                                onClick = { if (selection.isNotEmpty()) toggleSelect(item) else openRemoteItem(item) },
                                                onLongClick = { toggleSelect(item) },
                                                leading = { RemoteThumb(server, item, dualIconSize, remoteThumbs, previewsAllowed) },
                                                trailing = {
                                                    Box {
                                                        IconButton(onClick = { menu = true }) {
                                                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_item_options, item.name))
                                                        }
                                                        RemoteItemDropdown(
                                                            expanded = menu,
                                                            onDismiss = { menu = false },
                                                            item = item,
                                                            directDualPane = directDualPane,
                                                            onViewHtml = { downloadAndAct(item) { editorTarget = Triple(item, it, true) } },
                                                            onEditText = { downloadAndAct(item) { editorTarget = Triple(item, it, false) } },
                                                            onOpenWith = {
                                                                downloadAndAct(item) { downloaded ->
                                                                    if (!files.opener.openWith(downloaded.path, "*/*")) {
                                                                        scope.launch { snackbar.showFastSnackbar(msgNoApp) }
                                                                    }
                                                                }
                                                            },
                                                            onShare = { downloadAndAct(item) { files.opener.share(listOf(it.path)) } },
                                                            onCopy = { handleCopyAction(item) },
                                                            onCut = { handleCutAction(item) },
                                                            onCopyTo = { transferTarget = item to false },
                                                            onMoveTo = { transferTarget = item to true },
                                                            onProperties = { propertiesTarget = item },
                                                            onBookmark = { bookmarkRemote(item.path, !item.isDirectory) }.takeIf { canBookmark },
                                                            locked = item.path in renaming,
                                                            onRename = { renameTarget = item },
                                                            onDelete = { deleteTarget = item },
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    LazyGridFastScrollbar(
                                        state = gridState,
                                        modifier = Modifier.align(Alignment.CenterEnd),
                                    )
                                }
                                ViewMode.LIST -> {
                                    LazyColumn(
                                        state = listState,
                                        modifier = Modifier.fillMaxSize().dragSelect(listState, paths, selection) { selection = it },
                                        contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                                    ) {
                                        if (showParentRow) {
                                            item(key = "parent-up") {
                                                ParentFolderRow(
                                                    minHeight = metrics.minHeight,
                                                    verticalPadding = metrics.verticalPadding,
                                                    iconSize = rowIconSize,
                                                    horizontalPadding = rowHorizontalPadding,
                                                    iconGap = rowIconGap,
                                                    onClick = { RemotePaths.parent(activePath)?.let { currentPath = it } },
                                                )
                                            }
                                        }
                                        items(folder.items, key = { it.path }) { item ->
                                            var menu by remember { mutableStateOf(false) }
                                            val subtitle = remoteSubtitle(item, folder.summaries[item.path], formats)
                                            FileRow(
                                                title = item.name,
                                                subtitle = subtitle,
                                                selected = item.path in selection,
                                                minHeight = metrics.minHeight,
                                                verticalPadding = metrics.verticalPadding,
                                                horizontalPadding = rowHorizontalPadding,
                                                iconGap = rowIconGap,
                                                titleStyle = titleStyle,
                                                onClick = { if (selection.isNotEmpty()) toggleSelect(item) else openRemoteItem(item) },
                                                onLongClick = { toggleSelect(item) },
                                                leading = { RemoteThumb(server, item, rowIconSize, remoteThumbs, previewsAllowed) },
                                                trailing = {
                                                    Box {
                                                        IconButton(onClick = { menu = true }) {
                                                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_item_options, item.name))
                                                        }
                                                        RemoteItemDropdown(
                                                            expanded = menu,
                                                            onDismiss = { menu = false },
                                                            item = item,
                                                            directDualPane = directDualPane,
                                                            onViewHtml = { downloadAndAct(item) { editorTarget = Triple(item, it, true) } },
                                                            onEditText = { downloadAndAct(item) { editorTarget = Triple(item, it, false) } },
                                                            onOpenWith = {
                                                                downloadAndAct(item) { downloaded ->
                                                                    if (!files.opener.openWith(downloaded.path, "*/*")) {
                                                                        scope.launch { snackbar.showFastSnackbar(msgNoApp) }
                                                                    }
                                                                }
                                                            },
                                                            onShare = { downloadAndAct(item) { files.opener.share(listOf(it.path)) } },
                                                            onCopy = { handleCopyAction(item) },
                                                            onCut = { handleCutAction(item) },
                                                            onCopyTo = { transferTarget = item to false },
                                                            onMoveTo = { transferTarget = item to true },
                                                            onProperties = { propertiesTarget = item },
                                                            onBookmark = { bookmarkRemote(item.path, !item.isDirectory) }.takeIf { canBookmark },
                                                            locked = item.path in renaming,
                                                            onRename = { renameTarget = item },
                                                            onDelete = { deleteTarget = item },
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    LazyListFastScrollbar(
                                        state = listState,
                                        modifier = Modifier.align(Alignment.CenterEnd),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (showNewFolder && server != null) {
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_new_folder),
            initial = stringResource(R.string.browser_new_folder_default),
            confirm = stringResource(R.string.browser_create),
            onConfirm = { name ->
                showNewFolder = false
                transferScope.launch {
                    busyJobs++
                    try {
                        files.network.createFolder(server, activePath, name).fold(
                            onSuccess = { reloadKey++ },
                            onFailure = { snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_folder_failed)) },
                        )
                    } finally {
                        busyJobs--
                    }
                }
            },
            onDismiss = { showNewFolder = false },
            validate = { if (it.isBlank()) emptyMsg else null },
            label = stringResource(R.string.browser_name_label),
            dismiss = stringResource(R.string.browser_cancel),
            selectExtension = true,
        )
    }

    renameTarget?.let { target ->
        val srv = server ?: return@let
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_rename),
            initial = target.name,
            confirm = stringResource(R.string.browser_rename),
            onConfirm = { newName ->
                renameTarget = null
                renaming = renaming + target.path
                transferScope.launch {
                    busyJobs++
                    try {
                        files.network.rename(srv, target.path, newName).fold(
                            onSuccess = { reloadKey++ },
                            onFailure = { err -> scope.launch { snackbar.showFastSnackbar(err.message ?: resources.getString(R.string.browser_rename_failed)) } },
                        )
                        renaming = renaming - target.path
                    } finally {
                        busyJobs--
                    }
                }
            },
            onDismiss = { renameTarget = null },
            validate = { if (it.isBlank()) emptyMsg else null },
            label = stringResource(R.string.browser_name_label),
            dismiss = stringResource(R.string.browser_cancel),
            selectExtension = target.isDirectory,
        )
    }

    deleteTarget?.let { target ->
        val srv = server ?: return@let
        ConfirmDialog(
            title = stringResource(R.string.browser_network_delete_item_title, target.name),
            text = stringResource(R.string.browser_network_delete_item_body),
            confirm = stringResource(R.string.browser_delete_confirm),
            onConfirm = {
                deleteTarget = null
                transferScope.launch {
                    busyJobs++
                    try {
                        files.network.delete(srv, listOf(target)).fold(
                            onSuccess = { reloadKey++ },
                            onFailure = { snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_delete_failed)) },
                        )
                    } finally {
                        busyJobs--
                    }
                }
            },
            onDismiss = { deleteTarget = null },
            dismiss = stringResource(R.string.browser_cancel),
        )
    }

    transferTarget?.let { (target, move) ->
        val srv = server ?: return@let
        val blocked = if (target.isDirectory) setOf("${srv.id}::${target.path}") else emptySet()
        FolderPickerDialog(
            title = stringResource(if (move) R.string.browser_move_to else R.string.browser_copy_to),
            startPath = StorageAccess.internalRoot,
            confirmLabel = stringResource(if (move) R.string.browser_move_here else R.string.browser_copy_here),
            onPick = {},
            onPickDestination = { dest ->
                transferTarget = null
                performTransfer(listOf(target), dest, move) {}
            },
            onDismiss = { transferTarget = null },
            disallowed = blocked,
            showHidden = showHidden,
        )
    }

    deleteTargets?.let { targets ->
        val srv = server ?: return@let
        ConfirmDialog(
            title = if (targets.size == 1) {
                stringResource(R.string.browser_network_delete_item_title, targets[0].name)
            } else {
                pluralStringResource(R.plurals.browser_selected_count, targets.size, targets.size)
            },
            text = stringResource(R.string.browser_network_delete_item_body),
            confirm = stringResource(R.string.browser_delete_confirm),
            onConfirm = {
                deleteTargets = null
                selection = emptySet()
                transferScope.launch {
                    busyJobs++
                    try {
                        files.network.delete(srv, targets).fold(
                            onSuccess = {
                                files.network.invalidateFolderSummaries(srv.id)
                                reloadKey++
                            },
                            onFailure = { snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_delete_failed)) },
                        )
                    } finally {
                        busyJobs--
                    }
                }
            },
            onDismiss = { deleteTargets = null },
            dismiss = stringResource(R.string.browser_cancel),
        )
    }

    transferTargets?.let { (targets, move) ->
        val srv = server ?: return@let
        val blocked = targets.filter { it.isDirectory }.map { "${srv.id}::${it.path}" }.toSet()
        FolderPickerDialog(
            title = stringResource(if (move) R.string.browser_move_to else R.string.browser_copy_to),
            startPath = StorageAccess.internalRoot,
            confirmLabel = stringResource(if (move) R.string.browser_move_here else R.string.browser_copy_here),
            onPick = {},
            onPickDestination = { dest ->
                transferTargets = null
                selection = emptySet()
                performTransfer(targets, dest, move) {}
            },
            onDismiss = { transferTargets = null },
            disallowed = blocked,
            showHidden = showHidden,
        )
    }

    pendingMoveTarget?.let { targets ->
        val dest = other
        if (dest != null) {
            DualPaneMoveConfirmDialog(
                count = targets.size,
                destinationLabel = dest.label,
                onConfirm = { dontAskAgain ->
                    if (dontAskAgain) onSkipMoveConfirmChange(true)
                    pendingMoveTarget = null
                    performTransfer(targets, dest.destination, true, dest.refresh)
                },
                onDismiss = { pendingMoveTarget = null },
            )
        } else {
            pendingMoveTarget = null
        }
    }

    propertiesTarget?.let { target ->
        RemotePropertiesDialog(
            server = server,
            item = target,
            onDismiss = { propertiesTarget = null },
        )
    }

    editorTarget?.let { (item, cachedFile, htmlMode) ->
        val srv = server
        val source = remember(item.path, cachedFile.path, srv?.id) {
            EditorSource.Custom(
                key = "${srv?.id}::${item.path}::${cachedFile.lastModified()}",
                displayName = item.name,
                baseDir = cachedFile.parent ?: "/",
                load = {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val total = cachedFile.length()
                            val truncated = total > MAX_EDITOR_BYTES
                            val toRead = total.coerceAtMost(MAX_EDITOR_BYTES.toLong()).toInt()
                            val buf = ByteArray(toRead)
                            var offset = 0
                            cachedFile.inputStream().use { input ->
                                while (offset < toRead) {
                                    val n = input.read(buf, offset, toRead - offset)
                                    if (n <= 0) break
                                    offset += n
                                }
                            }
                            EditorLoaded(
                                content = String(buf, 0, offset, Charsets.UTF_8),
                                totalBytes = total,
                                truncated = truncated,
                                writable = srv != null && !truncated,
                            )
                        }.getOrElse { err ->
                            EditorLoaded("", 0L, false, false, err.message ?: resources.getString(R.string.browser_text_cant_read))
                        }
                    }
                },
                save = if (srv != null) {
                    { text ->
                        withContext(Dispatchers.IO) {
                            // Uploaded from a separate file; the cache updates after.
                            val pending = File(cachedFile.parentFile, ".${cachedFile.name}.hatch-upload")
                            try {
                                runCatching {
                                    pending.writeBytes(text.toByteArray(Charsets.UTF_8))
                                    files.network.uploadLocalFileOverwrite(srv, item.path, pending).getOrThrow()
                                    if (!pending.renameTo(cachedFile)) pending.copyTo(cachedFile, overwrite = true)
                                }
                            } finally {
                                if (pending.exists()) pending.delete()
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }
        SharedFileEditorDialog(
            source = source,
            initialHtmlPreview = htmlMode,
            onOpenWith = {
                if (!files.opener.openWith(cachedFile.path, "*/*")) {
                    scope.launch { snackbar.showFastSnackbar(msgNoApp) }
                }
            },
            onShare = { files.opener.share(listOf(cachedFile.path)) },
            lineMode = appSettings.lineEditor,
            onLineModeChange = { on -> scope.launch { data.settings.update { it.copy(lineEditor = on) } } },
            onSaved = { reloadKey++ },
            onDismiss = {
                editorTarget = null
                BookmarkReturn.fileClosed()
            },
        )
    }
}

@Composable
private fun RemotePropertiesDialog(
    server: NetworkServer?,
    item: RemoteFileItem,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val network = remember(context) { FilesGraph.get(context).network }
    val formats = rememberFormats()
    var stats by remember(server?.id, item.path) { mutableStateOf<FolderStats?>(null) }

    LaunchedEffect(server?.id, item.path) {
        if (item.isDirectory && server != null) {
            network.measureFolderStats(server, item.path).onSuccess { stats = it }
        }
    }

    val copyPath: (String) -> Unit = { value ->
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(item.name, value))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FileIcon(item.kind)
                Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider()
                val currentStats = stats
                val sizeText = when {
                    !item.isDirectory && item.size > 1024L ->
                        "${formats.size(item.size)} (${resources.getString(R.string.browser_props_exact_bytes, java.text.NumberFormat.getIntegerInstance().format(item.size))})"
                    !item.isDirectory -> formats.size(item.size)
                    currentStats == null -> stringResource(R.string.browser_props_counting)
                    else -> formats.size(currentStats.bytes)
                }
                RemotePropRow(stringResource(R.string.browser_props_size), sizeText)
                if (item.isDirectory) {
                    stats?.let { st ->
                        val filesCount = st.files.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val foldersCount = st.folders.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val filesText = pluralStringResource(R.plurals.browser_props_files, filesCount, filesCount)
                        val foldersText = pluralStringResource(R.plurals.browser_props_folders, foldersCount, foldersCount)
                        RemotePropRow(
                            stringResource(R.string.browser_props_contains),
                            stringResource(R.string.browser_props_contains_value, filesText, foldersText),
                        )
                    }
                }
                RemotePropRow(stringResource(R.string.browser_props_location), item.path) {
                    IconButton(onClick = { copyPath(item.path) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_path))
                    }
                }
                if (server != null) {
                    RemotePropRow(stringResource(R.string.browser_network_server_label), "${server.displayName} (${server.endpointLabel})")
                }
                RemotePropRow(
                    stringResource(R.string.browser_props_type),
                    if (item.isDirectory) stringResource(R.string.browser_props_folder)
                    else Archives.formatOf(item.name) ?: mimeTypeOf(item.name),
                )
                if (item.lastModified > 0L) {
                    RemotePropRow(stringResource(R.string.browser_props_modified), formats.dateTime(item.lastModified))
                }
                if (item.permissions.isNotBlank()) {
                    RemotePropRow(stringResource(R.string.browser_network_permissions), item.permissions)
                }
                RemotePropRow(
                    stringResource(R.string.browser_props_hidden),
                    stringResource(if (item.name.startsWith(".")) R.string.browser_yes else R.string.browser_no),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_close)) }
        },
    )
}

@Composable
private fun remoteSubtitle(
    item: RemoteFileItem,
    summary: RemoteFolderSummary?,
    formats: io.github.xnick417x.hatch.ui.components.Formats,
): String {
    val meta = if (item.isDirectory) {
        val countText = summary?.let { pluralStringResource(R.plurals.browser_folder_items, it.childCount, it.childCount) }
        val sizeText = summary?.let { formats.shortSize(it.bytes) }
        listOfNotNull(
            countText,
            sizeText,
            if (item.lastModified > 0L) formats.date(item.lastModified) else null,
        ).joinToString(", ")
    } else {
        listOfNotNull(
            formats.shortSize(item.size),
            if (item.lastModified > 0L) formats.date(item.lastModified) else null,
        ).joinToString(", ")
    }
    // Folders show their item count and size; permissions stay in Properties.
    return listOfNotNull(
        meta.takeIf { it.isNotEmpty() },
        item.permissions.takeIf { it.isNotBlank() && !item.isDirectory },
    ).joinToString(" · ")
}

@Composable
private fun RemoteItemDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    item: RemoteFileItem,
    directDualPane: Boolean = false,
    onViewHtml: () -> Unit,
    onEditText: () -> Unit,
    onOpenWith: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onCopyTo: () -> Unit,
    onMoveTo: () -> Unit,
    onProperties: () -> Unit,
    locked: Boolean,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onBookmark: (() -> Unit)? = null,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (!item.isDirectory) {
            if (isHtmlFile(item.name)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_view_html)) },
                    leadingIcon = { Icon(Icons.Outlined.Preview, contentDescription = null) },
                    onClick = {
                        onDismiss()
                        onViewHtml()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_edit_text)) },
                leadingIcon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onEditText()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_open_with)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onOpenWith()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_share)) },
                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onShare()
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.browser_copy)) },
            enabled = !locked,
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
            onClick = {
                onDismiss()
                onCopy()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(if (directDualPane) R.string.browser_move else R.string.browser_cut)) },
            enabled = !locked,
            leadingIcon = {
                Icon(
                    if (directDualPane) Icons.AutoMirrored.Outlined.DriveFileMove else Icons.Outlined.ContentCut,
                    contentDescription = null,
                )
            },
            onClick = {
                onDismiss()
                onCut()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.browser_copy_to)) },
            enabled = !locked,
            leadingIcon = { Icon(Icons.Outlined.FileCopy, contentDescription = null) },
            onClick = {
                onDismiss()
                onCopyTo()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.browser_move_to)) },
            enabled = !locked,
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null) },
            onClick = {
                onDismiss()
                onMoveTo()
            },
        )
        if (onBookmark != null) {
            DropdownMenuItem(
                text = { Text(stringResource(if (item.isDirectory) R.string.browser_bookmark_folder else R.string.browser_add_bookmark)) },
                leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onBookmark()
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.browser_properties)) },
            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
            onClick = {
                onDismiss()
                onProperties()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.browser_rename)) },
            enabled = !locked,
            leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null) },
            onClick = {
                onDismiss()
                onRename()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.browser_delete)) },
            enabled = !locked,
            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
            onClick = {
                onDismiss()
                onDelete()
            },
        )
    }
}

@Composable
private fun RemotePropRow(label: String, value: String, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        trailing?.invoke()
    }
}

// One folder's body, kept so a leaving folder shows its own items.
private data class RemoteFolderView(
    val path: String,
    val items: List<RemoteFileItem>,
    val loading: Boolean,
    val error: String?,
    val summaries: Map<String, RemoteFolderSummary>,
)

// A server photo's preview, else the type icon.
@Composable
private fun RemoteThumb(server: NetworkServer?, item: RemoteFileItem, size: androidx.compose.ui.unit.Dp, enabled: Boolean, fetch: Boolean) {
    if (!enabled || server == null || item.isDirectory || item.kind != FileKind.IMAGE) {
        FileIcon(item.kind, size = size)
        return
    }
    val context = LocalContext.current
    val files = remember(context) { FilesGraph.get(context) }
    // Cached previews load off main; new ones wait for fetch.
    val thumb by androidx.compose.runtime.produceState<File?>(null, server.id, item.path, item.size, item.lastModified, fetch) {
        if (value == null) value = withContext(Dispatchers.IO) { RemoteThumbnails.cached(server, item, context.cacheDir) }
        if (value == null && fetch) value = RemoteThumbnails.thumbnailFor(files.network, server, item, context.cacheDir)
    }
    val file = thumb
    if (file == null) {
        FileIcon(item.kind, size = size)
    } else {
        coil3.compose.AsyncImage(
            model = file,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(size).clip(MaterialTheme.shapes.small),
        )
    }
}

// A screen-high scrolling area, so pull to refresh works on empty and error screens too.
@Composable
private fun Pullable(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(height)) { content() }
        }
    }
}

// Server transfers live here, so leaving doesn't cancel them.
internal object NetworkJobs {
    // A stray error in one transfer is dropped, not a crash of the app.
    val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> },
    )
}

// Relists the folder and says how it went once archive items have been sent.
@Composable
internal fun OnArchiveSent(operations: OperationsRepository, snackbar: SnackbarHostState, reload: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val currentReload by rememberUpdatedState(reload)
    LaunchedEffect(operations, snackbar) {
        operations.finished.collect { op ->
            if ((op.operation as? FileOperation.ExtractExtra)?.sendTo == null) return@collect
            currentReload()
            val title = FileOperationService.title(context, op)
            when (op.status) {
                OperationStatus.DONE -> snackbar.showFastSnackbar(resources.getString(FilesR.string.files_op_finished, title))
                OperationStatus.FAILED ->
                    snackbar.showFastSnackbar(op.message ?: resources.getString(FilesR.string.files_op_failed, title))
                else -> Unit
            }
        }
    }
}

// Copies to App Storage or a server, with phone files locked.
internal object LocalTransfers {
    private val active = java.util.concurrent.ConcurrentHashMap<Long, List<String>>()
    private val ids = java.util.concurrent.atomic.AtomicLong()

    fun touches(path: String): Boolean = active.values.any { paths ->
        paths.any { p -> path == p || path.startsWith("$p/") || p.startsWith("$path/") }
    }

    // Holds [paths] while [block] runs in the caller's own coroutine.
    suspend fun <T> holding(paths: List<String>, block: suspend () -> T): T {
        val id = ids.incrementAndGet()
        active[id] = paths
        try {
            return block()
        } finally {
            active.remove(id)
        }
    }

    fun run(paths: List<String>, block: suspend () -> Unit) {
        val id = ids.incrementAndGet()
        active[id] = paths
        NetworkJobs.scope.launch {
            try {
                block()
            } finally {
                active.remove(id)
            }
        }
    }
}

// Selection header: count, close, select all and invert.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteSelectionTopBar(
    count: Int,
    compact: Boolean,
    highlighted: Boolean,
    embeddedDualPane: Boolean,
    barInsets: WindowInsets,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
) {
    if (compact) {
        val container = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface
        Surface(color = container, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.windowInsetsPadding(barInsets)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
                    }
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                    IconButton(onClick = onSelectAll, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                    }
                    IconButton(onClick = onInvert, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_invert_selection))
                    }
                }
                if (highlighted) HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary) else HorizontalDivider()
            }
        }
    } else {
        Column {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                windowInsets = barInsets,
                title = {
                    Text(
                        pluralStringResource(R.plurals.browser_selected_count, count, count),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
                    }
                },
                actions = {
                    IconButton(onClick = onSelectAll) {
                        Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                    }
                    IconButton(onClick = onInvert) {
                        Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_invert_selection))
                    }
                },
            )
            if (embeddedDualPane) {
                if (highlighted) HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary) else HorizontalDivider()
            }
        }
    }
}

// Folder listings seen this session, so Back to a parent shows at once.
internal object RemoteListings {
    private const val MAX = 40
    private val listings = object : LinkedHashMap<String, List<RemoteFileItem>>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RemoteFileItem>>) = size > MAX
    }

    fun key(server: String, path: String, hidden: Boolean) = "$server|$hidden|$path"

    @Synchronized
    fun get(key: String): List<RemoteFileItem>? = listings[key]

    @Synchronized
    fun put(key: String, items: List<RemoteFileItem>) {
        listings[key] = items
    }
}

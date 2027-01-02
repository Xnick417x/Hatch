package io.github.xnick417x.hatch.feature.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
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
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Add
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
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.SafCrumb
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.ClipSource
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.FolderStats
import io.github.xnick417x.hatch.files.R as FilesR
import io.github.xnick417x.hatch.files.SafItem
import io.github.xnick417x.hatch.files.SafRealPath
import io.github.xnick417x.hatch.files.SortField
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.DelayedLoadingPane
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FileGridCell
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FileRow
import io.github.xnick417x.hatch.ui.components.FolderPickerDialog
import io.github.xnick417x.hatch.ui.components.LazyGridFastScrollbar
import io.github.xnick417x.hatch.ui.components.LazyListFastScrollbar
import io.github.xnick417x.hatch.ui.components.NameDialog
import io.github.xnick417x.hatch.ui.components.QuickThumbnail
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.apkIconViaCopy
import io.github.xnick417x.hatch.ui.components.rememberFormats
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Folder browser for a granted SAF app storage tree (Termux, emulators, etc.).
@Composable
fun AppStorageScreen(
    treeUri: String,
    label: String,
    onBack: () -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppStoragePane(
        treeUri = treeUri,
        label = label,
        onBack = onBack,
        onGoHome = onGoHome,
        modifier = modifier,
    )
}

@Composable
internal fun AppStoragePane(
    treeUri: String,
    label: String,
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
    val dataGraph = remember(context) { DataGraph.get(context) }
    val filesGraph = remember(context) { FilesGraph.get(context) }
    val scope = rememberCoroutineScope()
    val appSettings by dataGraph.settings.settings.collectAsState(initial = Settings())
    val effectiveView = viewConfig?.withoutDualList()
    val effectiveViewMode = when {
        effectiveView != null -> effectiveView.viewMode
        embeddedDualPane && appSettings.viewMode == ViewMode.DUAL_LIST -> ViewMode.LIST
        else -> appSettings.viewMode
    }
    val effectiveListSize = effectiveView?.listSize ?: if (embeddedDualPane) appSettings.listSize.coerceIn(0, 2) else appSettings.listSize
    val effectiveGridSize = effectiveView?.gridSize ?: if (embeddedDualPane) appSettings.gridSize.coerceIn(0, 2) else appSettings.gridSize
    val setViewMode: (ViewMode) -> Unit = { mode ->
        if (effectiveView != null && onViewConfigChange != null) {
            onViewConfigChange(effectiveView.copy(viewMode = mode).withoutDualList())
        } else {
            scope.launch { dataGraph.settings.update { it.copy(viewMode = mode) } }
        }
    }
    val setListSize: (Int) -> Unit = { size ->
        if (effectiveView != null && onViewConfigChange != null) {
            onViewConfigChange(effectiveView.copy(listSize = size).withoutDualList())
        } else {
            scope.launch { dataGraph.settings.update { it.copy(listSize = size) } }
        }
    }
    val setGridSize: (Int) -> Unit = { size ->
        if (effectiveView != null && onViewConfigChange != null) {
            onViewConfigChange(effectiveView.copy(gridSize = size).withoutDualList())
        } else {
            scope.launch { dataGraph.settings.update { it.copy(gridSize = size) } }
        }
    }
    val showHidden = appSettings.showHidden
    val repo = filesGraph.appStorage
    val clipboard = filesGraph.clipboard
    val clip by clipboard.content.collectAsState()
    val rootId = remember(treeUri) { runCatching { repo.rootDocumentId(treeUri) }.getOrNull() }
    val localSnackbar = remember { SnackbarHostState() }
    val snackbar = externalSnackbar ?: localSnackbar
    val formats = rememberFormats()

    var stack by remember(treeUri) {
        val left = BrowseMemory.safStacks[treeUri]?.takeIf { it.firstOrNull()?.first == rootId }
        mutableStateOf(left ?: listOfNotNull(rootId?.let { it to label }))
    }
    LaunchedEffect(treeUri, stack) { BrowseMemory.safStacks[treeUri] = stack }
    var items by remember { mutableStateOf<List<SafItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    // Pulled down to refresh: the list stays up while it is reread.
    var refreshing by remember { mutableStateOf(false) }
    // The same without the spinner, after coming back to the app.
    var rereading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // A new folder counts as loading until its own listing lands.
    var listedFor by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var listing by remember { mutableIntStateOf(0) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }

    var showNewFolder by remember { mutableStateOf(false) }
    var showNewFile by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SafItem?>(null) }
    // Being renamed now, so it can't be changed again meanwhile.
    var renaming by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteTargets by remember { mutableStateOf<List<SafItem>>(emptyList()) }
    var transferTargets by remember { mutableStateOf<Pair<List<SafItem>, Boolean>?>(null) }
    var pendingMoveTargets by remember { mutableStateOf<List<SafItem>?>(null) }
    var propertiesTargets by remember { mutableStateOf<List<SafItem>>(emptyList()) }
    var folderCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var folderSizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    // Shared sort; sizes arrive as measured, unmeasured folders last.
    val sortComparator = remember(appSettings.sort, if (appSettings.sort.usesFolderSizes() || appSettings.sort.folderField == SortField.ITEMS) Pair(folderSizes, folderCounts) else Unit) {
        appSettings.sort.comparatorOf<SafItem>(
            isDirectory = { it.isDirectory },
            name = { it.name },
            size = { if (it.isDirectory) folderSizes[it.documentId] else it.size },
            date = { it.lastModified },
            itemCount = { folderCounts[it.documentId]?.toLong() },
        )
    }
    LaunchedEffect(sortComparator) { items = items.sortedWith(sortComparator) }

    val current = stack.lastOrNull()
    // [trail] runs from the App Storage root to the folder being bookmarked.
    val bookmarkSaf: (List<Pair<String, String>>, Boolean) -> Unit = { trail, isFile ->
        trail.lastOrNull()?.let { (_, name) ->
            scope.launch {
                dataGraph.places.addBookmark(Bookmark.appStorage(treeUri, label, trail.map { (id, n) -> SafCrumb(id, n) }, name, isFile))
                snackbar.showFastSnackbar(resources.getString(R.string.browser_msg_bookmarked, name))
            }
        }
    }
    val canGoUp = stack.size > 1
    // A second quick Back can't empty the trail.
    fun goUp() {
        if (stack.size > 1) stack = stack.dropLast(1)
    }
    val selecting = selection.isNotEmpty()
    val selectedItems = remember(items, selection) { items.filter { it.documentId in selection } }
    val allSelectedWritable = remember(selectedItems) { selectedItems.isNotEmpty() && selectedItems.all { it.canWrite } }
    val allSelectedFiles = remember(selectedItems) { selectedItems.isNotEmpty() && selectedItems.all { !it.isDirectory } }

    val msgCopied = stringResource(R.string.browser_app_storage_copied)
    val msgMoved = stringResource(R.string.browser_app_storage_moved)
    val msgNoApp = stringResource(R.string.browser_msg_no_app)

    OnArchiveSent(filesGraph.operations, snackbar) { reloadKey++ }

    LaunchedEffect(refreshSignal) {
        if (refreshSignal > 0) {
            repo.invalidateFolderSizes(treeUri)
            reloadKey++
        }
    }

    LaunchedEffect(treeUri, current?.first, current?.second, label) {
        val doc = current
        if (doc == null) {
            onDestinationChanged(null)
        } else {
            val destLabel = if (stack.size > 1) "$label / ${doc.second}" else label
            onDestinationChanged(
                PaneDestination(
                    destination = StorageDestination.AppStorage(treeUri, doc.first, destLabel),
                    label = destLabel,
                    writable = true,
                    refresh = {
                        repo.invalidateFolderSizes(treeUri)
                        reloadKey++
                    },
                ),
            )
        }
    }

    // App-wide, so leaving the screen can't stop a copy halfway; messages use the screen's scope.
    val performTransfer: (List<SafItem>, StorageDestination, Boolean, () -> Unit) -> Unit = { targets, dest, move, onDone ->
        NetworkJobs.scope.launch {
            busy = true
            try {
                val res = when (dest) {
                    is StorageDestination.Local -> LocalTransfers.holding(listOf(dest.path)) { repo.exportItemsToLocal(treeUri, targets, dest.path, move) }
                    is StorageDestination.AppStorage -> {
                        if (move && dest.treeUri == treeUri && dest.documentId == current?.first) {
                            Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_already_here)))
                        } else {
                            repo.transferSafItems(treeUri, targets, dest.treeUri, dest.documentId, move)
                        }
                    }
                    is StorageDestination.Network -> {
                        val server = filesGraph.network.findServer(dest.serverId)
                        if (server == null) {
                            Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_server_gone)))
                        } else {
                            filesGraph.network.importFromAppStorage(
                                server,
                                dest.path,
                                treeUri,
                                targets,
                                move,
                                repo,
                                context.cacheDir,
                            )
                        }
                    }
                }
                res.fold(
                    onSuccess = {
                        selection = emptySet()
                        if (move) {
                            repo.invalidateFolderSizes(treeUri)
                            reloadKey++
                        }
                        onDone()
                        scope.launch { snackbar.showFastSnackbar(if (move) msgMoved else msgCopied) }
                    },
                    onFailure = { err -> scope.launch { snackbar.showFastSnackbar(err.message ?: resources.getString(R.string.browser_transfer_failed)) } },
                )
            } finally {
                busy = false
            }
        }
    }

    val handleCopyAction: (List<SafItem>) -> Unit = { targets ->
        if (directDualPane && other != null) {
            performTransfer(targets, other.destination, false, other.refresh)
        } else {
            current?.first?.let { parentId ->
                clipboard.copyAppStorage(treeUri, parentId, targets)
                selection = emptySet()
            }
        }
    }

    val handleCutAction: (List<SafItem>) -> Unit = { targets ->
        if (directDualPane && other != null) {
            if (skipMoveConfirm) {
                performTransfer(targets, other.destination, true, other.refresh)
            } else {
                pendingMoveTargets = targets
            }
        } else {
            current?.first?.let { parentId ->
                clipboard.cutAppStorage(treeUri, parentId, targets)
                selection = emptySet()
            }
        }
    }

    val toggleSelect: (String) -> Unit = { docId ->
        selection = if (docId in selection) selection - docId else selection + docId
    }

    var lastReload by remember { mutableIntStateOf(0) }
    LaunchedEffect(treeUri, current?.first, showHidden, reloadKey) {
        val docId = current?.first
        val keepList = refreshing || rereading
        if (!keepList) selection = emptySet()
        if (docId == null) {
            loading = false
            refreshing = false
            rereading = false
            error = resources.getString(R.string.browser_app_storage_invalid)
            listedFor = null
            return@LaunchedEffect
        }
        if (!keepList) {
            loading = true
            error = null
        }
        val listingKey = SafListings.key(treeUri, docId, showHidden)
        // A folder seen before shows at once, then refreshes; not on a reload.
        val remembered = if (!keepList && reloadKey == lastReload) SafListings.get(listingKey) else null
        lastReload = reloadKey
        if (remembered != null) {
            items = remembered.sortedWith(sortComparator)
            if (listedFor != docId) folderCounts = emptyMap()
            listedFor = docId
            folderSizes = remembered.filter { it.isDirectory }
                .mapNotNull { e -> repo.cachedFolderSize(treeUri, e.documentId)?.let { e.documentId to it } }
                .toMap()
            loading = false
        }
        repo.list(treeUri, docId, showHidden).fold(
            onSuccess = { listed ->
                SafListings.put(listingKey, listed)
                error = null
                items = listed.sortedWith(sortComparator)
                val ids = listed.mapTo(HashSet()) { it.documentId }
                selection = selection.filterTo(HashSet()) { it in ids }
                // Counts stay up until they are counted again.
                if (listedFor != docId) folderCounts = emptyMap()
                listedFor = docId
                val cached = HashMap<String, Long>()
                for (item in listed) {
                    if (item.isDirectory) {
                        repo.cachedFolderSize(treeUri, item.documentId)?.let { cached[item.documentId] = it }
                    }
                }
                folderSizes = cached
                listing++
                loading = false
                refreshing = false
                rereading = false
            },
            onFailure = {
                error = it.message ?: resources.getString(R.string.browser_list_app_failed)
                listedFor = docId
                loading = false
                refreshing = false
                rereading = false
            },
        )
    }

    // Skips the first resume, already listed; cached folder sizes stay.
    val resumed = remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (resumed.value) {
            rereading = true
            reloadKey++
        }
        resumed.value = true
    }

    // A bookmarked file's folder is empty or failed: drop the cover.
    LaunchedEffect(stack.lastOrNull()?.first, listedFor, loading, error, items.isEmpty()) {
        val (folderId, _) = BrowseMemory.safFilesToOpen[treeUri] ?: return@LaunchedEffect
        if (stack.lastOrNull()?.first != folderId || loading || listedFor != folderId) return@LaunchedEffect
        if (error != null || items.isEmpty()) {
            BrowseMemory.safFilesToOpen.remove(treeUri)
            BookmarkReturn.giveUp()
        }
    }

    // Fills folder counts and sizes off main; a refresh redoes it, a sort doesn't.
    LaunchedEffect(treeUri, listing) {
        val dirs = items.filter { it.isDirectory }.take(200)
        if (dirs.isEmpty()) return@LaunchedEffect
        val initialCounts = folderCounts
        val initialSizes = folderSizes
        delay(100)
        withContext(Dispatchers.IO) {
            val counts = HashMap<String, Int>(initialCounts)
            var lastPublish = System.nanoTime()
            var dirtyCounts = false
            for (dir in dirs) {
                val count = repo.countChildren(treeUri, dir.documentId, showHidden)
                if (count != null) {
                    counts[dir.documentId] = count
                    dirtyCounts = true
                    val now = System.nanoTime()
                    if (now - lastPublish >= 350_000_000L) {
                        val snapshot = counts.toMap()
                        withContext(Dispatchers.Main) { folderCounts = snapshot }
                        lastPublish = now
                        dirtyCounts = false
                    }
                }
            }
            if (dirtyCounts) {
                val snapshot = counts.toMap()
                withContext(Dispatchers.Main) { folderCounts = snapshot }
            }
            val sizes = HashMap<String, Long>(initialSizes)
            var dirtySizes = false
            lastPublish = System.nanoTime()
            // Big folders are counted in full after the quick ones show.
            val big = ArrayList<String>()
            for (dir in dirs) {
                if (dir.documentId in sizes) continue
                val bytes = repo.measureFolderSize(treeUri, dir.documentId, quick = true)
                if (bytes == null) {
                    big += dir.documentId
                    continue
                }
                sizes[dir.documentId] = bytes
                dirtySizes = true
                val now = System.nanoTime()
                if (now - lastPublish >= 350_000_000L) {
                    val snapshot = sizes.toMap()
                    withContext(Dispatchers.Main) { folderSizes = snapshot }
                    lastPublish = now
                    dirtySizes = false
                }
            }
            if (dirtySizes) {
                val snapshot = sizes.toMap()
                withContext(Dispatchers.Main) { folderSizes = snapshot }
            }
            for (id in big) {
                sizes[id] = repo.measureFolderSize(treeUri, id) ?: continue
                val snapshot = sizes.toMap()
                withContext(Dispatchers.Main) { folderSizes = snapshot }
            }
        }
    }

    BackHandler(enabled = active && (selecting || canGoUp)) {
        if (selecting) {
            selection = emptySet()
        } else {
            goUp()
        }
    }

    val showParentRow = directDualPane && canGoUp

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
                if (compactPane && onSwitchLocation != null) {
                    if (selecting) {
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
                                    IconButton(onClick = { selection = emptySet() }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
                                    }
                                    Text(
                                        selection.size.toString(),
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                                    )
                                    IconButton(onClick = { selection = items.map { it.documentId }.toSet() }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                                    }
                                    IconButton(onClick = { selection = items.map { it.documentId }.toSet() - selection }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_invert_selection))
                                    }
                                }
                                if (highlighted) HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary) else HorizontalDivider()
                            }
                        }
                    } else {
                        CompactPaneHeader(
                            title = current?.second ?: label,
                            subtitle = if (stack.size > 1) stack.joinToString("/") { it.second } else label,
                            highlighted = highlighted,
                            insets = insets,
                            onSwitchLocation = onSwitchLocation,
                            actions = {
                                ViewModeMenu(
                                    viewMode = effectiveViewMode,
                                    listSize = effectiveListSize,
                                    gridSize = effectiveGridSize,
                                    onSetViewMode = setViewMode,
                                    onSetListSize = setListSize,
                                    onSetGridSize = setGridSize,
                                    compact = true,
                                    allowDualList = !embeddedDualPane,
                                )
                                SortOrderButton(appSettings.sort, onChange = { order -> scope.launch { dataGraph.settings.update { it.copy(sort = order) } } }, compact = true)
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
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_bookmark_folder)) },
                                            leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                                            enabled = current != null,
                                            onClick = {
                                                topMenu = false
                                                bookmarkSaf(stack, false)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_new_folder)) },
                                            leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                                            enabled = current != null && !busy,
                                            onClick = {
                                                topMenu = false
                                                showNewFolder = true
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_new_file)) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                                            enabled = current != null && !busy,
                                            onClick = {
                                                topMenu = false
                                                showNewFile = true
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
                                                scope.launch { dataGraph.settings.update { it.copy(showHidden = !showHidden) } }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_select_all)) },
                                            leadingIcon = { Icon(Icons.Outlined.SelectAll, contentDescription = null) },
                                            enabled = items.isNotEmpty(),
                                            onClick = {
                                                topMenu = false
                                                selection = items.map { it.documentId }.toSet()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_folder_properties)) },
                                            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                            enabled = current != null,
                                            onClick = {
                                                topMenu = false
                                                current?.let { (docId, name) ->
                                                    propertiesTargets = listOf(
                                                        SafItem(
                                                            uri = treeUri,
                                                            documentId = docId,
                                                            name = name,
                                                            isDirectory = true,
                                                            size = 0L,
                                                            lastModified = 0L,
                                                            mimeType = "vnd.android.document/directory",
                                                            canWrite = true,
                                                            kind = io.github.xnick417x.hatch.files.FileKind.FOLDER,
                                                        ),
                                                    )
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_retry)) },
                                            leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                                            onClick = {
                                                topMenu = false
                                                repo.invalidateFolderSizes(treeUri)
                                                reloadKey++
                                            },
                                        )
                                    }
                                }
                            },
                        )
                    }
                } else {
                    Column {
                        if (selecting) {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ),
                                windowInsets = barInsets,
                                title = {
                                    Text(
                                        pluralStringResource(R.plurals.browser_selected_count, selection.size, selection.size),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                navigationIcon = {
                                    IconButton(onClick = { selection = emptySet() }) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
                                    }
                                },
                                actions = {
                                    IconButton(onClick = { selection = items.map { it.documentId }.toSet() }) {
                                        Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                                    }
                                    IconButton(onClick = { selection = items.map { it.documentId }.toSet() - selection }) {
                                        Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_invert_selection))
                                    }
                                },
                            )
                        } else {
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
                                                current?.second ?: label,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (stack.size > 1) {
                                                Text(
                                                    stack.joinToString("/") { it.second },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (onSwitchLocation != null) {
                                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = stringResource(R.string.browser_switch_storage))
                                        }
                                    }
                                },
                                navigationIcon = {
                                    if (!embeddedDualPane || canGoUp) {
                                        IconButton(onClick = { if (canGoUp) goUp() else onBack() }) {
                                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                                        }
                                    }
                                },
                                actions = {
                                    var addMenu by remember { mutableStateOf(false) }
                                    Box {
                                        IconButton(onClick = { addMenu = true }, enabled = current != null && !busy) {
                                            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.browser_new))
                                        }
                                        DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_new_folder)) },
                                                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                                                onClick = {
                                                    addMenu = false
                                                    showNewFolder = true
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_new_file)) },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                                                onClick = {
                                                    addMenu = false
                                                    showNewFile = true
                                                },
                                            )
                                        }
                                    }
                                    ViewModeMenu(
                                        viewMode = effectiveViewMode,
                                        listSize = effectiveListSize,
                                        gridSize = effectiveGridSize,
                                        onSetViewMode = setViewMode,
                                        onSetListSize = setListSize,
                                        onSetGridSize = setGridSize,
                                        allowDualList = !embeddedDualPane,
                                    )
                                    SortOrderButton(appSettings.sort, onChange = { order -> scope.launch { dataGraph.settings.update { it.copy(sort = order) } } })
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
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_bookmark_folder)) },
                                                leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                                                enabled = current != null,
                                                onClick = {
                                                    topMenu = false
                                                    bookmarkSaf(stack, false)
                                                },
                                            )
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
                                                    scope.launch { dataGraph.settings.update { it.copy(showHidden = !showHidden) } }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_folder_properties)) },
                                                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                                enabled = current != null,
                                                onClick = {
                                                    topMenu = false
                                                    current?.let { (docId, name) ->
                                                        propertiesTargets = listOf(
                                                            SafItem(
                                                                uri = treeUri,
                                                                documentId = docId,
                                                                name = name,
                                                                isDirectory = true,
                                                                size = 0L,
                                                                lastModified = 0L,
                                                                mimeType = "vnd.android.document/directory",
                                                                canWrite = true,
                                                                kind = io.github.xnick417x.hatch.files.FileKind.FOLDER,
                                                            ),
                                                        )
                                                    }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_retry)) },
                                                leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                                                onClick = {
                                                    topMenu = false
                                                    repo.invalidateFolderSizes(treeUri)
                                                    reloadKey++
                                                },
                                            )
                                        }
                                    }
                                },
                            )
                        }
                        if (embeddedDualPane) {
                            if (highlighted) HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary) else HorizontalDivider()
                        }
                    }
                }
            },
            bottomBar = {
                if (selecting) {
                    var moreOpen by remember { mutableStateOf(false) }
                    val btnMod = if (compactPane) Modifier.size(36.dp) else Modifier
                    val barContent: @Composable () -> Unit = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { handleCopyAction(selectedItems) },
                                enabled = selectedItems.isNotEmpty() && !busy,
                                modifier = btnMod,
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_copy))
                            }
                            IconButton(
                                onClick = { handleCutAction(selectedItems) },
                                enabled = allSelectedWritable && !busy,
                                modifier = btnMod,
                            ) {
                                Icon(
                                    if (directDualPane) Icons.AutoMirrored.Outlined.DriveFileMove else Icons.Outlined.ContentCut,
                                    contentDescription = stringResource(if (directDualPane) R.string.browser_move else R.string.browser_cut),
                                )
                            }
                            IconButton(
                                onClick = { deleteTargets = selectedItems },
                                enabled = allSelectedWritable && !busy,
                                modifier = btnMod,
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.browser_delete))
                            }
                            if (!compactPane) {
                                IconButton(
                                    onClick = {
                                        repo.shareItemsIntent(selectedItems)?.let { intent ->
                                            runCatching { context.startActivity(intent) }
                                        }
                                    },
                                    enabled = allSelectedFiles && !busy,
                                ) {
                                    Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.browser_share))
                                }
                            }
                            Box {
                                IconButton(onClick = { moreOpen = true }, enabled = selectedItems.isNotEmpty() && !busy, modifier = btnMod) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
                                }
                                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                                    if (compactPane && allSelectedFiles) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_share)) },
                                            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                            onClick = {
                                                moreOpen = false
                                                repo.shareItemsIntent(selectedItems)?.let { intent ->
                                                    runCatching { context.startActivity(intent) }
                                                }
                                            },
                                        )
                                    }
                                    if (selectedItems.size == 1) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(if (selectedItems[0].isDirectory) R.string.browser_bookmark_folder else R.string.browser_add_bookmark)) },
                                            leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                                            onClick = {
                                                moreOpen = false
                                                bookmarkSaf(stack + (selectedItems[0].documentId to selectedItems[0].name), !selectedItems[0].isDirectory)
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
                                        enabled = allSelectedWritable,
                                        onClick = {
                                            moreOpen = false
                                            transferTargets = selectedItems to true
                                        },
                                    )
                                    if (selectedItems.size == 1 && selectedItems.first().canWrite) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_rename)) },
                                            leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null) },
                                            onClick = {
                                                moreOpen = false
                                                renameTarget = selectedItems.first()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_properties)) },
                                        leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                        onClick = {
                                            moreOpen = false
                                            propertiesTargets = selectedItems
                                        },
                                    )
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
            val parentId = current?.first
            if (!selecting && activeClip != null && parentId != null && !busy) {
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
                            // App-wide and locked like the file list's copies; leaving can't cut it short.
                            NetworkJobs.scope.launch {
                                busy = true
                                try {
                                    val result = when (val src = activeClip.source) {
                                        is ClipSource.Local -> LocalTransfers.holding(src.paths) { repo.importLocalPaths(treeUri, parentId, src.paths, move) }
                                        is ClipSource.Archive -> {
                                            val task = src.picks.sendTask(context.cacheDir) { paths ->
                                                repo.importLocalPaths(treeUri, parentId, paths, move = true)
                                            }
                                            filesGraph.operations.enqueue(task)
                                            val title = resources.getString(FilesR.string.files_op_extracting, File(src.picks.archive).name)
                                            scope.launch { snackbar.showFastSnackbar(title) }
                                            return@launch
                                        }
                                        is ClipSource.AppStorage -> {
                                            if (move && src.treeUri == treeUri && src.parentDocId == parentId) {
                                                Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_already_here)))
                                            } else {
                                                repo.transferSafItems(src.treeUri, src.items, treeUri, parentId, move)
                                            }
                                        }
                                        is ClipSource.Network -> {
                                            val server = filesGraph.network.findServer(src.serverId)
                                            if (server == null) {
                                                Result.failure(IllegalArgumentException(resources.getString(R.string.browser_msg_server_gone)))
                                            } else {
                                                filesGraph.network.exportToAppStorage(
                                                    server,
                                                    src.items,
                                                    treeUri,
                                                    parentId,
                                                    move,
                                                    repo,
                                                    context.cacheDir,
                                                )
                                            }
                                        }
                                    }
                                    result.fold(
                                        onSuccess = {
                                            clipboard.pasted()
                                            reloadKey++
                                            scope.launch { snackbar.showFastSnackbar(if (move) msgMoved else msgCopied) }
                                        },
                                        onFailure = { err -> scope.launch { snackbar.showFastSnackbar(err.message ?: resources.getString(R.string.browser_paste_failed)) } },
                                    )
                                } finally {
                                    busy = false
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
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            val body = Modifier.weight(1f).fillMaxWidth()
            val metrics = listRowMetrics(effectiveListSize)
            val rowHorizontalPadding = if (compactPane) 6.dp else 12.dp
            val rowIconGap = if (compactPane) 8.dp else 14.dp
            val rowIconSize = if (compactPane) (metrics.iconSize * 0.85f).coerceAtLeast(28.dp) else metrics.iconSize
            val scrollMemory = remember(treeUri) { BrowseMemory.safScroll.getOrPut(treeUri) { HashMap() } }
            val view = SafFolderView(current?.first, stack.size, items, loading || listedFor != current?.first, error, folderCounts, folderSizes)
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    repo.invalidateFolderSizes(treeUri)
                    reloadKey++
                },
                modifier = body,
            ) {
                FolderTransitionHost(view, keyOf = { it.docId }, depthOf = { it.depth }, loadingOf = { it.loading }, modifier = Modifier.fillMaxSize()) { folder ->
                    // Each folder starts where it was left.
                    val saved = scrollMemory[folder.docId.orEmpty()] ?: ScrollPosition()
                    val listState = remember { LazyListState(saved.index, saved.offset) }
                    val gridState = remember { LazyGridState(saved.index, saved.offset) }
                    val usesGrid = effectiveViewMode != ViewMode.LIST
                    DisposableEffect(usesGrid) {
                        val key = folder.docId.orEmpty()
                        onDispose {
                            scrollMemory[key] = if (usesGrid) {
                                ScrollPosition(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
                            } else {
                                ScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                            }
                        }
                    }
                    when {
                        folder.loading -> DelayedLoadingPane(text = stringResource(R.string.browser_loading))
                        // Scrollable, so these can be pulled down too.
                        folder.error != null -> ScrollableCentered {
                            Box(Modifier.heightIn(min = 240.dp)) {
                                EmptyState(
                                    icon = Icons.Outlined.ErrorOutline,
                                    title = stringResource(R.string.browser_error_title),
                                    body = folder.error.orEmpty(),
                                    action = { Button(onClick = { reloadKey++ }) { Text(stringResource(R.string.browser_retry)) } },
                                )
                            }
                        }
                        folder.items.isEmpty() -> Column(Modifier.fillMaxSize()) {
                            if (showParentRow) {
                                ParentFolderRow(
                                    minHeight = metrics.minHeight,
                                    verticalPadding = metrics.verticalPadding,
                                    iconSize = rowIconSize,
                                    horizontalPadding = rowHorizontalPadding,
                                    iconGap = rowIconGap,
                                    onClick = { goUp() },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                )
                            }
                            ScrollableCentered(Modifier.weight(1f).fillMaxWidth()) {
                                Box(Modifier.heightIn(min = 240.dp)) {
                                    EmptyState(
                                        icon = Icons.Outlined.FolderOpen,
                                        title = stringResource(R.string.browser_empty_title),
                                        body = stringResource(R.string.browser_app_storage_empty_hint),
                                    )
                                }
                            }
                        }
                        else -> Box(Modifier.fillMaxSize()) {
                            val titleStyle = when {
                                compactPane -> MaterialTheme.typography.bodyMedium
                                metrics.compactTitle -> MaterialTheme.typography.bodyMedium
                                metrics.largeTitle -> MaterialTheme.typography.titleMedium
                                else -> MaterialTheme.typography.bodyLarge
                            }
                            val openItem: (SafItem) -> Unit = { item ->
                                if (selecting) {
                                    toggleSelect(item.documentId)
                                } else if (item.isDirectory) {
                                    stack = stack + (item.documentId to item.name)
                                } else if (isHtmlFile(item.name) || isEditableTextFile(item.name)) {
                                    FileViewers.openDocumentText(context, item.uri.toUri(), isHtmlFile(item.name))
                                    BookmarkReturn.fileClosed()
                                } else if (item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO || item.kind == FileKind.AUDIO) {
                                    // The folder's media swipes in the viewer via document links.
                                    val kinds = if (item.kind == FileKind.AUDIO) setOf(FileKind.AUDIO) else setOf(FileKind.IMAGE, FileKind.VIDEO)
                                    val folderMedia = items.filter { !it.isDirectory && it.kind in kinds }
                                    MediaViewerLauncher.open(
                                        context,
                                        folderMedia.map { MediaEntry(it.uri, it.name, it.kind, it.size, it.lastModified) },
                                        folderMedia.indexOfFirst { it.documentId == item.documentId }.coerceAtLeast(0),
                                        canDelete = false,
                                    )
                                    BookmarkReturn.fileClosed()
                                } else {
                                    runCatching { context.startActivity(repo.openIntent(item.uri, item.mimeType)) }
                                        .onSuccess { BookmarkReturn.fileClosed() }
                                        .onFailure {
                                            BookmarkReturn.disarm()
                                            scope.launch { snackbar.showFastSnackbar(msgNoApp) }
                                        }
                                }
                            }
                            // A bookmarked file: once its folder has listed, open it as a tap would.
                            LaunchedEffect(current?.first, items, loading) {
                                val (folderId, fileId) = BrowseMemory.safFilesToOpen[treeUri] ?: return@LaunchedEffect
                                if (current?.first != folderId || loading) return@LaunchedEffect
                                BrowseMemory.safFilesToOpen.remove(treeUri)
                                val hit = items.firstOrNull { it.documentId == fileId }
                                BookmarkReturn.arm()
                                if (hit != null) openItem(hit) else BookmarkReturn.disarm()
                            }
                            val ids = remember(folder.items) { folder.items.map { it.documentId } }
                            when (effectiveViewMode) {
                                ViewMode.GRID -> {
                                    val cell = gridCellSize(effectiveGridSize, embeddedDualPane)
                                    val compact = if (embeddedDualPane) effectiveGridSize <= 1 else effectiveGridSize == 0
                                    LazyVerticalGrid(
                                        columns = GridCells.Adaptive(cell),
                                        state = gridState,
                                        modifier = Modifier.fillMaxSize().dragSelect(gridState, 8.dp, ids, selection) { selection = it },
                                        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 88.dp),
                                        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                                    ) {
                                        if (showParentRow) {
                                            item(key = "parent-up") {
                                                ParentFolderGridCell(cellSize = cell, compact = compact, onClick = { goUp() })
                                            }
                                        }
                                        items(folder.items, key = { it.documentId }) { item ->
                                            val isSelected = item.documentId in selection
                                            val subtitle = if (compact) "" else safSubtitle(item, folder.counts[item.documentId], folder.sizes[item.documentId], formats)
                                            FileGridCell(
                                                title = item.name,
                                                subtitle = subtitle,
                                                selected = isSelected,
                                                compact = compact,
                                                onClick = { openItem(item) },
                                                onLongClick = { toggleSelect(item.documentId) },
                                                thumbnail = { SafThumb(item, cell * 0.58f, isSelected, appSettings.showThumbnails) },
                                            )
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
                                        modifier = Modifier.fillMaxSize().dragSelect(gridState, 4.dp, ids, selection) { selection = it },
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
                                                    onClick = { goUp() },
                                                )
                                            }
                                        }
                                        items(folder.items, key = { it.documentId }) { item ->
                                            val isSelected = item.documentId in selection
                                            val subtitle = safSubtitle(item, folder.counts[item.documentId], folder.sizes[item.documentId], formats)
                                            FileRow(
                                                title = item.name,
                                                subtitle = subtitle,
                                                selected = isSelected,
                                                minHeight = metrics.minHeight,
                                                verticalPadding = metrics.verticalPadding,
                                                horizontalPadding = 8.dp,
                                                iconGap = 10.dp,
                                                titleStyle = MaterialTheme.typography.bodyMedium,
                                                onClick = { openItem(item) },
                                                onLongClick = { toggleSelect(item.documentId) },
                                                leading = { SafThumb(item, dualIconSize, isSelected, appSettings.showThumbnails) },
                                                trailing = if (selecting) null else ({
                                                    SafRowMenu(
                                                        item = item,
                                                        directDualPane = directDualPane,
                                                        onViewHtml = { FileViewers.openDocumentText(context, item.uri.toUri(), html = true) },
                                                        onEditText = { FileViewers.openDocumentText(context, item.uri.toUri(), html = false) },
                                                        onOpenWith = {
                                                            runCatching { context.startActivity(repo.openIntent(item.uri, item.mimeType)) }
                                                                .onFailure { scope.launch { snackbar.showFastSnackbar(msgNoApp) } }
                                                        },
                                                        onShare = { runCatching { context.startActivity(repo.shareIntent(item.uri, item.mimeType)) } },
                                                        onCopy = { handleCopyAction(listOf(item)) },
                                                        onCut = { handleCutAction(listOf(item)) },
                                                        onCopyTo = { transferTargets = listOf(item) to false },
                                                        onMoveTo = { transferTargets = listOf(item) to true },
                                                        onProperties = { propertiesTargets = listOf(item) },
                                                        onBookmark = { bookmarkSaf(stack + (item.documentId to item.name), !item.isDirectory) },
                                                        locked = item.documentId in renaming,
                                                        onRename = { renameTarget = item },
                                                        onDelete = { deleteTargets = listOf(item) },
                                                    )
                                                }),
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
                                        modifier = Modifier.fillMaxSize().dragSelect(listState, ids, selection) { selection = it },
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
                                                    onClick = { goUp() },
                                                )
                                            }
                                        }
                                        items(folder.items, key = { it.documentId }) { item ->
                                            val isSelected = item.documentId in selection
                                            val subtitle = safSubtitle(item, folder.counts[item.documentId], folder.sizes[item.documentId], formats)
                                            FileRow(
                                                title = item.name,
                                                subtitle = subtitle,
                                                selected = isSelected,
                                                minHeight = metrics.minHeight,
                                                verticalPadding = metrics.verticalPadding,
                                                horizontalPadding = rowHorizontalPadding,
                                                iconGap = rowIconGap,
                                                titleStyle = titleStyle,
                                                onClick = { openItem(item) },
                                                onLongClick = { toggleSelect(item.documentId) },
                                                leading = { SafThumb(item, rowIconSize, isSelected, appSettings.showThumbnails) },
                                                trailing = if (selecting) null else ({
                                                    SafRowMenu(
                                                        item = item,
                                                        directDualPane = directDualPane,
                                                        onViewHtml = { FileViewers.openDocumentText(context, item.uri.toUri(), html = true) },
                                                        onEditText = { FileViewers.openDocumentText(context, item.uri.toUri(), html = false) },
                                                        onOpenWith = {
                                                            runCatching { context.startActivity(repo.openIntent(item.uri, item.mimeType)) }
                                                                .onFailure { scope.launch { snackbar.showFastSnackbar(msgNoApp) } }
                                                        },
                                                        onShare = { runCatching { context.startActivity(repo.shareIntent(item.uri, item.mimeType)) } },
                                                        onCopy = { handleCopyAction(listOf(item)) },
                                                        onCut = { handleCutAction(listOf(item)) },
                                                        onCopyTo = { transferTargets = listOf(item) to false },
                                                        onMoveTo = { transferTargets = listOf(item) to true },
                                                        onProperties = { propertiesTargets = listOf(item) },
                                                        onBookmark = { bookmarkSaf(stack + (item.documentId to item.name), !item.isDirectory) },
                                                        locked = item.documentId in renaming,
                                                        onRename = { renameTarget = item },
                                                        onDelete = { deleteTargets = listOf(item) },
                                                    )
                                                }),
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

    if (showNewFolder && current != null) {
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_new_folder),
            initial = stringResource(R.string.browser_new_folder_default),
            confirm = stringResource(R.string.browser_create),
            onConfirm = { folderName ->
                showNewFolder = false
                scope.launch {
                    repo.createFolder(treeUri, current.first, folderName).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_folder_failed)) },
                    )
                }
            },
            onDismiss = { showNewFolder = false },
            validate = { if (it.isBlank()) emptyMsg else null },
            label = stringResource(R.string.browser_name_label),
            dismiss = stringResource(R.string.browser_cancel),
            selectExtension = true,
        )
    }

    if (showNewFile && current != null) {
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_new_file),
            initial = stringResource(R.string.browser_new_file_default),
            confirm = stringResource(R.string.browser_create),
            onConfirm = { fileName ->
                showNewFile = false
                scope.launch {
                    busy = true
                    repo.createFile(treeUri, current.first, fileName).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showFastSnackbar(it.message ?: resources.getString(R.string.browser_file_failed)) },
                    )
                    busy = false
                }
            },
            onDismiss = { showNewFile = false },
            validate = { if (it.isBlank()) emptyMsg else null },
            label = stringResource(R.string.browser_name_label),
            dismiss = stringResource(R.string.browser_cancel),
            selectExtension = false,
        )
    }

    renameTarget?.let { target ->
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_rename),
            initial = target.name,
            confirm = stringResource(R.string.browser_rename),
            onConfirm = { newName ->
                renameTarget = null
                renaming = renaming + target.documentId
                scope.launch {
                    busy = true
                    repo.rename(treeUri, target.documentId, newName, parentDocId = current?.first, item = target).fold(
                        onSuccess = {
                            selection = emptySet()
                            reloadKey++
                        },
                        onFailure = { err -> scope.launch { snackbar.showFastSnackbar(err.message ?: resources.getString(R.string.browser_rename_failed)) } },
                    )
                    renaming = renaming - target.documentId
                    busy = false
                }
            },
            onDismiss = { renameTarget = null },
            validate = { if (it.isBlank()) emptyMsg else null },
            label = stringResource(R.string.browser_name_label),
            dismiss = stringResource(R.string.browser_cancel),
            selectExtension = target.isDirectory,
        )
    }


    if (deleteTargets.isNotEmpty()) {
        val targets = deleteTargets
        val title = if (targets.size == 1) {
            stringResource(R.string.browser_app_storage_delete_title, targets.first().name)
        } else {
            pluralStringResource(R.plurals.browser_app_storage_delete_multi_title, targets.size, targets.size)
        }
        val body = if (targets.size == 1) {
            stringResource(R.string.browser_app_storage_delete_body)
        } else {
            stringResource(R.string.browser_app_storage_delete_multi_body)
        }
        ConfirmDialog(
            title = title,
            text = body,
            confirm = stringResource(R.string.browser_delete_confirm),
            destructive = true,
            onConfirm = {
                deleteTargets = emptyList()
                scope.launch {
                    busy = true
                    repo.deleteItems(treeUri, targets).fold(
                        onSuccess = { count ->
                            selection = emptySet()
                            reloadKey++
                            snackbar.showFastSnackbar(context.resources.getQuantityString(R.plurals.browser_msg_deleted, count, count))
                        },
                        onFailure = { err ->
                            selection = emptySet()
                            reloadKey++
                            snackbar.showFastSnackbar(err.message ?: resources.getString(R.string.browser_delete_failed))
                        },
                    )
                    busy = false
                }
            },
            onDismiss = { deleteTargets = emptyList() },
            dismiss = stringResource(R.string.browser_cancel),
        )
    }

    transferTargets?.let { (targets, move) ->
        val blocked = targets.filter { it.isDirectory }.map { "$treeUri::${it.documentId}" }.toSet()
        FolderPickerDialog(
            title = stringResource(if (move) R.string.browser_move_to else R.string.browser_copy_to),
            startPath = StorageAccess.internalRoot,
            confirmLabel = stringResource(if (move) R.string.browser_move_here else R.string.browser_copy_here),
            onPick = {},
            onPickDestination = { dest ->
                transferTargets = null
                performTransfer(targets, dest, move) {}
            },
            onDismiss = { transferTargets = null },
            disallowed = blocked,
            showHidden = showHidden,
        )
    }

    pendingMoveTargets?.let { targets ->
        val dest = other
        if (dest != null) {
            DualPaneMoveConfirmDialog(
                count = targets.size,
                destinationLabel = dest.label,
                onConfirm = { dontAskAgain ->
                    if (dontAskAgain) onSkipMoveConfirmChange(true)
                    pendingMoveTargets = null
                    performTransfer(targets, dest.destination, true, dest.refresh)
                },
                onDismiss = { pendingMoveTargets = null },
            )
        } else {
            pendingMoveTargets = null
        }
    }

    if (propertiesTargets.size == 1) {
        val location = stack.joinToString("/") { it.second }
        AppStoragePropertiesDialog(
            treeUri = treeUri,
            item = propertiesTargets.first(),
            location = location,
            onDismiss = { propertiesTargets = emptyList() },
        )
    } else if (propertiesTargets.size > 1) {
        val location = stack.joinToString("/") { it.second }
        AppStorageMultiPropertiesDialog(
            treeUri = treeUri,
            items = propertiesTargets,
            location = location,
            onDismiss = { propertiesTargets = emptyList() },
        )
    }
}

// Properties for an App Storage item with live folder size.
@Composable
private fun AppStoragePropertiesDialog(
    treeUri: String,
    item: SafItem,
    location: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val repo = remember(context) { FilesGraph.get(context).appStorage }
    val formats = rememberFormats()
    var stats by remember(item.documentId) { mutableStateOf<FolderStats?>(null) }

    LaunchedEffect(treeUri, item.documentId) {
        if (item.isDirectory) {
            stats = repo.folderStats(treeUri, item.documentId)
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
                    !item.isDirectory && item.size >= 0L -> formats.size(item.size)
                    !item.isDirectory -> "—"
                    currentStats == null -> stringResource(R.string.browser_props_counting)
                    else -> formats.size(currentStats.bytes)
                }
                SafPropRow(stringResource(R.string.browser_props_size), sizeText)
                if (item.isDirectory) {
                    stats?.let { st ->
                        val filesCount = st.files.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val foldersCount = st.folders.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val filesText = pluralStringResource(R.plurals.browser_props_files, filesCount, filesCount)
                        val foldersText = pluralStringResource(R.plurals.browser_props_folders, foldersCount, foldersCount)
                        SafPropRow(
                            stringResource(R.string.browser_props_contains),
                            stringResource(R.string.browser_props_contains_value, filesText, foldersText),
                        )
                    }
                }
                SafPropRow(stringResource(R.string.browser_props_location), location) {
                    IconButton(onClick = { copyPath("$location/${item.name}") }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_path))
                    }
                }
                val realPath = remember(treeUri, item.documentId) {
                    SafRealPath.of(runCatching { Uri.parse(treeUri).authority }.getOrNull(), item.documentId)
                }
                if (realPath != null) {
                    SafPropRow(stringResource(R.string.browser_props_real_location), realPath) {
                        IconButton(onClick = { copyPath(realPath) }) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_real_path))
                        }
                    }
                }
                SafPropRow(
                    stringResource(R.string.browser_props_type),
                    when {
                        item.isDirectory -> stringResource(R.string.browser_props_folder)
                        else -> Archives.formatOf(item.name) ?: item.mimeType
                    },
                )
                if (item.lastModified > 0L) {
                    SafPropRow(stringResource(R.string.browser_props_modified), formats.dateTime(item.lastModified))
                }
                SafPropRow(
                    stringResource(R.string.browser_props_access),
                    stringResource(if (item.canWrite) R.string.browser_props_read_write else R.string.browser_props_read_only),
                )
                SafPropRow(
                    stringResource(R.string.browser_props_hidden),
                    stringResource(if (item.name.startsWith(".")) R.string.browser_yes else R.string.browser_no),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_close))
            }
        },
    )
}

@Composable
private fun AppStorageMultiPropertiesDialog(
    treeUri: String,
    items: List<SafItem>,
    location: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val repo = remember(context) { FilesGraph.get(context).appStorage }
    val formats = rememberFormats()
    var totalStats by remember(items) { mutableStateOf<FolderStats?>(null) }

    LaunchedEffect(treeUri, items) {
        var files = 0L
        var folders = 0L
        var bytes = 0L
        for (item in items) {
            if (item.isDirectory) {
                folders++
                val st = repo.folderStats(treeUri, item.documentId)
                files += st.files
                folders += st.folders
                bytes += st.bytes
            } else {
                files++
                if (item.size > 0L) bytes += item.size
            }
        }
        totalStats = FolderStats(files = files, folders = folders, bytes = bytes, done = true)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(pluralStringResource(R.plurals.browser_props_count, items.size, items.size))
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider()
                val stats = totalStats
                val sizeText = when {
                    stats == null -> stringResource(R.string.browser_props_counting)
                    stats.bytes > 1024L ->
                        "${formats.size(stats.bytes)} (${resources.getString(R.string.browser_props_exact_bytes, java.text.NumberFormat.getIntegerInstance().format(stats.bytes))})"
                    else -> formats.size(stats.bytes)
                }
                SafPropRow(stringResource(R.string.browser_props_size), sizeText)
                stats?.let { st ->
                    val filesCount = st.files.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val foldersCount = st.folders.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val filesText = pluralStringResource(R.plurals.browser_props_files, filesCount, filesCount)
                    val foldersText = pluralStringResource(R.plurals.browser_props_folders, foldersCount, foldersCount)
                    SafPropRow(
                        stringResource(R.string.browser_props_contains),
                        stringResource(R.string.browser_props_contains_value, filesText, foldersText),
                    )
                }
                SafPropRow(stringResource(R.string.browser_props_location), location)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_close))
            }
        },
    )
}

@Composable
private fun safSubtitle(
    item: SafItem,
    childCount: Int?,
    folderBytes: Long?,
    formats: io.github.xnick417x.hatch.ui.components.Formats,
): String = if (item.isDirectory) {
    val countText = childCount?.let { pluralStringResource(R.plurals.browser_folder_items, it, it) }
    val sizeText = folderBytes?.let { formats.shortSize(it) }
    listOfNotNull(
        countText,
        sizeText,
        if (item.lastModified > 0) formats.date(item.lastModified) else null,
    ).joinToString(", ")
} else {
    listOfNotNull(
        if (item.size >= 0L) formats.shortSize(item.size) else null,
        if (item.lastModified > 0) formats.date(item.lastModified) else null,
    ).joinToString(", ")
}

@Composable
private fun SafRowMenu(
    item: SafItem,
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
    onBookmark: (() -> Unit)? = null,
    locked: Boolean,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_item_options, item.name))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (!item.isDirectory) {
                if (isHtmlFile(item.name)) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_view_html)) },
                        leadingIcon = { Icon(Icons.Outlined.Preview, contentDescription = null) },
                        onClick = {
                            menu = false
                            onViewHtml()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_edit_text)) },
                    leadingIcon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
                    onClick = {
                        menu = false
                        onEditText()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_open_with)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                    onClick = {
                        menu = false
                        onOpenWith()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_share)) },
                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    onClick = {
                        menu = false
                        onShare()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_copy)) },
                enabled = !locked,
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                onClick = {
                    menu = false
                    onCopy()
                },
            )
            if (item.canWrite) {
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
                        menu = false
                        onCut()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_copy_to)) },
                enabled = !locked,
                leadingIcon = { Icon(Icons.Outlined.FileCopy, contentDescription = null) },
                onClick = {
                    menu = false
                    onCopyTo()
                },
            )
            if (item.canWrite) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_move_to)) },
                    enabled = !locked,
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null) },
                    onClick = {
                        menu = false
                        onMoveTo()
                    },
                )
            }
            if (onBookmark != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (item.isDirectory) R.string.browser_bookmark_folder else R.string.browser_add_bookmark)) },
                    leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                    onClick = {
                        menu = false
                        onBookmark()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_properties)) },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = {
                    menu = false
                    onProperties()
                },
            )
            if (item.canWrite) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_rename)) },
                    enabled = !locked,
                    leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null) },
                    onClick = {
                        menu = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_delete)) },
                    enabled = !locked,
                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                    onClick = {
                        menu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun SafPropRow(label: String, value: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        trailing?.invoke()
    }
}

// One folder's body, kept so a leaving folder shows its own items.
private data class SafFolderView(
    val docId: String?,
    val depth: Int,
    val items: List<SafItem>,
    val loading: Boolean,
    val error: String?,
    val counts: Map<String, Int>,
    val sizes: Map<String, Long>,
)

// A shrunk photo or video frame, else the type icon.
@Composable
private fun SafThumb(item: SafItem, size: androidx.compose.ui.unit.Dp, selected: Boolean, enabled: Boolean) {
    if (!selected && item.kind == FileKind.APK && item.size in 1..MAX_SAF_APK_ICON_BYTES) {
        val context = LocalContext.current
        // App icons show even with thumbnails off, like phone folders.
        val icon by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.uri, item.size, item.lastModified) {
            value = apkIconViaCopy(context, item.name, "saf|${item.uri}|${item.size}|${item.lastModified}") { out ->
                context.contentResolver.openInputStream(item.uri.toUri())?.use { input -> out.outputStream().use { input.copyTo(it) } }
            }
        }
        val loaded = icon
        if (loaded != null) {
            androidx.compose.foundation.Image(loaded, contentDescription = null, modifier = Modifier.size(size * 0.8f))
            return
        }
        FileIcon(item.kind, size = size)
        return
    }
    val hasPreview = item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO || item.kind == FileKind.AUDIO
    if (selected || !enabled || item.isDirectory || !hasPreview) {
        FileIcon(item.kind, size = size, selected = selected)
        return
    }
    QuickThumbnail(remember(item.uri) { item.uri.toUri() }, item.kind, size = size)
}

private const val MAX_SAF_APK_ICON_BYTES = 300L * 1024 * 1024

// App Storage folders seen this session, so Back to a parent shows at once.
internal object SafListings {
    private const val MAX = 40
    private val listings = object : LinkedHashMap<String, List<SafItem>>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SafItem>>) = size > MAX
    }

    fun key(tree: String, docId: String, hidden: Boolean) = "$tree|$hidden|$docId"

    @Synchronized
    fun get(key: String): List<SafItem>? = listings[key]

    @Synchronized
    fun put(key: String, items: List<SafItem>) {
        listings[key] = items
    }
}

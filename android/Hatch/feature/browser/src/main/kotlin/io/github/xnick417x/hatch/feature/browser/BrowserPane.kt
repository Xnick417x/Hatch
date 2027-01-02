package io.github.xnick417x.hatch.feature.browser

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.DelayedLoadingPane
import io.github.xnick417x.hatch.ui.components.HatchSnackbarHost
import io.github.xnick417x.hatch.ui.components.SnackbarChoice
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import io.github.xnick417x.hatch.ui.components.showTwoActionSnackbar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Wires a [BrowserViewModel] to the stateless pane and routes its events.
@Composable
internal fun BrowserPane(
    vm: BrowserViewModel,
    snackbar: SnackbarHostState,
    active: Boolean,
    other: PaneDestination?,
    sidePanelAllowed: Boolean,
    shortHeight: Boolean,
    expanded: Boolean,
    insets: WindowInsets,
    onFocus: () -> Unit,
    onOpenArchive: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onExitRoot: (() -> Unit)?,
    onHome: () -> Unit,
    modifier: Modifier = Modifier,
    directDualPane: Boolean = false,
    skipMoveConfirm: Boolean = false,
    onSkipMoveConfirmChange: (Boolean) -> Unit = {},
    onSwitchLocation: (() -> Unit)? = null,
    showSnackbarHost: Boolean = true,
    viewConfig: PaneViewConfig? = null,
    onViewConfigChange: ((PaneViewConfig) -> Unit)? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val effectiveView = viewConfig?.withoutDualList()
    val displayState = remember(state, effectiveView) {
        if (effectiveView == null) {
            state
        } else {
            state.copy(
                settings = state.settings.copy(
                    viewMode = effectiveView.viewMode,
                    listSize = effectiveView.listSize,
                    gridSize = effectiveView.gridSize,
                ),
            )
        }
    }
    val properties by vm.properties.state.collectAsStateWithLifecycle()
    val res = LocalContext.current.resources
    val openArchive by rememberUpdatedState(onOpenArchive)
    val openSettings by rememberUpdatedState(onOpenSettings)
    val goHome by rememberUpdatedState(onHome)
    val openSearch by rememberUpdatedState(onOpenSearch)
    val focusPane by rememberUpdatedState(onFocus)
    val otherPane by rememberUpdatedState(other)
    val current by rememberUpdatedState(displayState)
    val directMode by rememberUpdatedState(directDualPane)
    val skipMove by rememberUpdatedState(skipMoveConfirm)
    val onSkipMoveChange by rememberUpdatedState(onSkipMoveConfirmChange)
    val currentView by rememberUpdatedState(effectiveView)
    val onViewChange by rememberUpdatedState(onViewConfigChange)
    val editorTarget = remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val mediaTarget = remember { mutableStateOf<Pair<List<MediaEntry>, Int>?>(null) }
    val xapkTarget = remember { mutableStateOf<String?>(null) }
    val packXapkTarget = remember { mutableStateOf<Pair<List<String>, List<String>>?>(null) }
    val pendingMove = remember { mutableStateOf<List<String>?>(null) }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(vm, snackbar) {
        vm.effects.collect { effect ->
            when (effect) {
                is BrowserEffect.OpenArchive -> openArchive(effect.path)
                is BrowserEffect.OpenEditor -> editorTarget.value = effect.path to effect.htmlPreview
                is BrowserEffect.OpenMedia -> mediaTarget.value = effect.items to effect.index
                is BrowserEffect.OpenXapk -> xapkTarget.value = effect.path
                is BrowserEffect.OpenPackXapk -> packXapkTarget.value = effect.apkPaths to effect.obbPaths
                is BrowserEffect.Show -> launch {
                    val text = messageText(res, effect.message)
                    if (text.action != null && text.secondary != null) {
                        when (snackbar.showTwoActionSnackbar(text.text, text.action, text.secondary)) {
                            SnackbarChoice.PRIMARY -> vm.onMessageAction(effect.message)
                            SnackbarChoice.SECONDARY -> vm.onMessageSecondaryAction(effect.message)
                            SnackbarChoice.DISMISSED -> Unit
                        }
                        return@launch
                    }
                    val result = snackbar.showFastSnackbar(
                        message = text.text,
                        actionLabel = text.action,
                        withDismissAction = text.action != null,
                    )
                    if (result == SnackbarResult.ActionPerformed) vm.onMessageAction(effect.message)
                }
            }
        }
    }

    // The first resume is the screen opening, which already lists the folder.
    val resumed = remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (resumed.value) vm.refresh(silent = true)
        resumed.value = true
    }

    BackHandler(enabled = active && (state.selecting || state.canGoBackUp || state.dialog is BrowserDialog.Properties || onExitRoot != null)) {
        if (!vm.back()) onExitRoot?.invoke()
    }

    val compressFallback = stringResource(R.string.browser_compress_fallback)
    val newFolderName = stringResource(R.string.browser_new_folder_default)
    val newFileName = stringResource(R.string.browser_new_file_default)
    // One lambda reading the latest state, so rows don't recompose.
    val onEvent: (PaneEvent) -> Unit = remember(vm, compressFallback, newFolderName, newFileName) {
        { event ->
            when (event) {
                is PaneEvent.Open -> vm.open(event.item)
                is PaneEvent.LongPress -> vm.longPress(event.path)
                is PaneEvent.Select -> vm.select(event.paths)
                is PaneEvent.Navigate -> vm.navigate(event.path)
                PaneEvent.GoUp -> vm.goUp()
                PaneEvent.GoHome -> goHome()
                PaneEvent.GoToStorage -> vm.navigate(StorageAccess.internalRoot)
                PaneEvent.Refresh -> vm.refresh()
                PaneEvent.Retry -> vm.retry()
                PaneEvent.Search -> openSearch(current.path)
                PaneEvent.Settings -> openSettings()
                is PaneEvent.SetViewMode -> {
                    val v = currentView
                    val cb = onViewChange
                    if (v != null && cb != null) {
                        cb(v.copy(viewMode = event.mode).withoutDualList())
                    } else {
                        vm.setViewMode(event.mode)
                    }
                }
                is PaneEvent.SetListSize -> {
                    val v = currentView
                    val cb = onViewChange
                    if (v != null && cb != null) cb(v.copy(listSize = event.size)) else vm.setListSize(event.size)
                }
                is PaneEvent.SetGridSize -> {
                    val v = currentView
                    val cb = onViewChange
                    if (v != null && cb != null) cb(v.copy(gridSize = event.size)) else vm.setGridSize(event.size)
                }
                is PaneEvent.SetSort -> vm.setSort(event.order)
                is PaneEvent.SetShowHidden -> vm.setShowHidden(event.show)
                PaneEvent.SelectAll -> vm.selectAll()
                PaneEvent.InvertSelection -> vm.invertSelection()
                PaneEvent.ClearSelection -> vm.clearSelection()
                is PaneEvent.Act -> act(
                    vm = vm,
                    action = event.action,
                    paths = event.paths,
                    other = otherPane,
                    directDualPane = directMode,
                    skipMoveConfirm = skipMove,
                    onRequestMoveConfirm = { pendingMove.value = it },
                    compressFallback = compressFallback,
                )
                PaneEvent.Paste -> vm.paste()
                PaneEvent.ClearClipboard -> vm.clearClipboard()
                is PaneEvent.New -> vm.requestNew(event.folder, if (event.folder) newFolderName else newFileName)
                PaneEvent.BookmarkFolder -> vm.bookmark(current.path)
                PaneEvent.FolderProperties -> vm.showProperties(listOf(current.path))
                is PaneEvent.CancelOperation -> vm.cancelOperation(event.id)
                PaneEvent.Revealed -> vm.revealed()
                PaneEvent.Focus -> focusPane()
                PaneEvent.DismissDialog -> vm.dismissDialog()
                is PaneEvent.ConfirmDelete -> vm.confirmDelete(event.permanent)
                is PaneEvent.Create -> vm.create(event.name, event.folder)
                is PaneEvent.Rename -> vm.rename(event.item, event.name, event.overwrite)
                is PaneEvent.EditRename -> vm.editRename(event.item, event.name)
                is PaneEvent.ResumeZip -> vm.resumeZip(event.zipPath, event.how)
                is PaneEvent.Compress -> vm.compress(
                    event.sources,
                    event.name,
                    event.format,
                    event.level,
                    event.password,
                    event.encryption,
                    event.deleteSource,
                    event.separateArchives,
                    event.overwrite,
                    event.splitBytes,
                    event.removeSources,
                    event.solid,
                )
                is PaneEvent.RenameCompress -> vm.renameCompress(event.dialog)
                is PaneEvent.RememberCompress -> vm.rememberCompressChoices(event.after, event.during, event.separate)
                is PaneEvent.ExtractTo -> vm.extractTo(event.archives, event.destination)
                is PaneEvent.Transfer -> vm.transfer(event.paths, event.destination, event.move)
                is PaneEvent.TransferToAppStorage -> vm.transferToAppStorage(event.paths, event.treeUri, event.documentId, event.move)
                is PaneEvent.TransferToNetwork -> vm.transferToNetwork(event.paths, event.serverId, event.path, event.move)
                PaneEvent.Hash -> vm.properties.hash()
            }
        }
    }
    val checks = remember(vm) { NameChecks(vm::newNameProblem, vm::renameProblem, vm::compressNameProblem) }

    BrowserPaneContent(
        state = displayState,
        properties = properties,
        scrollFor = vm::scrollFor,
        saveScroll = vm::saveScroll,
        snackbar = snackbar,
        active = active,
        dualPane = other != null,
        directDualPane = directDualPane,
        sidePanelAllowed = sidePanelAllowed,
        shortHeight = shortHeight,
        expanded = expanded,
        insets = insets,
        checks = checks,
        onEvent = onEvent,
        onSwitchLocation = onSwitchLocation,
        showSnackbarHost = showSnackbarHost,
        modifier = modifier,
    )

    pendingMove.value?.let { movePaths ->
        val dest = otherPane
        if (dest != null) {
            DualPaneMoveConfirmDialog(
                count = movePaths.size,
                destinationLabel = dest.label,
                onConfirm = { dontAskAgain ->
                    if (dontAskAgain) onSkipMoveChange(true)
                    pendingMove.value = null
                    transferToOther(vm, movePaths, dest, move = true)
                },
                onDismiss = { pendingMove.value = null },
            )
        } else {
            pendingMove.value = null
        }
    }

    // Text opens in Hatch's text screen, which picks the viewer.
    editorTarget.value?.let { (editorPath, htmlMode) ->
        val textContext = LocalContext.current
        LaunchedEffect(editorPath, htmlMode) {
            TextViewerLauncher.open(textContext, editorPath, htmlMode)
            editorTarget.value = null
            BookmarkReturn.fileClosed()
        }
    }

    // Media opens in Hatch's own viewer screen.
    mediaTarget.value?.let { (mediaItems, startIndex) ->
        val viewerContext = LocalContext.current
        LaunchedEffect(mediaItems, startIndex) {
            MediaViewerLauncher.open(viewerContext, mediaItems, startIndex, canDelete = state.writable)
            mediaTarget.value = null
            // From a Home bookmark: Home sits behind the viewer.
            BookmarkReturn.fileClosed()
        }
    }

    xapkTarget.value?.let { bundlePath ->
        XapkInspectorDialog(
            path = bundlePath,
            onOpenAsArchive = { p -> vm.openArchive(p) },
            onExtracted = { msg ->
                xapkTarget.value = null
                BookmarkReturn.fileClosed()
                vm.refresh(silent = true)
                uiScope.launch { snackbar.showFastSnackbar(msg) }
            },
            onDismiss = {
                xapkTarget.value = null
                BookmarkReturn.fileClosed()
            },
        )
    }

    packXapkTarget.value?.let { (apks, obbs) ->
        PackXapkDialog(
            apkPaths = apks,
            obbPaths = obbs,
            destinationDir = state.path,
            onPacked = { _, msg ->
                packXapkTarget.value = null
                vm.refresh(silent = true)
                uiScope.launch { snackbar.showFastSnackbar(msg) }
            },
            onDismiss = { packXapkTarget.value = null },
        )
    }
}

private fun transferToOther(vm: BrowserViewModel, paths: List<String>, other: PaneDestination, move: Boolean) {
    when (val dest = other.destination) {
        is StorageDestination.Local -> vm.transfer(paths, dest.path, move = move, writable = other.writable)
        is StorageDestination.AppStorage -> vm.transferToAppStorage(paths, dest.treeUri, dest.documentId, move = move, onDone = other.refresh)
        is StorageDestination.Network -> vm.transferToNetwork(paths, dest.serverId, dest.path, move = move, onDone = other.refresh)
    }
}

private fun act(
    vm: BrowserViewModel,
    action: ItemAction,
    paths: List<String>,
    other: PaneDestination?,
    directDualPane: Boolean,
    skipMoveConfirm: Boolean,
    onRequestMoveConfirm: (List<String>) -> Unit,
    compressFallback: String,
) {
    val single = paths.singleOrNull()
    val otherLocalPath = (other?.destination as? StorageDestination.Local)?.path
    when (action) {
        ItemAction.INSPECT_XAPK -> single?.let(vm::openXapk)
        ItemAction.OPEN_ARCHIVE, ItemAction.OPEN_AS_ARCHIVE -> single?.let(vm::openArchive)
        ItemAction.EXTRACT_HERE -> vm.extractHere(paths)
        ItemAction.EXTRACT_TO_FOLDER -> vm.extractToFolder(paths)
        ItemAction.EXTRACT_TO -> vm.requestExtractTo(paths, start = otherLocalPath)
        ItemAction.VIEW_HTML -> single?.let { vm.openEditor(it, htmlPreview = true) }
        ItemAction.EDIT_TEXT -> single?.let { vm.openEditor(it, htmlPreview = false) }
        ItemAction.OPEN_WITH -> single?.let(vm::openWith)
        ItemAction.COPY -> if (directDualPane && other != null) {
            transferToOther(vm, paths, other, move = false)
        } else {
            vm.copyToClipboard(paths)
        }
        ItemAction.CUT -> if (directDualPane && other != null) {
            if (skipMoveConfirm) {
                transferToOther(vm, paths, other, move = true)
            } else {
                onRequestMoveConfirm(paths)
            }
        } else {
            vm.cutToClipboard(paths)
        }
        ItemAction.DELETE -> vm.requestDelete(paths)
        ItemAction.SHARE -> vm.share(paths)
        ItemAction.RENAME -> single?.let(vm::requestRename)
        ItemAction.COPY_TO -> vm.requestTransfer(paths, move = false, start = otherLocalPath)
        ItemAction.MOVE_TO -> vm.requestTransfer(paths, move = true, start = otherLocalPath)
        ItemAction.COPY_TO_OTHER_PANE -> other?.let { transferToOther(vm, paths, it, move = false) }
        ItemAction.MOVE_TO_OTHER_PANE -> other?.let { transferToOther(vm, paths, it, move = true) }
        ItemAction.OPEN_IN_OTHER_PANE -> if (single != null && other?.openLocal != null) {
            vm.clearSelection()
            other.openLocal.invoke(single)
        }
        ItemAction.COMPRESS -> vm.requestCompress(paths, compressFallback)
        ItemAction.PACK_XAPK -> vm.requestPackXapk(paths)
        ItemAction.BOOKMARK -> single?.let(vm::bookmark)
        ItemAction.PROPERTIES -> vm.showProperties(paths)
    }
}

// Keyboard shortcuts for tablets and desktop mode; true when the key was used.
private fun handleKey(e: KeyEvent, state: BrowserUiState, onEvent: (PaneEvent) -> Unit): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val selected = state.selection.toList()
    val one = state.selectedItems.singleOrNull()
    // Cut, Delete and Rename do nothing in a read-only folder.
    return when {
        e.isCtrlPressed && e.key == Key.A -> onEvent(PaneEvent.SelectAll).let { true }
        e.isCtrlPressed && e.key == Key.C && selected.isNotEmpty() -> onEvent(PaneEvent.Act(ItemAction.COPY, selected)).let { true }
        e.isCtrlPressed && e.key == Key.X && selected.isNotEmpty() && state.writable -> onEvent(PaneEvent.Act(ItemAction.CUT, selected)).let { true }
        e.isCtrlPressed && e.key == Key.V && state.clip != null -> onEvent(PaneEvent.Paste).let { true }
        e.key == Key.Delete && selected.isNotEmpty() && state.writable -> onEvent(PaneEvent.Act(ItemAction.DELETE, selected)).let { true }
        e.key == Key.F2 && one != null && state.writable -> onEvent(PaneEvent.Act(ItemAction.RENAME, listOf(one.path))).let { true }
        (e.key == Key.Backspace || (e.isAltPressed && e.key == Key.DirectionLeft)) && state.canGoUp -> onEvent(PaneEvent.GoUp).let { true }
        // Only with one item picked; else Enter opens the focused row.
        (e.key == Key.Enter || e.key == Key.NumPadEnter) && one != null -> {
            onEvent(PaneEvent.ClearSelection)
            onEvent(PaneEvent.Open(one))
            true
        }
        e.key == Key.Escape && state.selecting -> onEvent(PaneEvent.ClearSelection).let { true }
        else -> false
    }
}

@Composable
internal fun BrowserPaneContent(
    state: BrowserUiState,
    properties: PropertiesState?,
    scrollFor: (String) -> ScrollPosition,
    saveScroll: (String, ScrollPosition) -> Unit,
    snackbar: SnackbarHostState,
    active: Boolean,
    dualPane: Boolean,
    sidePanelAllowed: Boolean,
    shortHeight: Boolean,
    expanded: Boolean,
    insets: WindowInsets,
    checks: NameChecks,
    onEvent: (PaneEvent) -> Unit,
    modifier: Modifier = Modifier,
    directDualPane: Boolean = false,
    onSwitchLocation: (() -> Unit)? = null,
    showSnackbarHost: Boolean = true,
) {
    // Keeps the last folder up briefly so changes skip the spinner.
    var shown by remember { mutableStateOf(state) }
    val holdUntil = remember(state.path) { SystemClock.uptimeMillis() + LOADING_HOLD_MS }
    LaunchedEffect(state, holdUntil) {
        val leaving = state.path != shown.path && shown.content != FolderContent.Loading
        if (leaving && state.content == FolderContent.Loading) delay(holdUntil - SystemClock.uptimeMillis())
        shown = state
    }

    // Keyboard shortcuts need focus, which touch never gives.
    val focus = remember { FocusRequester() }
    LaunchedEffect(active) { if (active) runCatching { focus.requestFocus() } }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val compactPane = dualPane && maxWidth < 340.dp
        val panel = sidePanelAllowed && maxWidth >= 840.dp && state.dialog is BrowserDialog.Properties && properties != null
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { handleKey(it, state, onEvent) }
                .onFocusChanged { if (it.hasFocus) onEvent(PaneEvent.Focus) }
                .pointerInput(Unit) {
                    // A touch makes this the active pane without stealing it.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        onEvent(PaneEvent.Focus)
                        runCatching { focus.requestFocus() }
                    }
                }
                .focusRequester(focus)
                .focusable(),
            contentWindowInsets = insets,
            topBar = {
                PaneTopBar(
                    state = state,
                    wide = wide,
                    shortHeight = shortHeight,
                    expanded = expanded && wide,
                    dualPane = dualPane,
                    highlighted = dualPane && active,
                    insets = insets,
                    onEvent = onEvent,
                    compactPane = compactPane,
                    directDualPane = directDualPane,
                    onSwitchLocation = onSwitchLocation,
                )
            },
            bottomBar = { PaneBottom(state, wide, dualPane, insets, onEvent, directDualPane = directDualPane, compactPane = compactPane) },
            floatingActionButton = { PaneFab(state, onEvent, compactPane = compactPane) },
            snackbarHost = { if (showSnackbarHost && active) HatchSnackbarHost(snackbar) },
        ) { padding ->
            Row(Modifier.padding(padding).fillMaxSize()) {
                PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = { onEvent(PaneEvent.Refresh) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    AnimatedContent(
                        targetState = shown,
                        contentKey = { it.path },
                        transitionSpec = { folderTransition(folderDirection(initialState.path, targetState.path)) },
                        label = "folder",
                    ) { folder ->
                        FolderBody(
                            folder = folder,
                            scrollFor = scrollFor,
                            saveScroll = saveScroll,
                            dualPane = dualPane,
                            directDualPane = directDualPane,
                            compactPane = compactPane,
                            onEvent = onEvent,
                        )
                    }
                }
                if (panel) {
                    VerticalDivider()
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.width(360.dp).fillMaxHeight()) {
                        PropertiesContent(
                            properties,
                            onHash = { onEvent(PaneEvent.Hash) },
                            onClose = { onEvent(PaneEvent.DismissDialog) },
                            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                        )
                    }
                }
            }
        }
        PaneDialogs(state, properties, propertiesInPanel = panel, checks = checks, onEvent = onEvent)
    }
}


// One folder's listing; a leaving folder keeps its own state.
@Composable
private fun FolderBody(
    folder: BrowserUiState,
    scrollFor: (String) -> ScrollPosition,
    saveScroll: (String, ScrollPosition) -> Unit,
    dualPane: Boolean,
    directDualPane: Boolean,
    compactPane: Boolean,
    onEvent: (PaneEvent) -> Unit,
) {
    val showParentRow = directDualPane && folder.canGoUp
    // Each folder's own scroll state, seeded from where it was left.
    val listState = remember { scrollFor(folder.path).let { LazyListState(it.index, it.offset) } }
    val gridState = remember { scrollFor(folder.path).let { LazyGridState(it.index, it.offset) } }
    val usesGrid = folder.settings.viewMode != ViewMode.LIST
    DisposableEffect(usesGrid) {
        val p = folder.path
        onDispose {
            val position = if (usesGrid) {
                ScrollPosition(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
            } else {
                ScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            }
            saveScroll(p, position)
        }
    }
    LaunchedEffect(folder.reveal, folder.items) {
        val target = folder.reveal ?: return@LaunchedEffect
        val index = folder.items.indexOfFirst { it.path == target }
        if (index < 0) return@LaunchedEffect
        val at = index + headerCount(folder, showParentRow)
        if (usesGrid) gridState.animateScrollToItem(at) else listState.animateScrollToItem(at)
        onEvent(PaneEvent.Revealed)
    }
    Crossfade(targetState = folder.content == FolderContent.Loading, animationSpec = tween(150), label = "loading") { loading ->
        if (loading) {
            DelayedLoadingPane(text = stringResource(R.string.browser_loading))
            return@Crossfade
        }
        when (val content = folder.content) {
            FolderContent.Loading -> Unit
            is FolderContent.Failed -> FailedFolder(content, folder.canGoUp, suggestShizuku = isOtherAppsData(folder.path) && !folder.shizukuOn, onEvent)
            FolderContent.Ready -> if (folder.items.isEmpty()) {
                EmptyFolder(
                    state = folder,
                    showParentRow = showParentRow,
                    compactPane = compactPane,
                    onGoUp = { onEvent(PaneEvent.GoUp) },
                )
            } else {
                FolderListing(
                    state = folder,
                    listState = listState,
                    gridState = gridState,
                    dualPane = dualPane,
                    onEvent = onEvent,
                    showParentRow = showParentRow,
                    compactPane = compactPane,
                    directDualPane = directDualPane,
                )
            }
        }
    }
}

// 1 into a subfolder, -1 up to an ancestor, 0 for a jump elsewhere.
private fun folderDirection(from: String, to: String): Int = when {
    to.startsWith(from.trimEnd('/') + "/") -> 1
    from.startsWith(to.trimEnd('/') + "/") -> -1
    else -> 0
}

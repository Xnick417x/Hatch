package io.github.xnick417x.hatch.feature.archive

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.ArchiveState
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.engine.ZipChanges
import io.github.xnick417x.hatch.files.ArchivePicks
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.ClipSource
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FileOperationService
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.R as FilesR
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.EditorSource
import io.github.xnick417x.hatch.ui.components.FileEditorDialog
import io.github.xnick417x.hatch.ui.components.FolderPickerDialog
import io.github.xnick417x.hatch.ui.components.NameDialog
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.WindowLayout
import io.github.xnick417x.hatch.ui.components.isEditableTextFile
import io.github.xnick417x.hatch.ui.components.isHtmlFile
import io.github.xnick417x.hatch.ui.components.rememberAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import java.io.File
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// An archive's contents and extract options; embedded on tablets.
@Composable
fun ArchiveScreen(
    path: String,
    onClose: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenTask: (Long) -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
) {
    val app = LocalContext.current.applicationContext
    val vm: ArchiveViewModel = viewModel(key = "archive:$path") {
        val engine = EngineGraph.get(app)
        val data = DataGraph.get(app)
        val handle = createSavedStateHandle()
        if (handle.get<String>(ArchiveViewModel.KEY_PATH) == null) handle[ArchiveViewModel.KEY_PATH] = path
        ArchiveViewModel(
            savedState = handle,
            archives = engine.archives,
            tasks = engine.tasks,
            settings = data.settings,
            places = data.places,
            engineUnavailable = engine.loadError != null,
            engineProblem = engine.loadError?.message,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    DisposableEffect(vm) {
        vm.onShown()
        // A rotation reuses the session; only leaving closes it.
        onDispose { if (activity?.isChangingConfigurations != true) vm.onHidden() }
    }
    val access = rememberAllFilesAccess()
    LaunchedEffect(access) { vm.onAccessChanged(access) }

    val close by rememberUpdatedState(onClose)
    val openTask by rememberUpdatedState(onOpenTask)
    val openFolder by rememberUpdatedState(onOpenFolder)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noAppMsg = stringResource(R.string.archive_entry_no_app)
    val resources = LocalContext.current.resources
    val filesGraph = remember(app) { FilesGraph.get(app) }
    var entriesToExtract by remember { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var entriesToDelete by remember { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var entryToRename by remember { mutableStateOf<ArchiveEntry?>(null) }
    var editorTarget by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }

    // Extractions started here, to say how they ended while this screen is open.
    val started = remember(vm) { mutableSetOf<Long>() }
    LaunchedEffect(vm) {
        filesGraph.operations.finished.collect { op ->
            if (!started.remove(op.id)) return@collect
            val title = FileOperationService.title(app, op)
            when (op.status) {
                OperationStatus.DONE -> snackbar.showFastSnackbar(resources.getString(FilesR.string.files_op_finished, title))
                OperationStatus.FAILED ->
                    snackbar.showFastSnackbar(op.message ?: resources.getString(FilesR.string.files_op_failed, title))
                else -> Unit
            }
        }
    }

    LaunchedEffect(vm) {
        filesGraph.operations.operations.collect { list ->
            val id = vm.editing ?: return@collect
            if (list.none { it.id == id && it.isActive }) vm.onEditFinished()
        }
    }

    fun edit(changes: ZipChanges) = vm.edit(changes) { op -> filesGraph.operations.enqueue(op).also { started += it } }

    // Runs as a task, so leaving the archive doesn't stop it.
    fun extract(entries: List<ArchiveEntry>, task: (ArchivePicks) -> FileOperation) {
        val picks = vm.picksOf(entries) ?: return
        started += filesGraph.operations.enqueue(task(picks))
        vm.clearSelection()
        val name = File(picks.archive).name
        scope.launch { snackbar.showFastSnackbar(resources.getString(FilesR.string.files_op_extracting, name)) }
    }

    fun extractTo(entries: List<ArchiveEntry>, folder: String) =
        extract(entries) { FileOperation.ExtractExtra(it.archive, folder, picks = it) }

    fun sendTo(entries: List<ArchiveEntry>, send: suspend (List<String>) -> Result<*>) =
        extract(entries) { it.sendTask(app.cacheDir, send) }

    LaunchedEffect(vm) {
        vm.effects.collect { effect ->
            when (effect) {
                ArchiveEffect.Close -> close()
                is ArchiveEffect.OpenTask -> openTask(effect.id)
                is ArchiveEffect.OpenFolder -> openFolder(effect.path)
                is ArchiveEffect.ExtractViaShizuku -> {
                    filesGraph.operations.enqueue(effect.operation)
                    openFolder(effect.folder)
                }
                is ArchiveEffect.OpenFile -> {
                    val html = isHtmlFile(effect.name)
                    if (effect.openAsText || html || isEditableTextFile(effect.name)) {
                        editorTarget = Triple(effect.path, effect.name, !effect.openAsText && html)
                    } else {
                        val opened = filesGraph.opener.openWith(effect.path) || filesGraph.opener.openWith(effect.path, "*/*")
                        if (!opened) snackbar.showFastSnackbar(noAppMsg)
                    }
                }
                is ArchiveEffect.Share -> if (!filesGraph.opener.share(effect.paths)) snackbar.showFastSnackbar(noAppMsg)
                is ArchiveEffect.Message -> snackbar.showFastSnackbar(effect.text)
                is ArchiveEffect.MessageId -> snackbar.showFastSnackbar(resources.getString(effect.id, effect.arg))
            }
        }
    }

    val actions = remember(vm, app, resources) {
        ArchiveActions(
            retry = vm::retry,
            setNameEncoding = vm::setNameEncoding,
            passwordChange = vm::onPasswordChange,
            submitPassword = vm::submitPassword,
            cancelPassword = vm::cancelPassword,
            openDir = vm::openDir,
            up = { vm.up() },
            reloadDir = vm::reloadDir,
            setSearchActive = vm::setSearchActive,
            queryChange = vm::onQueryChange,
            openResult = vm::openResult,
            openEntry = { entry -> vm.openEntry(entry, app.cacheDir) },
            openEntryAsText = { entry -> vm.openEntry(entry, app.cacheDir, openAsText = true) },
            lookInside = vm::lookInside,
            closeInside = vm::closeInside,
            delete = { entries -> entriesToDelete = entries },
            rename = { entry -> entryToRename = entry },
            addCopied = {
                (filesGraph.clipboard.content.value?.source as? ClipSource.Local)?.let { edit(ZipChanges(add = it.paths, into = vm.state.value.contents.dir)) }
            },
            extractEntries = { entries -> entriesToExtract = entries },
            extractHere = { entries -> homeOf(vm.state.value.info?.primary ?: path).parent?.let { extractTo(entries, it) } },
            toggleSelected = vm::toggleSelected,
            selectAll = vm::selectAll,
            invertSelection = vm::invertSelection,
            copy = { entries ->
                vm.picksOf(entries)?.let { picks ->
                    filesGraph.clipboard.copyArchive(picks)
                    vm.clearSelection()
                    val n = picks.items.size
                    scope.launch { snackbar.showFastSnackbar(resources.getQuantityString(R.plurals.archive_msg_copied, n, n)) }
                }
            },
            share = { entries -> vm.share(entries, app.cacheDir) },
            clearSelection = vm::clearSelection,
            setDestination = vm::setDestination,
            chooseFolder = vm::chooseFolder,
            setKeepArchive = vm::setKeepArchive,
            setVerifyFirst = vm::setVerifyFirst,
            setRemember = vm::setRemember,
            setOpenWhenDone = vm::setOpenWhenDone,
            acceptOffer = vm::acceptOffer,
            retryPlan = vm::retryPlan,
            start = vm::start,
            extractRemembered = vm::extractRemembered,
            test = vm::test,
            restore = vm::restore,
            pauseTask = vm::pauseTask,
            openTask = vm::openTask,
            openLayer = vm::openLayer,
            backToLayer = vm::backToLayer,
            extractLayer = { folder ->
                if (!vm.extractSingle(folder)) {
                    filesGraph.operations.enqueue(FileOperation.ExtractExtra(path, folder, layer = true))
                    openFolder(folder)
                }
            },
            recover = {
                val file = java.io.File(path)
                val folder = java.io.File(homeOf(path).parentFile, recoveredName(file.name)).path
                filesGraph.operations.enqueue(FileOperation.ExtractExtra(path, folder, salvage = true))
                openFolder(folder)
            },
        )
    }
    val clip by filesGraph.clipboard.content.collectAsStateWithLifecycle()
    val hasCopied = clip?.let { it.mode == ClipMode.COPY && it.source is ClipSource.Local } == true
    ArchiveContent(
        state = state.copy(hasCopied = hasCopied),
        actions = actions,
        onClose = onClose,
        onOpenFolder = onOpenFolder,
        embedded = embedded,
        modifier = modifier,
        snackbar = snackbar,
    )
    if (entriesToDelete.isNotEmpty()) {
        ConfirmDialog(
            title = stringResource(R.string.archive_delete_title),
            text = stringResource(R.string.archive_delete_body, state.info?.shownName ?: state.title),
            confirm = stringResource(R.string.archive_delete),
            onConfirm = {
                edit(ZipChanges(remove = entriesToDelete.map { it.path }))
                entriesToDelete = emptyList()
            },
            onDismiss = { entriesToDelete = emptyList() },
            destructive = true,
        )
    }
    entryToRename?.let { entry ->
        val slash = stringResource(FilesR.string.files_name_slash)
        NameDialog(
            title = stringResource(R.string.archive_rename),
            initial = entry.name,
            confirm = stringResource(R.string.archive_rename),
            onConfirm = { name ->
                entryToRename = null
                val parent = entry.path.substringBeforeLast('/', "")
                if (name != entry.name) edit(ZipChanges(rename = listOf(entry.path, if (parent.isEmpty()) name else "$parent/$name")))
            },
            onDismiss = { entryToRename = null },
            validate = { name -> slash.takeIf { '/' in name } },
            selectExtension = entry.dir,
        )
    }
    val pending = entriesToExtract
    if (pending.isNotEmpty()) {
        val startDir = state.info?.primary?.let { File(it).parent } ?: StorageAccess.internalRoot
        FolderPickerDialog(
            title = pending.singleOrNull()?.let { stringResource(R.string.archive_entry_extract_title, it.name) }
                ?: stringResource(R.string.archive_pick_title),
            startPath = startDir,
            confirmLabel = stringResource(R.string.archive_entry_extract_confirm),
            onPick = { folder ->
                entriesToExtract = emptyList()
                extractTo(pending, folder)
            },
            onPickDestination = { dest ->
                entriesToExtract = emptyList()
                when (dest) {
                    is StorageDestination.Local -> extractTo(pending, dest.path)
                    is StorageDestination.AppStorage -> sendTo(pending) { paths ->
                        filesGraph.appStorage.importLocalPaths(dest.treeUri, dest.documentId, paths, move = true)
                    }
                    is StorageDestination.Network -> sendTo(pending) { paths ->
                        val server = filesGraph.network.findServer(dest.serverId)
                        if (server == null) {
                            Result.failure<Unit>(IllegalArgumentException(resources.getString(R.string.archive_server_gone)))
                        } else {
                            filesGraph.network.uploadLocalPaths(server, dest.path, paths, move = true)
                        }
                    }
                }
            },
            onDismiss = { entriesToExtract = emptyList() },
        )
    }
    editorTarget?.let { (filePath, displayName, htmlPreview) ->
        val lineEditor by remember(app) { DataGraph.get(app).settings.settings.map { it.lineEditor } }.collectAsStateWithLifecycle(initialValue = false)
        FileEditorDialog(
            source = EditorSource.LocalFile(path = filePath, readOnly = true, titleOverride = displayName),
            initialHtmlPreview = htmlPreview,
            onOpenWith = {
                val opened = filesGraph.opener.openWith(filePath) || filesGraph.opener.openWith(filePath, "*/*")
                if (!opened) scope.launch { snackbar.showFastSnackbar(noAppMsg) }
            },
            onShare = { filesGraph.opener.share(listOf(filePath)) },
            lineMode = lineEditor,
            onLineModeChange = { on -> scope.launch { DataGraph.get(app).settings.update { it.copy(lineEditor = on) } } },
            onDismiss = { editorTarget = null },
        )
    }
}

// Everything the screen can ask the ViewModel to do.
class ArchiveActions(
    val retry: () -> Unit = {},
    // Reads a fresh ZIP's names in another encoding.
    val setNameEncoding: (String) -> Unit = {},
    val passwordChange: (String) -> Unit = {},
    val submitPassword: () -> Unit = {},
    val cancelPassword: () -> Unit = {},
    val openDir: (String) -> Unit = {},
    val up: () -> Unit = {},
    val reloadDir: () -> Unit = {},
    val setSearchActive: (Boolean) -> Unit = {},
    val queryChange: (String) -> Unit = {},
    val openResult: (io.github.xnick417x.hatch.engine.ArchiveEntry) -> Unit = {},
    val openEntry: (ArchiveEntry) -> Unit = {},
    val openEntryAsText: (ArchiveEntry) -> Unit = {},
    // Lists an archive inside this one without extracting it.
    val lookInside: (ArchiveEntry) -> Unit = {},
    val closeInside: () -> Unit = {},
    // Both ask first; only offered when the archive can be changed.
    val delete: (List<ArchiveEntry>) -> Unit = {},
    val rename: (ArchiveEntry) -> Unit = {},
    val addCopied: () -> Unit = {},
    // Asks for a folder, then extracts the items into it.
    val extractEntries: (List<ArchiveEntry>) -> Unit = {},
    val extractHere: (List<ArchiveEntry>) -> Unit = {},
    val toggleSelected: (ArchiveEntry) -> Unit = {},
    val selectAll: () -> Unit = {},
    val invertSelection: () -> Unit = {},
    // Puts the items on the app's clipboard, to paste in any folder.
    val copy: (List<ArchiveEntry>) -> Unit = {},
    val share: (List<ArchiveEntry>) -> Unit = {},
    val clearSelection: () -> Unit = {},
    val setDestination: (Destination) -> Unit = {},
    val chooseFolder: (String) -> Unit = {},
    val setKeepArchive: (Boolean) -> Unit = {},
    val setVerifyFirst: (Boolean) -> Unit = {},
    val setRemember: (Boolean) -> Unit = {},
    val setOpenWhenDone: (Boolean) -> Unit = {},
    val acceptOffer: (ModeOffer) -> Unit = {},
    val retryPlan: () -> Unit = {},
    val start: () -> Unit = {},
    // Extracts with remembered choices; false opens the panel.
    val extractRemembered: () -> Boolean = { false },
    val test: () -> Unit = {},
    val restore: () -> Unit = {},
    val pauseTask: () -> Unit = {},
    val openTask: () -> Unit = {},
    val openLayer: () -> Unit = {},
    val backToLayer: () -> Unit = {},
    // Writes a compressed file's inner file into the folder given.
    val extractLayer: (String) -> Unit = {},
    // Recovers the complete files of a damaged ZIP into a folder beside it.
    val recover: () -> Unit = {},
)

@Composable
fun ArchiveContent(
    state: ArchiveUiState,
    actions: ArchiveActions,
    onClose: () -> Unit,
    onOpenFolder: (String) -> Unit,
    embedded: Boolean,
    modifier: Modifier = Modifier,
    layout: WindowLayout = rememberWindowLayout(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    val ready = state.status == ArchiveStatus.Ready
    BackHandler(enabled = ready && state.search.active) { actions.setSearchActive(false) }
    BackHandler(enabled = ready && !state.search.active && !state.contents.atTop) { actions.up() }
    BackHandler(enabled = ready && !state.search.active && state.contents.atTop && state.layerBack) {
        actions.backToLayer()
    }
    // Declared last, so Back ends a selection before anything else.
    BackHandler(enabled = state.selecting) { actions.clearSelection() }
    var pickingLayer by rememberSaveable { mutableStateOf(false) }

    var picking by rememberSaveable { mutableStateOf(false) }
    var confirmRestore by rememberSaveable { mutableStateOf(false) }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    val panelActions = remember(actions) {
        PanelActions(
            actions = actions,
            pickFolder = { picking = true },
            restore = { confirmRestore = true },
        )
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val twoPanes = useTwoPanes(maxWidth, layout.isCompact, embedded)
        val sideWidth = panelWidth(maxWidth)
        val showSummary = ready && !twoPanes
        val wide = maxWidth >= 600.dp
        Scaffold(
            topBar = {
                if (state.selecting) SelectionTopBar(state, actions, wide) else ArchiveTopBar(
                    title = state.title,
                    search = state.search,
                    searchable = ready && state.archiveState != ArchiveState.ORPHAN,
                    embedded = embedded,
                    onClose = onClose,
                    onSearchActive = actions.setSearchActive,
                    onQueryChange = actions.queryChange,
                )
            },
            bottomBar = {
                if (state.selecting) {
                    SelectionBottomBar(state, actions, wide)
                } else if (showSummary) SummaryBar(state = state, onOpen = { if (!actions.extractRemembered()) sheetOpen = true })
                if (state.status is ArchiveStatus.Layer) {
                    LayerBar(
                        onExtractHere = { homeOf(state.path).parent?.let(actions.extractLayer) },
                        onExtractTo = { pickingLayer = true },
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { inner ->
            Column(Modifier.padding(inner).fillMaxSize()) {
                if (state.extractingEntry != null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (val status = state.status) {
                    is ArchiveStatus.Opening -> OpeningPane(status)
                    is ArchiveStatus.Password -> {
                        LockedPane()
                        PasswordDialog(
                            name = state.title,
                            wrong = status.wrong,
                            password = state.passwordDraft,
                            onChange = actions.passwordChange,
                            onSubmit = actions.submitPassword,
                            onCancel = actions.cancelPassword,
                        )
                    }
                    is ArchiveStatus.Failed -> FailedPane(
                        status,
                        hasAccess = state.hasAccess,
                        onRetry = actions.retry,
                        onRecover = actions.recover.takeIf { canRecover(status, state.path) },
                    )
                    is ArchiveStatus.Unavailable -> UnavailablePane(status)
                    is ArchiveStatus.Layer -> LayerPane(path = state.path, layer = status.layer, onOpen = actions.openLayer)
                    is ArchiveStatus.Busy -> TaskPane(
                        info = state.info,
                        task = status.task,
                        onPause = actions.pauseTask,
                        onOpenTask = actions.openTask,
                        compactHeader = layout.isShortLandscape,
                    )
                    is ArchiveStatus.Extracted -> DonePane(
                        info = state.info,
                        status = status,
                        onOpenFolder = onOpenFolder,
                        onClose = onClose,
                        compactHeader = layout.isShortLandscape,
                    )
                    ArchiveStatus.Ready -> if (twoPanes) {
                        Row(Modifier.fillMaxSize()) {
                            ContentsPane(
                                state = state,
                                actions = actions,
                                showHeader = false,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                            VerticalDivider()
                            Column(
                                Modifier
                                    .width(sideWidth)
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                            ) {
                                state.info?.let { ArchiveHeader(it, compact = layout.isShortLandscape, onNames = actions.setNameEncoding) }
                                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                                ExtractPanel(state = state, actions = panelActions, showHeader = false)
                            }
                        }
                    } else {
                        ContentsPane(
                            state = state,
                            actions = actions,
                            showHeader = true,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            }
        }

        if (showSummary && sheetOpen) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            // Kept below the status bar: a full-height sheet slides up behind it as it opens.
            val bars = WindowInsets.systemBars.asPaddingValues()
            val maxSheet = (LocalConfiguration.current.screenHeightDp.dp - bars.calculateTopPadding() - bars.calculateBottomPadding() - 48.dp).coerceAtLeast(160.dp)
            ModalBottomSheet(onDismissRequest = { sheetOpen = false }, sheetState = sheetState) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxSheet)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 8.dp),
                ) {
                    PanelScale { ExtractPanel(state = state, actions = panelActions) }
                }
            }
        }
    }

    val info = state.info
    if (picking && info != null) {
        FolderPickerDialog(
            title = stringResource(R.string.archive_pick_title),
            startPath = state.options?.customFolder ?: homeOf(info.primary).parent ?: StorageAccess.internalRoot,
            confirmLabel = stringResource(R.string.archive_pick_confirm),
            // The folder the archive would extract into by default, named after it.
            newFolderName = File(info.output).name,
            onPick = { folder ->
                picking = false
                actions.chooseFolder(folder)
            },
            onDismiss = { picking = false },
        )
    }
    if (pickingLayer && state.status is ArchiveStatus.Layer) {
        FolderPickerDialog(
            title = stringResource(R.string.archive_pick_title),
            startPath = File(state.path).parent ?: StorageAccess.internalRoot,
            confirmLabel = stringResource(R.string.archive_pick_confirm),
            onPick = { folder ->
                pickingLayer = false
                actions.extractLayer(folder)
            },
            onDismiss = { pickingLayer = false },
        )
    }
    if (confirmRestore && ready) {
        ConfirmDialog(
            title = stringResource(R.string.archive_restore_title),
            text = stringResource(R.string.archive_restore_body),
            confirm = stringResource(R.string.archive_restore_confirm),
            dismiss = stringResource(R.string.archive_cancel),
            onConfirm = {
                confirmRestore = false
                actions.restore()
            },
            onDismiss = { confirmRestore = false },
        )
    }
}

// What the extract panel needs beyond the ViewModel: dialogs the screen owns.
class PanelActions(
    val actions: ArchiveActions,
    val pickFolder: () -> Unit,
    val restore: () -> Unit,
)

@Composable
private fun ArchiveTopBar(
    title: String,
    search: SearchState,
    searchable: Boolean,
    embedded: Boolean,
    onClose: () -> Unit,
    onSearchActive: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
) {
    val searching = searchable && search.active
    TopAppBar(
        title = {
            if (searching) {
                SearchField(query = search.query, onQueryChange = onQueryChange)
            } else {
                Text(title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        },
        navigationIcon = {
            when {
                searching -> IconButton(onClick = { onSearchActive(false) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.archive_search_close))
                }
                !embedded -> IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.archive_back))
                }
            }
        },
        actions = {
            if (searching) {
                if (search.query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.archive_search_clear))
                    }
                }
            } else if (searchable) {
                IconButton(onClick = { onSearchActive(true) }) {
                    Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.archive_search))
                }
            }
            if (embedded) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.archive_close))
                }
            }
        },
    )
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.archive_search_hint)
    LaunchedEffect(Unit) { focus.requestFocus() }
    val style = LocalTextStyle.current.merge(MaterialTheme.typography.bodyLarge).copy(color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .semantics { contentDescription = hint },
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(hint, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                field()
            }
        },
    )
}

// A damaged ZIP, cut off or with a broken index, can give back its complete files.
internal fun canRecover(status: ArchiveStatus.Failed, path: String): Boolean =
    status.detail?.code in setOf("damaged", "cutShort") && isZipName(java.io.File(path).name)

private fun isZipName(name: String): Boolean {
    val n = name.lowercase(java.util.Locale.ROOT)
    return n.endsWith(".zip") || Regex("""\.zip\.\d{3}$""").containsMatchIn(n) || Regex("""\.z\d{2}$""").containsMatchIn(n)
}

// "game" for game.zip, game.zip.001 and game.z01.
internal fun recoveredName(name: String): String =
    name.replace(Regex("""(?i)\.(zip(\.\d{3})?|z\d{2})$"""), "").ifEmpty { name }

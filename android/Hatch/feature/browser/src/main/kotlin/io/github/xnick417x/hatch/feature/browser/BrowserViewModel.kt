package io.github.xnick417x.hatch.feature.browser

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.SettingsRepository
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.engine.TaskEvent
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.files.AndroidAppStorageRepository
import io.github.xnick417x.hatch.files.ArchiveEncryption
import io.github.xnick417x.hatch.files.ArchiveFormat
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.ClipSource
import io.github.xnick417x.hatch.files.Clipboard
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FileRepository
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.NameProblem
import io.github.xnick417x.hatch.files.NetworkRepository
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.PackResume
import io.github.xnick417x.hatch.files.RootAccess
import io.github.xnick417x.hatch.files.SortOrder
import io.github.xnick417x.hatch.files.VolumeRepository
import io.github.xnick417x.hatch.files.isApkFile
import io.github.xnick417x.hatch.files.isObbFile
import io.github.xnick417x.hatch.files.isPackageBundle
import io.github.xnick417x.hatch.files.mimeTypeOf
import io.github.xnick417x.hatch.files.resultPath
import java.io.File
import java.util.Locale
import java.util.zip.Deflater
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Everything a browser pane needs, as interfaces so tests can hand in fakes.
internal class BrowserDeps(
    val files: FileRepository,
    val volumes: VolumeRepository,
    val operations: OperationsRepository,
    val clipboard: Clipboard,
    val trash: TrashAccess,
    val settings: SettingsRepository,
    val places: PlacesRepository,
    val tasks: TaskRepository,
    val launcher: FileLauncher,
    val engineAvailable: Boolean,
    // Sorting 50,000 names is real work; it never runs on the main thread.
    val compute: CoroutineDispatcher = Dispatchers.Default,
    val io: CoroutineDispatcher = Dispatchers.IO,
    val appStorage: AndroidAppStorageRepository? = null,
    val network: NetworkRepository? = null,
    // Where files only Shizuku can read are copied to be opened.
    val cacheDir: File? = null,
    // Whether a file with an unknown name opens as an archive, by its contents.
    val holdsArchive: suspend (String) -> Boolean = { false },
    // Where a path really is, with links followed.
    val realPath: (String) -> String = { p -> runCatching { File(p).canonicalPath }.getOrDefault(p) },
) {
    companion object {
        fun from(context: Context): BrowserDeps {
            val app = context.applicationContext
            val filesGraph = FilesGraph.get(app)
            val dataGraph = DataGraph.get(app)
            val engine = EngineGraph.get(app)
            return BrowserDeps(
                files = filesGraph.files,
                volumes = filesGraph.volumes,
                operations = filesGraph.operations,
                clipboard = filesGraph.clipboard,
                trash = TrashRepositoryAccess(filesGraph.trash),
                settings = dataGraph.settings,
                places = dataGraph.places,
                tasks = engine.tasks,
                launcher = OpenerLauncher(filesGraph.opener),
                engineAvailable = engine.loadError == null,
                appStorage = filesGraph.appStorage,
                network = filesGraph.network,
                cacheDir = app.cacheDir,
                holdsArchive = { p -> engine.loadError == null && engine.archives.holdsArchive(p) },
            )
        }
    }
}

// One browser pane: its folder, listing, selection and the actions on them.
internal class BrowserViewModel(
    private val handle: SavedStateHandle,
    startPath: String,
    private val deps: BrowserDeps,
) : ViewModel() {
    private val files = deps.files
    private val volumes = deps.volumes
    private val operations = deps.operations
    private val clipboard = deps.clipboard

    private val path: StateFlow<String> = handle.getStateFlow(KEY_PATH, startPath)

    private val _state = MutableStateFlow(
        BrowserUiState(
            path = path.value,
            volume = volumes.volumeOf(path.value),
            engineAvailable = deps.engineAvailable,
            clip = clipboard.content.value,
        ),
    )
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    private val _effects = Channel<BrowserEffect>(Channel.BUFFERED)
    val effects: Flow<BrowserEffect> = _effects.receiveAsFlow()

    val properties = PropertiesController(viewModelScope, files, volumes, io = deps.io)

    private val scroll = HashMap<String, ScrollPosition>()

    // Operations this pane started; only those get a snackbar here.
    private val mine = HashSet<Long>()

    // Being renamed now; a big folder can take Android many seconds.
    private val renaming: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // Extractions this pane started, so only those announce themselves when done.
    private val mineTasks = HashSet<Long>()

    private var loadJob: Job? = null
    private var countJob: Job? = null
    private var folderSizeJob: Job? = null

    // Last asked path and hidden setting, to tell navigation from refresh.
    private var requested: Pair<String, Boolean>? = null
    private var refreshAgain = false

    // The listing as read, kept so a sort change doesn't read the disk again.
    private var raw: List<FileItem> = emptyList()
    private var rawPath: String? = null
    private var folderCanWrite = false

    init {
        if (handle.get<String>(KEY_EXTERNAL) == null) {
            handle[KEY_EXTERNAL] = startPath
        }
        viewModelScope.launch {
            combine(path, deps.settings.settings) { p, s -> p to s }.collect { (p, s) -> onPathOrSettings(p, s) }
        }
        viewModelScope.launch {
            volumes.volumes.collect {
                _state.update { s ->
                    val v = volumes.volumeOf(s.path)
                    if (s.content == FolderContent.Ready) s.withAccess(s.path, v, folderCanWrite) else s.copy(volume = v)
                }
            }
        }
        viewModelScope.launch { clipboard.content.collect { c -> _state.update { it.copy(clip = c) } } }
        viewModelScope.launch {
            combine(path, operations.operations) { p, ops -> ops.firstOrNull { it.isActive && touches(it.operation, p) } }
                .distinctUntilChanged()
                .collect { op -> _state.update { it.copy(activeOperation = op) } }
        }
        viewModelScope.launch { operations.finished.collect(::onFinished) }
        viewModelScope.launch { deps.tasks.finished.collect(::onTaskFinished) }
        viewModelScope.launch { path.flatMapLatest { files.watch(it) }.collect { refresh(silent = true) } }
        // Shizuku came or went, so what can be read here changed.
        viewModelScope.launch { RootAccess.connected.collect { on -> _state.update { it.copy(shizukuOn = on) } } }
        viewModelScope.launch { RootAccess.connected.drop(1).collect { refresh(silent = true) } }
        viewModelScope.launch {
            // Recounted only when a task starts or ends, not every tick.
            val taskKey = deps.tasks.tasks.map { list -> list.filter { it.phase.isActive }.map { it.request.archive to it.output } }
            val opKey = operations.operations.map { list -> list.filter { it.isActive }.map { it.id } }
            combine(taskKey, opKey) { a, b -> a to b }.distinctUntilChanged().collect { recomputeBusy() }
        }
    }

    // Listing.

    private fun onPathOrSettings(p: String, s: Settings) {
        val oldSort = _state.value.settings.sort
        _state.update { it.copy(settings = s) }
        val last = requested
        when {
            last?.first != p -> startLoad(p, s.showHidden, LoadMode.INITIAL)
            last.second != s.showHidden -> startLoad(p, s.showHidden, LoadMode.SILENT)
            oldSort != s.sort -> resort()
        }
    }

    private enum class LoadMode { INITIAL, REFRESH, SILENT }

    private fun startLoad(p: String, showHidden: Boolean, mode: LoadMode) {
        loadJob?.cancel()
        folderSizeJob?.cancel()
        refreshAgain = false
        requested = p to showHidden
        when (mode) {
            LoadMode.INITIAL -> _state.update { if (it.path == p) it.copy(content = FolderContent.Loading, refreshing = false, folderSizes = emptyMap()) else it }
            LoadMode.REFRESH -> {
                files.invalidateFolderSizes(p)
                _state.update { it.copy(refreshing = true) }
            }
            LoadMode.SILENT -> Unit
        }
        loadJob = viewModelScope.launch {
            val result = files.list(p, showHidden)
            val folder = files.stat(p)
            result.fold(
                onSuccess = { list ->
                    val sort = _state.value.settings.sort
                    val cachedSizes = HashMap<String, Long>()
                    for (item in list) {
                        if (item.isDirectory) {
                            files.cachedFolderSize(item.path)?.let { cachedSizes[item.path] = it }
                        }
                    }
                    // A reread keeps the old sizes up until they are counted again.
                    val shown = _state.value.let { if (it.path == p) it.folderSizes else emptyMap() } + cachedSizes
                    val sorted = withContext(deps.compute) { list.sortedWith(sort.comparator(shown)) }
                    val busy = withContext(deps.compute) { busyOf(sorted) }
                    raw = list
                    rawPath = p
                    folderCanWrite = folder?.canWrite == true
                    _state.update { s ->
                        if (s.path != p) return@update s
                        s.copy(
                            content = FolderContent.Ready,
                            items = sorted,
                            busy = busy,
                            refreshing = false,
                            selection = prune(s.selection, sorted),
                            folderSizes = shown,
                        ).withAccess(p, s.volume, folderCanWrite)
                    }
                    measureVisibleFolderSizes(p, sorted, cachedSizes.keys, shown)
                    openPendingFile(p, sorted)
                },
                onFailure = { e ->
                    val kind = when {
                        e is SecurityException -> FailureKind.PERMISSION
                        folder == null -> FailureKind.MISSING
                        else -> FailureKind.OTHER
                    }
                    raw = emptyList()
                    rawPath = p
                    // A bookmarked file here can't open: lift its cover now, not after 15 seconds.
                    if (BrowseMemory.localFileToOpen?.let(::parentOf) == p) {
                        BrowseMemory.localFileToOpen = null
                        BookmarkReturn.giveUp()
                    }
                    _state.update { s ->
                        if (s.path != p) return@update s
                        s.copy(
                            content = FolderContent.Failed(e.message, kind),
                            items = emptyList(),
                            selection = emptySet(),
                            refreshing = false,
                            readOnly = readOnlyReason(p, s.volume, false),
                            viaShizuku = false,
                            folderSizes = emptyMap(),
                        )
                    }
                },
            )
            if (refreshAgain && _state.value.path == p) {
                refreshAgain = false
                startLoad(p, _state.value.settings.showHidden, LoadMode.SILENT)
            }
        }
    }

    // Read-only reason for the listed folder [p], and whether Shizuku can change it.
    private fun BrowserUiState.withAccess(p: String, v: io.github.xnick417x.hatch.files.Volume?, canWrite: Boolean): BrowserUiState {
        val plain = readOnlyReason(p, v, canWrite)
        val reached = plain != null && plain != ReadOnlyReason.READ_ONLY_VOLUME && RootAccess.reaches(p)
        return copy(volume = v, readOnly = plain.takeUnless { reached }, viaShizuku = reached)
    }

    private fun measureVisibleFolderSizes(folderPath: String, items: List<FileItem>, fresh: Set<String>, shown: Map<String, Long>) {
        val dirs = items.filter { it.isDirectory && it.canRead && !it.isSymlink && it.path !in fresh }.take(200)
        if (dirs.isEmpty()) return
        // Off main with batched updates, so scrolling stays smooth.
        folderSizeJob = viewModelScope.launch(deps.compute) {
            delay(120)
            val sizes = HashMap<String, Long>(shown)
            var lastPublish = System.nanoTime()
            var dirty = false
            fun publish() {
                val snapshot = sizes.toMap()
                _state.update { s -> if (s.path == folderPath) s.copy(folderSizes = snapshot) else s }
                resortForSizes()
                lastPublish = System.nanoTime()
                dirty = false
            }
            // Big folders are counted in full after the quick ones show.
            val big = ArrayList<FileItem>()
            for (dir in dirs) {
                if (_state.value.path != folderPath) return@launch
                val bytes = files.measureFolderSize(dir.path, quick = true)
                if (bytes == null) {
                    big += dir
                    continue
                }
                sizes[dir.path] = bytes
                dirty = true
                if (System.nanoTime() - lastPublish >= 350_000_000L) publish()
            }
            if (dirty) publish()
            for (dir in big) {
                if (_state.value.path != folderPath) return@launch
                sizes[dir.path] = files.measureFolderSize(dir.path) ?: continue
                publish()
            }
        }
    }

    private fun prune(selection: Set<String>, items: List<FileItem>): Set<String> {
        if (selection.isEmpty()) return selection
        val present = items.mapTo(HashSet(items.size)) { it.path }
        return selection.filterTo(HashSet()) { it in present }
    }

    private fun busyOf(items: List<FileItem>): Set<String> {
        val check = operations.busy
        return items.asSequence().filter { check(it.path) || it.path in renaming }.mapTo(HashSet()) { it.path }
    }

    private fun recomputeBusy() {
        val items = _state.value.items
        if (items.isEmpty()) return
        viewModelScope.launch {
            val busy = withContext(deps.compute) { busyOf(items) }
            _state.update { if (it.items === items) it.copy(busy = busy) else it }
        }
    }

    // Sorting folders by size: each batch of measured sizes reorders the list.
    private fun resortForSizes() {
        if (_state.value.settings.sort.usesFolderSizes()) viewModelScope.launch { resort() }
    }

    private fun resort() {
        val p = rawPath ?: return
        val list = raw
        val sort = _state.value.settings.sort
        val sizes = _state.value.folderSizes
        viewModelScope.launch {
            val sorted = withContext(deps.compute) { list.sortedWith(sort.comparator(sizes)) }
            // A listing that finished meanwhile is newer than this one and already sorted.
            if (raw !== list) return@launch
            _state.update { if (it.path == p && it.content == FolderContent.Ready) it.copy(items = sorted) else it }
        }
    }

    // Rereads the folder; a busy read queues one more.
    fun refresh(silent: Boolean = false) {
        val s = _state.value
        nameCache = null
        files.invalidateFolderSizes(s.path)
        if (loadJob?.isActive == true && requested == (s.path to s.settings.showHidden)) {
            refreshAgain = true
            if (!silent) _state.update { it.copy(refreshing = true) }
            return
        }
        startLoad(s.path, s.settings.showHidden, if (silent) LoadMode.SILENT else LoadMode.REFRESH)
    }

    // After a failure: reread with the loading state.
    fun retry() {
        val s = _state.value
        startLoad(s.path, s.settings.showHidden, LoadMode.INITIAL)
    }

    // Navigation.

    fun navigate(wanted: String) {
        val to = inStorage(wanted)
        if (to == _state.value.path) return
        dismissDialog()
        _state.update {
            it.copy(
                path = to,
                volume = volumes.volumeOf(to),
                content = FolderContent.Loading,
                items = emptyList(),
                selection = emptySet(),
                busy = emptySet(),
                refreshing = false,
                reveal = null,
            )
        }
        handle[KEY_PATH] = to
    }

    // Links such as /sdcard lead into storage, known only by its real path.
    private fun inStorage(p: String): String {
        if (volumes.volumeOf(p) != null) return p
        return deps.realPath(p).takeIf { volumes.volumeOf(it) != null } ?: p
    }

    // A bookmarked file opens once its folder lists here.
    private fun openPendingFile(p: String, items: List<FileItem>) {
        BrowseMemory.localItemToReveal?.takeIf { parentOf(it) == p }?.let { target ->
            BrowseMemory.localItemToReveal = null
            _state.update { it.copy(reveal = target) }
        }
        val want = BrowseMemory.localFileToOpen?.takeIf { parentOf(it) == p } ?: return
        BrowseMemory.localFileToOpen = null
        val item = items.firstOrNull { it.path == want }
        BookmarkReturn.arm()
        // A bookmark opens the file even when its folder was left in selection mode.
        if (item != null) {
            clearSelection()
            open(item)
        } else {
            BookmarkReturn.disarm()
        }
    }

    // A folder picked elsewhere; new request numbers open it.
    fun openFromOutside(to: String, request: Long = 0L) {
        if (request > 0L) {
            if (handle.get<Long>(KEY_REQUEST) == request) return
            handle[KEY_REQUEST] = request
            handle[KEY_EXTERNAL] = to
            if (to == _state.value.path) {
                // Already showing that folder, so open the file now.
                val s = _state.value
                if (s.content == FolderContent.Ready) openPendingFile(to, s.items)
                return
            }
            navigate(to)
            return
        }
        if (handle.get<String>(KEY_EXTERNAL) == to) return
        handle[KEY_EXTERNAL] = to
        if (to == _state.value.path) return
        navigate(to)
    }

    fun goUp(): Boolean {
        val s = _state.value
        if (!s.canGoUp) return false
        navigate(parentOf(s.path) ?: return false)
        return true
    }

    // Back: properties, then selection, then up; false at root.
    fun back(): Boolean {
        if (_state.value.dialog is BrowserDialog.Properties) {
            dismissDialog()
            return true
        }
        if (_state.value.selecting) {
            clearSelection()
            return true
        }
        if (!_state.value.canGoBackUp) return false
        return goUp()
    }

    fun scrollFor(p: String): ScrollPosition = scroll[p] ?: ScrollPosition()

    fun saveScroll(p: String, position: ScrollPosition) {
        scroll[p] = position
    }

    fun revealed() {
        val target = _state.value.reveal
        _state.update { it.copy(reveal = null, highlight = target ?: it.highlight) }
        if (target == null) return
        viewModelScope.launch {
            delay(HIGHLIGHT_MILLIS)
            _state.update { if (it.highlight == target) it.copy(highlight = null) else it }
        }
    }

    fun open(item: FileItem) {
        if (_state.value.selecting) {
            toggle(item.path)
            return
        }
        if (item.path in renaming) {
            show(BrowserMessage.Renaming(item.name))
            return
        }
        val stopped = if (deps.engineAvailable) Archives.stoppedZip(item.path) else null
        if (stopped != null) {
            // While it is still being packed, Tasks shows it.
            if (!operations.touches(item.path) && !operations.touches(stopped)) _state.update { it.copy(dialog = BrowserDialog.StoppedZip(stopped)) }
            return
        }
        if (!item.isDirectory && !(item.isArchive && deps.engineAvailable)) recordFile(item.path)
        when {
            item.isDirectory -> navigate(item.path)
            !item.canRead && RootAccess.reads(item.path) && !isEditableTextFile(item.name) && !isHtmlFile(item.name) -> openShizukuCopy(item)
            isPackageBundle(item.name) -> openXapk(item.path)
            item.isArchive && deps.engineAvailable -> openArchive(item.path)
            isHtmlFile(item.name) -> openEditor(item.path, htmlPreview = true)
            isEditableTextFile(item.name) -> openEditor(item.path, htmlPreview = false)
            isViewableMedia(item) -> openMedia(item)
            deps.engineAvailable && mimeTypeOf(item.name) == "application/octet-stream" -> openUnknown(item.path)
            else -> launch(item.path)
        }
    }

    // Goes on with a stopped ZIP, ends it as it is, or puts its files back.
    fun resumeZip(zipPath: String, how: PackResume) {
        dismissDialog()
        enqueue(FileOperation.Compress(sources = listOf(zipPath + Archives.PACKING), zipPath = zipPath, resume = how))
    }

    // A file only Shizuku can read opens as a copy; only the newest is kept.
    private fun openShizukuCopy(item: FileItem) {
        val cache = deps.cacheDir ?: return
        if (item.size > RootAccess.MAX_COPY_BYTES) {
            show(BrowserMessage.ShizukuTooBig)
            return
        }
        clearSelection()
        viewModelScope.launch {
            val folder = File(cache, RootAccess.COPIES)
            // An archive opened from here may still be extracting.
            if (!deps.operations.touches(folder.path)) withContext(Dispatchers.IO) { folder.listFiles()?.forEach { it.deleteRecursively() } }
            RootAccess.copyOut(item.path, RootAccess.copyFor(item.path, cache)).fold(
                onSuccess = { open(FileItem.from(it)) },
                onFailure = { show(BrowserMessage.Error(it.message)) },
            )
        }
    }

    // An unknown name may be a renamed archive, like a `.wcp` tar or tar.xz.
    private fun openUnknown(p: String) {
        viewModelScope.launch {
            if (runCatching { deps.holdsArchive(p) }.getOrDefault(false)) openArchive(p) else launch(p)
        }
    }

    fun openXapk(p: String) {
        clearSelection()
        _effects.trySend(BrowserEffect.OpenXapk(p))
    }

    fun requestPackXapk(paths: List<String>) {
        // The menu shows this greyed out in folders only Shizuku can change.
        if (_state.value.viaShizuku) return
        val selected = itemsFor(paths)
        val apks = selected.filter { !it.isDirectory && isApkFile(it.name) }.map { it.path }
        val obbs = selected.filter { !it.isDirectory && isObbFile(it.name) }.map { it.path }
        if (apks.isEmpty()) return
        clearSelection()
        _effects.trySend(BrowserEffect.OpenPackXapk(apks, obbs))
    }

    fun openEditor(p: String, htmlPreview: Boolean) {
        clearSelection()
        _effects.trySend(BrowserEffect.OpenEditor(p, htmlPreview))
    }

    fun openMedia(item: FileItem) {
        clearSelection()
        val (playlist, index) = mediaPlaylistFor(item, _state.value.items)
        _effects.trySend(BrowserEffect.OpenMedia(playlist, index))
    }

    private fun launch(p: String) {
        if (deps.launcher.open(p)) {
            BookmarkReturn.fileClosed()
        } else {
            // Nothing opened: lift a bookmark's cover so the reason shows.
            BookmarkReturn.disarm()
            show(BrowserMessage.NoAppToOpen(p))
        }
    }

    fun openArchive(p: String) {
        if (!deps.engineAvailable) {
            BookmarkReturn.disarm()
            show(BrowserMessage.EngineUnavailable)
            return
        }
        // The engine can't read LZ4; one-stream files open as their layer.
        if (Archives.formatOf(nameOf(p)) == "TAR.LZ4") {
            BookmarkReturn.disarm()
            requestExtractTo(listOf(p), start = null)
            return
        }
        record(p, isArchive = true)
        clearSelection()
        _effects.trySend(BrowserEffect.OpenArchive(p))
    }

    fun openWith(p: String) {
        val mime = io.github.xnick417x.hatch.files.mimeTypeOf(nameOf(p))
            .let { if (it == "application/octet-stream") "*/*" else it }
        if (deps.launcher.openWith(p, mime)) recordFile(p) else show(BrowserMessage.NoAppAtAll)
    }

    private fun openWithAnyType(p: String) {
        if (!deps.launcher.openWith(p, "*/*")) show(BrowserMessage.NoAppAtAll)
    }

    fun share(paths: List<String>) {
        val fileItems = itemsFor(paths).filterNot { it.isDirectory }.map { it.path }
        if (fileItems.isEmpty() || !deps.launcher.share(fileItems)) show(BrowserMessage.NothingToShare)
    }

    private fun record(p: String, isArchive: Boolean) {
        viewModelScope.launch { deps.places.recordRecent(p, isArchive) }
    }

    private fun recordFile(p: String) {
        if (p.startsWith("/")) viewModelScope.launch { deps.places.recordOpenedFile(p) }
    }

    // Selection.

    fun toggle(p: String) {
        _state.update { s -> s.copy(selection = if (p in s.selection) s.selection - p else s.selection + p) }
    }

    // Long press: starts selecting with this item, or toggles it once selecting.
    fun longPress(p: String) {
        if (_state.value.selecting) toggle(p) else _state.update { it.copy(selection = setOf(p)) }
    }

    // Sliding on after a long press: everything up to the finger.
    fun select(paths: Set<String>) {
        _state.update { it.copy(selection = paths) }
    }

    fun selectAll() {
        _state.update { s -> s.copy(selection = s.items.mapTo(HashSet(s.items.size)) { it.path }) }
    }

    fun invertSelection() {
        _state.update { s -> s.copy(selection = s.items.asSequence().map { it.path }.filterNot { it in s.selection }.toHashSet()) }
    }

    fun clearSelection() {
        if (_state.value.selection.isNotEmpty()) _state.update { it.copy(selection = emptySet()) }
    }

    private fun itemsFor(paths: Collection<String>): List<FileItem> {
        val wanted = paths.toHashSet()
        return _state.value.items.filter { it.path in wanted }
    }

    private fun anyBusy(paths: Collection<String>): Boolean {
        val check = operations.busy
        return paths.any { it in _state.value.busy || check(it) || LocalTransfers.touches(it) }
    }

    // Marked In use here: part of an extraction, or being renamed.
    private fun inUse(path: String): Boolean =
        path in _state.value.busy || operations.busy(path) || renamingAt(path) != null

    private fun renamingAt(path: String): String? =
        renaming.firstOrNull { it == path || it.startsWith("$path/") || path.startsWith("$it/") }

    // Says why nothing happens; a copy may still read what another transfer reads.
    private fun refusedInUse(paths: Collection<String>, move: Boolean): Boolean {
        if (paths.none(::inUse) && !(move && anyBusy(paths))) return false
        val renamed = paths.firstNotNullOfOrNull(::renamingAt)
        show(if (renamed != null) BrowserMessage.Renaming(nameOf(renamed)) else BrowserMessage.InUse)
        return true
    }

    // Clipboard.

    fun copyToClipboard(paths: List<String>) {
        if (paths.isEmpty()) return
        if (refusedInUse(paths, move = false)) return
        clipboard.copy(paths)
        clearSelection()
    }

    fun cutToClipboard(paths: List<String>) {
        if (paths.isEmpty()) return
        if (refusedInUse(paths, move = true)) return
        clipboard.cut(paths)
        clearSelection()
    }

    fun clearClipboard() = clipboard.clear()

    fun paste() {
        val s = _state.value
        val clip = s.clip ?: return
        if (s.content == FolderContent.Loading) return
        if (!s.writable) {
            show(BrowserMessage.ReadOnly)
            return
        }
        val move = clip.mode == ClipMode.CUT
        when (val source = clip.source) {
            is ClipSource.AppStorage -> {
                val repo = deps.appStorage ?: return
                LocalTransfers.run(listOf(s.path)) {
                    val kind = if (move) OperationKind.MOVE else OperationKind.COPY
                    repo.exportItemsToLocal(source.treeUri, source.items, s.path, move).fold(
                        onSuccess = { count ->
                            clipboard.pasted()
                            refresh(silent = true)
                            show(BrowserMessage.Done(kind, count))
                        },
                        onFailure = { show(BrowserMessage.Failed(kind, it.message)) },
                    )
                }
            }
            is ClipSource.Network -> {
                val net = deps.network ?: return
                val server = net.findServer(source.serverId) ?: run {
                    show(BrowserMessage.ServerGone(if (move) OperationKind.MOVE else OperationKind.COPY))
                    return
                }
                LocalTransfers.run(listOf(s.path)) {
                    val kind = if (move) OperationKind.MOVE else OperationKind.COPY
                    net.downloadToLocal(server, source.items, s.path, move).fold(
                        onSuccess = { count ->
                            clipboard.pasted()
                            refresh(silent = true)
                            show(BrowserMessage.Done(kind, count))
                        },
                        onFailure = { show(BrowserMessage.Failed(kind, it.message)) },
                    )
                }
            }
            is ClipSource.Archive -> enqueue(FileOperation.ExtractExtra(source.picks.archive, s.path, picks = source.picks))
            is ClipSource.Local -> {
                // Cut and pasted into its own folder makes a "(2)" copy.
                if (move && clip.paths.isNotEmpty() && clip.paths.all { parentOf(it) == s.path }) {
                    enqueue(FileOperation.Copy(clip.paths, s.path))
                    clipboard.pasted()
                    return
                }
                pasteProblem(clip, s.path)?.let {
                    show(BrowserMessage.CantPaste(it))
                    return
                }
                if (refusedInUse(clip.paths, move)) return
                enqueue(if (move) FileOperation.Move(clip.paths, s.path) else FileOperation.Copy(clip.paths, s.path))
                clipboard.pasted()
            }
        }
    }

    // Copies or moves local items directly into a granted SAF app storage folder.
    fun transferToAppStorage(paths: List<String>, treeUri: String, documentId: String, move: Boolean, onDone: () -> Unit = {}) {
        dismissDialog()
        if (paths.isEmpty()) return
        if (refusedInUse(paths, move)) return
        val repo = deps.appStorage ?: return
        val kind = if (move) OperationKind.MOVE else OperationKind.COPY
        clearSelection()
        LocalTransfers.run(paths) {
            repo.importLocalPaths(treeUri, documentId, paths, move).fold(
                onSuccess = { count ->
                    if (move) refresh(silent = true)
                    onDone()
                    show(BrowserMessage.Done(kind, count))
                },
                onFailure = { show(BrowserMessage.Failed(kind, it.message)) },
            )
        }
    }

    // Copies or moves local items directly to a configured network server folder.
    fun transferToNetwork(paths: List<String>, serverId: String, destPath: String, move: Boolean, onDone: () -> Unit = {}) {
        dismissDialog()
        if (paths.isEmpty()) return
        if (refusedInUse(paths, move)) return
        val net = deps.network ?: return
        val server = net.findServer(serverId) ?: run {
            show(BrowserMessage.ServerGone(if (move) OperationKind.MOVE else OperationKind.COPY))
            return
        }
        val kind = if (move) OperationKind.MOVE else OperationKind.COPY
        clearSelection()
        LocalTransfers.run(paths) {
            net.uploadLocalPaths(server, destPath, paths, move).fold(
                onSuccess = { count ->
                    if (move) refresh(silent = true)
                    onDone()
                    show(BrowserMessage.Done(kind, count))
                },
                onFailure = { show(BrowserMessage.Failed(kind, it.message)) },
            )
        }
    }

    // Copy to and move to.

    fun requestTransfer(paths: List<String>, move: Boolean, start: String?) {
        if (paths.isEmpty()) return
        if (refusedInUse(paths, move)) return
        val folders = itemsFor(paths).filter { it.isDirectory }.mapTo(HashSet()) { it.path }
        _state.update {
            it.copy(dialog = BrowserDialog.PickDestination(paths, move, start ?: it.path, folders))
        }
    }

    // Copies or moves to destination; writable is false if refused.
    fun transfer(paths: List<String>, destination: String, move: Boolean, writable: Boolean = true) {
        dismissDialog()
        if (paths.isEmpty()) return
        if (!writable) {
            show(BrowserMessage.ReadOnly)
            return
        }
        pasteProblem(paths, if (move) ClipMode.CUT else ClipMode.COPY, destination)?.let {
            show(BrowserMessage.CantPaste(it))
            return
        }
        if (refusedInUse(paths, move)) return
        enqueue(if (move) FileOperation.Move(paths, destination) else FileOperation.Copy(paths, destination))
        clearSelection()
    }

    // Delete.

    fun requestDelete(paths: List<String>) {
        if (paths.isEmpty()) return
        if (refusedInUse(paths, move = true)) return
        val s = _state.value.settings
        // Deletes through Shizuku skip the trash, so they always ask.
        val shizuku = RootAccess.neededToRemove(paths)
        val toTrash = !shizuku && s.useTrash && paths.all { deps.trash.supports(it) }
        val half = itemsFor(paths).filter { it.halfExtracted }.map { it.name }
        // Deleting a half-extracted archive for good always asks.
        val ask = shizuku || s.confirmDelete || (!toTrash && half.isNotEmpty())
        if (!ask) {
            performDelete(paths, toTrash)
            return
        }
        _state.update { it.copy(dialog = BrowserDialog.Delete(paths, toTrash, counting = !toTrash, halfExtracted = half)) }
        if (!toTrash) countForDelete(paths)
    }

    private fun countForDelete(paths: List<String>) {
        countJob?.cancel()
        countJob = viewModelScope.launch {
            val items = itemsFor(paths)
            // A link to a folder is removed as a link; what it points to stays.
            val fileBytes = items.filterNot { it.isDirectory }.sumOf { it.size }
            val folders = items.filter { it.isDirectory && !it.isSymlink }
            val counted = HashMap<String, Long>()
            fun publish(done: Boolean) {
                val total = fileBytes + counted.values.sum()
                _state.update { s ->
                    val d = s.dialog as? BrowserDialog.Delete ?: return@update s
                    if (d.paths != paths) s else s.copy(dialog = d.copy(bytes = total, counting = !done))
                }
            }
            coroutineScope {
                folders.forEach { f ->
                    launch {
                        files.folderStats(f.path).collect { st ->
                            counted[f.path] = st.bytes
                            publish(done = false)
                        }
                    }
                }
            }
            publish(done = true)
        }
    }

    fun confirmDelete(permanent: Boolean = false) {
        val d = _state.value.dialog as? BrowserDialog.Delete ?: return
        dismissDialog()
        performDelete(d.paths, toTrash = d.toTrash && !permanent)
    }

    private fun performDelete(paths: List<String>, toTrash: Boolean) {
        enqueue(if (toTrash) FileOperation.Trash(paths) else FileOperation.Delete(paths))
        clearSelection()
    }

    private fun undoTrash(paths: List<String>) {
        val wanted = paths.toHashSet()
        val items = deps.trash.items.value
            .filter { it.originalPath in wanted }
            .groupBy { it.originalPath }
            .map { (_, list) -> list.maxBy { it.deletedAt } }
        if (items.isEmpty()) return
        enqueue(FileOperation.Restore(items))
    }

    // Names: new folder, new file, rename, compress.

    // [defaultName] is the localized "New folder" or "New file", made unique here.
    fun requestNew(folder: Boolean, defaultName: String) {
        val s = _state.value
        // New waits for the listing instead of reading as read-only.
        if (s.content == FolderContent.Loading) return
        if (!s.writable) {
            show(BrowserMessage.ReadOnly)
            return
        }
        val existing = s.items.mapTo(HashSet()) { it.name }
        _state.update { it.copy(dialog = BrowserDialog.NewItem(folder, uniqueName(defaultName, existing, isDirectory = folder))) }
    }

    fun newNameProblem(name: String): NameProblem? = files.nameProblem(_state.value.path, name, namesIn(_state.value.path))

    // All names in a folder, cached for name checks as you type.
    private var nameCache: Pair<String, Set<String>>? = null

    private fun namesIn(folder: String?): Set<String>? {
        folder ?: return null
        nameCache?.let { (p, names) -> if (p == folder) return names }
        val names = java.io.File(folder).list()?.mapTo(HashSet()) { it.lowercase() } ?: return null
        nameCache = folder to names
        return names
    }

    fun create(name: String, folder: Boolean) {
        val p = _state.value.path
        dismissDialog()
        viewModelScope.launch {
            val result = if (folder) files.createFolder(p, name) else files.createFile(p, name)
            result.fold(
                onSuccess = { item ->
                    _state.update { if (it.path == p) it.copy(reveal = item.path) else it }
                    refresh(silent = true)
                },
                onFailure = { show(BrowserMessage.Error(it.message)) },
            )
        }
    }

    fun requestRename(p: String) {
        if (refusedInUse(listOf(p), move = true)) return
        val item = itemsFor(listOf(p)).firstOrNull() ?: return
        _state.update { it.copy(dialog = BrowserDialog.Rename(item)) }
    }

    fun renameProblem(item: FileItem, name: String): NameProblem? {
        val trimmed = name.trim()
        // Same name, or a case change, is always allowed.
        if (trimmed.isNotEmpty() && trimmed.equals(item.name, ignoreCase = true)) return null
        val parent = parentOf(item.path) ?: return null
        val problem = files.nameProblem(parent, trimmed, namesIn(parent))
        // A file may take another file's place; rename() asks about it.
        return problem.takeUnless { it == NameProblem.EXISTS && fileInTheWay(item, trimmed) != null }
    }

    // The file that already has [name] beside [item], when it may be replaced.
    private fun fileInTheWay(item: FileItem, name: String): FileItem? {
        if (item.isDirectory || name.equals(item.name, ignoreCase = true)) return null
        val parent = parentOf(item.path) ?: return null
        val shown = _state.value.items.firstOrNull { parentOf(it.path) == parent && it.name.equals(name, ignoreCase = true) }
        val found = shown ?: java.io.File(parent, name).takeIf { it.exists() }?.let { FileItem.from(it) }
        return found?.takeUnless { it.isDirectory }
    }

    // Back from the overwrite question, with the typed name kept.
    fun editRename(item: FileItem, name: String) {
        _state.update { it.copy(dialog = BrowserDialog.Rename(item, name)) }
    }

    fun rename(item: FileItem, name: String, overwrite: Boolean = false) {
        val target = fileInTheWay(item, name.trim())
        if (target != null && anyBusy(listOf(target.path))) {
            dismissDialog()
            show(BrowserMessage.InUse)
            return
        }
        if (target != null && !overwrite) {
            _state.update { it.copy(dialog = BrowserDialog.ConfirmRenameOverwrite(item, target.name)) }
            return
        }
        dismissDialog()
        if (!renaming.add(item.path)) return
        clearSelection()
        viewModelScope.launch {
            // Quick renames end before this shows.
            val slow = launch {
                delay(RENAME_NOTICE_MS)
                recomputeBusy()
                show(BrowserMessage.Renaming(item.name))
            }
            val result = try {
                LocalTransfers.holding(listOf(item.path)) { files.rename(item.path, name, overwrite) }
            } finally {
                slow.cancel()
                renaming.remove(item.path)
            }
            result.fold(
                onSuccess = { renamed ->
                    // Another folder may be open by now.
                    if (parentOf(renamed.path) == _state.value.path) {
                        _state.update { it.copy(reveal = renamed.path) }
                        refresh(silent = true)
                    }
                },
                onFailure = {
                    recomputeBusy()
                    show(BrowserMessage.Error(it.message))
                },
            )
        }
    }

    fun requestCompress(paths: List<String>, fallback: String) {
        if (paths.isEmpty()) return
        val s = _state.value
        if (!s.writable) {
            show(BrowserMessage.ReadOnly)
            return
        }
        if (refusedInUse(paths, move = false)) return
        val selected = itemsFor(paths)
        val picked = selected.map { it.name to it.isDirectory }
        val singleRegularFile = selected.size == 1 && !selected[0].isDirectory
        val allRegularFiles = selected.isNotEmpty() && selected.all { !it.isDirectory }
        val singleSourceName = selected.singleOrNull()?.takeIf { !it.isDirectory }?.name
        val folderName = if (s.isVolumeRoot) s.volume?.label.orEmpty() else nameOf(s.path).takeIf { s.path != "/" }.orEmpty()
        val remembered = ArchiveFormat.entries.firstOrNull { it.id == s.settings.lastArchiveFormat } ?: ArchiveFormat.ZIP
        val allowSingle = singleRegularFile || (paths.size > 1 && s.settings.createSeparateArchives && allRegularFiles)
        val initialFormat = if (!remembered.singleFileOnly || allowSingle) remembered else ArchiveFormat.ZIP
        val suggested = if (singleSourceName != null && initialFormat.singleFileOnly) {
            "$singleSourceName${initialFormat.extension}"
        } else {
            swapArchiveExtension(defaultZipName(picked, folderName, fallback), initialFormat)
        }
        _state.update {
            it.copy(
                dialog = BrowserDialog.Compress(
                    sources = paths,
                    suggested = suggested,
                    singleRegularFile = singleRegularFile,
                    allRegularFiles = allRegularFiles,
                    singleSourceName = singleSourceName,
                    initialFormat = initialFormat,
                ),
            )
        }
    }

    fun rememberCompressChoices(after: Boolean, during: Boolean, separate: Boolean) {
        viewModelScope.launch {
            deps.settings.update {
                it.copy(
                    deleteSourceAfterCompress = after,
                    deleteSourceDuringCompress = during && !after,
                    createSeparateArchives = separate,
                )
            }
        }
    }

    fun renameCompress(dialog: BrowserDialog.ConfirmCompressOverwrite) {
        if (dialog.separateArchives && dialog.sources.size > 1) {
            compress(
                sources = dialog.sources,
                name = dialog.name,
                format = dialog.format,
                level = dialog.level,
                password = dialog.password,
                encryption = dialog.encryption,
                deleteSource = dialog.deleteSource,
                separateArchives = true,
                overwrite = false,
                splitBytes = dialog.splitBytes,
                solid = dialog.solid,
            )
            return
        }
        val taken = _state.value.items.mapTo(HashSet()) { it.name.removeSuffix(".001") }
        val candidate = withArchiveExtension(dialog.name, dialog.format)
        val renamed = uniqueName(candidate, taken)
        _state.update {
            it.copy(
                dialog = BrowserDialog.Compress(
                    sources = dialog.sources,
                    suggested = renamed,
                    singleRegularFile = dialog.singleRegularFile,
                    allRegularFiles = dialog.allRegularFiles,
                    singleSourceName = dialog.singleSourceName,
                    initialFormat = dialog.format,
                    initialLevel = dialog.level,
                    initialPassword = dialog.password.orEmpty(),
                    initialEncryption = dialog.encryption,
                    initialDeleteSource = dialog.deleteSource,
                    initialSeparateArchives = false,
                    initialSplitBytes = dialog.splitBytes,
                    initialSolid = dialog.solid,
                ),
            )
        }
    }

    fun compressNameProblem(name: String, format: ArchiveFormat = ArchiveFormat.ZIP): NameProblem? {
        if (name.isBlank()) return NameProblem.EMPTY
        val s = _state.value
        val candidate = withArchiveExtension(name, format)
        val problem = files.nameProblem(s.path, candidate, namesIn(s.path))
        if (problem == NameProblem.EXISTS) {
            val isDir = s.items.any { it.isDirectory && it.name.equals(candidate, ignoreCase = true) }
            return if (isDir) NameProblem.EXISTS else null
        }
        return problem
    }

    fun compress(
        sources: List<String>,
        name: String,
        format: ArchiveFormat = ArchiveFormat.ZIP,
        level: Int = Deflater.DEFAULT_COMPRESSION,
        password: String? = null,
        encryption: ArchiveEncryption = ArchiveEncryption.AES_256,
        deleteSource: Boolean = false,
        separateArchives: Boolean = false,
        overwrite: Boolean? = null,
        splitBytes: Long? = null,
        removeSources: Boolean = false,
        solid: Boolean = false,
    ) {
        val s = _state.value
        val selected = itemsFor(sources)
        val singleRegularFile = selected.size == 1 && !selected[0].isDirectory
        val allRegularFiles = selected.isNotEmpty() && selected.all { !it.isDirectory }
        val singleSourceName = selected.singleOrNull()?.takeIf { !it.isDirectory }?.name
        // An existing name.001 counts as the split name taken.
        val existingFiles = s.items.filter { !it.isDirectory }.mapTo(HashSet()) { item ->
            val lower = item.name.lowercase(Locale.ROOT)
            if (splitBytes != null) lower.removeSuffix(".001") else lower
        }
        val takenAll = s.items.mapTo(HashSet()) { if (splitBytes != null) it.name.removeSuffix(".001") else it.name }
        // Overwrite only replaces files; a folder gets a new name.
        val folderNames = s.items.filter { it.isDirectory }.mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }
        if (separateArchives && sources.size > 1) {
            val byPath = s.items.associateBy { it.path }
            val planned = sources.map { src ->
                val item = byPath[src]
                val srcName = item?.name ?: nameOf(src)
                val isDir = item?.isDirectory == true
                val base = if (format.singleFileOnly || isDir) srcName else stemOf(srcName, isDirectory = false)
                src to withArchiveExtension(base.ifBlank { srcName }, format)
            }
            val collisions = planned.map { it.second }.filter { it.lowercase(Locale.ROOT) in existingFiles }.distinct()
            // Folders deleted as they are packed never replace an archive: free names are used.
            if (overwrite == null && collisions.isNotEmpty() && !removeSources) {
                _state.update {
                    it.copy(
                        dialog = BrowserDialog.ConfirmCompressOverwrite(
                            sources = sources,
                            name = name,
                            format = format,
                            level = level,
                            password = password,
                            encryption = encryption,
                            deleteSource = deleteSource,
                            separateArchives = true,
                            existingNames = collisions,
                            singleRegularFile = singleRegularFile,
                            allRegularFiles = allRegularFiles,
                            singleSourceName = singleSourceName,
                            splitBytes = splitBytes,
                            solid = solid,
                        ),
                    )
                }
                return
            }
            dismissDialog()
            viewModelScope.launch { deps.settings.update { it.copy(lastArchiveFormat = format.id) } }
            val shouldOverwrite = overwrite == true
            val claimed = HashSet<String>()
            for ((src, candidate) in planned) {
                val finalName = if (shouldOverwrite && candidate.lowercase(Locale.ROOT) !in claimed && candidate.lowercase(Locale.ROOT) !in folderNames) {
                    candidate
                } else {
                    uniqueName(candidate, takenAll)
                }
                takenAll += finalName
                claimed += finalName.lowercase(Locale.ROOT)
                val archive = childOf(s.path, finalName)
                enqueue(
                    FileOperation.Compress(
                        sources = listOf(src),
                        zipPath = archive,
                        level = level,
                        format = format,
                        password = password,
                        encryption = encryption,
                        deleteSource = deleteSource && !removeSources,
                        overwrite = shouldOverwrite,
                        splitBytes = splitBytes,
                        removeSources = removeSources,
                        solid = solid,
                    ),
                )
            }
        } else {
            val candidate = withArchiveExtension(name, format)
            val collides = candidate.lowercase(Locale.ROOT) in existingFiles
            // Files that are deleted as they go never replace an archive: a free name is used.
            if (overwrite == null && collides && !removeSources) {
                _state.update {
                    it.copy(
                        dialog = BrowserDialog.ConfirmCompressOverwrite(
                            sources = sources,
                            name = name,
                            format = format,
                            level = level,
                            password = password,
                            encryption = encryption,
                            deleteSource = deleteSource,
                            separateArchives = false,
                            existingNames = listOf(candidate),
                            singleRegularFile = singleRegularFile,
                            allRegularFiles = allRegularFiles,
                            singleSourceName = singleSourceName,
                            splitBytes = splitBytes,
                            solid = solid,
                        ),
                    )
                }
                return
            }
            dismissDialog()
            viewModelScope.launch { deps.settings.update { it.copy(lastArchiveFormat = format.id) } }
            val shouldOverwrite = overwrite == true && collides
            val finalName = if ((collides && !shouldOverwrite) || candidate.lowercase(Locale.ROOT) in folderNames) uniqueName(candidate, takenAll) else candidate
            val archive = childOf(s.path, finalName)
            enqueue(
                FileOperation.Compress(
                    sources = sources,
                    zipPath = archive,
                    level = level,
                    format = format,
                    password = password,
                    encryption = encryption,
                    deleteSource = deleteSource && !removeSources,
                    overwrite = shouldOverwrite,
                    splitBytes = splitBytes,
                    removeSources = removeSources,
                    solid = solid,
                ),
            )
        }
        clearSelection()
    }

    // Archives.

    // Extracts selected archives directly into the current folder.
    fun extractHere(paths: List<String>) {
        extractArchives(paths) { _, folder -> folder }
    }

    // Extracts each selected archive into its own named folder.
    fun extractToFolder(paths: List<String>) {
        extractArchives(paths) { archive, folder -> childOf(folder, archiveFolderName(archive.name)) }
    }

    private fun extractArchives(paths: List<String>, targetFor: (FileItem, String) -> String) {
        if (!deps.engineAvailable) {
            show(BrowserMessage.EngineUnavailable)
            return
        }
        val archives = itemsFor(paths)
        if (archives.isEmpty() || archives.any { !it.isArchive }) return
        val s = _state.value.settings
        val folder = _state.value.path
        var coreCount = 0
        archives.forEach { a ->
            val target = targetFor(a, folder)
            if (Archives.isExtraArchive(a.name)) {
                enqueue(FileOperation.ExtractExtra(a.path, target))
            } else if (RootAccess.neededToExtract(a.path, target)) {
                enqueue(FileOperation.ExtractExtra(a.path, target, whole = true))
            } else {
                coreCount++
                mineTasks += deps.tasks.submit(
                    TaskRequest.Extract(
                        archive = a.path,
                        output = target,
                        keepFree = s.keepFree,
                        verifyFirst = s.verifyFirst,
                        keepArchive = s.keepArchive,
                        password = null,
                        here = false,
                    ),
                    a.name,
                )
            }
        }
        clearSelection()
        if (coreCount > 0) show(BrowserMessage.ExtractStarted(coreCount))
    }

    // Opens the folder picker to choose where selected archives are extracted.
    fun requestExtractTo(paths: List<String>, start: String?) {
        if (!deps.engineAvailable) {
            show(BrowserMessage.EngineUnavailable)
            return
        }
        val archives = itemsFor(paths)
        if (archives.isEmpty() || archives.any { !it.isArchive }) return
        val begin = start ?: _state.value.path
        _state.update { it.copy(dialog = BrowserDialog.PickExtractDestination(archives.map { a -> a.path }, begin)) }
    }

    // Extracts selected archives into a chosen destination folder.
    fun extractTo(paths: List<String>, destination: String) {
        dismissDialog()
        if (!deps.engineAvailable) {
            show(BrowserMessage.EngineUnavailable)
            return
        }
        val archives = itemsFor(paths).ifEmpty {
            paths.mapNotNull { p ->
                val n = nameOf(p)
                if (Archives.isArchive(n)) FileItem(p, n, false, 0, 0, false, false, true, true, io.github.xnick417x.hatch.files.FileKind.ARCHIVE) else null
            }
        }
        if (archives.isEmpty()) return
        val s = _state.value.settings
        var coreCount = 0
        // Parts of one export hold the same files; those are kept once.
        val merge = archives.size > 1
        archives.forEach { a ->
            if (Archives.isExtraArchive(a.name)) {
                enqueue(FileOperation.ExtractExtra(a.path, destination))
            } else if (RootAccess.neededToExtract(a.path, destination)) {
                enqueue(FileOperation.ExtractExtra(a.path, destination, whole = true))
            } else {
                coreCount++
                mineTasks += deps.tasks.submit(
                    TaskRequest.Extract(
                        archive = a.path,
                        output = destination,
                        keepFree = s.keepFree,
                        verifyFirst = s.verifyFirst,
                        keepArchive = s.keepArchive,
                        password = null,
                        here = false,
                        merge = merge,
                    ),
                    a.name,
                )
            }
        }
        clearSelection()
        if (coreCount > 0) show(BrowserMessage.ExtractStarted(coreCount))
    }

    // Other actions.

    fun bookmark(p: String) {
        val s = _state.value
        val v = volumes.volumeOf(p)
        val label = if (v != null && v.path == p) v.label else nameOf(p)
        val isFile = s.items.firstOrNull { it.path == p }?.isDirectory == false
        viewModelScope.launch {
            deps.places.addBookmark(Bookmark(p, label, isFile = isFile))
            show(BrowserMessage.Bookmarked(label))
        }
        if (s.selecting) clearSelection()
    }

    fun showProperties(paths: List<String>) {
        if (paths.isEmpty()) return
        _state.update { it.copy(dialog = BrowserDialog.Properties(paths)) }
        properties.show(paths)
    }

    fun dismissDialog() {
        when (_state.value.dialog) {
            is BrowserDialog.Properties -> properties.close()
            is BrowserDialog.Delete -> countJob?.cancel()
            else -> Unit
        }
        if (_state.value.dialog != null) _state.update { it.copy(dialog = null) }
    }

    fun cancelOperation(id: Long) = operations.cancel(id)

    fun setSort(order: SortOrder) = updateSettings { it.copy(sort = order) }

    fun setViewMode(mode: ViewMode) = updateSettings { it.copy(viewMode = mode) }

    fun setListSize(size: Int) = updateSettings { it.copy(listSize = size.coerceIn(0, 3)) }

    fun setGridSize(size: Int) = updateSettings { it.copy(gridSize = size.coerceIn(0, 3)) }

    fun setShowHidden(show: Boolean) = updateSettings { it.copy(showHidden = show) }

    private fun updateSettings(f: (Settings) -> Settings) {
        viewModelScope.launch { deps.settings.update(f) }
    }

    // Results.

    private fun enqueue(op: FileOperation) {
        mine += operations.enqueue(op)
    }

    private fun onFinished(op: OperationState) {
        if (touches(op.operation, _state.value.path)) refresh(silent = true)
        // A whole archive starts on its own screen, which returns here at once.
        val whole = (op.operation as? FileOperation.ExtractExtra)?.whole == true && touches(op.operation, _state.value.path)
        if (!mine.remove(op.id) && !whole) return
        val kind = op.operation.kind
        val message = when (op.status) {
            OperationStatus.DONE -> when (val o = op.operation) {
                is FileOperation.Trash -> BrowserMessage.Trashed(o.paths.size, o.paths)
                is FileOperation.Compress -> if (o.resume == PackResume.RESTORE) BrowserMessage.Done(kind, 1) else BrowserMessage.Compressed(o.resultPath())
                else -> BrowserMessage.Done(kind, o.itemCount)
            }
            OperationStatus.FAILED ->
                if (op.errors.isNotEmpty()) BrowserMessage.PartlyFailed(kind, op.errors) else BrowserMessage.Failed(kind, op.message)
            OperationStatus.CANCELLED -> BrowserMessage.Cancelled(kind)
            else -> null
        }
        message?.let(::show)
    }

    // The snackbar's action button was pressed for [message].
    fun onMessageAction(message: BrowserMessage) {
        when (message) {
            is BrowserMessage.NoAppToOpen -> openWithAnyType(message.path)
            is BrowserMessage.Trashed -> undoTrash(message.paths)
            is BrowserMessage.Compressed -> {
                val folder = parentOf(message.zipPath) ?: return
                navigate(folder)
                _state.update { it.copy(reveal = message.zipPath) }
            }
            is BrowserMessage.Extracted -> {
                val parent = parentOf(message.folder)
                if (parent == null) {
                    navigate(message.folder)
                } else {
                    navigate(parent)
                    _state.update { it.copy(reveal = message.folder) }
                }
            }
            is BrowserMessage.PartlyFailed ->
                _state.update { it.copy(dialog = BrowserDialog.ErrorDetails(message.kind, message.errors)) }
            else -> Unit
        }
    }

    // The snackbar's second action was pressed.
    fun onMessageSecondaryAction(message: BrowserMessage) {
        when (message) {
            is BrowserMessage.Compressed -> openArchive(message.zipPath)
            is BrowserMessage.Extracted -> navigate(message.folder)
            else -> Unit
        }
    }

    // Open when done already opens it, so skip the banner.
    private fun onTaskFinished(event: TaskEvent) {
        val task = event.task
        if (!mineTasks.remove(task.id)) return
        val output = task.output ?: return
        if (task.phase != TaskPhase.EXTRACTED || _state.value.settings.openWhenDone) return
        show(BrowserMessage.Extracted(output))
    }

    private fun show(message: BrowserMessage) {
        _effects.trySend(BrowserEffect.Show(message))
    }

    companion object {
        // Not "path": the route stores its own "path" in saved state.
        const val KEY_PATH = "browser_path"
        const val KEY_EXTERNAL = "browser_external_path"
        const val KEY_REQUEST = "browser_open_request"
    }
}

// How long an item found by Go to location stays tinted.
private const val HIGHLIGHT_MILLIS = 1_500L

// A rename still running after this says so.
private const val RENAME_NOTICE_MS = 400L

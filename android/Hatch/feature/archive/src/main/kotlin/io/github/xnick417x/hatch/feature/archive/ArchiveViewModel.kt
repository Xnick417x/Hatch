package io.github.xnick417x.hatch.feature.archive

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.SettingsRepository
import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.ArchivePick
import io.github.xnick417x.hatch.engine.ArchiveRepository
import io.github.xnick417x.hatch.engine.ArchiveSession
import io.github.xnick417x.hatch.engine.ArchiveState
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.ErrorKind
import io.github.xnick417x.hatch.engine.OpenResult
import io.github.xnick417x.hatch.engine.StreamLayer
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.engine.ZipChanges
import io.github.xnick417x.hatch.files.ArchivePicks
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.NaturalOrder
import io.github.xnick417x.hatch.files.RootAccess
import io.github.xnick417x.hatch.files.freeTargets
import io.github.xnick417x.hatch.files.outermost
import io.github.xnick417x.hatch.files.safeEntryName
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// One archive: open, browse and extract; closed before tasks run.
class ArchiveViewModel(
    private val savedState: SavedStateHandle,
    private val archives: ArchiveRepository,
    private val tasks: TaskRepository,
    private val settings: SettingsRepository,
    private val places: PlacesRepository,
    // Set when the native engine failed to load: nothing can be opened.
    private val engineUnavailable: Boolean = false,
    private val engineProblem: String? = null,
    private val debounceMillis: Long = DEBOUNCE_MILLIS,
) : ViewModel() {

    private val path: String = checkNotNull(savedState.get<String>(KEY_PATH)) { "ArchiveViewModel needs a path" }

    private val _state = MutableStateFlow(
        ArchiveUiState(
            path = path,
            title = path.substringAfterLast('/').ifEmpty { path },
            status = if (engineUnavailable) ArchiveStatus.Unavailable(engineProblem) else ArchiveStatus.Opening(),
            contents = ContentsState(dir = savedState[KEY_DIR] ?: ""),
            search = SearchState(
                active = savedState[KEY_SEARCHING] ?: false,
                query = savedState[KEY_QUERY] ?: "",
            ),
        ),
    )
    val state: StateFlow<ArchiveUiState> = _state.asStateFlow()

    private val _effects = Channel<ArchiveEffect>(Channel.BUFFERED)
    val effects: Flow<ArchiveEffect> = _effects.receiveAsFlow()

    private var session: ArchiveSession? = null

    // A password never goes into saved state.
    private var password: String? = null

    // Picked when the guessed encoding shows the names garbled.
    private var names: String? = null
    private var located: String? = null
    private var currentSettings: Settings? = null

    // The task this screen saw running, to know how it ended.
    private var watchedTask: Long? = null
    private var watchedSeen = false

    // Off screen but kept: the session reopens when it returns.
    private var visible = true
    private var reopenWhenShown = false

    private var openJob: Job? = null
    // Asked to open while an open runs: once it ends, open again with new inputs.
    private var reopenAfter = false
    private var listJob: Job? = null
    private var searchJob: Job? = null
    private var planJob: Job? = null
    private var insideJob: Job? = null
    private var plannedFor: PlanInput? = null

    // This screen's own file previews, removed when it closes.
    private val previewDirs = java.util.concurrent.CopyOnWriteArrayList<File>()

    // What "beside the archive" creates, once the top is listed.
    private var hereResult: String? = null

    // A compressed file opens as its layer until the inner tar is opened.
    private var layer: StreamLayer? = null
    private var layerChecked = false
    private var layerOpened: Boolean = savedState[KEY_LAYER_OPEN] ?: false

    private data class PlanInput(val output: String, val keepArchive: Boolean, val keepFree: Long)

    init {
        if (!engineUnavailable) {
            viewModelScope.launch {
                settings.settings.collect { s ->
                    currentSettings = s
                    refreshOptions()
                }
            }
            viewModelScope.launch { tasks.tasks.collect(::onTasks) }
            open()
        }
    }

    // Opening

    private fun open() {
        if (engineUnavailable || editing != null) return
        if (openJob?.isActive == true) {
            reopenAfter = true
            return
        }
        reopenAfter = false
        openJob = viewModelScope.launch {
            closeSession()
            // While a task runs the screen keeps showing it; the check below decides.
            _state.update { if (it.status is ArchiveStatus.Busy) it else it.copy(status = ArchiveStatus.Opening(), passwordDraft = "") }
            if (located == null) located = archives.locate(path).getOrNull()?.primary
            if (activeTask(tasks.tasks.value) != null) {
                onTasks(tasks.tasks.value)
                return@launch
            }
            if (!layerChecked) {
                layer = archives.sniffLayer(path)?.takeIf { showsAsLayer(path) }
                layerChecked = true
            }
            val shown = layer
            if (shown != null && !layerOpened) {
                _state.update { it.copy(status = ArchiveStatus.Layer(shown)) }
                return@launch
            }
            if (shown != null) _state.update { it.copy(layerBack = true) }
            val result = archives.openNamed(path, password, names) { done, total ->
                if (total > 0) {
                    val fraction = (done.toFloat() / total).coerceIn(0f, 1f)
                    _state.update { s -> if (s.status is ArchiveStatus.Opening) s.copy(status = ArchiveStatus.Opening(fraction)) else s }
                }
            }
            when (result) {
                is OpenResult.Opened -> {
                    // A task may have started for this archive while it was being read.
                    if (!isActive) {
                        result.session.close()
                    } else if (activeTask(tasks.tasks.value) != null) {
                        result.session.close()
                        onTasks(tasks.tasks.value)
                    } else if (!visible) {
                        result.session.close()
                        reopenWhenShown = true
                    } else {
                        session = result.session
                        onOpened(result.session)
                    }
                }
                OpenResult.PasswordNeeded -> _state.update { it.copy(status = ArchiveStatus.Password(wrong = false)) }
                OpenResult.WrongPassword -> _state.update { it.copy(status = ArchiveStatus.Password(wrong = true)) }
                is OpenResult.Failed -> _state.update {
                    it.copy(
                        status = ArchiveStatus.Failed(
                            kind = result.kind,
                            message = result.message,
                            needsRarBuild = result.kind == ErrorKind.UNSUPPORTED && !archives.info.rar &&
                                path.lowercase(Locale.ROOT).endsWith(".rar"),
                            detail = result.detail,
                        ),
                    )
                }
            }
        }
        openJob?.invokeOnCompletion { cause ->
            if (cause == null) viewModelScope.launch { if (reopenAfter) open() }
        }
    }

    private fun onOpened(opened: ArchiveSession) {
        val info = opened.info
        if (info.password != null) password = info.password
        _state.update {
            it.copy(
                status = ArchiveStatus.Ready,
                info = info,
                title = info.shownName,
                passwordDraft = "",
                starting = false,
            )
        }
        plannedFor = null
        hereResult = null
        refreshOptions()
        // A folder remembered from before a pause may be fully extracted by now.
        loadDir(_state.value.contents.dir, fallBackToTop = true)
        if (info.singleRoot) {
            viewModelScope.launch {
                val root = opened.list("").getOrNull()?.singleOrNull() ?: return@launch
                if (session !== opened) return@launch
                hereResult = joinPath(shizukuHome()?.path ?: info.hereOutput, root.name)
                _state.update { s -> s.copy(options = s.options?.copy(hereResult = hereResult)) }
            }
        }
        val query = _state.value.search.query
        if (_state.value.search.active && query.isNotBlank()) runSearch(query, immediately = true)
    }

    // Opens the tar inside the layer, as this screen's contents.
    fun openLayer() {
        if (layer?.opensHere != true) return
        layerOpened = true
        savedState[KEY_LAYER_OPEN] = true
        _state.update { it.copy(layerBack = true) }
        open()
    }

    // Back from the inner tar's top to the layer.
    fun backToLayer() {
        val shown = layer ?: return
        openJob?.cancel()
        closeSession()
        layerOpened = false
        savedState[KEY_LAYER_OPEN] = false
        _state.update {
            it.copy(
                status = ArchiveStatus.Layer(shown),
                contents = ContentsState(),
                search = SearchState(),
                layerBack = false,
            )
        }
    }

    fun retry() {
        if (_state.value.status is ArchiveStatus.Failed) open()
    }

    // A known one-file name goes to the engine, which can pause and shrink it; false if not.
    fun extractSingle(folder: String): Boolean {
        if (!Archives.isSingleStream(File(path).name)) return false
        // A second tap while the first starts is ignored, not queued twice.
        if (_state.value.starting) return true
        // The screen sends it to file operations instead, which can use Shizuku.
        if (needsShizuku(folder)) return false
        val s = currentSettings ?: return false
        val request = TaskRequest.Extract(
            archive = path,
            output = folder,
            keepFree = s.keepFree,
            verifyFirst = s.verifyFirst,
            keepArchive = s.keepArchive,
            password = null,
            here = false,
        )
        submit(request, File(path).name, recordRecent = false, landing = folder)
        return true
    }

    // Reopens a fresh ZIP reading its names as [encoding], e.g. "cp932".
    fun setNameEncoding(encoding: String) {
        val info = _state.value.info ?: return
        if (info.state != ArchiveState.FRESH || encoding == info.nameEncoding) return
        names = encoding
        open()
    }

    fun onPasswordChange(text: String) {
        _state.update { it.copy(passwordDraft = text) }
    }

    fun submitPassword() {
        val draft = _state.value.passwordDraft
        if (draft.isEmpty() || _state.value.status !is ArchiveStatus.Password) return
        password = draft
        open()
    }

    fun cancelPassword() {
        _effects.trySend(ArchiveEffect.Close)
    }

    // All files access came or went; a failed open is tried again once it is back.
    fun onAccessChanged(granted: Boolean) {
        val before = _state.value.hasAccess
        _state.update { it.copy(hasAccess = granted) }
        if (granted && !before) retry()
    }

    // Browsing

    fun openDir(dir: String) {
        val clean = dir.trim('/')
        savedState[KEY_DIR] = clean
        loadDir(clean)
    }

    // Back goes up a folder; false at the top.
    fun up(): Boolean {
        val dir = _state.value.contents.dir
        if (dir.isEmpty()) return false
        openDir(dir.substringBeforeLast('/', ""))
        return true
    }

    fun reloadDir() = loadDir(_state.value.contents.dir)

    private fun loadDir(dir: String, fallBackToTop: Boolean = false) {
        listJob?.cancel()
        _state.update { it.copy(contents = ContentsState(dir = dir, entries = null), selection = emptyList()) }
        val s = session ?: return
        listJob = viewModelScope.launch {
            s.list(dir).fold(
                onSuccess = { list ->
                    _state.update { it.copy(contents = ContentsState(dir = dir, entries = list.sortedWith(entryOrder))) }
                },
                onFailure = { e ->
                    if (fallBackToTop && dir.isNotEmpty()) {
                        savedState[KEY_DIR] = ""
                        loadDir("")
                    } else {
                        _state.update { it.copy(contents = ContentsState(dir = dir, error = e.message.orEmpty())) }
                    }
                },
            )
        }
    }

    fun setSearchActive(active: Boolean) {
        savedState[KEY_SEARCHING] = active
        if (!active) {
            searchJob?.cancel()
            savedState[KEY_QUERY] = ""
            _state.update { it.copy(search = SearchState(), selection = emptyList()) }
        } else {
            _state.update { it.copy(search = it.search.copy(active = true), selection = emptyList()) }
        }
    }

    fun onQueryChange(query: String) {
        savedState[KEY_QUERY] = query
        _state.update { it.copy(search = it.search.copy(query = query)) }
        runSearch(query, immediately = false)
    }

    private fun runSearch(query: String, immediately: Boolean) {
        searchJob?.cancel()
        val q = query.trim()
        if (q.isEmpty()) {
            _state.update { it.copy(search = it.search.copy(results = null, running = false, error = null)) }
            return
        }
        _state.update { it.copy(search = it.search.copy(running = true, error = null)) }
        searchJob = viewModelScope.launch {
            if (!immediately) delay(debounceMillis)
            val s = session ?: run {
                _state.update { it.copy(search = it.search.copy(running = false)) }
                return@launch
            }
            s.search(q, SEARCH_LIMIT).fold(
                onSuccess = { found -> _state.update { it.copy(search = it.search.copy(results = found, running = false)) } },
                onFailure = { e -> _state.update { it.copy(search = it.search.copy(running = false, error = e.message.orEmpty())) } },
            )
        }
    }

    // A folder found by search opens; a file shows the folder it is in.
    fun openResult(entry: ArchiveEntry) {
        val target = if (entry.dir) entry.path else entry.path.substringBeforeLast('/', "")
        setSearchActive(false)
        openDir(target)
    }

    fun openEntry(entry: ArchiveEntry, cacheDir: File, openAsText: Boolean = false) {
        if (entry.dir || entry.link) return
        val s = session ?: return
        if (_state.value.extractingEntry != null) return
        viewModelScope.launch {
            _state.update { it.copy(extractingEntry = entry.name) }
            // Each preview gets its own folder, cleared when this screen closes.
            val dir = File(cacheDir, "archive_preview/${java.util.UUID.randomUUID()}").apply { mkdirs() }
            previewDirs += dir
            val dest = File(dir, safeEntryName(entry.name))
            val result = s.extractEntry(entry.path, dest.path)
            _state.update { it.copy(extractingEntry = null) }
            result.fold(
                onSuccess = { _effects.send(ArchiveEffect.OpenFile(dest.path, entry.name, openAsText)) },
                onFailure = { _effects.send(it.message?.let(ArchiveEffect::Message) ?: ArchiveEffect.MessageId(R.string.archive_open_entry_failed, entry.name)) },
            )
        }
    }

    fun lookInside(entry: ArchiveEntry) {
        val s = session ?: return
        insideJob?.cancel()
        _state.update { it.copy(inside = InsideState(entry.name)) }
        insideJob = viewModelScope.launch {
            val result = s.lookInside(entry.path)
            _state.update {
                it.copy(inside = InsideState(entry.name, result.getOrNull(), result.exceptionOrNull()?.let { e -> e.message.orEmpty() }))
            }
        }
    }

    fun closeInside() {
        insideJob?.cancel()
        _state.update { it.copy(inside = null) }
    }

    // Changing a ZIP

    // The edit running, during which the archive stays closed.
    var editing: Long? = null
        private set

    fun edit(changes: ZipChanges, enqueue: (FileOperation) -> Long) {
        val info = _state.value.info?.takeIf { _state.value.canEdit } ?: return
        closeSession()
        _state.update { it.copy(status = ArchiveStatus.Opening(), selection = emptyList()) }
        editing = enqueue(FileOperation.EditZip(info.primary, info.password ?: password, changes))
    }

    fun onEditFinished() {
        editing = null
        if (visible) open() else reopenWhenShown = true
    }

    // Selecting

    fun toggleSelected(entry: ArchiveEntry) {
        if (entry.link) return
        _state.update { st ->
            val without = st.selection.filter { it.path != entry.path }
            st.copy(selection = if (without.size < st.selection.size) without else st.selection + entry)
        }
    }

    // What can be picked in the list: the open folder, or the search's results.
    private fun selectable(st: ArchiveUiState): List<ArchiveEntry> {
        val shown = if (st.search.active && st.search.query.isNotBlank()) st.search.results else st.contents.entries
        return shown.orEmpty().filter { !it.link }.distinctBy { it.path }
    }

    fun selectAll() = _state.update { it.copy(selection = selectable(it)) }

    fun invertSelection() = _state.update { st ->
        val picked = st.selection.mapTo(HashSet()) { it.path }
        st.copy(selection = selectable(st).filter { it.path !in picked })
    }

    // The items to copy or extract; a task reads the archive again for them.
    fun picksOf(entries: List<ArchiveEntry>): ArchivePicks? {
        val items = outermost(entries.filter { !it.link })
        val info = _state.value.info ?: return null
        return if (items.isEmpty()) null else ArchivePicks(info.primary, info.password ?: password, names, items)
    }

    // Shares files through a copy; the other app may read it after this screen closes.
    fun share(entries: List<ArchiveEntry>, cacheDir: File) {
        val files = entries.filter { !it.link && !it.dir }.distinctBy { it.path }
        val s = session ?: return
        if (files.isEmpty() || _state.value.extractingEntry != null) return
        viewModelScope.launch {
            _state.update { it.copy(extractingEntry = files.first().name) }
            val root = File(cacheDir, "archive_share")
            val dir = File(root, java.util.UUID.randomUUID().toString())
            val result = withContext(Dispatchers.IO) {
                // Older shares go after an hour; a recent one may still be read.
                val old = System.currentTimeMillis() - 3_600_000
                root.listFiles()?.filter { it.lastModified() < old }?.forEach { it.deleteRecursively() }
                dir.mkdirs()
                writeFiles(s, files, dir)
            }
            _state.update { it.copy(extractingEntry = null) }
            result.fold(
                onSuccess = { made -> _effects.send(ArchiveEffect.Share(made.map { it.path })) },
                onFailure = { _effects.send(it.message?.let(ArchiveEffect::Message) ?: ArchiveEffect.MessageId(R.string.archive_read_files_failed)) },
            )
        }
    }

    fun clearSelection() = _state.update { if (it.selection.isEmpty()) it else it.copy(selection = emptyList()) }

    // Writes the files into [dir], each under a name nothing there has.
    private suspend fun writeFiles(s: ArchiveSession, files: List<ArchiveEntry>, dir: File): Result<List<File>> {
        val targets = freeTargets(files, dir)
        val only = files.singleOrNull()
        val result = if (only == null) {
            s.extractSelected(files.mapIndexed { i, it -> ArchivePick(it.path, targets[i].path) })
        } else {
            s.extractEntry(only.path, targets[0].path)
        }
        return result.map { targets }
    }

    // Extract options

    fun setDestination(destination: Destination) {
        val opts = _state.value.options ?: return
        if (destination == Destination.HERE && !opts.hereAvailable) return
        if (destination == Destination.CUSTOM && opts.customFolder == null) return
        savedState[KEY_DESTINATION] = destination.name
        refreshOptions()
    }

    fun chooseFolder(folder: String) {
        savedState[KEY_FOLDER] = folder.trimEnd('/').ifEmpty { "/" }
        savedState[KEY_DESTINATION] = Destination.CUSTOM.name
        refreshOptions()
    }

    // Keep archive is the Settings switch itself.
    fun setKeepArchive(keep: Boolean) {
        if (_state.value.options?.keepForced == true) return
        viewModelScope.launch { runCatching { settings.update { it.copy(keepArchive = keep) } } }
    }

    fun setVerifyFirst(verify: Boolean) {
        savedState[KEY_VERIFY] = verify
        refreshOptions()
    }

    fun acceptOffer(offer: ModeOffer) = setKeepArchive(offer == ModeOffer.KEEP_ARCHIVE)

    fun retryPlan() {
        plannedFor = null
        replan()
    }

    private fun refreshOptions() {
        val s = currentSettings ?: return
        val info = _state.value.info ?: return
        // Extract here is always offered.
        val hereAvailable = true
        // This screen's choice, else the remembered one, else the last one used.
        val custom = (savedState.get<String>(KEY_FOLDER) ?: s.extractFolder ?: s.lastExtractFolder)?.takeIf { File(it).isDirectory || RootAccess.reaches(it) }
        val saved = (savedState.get<String>(KEY_DESTINATION) ?: s.extractDestination ?: s.lastExtractDestination)
            ?.let { n -> Destination.entries.firstOrNull { it.name == n } }
        val destination = when {
            saved == Destination.HERE && hereAvailable -> Destination.HERE
            saved == Destination.CUSTOM && custom != null -> Destination.CUSTOM
            saved == Destination.NEW_FOLDER -> Destination.NEW_FOLDER
            info.singleRoot -> Destination.HERE
            else -> Destination.NEW_FOLDER
        }
        // Extract here: contents straight into the archive's folder.
        val hereOutput = homeOf(info.primary).parent ?: info.output
        val newFolder = shizukuHome()?.let { File(it, File(info.output).name).path } ?: info.output
        val output = when (destination) {
            Destination.HERE -> hereOutput
            Destination.NEW_FOLDER -> newFolder
            Destination.CUSTOM -> custom ?: newFolder
        }
        val forced = info.inPlaceRefusal != null || needsShizuku(output)
        _state.update { st ->
            st.copy(
                options = ExtractOptions(
                    destination = destination,
                    customFolder = custom,
                    hereAvailable = hereAvailable,
                    hereResult = hereResult,
                    hereOutput = hereOutput,
                    newFolder = newFolder,
                    keepArchive = forced || s.keepArchive,
                    keepForced = forced,
                    verifyFirst = savedState.get<Boolean>(KEY_VERIFY) ?: s.verifyFirst,
                    keepFree = s.keepFree,
                    remember = savedState.get<Boolean>(KEY_REMEMBER) ?: (s.extractDestination != null),
                    openWhenDone = savedState.get<Boolean>(KEY_OPEN) ?: s.openWhenDone,
                ),
            )
        }
        replan()
    }

    fun setOpenWhenDone(open: Boolean) {
        savedState[KEY_OPEN] = open
        refreshOptions()
    }

    fun setRemember(remember: Boolean) {
        savedState[KEY_REMEMBER] = remember
        refreshOptions()
    }

    private fun planInput(): PlanInput? {
        val st = _state.value
        val info = st.info ?: return null
        val opts = st.options ?: return null
        return when (info.state) {
            ArchiveState.FRESH -> opts.planOutput?.takeUnless(::needsShizuku)?.let { PlanInput(it, opts.keepArchive, opts.keepFree) }
            // A run that started goes where it started, in the mode it started in.
            ArchiveState.RESUME -> PlanInput(info.output, info.keepsArchive, opts.keepFree)
            // Only the clean up is left; it needs no room.
            ArchiveState.ORPHAN -> null
        }
    }

    private fun replan() {
        val input = planInput()
        if (input == null) {
            planJob?.cancel()
            plannedFor = null
            _state.update { it.copy(plan = PlanState()) }
            return
        }
        if (input == plannedFor) return
        planJob?.cancel()
        // Without a session the plan is worked out when the archive is opened again.
        val s = session ?: run {
            plannedFor = null
            return
        }
        plannedFor = input
        _state.update { it.copy(plan = it.plan.copy(loading = true, error = null)) }
        planJob = viewModelScope.launch {
            delay(debounceMillis)
            s.plan(input.output, input.keepArchive, input.keepFree).fold(
                onSuccess = { p -> _state.update { it.copy(plan = PlanState(plan = p)) } },
                onFailure = { e ->
                    plannedFor = null
                    _state.update { it.copy(plan = PlanState(error = e.message.orEmpty())) }
                },
            )
        }
    }

    // The folder a copy opened through Shizuku came from, or null.
    private fun shizukuHome(): File? = RootAccess.originOf(path)?.let { File(it).parentFile }

    private fun needsShizuku(output: String): Boolean =
        RootAccess.originOf(path) != null || RootAccess.neededToExtract(path, output)

    // Starting tasks

    // Extract, Continue or Finish, depending on how far the archive got.
    fun start() {
        val st = _state.value
        val info = st.info ?: return
        if (session == null || st.startBlock != null) return
        val opts = st.options ?: return
        val request = when (info.state) {
            ArchiveState.FRESH -> TaskRequest.Extract(
                archive = info.primary,
                // Null with here set lets the engine put a one-folder archive next to itself.
                output = when (opts.destination) {
                    Destination.HERE -> opts.hereOutput
                    Destination.NEW_FOLDER -> opts.newFolder
                    Destination.CUSTOM -> opts.customFolder ?: return
                },
                keepFree = opts.keepFree,
                verifyFirst = opts.verifyFirst,
                keepArchive = opts.keepArchive,
                password = info.password ?: password,
                here = false,
                writes = null,
                nameEncoding = names,
            )
            ArchiveState.RESUME, ArchiveState.ORPHAN -> TaskRequest.Extract(
                archive = info.primary,
                output = info.output,
                keepFree = opts.keepFree,
                verifyFirst = opts.verifyFirst,
                keepArchive = info.keepsArchive,
                password = info.password ?: password,
                here = false,
            )
        }
        // One write, finished even when the screen closes at once.
        if (info.state == ArchiveState.FRESH) {
            viewModelScope.launch(kotlinx.coroutines.NonCancellable) {
                runCatching {
                    settings.update {
                        val last = it.copy(
                            lastExtractDestination = opts.destination.name,
                            lastExtractFolder = opts.customFolder ?: it.lastExtractFolder,
                        )
                        when {
                            opts.remember -> last.copy(
                                extractDestination = opts.destination.name,
                                extractFolder = opts.customFolder,
                                keepArchive = if (opts.keepForced) it.keepArchive else opts.keepArchive,
                                openWhenDone = opts.openWhenDone,
                            )
                            // Unticking Remember and extracting forgets the remembered choice too.
                            it.extractDestination != null -> last.copy(extractDestination = null, extractFolder = null)
                            else -> last
                        }
                    }
                }
            }
        }
        // Opens the output only if asked; else Settings decides.
        if (info.state == ArchiveState.FRESH) io.github.xnick417x.hatch.engine.OpenWhenDone.set(info.primary, opts.openWhenDone)
        val landing = homeOf(info.primary).parent ?: info.output
        val output = request.output
        if (info.state == ArchiveState.FRESH && output != null && needsShizuku(output)) {
            closeSession()
            val operation = FileOperation.ExtractExtra(info.primary, output, whole = true, password = request.password, names = names)
            _effects.trySend(ArchiveEffect.ExtractViaShizuku(operation, landing))
            return
        }
        submit(request, info.shownName, recordRecent = true, landing = landing)
    }

    // Extracts at once with remembered choices; false opens the panel.
    fun extractRemembered(): Boolean {
        val st = _state.value
        if (currentSettings?.extractDestination == null || st.info?.state != ArchiveState.FRESH) return false
        if (st.options == null || st.plan.plan == null || st.startBlock != null) return false
        start()
        return true
    }

    fun test() {
        val st = _state.value
        val info = st.info ?: return
        if (session == null || st.testBlock != null || info.state != ArchiveState.FRESH) return
        if (st.testResult == TestResult.Passed) return
        _state.update { it.copy(testResult = null) }
        // A test stays here and shows its result on the button.
        submit(TaskRequest.Test(archive = info.primary, password = info.password ?: password), info.shownName, recordRecent = false, showTasks = false)
    }

    // Makes a half-extracted archive whole; confirmed first.
    fun restore() {
        val st = _state.value
        val info = st.info ?: return
        if (session == null || st.testBlock != null || info.state != ArchiveState.RESUME) return
        submit(TaskRequest.Restore(archive = info.primary, password = info.password), info.shownName, recordRecent = false)
    }

    private fun submit(request: TaskRequest, name: String, recordRecent: Boolean, landing: String? = null, showTasks: Boolean = true) {
        _state.update { it.copy(starting = true) }
        // This screen's handle must close before the task opens it.
        closeSession()
        viewModelScope.launch {
            // Leaving the screen at once must not drop the task.
            val id = withContext(NonCancellable) {
                if (recordRecent) runCatching { places.recordRecent(path, true) }
                tasks.submit(request, name)
            }
            // Followed from the start, so a quick task still reports.
            watchedTask = id
            watchedSeen = false
            onTasks(tasks.tasks.value)
            // Extraction returns to the folder; test or restore shows tasks.
            when {
                landing != null -> _effects.send(ArchiveEffect.OpenFolder(landing))
                showTasks -> _effects.send(ArchiveEffect.OpenTask(id))
            }
        }
    }

    // Tasks running for this archive

    fun pauseTask() {
        val task = (_state.value.status as? ArchiveStatus.Busy)?.task ?: return
        tasks.pause(task.id)
    }

    fun openTask() {
        val task = (_state.value.status as? ArchiveStatus.Busy)?.task ?: return
        _effects.trySend(ArchiveEffect.OpenTask(task.id))
    }

    private fun keys(): Set<String> = setOfNotNull(path, located, _state.value.info?.primary)

    private fun activeTask(list: List<TaskState>): TaskState? {
        val keys = keys()
        return list.firstOrNull { it.phase.isActive && it.request.archive in keys }
    }

    private fun onTasks(list: List<TaskState>) {
        val active = activeTask(list)
        if (active != null) {
            watchedTask = active.id
            watchedSeen = true
            if (session != null) closeSession()
            _state.update { it.copy(status = ArchiveStatus.Busy(active), starting = false) }
            return
        }
        val watched = watchedTask ?: return
        val ended = list.firstOrNull { it.id == watched }
        if (ended != null) watchedSeen = true
        // Not listed yet: wait for it. Listed once and gone: it was dismissed, so it ended.
        if ((ended == null && !watchedSeen) || ended?.phase?.isActive == true) return
        watchedTask = null
        _state.update { it.copy(starting = false) }
        if (ended != null && ended.request is TaskRequest.Test) {
            when (ended.phase) {
                TaskPhase.TESTED -> _state.update { it.copy(testResult = TestResult.Passed) }
                TaskPhase.FAILED -> _state.update { it.copy(testResult = TestResult.Failed(ended.message)) }
                else -> Unit
            }
        }
        if (ended != null && ended.phase == TaskPhase.EXTRACTED) {
            // An archive extracted in place is gone; there is nothing left to open.
            _state.update { it.copy(status = ArchiveStatus.Extracted(ended.output, ended.keepArchive)) }
        } else {
            // Something changed on disk, so read it again.
            _state.update { it.copy(status = ArchiveStatus.Opening()) }
            if (visible) open() else reopenWhenShown = true
        }
    }

    // The screen left the composition for good, not for a rotation.
    fun onHidden() {
        visible = false
        if (session != null) {
            closeSession()
            reopenWhenShown = true
        }
    }

    fun onShown() {
        if (visible) return
        visible = true
        // A reused screen re-reads the file, which may be new.
        val stale = session == null && watchedTask == null && _state.value.status.let { it is ArchiveStatus.Extracted || it is ArchiveStatus.Failed }
        if (reopenWhenShown || stale) {
            reopenWhenShown = false
            _state.update { if (it.status is ArchiveStatus.Busy) it else it.copy(status = ArchiveStatus.Opening()) }
            open()
        }
    }

    private fun closeSession() {
        listJob?.cancel()
        searchJob?.cancel()
        planJob?.cancel()
        closeInside()
        plannedFor = null
        session?.close()
        session = null
    }

    override fun onCleared() {
        closeSession()
        // Previews may hold decrypted files; none outlive the screen.
        val dirs = previewDirs.toList()
        if (dirs.isNotEmpty()) Thread { dirs.forEach { it.deleteRecursively() } }.start()
        super.onCleared()
    }

    companion object {
        const val KEY_PATH = "archive_path"
        private const val KEY_DIR = "archive_dir"
        private const val KEY_QUERY = "archive_query"
        private const val KEY_SEARCHING = "archive_searching"
        private const val KEY_DESTINATION = "archive_destination"
        private const val KEY_FOLDER = "archive_folder"
        private const val KEY_VERIFY = "archive_verify"
        private const val KEY_REMEMBER = "archive_remember"
        private const val KEY_OPEN = "archive_open_when_done"
        private const val KEY_LAYER_OPEN = "archive_layer_open"

        // Names that say tar (`.tar.xz`, `.tgz`) open straight to their files.
        fun showsAsLayer(path: String): Boolean =
            Archives.formatOf(path.substringAfterLast('/'))?.startsWith("TAR") != true
        const val DEBOUNCE_MILLIS = 300L
        private const val SEARCH_LIMIT = 500

        private val entryOrder = compareBy<ArchiveEntry> { !it.dir }.then { a, b -> NaturalOrder.compare(a.name, b.name) }

        fun joinPath(folder: String, name: String): String = folder.trimEnd('/') + "/" + name
    }
}

// The archive's own place, also when a copy of it is open.
internal fun homeOf(path: String): File = File(RootAccess.originOf(path) ?: path)

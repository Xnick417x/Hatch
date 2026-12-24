package io.github.xnick417x.hatch.feature.home

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.data.AppStorageStore
import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.NetworkServerStore
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.data.Recent
import io.github.xnick417x.hatch.data.RecentsFilter
import io.github.xnick417x.hatch.data.SavedAppStorage
import io.github.xnick417x.hatch.data.SettingsRepository
import io.github.xnick417x.hatch.engine.ArchiveRepository
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.engine.JournalRecord
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.files.AndroidAppStorageRepository
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.NetworkRepository
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.StandardFolder
import io.github.xnick417x.hatch.files.VolumeRepository
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class HomeViewModel(
    private val volumes: VolumeRepository,
    private val places: PlacesRepository,
    private val tasks: TaskRepository,
    private val operations: OperationsRepository,
    private val trash: TrashSource,
    private val archives: ArchiveRepository,
    private val paths: PathChecker = PathChecker.Files,
    private val engineAvailable: Boolean = true,
    private val engineProblem: String? = null,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val settings: SettingsRepository? = null,
    private val appStorageStore: AppStorageStore? = null,
    private val appStorageRepo: AndroidAppStorageRepository? = null,
    private val networkServerStore: NetworkServerStore? = null,
    private val networkRepo: NetworkRepository? = null,
    private val phoneFiles: (RecentsFilter) -> Flow<List<PhoneFile>> = { flowOf(emptyList()) },
) : ViewModel() {

    private data class Places(val bookmarks: List<Bookmark>, val recents: List<Recent>)

    private val placesFlow: Flow<Places> = combine(places.bookmarks, places.recents, ::Places)

    // New files on the phone, read again when Recents is cleared or trimmed.
    private val phoneFlow: Flow<Pair<RecentsFilter, List<PhoneFile>>> = places.recentsFilter
        .distinctUntilChanged()
        .flatMapLatest { f -> phoneFiles(f).distinctUntilChanged().map { f to it } }
        .onStart { emit(RecentsFilter() to emptyList()) }

    private val exists = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val journals = MutableStateFlow<Map<String, JournalRecord?>>(emptyMap())
    private val folders = MutableStateFlow<List<StandardFolder>>(emptyList())
    private val dialog = MutableStateFlow<HomeDialog?>(null)
    private val refreshing = MutableStateFlow(false)
    private val access = MutableStateFlow(true)
    private val attempt = MutableStateFlow(0)
    private val appStorages = MutableStateFlow<List<AppStorageProvider>>(emptyList())
    private val localStorageEnabledFlow: Flow<Boolean> =
        settings?.settings?.map { it.localAppStorage }?.distinctUntilChanged() ?: flowOf(false)
    private val showServersOnHomeFlow: Flow<Boolean> =
        settings?.settings?.map { it.showServersOnHome }?.distinctUntilChanged() ?: flowOf(true)
    private val networkServersFlow: Flow<List<NetworkServer>> =
        networkServerStore?.servers ?: flowOf(emptyList())

    // What Home shows; the passwords would hold up the first screen.
    private val listedServersFlow: Flow<List<NetworkServer>> =
        networkServerStore?.listedServers ?: flowOf(emptyList())
    private val probedServers = java.util.Collections.synchronizedSet(HashSet<String>())

    // Probes run one at a time, so checks can't race.
    private val probeLock = Mutex()
    private var pendingRefreshes = 0
    private val measureJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()

    private val _effects = Channel<HomeEffect>(Channel.BUFFERED)
    val effects: Flow<HomeEffect> = _effects.receiveAsFlow()

    val state: StateFlow<HomeUiState> = attempt
        .flatMapLatest { contentFlow() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState(engineAvailable = engineAvailable, engineProblem = engineProblem))

    private fun contentFlow(): Flow<HomeUiState> {
        val placesState = combine(placesFlow, exists, journals, access, phoneFlow) { p, e, j, a, ph -> PlacesSnapshot(p, e, j, a, ph) }
        val work = combine(tasks.tasks, operations.operations, ::Pair)
        val storage = combine(volumes.volumes, folders, trash.items) { v, f, t -> Triple(v, f, t.size) }
        val net = combine(showServersOnHomeFlow, listedServersFlow, ::Pair)
        val extras = combine(dialog, refreshing, localStorageEnabledFlow, appStorages, net) { d, r, enabled, apps, (showNet, servers) ->
            ExtrasSnapshot(d, r, enabled, apps, showNet, servers)
        }
        return combine(placesState, work, storage, extras) { p, (taskList, ops), (vols, dirs, trashCount), ex ->
            buildHomeState(
                HomeInputs(
                    bookmarks = p.places.bookmarks,
                    recents = p.places.recents,
                    phoneFiles = p.phone.second,
                    recentsFilter = p.phone.first,
                    exists = p.exists,
                    journals = p.journals,
                    hasAccess = p.hasAccess,
                    tasks = taskList,
                    operations = ops,
                    volumes = vols,
                    folders = dirs,
                    trashCount = trashCount,
                    dialog = ex.dialog,
                    refreshing = ex.refreshing,
                    engineAvailable = engineAvailable,
                    engineProblem = engineProblem,
                    localAppStorageEnabled = ex.localAppStorageEnabled,
                    appStorages = ex.appStorages,
                    showNetworkServersOnHome = ex.showNetworkServersOnHome,
                    networkServers = ex.networkServers,
                ),
            )
        }.catch { e ->
            emit(HomeUiState(loading = false, error = HomeError(e.message), engineAvailable = engineAvailable, engineProblem = engineProblem))
        }
    }

    private data class ExtrasSnapshot(
        val dialog: HomeDialog?,
        val refreshing: Boolean,
        val localAppStorageEnabled: Boolean,
        val appStorages: List<AppStorageProvider>,
        val showNetworkServersOnHome: Boolean,
        val networkServers: List<NetworkServer>,
    )

    private data class PlacesSnapshot(
        val places: Places,
        val exists: Map<String, Boolean>,
        val journals: Map<String, JournalRecord?>,
        val hasAccess: Boolean,
        val phone: Pair<RecentsFilter, List<PhoneFile>>,
    )

    init {
        viewModelScope.launch {
            // Restarted on retry, or one failure stops checks for good.
            attempt
                .flatMapLatest { placesFlow.catch { } }
                .collectLatest { probe(it, force = false) }
        }
        viewModelScope.launch {
            // Trash is read once volumes are known, and on card changes.
            volumes.volumes
                .map { list -> list.map { it.path } }
                .distinctUntilChanged()
                .filter { it.isNotEmpty() }
                .collect { refreshTrash() }
        }
        viewModelScope.launch {
            // A finished or restored extraction changes whether its journal is still there.
            tasks.finished.collect { event ->
                val archive = event.task.request.archive
                if (journals.value.containsKey(archive)) {
                    val record = journalOf(archive)
                    journals.update { it + (archive to record) }
                }
            }
        }
        viewModelScope.launch { loadFolders() }
        if (appStorageRepo != null && appStorageStore != null) {
            viewModelScope.launch {
                combine(localStorageEnabledFlow, appStorageStore.folders) { enabled, saved -> enabled to saved }
                    .collectLatest { (_, saved) ->
                        val savedUsage = saved.filter { it.usedBytes >= 0L }.associate { it.uri to it.usedBytes }
                        val list = runCatching {
                            appStorageRepo.discover(saved.map { it.uri to it.label }, savedUsage)
                        }.getOrDefault(emptyList())
                        appStorages.value = list
                        scheduleMeasureAppStorages(list, force = false)
                    }
            }
        }
        if (networkServerStore != null && networkRepo != null) {
            viewModelScope.launch {
                combine(showServersOnHomeFlow, networkServersFlow, ::Pair).collectLatest { (show, list) ->
                    if (show) probeServerSpace(list)
                }
            }
        }
    }

    // A silent server is asked again on refresh or return.
    private fun probeServerSpace(list: List<NetworkServer>) {
        val repo = networkRepo ?: return
        val store = networkServerStore ?: return
        for (srv in list) {
            if (!srv.hasSpace && probedServers.add(srv.id)) {
                viewModelScope.launch(io) {
                    val space = repo.probeSpace(srv).getOrNull()
                    if (space == null) {
                        probedServers.remove(srv.id)
                    } else {
                        runCatching { store.updateSpace(srv.id, space.usedBytes, space.freeBytes, space.totalBytes) }
                    }
                }
            }
        }
    }

    // Called on return, as files may have changed.
    fun onResume() = reload(showIndicator = false)

    // Pull to refresh.
    fun refresh() = reload(showIndicator = true)

    fun retry() {
        attempt.update { it + 1 }
        reload(showIndicator = false)
    }

    fun onAccessChanged(granted: Boolean) {
        val was = access.value
        access.value = granted
        // Checks made without access may have said "missing" for things that are there.
        if (granted && !was) reload(showIndicator = false)
    }

    private fun reload(showIndicator: Boolean) {
        volumes.refresh()
        if (showIndicator) {
            pendingRefreshes++
            refreshing.value = true
        }
        viewModelScope.launch {
            try {
                loadFolders()
                refreshTrash()
                refreshAppStorages(forceMeasure = showIndicator)
                probe(placesFlow.first(), force = true)
                if (showServersOnHomeFlow.first()) probeServerSpace(networkServersFlow.first())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The sections keep what they showed; the flows report real failures.
            } finally {
                if (showIndicator) {
                    pendingRefreshes--
                    refreshing.value = pendingRefreshes > 0
                }
            }
        }
    }

    private suspend fun loadFolders() {
        val found = withContext(io) { runCatching { volumes.standardFolders() }.getOrNull() }
        if (found != null) folders.value = found
    }

    private suspend fun refreshTrash() {
        try {
            trash.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // An unreadable trash folder only means the count is out of date.
        }
    }

    // Checks bookmarks and recents; cached unless forced.
    private suspend fun probe(snapshot: Places, force: Boolean) = probeLock.withLock {
        val wanted = (snapshot.bookmarks.filter { it.isLocal }.map { it.path } + snapshot.recents.map { it.path }).distinct()
        val known = exists.value
        val check = if (force) wanted else wanted.filterNot { it in known }
        if (check.isNotEmpty()) {
            val found = withContext(io) { check.associateWith { path -> runCatching { paths.exists(path) }.getOrDefault(true) } }
            exists.update { current -> (if (force) current.filterKeys { it in wanted || it.startsWith("saf:") } else current) + found }
        }
        // App Storage bookmarks show missing like local ones.
        val repo = appStorageRepo
        val safMarks = snapshot.bookmarks.filter { it.treeUri != null && !it.safTrail.isNullOrEmpty() }
        if (repo != null && safMarks.isNotEmpty()) {
            val safCheck = if (force) safMarks else safMarks.filterNot { it.path in exists.value }
            if (safCheck.isNotEmpty()) {
                val found = withContext(io) {
                    safCheck.associate { b -> b.path to (repo.documentExists(b.treeUri!!, b.safTrail!!.last().documentId) ?: true) }
                }
                exists.update { it + found }
            }
        }
        if (!engineAvailable) return@withLock
        val present = exists.value
        val archivesWanted = snapshot.recents.filter { it.isArchive && present[it.path] != false }.map { it.path }
        val knownJournals = journals.value
        val read = if (force) archivesWanted else archivesWanted.filterNot { it in knownJournals }
        if (read.isNotEmpty() || force) {
            val found = read.associateWith { journalOf(it) }
            journals.update { current -> (if (force) current.filterKeys { it in archivesWanted } else current) + found }
        }
    }

    private suspend fun journalOf(path: String): JournalRecord? = try {
        archives.progressOf(path)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    fun continueTask(id: Long) {
        if (!engineAvailable) return
        tasks.resume(id)
    }

    fun requestRestore(id: Long) {
        if (!engineAvailable) return
        val task = tasks.tasks.value.firstOrNull { it.id == id } ?: return
        if (!task.canRestore) return
        dialog.value = HomeDialog.ConfirmRestore(id, task.name)
    }

    fun confirmRestore() {
        val d = dialog.value as? HomeDialog.ConfirmRestore ?: return
        dialog.value = null
        val started = tasks.restore(d.taskId)
        val message = if (started != null) HomeMessage.RestoreStarted(d.name) else HomeMessage.RestoreNotStarted
        _effects.trySend(HomeEffect.Message(message))
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun requestRenameBookmark(path: String) {
        viewModelScope.launch {
            val bookmark = places.bookmarks.first().firstOrNull { it.path == path } ?: return@launch
            dialog.value = HomeDialog.RenameBookmark(path, bookmark.label.ifBlank { nameOf(path) })
        }
    }

    fun confirmRenameBookmark(label: String) {
        val d = dialog.value as? HomeDialog.RenameBookmark ?: return
        dialog.value = null
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return
        saving { places.renameBookmark(d.path, trimmed) }
    }

    fun removeBookmark(path: String) {
        saving { places.removeBookmark(path) }
    }

    fun moveBookmark(path: String, up: Boolean) {
        viewModelScope.launch {
            val list = places.bookmarks.first()
            val from = list.indexOfFirst { it.path == path }
            if (from < 0) return@launch
            val to = if (up) from - 1 else from + 1
            if (to !in list.indices) return@launch
            saving { places.moveBookmark(from, to) }
        }
    }

    fun removeRecent(path: String) {
        saving { places.removeRecent(path) }
    }

    fun requestClearRecents() {
        dialog.value = HomeDialog.ConfirmClearRecents
    }

    fun confirmClearRecents() {
        if (dialog.value != HomeDialog.ConfirmClearRecents) return
        dialog.value = null
        saving { places.clearRecents() }
    }

    // A full or broken settings store says so instead of closing the app.
    private fun saving(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _effects.send(HomeEffect.Message(HomeMessage.SaveFailed))
            }
        }
    }

    private fun cancelMeasureJobs() {
        measureJobs.values.forEach { it.cancel() }
        measureJobs.clear()
    }

    private suspend fun refreshAppStorages(forceMeasure: Boolean = false) {
        val repo = appStorageRepo ?: return
        val store = appStorageStore ?: return
        if (forceMeasure) {
            cancelMeasureJobs()
            repo.invalidateUsage()
        }
        val saved = runCatching { store.folders.first() }.getOrDefault(emptyList())
        val savedUsage = if (forceMeasure) emptyMap() else saved.filter { it.usedBytes >= 0L }.associate { it.uri to it.usedBytes }
        val list = runCatching { repo.discover(saved.map { it.uri to it.label }, savedUsage) }.getOrDefault(emptyList())
        appStorages.value = list
        scheduleMeasureAppStorages(list, force = forceMeasure)
    }

    // Measures only unmeasured granted folders.
    private fun scheduleMeasureAppStorages(list: List<AppStorageProvider>, force: Boolean) {
        val repo = appStorageRepo ?: return
        val store = appStorageStore
        val targets = list.filter { it.granted && it.treeUri != null && (force || it.measuring) }
        for (target in targets) {
            val uri = target.treeUri ?: continue
            if (!force && measureJobs[uri]?.isActive == true) continue
            measureJobs[uri]?.cancel()
            measureJobs[uri] = viewModelScope.launch(io) {
                val job = coroutineContext[Job]
                val usage = runCatching {
                    repo.measureUsage(uri, target.authority, force = force) { bytesSoFar ->
                        appStorages.update { current ->
                            current.map { item ->
                                if (item.treeUri == uri) item.copy(usedBytes = bytesSoFar, measuring = true) else item
                            }
                        }
                    }
                }.getOrNull()
                // Cancelled by a refresh, which owns the folder now.
                if (job?.isActive != true) return@launch
                appStorages.update { current ->
                    current.map { item ->
                        if (item.treeUri == uri) {
                            item.copy(
                                usedBytes = usage?.usedBytes ?: item.usedBytes,
                                freeBytes = usage?.freeBytes ?: item.freeBytes,
                                totalBytes = usage?.totalBytes ?: item.totalBytes,
                                measuring = false,
                            )
                        } else {
                            item
                        }
                    }
                }
                if (usage != null && usage.usedBytes >= 0L) {
                    runCatching { store?.updateUsage(uri, usage.usedBytes) }
                }
                measureJobs.remove(uri, job)
            }
        }
    }

    // Saves a newly granted folder and opens it at once.
    fun onAppStorageGranted(uri: Uri, fallbackLabel: String?) {
        val repo = appStorageRepo ?: return
        val store = appStorageStore ?: return
        viewModelScope.launch {
            val (label, authority, pkg) = withContext(io) { repo.persistTree(uri, fallbackLabel) }
            if (!repo.isPersisted(uri)) {
                _effects.send(HomeEffect.Message(HomeMessage.AccessNotKept))
                return@launch
            }
            val uriStr = uri.toString()
            measureJobs.remove(uriStr)?.cancel()
            repo.invalidateUsage(uriStr)
            try {
                store.save(SavedAppStorage(uriStr, label, authority, pkg, usedBytes = -1L))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _effects.send(HomeEffect.Message(HomeMessage.SaveFailed))
                return@launch
            }
            refreshAppStorages(forceMeasure = false)
            _effects.send(HomeEffect.OpenAppStorage(uriStr, label))
        }
    }

    // Revokes and removes a saved SAF app storage folder.
    fun removeAppStorage(treeUri: String) {
        val repo = appStorageRepo ?: return
        val store = appStorageStore ?: return
        viewModelScope.launch {
            measureJobs.remove(treeUri)?.cancel()
            withContext(io) {
                repo.revokeTree(treeUri)
                repo.invalidateUsage(treeUri)
            }
            store.remove(treeUri)
            refreshAppStorages(forceMeasure = false)
        }
    }

    // Refreshes cached remote disk usage for a configured server shown on Home.
    fun refreshNetworkServer(serverId: String) {
        val store = networkServerStore ?: return
        val repo = networkRepo ?: return
        viewModelScope.launch(io) {
            val srv = runCatching { store.servers.first() }.getOrDefault(emptyList()).firstOrNull { it.id == serverId } ?: return@launch
            repo.probeSpace(srv).getOrNull()?.let { space ->
                store.updateSpace(srv.id, space.usedBytes, space.freeBytes, space.totalBytes)
            }
        }
    }

    // Removes a configured network server directly from Home.
    fun removeNetworkServer(serverId: String) {
        val store = networkServerStore ?: return
        probedServers.remove(serverId)
        saving { store.remove(serverId) }
    }

    fun openBookmark(path: String) {
        viewModelScope.launch {
            val bookmark = places.bookmarks.first().firstOrNull { it.path == path } ?: Bookmark(path, "")
            val serverId = bookmark.serverId
            val treeUri = bookmark.treeUri
            when {
                serverId != null -> _effects.send(HomeEffect.OpenServerFolder(serverId, bookmark.remotePath ?: "/", bookmark.isFile))
                treeUri != null -> _effects.send(
                    HomeEffect.OpenAppStorageFolder(
                        treeUri,
                        bookmark.appLabel.orEmpty(),
                        bookmark.safTrail.orEmpty().map { it.documentId to it.name },
                        bookmark.isFile,
                    ),
                )
                // App bundles open their installer, so go via the folder.
                bookmark.isFile && Archives.canOpenAsArchive(nameOf(path)) && !isAppBundle(path) -> openPath(path, isArchive = true)
                bookmark.isFile -> openPath(path, isArchive = false, isFile = true)
                else -> openPath(path, isArchive = false)
            }
        }
    }

    fun openRecent(path: String, isArchive: Boolean, isFile: Boolean = false) {
        if (isFile && !isArchive) saving { places.recordOpenedFile(path) }
        openPath(path, isArchive, isFile)
    }

    // Checks again before leaving, since the cache may be stale.
    private fun isAppBundle(path: String): Boolean =
        path.lowercase(java.util.Locale.ROOT).let { p -> p.endsWith(".xapk") || p.endsWith(".apks") || p.endsWith(".apkm") }

    fun goToLocation(path: String, isArchive: Boolean = false) {
        viewModelScope.launch {
            val there = !access.value || withContext(io) { runCatching { paths.exists(path) }.getOrDefault(true) }
            exists.update { it + (path to there) }
            _effects.send(if (there) HomeEffect.RevealLocal(path) else HomeEffect.Message(HomeMessage.NotFound(nameOf(path), isArchive)))
        }
    }

    private fun openPath(path: String, isArchive: Boolean, isFile: Boolean = false) {
        viewModelScope.launch {
            val there = !access.value || withContext(io) { runCatching { paths.exists(path) }.getOrDefault(true) }
            exists.update { it + (path to there) }
            val effect = when {
                !there -> HomeEffect.Message(HomeMessage.NotFound(nameOf(path), isArchive))
                isArchive -> HomeEffect.OpenArchive(path)
                isFile -> HomeEffect.OpenLocalFile(path)
                else -> HomeEffect.OpenFolder(path)
            }
            _effects.send(effect)
        }
    }

    companion object {
        fun create(context: Context): HomeViewModel {
            val app = context.applicationContext
            val engine = EngineGraph.get(app)
            val files = FilesGraph.get(app)
            val data = DataGraph.get(app)
            val problem = engine.loadError
            return HomeViewModel(
                volumes = files.volumes,
                places = data.places,
                tasks = engine.tasks,
                operations = files.operations,
                trash = files.trash.asTrashSource(),
                archives = engine.archives,
                paths = PathChecker.Files,
                engineAvailable = problem == null,
                engineProblem = problem?.let { it.message ?: it.javaClass.simpleName },
                settings = data.settings,
                appStorageStore = data.appStorage,
                appStorageRepo = files.appStorage,
                networkServerStore = data.networkServers,
                networkRepo = files.network,
                phoneFiles = { PhoneRecents.files(app, it) },
            )
        }
    }
}

package io.github.xnick417x.hatch.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.xnick417x.hatch.files.LocalFtpConfig
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.SortField
import io.github.xnick417x.hatch.files.SortOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class ViewMode { LIST, DUAL_LIST, GRID }

// Two folders side by side: automatic on wide screens, or always, or never.
enum class DualPane { AUTO, ON, OFF }

data class Settings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    // Upstream HatchZip's yellow; with this and dynamic color off, Hatch is green.
    val hatchZipYellow: Boolean = false,
    val pureBlack: Boolean = false,
    val highContrast: Boolean = false,
    // Free space HatchZip never fills while extracting, in bytes.
    val keepFree: Long = DEFAULT_KEEP_FREE,
    // Read every file to check it before anything is removed.
    val verifyFirst: Boolean = false,
    // Extract normally, leaving the archive whole.
    val keepArchive: Boolean = false,
    val viewMode: ViewMode = ViewMode.LIST,
    val sort: SortOrder = SortOrder(),
    val showHidden: Boolean = false,
    // Up goes past a storage's top, all the way to /.
    val showSystemFolders: Boolean = false,
    val dualPane: DualPane = DualPane.AUTO,
    // Two folders side by side with copy and move between them.
    val dualPaneMode: Boolean = false,
    // Deleting moves to the trash first.
    val useTrash: Boolean = true,
    // Days the trash keeps things.
    val trashDays: Int = 30,
    val confirmDelete: Boolean = true,
    val showThumbnails: Boolean = true,
    // Remembered extract destination and folder; null if none.
    val extractDestination: String? = null,
    val extractFolder: String? = null,
    // The destination and folder of the last extract, the panel's next start.
    val lastExtractDestination: String? = null,
    val lastExtractFolder: String? = null,
    // Photo previews in FTP and SFTP folders download a little.
    val remoteThumbnails: Boolean = true,
    // Thumbnail and icon size in the grid, from 0 (extra small) to 3 (large).
    val gridSize: Int = 2,
    // List row and thumbnail size, 0 (compact) to 3 (extra large).
    val listSize: Int = 1,
    val onboardingDone: Boolean = false,
    // After an extraction, open its folder.
    val openWhenDone: Boolean = false,
    val deleteSourceAfterCompress: Boolean = false,
    // Compressing removes each file once it is in the archive.
    val deleteSourceDuringCompress: Boolean = false,
    val createSeparateArchives: Boolean = false,
    val lastArchiveFormat: String = "zip",
    // The folder the browser opened last, to come back to.
    val lastFolder: String? = null,
    // The explanation of how to make HatchZip the default app was shown.
    val defaultAppHintShown: Boolean = false,
    // Browsing app-exposed storage like Termux and emulators.
    val localAppStorage: Boolean = false,
    // Enables the Network tab (FTP/FTPS/SFTP client and local Wi-Fi FTP server).
    val networkEnabled: Boolean = false,
    // Shows configured network servers inside Home's Storage card.
    val showServersOnHome: Boolean = true,
    // Reach other apps' shared folders through the Shizuku app.
    val shizukuAccess: Boolean = false,
    // Text files open in the line-by-line editor.
    val lineEditor: Boolean = false,
) {
    companion object {
        const val DEFAULT_KEEP_FREE: Long = 2_000_000_000L
    }
}

interface SettingsRepository {
    val settings: Flow<Settings>
    suspend fun update(transform: (Settings) -> Settings)
}

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "settings")

class DataStoreSettingsRepository(context: Context) : SettingsRepository {
    private val store = context.applicationContext.store

    private object K {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val yellow = booleanPreferencesKey("hatchzip_yellow")
        val black = booleanPreferencesKey("pure_black")
        val contrast = booleanPreferencesKey("high_contrast")
        val keepFree = longPreferencesKey("keep_free")
        val verify = booleanPreferencesKey("verify_first")
        val keepArchive = booleanPreferencesKey("keep_archive")
        val view = stringPreferencesKey("view_mode")
        val sortField = stringPreferencesKey("sort_field")
        val sortDesc = booleanPreferencesKey("sort_descending")
        val foldersFirst = booleanPreferencesKey("folders_first")
        val folderSortField = stringPreferencesKey("folder_sort_field")
        val folderSortDesc = booleanPreferencesKey("folder_sort_descending")
        val hidden = booleanPreferencesKey("show_hidden")
        val dual = stringPreferencesKey("dual_pane")
        val dualPaneMode = booleanPreferencesKey("dual_pane_mode")
        val trash = booleanPreferencesKey("use_trash")
        val trashDays = intPreferencesKey("trash_days")
        val confirm = booleanPreferencesKey("confirm_delete")
        val thumbs = booleanPreferencesKey("thumbnails")
        val extractDest = stringPreferencesKey("extract_destination")
        val extractFolder = stringPreferencesKey("extract_folder")
        val lastExtractDest = stringPreferencesKey("last_extract_destination")
        val lastExtractFolder = stringPreferencesKey("last_extract_folder")
        val remoteThumbs = booleanPreferencesKey("remote_thumbnails")
        val grid = intPreferencesKey("grid_size")
        val listSize = intPreferencesKey("list_size")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val openDone = booleanPreferencesKey("open_when_done")
        val deleteAfterCompress = booleanPreferencesKey("delete_source_after_compress")
        val deleteDuringCompress = booleanPreferencesKey("delete_source_during_compress")
        val separateArchives = booleanPreferencesKey("create_separate_archives")
        val lastArchiveFormat = stringPreferencesKey("last_archive_format")
        val last = stringPreferencesKey("last_folder")
        val defaultHint = booleanPreferencesKey("default_app_hint_shown")
        val localAppStorage = booleanPreferencesKey("local_app_storage")
        val networkEnabled = booleanPreferencesKey("network_enabled")
        val showServersOnHome = booleanPreferencesKey("show_servers_on_home")
        val shizukuAccess = booleanPreferencesKey("shizuku_access")
        val showSystemFolders = booleanPreferencesKey("show_system_folders")
        val lineEditor = booleanPreferencesKey("line_editor")
    }

    private inline fun <reified T : Enum<T>> enumOf(value: String?, default: T): T =
        value?.let { v -> enumValues<T>().firstOrNull { it.name == v } } ?: default

    private fun read(p: Preferences): Settings {
        val d = Settings()
        return Settings(
            themeMode = enumOf(p[K.theme], d.themeMode),
            dynamicColor = p[K.dynamic] ?: d.dynamicColor,
            hatchZipYellow = p[K.yellow] ?: d.hatchZipYellow,
            pureBlack = p[K.black] ?: d.pureBlack,
            highContrast = p[K.contrast] ?: d.highContrast,
            keepFree = p[K.keepFree] ?: d.keepFree,
            verifyFirst = p[K.verify] ?: d.verifyFirst,
            keepArchive = p[K.keepArchive] ?: d.keepArchive,
            viewMode = enumOf(p[K.view], d.viewMode),
            sort = SortOrder(
                field = enumOf(p[K.sortField], SortField.NAME),
                descending = p[K.sortDesc] ?: false,
                foldersFirst = p[K.foldersFirst] ?: true,
                folderField = p[K.folderSortField]?.let { v -> SortField.entries.firstOrNull { it.name == v } },
                folderDescending = p[K.folderSortDesc] ?: false,
            ),
            showHidden = p[K.hidden] ?: d.showHidden,
            showSystemFolders = p[K.showSystemFolders] ?: d.showSystemFolders,
            dualPane = enumOf(p[K.dual], d.dualPane),
            dualPaneMode = p[K.dualPaneMode] ?: d.dualPaneMode,
            useTrash = p[K.trash] ?: d.useTrash,
            trashDays = p[K.trashDays] ?: d.trashDays,
            confirmDelete = p[K.confirm] ?: d.confirmDelete,
            showThumbnails = p[K.thumbs] ?: d.showThumbnails,
            extractDestination = p[K.extractDest],
            extractFolder = p[K.extractFolder],
            lastExtractDestination = p[K.lastExtractDest],
            lastExtractFolder = p[K.lastExtractFolder],
            remoteThumbnails = p[K.remoteThumbs] ?: d.remoteThumbnails,
            gridSize = (p[K.grid] ?: d.gridSize).coerceIn(0, 3),
            listSize = (p[K.listSize] ?: d.listSize).coerceIn(0, 3),
            onboardingDone = p[K.onboarding] ?: d.onboardingDone,
            openWhenDone = p[K.openDone] ?: d.openWhenDone,
            deleteSourceAfterCompress = p[K.deleteAfterCompress] ?: d.deleteSourceAfterCompress,
            deleteSourceDuringCompress = p[K.deleteDuringCompress] ?: d.deleteSourceDuringCompress,
            createSeparateArchives = p[K.separateArchives] ?: d.createSeparateArchives,
            lastArchiveFormat = p[K.lastArchiveFormat] ?: d.lastArchiveFormat,
            lastFolder = p[K.last],
            defaultAppHintShown = p[K.defaultHint] ?: d.defaultAppHintShown,
            localAppStorage = p[K.localAppStorage] ?: d.localAppStorage,
            networkEnabled = p[K.networkEnabled] ?: d.networkEnabled,
            showServersOnHome = p[K.showServersOnHome] ?: d.showServersOnHome,
            shizukuAccess = p[K.shizukuAccess] ?: d.shizukuAccess,
            lineEditor = p[K.lineEditor] ?: d.lineEditor,
        )
    }

    override val settings: Flow<Settings> = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map(::read)

    override suspend fun update(transform: (Settings) -> Settings) {
        store.edit { p ->
            val current = read(p)
            val n = transform(current)
            p[K.theme] = n.themeMode.name
            p[K.dynamic] = n.dynamicColor
            p[K.yellow] = n.hatchZipYellow
            p[K.black] = n.pureBlack
            p[K.contrast] = n.highContrast
            p[K.keepFree] = n.keepFree.coerceAtLeast(0)
            p[K.verify] = n.verifyFirst
            p[K.keepArchive] = n.keepArchive
            p[K.view] = n.viewMode.name
            p[K.sortField] = n.sort.field.name
            p[K.sortDesc] = n.sort.descending
            p[K.foldersFirst] = n.sort.foldersFirst
            val folderField = n.sort.folderField
            if (folderField != null) p[K.folderSortField] = folderField.name else p.remove(K.folderSortField)
            p[K.folderSortDesc] = n.sort.folderDescending
            p[K.hidden] = n.showHidden
            p[K.showSystemFolders] = n.showSystemFolders
            p[K.dual] = n.dualPane.name
            p[K.dualPaneMode] = n.dualPaneMode
            p[K.trash] = n.useTrash
            p[K.trashDays] = n.trashDays.coerceIn(1, 365)
            p[K.confirm] = n.confirmDelete
            p[K.thumbs] = n.showThumbnails
            if (n.extractDestination != null) p[K.extractDest] = n.extractDestination else p.remove(K.extractDest)
            if (n.extractFolder != null) p[K.extractFolder] = n.extractFolder else p.remove(K.extractFolder)
            if (n.lastExtractDestination != null) p[K.lastExtractDest] = n.lastExtractDestination else p.remove(K.lastExtractDest)
            if (n.lastExtractFolder != null) p[K.lastExtractFolder] = n.lastExtractFolder else p.remove(K.lastExtractFolder)
            p[K.remoteThumbs] = n.remoteThumbnails
            p[K.grid] = n.gridSize.coerceIn(0, 3)
            p[K.listSize] = n.listSize.coerceIn(0, 3)
            p[K.onboarding] = n.onboardingDone
            p[K.openDone] = n.openWhenDone
            p[K.deleteAfterCompress] = n.deleteSourceAfterCompress
            p[K.deleteDuringCompress] = n.deleteSourceDuringCompress
            p[K.separateArchives] = n.createSeparateArchives
            p[K.lastArchiveFormat] = n.lastArchiveFormat
            if (n.lastFolder != null) p[K.last] = n.lastFolder else p.remove(K.last)
            p[K.defaultHint] = n.defaultAppHintShown
            p[K.localAppStorage] = n.localAppStorage
            p[K.networkEnabled] = n.networkEnabled
            p[K.showServersOnHome] = n.showServersOnHome
            p[K.shizukuAccess] = n.shizukuAccess
            p[K.lineEditor] = n.lineEditor
        }
    }
}

// The bookmark's key: a phone path or a server or App Storage key.
@Serializable
data class Bookmark(
    val path: String,
    val label: String,
    val serverId: String? = null,
    val remotePath: String? = null,
    val treeUri: String? = null,
    val appLabel: String? = null,
    // The App Storage trail, so the folder reopens in place.
    val safTrail: List<SafCrumb>? = null,
    // A file or archive rather than a folder; opens the file.
    val isFile: Boolean = false,
) {
    val isLocal: Boolean get() = serverId == null && treeUri == null

    companion object {
        fun network(serverId: String, remotePath: String, label: String, isFile: Boolean = false): Bookmark =
            Bookmark(path = "net:$serverId:$remotePath", label = label, serverId = serverId, remotePath = remotePath, isFile = isFile)

        // For a file, [trail] ends with the file itself.
        fun appStorage(treeUri: String, appLabel: String, trail: List<SafCrumb>, label: String, isFile: Boolean = false): Bookmark =
            Bookmark(
                path = "saf:$treeUri#${trail.lastOrNull()?.documentId.orEmpty()}",
                label = label,
                treeUri = treeUri,
                appLabel = appLabel,
                safTrail = trail,
                isFile = isFile,
            )
    }
}

@Serializable
data class SafCrumb(val documentId: String, val name: String)

@Serializable
data class Recent(
    val path: String,
    val isArchive: Boolean,
    val openedAt: Long,
    val isFile: Boolean = false,
)

// What keeps the phone's new files out of Recents.
@Serializable
data class RecentsFilter(
    val clearedAt: Long = 0,
    val removed: List<String> = emptyList(),
    val extractions: List<ExtractedSpan> = emptyList(),
)

// Files Hatch extracted, copied or moved here then stay out of Recents.
@Serializable
data class ExtractedSpan(val path: String, val from: Long, val to: Long)

// Starred folders, and the archives and folders opened lately.
interface PlacesRepository {
    val bookmarks: Flow<List<Bookmark>>
    val recents: Flow<List<Recent>>
    suspend fun addBookmark(path: String, label: String)
    suspend fun addBookmark(bookmark: Bookmark) = addBookmark(bookmark.path, bookmark.label)
    suspend fun removeBookmark(path: String)
    suspend fun renameBookmark(path: String, label: String)
    suspend fun moveBookmark(from: Int, to: Int)
    suspend fun recordRecent(path: String, isArchive: Boolean)
    suspend fun removeRecent(path: String)
    suspend fun clearRecents()
    suspend fun recordOpenedFile(path: String) {}
    val recentsFilter: Flow<RecentsFilter> get() = kotlinx.coroutines.flow.flowOf(RecentsFilter())
    suspend fun recordExtraction(span: ExtractedSpan) {}
}

private val Context.places: DataStore<Preferences> by preferencesDataStore(name = "places")

// Recent paths kept apart so backups leave them on the device.
private val Context.history: DataStore<Preferences> by preferencesDataStore(name = "history")

class DataStorePlacesRepository(context: Context) : PlacesRepository {
    private val store = context.applicationContext.places
    private val historyStore = context.applicationContext.history
    private val json = Json { ignoreUnknownKeys = true }
    private val bookmarksKey = stringPreferencesKey("bookmarks")
    private val recentsKey = stringPreferencesKey("recents")
    private val bookmarkList = ListSerializer(Bookmark.serializer())
    private val recentList = ListSerializer(Recent.serializer())
    private val filterKey = stringPreferencesKey("recents_filter")

    private fun bookmarksOf(p: Preferences) =
        p[bookmarksKey]?.let { runCatching { json.decodeFromString(bookmarkList, it) }.getOrNull() } ?: emptyList()

    private fun recentsOf(p: Preferences) =
        p[recentsKey]?.let { runCatching { json.decodeFromString(recentList, it) }.getOrNull() } ?: emptyList()

    override val bookmarks: Flow<List<Bookmark>> = store.data.catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }.map(::bookmarksOf)
    private fun filterOf(p: Preferences) =
        p[filterKey]?.let { runCatching { json.decodeFromString(RecentsFilter.serializer(), it) }.getOrNull() } ?: RecentsFilter()

    private fun MutablePreferences.editFilter(f: (RecentsFilter) -> RecentsFilter) {
        this[filterKey] = json.encodeToString(RecentsFilter.serializer(), f(filterOf(this)))
    }

    override val recentsFilter: Flow<RecentsFilter> =
        historyStore.data.catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }.map(::filterOf)

    override suspend fun recordExtraction(span: ExtractedSpan) {
        val now = System.currentTimeMillis()
        historyStore.edit { p ->
            p.editFilter { f -> f.copy(extractions = (listOf(span) + f.extractions.filter { it.to > now }).take(MAX_SPANS)) }
        }
    }

    override val recents: Flow<List<Recent>> = historyStore.data.catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }.map(::recentsOf)

    private suspend fun editBookmarks(f: (List<Bookmark>) -> List<Bookmark>) {
        store.edit { p -> p[bookmarksKey] = json.encodeToString(bookmarkList, f(bookmarksOf(p))) }
    }

    override suspend fun addBookmark(path: String, label: String) = addBookmark(Bookmark(path, label))

    override suspend fun addBookmark(bookmark: Bookmark) =
        editBookmarks { list -> if (list.any { it.path == bookmark.path }) list else list + bookmark }

    override suspend fun removeBookmark(path: String) = editBookmarks { list -> list.filterNot { it.path == path } }

    override suspend fun renameBookmark(path: String, label: String) =
        editBookmarks { list -> list.map { if (it.path == path) it.copy(label = label) else it } }

    override suspend fun moveBookmark(from: Int, to: Int) = editBookmarks { list ->
        if (from !in list.indices || to !in list.indices) list else list.toMutableList().apply { add(to, removeAt(from)) }
    }

    override suspend fun recordRecent(path: String, isArchive: Boolean) = record(Recent(path, isArchive, System.currentTimeMillis()))

    override suspend fun recordOpenedFile(path: String) =
        record(Recent(path, isArchive = false, openedAt = System.currentTimeMillis(), isFile = true))

    private suspend fun record(recent: Recent) {
        val path = recent.path
        historyStore.edit { p ->
            val list = listOf(recent) + recentsOf(p).filterNot { it.path == path }
            p[recentsKey] = json.encodeToString(recentList, list.take(MAX_RECENTS))
        }
    }

    override suspend fun removeRecent(path: String) {
        historyStore.edit { p ->
            p[recentsKey] = json.encodeToString(recentList, recentsOf(p).filterNot { it.path == path })
            p.editFilter { f -> f.copy(removed = (listOf(path) + f.removed.filterNot { it == path }).take(MAX_REMOVED)) }
        }
    }

    override suspend fun clearRecents() {
        historyStore.edit { p ->
            p.remove(recentsKey)
            p.editFilter { it.copy(clearedAt = System.currentTimeMillis(), removed = emptyList()) }
        }
    }

    private companion object {
        const val MAX_RECENTS = 48
        const val MAX_REMOVED = 96
        const val MAX_SPANS = 50
    }
}

// Persisted SAF app storage folder granted by the user.
@Serializable
data class SavedAppStorage(
    val uri: String,
    val label: String,
    val authority: String,
    val packageName: String = "",
    val usedBytes: Long = -1L,
)

interface AppStorageStore {
    val folders: Flow<List<SavedAppStorage>>
    suspend fun save(folder: SavedAppStorage)
    suspend fun updateUsage(uri: String, usedBytes: Long)
    suspend fun remove(uri: String)
}

private val Context.appStorageData: DataStore<Preferences> by preferencesDataStore(name = "app_storage")

class DataStoreAppStorageStore(context: Context) : AppStorageStore {
    private val store = context.applicationContext.appStorageData
    private val json = Json { ignoreUnknownKeys = true }
    private val key = stringPreferencesKey("folders")
    private val serializer = ListSerializer(SavedAppStorage.serializer())

    private fun read(p: Preferences): List<SavedAppStorage> =
        p[key]?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()

    override val folders: Flow<List<SavedAppStorage>> = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map(::read)

    override suspend fun save(folder: SavedAppStorage) {
        store.edit { p ->
            val current = read(p).filterNot { it.uri == folder.uri || (folder.authority.isNotEmpty() && it.authority == folder.authority) }
            p[key] = json.encodeToString(serializer, current + folder)
        }
    }

    override suspend fun updateUsage(uri: String, usedBytes: Long) {
        store.edit { p ->
            val updated = read(p).map { if (it.uri == uri) it.copy(usedBytes = usedBytes) else it }
            p[key] = json.encodeToString(serializer, updated)
        }
    }

    override suspend fun remove(uri: String) {
        store.edit { p ->
            p[key] = json.encodeToString(serializer, read(p).filterNot { it.uri == uri })
        }
    }
}

// Saved FTP, FTPS and SFTP servers and Wi-Fi FTP settings.
interface NetworkServerStore {
    val servers: Flow<List<NetworkServer>>

    // For showing only: no passwords, so there is no wait for Keystore.
    val listedServers: Flow<List<NetworkServer>>
    val localFtpConfig: Flow<LocalFtpConfig>
    suspend fun save(server: NetworkServer)
    suspend fun updateSpace(id: String, usedBytes: Long, freeBytes: Long, totalBytes: Long)
    suspend fun remove(id: String)
    suspend fun saveLocalFtpConfig(config: LocalFtpConfig)
}

private val Context.networkData: DataStore<Preferences> by preferencesDataStore(name = "network_servers")

// Passwords are encrypted with a Keystore key before saving.
class DataStoreNetworkServerStore(
    context: Context,
    private val cipher: SecretCipher = AesGcmSecretCipher { KeystoreSecretKey.get() },
) : NetworkServerStore {
    private val store = context.applicationContext.networkData
    private val json = Json { ignoreUnknownKeys = true }
    private val serversKey = stringPreferencesKey("servers")
    private val ftpKey = stringPreferencesKey("local_ftp")
    private val serverList = ListSerializer(NetworkServer.serializer())

    init {
        // Older versions saved passwords as plain text; rewrite them encrypted once.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { encryptPlainPasswords() } }
    }

    // Passwords read so far, by their stored form: each Keystore call is slow.
    private val opened = HashMap<String, String>()

    private fun plainOf(stored: String): String? = synchronized(opened) {
        opened[stored] ?: cipher.decrypt(stored)?.also { opened[stored] = it }
    }

    // Stored form, passwords still encrypted.
    private fun storedServers(p: Preferences): List<NetworkServer> =
        p[serversKey]?.let { runCatching { json.decodeFromString(serverList, it) }.getOrNull() } ?: emptyList()

    private fun storedFtp(p: Preferences): LocalFtpConfig =
        p[ftpKey]?.let { runCatching { json.decodeFromString(LocalFtpConfig.serializer(), it) }.getOrNull() } ?: LocalFtpConfig()

    // If Keystore fails, an unreadable marker is saved instead.
    private fun seal(password: String): String = runCatching { cipher.encrypt(password) }.getOrDefault(AesGcmSecretCipher.UNSEALED)

    private fun open(server: NetworkServer): NetworkServer {
        val plain = plainOf(server.password)
        return server.copy(password = plain.orEmpty(), passwordUnreadable = plain == null)
    }

    override val servers: Flow<List<NetworkServer>> = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { p -> storedServers(p).map(::open) }
        // Keystore calls can take a while on StrongBox; keep them off the main thread.
        .flowOn(Dispatchers.IO)

    override val listedServers: Flow<List<NetworkServer>> = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { p -> storedServers(p).map { it.copy(password = "") } }

    override val localFtpConfig: Flow<LocalFtpConfig> = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        // An unreadable password is flagged, never made empty.
        .map { p -> storedFtp(p).let { val plain = plainOf(it.password); it.copy(password = plain.orEmpty(), passwordUnreadable = plain == null) } }
        .flowOn(Dispatchers.IO)

    override suspend fun save(server: NetworkServer) {
        store.edit { p ->
            val sealed = server.copy(password = seal(server.password), passwordUnreadable = false)
            val current = storedServers(p)
            val idx = current.indexOfFirst { it.id == server.id }
            val next = if (idx >= 0) {
                current.toMutableList().apply { this[idx] = sealed }
            } else {
                current + sealed
            }
            p[serversKey] = json.encodeToString(serverList, next)
        }
    }

    override suspend fun updateSpace(id: String, usedBytes: Long, freeBytes: Long, totalBytes: Long) {
        store.edit { p ->
            val updated = storedServers(p).map {
                if (it.id == id) it.copy(usedBytes = usedBytes, freeBytes = freeBytes, totalBytes = totalBytes) else it
            }
            p[serversKey] = json.encodeToString(serverList, updated)
        }
    }

    override suspend fun remove(id: String) {
        store.edit { p ->
            p[serversKey] = json.encodeToString(serverList, storedServers(p).filterNot { it.id == id })
        }
    }

    override suspend fun saveLocalFtpConfig(config: LocalFtpConfig) {
        store.edit { p ->
            p[ftpKey] = json.encodeToString(LocalFtpConfig.serializer(), config.copy(password = seal(config.password), passwordUnreadable = false))
        }
    }

    private suspend fun encryptPlainPasswords() {
        val saved = store.data.first()
        val passwords = storedServers(saved).map { it.password } + storedFtp(saved).password
        if (passwords.all { it.isEmpty() || AesGcmSecretCipher.isEncrypted(it) }) return
        // Keystore down: plain passwords stay as they are until the next start.
        if (runCatching { cipher.encrypt("probe") }.isFailure) return
        store.edit { p ->
            val servers = storedServers(p)
            if (servers.any { it.password.isNotEmpty() && !AesGcmSecretCipher.isEncrypted(it.password) }) {
                p[serversKey] = json.encodeToString(serverList, servers.map { if (AesGcmSecretCipher.isEncrypted(it.password)) it else it.copy(password = seal(it.password)) })
            }
            val ftp = storedFtp(p)
            if (ftp.password.isNotEmpty() && !AesGcmSecretCipher.isEncrypted(ftp.password)) {
                p[ftpKey] = json.encodeToString(LocalFtpConfig.serializer(), ftp.copy(password = seal(ftp.password)))
            }
        }
    }
}

// The app's data objects, one per process.
class DataGraph private constructor(context: Context) {
    val settings: SettingsRepository = DataStoreSettingsRepository(context)
    val places: PlacesRepository = DataStorePlacesRepository(context)
    val appStorage: AppStorageStore = DataStoreAppStorageStore(context)
    val networkServers: NetworkServerStore = DataStoreNetworkServerStore(context)

    companion object {
        @Volatile private var instance: DataGraph? = null

        fun get(context: Context): DataGraph =
            instance ?: synchronized(this) { instance ?: DataGraph(context.applicationContext).also { instance = it } }
    }
}

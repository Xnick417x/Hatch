package io.github.xnick417x.hatch.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.engine.EngineTaskRepository
import io.github.xnick417x.hatch.engine.ExtractionService
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.RootAccess
import io.github.xnick417x.hatch.files.ShizukuAccess
import io.github.xnick417x.hatch.files.StorageAccess
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HatchZipApp : Application(), SingletonImageLoader.Factory {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Things the shell does on its own, like opening a finished output.
    private val _requests = MutableSharedFlow<AppRequest>(extraBufferCapacity = 8)
    val requests: SharedFlow<AppRequest> = _requests.asSharedFlow()

    override fun onCreate() {
        super.onCreate()
        // Debug builds keep the last freeze or crash report in Download.
        Thread { DebugExitLog.saveNewReports(this) }.start()
        // Previews may hold decrypted files; none outlive the process that made them.
        Thread {
            File(cacheDir, "archive_preview").deleteRecursively()
            val old = System.currentTimeMillis() - 3_600_000
            File(cacheDir, "archive_share").listFiles()?.filter { it.lastModified() < old }?.forEach { it.deleteRecursively() }
            // Copies from other apps cut off when the app was killed.
            val copies = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "Hatch")
            copies.listFiles { f -> f.name.endsWith(".hatch-copy") && f.lastModified() < old }?.forEach { it.delete() }
        }.start()
        // Media from other apps shows its real location in details.
        io.github.xnick417x.hatch.feature.browser.MediaViewerLauncher.realPathOf = { ctx, uri ->
            UriResolver.pathOf(ctx, uri)?.takeIf { UriResolver.isSharedPath(it) }
        }
        val engine = EngineGraph.get(this)
        val files = FilesGraph.get(this)
        val data = DataGraph.get(this)

        // Keeps saved servers available to the file graph and folder picker.
        val cachedServers = java.util.concurrent.atomic.AtomicReference<List<io.github.xnick417x.hatch.files.NetworkServer>>(emptyList())
        files.network.serversProvider = { cachedServers.get() }
        scope.launch {
            data.networkServers.servers.collect { cachedServers.set(it) }
        }

        // No copy, move or delete touches an archive or output in use, and back.
        files.operations.busy = { touched ->
            engine.tasks.tasks.value.any { t -> t.phase.isActive && Busy.touches(t, touched) }
        }
        (engine.tasks as? EngineTaskRepository)?.fileBusy = { task ->
            files.operations.activePaths().any { Busy.touches(task, it) }
        }
        (engine.tasks as? EngineTaskRepository)?.openHeld = { link -> io.github.xnick417x.hatch.engine.HeldFiles.fdFor(this, link) }

        ShizukuAccess.watch()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    scope.launch { ShizukuAccess.check() }
                }
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
        scope.launch {
            combine(data.settings.settings.map { it.shizukuAccess }, ShizukuAccess.ready) { on, ready -> on && ready }
                .distinctUntilChanged().collect { RootAccess.shizuku = it }
        }

        // Left by a run that was killed; nothing else has started yet.
        scope.launch { externalCacheDir?.let { RootAccess.clearWork(File(it, RootAccess.WORK)) } }

        RecentsRecorder(scope, engine.tasks, files.operations, data.places, RunSnapshots(java.io.File(filesDir, "recent-runs"))) { paths ->
            android.media.MediaScannerConnection.scanFile(this, paths.toTypedArray(), null, null)
        }.start()

        scope.launch {
            engine.tasks.finished.collect { event ->
                val t = event.task
                // A one-tap copy goes once extracted or given up; a paused one stays.
                val quick = File(cacheDir, UriResolver.QUICK_EXTRACT_DIR)
                val copy = File(t.request.archive)
                if (copy.parentFile?.parentFile == quick && t.phase in setOf(TaskPhase.EXTRACTED, TaskPhase.CANCELLED, TaskPhase.FAILED)) {
                    withContext(Dispatchers.IO) { copy.parentFile?.deleteRecursively() }
                }
                // Another app's file stays open only while a run can still continue.
                if (io.github.xnick417x.hatch.engine.Archives.isHeld(t.request.archive) && t.phase in setOf(TaskPhase.EXTRACTED, TaskPhase.RESTORED, TaskPhase.CANCELLED)) {
                    io.github.xnick417x.hatch.engine.HeldFiles.release(t.request.archive)
                    // Extracted in place, it is empty now, and goes as an extracted archive does.
                    if (t.phase == TaskPhase.EXTRACTED && !t.keepArchive) {
                        withContext(Dispatchers.IO) { io.github.xnick417x.hatch.engine.HeldFiles.deleteEmptied(this@HatchZipApp, t.request.archive) }
                    }
                }
                // A failed or cancelled run drops the choice; a later retry uses Settings.
                if (t.phase == TaskPhase.FAILED || t.phase == TaskPhase.CANCELLED) io.github.xnick417x.hatch.engine.OpenWhenDone.forget(t.request.archive)
                if (t.phase == TaskPhase.EXTRACTED && t.output != null && io.github.xnick417x.hatch.engine.OpenWhenDone.take(t.request.archive, data.settings.settings.first().openWhenDone)) {
                    _requests.emit(AppRequest.OpenFolder(t.output!!))
                }
            }
        }

        // Leftover one-tap copies are cleared after two days.
        scope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 2 * 24L * 60 * 60 * 1000
            File(cacheDir, UriResolver.QUICK_EXTRACT_DIR).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        }

        // The trash keeps things for the chosen number of days, then lets them go.
        scope.launch {
            if (!StorageAccess.hasAllFilesAccess()) return@launch
            val days = data.settings.settings.first().trashDays
            files.trash.refresh()
            val old = files.trash.expired(days)
            if (old.isNotEmpty()) files.operations.enqueue(FileOperation.EmptyTrash(old, expired = true))
        }

        publishShortcuts()
    }

    private fun publishShortcuts() {
        runCatching {
            // Shortcuts return to the open screen instead of starting another.
            val launch = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val downloads = ShortcutInfoCompat.Builder(this, "downloads")
                .setShortLabel(getString(R.string.app_shortcut_downloads))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_launcher_foreground))
                .setIntent(Intent(launch).putExtra(MainActivity.EXTRA_OPEN_FOLDER, StorageAccess.internalRoot + "/Download"))
                .build()
            val tasks = ShortcutInfoCompat.Builder(this, "tasks")
                .setShortLabel(getString(R.string.app_shortcut_tasks))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_launcher_foreground))
                .setIntent(Intent(launch).putExtra(ExtractionService.EXTRA_OPEN_TASKS, true))
                .build()
            ShortcutManagerCompat.setDynamicShortcuts(this, listOf(downloads, tasks))
        }
    }

    internal fun request(r: AppRequest) {
        _requests.tryEmit(r)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}

sealed interface AppRequest {
    data class OpenFolder(val path: String) : AppRequest
    data class OpenArchive(val path: String) : AppRequest
    data class OpenTasks(val highlight: Long?) : AppRequest
    data object OpenNetwork : AppRequest
    data class OpenServer(val id: String) : AppRequest
    data class Message(val text: String) : AppRequest
}

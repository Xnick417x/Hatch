package io.github.xnick417x.hatch.files

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.engine.ExtractionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

// Keeps copies, moves and deletes going, with progress and Cancel.
class FileOperationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchJob: Job? = null
    private var foreground = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyMs = 0L
    private var lastOpId: Long? = null
    private var lastActiveCount = 0
    private var lastStatus: OperationStatus? = null
    private val seenActiveIds = mutableSetOf<Long>()
    private val notifiedDoneIds = mutableSetOf<Long>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ops = FilesGraph.get(applicationContext).operations
        if (intent?.action == ACTION_CANCEL) ops.cancel(intent.getLongExtra(EXTRA_ID, -1))
        if (!foreground) {
            createChannel(applicationContext)
            ExtractionService.createChannels(applicationContext)
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, build(ops.operations.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                foreground = true
            } catch (e: Exception) {
                stopSelf()
                return START_NOT_STICKY
            }
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HatchZip:files").apply {
                setReferenceCounted(false)
                acquire(4L * 60 * 60 * 1000)
            }
        }
        if (ops.operations.value.none { it.isActive }) {
            stop()
            return START_NOT_STICKY
        }
        if (watchJob?.isActive != true) {
            watchJob = scope.launch {
                ops.operations.collect { list ->
                    list.filter { it.isActive }.forEach { seenActiveIds += it.id }
                    notifyCompleted(list)
                    if (list.none { it.isActive }) {
                        stop()
                    } else {
                        val current = list.firstOrNull { it.status == OperationStatus.RUNNING || it.status == OperationStatus.WAITING }
                            ?: list.firstOrNull { it.isActive }
                        val activeCount = list.count { it.isActive }
                        val now = System.currentTimeMillis()
                        // Waiting and running read differently, so that change shows at once.
                        val changed = current?.id != lastOpId || activeCount != lastActiveCount || current?.status != lastStatus
                        if (changed || now - lastNotifyMs >= NOTIFY_INTERVAL_MS) {
                            lastNotifyMs = now
                            lastOpId = current?.id
                            lastActiveCount = activeCount
                            lastStatus = current?.status
                            post(NOTIFICATION_ID, build(list))
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun notifyCompleted(list: List<OperationState>) {
        list.filter { it.id in seenActiveIds && !it.isActive && it.id !in notifiedDoneIds }.forEach { op ->
            notifiedDoneIds += op.id
            if (op.status == OperationStatus.CANCELLED) return@forEach
            if (op.status == OperationStatus.DONE && op.operation.isSilentCompletion()) return@forEach
            val doneTitle = if (op.status == OperationStatus.DONE) {
                getString(R.string.files_op_finished, title(this, op))
            } else {
                getString(R.string.files_op_failed, title(this, op))
            }
            // A failure says why; a success says where.
            val detail = if (op.status == OperationStatus.DONE) op.destination ?: op.message.orEmpty() else op.message ?: op.destination.orEmpty()
            val n = NotificationCompat.Builder(this, ExtractionService.CHANNEL_RESULTS)
                .setSmallIcon(io.github.xnick417x.hatch.engine.R.drawable.ic_stat_hatchzip)
                .setContentTitle(doneTitle)
                .setContentText(detail)
                .setAutoCancel(true)
                .setContentIntent(ExtractionService.openAppIntent(this, null))
                .build()
            post(RESULT_BASE_ID + (op.id % 10_000).toInt(), n)
        }
    }

    private fun FileOperation.isSilentCompletion(): Boolean = when (this) {
        is FileOperation.Delete,
        is FileOperation.Trash,
        is FileOperation.EmptyTrash,
        is FileOperation.Restore,
        -> true
        else -> false
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) runCatching { it.release() } }
        wakeLock = null
    }

    private fun stop() {
        watchJob?.cancel()
        watchJob = null
        lastNotifyMs = 0L
        lastOpId = null
        lastActiveCount = 0
        lastStatus = null
        releaseWakeLock()
        if (foreground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        stopSelf()
    }

    @SuppressLint("MissingPermission")
    private fun post(id: Int, n: Notification) {
        if (ExtractionService.canNotify(this)) NotificationManagerCompat.from(this).notify(id, n)
    }

    private fun build(list: List<OperationState>): Notification {
        val current = list.firstOrNull { it.status == OperationStatus.RUNNING || it.status == OperationStatus.WAITING }
            ?: list.firstOrNull { it.isActive }
        val activeRunning = list.count { it.status == OperationStatus.RUNNING || it.status == OperationStatus.WAITING }
        val otherRunning = (activeRunning - 1).coerceAtLeast(0)
        val queued = list.count { it.status == OperationStatus.QUEUED }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(io.github.xnick417x.hatch.engine.R.drawable.ic_stat_hatchzip)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(ExtractionService.openAppIntent(this, null))
        if (current == null) return b.setContentTitle(getString(R.string.files_op_starting)).build()
        val f = current.fraction
        val pct = f?.let { io.github.xnick417x.hatch.engine.percentText(it) }
        val baseTitle = title(this, current)
        b.setContentTitle(if (pct != null) "$baseTitle · $pct" else baseTitle)
        val extra = buildList {
            if (otherRunning > 0) add(resources.getQuantityString(R.plurals.files_op_running_more, otherRunning, otherRunning))
            if (queued > 0) add(resources.getQuantityString(R.plurals.files_op_queued_more, queued, queued))
        }
        if (current.status == OperationStatus.WAITING) {
            val waiting = getString(R.string.files_op_waiting)
            b.setContentText(if (extra.isNotEmpty()) "$waiting · ${extra.joinToString(" · ")}" else waiting)
        } else {
            val sizeText = if (current.bytesTotal > 0) {
                "${Formatter.formatShortFileSize(this, current.bytesDone)} / ${Formatter.formatShortFileSize(this, current.bytesTotal)}"
            } else {
                "${current.itemsDone} / ${current.itemsTotal}"
            }
            val parts = listOfNotNull(pct, sizeText, current.currentName) + extra
            b.setContentText(parts.joinToString(" · "))
        }
        if (f == null) b.setProgress(0, 0, true) else b.setProgress(1000, (f * 1000).toInt().coerceIn(0, 1000), false)
        b.addAction(
            0,
            getString(R.string.files_op_cancel),
            PendingIntent.getService(
                this,
                current.id.toInt(),
                Intent(this, FileOperationService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, current.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        return b.build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // The work itself goes on while the app runs; only the service has to go.
        stop()
    }

    override fun onDestroy() {
        watchJob?.cancel()
        watchJob = null
        releaseWakeLock()
        foreground = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "file-operations"
        private const val NOTIFICATION_ID = 1101
        private const val RESULT_BASE_ID = 30_000
        private const val NOTIFY_INTERVAL_MS = 400L
        private const val ACTION_CANCEL = "io.github.xnick417x.hatch.files.CANCEL"
        private const val EXTRA_ID = "io.github.xnick417x.hatch.files.ID"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FileOperationService::class.java))
            } catch (e: Exception) {
                // From the background; the work still runs while the process lives.
            }
        }

        fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.files_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }

        // "Copying 3 items", for notifications and the operations list.
        fun title(context: Context, s: OperationState): String {
            val r = context.resources
            return when (val o = s.operation) {
                is FileOperation.Copy -> r.getQuantityString(R.plurals.files_op_copying, o.sources.size, o.sources.size)
                is FileOperation.Move -> r.getQuantityString(R.plurals.files_op_moving, o.sources.size, o.sources.size)
                is FileOperation.Delete -> r.getQuantityString(R.plurals.files_op_deleting, o.paths.size, o.paths.size)
                is FileOperation.Trash -> r.getQuantityString(R.plurals.files_op_trashing, o.paths.size, o.paths.size)
                is FileOperation.Restore -> r.getQuantityString(R.plurals.files_op_restoring, o.items.size, o.items.size)
                is FileOperation.EmptyTrash -> r.getString(R.string.files_op_emptying)
                is FileOperation.Compress -> r.getString(R.string.files_op_compressing, java.io.File(o.zipPath).name)
                is FileOperation.ExtractExtra -> r.getString(if (o.salvage) R.string.files_op_recovering else R.string.files_op_extracting, java.io.File(o.archivePath).name)
            }
        }
    }
}

// The app's words for messages made away from a screen; FilesGraph sets them.
object Words {
    @Volatile private var res: Resources? = null

    fun use(resources: Resources) {
        res = resources
    }

    // Unit tests have no resources, so they get the string's id and arguments.
    fun get(id: Int, vararg args: Any): String = res?.getString(id, *args) ?: listOf(id, *args).joinToString(" ")
}

// The file manager's objects, made once per process.
class FilesGraph private constructor(context: Context) {
    private val app = context.applicationContext.also {
        Words.use(it.resources)
        RootAccess.sharedWork = it.externalCacheDir?.let { dir -> java.io.File(dir, RootAccess.WORK) }
    }
    val files: FileRepository = LocalFileRepository()
    val volumes: VolumeRepository = AndroidVolumeRepository(app)
    val appStorage = AndroidAppStorageRepository(app)
    val network = NetworkRepository()
    val localFtp = LocalFtpController(app)
    val clipboard = Clipboard()
    val trash = TrashRepository(volumes)
    val operations: OperationsRepository = LocalOperationsRepository(
        trash = trash,
        onActive = { active -> if (active) FileOperationService.start(app) },
        backend = EngineGraph.get(app).backend,
        explain = { io.github.xnick417x.hatch.engine.errorText(app, it.detail) },
    )
    val opener = FileOpener(app)

    companion object {
        @Volatile private var instance: FilesGraph? = null

        fun get(context: Context): FilesGraph =
            instance ?: synchronized(this) { instance ?: FilesGraph(context).also { instance = it } }
    }
}

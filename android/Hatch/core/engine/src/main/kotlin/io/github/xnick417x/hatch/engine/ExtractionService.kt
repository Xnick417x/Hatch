package io.github.xnick417x.hatch.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// Keeps extractions running in the background; stops just pause.
class ExtractionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    // Stops only up to the newest start, so none is reported late.
    @Volatile private var latestStartId = 0
    private var foreground = false
    private var watchJob: Job? = null
    private var lastNotifyMs = 0L
    private var lastPhase: TaskPhase? = null
    private var lastTaskId: Long? = null
    private var lastRunningCount = 0

    private val graph by lazy { EngineGraph.get(applicationContext) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(applicationContext)
    }

    private fun act(action: String?, archive: String?, fallback: Long) {
        // With an archive named, only its own task is acted on.
        val id = if (archive != null) graph.tasks.idOf(archive, fallback) ?: return else fallback
        when (action) {
            ACTION_PAUSE -> graph.tasks.pause(id)
            // An old notification can't run a task that has since finished.
            ACTION_RESUME -> if (graph.tasks.tasks.value.firstOrNull { it.id == id }?.canResume == true) graph.tasks.resume(id)
            ACTION_PAUSE_ALL -> graph.tasks.pauseAll()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        goForeground()
        if (!foreground) return START_NOT_STICKY
        holdWakeLock()
        val action = intent?.action
        val archive = intent?.getStringExtra(EXTRA_ARCHIVE)
        val fallback = intent?.getLongExtra(EXTRA_TASK, -1) ?: -1
        scope.launch {
            // Tasks come back with new ids, so the archive names the task.
            graph.tasks.awaitRestored()
            act(action, archive, fallback)
            if (graph.tasks.tasks.value.none { it.phase.isActive }) {
                stopWhenIdle()
                return@launch
            }
            startWatching()
        }
        return START_NOT_STICKY
    }

    private fun startWatching() {
        if (watchJob?.isActive == true) return
        watchJob = scope.launch {
            launch {
                graph.tasks.tasks.collect { tasks -> renderThrottled(tasks) }
            }
            launch {
                graph.tasks.tasks
                    .map { list -> list.any { it.phase.isActive } }
                    .distinctUntilChanged()
                    .collect { active -> if (!active) stopWhenIdle() }
            }
            // A single run longer than the wake lock's limit renews it every hour.
            launch {
                while (true) {
                    delay(60L * 60 * 1000)
                    if (graph.tasks.tasks.value.any { it.phase.isRunning }) holdWakeLock()
                }
            }
            // Each start renews the wake lock's time limit.
            launch {
                graph.tasks.tasks
                    .map { list -> list.filter { it.phase.isRunning }.map { it.id } }
                    .distinctUntilChanged()
                    .collect { ids -> if (ids.isNotEmpty()) holdWakeLock() }
            }
        }
    }

    private fun goForeground() {
        if (foreground) return
        val notification = progressNotification(graph.tasks.tasks.value)
        try {
            ServiceCompat.startForeground(
                this,
                PROGRESS_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
            foreground = true
        } catch (e: Exception) {
            // Android 12+ refuses a background start; tasks still run.
            stopSelf()
        }
    }

    // Android 15 and later: the daily limit for data sync services is used up.
    override fun onTimeout(startId: Int, fgsType: Int) {
        graph.tasks.pauseAll()
        notifySystemPause()
        stopWhenIdle(force = true)
    }

    @Deprecated("Replaced by onTimeout(Int, Int) in API 35")
    override fun onTimeout(startId: Int) {
        graph.tasks.pauseAll()
        notifySystemPause()
        stopWhenIdle(force = true)
    }

    private fun renderThrottled(tasks: List<TaskState>) {
        if (!foreground) return
        val current = tasks.firstOrNull { it.phase.isRunning } ?: tasks.firstOrNull { it.phase.isActive } ?: return
        val runningCount = tasks.count { it.phase.isRunning }
        val now = System.currentTimeMillis()
        val transition = current.id != lastTaskId || current.phase != lastPhase || runningCount != lastRunningCount
        if (!transition && now - lastNotifyMs < NOTIFY_INTERVAL_MS) return
        lastNotifyMs = now
        lastTaskId = current.id
        lastPhase = current.phase
        lastRunningCount = runningCount
        notify(PROGRESS_ID, progressNotification(tasks))
    }

    @SuppressLint("MissingPermission")
    private fun notify(id: Int, notification: Notification) {
        if (canNotify(this)) NotificationManagerCompat.from(this).notify(id, notification)
    }

    private fun progressNotification(tasks: List<TaskState>): Notification {
        val current = tasks.firstOrNull { it.phase.isRunning } ?: tasks.firstOrNull { it.phase.isActive }
        val runningCount = tasks.count { it.phase.isRunning }
        val otherRunning = (runningCount - 1).coerceAtLeast(0)
        val queued = tasks.count { it.phase == TaskPhase.QUEUED }
        val b = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_hatchzip)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(current?.id))
        if (current == null) {
            return b.setContentTitle(getString(R.string.engine_notification_starting)).build()
        }
        val fraction = current.fraction
        val pctLabel = if (fraction != null && current.phase != TaskPhase.QUEUED) percentText(fraction) else null
        val baseTitle = when (current.kind) {
            TaskKind.EXTRACT -> getString(R.string.engine_notification_extracting, current.name)
            TaskKind.TEST -> getString(R.string.engine_notification_testing, current.name)
            TaskKind.RESTORE -> getString(R.string.engine_notification_restoring, current.name)
        }
        b.setContentTitle(if (pctLabel != null) "$baseTitle · $pctLabel" else baseTitle)
        val text = when (current.phase) {
            TaskPhase.QUEUED -> getString(R.string.engine_phase_queued)
            TaskPhase.CHECKING -> if (current.readTotal > 0) {
                getString(R.string.engine_phase_reading, (current.fraction ?: 0f).times(100).toInt())
            } else {
                getString(R.string.engine_phase_checking)
            }
            TaskPhase.VERIFYING -> getString(R.string.engine_phase_verifying)
            TaskPhase.PAUSING -> getString(R.string.engine_phase_pausing)
            else -> current.waitingFor?.let { getString(R.string.engine_waiting_space, Formatter.formatShortFileSize(this@ExtractionService, it)) } ?: buildString {
                if (pctLabel != null) {
                    append(pctLabel)
                    append(" · ")
                }
                append(Formatter.formatShortFileSize(this@ExtractionService, current.bytesDone))
                append(" / ")
                append(Formatter.formatShortFileSize(this@ExtractionService, current.bytesTotal))
                val step = current.step
                if (step != null) {
                    append(" · ")
                    append(getString(stepText(step)))
                } else if (current.speed > 0) {
                    append(" · ")
                    val speed = Formatter.formatShortFileSize(this@ExtractionService, current.speed) + "/s"
                    val eta = current.etaSeconds
                    append(if (eta != null && current.phase == TaskPhase.WORKING) getString(R.string.engine_speed_left, speed, durationText(eta)) else speed)
                }
            }
        }
        val extra = buildList {
            if (otherRunning > 0) add(resources.getQuantityString(R.plurals.engine_running_more, otherRunning, otherRunning))
            if (queued > 0) add(resources.getQuantityString(R.plurals.engine_queued_more, queued, queued))
        }
        b.setContentText(if (extra.isNotEmpty()) "$text · ${extra.joinToString(" · ")}" else text)
        if (fraction == null || current.phase == TaskPhase.QUEUED) {
            b.setProgress(0, 0, true)
        } else {
            b.setProgress(1000, (fraction * 1000).toInt().coerceIn(0, 1000), false)
        }
        if (current.phase.isRunning && current.phase != TaskPhase.PAUSING) {
            b.addAction(0, getString(R.string.engine_action_pause), serviceIntent(this, ACTION_PAUSE, current.id, current.request.archive))
        }
        return b.build()
    }

    private fun notifySystemPause() = graph.notifier.systemPaused()

    private fun openApp(taskId: Long?): PendingIntent? = openAppIntent(this, taskId)

    private fun holdWakeLock() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val lock = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HatchZip:extract").apply {
            setReferenceCounted(false)
        }
        wakeLock = lock
        // Reacquiring restarts the time limit, long enough for big archives.
        lock.acquire(WAKE_LOCK_MS)
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) runCatching { it.release() } }
        wakeLock = null
    }

    private fun stopWhenIdle(force: Boolean = false) {
        if (!force && graph.tasks.tasks.value.any { it.phase.isActive }) return
        watchJob?.cancel()
        watchJob = null
        lastTaskId = null
        lastPhase = null
        lastRunningCount = 0
        lastNotifyMs = 0L
        releaseWakeLock()
        if (foreground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        // A timeout must stop the service whatever start came in after.
        if (force) stopSelf() else stopSelf(latestStartId)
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
        const val ACTION_PAUSE = "io.github.xnick417x.hatch.engine.PAUSE"
        const val ACTION_PAUSE_ALL = "io.github.xnick417x.hatch.engine.PAUSE_ALL"
        const val ACTION_RESUME = "io.github.xnick417x.hatch.engine.RESUME"
        const val EXTRA_TASK = "io.github.xnick417x.hatch.engine.TASK"
        const val EXTRA_ARCHIVE = "io.github.xnick417x.hatch.engine.ARCHIVE"

        // Set on the launch intent from a notification: the app opens its task list.
        const val EXTRA_OPEN_TASKS = "io.github.xnick417x.hatch.engine.OPEN_TASKS"

        const val CHANNEL_PROGRESS = "extraction-progress"
        const val CHANNEL_RESULTS = "extraction-results"
        private const val PROGRESS_ID = 1001
        private const val WAKE_LOCK_MS = 8L * 60 * 60 * 1000
        private const val NOTIFY_INTERVAL_MS = 400L

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ExtractionService::class.java))
            } catch (e: Exception) {
                // Not allowed in the background on Android 12+; tasks still run.
            }
        }

        fun openAppIntent(context: Context, taskId: Long?): PendingIntent? {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            launch.putExtra(EXTRA_OPEN_TASKS, true)
            if (taskId != null) launch.putExtra(EXTRA_TASK, taskId)
            return PendingIntent.getActivity(
                context,
                (taskId ?: 0L).toInt(),
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun serviceIntent(context: Context, action: String, taskId: Long, archive: String): PendingIntent =
            PendingIntent.getService(
                context,
                (action.hashCode() * 31 + archive.hashCode()),
                Intent(context, ExtractionService::class.java)
                    .setAction(action)
                    .putExtra(EXTRA_TASK, taskId)
                    .putExtra(EXTRA_ARCHIVE, archive),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, context.getString(R.string.engine_channel_progress), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.engine_channel_progress_description)
                    setShowBadge(false)
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RESULTS, context.getString(R.string.engine_channel_results), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.engine_channel_results_description)
                },
            )
        }

        // Tells the media store about output and the gone archive.
        fun scanForMedia(context: Context, output: String?, archive: String) {
            val paths = mutableListOf(archive)
            if (output != null) {
                File(output).walkTopDown().onEnter { !it.name.startsWith(".") }
                    .filter { it.isFile }
                    .take(MAX_SCAN)
                    .forEach { paths += it.path }
            }
            MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
        }

        private const val MAX_SCAN = 20_000
    }
}

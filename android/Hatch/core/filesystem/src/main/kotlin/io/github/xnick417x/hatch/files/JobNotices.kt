package io.github.xnick417x.hatch.files

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import androidx.annotation.PluralsRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.xnick417x.hatch.engine.ExtractionService
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Notifications for jobs that run outside FileOperationService: servers, App Storage and app bundles.
object JobNotices {
    @Volatile private var app: Context? = null
    private val ids = AtomicInteger()

    // Marks the steps of a job, which stay quiet.
    private class Step : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Step>
    }

    fun use(context: Context) {
        app = context
    }

    // Runs [block] as one step of a job that tells about itself.
    suspend fun <T> asStep(block: suspend CoroutineScope.() -> T): T = withContext(Step(), block)

    suspend fun <T> track(
        @PluralsRes title: Int,
        count: Int,
        where: String?,
        io: CoroutineDispatcher = Dispatchers.IO,
        block: suspend CoroutineScope.() -> Result<T>,
    ): Result<T> = track(app?.resources?.getQuantityString(title, count, count).orEmpty(), where, io, block)

    // Shows progress once a job turns out slow, and always says how it ended unless cancelled.
    suspend fun <T> track(
        title: String,
        where: String?,
        io: CoroutineDispatcher = Dispatchers.IO,
        block: suspend CoroutineScope.() -> Result<T>,
    ): Result<T> {
        val context = app
        if (context == null || currentCoroutineContext()[Step] != null) return withContext(io, block)
        val n = ids.incrementAndGet() % 10_000
        return coroutineScope {
            val progress = launch(Dispatchers.Default) {
                delay(SLOW_MS)
                // It expires by itself, so a killed app leaves none behind.
                while (true) {
                    post(context, PROGRESS_BASE_ID + n, progress(context, title))
                    delay(EXPIRES_MS / 2)
                }
            }
            val result = try {
                withContext(io + Step(), block)
            } finally {
                withContext(NonCancellable) { progress.cancelAndJoin() }
                NotificationManagerCompat.from(context).cancel(PROGRESS_BASE_ID + n)
            }
            val error = result.exceptionOrNull()
            if (error !is CancellationException) {
                val end = context.getString(if (error == null) R.string.files_op_finished else R.string.files_op_failed, title)
                post(context, RESULT_BASE_ID + n, finished(context, end, (if (error == null) where else error.message ?: where).orEmpty()))
            }
            result
        }
    }

    // One notification for a job that ended.
    fun tell(title: String, detail: String) {
        val context = app ?: return
        post(context, RESULT_BASE_ID + ids.incrementAndGet() % 10_000, finished(context, title, detail))
    }

    // How a job ended: a success says where, a failure says why.
    internal fun finished(context: Context, title: String, detail: String): Notification {
        ExtractionService.createChannels(context)
        return NotificationCompat.Builder(context, ExtractionService.CHANNEL_RESULTS)
            .setSmallIcon(io.github.xnick417x.hatch.engine.R.drawable.ic_stat_hatchzip)
            .setContentTitle(title)
            .setContentText(detail)
            .setAutoCancel(true)
            .setContentIntent(ExtractionService.openAppIntent(context, null))
            .build()
    }

    private fun progress(context: Context, title: String): Notification {
        FileOperationService.createChannel(context)
        return NotificationCompat.Builder(context, FileOperationService.CHANNEL)
            .setSmallIcon(io.github.xnick417x.hatch.engine.R.drawable.ic_stat_hatchzip)
            .setContentTitle(title)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(0, 0, true)
            .setTimeoutAfter(EXPIRES_MS)
            .setContentIntent(ExtractionService.openAppIntent(context, null))
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, n: Notification) {
        if (ExtractionService.canNotify(context)) NotificationManagerCompat.from(context).notify(id, n)
    }

    private const val PROGRESS_BASE_ID = 40_000
    private const val RESULT_BASE_ID = 50_000
    private const val SLOW_MS = 500L
    private const val EXPIRES_MS = 60_000L
}

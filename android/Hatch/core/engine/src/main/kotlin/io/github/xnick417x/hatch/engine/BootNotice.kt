package io.github.xnick417x.hatch.engine

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.io.File
import kotlinx.serialization.builtins.ListSerializer

// After a restart, says once that extractions are paused; never starts one.
class BootNotice : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        Thread {
            try {
                post(context.applicationContext)
            } finally {
                pending.finish()
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context) {
        if (!ExtractionService.canNotify(context)) return
        val names = pausedNames(File(context.filesDir, "engine/tasks.json"))
        if (names.isEmpty()) return
        ExtractionService.createChannels(context)
        val r = context.resources
        val title = if (names.size == 1) {
            r.getString(R.string.engine_done_paused, names.first())
        } else {
            r.getQuantityString(R.plurals.engine_boot_paused, names.size, names.size)
        }
        val text = r.getString(R.string.engine_done_paused_text)
        val b = NotificationCompat.Builder(context, ExtractionService.CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_hatchzip)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(ExtractionService.openAppIntent(context, null))
        NotificationManagerCompat.from(context).notify(NOTICE_ID, b.build())
    }

    companion object {
        private const val NOTICE_ID = 1004

        // Saved extractions whose archive or progress file is still there.
        fun pausedNames(stateFile: File): List<String> {
            val saved = runCatching {
                EngineJson.decodeFromString(ListSerializer(SavedTask.serializer()), stateFile.readText())
            }.getOrDefault(emptyList())
            return saved.filter {
                File(it.request.archive).exists() || File(Archives.journalOf(it.request.archive)).exists()
            }.map { it.name }
        }
    }
}

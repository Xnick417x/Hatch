package io.github.xnick417x.hatch.app

import android.content.Context
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

// Asks the Play Store app whether it has a newer Hatch.
internal object StoreUpdate {
    // False as well when Hatch wasn't installed from Play or Play can't answer.
    suspend fun available(context: Context): Boolean = suspendCancellableCoroutine { waiting ->
        AppUpdateManagerFactory.create(context.applicationContext).appUpdateInfo.addOnCompleteListener { task ->
            waiting.resume(task.isSuccessful && task.result.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE)
        }
    }
}

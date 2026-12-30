package io.github.xnick417x.hatch.engine

import android.content.Context
import android.text.format.Formatter
import java.util.Locale

// The failure in the app's language; null for a code it doesn't know.
fun errorText(context: Context, detail: ErrorDetail?): String? {
    val r = context.resources
    return when (detail?.code) {
        "noSpace" -> detail.more?.takeIf { it > 0 }?.let { r.getString(R.string.engine_error_no_space, Formatter.formatFileSize(context, it)) }
            ?: r.getString(R.string.engine_error_no_space_unknown)
        "passwordNeeded" -> r.getString(R.string.engine_error_password_needed)
        "wrongPassword" -> r.getString(R.string.engine_error_wrong_password)
        "missingPart" -> detail.name?.let { r.getString(R.string.engine_error_missing_part, it) }
        "cutShort" -> r.getString(R.string.engine_error_cut_short)
        "outputMissing" -> r.getString(R.string.engine_error_output_missing)
        "restoreInterrupted" -> r.getString(R.string.engine_error_restore_interrupted)
        "caseClash" -> r.getString(R.string.engine_error_case_clash)
        "damaged" -> r.getString(R.string.engine_error_damaged)
        "refusedName" -> r.getString(R.string.engine_error_refused_name)
        "unsupported" -> r.getString(R.string.engine_error_unsupported)
        "heldGone" -> r.getString(R.string.engine_error_held_gone)
        "fileBusy" -> r.getString(R.string.engine_error_file_busy)
        "stoppedUnexplained" -> r.getString(R.string.engine_error_stopped_unexplained)
        else -> null
    }
}

// The engine's English under the app's words, unless the app is in English already.
fun englishBelow(message: String?, translated: String?): String? =
    message?.takeIf { translated != null && Locale.getDefault().language != "en" && it != translated }

fun stepText(step: EngineStep): Int = when (step) {
    EngineStep.PREPARING -> R.string.engine_step_preparing
    EngineStep.CHECKING_ARCHIVE -> R.string.engine_step_checking_archive
    EngineStep.WRITING_OUT -> R.string.engine_step_writing_out
    EngineStep.CHECKING_FILES -> R.string.engine_step_checking_files
    EngineStep.SAVING_PROGRESS -> R.string.engine_step_saving_progress
    EngineStep.FREEING_SPACE -> R.string.engine_step_freeing_space
    EngineStep.UNDOING -> R.string.engine_step_undoing
    EngineStep.FINISHING -> R.string.engine_step_finishing
}

package io.github.xnick417x.hatch.feature.browser

import android.content.res.Resources
import io.github.xnick417x.hatch.files.NameProblem

// Snackbar text, its action, and an optional second action.
internal data class SnackText(val text: String, val action: String? = null, val secondary: String? = null)

internal fun nameProblemText(res: Resources, problem: NameProblem): String = res.getString(
    when (problem) {
        NameProblem.EMPTY -> R.string.browser_name_empty
        NameProblem.DOT -> R.string.browser_name_dot
        NameProblem.SLASH -> R.string.browser_name_slash
        NameProblem.TOO_LONG -> R.string.browser_name_too_long
        NameProblem.RESERVED_CHARACTERS -> R.string.browser_name_reserved
        NameProblem.EXISTS -> R.string.browser_name_exists
    },
)

internal fun doneText(res: Resources, kind: OperationKind, count: Int): String {
    val id = when (kind) {
        OperationKind.COPY -> R.plurals.browser_msg_copied
        OperationKind.MOVE -> R.plurals.browser_msg_moved
        OperationKind.DELETE -> R.plurals.browser_msg_deleted
        OperationKind.TRASH -> R.plurals.browser_msg_trashed
        OperationKind.RESTORE -> R.plurals.browser_msg_restored
        OperationKind.EMPTY_TRASH -> R.plurals.browser_msg_deleted_forever
        OperationKind.COMPRESS -> R.plurals.browser_msg_copied
        OperationKind.EXTRACT -> R.plurals.browser_msg_extracted
    }
    return res.getQuantityString(id, count, count)
}

internal fun partlyFailedText(res: Resources, kind: OperationKind, errors: List<String>): String {
    val id = when (kind) {
        OperationKind.COPY -> R.plurals.browser_msg_partly_copy
        OperationKind.MOVE -> R.plurals.browser_msg_partly_move
        OperationKind.DELETE, OperationKind.EMPTY_TRASH -> R.plurals.browser_msg_partly_delete
        OperationKind.TRASH -> R.plurals.browser_msg_partly_trash
        OperationKind.RESTORE -> R.plurals.browser_msg_partly_restore
        OperationKind.COMPRESS -> R.plurals.browser_msg_partly_compress
        OperationKind.EXTRACT -> R.plurals.browser_msg_partly_extract
    }
    return res.getQuantityString(id, errors.size, errors.size, errors.firstOrNull().orEmpty())
}

internal fun failedText(res: Resources, kind: OperationKind, reason: String?): String {
    val id = when (kind) {
        OperationKind.COPY -> R.string.browser_msg_failed_copy
        OperationKind.MOVE -> R.string.browser_msg_failed_move
        OperationKind.DELETE, OperationKind.EMPTY_TRASH -> R.string.browser_msg_failed_delete
        OperationKind.TRASH -> R.string.browser_msg_failed_trash
        OperationKind.RESTORE -> R.string.browser_msg_failed_restore
        OperationKind.COMPRESS -> R.string.browser_msg_failed_compress
        OperationKind.EXTRACT -> R.string.browser_msg_failed_extract
    }
    return res.getString(id, reason ?: res.getString(R.string.browser_msg_error)).trim()
}

internal fun messageText(res: Resources, message: BrowserMessage): SnackText = when (message) {
    is BrowserMessage.NoAppToOpen -> SnackText(res.getString(R.string.browser_msg_no_app), res.getString(R.string.browser_action_open_with))
    BrowserMessage.NoAppAtAll -> SnackText(res.getString(R.string.browser_msg_no_app_at_all))
    is BrowserMessage.Done -> SnackText(doneText(res, message.kind, message.count))
    is BrowserMessage.Trashed -> SnackText(
        res.getQuantityString(R.plurals.browser_msg_trashed, message.count, message.count),
        res.getString(R.string.browser_action_undo),
    )
    is BrowserMessage.Compressed -> SnackText(
        res.getString(R.string.browser_msg_compressed, nameOf(message.zipPath)),
        res.getString(R.string.browser_action_show),
        res.getString(R.string.browser_action_open),
    )
    BrowserMessage.ShizukuTooBig -> SnackText(res.getString(R.string.browser_msg_shizuku_too_big))
    is BrowserMessage.Extracted -> SnackText(
        res.getString(R.string.browser_msg_extracted_into, nameOf(message.folder)),
        res.getString(R.string.browser_action_show),
        res.getString(R.string.browser_action_open),
    )
    is BrowserMessage.PartlyFailed -> SnackText(partlyFailedText(res, message.kind, message.errors), res.getString(R.string.browser_action_details))
    is BrowserMessage.Failed -> SnackText(failedText(res, message.kind, message.reason))
    is BrowserMessage.ServerGone -> SnackText(failedText(res, message.kind, res.getString(R.string.browser_msg_server_gone)))
    is BrowserMessage.Cancelled -> SnackText(res.getString(R.string.browser_msg_cancelled))
    is BrowserMessage.Error -> SnackText(message.text ?: res.getString(R.string.browser_msg_error))
    is BrowserMessage.CantPaste -> SnackText(
        when (val p = message.problem) {
            is PasteProblem.IntoItself -> res.getString(R.string.browser_msg_into_itself, p.name)
            is PasteProblem.SameFolder -> res.getQuantityString(R.plurals.browser_msg_same_folder, p.count, p.count)
        },
    )
    BrowserMessage.InUse -> SnackText(res.getString(R.string.browser_msg_in_use))
    is BrowserMessage.Renaming -> SnackText(res.getString(R.string.browser_msg_renaming, message.name))
    BrowserMessage.ReadOnly -> SnackText(res.getString(R.string.browser_msg_read_only))
    BrowserMessage.NothingToShare -> SnackText(res.getString(R.string.browser_msg_nothing_to_share))
    is BrowserMessage.Bookmarked -> SnackText(res.getString(R.string.browser_msg_bookmarked, message.label))
    is BrowserMessage.ExtractStarted -> SnackText(res.getQuantityString(R.plurals.browser_msg_extract_started, message.count, message.count))
    BrowserMessage.EngineUnavailable -> SnackText(res.getString(R.string.browser_msg_engine_unavailable))
}

internal fun readOnlyText(res: Resources, reason: ReadOnlyReason, suggestShizuku: Boolean): String = res.getString(
    when (reason) {
        ReadOnlyReason.SYSTEM -> if (suggestShizuku) R.string.browser_readonly_system_shizuku else R.string.browser_readonly_system
        ReadOnlyReason.OTHER_APPS -> if (suggestShizuku) R.string.browser_readonly_other_apps_shizuku else R.string.browser_readonly_other_apps
        ReadOnlyReason.READ_ONLY_VOLUME -> R.string.browser_readonly_volume
        ReadOnlyReason.NOT_ALLOWED -> R.string.browser_readonly_denied
    },
)

internal fun actionLabel(action: ItemAction, directDualPane: Boolean = false): Int = when (action) {
    ItemAction.INSPECT_XAPK -> R.string.browser_inspect_xapk
    ItemAction.OPEN_ARCHIVE -> R.string.browser_open_archive
    ItemAction.OPEN_AS_ARCHIVE -> R.string.browser_open_as_archive
    ItemAction.EXTRACT_HERE -> R.string.browser_extract_here
    ItemAction.EXTRACT_TO_FOLDER -> R.string.browser_extract_to_folder
    ItemAction.EXTRACT_TO -> R.string.browser_extract_to
    ItemAction.VIEW_HTML -> R.string.browser_view_html
    ItemAction.EDIT_TEXT -> R.string.browser_edit_text
    ItemAction.OPEN_WITH -> R.string.browser_open_with
    ItemAction.COPY -> R.string.browser_copy
    ItemAction.CUT -> if (directDualPane) R.string.browser_move else R.string.browser_cut
    ItemAction.DELETE -> R.string.browser_delete
    ItemAction.SHARE -> R.string.browser_share
    ItemAction.RENAME -> R.string.browser_rename
    ItemAction.COPY_TO -> R.string.browser_copy_to
    ItemAction.MOVE_TO -> R.string.browser_move_to
    ItemAction.COPY_TO_OTHER_PANE -> R.string.browser_copy_to_other_pane
    ItemAction.MOVE_TO_OTHER_PANE -> R.string.browser_move_to_other_pane
    ItemAction.OPEN_IN_OTHER_PANE -> R.string.browser_open_in_other_pane
    ItemAction.COMPRESS -> R.string.browser_compress
    ItemAction.PACK_XAPK -> R.string.browser_pack_xapk
    ItemAction.BOOKMARK -> R.string.browser_add_bookmark
    ItemAction.PROPERTIES -> R.string.browser_properties
}

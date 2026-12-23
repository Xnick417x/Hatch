package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.isApkFile
import io.github.xnick417x.hatch.files.isObbFile
import io.github.xnick417x.hatch.files.isPackageBundle

// What can be done to the items picked, in a row's menu or the selection bar.
internal enum class ItemAction {
    INSPECT_XAPK,
    OPEN_ARCHIVE,
    OPEN_AS_ARCHIVE,
    EXTRACT_HERE,
    EXTRACT_TO_FOLDER,
    EXTRACT_TO,
    VIEW_HTML,
    EDIT_TEXT,
    OPEN_WITH,
    COPY,
    CUT,
    DELETE,
    SHARE,
    RENAME,
    COPY_TO,
    MOVE_TO,
    COPY_TO_OTHER_PANE,
    MOVE_TO_OTHER_PANE,
    OPEN_IN_OTHER_PANE,
    COMPRESS,
    PACK_XAPK,
    BOOKMARK,
    PROPERTIES,
}

internal data class AvailableAction(val action: ItemAction, val enabled: Boolean = true)

// Actions for items in menu order; blocked ones show disabled.
internal fun availableActions(
    items: List<FileItem>,
    busy: Set<String>,
    writable: Boolean,
    engineAvailable: Boolean,
    dualPane: Boolean,
    directDualPane: Boolean = false,
    viaShizuku: Boolean = false,
): List<AvailableAction> {
    if (items.isEmpty()) return emptyList()
    val single = items.singleOrNull()
    val anyBusy = items.any { it.path in busy }
    val canChange = writable && !anyBusy
    val anyFile = items.any { !it.isDirectory }
    return buildList {
        if (single != null && !single.isDirectory && isPackageBundle(single.name)) {
            add(AvailableAction(ItemAction.INSPECT_XAPK))
        }
        if (single != null && single.isArchive) add(AvailableAction(ItemAction.OPEN_ARCHIVE, engineAvailable))
        if (single != null && !single.isDirectory && !single.isArchive && Archives.canOpenAsArchive(single.name)) {
            add(AvailableAction(ItemAction.OPEN_AS_ARCHIVE, engineAvailable))
        }
        if (items.all { it.isArchive }) {
            add(AvailableAction(ItemAction.EXTRACT_HERE, engineAvailable && canChange))
            add(AvailableAction(ItemAction.EXTRACT_TO_FOLDER, engineAvailable && canChange))
            add(AvailableAction(ItemAction.EXTRACT_TO, engineAvailable && !anyBusy))
        }
        if (single != null && !single.isDirectory) {
            if (isHtmlFile(single.name)) add(AvailableAction(ItemAction.VIEW_HTML))
            if (canOfferTextEdit(single)) add(AvailableAction(ItemAction.EDIT_TEXT))
            add(AvailableAction(ItemAction.OPEN_WITH))
        }
        add(AvailableAction(ItemAction.COPY, !anyBusy))
        add(AvailableAction(ItemAction.CUT, canChange))
        add(AvailableAction(ItemAction.DELETE, canChange))
        if (anyFile) add(AvailableAction(ItemAction.SHARE))
        if (single != null) add(AvailableAction(ItemAction.RENAME, canChange))
        add(AvailableAction(ItemAction.COPY_TO, !anyBusy))
        add(AvailableAction(ItemAction.MOVE_TO, canChange))
        if (dualPane) {
            if (!directDualPane) {
                add(AvailableAction(ItemAction.COPY_TO_OTHER_PANE, !anyBusy))
                add(AvailableAction(ItemAction.MOVE_TO_OTHER_PANE, canChange))
            }
            if (single != null && single.isDirectory) add(AvailableAction(ItemAction.OPEN_IN_OTHER_PANE))
        }
        add(AvailableAction(ItemAction.COMPRESS, canChange))
        if (items.all { !it.isDirectory && (isApkFile(it.name) || isObbFile(it.name)) } && items.any { isApkFile(it.name) }) {
            add(AvailableAction(ItemAction.PACK_XAPK, canChange && !viaShizuku))
        }
        if (single != null) add(AvailableAction(ItemAction.BOOKMARK))
        add(AvailableAction(ItemAction.PROPERTIES))
    }
}

// "Edit as text" only for text, code, HTML and bare config files.
private fun canOfferTextEdit(item: FileItem): Boolean =
    isEditableTextFile(item.name) ||
        isHtmlFile(item.name) ||
        item.kind == FileKind.TEXT ||
        item.kind == FileKind.CODE ||
        item.extension.isEmpty()

// Selection bar buttons; the rest go in its overflow menu.
internal val primaryActions = listOf(ItemAction.COPY, ItemAction.CUT, ItemAction.DELETE, ItemAction.SHARE)
